package com.example.atvplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.smoothstreaming.SsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.LinkedHashMap
import java.util.Locale

class PlaybackController(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val listener: Listener
) {
    interface Listener {
        fun onPlaybackReady(channel: Channel, bitrateText: String, resolutionText: String, signalBars: Int)
        fun onPlaybackBuffering(channel: Channel)
        fun onTrackMetadataUpdated(bitrateText: String, resolutionText: String, signalBars: Int)
        fun onRetryRequested(channel: Channel, attempt: Int, maxRetries: Int)
        fun onAutoSkipRequested(channel: Channel, reason: String, consecutiveSkips: Int)
        fun onMaxAutoSkipsReached(reason: String)
        fun onOfflineDetectedDuringPlayback(channel: Channel?)
    }

    companion object {
        const val MAX_RETRIES = 2
        const val MAX_AUTO_SKIP_CHANNELS = 8
        const val OPEN_TIMEOUT_MS = 6500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null
    private var currentChannel: Channel? = null
    private var isNetworkAvailableProvider: () -> Boolean = { true }

    private var retryCount = 0
    private var consecutiveAutoSkips = 0
    private var currentResolutionText = ""
    private var currentBitrateText = ""
    private var currentSignalBars = 3

    private val retryRunnable = Runnable {
        val ch = currentChannel ?: return@Runnable
        executePlay(ch, isRetry = true)
    }

    private val autoNextRunnable = Runnable {
        val ch = currentChannel ?: return@Runnable
        listener.onAutoSkipRequested(ch, "PlaybackError", consecutiveAutoSkips)
    }

    private val openTimeoutRunnable = Runnable {
        handlePlaybackError("Timeout")
    }

    fun player(): ExoPlayer? = exoPlayer

    fun attachView(playerView: PlayerView, networkChecker: () -> Boolean) {
        isNetworkAvailableProvider = networkChecker
        ensurePlayer()
        playerView.player = exoPlayer
        playerView.useController = false
    }

    fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(3_000, 15_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val p = ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                handlePlaybackError(error.errorCodeName)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val ch = currentChannel
                currentSignalBars = when (playbackState) {
                    Player.STATE_READY -> if ((p.videoFormat?.bitrate ?: 0) >= 2_500_000) 4 else 3
                    Player.STATE_BUFFERING -> 2
                    else -> 1
                }
                when (playbackState) {
                    Player.STATE_READY -> {
                        cancelRecoveryTimers()
                        retryCount = 0
                        consecutiveAutoSkips = 0
                        if (ch != null) {
                            listener.onPlaybackReady(ch, currentBitrateText, currentResolutionText, currentSignalBars)
                        }
                    }
                    Player.STATE_BUFFERING -> {
                        if (ch != null) listener.onPlaybackBuffering(ch)
                    }
                }
                listener.onTrackMetadataUpdated(currentBitrateText, currentResolutionText, currentSignalBars)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    currentResolutionText = "${videoSize.height}p"
                    listener.onTrackMetadataUpdated(currentBitrateText, currentResolutionText, currentSignalBars)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO && group.isSelected) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                val format = group.getTrackFormat(i)
                                if (format.bitrate > 0) {
                                    currentBitrateText = String.format(Locale.US, "%.1f Mbps", format.bitrate / 1_000_000.0)
                                    currentSignalBars = if (format.bitrate >= 2_500_000) 4 else 3
                                }
                                if (format.height > 0) {
                                    currentResolutionText = "${format.height}p"
                                }
                                break
                            }
                        }
                    }
                }
                listener.onTrackMetadataUpdated(currentBitrateText, currentResolutionText, currentSignalBars)
            }
        })

        exoPlayer = p
        return p
    }

    fun play(channel: Channel, resetAutoSkipCounter: Boolean = false) {
        cancelRecoveryTimers()
        if (resetAutoSkipCounter) consecutiveAutoSkips = 0
        retryCount = 0
        currentChannel = channel
        currentResolutionText = ""
        currentBitrateText = ""
        currentSignalBars = 2
        executePlay(channel, isRetry = false)
    }

    fun retryCurrent() {
        val ch = currentChannel ?: return
        cancelRecoveryTimers()
        retryCount = 0
        consecutiveAutoSkips = 0
        executePlay(ch, isRetry = false)
    }

    fun pause() {
        cancelRecoveryTimers()
        exoPlayer?.pause()
    }

    fun setSubtitleEnabled(enabled: Boolean) {
        val p = exoPlayer ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
    }

    fun selectTrack(type: Int, group: Tracks.Group, trackIndex: Int) {
        val p = exoPlayer ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .clearOverridesOfType(type)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
    }

    fun cancelRecoveryTimers() {
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(autoNextRunnable)
        handler.removeCallbacks(openTimeoutRunnable)
    }

    fun release() {
        cancelRecoveryTimers()
        handler.removeCallbacksAndMessages(null)
        exoPlayer?.release()
        exoPlayer = null
        currentChannel = null
    }

    private fun executePlay(channel: Channel, isRetry: Boolean) {
        cancelRecoveryTimers()
        val p = ensurePlayer()
        if (isRetry) {
            listener.onRetryRequested(channel, retryCount, MAX_RETRIES)
        }
        try {
            val mediaSource = buildMediaSource(channel)
            p.stop()
            p.clearMediaItems()
            p.setMediaSource(mediaSource)
            p.prepare()
            p.playWhenReady = true
            handler.postDelayed(openTimeoutRunnable, OPEN_TIMEOUT_MS)
        } catch (e: Exception) {
            handlePlaybackError(e.message ?: "Error")
        }
    }

    private fun handlePlaybackError(reason: String) {
        if (!isNetworkAvailableProvider()) {
            cancelRecoveryTimers()
            listener.onOfflineDetectedDuringPlayback(currentChannel)
            return
        }

        cancelRecoveryTimers()
        val ch = currentChannel ?: return

        if (retryCount < MAX_RETRIES) {
            retryCount++
            handler.postDelayed(retryRunnable, 450L)
            return
        }

        consecutiveAutoSkips++
        if (consecutiveAutoSkips >= MAX_AUTO_SKIP_CHANNELS) {
            val skipped = consecutiveAutoSkips
            consecutiveAutoSkips = 0
            listener.onMaxAutoSkipsReached("$reason ($skipped)")
            return
        }

        handler.postDelayed(autoNextRunnable, 500L)
    }

    private fun hexToBase64Url(hex: String): String {
        val clean = hex.trim().replace("-", "")
        val bytes = ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun resolveClearKeyJsonBytes(licenseKey: String): ByteArray? {
        val trimmed = licenseKey.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            return try {
                val json = JSONObject(trimmed)
                val keys = json.optJSONArray("keys")
                if (keys != null && keys.length() > 0) trimmed.toByteArray(Charsets.UTF_8) else null
            } catch (_: Exception) {
                null
            }
        }
        val parts = trimmed.split(":")
        if (parts.size != 2) return null
        val kidHex = parts[0].trim()
        val keyHex = parts[1].trim()
        if (kidHex.length != 32 || keyHex.length != 32) return null
        return try {
            val kidB64 = hexToBase64Url(kidHex)
            val keyB64 = hexToBase64Url(keyHex)
            """{"keys":[{"kty":"oct","k":"$keyB64","kid":"$kidB64"}],"type":"temporary"}"""
                .toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun buildMediaSource(channel: Channel): MediaSource {
        val mergedHeaders = LinkedHashMap<String, String>().apply {
            putAll(channel.headers)
            if (channel.referrer.isNotBlank() && !containsKey("Referer")) {
                put("Referer", channel.referrer.trim())
            }
            if (channel.userAgent.isNotBlank()) {
                put("User-Agent", channel.userAgent.trim())
            }
            putIfAbsent(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
            )
        }

        val okHttpFactory = OkHttpDataSource.Factory(httpClient)
            .setDefaultRequestProperties(mergedHeaders)

        val licenseType = channel.licenseType.trim().lowercase(Locale.ROOT)
        val licenseKey = channel.licenseKey.trim()

        val clearKeyBytes = if (licenseType.contains("clearkey")) resolveClearKeyJsonBytes(licenseKey) else null
        val isWidevine = licenseType.contains("widevine") &&
            (licenseKey.startsWith("http://", true) || licenseKey.startsWith("https://", true))

        val drmSessionManager = if (clearKeyBytes != null) {
            DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .setMultiSession(false)
                .build(LocalMediaDrmCallback(clearKeyBytes))
        } else {
            null
        }

        val manifestHint = channel.manifestType.trim().lowercase(Locale.ROOT)
        val urlLower = channel.url.lowercase(Locale.ROOT)

        val (mimeType, streamKind) = when {
            manifestHint == "mpd" || urlLower.contains(".mpd") -> MimeTypes.APPLICATION_MPD to "DASH"
            manifestHint == "hls" || manifestHint == "m3u8" || urlLower.contains(".m3u8") -> MimeTypes.APPLICATION_M3U8 to "HLS"
            manifestHint == "ism" || urlLower.contains(".ism") || urlLower.contains("manifest") -> MimeTypes.APPLICATION_SS to "SS"
            else -> null to "AUTO"
        }

        val mediaItem = MediaItem.Builder()
            .setUri(channel.url.trim())
            .apply {
                if (mimeType != null) setMimeType(mimeType)
                if (clearKeyBytes != null) {
                    setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID).build())
                } else if (isWidevine) {
                    setDrmConfiguration(
                        MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                            .setLicenseUri(licenseKey)
                            .setLicenseRequestHeaders(mergedHeaders)
                            .build()
                    )
                }
            }
            .build()

        return when (streamKind) {
            "DASH" -> DashMediaSource.Factory(okHttpFactory).apply {
                if (drmSessionManager != null) setDrmSessionManagerProvider { drmSessionManager }
            }.createMediaSource(mediaItem)
            "HLS" -> HlsMediaSource.Factory(okHttpFactory).apply {
                if (drmSessionManager != null) setDrmSessionManagerProvider { drmSessionManager }
            }.createMediaSource(mediaItem)
            "SS" -> SsMediaSource.Factory(okHttpFactory).apply {
                if (drmSessionManager != null) setDrmSessionManagerProvider { drmSessionManager }
            }.createMediaSource(mediaItem)
            else -> DefaultMediaSourceFactory(okHttpFactory).apply {
                if (drmSessionManager != null) setDrmSessionManagerProvider { drmSessionManager }
            }.createMediaSource(mediaItem)
        }
    }
}

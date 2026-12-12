package com.example.atvplayer

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var leftDrawer: LinearLayout
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var rvChannels: RecyclerView
    private lateinit var groupContainer: LinearLayout
    private lateinit var tvNumberInput: TextView
    private lateinit var tvStreamQuality: TextView
    private lateinit var adapter: ChannelAdapter

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val hideBottomOverlayRunnable = Runnable {
        if (!isFinishing && !isDestroyed && bottomOverlay.visibility == View.VISIBLE) {
            bottomOverlay.visibility = View.GONE
        }
    }

    private val DEFAULT_M3U_URL =
        "https://raw.githubusercontent.com/nguyencaocuong78-web/ATV-IPTV-Player/main/channels.m3u"

    private var allChannels = listOf<Channel>()
    private var displayedChannels = listOf<Channel>()
    private var tabKeys = mutableListOf<String>()
    private var currentTabIndex = 0
    private var currentChannelIndex = 0
    private var activeChannel: Channel? = null
    private var isEnglishLang = false

    private val favoriteUrls = mutableSetOf<String>()
    private val numberBuffer = StringBuilder()
    private val numberHandler = Handler(Looper.getMainLooper())
    private var subtitleEnabled = false

    private var currentResolutionText = ""
    private var currentBitrateText = ""
    private var currentSignalBars = 3

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedLocale()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        initPlayer()
        loadFavorites()
        fetchChannelsFromRemote(getActiveM3uUrl())
        checkForApkUpdate()
    }

    private fun getActiveM3uUrl(): String {
        val savedCustom = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getString("custom_m3u_url", "")
            ?.trim()
            .orEmpty()
        return if (savedCustom.isNotEmpty()) savedCustom else DEFAULT_M3U_URL
    }

    private fun saveCustomM3uUrl(url: String) {
        getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("custom_m3u_url", url.trim())
            .apply()
    }

    private fun initViews() {
        playerView = findViewById(R.id.playerView)
        playerView.useController = false

        leftDrawer = findViewById(R.id.leftChannelDrawer)
        bottomOverlay = findViewById(R.id.bottomControlOverlay)
        rvChannels = findViewById(R.id.rvChannels)
        groupContainer = findViewById(R.id.groupContainer)
        tvNumberInput = findViewById(R.id.tvNumberInput)
        tvStreamQuality = findViewById(R.id.tvStreamQuality)

        leftDrawer.setBackgroundResource(R.drawable.bg_drawer_translucent)
        leftDrawer.layoutParams = leftDrawer.layoutParams.apply {
            width = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        rvChannels.layoutParams = rvChannels.layoutParams.apply {
            val density = resources.displayMetrics.density
            width = (380 * density).toInt()
        }
        rvChannels.isFocusable = true
        rvChannels.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS

        val parentOfGroup = groupContainer.parent
        if (parentOfGroup is LinearLayout && groupContainer.parent !is HorizontalScrollView) {
            val idx = parentOfGroup.indexOfChild(groupContainer)
            if (idx >= 0) {
                parentOfGroup.removeViewAt(idx)
                val hScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    addView(groupContainer)
                }
                parentOfGroup.addView(hScroll, idx)
            }
        }

        rvChannels.layoutManager = LinearLayoutManager(this)
        adapter = ChannelAdapter(emptyList(), isEnglishLang) { channel ->
            playChannel(channel)
            hideAllMenus()
        }
        rvChannels.adapter = adapter

        styleBottomActionButtons()

        findViewById<Button>(R.id.btnSubtitle).setOnClickListener {
            resetBottomOverlayTimer()
            toggleSubtitle()
        }
        findViewById<Button>(R.id.btnEpg).setOnClickListener {
            resetBottomOverlayTimer()
            val ch = activeChannel
            val msg = if (ch != null) {
                val grp = GroupLocalization.localize(ch.group, isEnglishLang)
                "EPG: ${ch.name} ($grp)"
            } else {
                "EPG: --"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnFavorite).setOnClickListener {
            resetBottomOverlayTimer()
            toggleCurrentFavorite()
        }
        findViewById<Button>(R.id.btnOptions).setOnClickListener {
            cancelBottomOverlayTimer()
            showOptionsDialog()
        }
    }

    private fun styleBottomActionButtons() {
        val density = resources.displayMetrics.density
        val buttonIds = listOf(
            R.id.btnSubtitle,
            R.id.btnEpg,
            R.id.btnFavorite,
            R.id.btnOptions
        )
        for (id in buttonIds) {
            val btn = findViewById<Button>(id) ?: continue
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(Color.parseColor("#CC1B263B"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#80FFFFFF"))
            }
            btn.background = bg
            btn.setTextColor(Color.WHITE)
            btn.isAllCaps = false
            btn.textSize = 13f
            btn.setPadding(
                (18 * density).toInt(),
                (8 * density).toInt(),
                (18 * density).toInt(),
                (8 * density).toInt()
            )
            btn.setOnFocusChangeListener { v, hasFocus ->
                resetBottomOverlayTimer()
                val strokeWidthPx = ((if (hasFocus) 2.5f else 1.5f) * density).toInt()
                val focusBg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(if (hasFocus) Color.parseColor("#E61E88E5") else Color.parseColor("#CC1B263B"))
                    setStroke(
                        strokeWidthPx,
                        if (hasFocus) Color.WHITE else Color.parseColor("#80FFFFFF")
                    )
                }
                v.background = focusBg
            }
        }
    }

    private fun showBottomOverlayWithAutoHide() {
        activeChannel?.let { updateBottomChannelInfo(it) }
        styleBottomActionButtons()
        activeChannel?.let { updateFavoriteButtonText(it) }
        bottomOverlay.visibility = View.VISIBLE
        findViewById<Button>(R.id.btnSubtitle).requestFocus()
        resetBottomOverlayTimer()
    }

    private fun resetBottomOverlayTimer() {
        overlayHandler.removeCallbacks(hideBottomOverlayRunnable)
        overlayHandler.postDelayed(hideBottomOverlayRunnable, 10_000L)
    }

    private fun cancelBottomOverlayTimer() {
        overlayHandler.removeCallbacks(hideBottomOverlayRunnable)
    }

    private fun initPlayer() {
        player = ExoPlayer.Builder(this).build()
        playerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@MainActivity,
                    "Lỗi phát (${error.errorCodeName}): ${error.message ?: ""}",
                    Toast.LENGTH_LONG
                ).show()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                currentSignalBars = when (playbackState) {
                    Player.STATE_READY -> if ((player.videoFormat?.bitrate ?: 0) >= 2_500_000) 4 else 3
                    Player.STATE_BUFFERING -> 2
                    else -> 1
                }
                refreshStreamQualityLabel()
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isEnglishLang)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    currentResolutionText = "${videoSize.height}p"
                    refreshStreamQualityLabel()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO && group.isSelected) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                val format = group.getTrackFormat(i)
                                if (format.bitrate > 0) {
                                    val mbps = format.bitrate / 1_000_000.0
                                    currentBitrateText = String.format(Locale.US, "%.1f Mbps", mbps)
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
                refreshStreamQualityLabel()
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isEnglishLang)
            }
        })
    }

    private fun hexToBase64Url(hex: String): String {
        val clean = hex.trim().replace("-", "")
        val bytes = ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
    }

    private fun buildClearKeyJson(licenseKey: String): ByteArray? {
        val parts = licenseKey.split(":")
        if (parts.size != 2) return null
        val kidB64 = hexToBase64Url(parts[0])
        val keyB64 = hexToBase64Url(parts[1])
        val json = """{"keys":[{"kty":"oct","k":"$keyB64","kid":"$kidB64"}],"type":"temporary"}"""
        return json.toByteArray(Charsets.UTF_8)
    }

    private fun buildMediaSourceForChannel(channel: Channel) =
        DefaultMediaSourceFactory(
            DefaultHttpDataSource.Factory()
                .setUserAgent(channel.userAgent.ifBlank { "Mozilla/5.0" })
                .setAllowCrossProtocolRedirects(true)
        ).apply {
            if (channel.licenseType.equals("clearkey", ignoreCase = true) && channel.licenseKey.isNotBlank()) {
                val keyJsonBytes = buildClearKeyJson(channel.licenseKey)
                if (keyJsonBytes != null) {
                    val callback = object : MediaDrmCallback {
                        override fun executeProvisionRequest(
                            uuid: UUID,
                            request: ExoMediaDrm.ProvisionRequest
                        ): ByteArray = ByteArray(0)

                        override fun executeKeyRequest(
                            uuid: UUID,
                            request: ExoMediaDrm.KeyRequest
                        ): ByteArray = keyJsonBytes
                    }
                    val drmSessionManager = DefaultDrmSessionManager.Builder()
                        .setUuidAndExoMediaDrmProvider(
                            C.CLEARKEY_UUID,
                            FrameworkMediaDrm.DEFAULT_PROVIDER
                        )
                        .build(callback)
                    setDrmSessionManagerProvider(DrmSessionManagerProvider { drmSessionManager })
                }
            }
        }.createMediaSource(
            MediaItem.Builder()
                .setUri(channel.url)
                .apply {
                    if (channel.licenseType.equals("clearkey", ignoreCase = true) && channel.licenseKey.isNotBlank()) {
                        setDrmConfiguration(
                            MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID)
                                .setLicenseUri("https://clearkey.local/license")
                                .build()
                        )
                    }
                }
                .build()
        )

    private fun refreshStreamQualityLabel() {
        val current = activeChannel ?: return
        val timeNow = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val localizedGroup = GroupLocalization.localize(current.group, isEnglishLang)

        val parts = mutableListOf<String>()
        if (currentBitrateText.isNotEmpty()) parts.add(currentBitrateText)
        if (currentResolutionText.isNotEmpty()) parts.add(currentResolutionText)
        parts.add(localizedGroup)
        parts.add(timeNow)

        tvStreamQuality.text = "📶 " + parts.joinToString(" • ")
    }

    private fun fetchChannelsFromRemote(url: String) {
        Toast.makeText(this, getString(R.string.updating), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val list = M3uParser.fetchAndParse(url)
                if (list.isNotEmpty()) {
                    allChannels = list
                    buildGroupTabs()
                    selectTabByIndex(0)

                    val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                    val lastUrl = prefs.getString("last_channel_url", null)
                    val lastNumber = prefs.getInt("last_channel_number", -1)

                    val channelToResume = allChannels.find { it.url == lastUrl }
                        ?: allChannels.find { it.number == lastNumber }
                        ?: allChannels.first()

                    playChannel(channelToResume)
                    hideAllMenus()
                }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Lỗi tải M3U: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildGroupTabs() {
        groupContainer.removeAllViews()
        tabKeys.clear()
        tabKeys.add("ALL")
        tabKeys.add("FAV")

        val dynamicGroups = allChannels
            .map { it.group.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }

        tabKeys.addAll(dynamicGroups)

        val density = resources.displayMetrics.density
        for ((idx, key) in tabKeys.withIndex()) {
            val count = when (key) {
                "ALL" -> allChannels.size
                "FAV" -> allChannels.count { favoriteUrls.contains(it.url) }
                else -> allChannels.count { it.group == key }
            }
            val displayGroupName = when (key) {
                "ALL" -> getString(R.string.cat_all)
                "FAV" -> getString(R.string.cat_fav)
                else -> GroupLocalization.localize(key, isEnglishLang)
            }

            val btn = Button(this).apply {
                text = "$displayGroupName ($count)"
                textSize = 12.5f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                layoutParams = params
                setPadding(
                    (16 * density).toInt(),
                    (6 * density).toInt(),
                    (16 * density).toInt(),
                    (6 * density).toInt()
                )
                setOnClickListener { selectTabByIndex(idx) }
            }
            groupContainer.addView(btn)
        }
        applyTabHighlight()
    }

    private fun applyTabHighlight() {
        val density = resources.displayMetrics.density
        for (i in 0 until groupContainer.childCount) {
            val child = groupContainer.getChildAt(i) as? Button ?: continue
            val isSelected = i == currentTabIndex
            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                if (isSelected) {
                    setColor(Color.parseColor("#FFFFFF"))
                    setStroke((2f * density).toInt(), Color.parseColor("#1E88E5"))
                } else {
                    setColor(Color.parseColor("#B3161F30"))
                    setStroke((1f * density).toInt(), Color.parseColor("#66FFFFFF"))
                }
            }
            child.background = shape
            child.setTextColor(if (isSelected) Color.parseColor("#0D1321") else Color.parseColor("#FFFFFF"))
            child.paint.isFakeBoldText = isSelected
        }
    }

    private fun selectTabByIndex(index: Int) {
        if (tabKeys.isEmpty()) return
        currentTabIndex = ((index % tabKeys.size) + tabKeys.size) % tabKeys.size
        val selectedKey = tabKeys[currentTabIndex]

        applyTabHighlight()

        val selectedChild = groupContainer.getChildAt(currentTabIndex)
        if (selectedChild != null && groupContainer.parent is HorizontalScrollView) {
            val hScroll = groupContainer.parent as HorizontalScrollView
            hScroll.post {
                hScroll.smoothScrollTo((selectedChild.left - 40).coerceAtLeast(0), 0)
            }
        }

        displayedChannels = when (selectedKey) {
            "ALL" -> allChannels
            "FAV" -> allChannels.filter { favoriteUrls.contains(it.url) }
            else -> allChannels.filter { it.group == selectedKey }
        }
        adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isEnglishLang)
        if (displayedChannels.isNotEmpty()) {
            rvChannels.scrollToPosition(0)
        }
    }

    private fun updateBottomChannelInfo(channel: Channel) {
        findViewById<TextView>(R.id.tvCurrentNumber).text = String.format("%02d", channel.number)
        findViewById<TextView>(R.id.tvCurrentName).text = channel.name
        findViewById<TextView>(R.id.tvCurrentGroup).text =
            GroupLocalization.localize(channel.group, isEnglishLang)
        val logoView = findViewById<ImageView>(R.id.ivCurrentLogo)
        val density = resources.displayMetrics.density
        logoView.layoutParams = logoView.layoutParams.apply {
            width = (88 * density).toInt()
            height = (36 * density).toInt()
        }
        logoView.minimumWidth = (88 * density).toInt()
        logoView.setPadding(3, 2, 3, 2)
        logoView.scaleType = ImageView.ScaleType.FIT_CENTER
        val finalLogoUrl = LogoResolver.resolve(channel)
        if (finalLogoUrl.isNotEmpty()) {
            logoView.load(finalLogoUrl) {
                placeholder(R.drawable.app_logo)
                error(R.drawable.app_logo)
                scale(Scale.FIT)
            }
        } else {
            logoView.setImageResource(R.drawable.app_logo)
        }
        updateFavoriteButtonText(channel)
        refreshStreamQualityLabel()
    }

    private fun playChannel(channel: Channel) {
        try {
            activeChannel = channel
            currentChannelIndex = allChannels.indexOfFirst { it.number == channel.number }.coerceAtLeast(0)
            currentResolutionText = ""
            currentBitrateText = ""
            currentSignalBars = 2

            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE).edit()
                .putString("last_channel_url", channel.url)
                .putInt("last_channel_number", channel.number)
                .apply()

            updateBottomChannelInfo(channel)
            adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isEnglishLang)

            val mediaSource = buildMediaSourceForChannel(channel)
            player.stop()
            player.clearMediaItems()
            player.setMediaSource(mediaSource)
            player.prepare()
            player.playWhenReady = true
        } catch (e: Exception) {
            Toast.makeText(this, "Lỗi phát kênh: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun switchChannelByOffset(offset: Int) {
        if (allChannels.isEmpty()) return
        val newIndex = ((currentChannelIndex + offset) % allChannels.size + allChannels.size) % allChannels.size
        playChannel(allChannels[newIndex])
    }

    private fun hideAllMenus() {
        cancelBottomOverlayTimer()
        leftDrawer.visibility = View.GONE
        bottomOverlay.visibility = View.GONE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val keyCode = event.keyCode

            if (bottomOverlay.visibility == View.VISIBLE) {
                resetBottomOverlayTimer()
            }

            if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                handleNumberInput(keyCode - KeyEvent.KEYCODE_0)
                return true
            }

            if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
                switchChannelByOffset(-1)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
                switchChannelByOffset(1)
                return true
            }

            if (leftDrawer.visibility == View.VISIBLE) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    selectTabByIndex(currentTabIndex - 1)
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    selectTabByIndex(currentTabIndex + 1)
                    return true
                }
            }

            if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                ) {
                    openChannelDrawer()
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    showBottomOverlayWithAutoHide()
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    switchChannelByOffset(-1)
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    switchChannelByOffset(1)
                    return true
                }
            }

            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (leftDrawer.visibility == View.VISIBLE || bottomOverlay.visibility == View.VISIBLE) {
                    hideAllMenus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun openChannelDrawer() {
        cancelBottomOverlayTimer()
        bottomOverlay.visibility = View.GONE
        leftDrawer.visibility = View.VISIBLE
        val posInDisplayed = displayedChannels.indexOfFirst { it.url == activeChannel?.url }
        val targetPos = if (posInDisplayed >= 0) posInDisplayed else 0
        if (displayedChannels.isNotEmpty()) {
            rvChannels.scrollToPosition(targetPos)
            rvChannels.post {
                val holderView = rvChannels.findViewHolderForAdapterPosition(targetPos)?.itemView
                if (holderView != null) {
                    holderView.requestFocus()
                } else {
                    rvChannels.requestFocus()
                }
            }
        } else {
            rvChannels.requestFocus()
        }
    }

    private fun handleNumberInput(digit: Int) {
        numberBuffer.append(digit)
        tvNumberInput.text = numberBuffer.toString()
        tvNumberInput.visibility = View.VISIBLE

        numberHandler.removeCallbacksAndMessages(null)
        numberHandler.postDelayed({
            val targetNum = numberBuffer.toString().toIntOrNull()
            numberBuffer.clear()
            tvNumberInput.visibility = View.GONE

            if (targetNum != null) {
                val found = allChannels.find { it.number == targetNum }
                if (found != null) {
                    playChannel(found)
                    hideAllMenus()
                } else {
                    Toast.makeText(this, getString(R.string.channel_not_found), Toast.LENGTH_SHORT).show()
                }
            }
        }, 1500)
    }

    private fun toggleSubtitle() {
        subtitleEnabled = !subtitleEnabled
        val params = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitleEnabled)
            .build()
        player.trackSelectionParameters = params
        val btn = findViewById<Button>(R.id.btnSubtitle)
        btn.text = if (subtitleEnabled) "Phụ đề: Bật / Sub: On" else getString(R.string.menu_subtitle)
    }

    private fun toggleCurrentFavorite() {
        val current = activeChannel ?: return
        if (favoriteUrls.contains(current.url)) {
            favoriteUrls.remove(current.url)
        } else {
            favoriteUrls.add(current.url)
        }
        getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .edit().putStringSet("favorites", favoriteUrls).apply()
        updateFavoriteButtonText(current)
        buildGroupTabs()
        selectTabByIndex(currentTabIndex)
    }

    private fun updateFavoriteButtonText(channel: Channel) {
        val isFav = favoriteUrls.contains(channel.url)
        findViewById<Button>(R.id.btnFavorite).text =
            if (isFav) "★ ${getString(R.string.menu_favorite)}" else "☆ ${getString(R.string.menu_favorite)}"
    }

    private fun loadFavorites() {
        val saved = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getStringSet("favorites", emptySet()) ?: emptySet()
        favoriteUrls.addAll(saved)
    }

    private fun showOptionsDialog() {
        val density = resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padV = (16 * density).toInt()
        val gap = (10 * density).toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }

        val tvM3uLabel = TextView(this).apply {
            text = "Link M3U bên ngoài (để trống = mặc định):"
            textSize = 13f
            setPadding(0, 0, 0, gap / 2)
        }

        val etCustomM3u = EditText(this).apply {
            hint = "https://example.com/playlist.m3u"
            setText(
                getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                    .getString("custom_m3u_url", "")
                    .orEmpty()
            )
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap
            }
        }

        val btnLoadCustomM3u = Button(this).apply {
            text = "Lưu & tải link M3U này"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap
            }
        }

        val btnResetDefaultM3u = Button(this).apply {
            text = "Khôi phục link M3U mặc định"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap * 2
            }
        }

        val btnReload = Button(this).apply {
            text = getString(R.string.btn_reload)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap
            }
        }

        val btnLang = Button(this).apply {
            text = getString(R.string.btn_lang)
            isAllCaps = false
        }

        layout.addView(tvM3uLabel)
        layout.addView(etCustomM3u)
        layout.addView(btnLoadCustomM3u)
        layout.addView(btnResetDefaultM3u)
        layout.addView(btnReload)
        layout.addView(btnLang)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_options))
            .setView(layout)
            .create()

        btnLoadCustomM3u.setOnClickListener {
            val enteredUrl = etCustomM3u.text.toString().trim()
            if (enteredUrl.isEmpty()) {
                saveCustomM3uUrl("")
                fetchChannelsFromRemote(DEFAULT_M3U_URL)
                dialog.dismiss()
                return@setOnClickListener
            }
            if (!enteredUrl.startsWith("http://", ignoreCase = true) &&
                !enteredUrl.startsWith("https://", ignoreCase = true)
            ) {
                Toast.makeText(
                    this,
                    "Vui lòng nhập link bắt đầu bằng http:// hoặc https://",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            saveCustomM3uUrl(enteredUrl)
            fetchChannelsFromRemote(enteredUrl)
            dialog.dismiss()
        }

        btnResetDefaultM3u.setOnClickListener {
            saveCustomM3uUrl("")
            etCustomM3u.setText("")
            fetchChannelsFromRemote(DEFAULT_M3U_URL)
            dialog.dismiss()
        }

        btnReload.setOnClickListener {
            fetchChannelsFromRemote(getActiveM3uUrl())
            dialog.dismiss()
        }

        btnLang.setOnClickListener {
            val currentLang = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .getString("lang", "vi")
            val nextLang = if (currentLang == "vi") "en" else "vi"
            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .edit().putString("lang", nextLang).apply()
            dialog.dismiss()
            recreate()
        }

        dialog.show()
    }

    private fun applySavedLocale() {
        val lang = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getString("lang", "vi") ?: "vi"
        isEnglishLang = lang.equals("en", ignoreCase = true)
        val locale = Locale(lang)
        Locale.setDefault(locale)
        val config = Configuration(resources.configuration)
        config.setLocale(locale)
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    private fun checkForApkUpdate() {
        val repoApiUrl =
            "https://api.github.com/repos/nguyencaocuong78-web/ATV-IPTV-Player/releases/latest"
        val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val client = OkHttpClient()
                val request = Request.Builder()
                    .url(repoApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .build()
                val response = client.newCall(request).execute()
                if (!response.isSuccessful) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            this@MainActivity,
                            "Không lấy được Release mới (HTTP ${response.code})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@launch
                }

                val body = response.body?.string() ?: return@launch
                val json = JSONObject(body)
                val latestTag = json.optString("tag_name", "").removePrefix("v").trim()
                val cleanCurrent = currentVersion.removePrefix("v").trim()

                val assets = json.optJSONArray("assets")
                var apkDownloadUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val downloadUrl = asset.optString("browser_download_url", "")
                        if (downloadUrl.endsWith(".apk", ignoreCase = true)) {
                            apkDownloadUrl = downloadUrl
                            break
                        }
                    }
                }

                if (latestTag.isNotEmpty() && latestTag != cleanCurrent && apkDownloadUrl.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Có bản cập nhật mới ($latestTag)")
                                .setMessage("Phiên bản hiện tại: $currentVersion\nBạn có muốn tải và cài đặt bản mới không?")
                                .setPositiveButton("Cập nhật ngay") { _, _ ->
                                    downloadAndInstallApk(apkDownloadUrl, "ATV-IPTV-Player-$latestTag.apk")
                                }
                                .setNegativeButton("Để sau", null)
                                .show()
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        "Lỗi kiểm tra cập nhật: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun downloadAndInstallApk(apkUrl: String, fileName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                this,
                "Vui lòng bật quyền Cài đặt ứng dụng không xác định cho app",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        val targetDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        if (targetDir == null) {
            Toast.makeText(this, "Không truy cập được thư mục lưu trữ của app", Toast.LENGTH_LONG).show()
            return
        }
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }

        val apkFile = File(targetDir, fileName)
        if (apkFile.exists()) {
            apkFile.delete()
        }

        Toast.makeText(this, "Đang tải bản cập nhật...", Toast.LENGTH_SHORT).show()

        appScope.launch(Dispatchers.IO) {
            try {
                val client = OkHttpClient.Builder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()
                val request = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "ATV-IPTV-Player")
                    .build()
                val response = client.newCall(request).execute()
                val responseBody = response.body

                if (!response.isSuccessful || responseBody == null) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this@MainActivity,
                                "Tải APK thất bại (HTTP ${response.code})",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    return@launch
                }

                responseBody.byteStream().use { input ->
                    apkFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }

                if (!apkFile.exists() || apkFile.length() < 100_000L) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this@MainActivity,
                                "File APK tải về bị lỗi hoặc rỗng",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        launchApkInstaller(apkFile)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this@MainActivity,
                            "Lỗi tải APK: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val apkUri: Uri = FileProvider.getUriForFile(
                this,
                "${packageName}.provider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val resolvedActivities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    installIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }

            for (resolveInfo in resolvedActivities) {
                val targetPackage = resolveInfo.activityInfo.packageName
                grantUriPermission(
                    targetPackage,
                    apkUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            Toast.makeText(this, "Đã tải xong, đang mở trình cài đặt...", Toast.LENGTH_SHORT).show()
            startActivity(installIntent)
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("Đã tải xong file cập nhật")
                .setMessage("Không tự mở được trình cài đặt (${e.message}).\nFile lưu tại:\n${apkFile.absolutePath}")
                .setPositiveButton("Thử mở lại") { _, _ ->
                    launchApkInstaller(apkFile)
                }
                .setNegativeButton("Đóng", null)
                .show()
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelBottomOverlayTimer()
        player.release()
    }
}

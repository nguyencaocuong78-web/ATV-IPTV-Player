package com.example.atvplayer

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    private val DEFAULT_M3U_URL =
        "https://raw.githubusercontent.com/nguyencaocuong78-web/ATV-IPTV-Player/main/channels.m3u"

    private var allChannels = listOf<Channel>()
    private var displayedChannels = listOf<Channel>()
    private var tabKeys = mutableListOf<String>()
    private var currentTabIndex = 0
    private var currentChannelIndex = 0
    private var activeChannel: Channel? = null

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
        fetchChannelsFromRemote(DEFAULT_M3U_URL)
        checkForApkUpdate()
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

        rvChannels.layoutManager = LinearLayoutManager(this)
        adapter = ChannelAdapter(emptyList()) { channel ->
            playChannel(channel)
            hideAllMenus()
        }
        rvChannels.adapter = adapter

        findViewById<Button>(R.id.btnSubtitle).setOnClickListener { toggleSubtitle() }
        findViewById<Button>(R.id.btnEpg).setOnClickListener {
            val ch = activeChannel
            val msg = if (ch != null) "EPG: ${ch.name} (${ch.group})" else "EPG: Đang chờ chọn kênh"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnFavorite).setOnClickListener { toggleCurrentFavorite() }
        findViewById<Button>(R.id.btnOptions).setOnClickListener { showOptionsDialog() }
    }

    private fun initPlayer() {
        player = ExoPlayer.Builder(this).build()
        playerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                currentSignalBars = when (playbackState) {
                    Player.STATE_READY -> if ((player.videoFormat?.bitrate ?: 0) >= 2_500_000) 4 else 3
                    Player.STATE_BUFFERING -> 2
                    else -> 1
                }
                refreshStreamQualityLabel()
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars)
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
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars)
            }
        })
    }

    private fun refreshStreamQualityLabel() {
        val current = activeChannel ?: return
        val timeNow = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        val parts = mutableListOf<String>()
        if (currentBitrateText.isNotEmpty()) parts.add(currentBitrateText)
        if (currentResolutionText.isNotEmpty()) parts.add(currentResolutionText)
        parts.add(current.group)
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
            .map { it.group }
            .filter { it.isNotBlank() }
            .distinct()
        tabKeys.addAll(dynamicGroups)

        for ((idx, key) in tabKeys.withIndex()) {
            val btn = Button(this).apply {
                text = when (key) {
                    "ALL" -> getString(R.string.cat_all)
                    "FAV" -> getString(R.string.cat_fav)
                    else -> key
                }
                textSize = 13f
                isAllCaps = false
                setTextColor(Color.BLACK)
                setPadding(20, 6, 20, 6)
                setOnClickListener { selectTabByIndex(idx) }
            }
            groupContainer.addView(btn)
        }
    }

    private fun selectTabByIndex(index: Int) {
        if (tabKeys.isEmpty()) return
        currentTabIndex = ((index % tabKeys.size) + tabKeys.size) % tabKeys.size
        val selectedKey = tabKeys[currentTabIndex]

        for (i in 0 until groupContainer.childCount) {
            val child = groupContainer.getChildAt(i)
            child.setBackgroundColor(if (i == currentTabIndex) Color.WHITE else Color.TRANSPARENT)
        }

        displayedChannels = when (selectedKey) {
            "ALL" -> allChannels
            "FAV" -> allChannels.filter { favoriteUrls.contains(it

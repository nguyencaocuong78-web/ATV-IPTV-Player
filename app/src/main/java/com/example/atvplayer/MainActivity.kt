package com.example.atvplayer

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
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
import kotlinx.coroutines.launch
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

    private val DEFAULT_M3U_URL = "https://raw.githubusercontent.com/nguyencaocuong78-web/ATV-IPTV-Player/refs/heads/main/channels.m3u"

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

                    // Mới mở app chỉ hiện danh sách kênh bên trái để chọn, chưa tự phát kênh
                    leftDrawer.visibility = View.VISIBLE
                    bottomOverlay.visibility = View.GONE
                    rvChannels.post { rvChannels.getChildAt(0)?.requestFocus() }
                    Toast.makeText(this@MainActivity, getString(R.string.updated_success), Toast.LENGTH_SHORT).show()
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
            "FAV" -> allChannels.filter { favoriteUrls.contains(it.url) }
            else -> allChannels.filter { it.group == selectedKey }
        }
        adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars)
    }

    private fun updateBottomChannelInfo(channel: Channel) {
        findViewById<TextView>(R.id.tvCurrentNumber).text = String.format("%02d", channel.number)
        findViewById<TextView>(R.id.tvCurrentName).text = channel.name
        findViewById<TextView>(R.id.tvCurrentGroup).text = channel.group
        val logoView = findViewById<ImageView>(R.id.ivCurrentLogo)
        if (channel.logo.isNotBlank()) {
            logoView.load(channel.logo) {
                placeholder(R.drawable.app_logo)
                error(R.drawable.app_logo)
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
            updateBottomChannelInfo(channel)
            adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars)

            val mediaItem = MediaItem.fromUri(channel.url)
            player.stop()
            player.clearMediaItems()
            player.setMediaItem(mediaItem)
            player.prepare()
            player.playWhenReady = true
        } catch (e: Exception) {
            Toast.makeText(this, "Lỗi phát kênh: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun hideAllMenus() {
        leftDrawer.visibility = View.GONE
        bottomOverlay.visibility = View.GONE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val keyCode = event.keyCode

            // 1. Bấm phím số -> Nhảy tới kênh tương ứng trong danh sách ALL
            if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                handleNumberInput(keyCode - KeyEvent.KEYCODE_0)
                return true
            }

            // 2. Khi bảng kênh bên trái đang mở: bấm Trái / Phải để chuyển tab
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

            // 3. Khi đang xem toàn màn hình (không mở menu nào)
            if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    openChannelDrawer()
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    activeChannel?.let { updateBottomChannelInfo(it) }
                    bottomOverlay.visibility = View.VISIBLE
                    findViewById<Button>(R.id.btnSubtitle).requestFocus()
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && allChannels.isNotEmpty()) {
                    val prev = (currentChannelIndex - 1 + allChannels.size) % allChannels.size
                    playChannel(allChannels[prev])
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && allChannels.isNotEmpty()) {
                    val next = (currentChannelIndex + 1) % allChannels.size
                    playChannel(allChannels[next])
                    return true
                }
            }

            // 4. Bấm BACK -> Đóng menu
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
        bottomOverlay.visibility = View.GONE
        leftDrawer.visibility = View.VISIBLE
        rvChannels.requestFocus()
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

        if (tabKeys.getOrNull(currentTabIndex) == "FAV") {
            selectTabByIndex(currentTabIndex)
        }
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
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
        }

        val btnReload = Button(this).apply {
            text = getString(R.string.btn_reload)
        }

        val btnLang = Button(this).apply {
            text = getString(R.string.btn_lang)
        }

        layout.addView(btnReload)
        layout.addView(btnLang)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_options))
            .setView(layout)
            .create()

        btnReload.setOnClickListener {
            fetchChannelsFromRemote(DEFAULT_M3U_URL)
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
        val locale = Locale(lang)
        Locale.setDefault(locale)
        val config = Configuration(resources.configuration)
        config.setLocale(locale)
        resources.updateConfiguration(config, resources.displayMetrics)
    }
private fun checkForApkUpdate() {
    val repoApiUrl = "https://api.github.com/repos/nguyencaocuong78-web/ATV-IPTV-Player/releases/latest"
    val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"

    lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val client = okhttp3.OkHttpClient()
            val request = okhttp3.Request.Builder().url(repoApiUrl).build()
            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: return@launch

            val json = org.json.JSONObject(body)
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
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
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
        } catch (_: Exception) {
            // Bỏ qua nếu không có mạng hoặc chưa tạo Release trên GitHub
        }
    }
}

private fun downloadAndInstallApk(apkUrl: String, fileName: String) {
    Toast.makeText(this, "Đang tải file APK về thư mục Download...", Toast.LENGTH_LONG).show()
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        !packageManager.canRequestPackageInstalls()
    ) {
        Toast.makeText(this, "Vui lòng bật quyền Cài đặt ứng dụng không xác định cho app", Toast.LENGTH_LONG).show()
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:$packageName")
        )
        startActivity(intent)
        return
    }
    try {
        val request = android.app.DownloadManager.Request(android.net.Uri.parse(apkUrl))
            .setTitle(fileName)
            .setDescription("Đang tải bản cập nhật ứng dụng")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)

        val downloadManager = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
        val downloadId = downloadManager.enqueue(request)

        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: android.content.Intent?) {
                val id = intent?.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id == downloadId) {
                    unregisterReceiver(this)
                    val apkUri = downloadManager.getUriForDownloadedFile(downloadId)
                    if (apkUri != null) {
                        val installIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(installIntent)
                    }
                }
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE))
        }
    } catch (e: Exception) {
        Toast.makeText(this, "Lỗi tải APK: ${e.message}", Toast.LENGTH_LONG).show()
    }
}
    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }
}

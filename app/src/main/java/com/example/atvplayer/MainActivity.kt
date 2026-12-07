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
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var leftDrawer: LinearLayout
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var rvChannels: RecyclerView
    private lateinit var groupContainer: LinearLayout
    private lateinit var tvNumberInput: TextView
    private lateinit var adapter: ChannelAdapter

    // Link M3U mặc định (Bạn có thể thay bằng link raw GitHub của riêng bạn)
    private val DEFAULT_M3U_URL = "https://raw.githubusercontent.com/nguyencaocuong78-web/ATV-IPTV-Player/refs/heads/main/channels.m3u"

    private var allChannels = listOf<Channel>()
    private var displayedChannels = listOf<Channel>()
    private var currentChannelIndex = 0
    private var currentGroup = "ALL"

    private val favoriteUrls = mutableSetOf<String>()
    private val numberBuffer = StringBuilder()
    private val numberHandler = Handler(Looper.getMainLooper())
    private var subtitleEnabled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedLocale()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        initPlayer()
        loadFavorites()
        fetchChannelsFromRemote(getSavedM3uUrl())
    }

    private fun initViews() {
        playerView = findViewById(R.id.playerView)
        playerView.useController = false // Tắt controller mặc định để dùng D-Pad tùy chỉnh

        leftDrawer = findViewById(R.id.leftChannelDrawer)
        bottomOverlay = findViewById(R.id.bottomControlOverlay)
        rvChannels = findViewById(R.id.rvChannels)
        groupContainer = findViewById(R.id.groupContainer)
        tvNumberInput = findViewById(R.id.tvNumberInput)

        rvChannels.layoutManager = LinearLayoutManager(this)
        adapter = ChannelAdapter(emptyList()) { channel ->
            playChannel(channel)
            hideAllMenus()
        }
        rvChannels.adapter = adapter

        // Các nút ở menu dưới (Mở khi bấm mũi tên Trái)
        findViewById<Button>(R.id.btnSubtitle).setOnClickListener { toggleSubtitle() }
        findViewById<Button>(R.id.btnEpg).setOnClickListener {
            Toast.makeText(this, "EPG: Đang phát trực tiếp", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnFavorite).setOnClickListener { toggleCurrentFavorite() }
        findViewById<Button>(R.id.btnOptions).setOnClickListener { showOptionsDialog() }
    }

    private fun initPlayer() {
        player = ExoPlayer.Builder(this).build()
        playerView.player = player
    }

    private fun fetchChannelsFromRemote(url: String) {
        Toast.makeText(this, getString(R.string.updating), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val list = M3uParser.fetchAndParse(url)
                if (list.isNotEmpty()) {
                    allChannels = list
                    buildGroupTabs()
                    filterChannels("ALL")
                    // Bật app lên hiện danh sách kênh bên trái và phát kênh đầu tiên
                    leftDrawer.visibility = View.VISIBLE
                    rvChannels.post { rvChannels.getChildAt(0)?.requestFocus() }
                    playChannel(allChannels[0])
                    Toast.makeText(this@MainActivity, getString(R.string.updated_success), Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Lỗi tải M3U: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildGroupTabs() {
        groupContainer.removeAllViews()
        val groups = mutableListOf("ALL", "FAV")
        groups.addAll(allChannels.map { it.group }.distinct())

        for (grp in groups) {
            val btn = Button(this).apply {
                text = when (grp) {
                    "ALL" -> getString(R.string.cat_all)
                    "FAV" -> getString(R.string.cat_fav)
                    else -> grp
                }
                textSize = 13f
                isAllCaps = false
                setTextColor(Color.BLACK)
                setBackgroundColor(if (grp == currentGroup) Color.WHITE else Color.TRANSPARENT)
                setOnClickListener { filterChannels(grp) }
            }
            groupContainer.addView(btn)
        }
    }

    private fun filterChannels(group: String) {
        currentGroup = group
        displayedChannels = when (group) {
            "ALL" -> allChannels
            "FAV" -> allChannels.filter { favoriteUrls.contains(it.url) }
            else -> allChannels.filter { it.group == group }
        }
        adapter.updateData(displayedChannels)
    }

    private fun playChannel(channel: Channel) {
    try {
        currentChannelIndex = allChannels.indexOfFirst { it.number == channel.number }.coerceAtLeast(0)
        val mediaItem = MediaItem.fromUri(channel.url)
        player.stop()
        player.clearMediaItems()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = true

        findViewById<TextView>(R.id.tvCurrentNumber).text = String.format("%02d", channel.number)
        findViewById<TextView>(R.id.tvCurrentName).text = channel.name
        findViewById<TextView>(R.id.tvCurrentGroup).text = channel.group
        findViewById<ImageView>(R.id.ivCurrentLogo).load(channel.logo) {
            placeholder(R.drawable.app_logo)
            error(R.drawable.app_logo)
        }
        updateFavoriteButtonText(channel)
    } catch (e: Exception) {
        Toast.makeText(this, "Không phát được kênh: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

    private fun hideAllMenus() {
        leftDrawer.visibility = View.GONE
        bottomOverlay.visibility = View.GONE
    }

    // XỬ LÝ TOÀN BỘ PHÍM BẤM REMOTE ANDROID TV
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val keyCode = event.keyCode

            // 1. Bấm phím số (0 - 9) -> Nhảy tới kênh tương ứng trong danh sách ALL
            if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                val digit = keyCode - KeyEvent.KEYCODE_0
                handleNumberInput(digit)
                return true
            }

            // 2. Bấm OK (DPAD_CENTER hoặc ENTER)
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
                    // Đang xem toàn màn hình -> Ấn lại OK thì hiện danh sách kênh
                    openChannelDrawer()
                    return true
                }
            }

            // 3. Bấm Mũi tên PHẢI -> Hiện danh sách kênh bên trái
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
                    openChannelDrawer()
                    return true
                }
            }

            // 4. Bấm Mũi tên TRÁI -> Hiện menu chức năng bên dưới (Phụ đề, Lịch chiếu, Yêu thích, Tùy chọn)
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
                    bottomOverlay.visibility = View.VISIBLE
                    findViewById<Button>(R.id.btnSubtitle).requestFocus()
                    return true
                }
            }

            // 5. Khi đang xem toàn màn hình: Bấm Lên / Xuống để chuyển kênh nhanh
            if (leftDrawer.visibility == View.GONE && bottomOverlay.visibility == View.GONE) {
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

            // 6. Bấm BACK -> Đóng menu nếu đang mở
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
        }, 1500) // Chờ 1.5 giây sau khi bấm số để chuyển kênh (hỗ trợ kênh 2-3 chữ số)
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
        if (allChannels.isEmpty()) return
        val current = allChannels[currentChannelIndex]
        if (favoriteUrls.contains(current.url)) {
            favoriteUrls.remove(current.url)
        } else {
            favoriteUrls.add(current.url)
        }
        getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .edit().putStringSet("favorites", favoriteUrls).apply()
        updateFavoriteButtonText(current)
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

    // Hộp thoại Tùy chọn: Cập nhật link M3U từ xa & Đổi ngôn ngữ Anh/Việt
    private fun showOptionsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
        }

        val etUrl = EditText(this).apply {
            hint = getString(R.string.enter_m3u_url)
            setText(getSavedM3uUrl())
        }

        val btnUpdate = Button(this).apply {
            text = getString(R.string.btn_update)
        }

        val btnLang = Button(this).apply {
            text = getString(R.string.btn_lang)
        }

        layout.addView(etUrl)
        layout.addView(btnUpdate)
        layout.addView(btnLang)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_options))
            .setView(layout)
            .create()

        btnUpdate.setOnClickListener {
            val newUrl = etUrl.text.toString().trim()
            if (newUrl.isNotEmpty()) {
                getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                    .edit().putString("m3u_url", newUrl).apply()
                fetchChannelsFromRemote(newUrl)
                dialog.dismiss()
            }
        }

        btnLang.setOnClickListener {
            val currentLang = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .getString("lang", "vi")
            val nextLang = if (currentLang == "vi") "en" else "vi"
            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .edit().putString("lang", nextLang).apply()
            dialog.dismiss()
            recreate() // Khởi động lại giao diện để áp dụng ngôn ngữ mới ngay lập tức
        }

        dialog.show()
    }

    private fun getSavedM3uUrl(): String {
        return getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getString("m3u_url", DEFAULT_M3U_URL) ?: DEFAULT_M3U_URL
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

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }
}

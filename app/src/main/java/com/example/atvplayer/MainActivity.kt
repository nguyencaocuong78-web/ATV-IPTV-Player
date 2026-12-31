package com.example.atvplayer

import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import coil.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var playerView: PlayerView
    private lateinit var leftDrawer: LinearLayout
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var rvChannels: VerticalGridView
    private lateinit var groupContainer: LinearLayout
    private lateinit var tvNumberInput: TextView
    private lateinit var tvStreamQuality: TextView
    private lateinit var touchChannelBar: LinearLayout
    private lateinit var adapter: ChannelAdapter

    private lateinit var loaderOverlay: LinearLayout
    private lateinit var tvLoaderStatus: TextView

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkDebounceRunnable: Runnable? = null
    private var isNetworkAvailable = true
    private var pendingNetworkRecoveryChannel: Channel? = null
    private var tvNetworkBanner: TextView? = null

    private var pendingLaunchChannelUrl: String? = null
    private val recentChannelUrls = mutableListOf<String>()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val numberHandler = Handler(Looper.getMainLooper())
    private val tabSwitchHandler = Handler(Looper.getMainLooper())
    private val playHandler = Handler(Looper.getMainLooper())
    private val recoveryHandler = Handler(Looper.getMainLooper())
    private val touchBarHandler = Handler(Looper.getMainLooper())

    private var pendingTabApplyRunnable: Runnable? = null
    private var pendingPlayRunnable: Runnable? = null

    private var isFirstLaunch = true
    private var wasPlayingBeforeBackground = false
    private var resumeChannelOnStart: Channel? = null
    private var isHolidayThemeEnabled = true

    private var isFastScrolling = false
    private var pendingSignalBars: Int? = null

    private fun resolveHolidayThemeDefault(): Boolean {
        val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
        if (prefs.contains("holiday_theme_enabled")) {
            return prefs.getBoolean("holiday_theme_enabled", true)
        }
        val month = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)
        return month == java.util.Calendar.DECEMBER
    }

    private fun themeFocusFillColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#C62828") else Color.parseColor("#1E88E5")

    private fun themeFocusStrokeColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#FFD54F") else Color.WHITE

    private fun themeSelectedFillColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#FFF8E1") else Color.WHITE

    private fun themeSelectedStrokeColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#2E7D32") else Color.parseColor("#1E88E5")

    private fun themeDrawerStrokeColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#88FFD54F") else Color.parseColor("#40FFFFFF")

    private fun themeLoaderStrokeColor(): Int =
        if (isHolidayThemeEnabled) Color.parseColor("#AAFF5252") else Color.parseColor("#66FFFFFF")

    private val hideTouchBarRunnable = Runnable {
        if (!isFinishing && !isDestroyed && ::touchChannelBar.isInitialized) {
            touchChannelBar.visibility = View.GONE
        }
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val playlistRepo by lazy { PlaylistRepository(this) }
    private val updateManager by lazy { UpdateManager(httpClient) }
    private val epgManager by lazy { EpgManager(httpClient) }

    private val playbackController: PlaybackController by lazy {
        PlaybackController(this, httpClient, object : PlaybackController.Listener {
            override fun onPlaybackReady(
                channel: Channel,
                bitrateText: String,
                resolutionText: String,
                signalBars: Int
            ) {
                if (isFinishing || isDestroyed) return
                pendingNetworkRecoveryChannel = null
                wasPlayingBeforeBackground = true
                currentBitrateText = bitrateText
                currentResolutionText = resolutionText
                currentSignalBars = signalBars
                loaderOverlay.visibility = View.GONE
                updateNetworkBanner(true)
                refreshStreamQualityLabel()
                applySignalBarsSafely(signalBars)
            }

            override fun onPlaybackBuffering(channel: Channel) {
                if (isFinishing || isDestroyed) return
                if (activeChannel != null) loaderOverlay.visibility = View.VISIBLE
            }

            override fun onTrackMetadataUpdated(
                bitrateText: String,
                resolutionText: String,
                signalBars: Int
            ) {
                if (isFinishing || isDestroyed) return
                currentBitrateText = bitrateText
                currentResolutionText = resolutionText
                currentSignalBars = signalBars
                refreshStreamQualityLabel()
                applySignalBarsSafely(signalBars)
            }

            override fun onRetryRequested(channel: Channel, attempt: Int, maxRetries: Int) {
                if (isFinishing || isDestroyed) return
                loaderOverlay.visibility = View.VISIBLE
                tvLoaderStatus.text = if (isChineseLang) {
                    "正在重试 ${channel.name} ($attempt/$maxRetries)..."
                } else {
                    "Retrying ${channel.name} ($attempt/$maxRetries)..."
                }
            }

            override fun onAutoSkipRequested(channel: Channel, reason: String, consecutiveSkips: Int) {
                if (isFinishing || isDestroyed) return
                loaderOverlay.visibility = View.VISIBLE
                tvLoaderStatus.text = if (isChineseLang) {
                    "打开失败，切换下一频道..."
                } else {
                    "Failed, switching to next channel..."
                }
                moveToNextChannelAfterError()
            }

            override fun onMaxAutoSkipsReached(reason: String) {
                if (isFinishing || isDestroyed) return
                loaderOverlay.visibility = View.GONE
                Toast.makeText(
                    this@MainActivity,
                    if (isChineseLang) "多个频道连续无法打开" else "Multiple channels failed ($reason)",
                    Toast.LENGTH_SHORT
                ).show()
            }

            override fun onOfflineDetectedDuringPlayback(channel: Channel?) {
                if (isFinishing || isDestroyed) return
                if (pendingNetworkRecoveryChannel == null) {
                    pendingNetworkRecoveryChannel = channel ?: activeChannel
                }
                markOfflineImmediately()
            }
        })
    }

    private val hideBottomOverlayRunnable = Runnable {
        if (!isFinishing && !isDestroyed && bottomOverlay.visibility == View.VISIBLE) {
            bottomOverlay.visibility = View.GONE
        }
    }

    private var allChannels = listOf<Channel>()
    private var displayedChannels = listOf<Channel>()
    private var tabKeys = mutableListOf<String>()
    private var currentTabIndex = 0
    private var currentChannelIndex = 0
    private var activeChannel: Channel? = null
    private var isChineseLang = false
    private var isUpdatingTabSelection = false

    private val favoriteUrls = mutableSetOf<String>()
    private val numberBuffer = StringBuilder()
    private var subtitleEnabled = false

    private var currentResolutionText = ""
    private var currentBitrateText = ""
    private var currentSignalBars = 3

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedLocale()
        isHolidayThemeEnabled = resolveHolidayThemeDefault()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        pendingLaunchChannelUrl = extractChannelUrlFromIntent(intent)
        loadRecentChannels()

        initViews()
        setupLoaderOverlay()
        setupNetworkBanner()
        registerNetworkMonitor()
        setupBackHandler()
        hideAllMenus()
        setupTouchControls()
        playbackController.attachView(playerView) { isNetworkAvailable && isOnlineNow() }
        loadFavorites()

        if (isAndroidTvDevice()) {
            appScope.launch(Dispatchers.IO) {
                try {
                    TvHomeChannelHelper.getOrCreateRecentChannel(applicationContext)
                } catch (_: Exception) {
                }
            }
        }

        fetchChannelsFromRemote(playlistRepo.getActiveM3uUrl())
        updateManager.checkAndPrompt(this, appScope)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = extractChannelUrlFromIntent(intent) ?: return
        pendingLaunchChannelUrl = url
        val target = allChannels.find { it.url == url }
        if (target != null) {
            pendingLaunchChannelUrl = null
            playChannel(target, keepCurrentTab = false, debounceMs = 0L, resetAutoSkipCounter = true)
        }
    }

    private fun extractChannelUrlFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (data.scheme == "atvplayer" && data.host == "channel") {
            return data.getQueryParameter("url")?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun loadRecentChannels() {
        recentChannelUrls.clear()
        recentChannelUrls.addAll(playlistRepo.loadRecentUrls())
    }

    private fun recordRecentChannelAndSyncHome(channel: Channel) {
        val updated = playlistRepo.recordRecentUrl(channel.url)
        recentChannelUrls.clear()
        recentChannelUrls.addAll(updated)

        if (!isAndroidTvDevice() || allChannels.isEmpty()) return
        val byUrl = allChannels.associateBy { it.url }
        val recentList = updated.mapNotNull { byUrl[it] }
        if (recentList.isEmpty()) return

        appScope.launch(Dispatchers.IO) {
            try {
                TvHomeChannelHelper.updateRecentPrograms(applicationContext, recentList)
            } catch (_: Exception) {
            }
        }
    }

    private fun isAndroidTvDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun showTouchChannelBarTemporarily() {
        if (isAndroidTvDevice() || !::touchChannelBar.isInitialized) return
        touchChannelBar.visibility = View.VISIBLE
        touchChannelBar.bringToFront()
        touchChannelBar.elevation = 24f
        touchBarHandler.removeCallbacks(hideTouchBarRunnable)
        touchBarHandler.postDelayed(hideTouchBarRunnable, 5000L)
    }

    private fun toggleTouchChannelBar() {
        if (isAndroidTvDevice() || !::touchChannelBar.isInitialized) return
        if (leftDrawer.visibility == View.VISIBLE || bottomOverlay.visibility == View.VISIBLE) {
            hideAllMenus()
            return
        }
        if (touchChannelBar.visibility == View.VISIBLE) {
            touchBarHandler.removeCallbacks(hideTouchBarRunnable)
            touchChannelBar.visibility = View.GONE
        } else {
            showTouchChannelBarTemporarily()
        }
    }

    private fun setupTouchControls() {
        touchChannelBar = findViewById(R.id.touchChannelBar)
        touchChannelBar.bringToFront()
        touchChannelBar.elevation = 24f

        if (isAndroidTvDevice()) {
            touchChannelBar.visibility = View.GONE
            return
        }

        findViewById<Button>(R.id.btnTouchPrev).setOnClickListener {
            switchChannelByOffset(-1)
            showTouchChannelBarTemporarily()
        }
        findViewById<Button>(R.id.btnTouchNext).setOnClickListener {
            switchChannelByOffset(1)
            showTouchChannelBarTemporarily()
        }
        findViewById<Button>(R.id.btnTouchList).setOnClickListener {
            if (leftDrawer.visibility == View.VISIBLE) {
                hideAllMenus()
            } else {
                openChannelDrawer()
            }
            showTouchChannelBarTemporarily()
        }

        var downX = 0f
        var downY = 0f
        var downTime = 0L
        playerView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    val dt = System.currentTimeMillis() - downTime
                    if (dx < 28f && dy < 28f && dt < 450L) {
                        v.performClick()
                        toggleTouchChannelBar()
                    }
                    true
                }
                else -> false
            }
        }

        showTouchChannelBarTemporarily()
    }

    private fun isOnlineNow(): Boolean {
        val cm = connectivityManager ?: (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).also {
            connectivityManager = it
        }
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            val isPhysical = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            if (isPhysical &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return true
            }
        }
        return false
    }

    private fun markOfflineImmediately() {
        isNetworkAvailable = false
        networkDebounceRunnable?.let { recoveryHandler.removeCallbacks(it) }
        playbackController.cancelRecoveryTimers()
        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        if (pendingNetworkRecoveryChannel == null) {
            pendingNetworkRecoveryChannel = activeChannel
        }
        loaderOverlay.visibility = View.GONE
        updateNetworkBanner(false)
    }

    private fun setupNetworkBanner() {
        val root = findViewById<View>(android.R.id.content) as? ViewGroup ?: return
        val density = resources.displayMetrics.density
        tvNetworkBanner = TextView(this).apply {
            text = if (isChineseLang) "网络已断开 — 等待恢复..." else "No Internet connection — Waiting..."
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = View.GONE
            elevation = 28f
            setPadding(
                (16 * density).toInt(),
                (8 * density).toInt(),
                (16 * density).toInt(),
                (8 * density).toInt()
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(Color.parseColor("#F2B71C1C"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = (20 * density).toInt()
                marginEnd = (20 * density).toInt()
            }
        }
        root.addView(tvNetworkBanner)
    }

    private fun registerNetworkMonitor() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager = cm
        isNetworkAvailable = isOnlineNow()
        updateNetworkBanner(isNetworkAvailable)

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread { scheduleNetworkCheck() }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                runOnUiThread { scheduleNetworkCheck() }
            }

            override fun onUnavailable() {
                runOnUiThread { markOfflineImmediately() }
            }

            override fun onLost(network: Network) {
                runOnUiThread {
                    if (!isOnlineNow()) {
                        markOfflineImmediately()
                    } else {
                        scheduleNetworkCheck()
                    }
                }
            }
        }
        networkCallback = cb

        try {
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: Exception) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, cb)
        }
    }

    private fun scheduleNetworkCheck() {
        networkDebounceRunnable?.let { recoveryHandler.removeCallbacks(it) }
        val task = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            val online = isOnlineNow()
            isNetworkAvailable = online
            updateNetworkBanner(online)

            if (online) {
                val ch = pendingNetworkRecoveryChannel
                val p = playbackController.player()
                if (ch != null && p?.isPlaying != true) {
                    pendingNetworkRecoveryChannel = null
                    loaderOverlay.visibility = View.VISIBLE
                    tvLoaderStatus.text = if (isChineseLang) "正在打开 ${ch.name}..." else "Opening ${ch.name}..."
                    playbackController.retryCurrent()
                }
            } else {
                markOfflineImmediately()
            }
        }
        networkDebounceRunnable = task
        recoveryHandler.postDelayed(task, 2500L)
    }

    private fun updateNetworkBanner(online: Boolean) {
        tvNetworkBanner?.apply {
            text = if (isChineseLang) "网络已断开 — 等待恢复..." else "No Internet connection — Waiting..."
            visibility = if (online) View.GONE else View.VISIBLE
        }
    }

    private fun setupLoaderOverlay() {
        val root = findViewById<View>(android.R.id.content) as? ViewGroup ?: return
        val density = resources.displayMetrics.density

        loaderOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(
                (22 * density).toInt(),
                (16 * density).toInt(),
                (22 * density).toInt(),
                (16 * density).toInt()
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.parseColor("#CC0D1321"))
                setStroke((1.5f * density).toInt(), themeLoaderStrokeColor())
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val progressBar = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(
                (44 * density).toInt(),
                (44 * density).toInt()
            )
        }

        tvLoaderStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * density).toInt()
            }
        }

        loaderOverlay.addView(progressBar)
        loaderOverlay.addView(tvLoaderStatus)
        root.addView(loaderOverlay)
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    private fun handleBackAction(): Boolean {
        if (leftDrawer.visibility == View.VISIBLE || bottomOverlay.visibility == View.VISIBLE) {
            hideAllMenus()
            return true
        }
        showExitConfirmDialog()
        return true
    }

    private fun showExitConfirmDialog() {
        if (isFinishing || isDestroyed) return

        val titleText = if (isChineseLang) "是否退出应用？" else "Do you want to exit the app?"
        val keepText = if (isChineseLang) "继续观看" else "Keep watching"
        val exitText = if (isChineseLang) "退出应用" else "Exit the app"

        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val gap = (12 * density).toInt()
        val radius = 10f * density

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.parseColor("#F2121926"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#55FFFFFF"))
            }
        }

        val tvTitle = TextView(this).apply {
            text = titleText
            textSize = 20f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad)
        }

        fun createActionButton(label: String, isPrimary: Boolean): Button {
            return Button(this).apply {
                text = label
                textSize = 16f
                isAllCaps = false
                isFocusable = true
                isFocusableInTouchMode = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (50 * density).toInt()
                )

                fun renderState(focused: Boolean) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        if (isPrimary) {
                            setColor(if (focused) Color.parseColor("#FFF3EC") else Color.parseColor("#F5D6C6"))
                            setStroke(
                                ((if (focused) 3f else 1.5f) * density).toInt(),
                                if (focused) themeFocusFillColor() else Color.TRANSPARENT
                            )
                        } else {
                            setColor(if (focused) Color.parseColor("#8A94A6") else Color.parseColor("#5F6775"))
                            setStroke(
                                ((if (focused) 3f else 1.5f) * density).toInt(),
                                if (focused) Color.WHITE else Color.TRANSPARENT
                            )
                        }
                    }
                    setTextColor(if (isPrimary) Color.parseColor("#111827") else Color.WHITE)
                    paint.isFakeBoldText = focused || isPrimary
                }

                renderState(false)
                setOnFocusChangeListener { _, hasFocus ->
                    renderState(hasFocus)
                }
            }
        }

        val btnKeep = createActionButton(keepText, isPrimary = true).apply {
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                bottomMargin = gap
            }
        }
        val btnExit = createActionButton(exitText, isPrimary = false)

        container.addView(tvTitle)
        container.addView(btnKeep)
        container.addView(btnExit)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setCancelable(true)
            .create()

        btnKeep.setOnClickListener { dialog.dismiss() }
        btnExit.setOnClickListener {
            dialog.dismiss()
            finishAffinity()
        }
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            btnKeep.requestFocus()
        }
        dialog.show()
    }

    private fun applySignalBarsSafely(bars: Int) {
        if (isFastScrolling) {
            pendingSignalBars = bars
            return
        }
        pendingSignalBars = null
        adapter.updateSignalBars(bars)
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

        val drawerDensity = resources.displayMetrics.density
        leftDrawer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor("#F2090D16"))
            setStroke((1.5f * drawerDensity).toInt(), themeDrawerStrokeColor())
        }
        leftDrawer.layoutParams = leftDrawer.layoutParams.apply {
            width = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        rvChannels.layoutParams = rvChannels.layoutParams.apply {
            width = (380 * drawerDensity).toInt()
        }

        rvChannels.setNumColumns(1)
        rvChannels.itemAnimator = null
        rvChannels.setItemViewCacheSize(24)

        val parentOfGroup = groupContainer.parent
        if (parentOfGroup is LinearLayout && groupContainer.parent !is HorizontalScrollView) {
            val idx = parentOfGroup.indexOfChild(groupContainer)
            if (idx >= 0) {
                parentOfGroup.removeViewAt(idx)
                val hScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    addView(groupContainer)
                }
                parentOfGroup.addView(hScroll, idx)
            }
        }

        adapter = ChannelAdapter(isChineseLang) { channel ->
            playChannel(channel, keepCurrentTab = true, debounceMs = 0L, resetAutoSkipCounter = true)
            hideAllMenus()
        }
        rvChannels.adapter = adapter

        rvChannels.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                isFastScrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                if (!isFastScrolling) {
                    pendingSignalBars?.let { bars ->
                        pendingSignalBars = null
                        adapter.updateSignalBars(bars)
                    }
                }
            }
        })

        styleBottomActionButtons()

        findViewById<Button>(R.id.btnSubtitle).setOnClickListener {
            resetBottomOverlayTimer()
            showAudioSubtitleDialog()
        }
        findViewById<Button>(R.id.btnEpg).setOnClickListener {
            resetBottomOverlayTimer()
            val ch = activeChannel ?: return@setOnClickListener
            val epgUrl = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .getString("epg_url", "").orEmpty()

            if (epgUrl.isBlank()) {
                val grp = GroupLocalization.localize(ch.group, isChineseLang)
                Toast.makeText(this, "EPG: ${ch.name} ($grp) — set epg_url in Options", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            lifecycleScope.launch {
                epgManager.loadIfNeeded(epgUrl)
                val (nowProg, nextProg) = epgManager.getNowAndNext(ch.name)
                val msg = buildString {
                    appendLine(ch.name)
                    appendLine("Now: ${epgManager.formatSlot(nowProg)}")
                    append("Next: ${epgManager.formatSlot(nextProg)}")
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("EPG")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show()
            }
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
                    setColor(if (hasFocus) themeFocusFillColor() else Color.parseColor("#CC1B263B"))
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

    private fun moveToNextChannelAfterError() {
        val list = if (displayedChannels.isNotEmpty()) displayedChannels else allChannels
        if (list.isEmpty()) return
        val base = currentChannelIndex.coerceIn(0, list.size - 1)
        val nextIndex = if (base + 1 < list.size) base + 1 else 0
        playChannel(list[nextIndex], keepCurrentTab = true, debounceMs = 0L, resetAutoSkipCounter = false)
    }

    private fun refreshStreamQualityLabel() {
        val current = activeChannel ?: return
        val timeNow = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val localizedGroup = GroupLocalization.localize(current.group, isChineseLang)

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
                val list = playlistRepo.fetchPlaylist(url)
                if (list.isNotEmpty() && !isFinishing && !isDestroyed) {
                    allChannels = list
                    buildGroupTabs()
                    selectTabByIndex(0, requestFocusOnTab = false, debounceMs = 0L)

                    val launchUrl = pendingLaunchChannelUrl
                    pendingLaunchChannelUrl = null

                    val channelToResume = playlistRepo.resolveResumeChannel(allChannels, launchUrl)
                    playChannel(channelToResume, keepCurrentTab = true, debounceMs = 0L, resetAutoSkipCounter = true)
                    hideAllMenus()
                }
            } catch (e: Exception) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@MainActivity, "M3U error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun buildGroupTabs() {
        pendingTabApplyRunnable?.let { tabSwitchHandler.removeCallbacks(it) }
        groupContainer.removeAllViews()
        tabKeys.clear()
        tabKeys.add("ALL")
        tabKeys.add("FAV")

        val m3uGroups = allChannels
            .map { it.group.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        tabKeys.addAll(m3uGroups)

        val density = resources.displayMetrics.density
        for ((idx, key) in tabKeys.withIndex()) {
            val count = when (key) {
                "ALL" -> allChannels.size
                "FAV" -> allChannels.count { favoriteUrls.contains(it.url) }
                else -> allChannels.count { it.group.trim() == key }
            }
            val displayGroupName = when (key) {
                "ALL" -> getString(R.string.cat_all)
                "FAV" -> getString(R.string.cat_fav)
                else -> GroupLocalization.localize(key, isChineseLang)
            }

            val btn = Button(this).apply {
                tag = idx
                text = "$displayGroupName ($count)"
                textSize = 12.5f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                isFocusable = true
                isFocusableInTouchMode = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setPadding(
                    (16 * density).toInt(),
                    (6 * density).toInt(),
                    (16 * density).toInt(),
                    (6 * density).toInt()
                )
                setOnFocusChangeListener { v, hasFocus ->
                    if (isUpdatingTabSelection) return@setOnFocusChangeListener
                    val focusedIdx = v.tag as? Int ?: return@setOnFocusChangeListener
                    applySingleTabStyle(this, focusedIdx == currentTabIndex, hasFocus)
                }
                setOnClickListener { v ->
                    val clickedIdx = v.tag as? Int ?: idx
                    selectTabByIndex(clickedIdx, requestFocusOnTab = true, debounceMs = 0L)
                }
            }
            groupContainer.addView(btn)
        }
        applyTabHighlight()
    }

    private fun applySingleTabStyle(btn: Button, isSelected: Boolean, hasFocus: Boolean) {
        val density = resources.displayMetrics.density
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 6f * density
            when {
                hasFocus -> {
                    setColor(themeFocusFillColor())
                    setStroke((2.5f * density).toInt(), themeFocusStrokeColor())
                }
                isSelected -> {
                    setColor(themeSelectedFillColor())
                    setStroke((2f * density).toInt(), themeSelectedStrokeColor())
                }
                else -> {
                    setColor(Color.parseColor("#B3161F30"))
                    setStroke((1f * density).toInt(), Color.parseColor("#66FFFFFF"))
                }
            }
        }
        btn.background = shape
        btn.setTextColor(
            if (isSelected && !hasFocus) Color.parseColor("#0D1321") else Color.WHITE
        )
        btn.paint.isFakeBoldText = isSelected || hasFocus
    }

    private fun applyTabHighlight() {
        for (i in 0 until groupContainer.childCount) {
            val child = groupContainer.getChildAt(i) as? Button ?: continue
            applySingleTabStyle(child, i == currentTabIndex, child.hasFocus())
        }
    }

    private fun focusCurrentTab() {
        try {
            if (groupContainer.childCount == 0) return
            val safeIdx = currentTabIndex.coerceIn(0, groupContainer.childCount - 1)
            val tabView = groupContainer.getChildAt(safeIdx) ?: return
            val parentScroll = groupContainer.parent
            if (parentScroll is HorizontalScrollView) {
                parentScroll.post {
                    if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                        parentScroll.scrollTo((tabView.left - 48).coerceAtLeast(0), 0)
                        tabView.requestFocus()
                    }
                }
            } else {
                tabView.requestFocus()
            }
        } catch (_: Exception) {
        }
    }

    private fun selectTabByIndex(
        index: Int,
        requestFocusOnTab: Boolean = false,
        debounceMs: Long = 80L,
        onCommitted: (() -> Unit)? = null
    ) {
        if (tabKeys.isEmpty() || groupContainer.childCount == 0 || isUpdatingTabSelection) return
        isUpdatingTabSelection = true
        try {
            val size = tabKeys.size
            currentTabIndex = ((index % size) + size) % size
            val selectedKey = tabKeys.getOrElse(currentTabIndex) { "ALL" }

            applyTabHighlight()

            val selectedChild = groupContainer.getChildAt(currentTabIndex)
            val parentScroll = groupContainer.parent
            if (selectedChild != null && parentScroll is HorizontalScrollView) {
                parentScroll.post {
                    if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                        val targetScrollX = (selectedChild.left - 48).coerceAtLeast(0)
                        parentScroll.scrollTo(targetScrollX, 0)
                        if (requestFocusOnTab && !selectedChild.hasFocus()) {
                            selectedChild.requestFocus()
                        }
                    }
                }
            }

            pendingTabApplyRunnable?.let { tabSwitchHandler.removeCallbacks(it) }
            val applyListRunnable = Runnable {
                if (isFinishing || isDestroyed) return@Runnable
                displayedChannels = when (selectedKey) {
                    "ALL" -> allChannels
                    "FAV" -> allChannels.filter { favoriteUrls.contains(it.url) }
                    else -> allChannels.filter { it.group.trim() == selectedKey }
                }
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isChineseLang) {
                    if (displayedChannels.isNotEmpty() && !requestFocusOnTab && onCommitted != null) {
                        rvChannels.selectedPosition = 0
                    }
                    onCommitted?.invoke()
                }
            }
            pendingTabApplyRunnable = applyListRunnable

            if (debounceMs > 0L) {
                tabSwitchHandler.postDelayed(applyListRunnable, debounceMs)
            } else {
                applyListRunnable.run()
            }
        } catch (_: Exception) {
        } finally {
            isUpdatingTabSelection = false
        }
    }

    private fun updateBottomChannelInfo(channel: Channel) {
        findViewById<TextView>(R.id.tvCurrentNumber).text = String.format(Locale.US, "%02d", channel.number)
        findViewById<TextView>(R.id.tvCurrentName).text = channel.name
        findViewById<TextView>(R.id.tvCurrentGroup).text =
            GroupLocalization.localize(channel.group, isChineseLang)
        val logoView = findViewById<ImageView>(R.id.ivCurrentLogo)
        val density = resources.displayMetrics.density
        val logoW = (88 * density).toInt()
        val logoH = (36 * density).toInt()
        logoView.layoutParams = logoView.layoutParams.apply {
            width = logoW
            height = logoH
        }
        logoView.minimumWidth = logoW
        logoView.setPadding(3, 2, 3, 2)
        logoView.scaleType = ImageView.ScaleType.FIT_CENTER
        val finalLogoUrl = LogoResolver.resolve(channel).trim()
        if (finalLogoUrl.isNotEmpty()) {
            logoView.load(finalLogoUrl) {
                placeholder(R.drawable.app_logo)
                error(R.drawable.app_logo)
                size(logoW, logoH)
                scale(Scale.FIT)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
            }
        } else {
            logoView.setImageResource(R.drawable.app_logo)
        }
        updateFavoriteButtonText(channel)
        refreshStreamQualityLabel()
    }

    private fun playChannel(
        channel: Channel,
        keepCurrentTab: Boolean = false,
        debounceMs: Long = 0L,
        resetAutoSkipCounter: Boolean = true
    ) {
        try {
            pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
            pendingNetworkRecoveryChannel = null
            activeChannel = channel
            resumeChannelOnStart = channel
            wasPlayingBeforeBackground = true

            val dispIdx = displayedChannels.indexOfFirst { it.url == channel.url }
            currentChannelIndex = if (dispIdx >= 0) {
                dispIdx
            } else {
                allChannels.indexOfFirst { it.number == channel.number }.coerceAtLeast(0)
            }

            if (!keepCurrentTab && tabKeys.isNotEmpty()) {
                val matchedTab = tabKeys.indexOfFirst { it == channel.group.trim() }
                if (matchedTab >= 0) {
                    currentTabIndex = matchedTab
                }
            }

            currentResolutionText = ""
            currentBitrateText = ""
            currentSignalBars = 2

            playlistRepo.saveLastPlayed(channel)
            recordRecentChannelAndSyncHome(channel)

            updateBottomChannelInfo(channel)
            adapter.updateActiveUrl(activeChannel?.url, currentSignalBars)

            val startPlayback = Runnable {
                if (isFinishing || isDestroyed) return@Runnable
                loaderOverlay.visibility = View.VISIBLE
                tvLoaderStatus.text = if (isChineseLang) {
                    "正在打开 ${channel.name}..."
                } else {
                    "Opening ${channel.name}..."
                }
                playbackController.play(channel, resetAutoSkipCounter = resetAutoSkipCounter)
            }
            pendingPlayRunnable = startPlayback

            if (debounceMs > 0L) {
                loaderOverlay.visibility = View.VISIBLE
                tvLoaderStatus.text = if (isChineseLang) "正在打开 ${channel.name}..." else "Opening ${channel.name}..."
                playHandler.postDelayed(startPlayback, debounceMs)
            } else {
                startPlayback.run()
            }

            hideAllMenus()
        } catch (e: Exception) {
            Toast.makeText(this, "Play error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun switchChannelByOffset(offset: Int) {
        val list = if (displayedChannels.isNotEmpty()) displayedChannels else allChannels
        if (list.isEmpty()) return
        val safeBase = currentChannelIndex.coerceIn(0, list.size - 1)
        val newIndex = ((safeBase + offset) % list.size + list.size) % list.size
        playChannel(list[newIndex], keepCurrentTab = true, debounceMs = 250L, resetAutoSkipCounter = true)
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
                val focused = currentFocus
                val focusInTabs = focused is Button && focused.parent === groupContainer

                if (focusInTabs) {
                    val focusedIdx = (focused.tag as? Int) ?: currentTabIndex
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (event.repeatCount > 2) return true
                            selectTabByIndex(focusedIdx - 1, requestFocusOnTab = true, debounceMs = 80L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (event.repeatCount > 2) return true
                            selectTabByIndex(focusedIdx + 1, requestFocusOnTab = true, debounceMs = 80L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            selectTabByIndex(focusedIdx, requestFocusOnTab = true, debounceMs = 0L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (displayedChannels.isNotEmpty()) {
                                rvChannels.selectedPosition = 0
                                rvChannels.requestFocus()
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_BACK -> {
                            hideAllMenus()
                            return true
                        }
                    }
                    return true
                } else {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (event.repeatCount == 0) {
                                selectTabByIndex(currentTabIndex - 1, requestFocusOnTab = false, debounceMs = 0L) {
                                    if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                                        rvChannels.requestFocus()
                                    }
                                }
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (event.repeatCount == 0) {
                                selectTabByIndex(currentTabIndex + 1, requestFocusOnTab = false, debounceMs = 0L) {
                                    if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                                        rvChannels.requestFocus()
                                    }
                                }
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (rvChannels.selectedPosition <= 0 && event.repeatCount == 0) {
                                focusCurrentTab()
                                return true
                            }
                            return super.dispatchKeyEvent(event)
                        }
                        KeyEvent.KEYCODE_BACK -> {
                            hideAllMenus()
                            return true
                        }
                    }
                    return super.dispatchKeyEvent(event)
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
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    return handleBackAction()
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun openChannelDrawer() {
        cancelBottomOverlayTimer()
        bottomOverlay.visibility = View.GONE
        leftDrawer.visibility = View.VISIBLE

        if (tabKeys.isNotEmpty() && activeChannel != null) {
            val currentTabKey = tabKeys.getOrElse(currentTabIndex) { "ALL" }
            if (currentTabKey != "ALL" && currentTabKey != "FAV") {
                val activeGroup = activeChannel?.group?.trim().orEmpty()
                if (activeGroup.isNotEmpty() && activeGroup != currentTabKey) {
                    val matchedTab = tabKeys.indexOfFirst { it == activeGroup }
                    if (matchedTab >= 0) {
                        currentTabIndex = matchedTab
                        applyTabHighlight()
                        displayedChannels = allChannels.filter { it.group.trim() == activeGroup }
                        adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isChineseLang)
                    }
                }
            }
        }

        val posInDisplayed = displayedChannels.indexOfFirst { it.url == activeChannel?.url }
        val targetPos = if (posInDisplayed >= 0) posInDisplayed else 0
        if (displayedChannels.isNotEmpty()) {
            rvChannels.selectedPosition = targetPos
        }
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
                    playChannel(found, keepCurrentTab = false, debounceMs = 0L, resetAutoSkipCounter = true)
                    hideAllMenus()
                } else {
                    Toast.makeText(this, getString(R.string.channel_not_found), Toast.LENGTH_SHORT).show()
                }
            }
        }, 1500)
    }

    private fun showAudioSubtitleDialog() {
        val p = playbackController.player() ?: return
        val tracks = p.currentTracks
        val options = mutableListOf<Pair<String, () -> Unit>>()

        options.add("Subtitles: OFF" to {
            subtitleEnabled = false
            playbackController.setSubtitleEnabled(false)
        })

        for (group in tracks.groups) {
            val type = group.type
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue
            val prefix = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Sub"
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val lang = fmt.language ?: "und"
                val label = fmt.label?.takeIf { it.isNotBlank() } ?: lang
                val marker = if (group.isTrackSelected(i)) " [✓]" else ""
                options.add("$prefix: $label$marker" to {
                    if (type == C.TRACK_TYPE_TEXT) subtitleEnabled = true
                    playbackController.selectTrack(type, group, i)
                })
            }
        }

        val labels = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_subtitle))
            .setItems(labels) { _, which ->
                options.getOrNull(which)?.second?.invoke()
                resetBottomOverlayTimer()
            }
            .show()
    }

    private fun toggleCurrentFavorite() {
        val current = activeChannel ?: return
        if (favoriteUrls.contains(current.url)) {
            favoriteUrls.remove(current.url)
        } else {
            favoriteUrls.add(current.url)
        }
        playlistRepo.saveFavorites(favoriteUrls)
        updateFavoriteButtonText(current)
        buildGroupTabs()
        selectTabByIndex(currentTabIndex, requestFocusOnTab = false, debounceMs = 0L)
    }

    private fun updateFavoriteButtonText(channel: Channel) {
        val isFav = favoriteUrls.contains(channel.url)
        findViewById<Button>(R.id.btnFavorite).text =
            if (isFav) "★ ${getString(R.string.menu_favorite)}" else "☆ ${getString(R.string.menu_favorite)}"
    }

    private fun loadFavorites() {
        favoriteUrls.clear()
        favoriteUrls.addAll(playlistRepo.loadFavorites())
    }

    private fun showOptionsDialog() {
        val density = resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padV = (16 * density).toInt()
        val gap = (10 * density).toInt()
        val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }

        val tvM3uLabel = TextView(this).apply {
            text = if (isChineseLang) "外部 M3U 链接（留空为默认）：" else "Custom M3U URL (empty = default):"
            textSize = 13f
            setPadding(0, 0, 0, gap / 2)
        }

        val etCustomM3u = EditText(this).apply {
            hint = "https://example.com/playlist.m3u"
            setText(playlistRepo.getCustomM3uUrl())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap
            }
        }

        val tvEpgLabel = TextView(this).apply {
            text = if (isChineseLang) "EPG XMLTV 链接：" else "EPG XMLTV URL:"
            textSize = 13f
            setPadding(0, 0, 0, gap / 2)
        }

        val etEpgUrl = EditText(this).apply {
            hint = "https://example.com/epg.xml"
            setText(prefs.getString("epg_url", "").orEmpty())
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
            text = if (isChineseLang) "保存并加载 M3U / EPG" else "Save & Load M3U / EPG"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = gap
            }
        }

        val btnResetDefaultM3u = Button(this).apply {
            text = if (isChineseLang) "恢复默认 M3U" else "Reset Default M3U"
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

        val btnHolidayTheme = Button(this).apply {
            text = if (isChineseLang) {
                if (isHolidayThemeEnabled) "圣诞主题：已开启（点击关闭）" else "圣诞主题：已关闭（点击开启）"
            } else {
                if (isHolidayThemeEnabled) "Christmas Theme: ON (Tap to OFF)" else "Christmas Theme: OFF (Tap to ON)"
            }
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = gap
            }
        }

        layout.addView(tvM3uLabel)
        layout.addView(etCustomM3u)
        layout.addView(tvEpgLabel)
        layout.addView(etEpgUrl)
        layout.addView(btnLoadCustomM3u)
        layout.addView(btnResetDefaultM3u)
        layout.addView(btnReload)
        layout.addView(btnLang)
        layout.addView(btnHolidayTheme)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_options))
            .setView(layout)
            .create()

        btnHolidayTheme.setOnClickListener {
            val nextState = !isHolidayThemeEnabled
            prefs.edit().putBoolean("holiday_theme_enabled", nextState).apply()
            isHolidayThemeEnabled = nextState
            dialog.dismiss()
            recreate()
        }

        btnLoadCustomM3u.setOnClickListener {
            val enteredEpg = etEpgUrl.text.toString().trim()
            prefs.edit().putString("epg_url", enteredEpg).apply()

            val enteredUrl = etCustomM3u.text.toString().trim()
            if (enteredUrl.isEmpty()) {
                playlistRepo.saveCustomM3uUrl("")
                fetchChannelsFromRemote(PlaylistRepository.DEFAULT_M3U_URL)
                dialog.dismiss()
                return@setOnClickListener
            }
            if (!enteredUrl.startsWith("http://", ignoreCase = true) &&
                !enteredUrl.startsWith("https://", ignoreCase = true)
            ) {
                Toast.makeText(
                    this,
                    if (isChineseLang) "请输入以 http:// 或 https:// 开头的链接" else "Please enter a URL starting with http:// or https://",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            playlistRepo.saveCustomM3uUrl(enteredUrl)
            fetchChannelsFromRemote(enteredUrl)
            dialog.dismiss()
        }

        btnResetDefaultM3u.setOnClickListener {
            playlistRepo.saveCustomM3uUrl("")
            etCustomM3u.setText("")
            fetchChannelsFromRemote(PlaylistRepository.DEFAULT_M3U_URL)
            dialog.dismiss()
        }

        btnReload.setOnClickListener {
            fetchChannelsFromRemote(playlistRepo.getActiveM3uUrl())
            dialog.dismiss()
        }

        btnLang.setOnClickListener {
            val currentLang = prefs.getString("lang", "en")
            val nextLang = if (currentLang == "zh") "en" else "zh"
            prefs.edit().putString("lang", nextLang).apply()
            dialog.dismiss()
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(nextLang))
            recreate()
        }

        dialog.show()
    }

    private fun applySavedLocale() {
        val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
        val savedLang = prefs.getString("lang", "en") ?: "en"
        val lang = if (savedLang == "zh") "zh" else "en"
        isChineseLang = lang == "zh"
        val currentTags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (!currentTags.startsWith(lang, ignoreCase = true)) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFirstLaunch) {
            isFirstLaunch = false
            return
        }
        val ch = resumeChannelOnStart ?: activeChannel ?: return
        if (!wasPlayingBeforeBackground) return

        activeChannel = ch
        loaderOverlay.visibility = View.VISIBLE
        tvLoaderStatus.text = if (isChineseLang) "正在打开 ${ch.name}..." else "Opening ${ch.name}..."
        playbackController.play(ch, resetAutoSkipCounter = true)
    }

    override fun onStop() {
        super.onStop()
        val p = playbackController.player()
        wasPlayingBeforeBackground =
            activeChannel != null && (p?.isPlaying == true || p?.playWhenReady == true || loaderOverlay.visibility == View.VISIBLE)
        resumeChannelOnStart = activeChannel

        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        loaderOverlay.visibility = View.GONE
        playbackController.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        networkDebounceRunnable?.let { recoveryHandler.removeCallbacks(it) }
        networkCallback?.let {
            try {
                connectivityManager?.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        networkCallback = null
        cancelBottomOverlayTimer()
        pendingTabApplyRunnable?.let { tabSwitchHandler.removeCallbacks(it) }
        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        overlayHandler.removeCallbacksAndMessages(null)
        numberHandler.removeCallbacksAndMessages(null)
        tabSwitchHandler.removeCallbacksAndMessages(null)
        playHandler.removeCallbacksAndMessages(null)
        recoveryHandler.removeCallbacksAndMessages(null)
        touchBarHandler.removeCallbacksAndMessages(null)
        playbackController.release()
    }
}

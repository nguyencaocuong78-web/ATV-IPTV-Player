import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProperties = Properties().apply {
    val propFile = rootProject.file("keystore.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

val keystoreFileEnv = System.getenv("KEYSTORE_FILE")
    ?: keystoreProperties.getProperty("storeFile")
    ?: "app/keystore.jks"

val keystoreFileCandidate = listOf(
    rootProject.file(keystoreFileEnv),
    project.file(keystoreFileEnv),
    file(keystoreFileEnv)
).firstOrNull { it.exists() }

val storePasswordVal = System.getenv("KEYSTORE_PASSWORD")
    ?: keystoreProperties.getProperty("storePassword")
    ?: ""
val keyAliasVal = System.getenv("KEY_ALIAS")
    ?: keystoreProperties.getProperty("keyAlias")
    ?: ""
val keyPasswordVal = System.getenv("KEY_PASSWORD")
    ?: keystoreProperties.getProperty("keyPassword")
    ?: ""

android {
    namespace = "com.example.atvplayer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.atvplayer"
        minSdk = 21
        targetSdk = 35
        versionCode = 7
        versionName = "1.6"
    }

    signingConfigs {
        create("release") {
            if (keystoreFileCandidate != null && storePasswordVal.isNotEmpty() && keyAliasVal.isNotEmpty()) {
                storeFile = keystoreFileCandidate
                storePassword = storePasswordVal
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal.ifEmpty { storePasswordVal }
            }
        }
    }

    buildTypes {
        release {
            val releaseConfig = signingConfigs.getByName("release")
            if (releaseConfig.storeFile != null) {
                signingConfig = releaseConfig
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.tvprovider:tvprovider:1.1.0")

    // Media3 (ExoPlayer + DASH + HLS + SS + OkHttp + DRM)
    val media3Version = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    // Coil + OkHttp
    implementation("io.coil-kt:coil:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
```[cite: 6]

---

### 2. `Channel.kt`
```kotlin
package com.example.atvplayer

data class Channel(
    val number: Int,
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "General",
    val tvgId: String = "",
    val userAgent: String = "",
    val referrer: String = "",
    val licenseType: String = "",
    val licenseKey: String = "",
    val manifestType: String = "",
    val catchupSource: String = "",
    val headers: Map<String, String> = emptyMap()
)
```[cite: 7]

---

### 3. `M3uParser.kt`
```kotlin
package com.example.atvplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

object M3uParser {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun fetchAndParse(url: String): List<Channel> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url.trim())
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) ATV-Player/1.0")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("HTTP ${response.code}: ${response.message}")
            }
            val content = response.body?.string().orEmpty()
            parse(content)
        }
    }

    fun parseString(content: String): List<Channel> = parse(content)

    fun parse(content: String): List<Channel> {
        if (content.isBlank()) return emptyList()

        val channels = ArrayList<Channel>(256)
        val lines = content.lines()

        var pendingName: String? = null
        var pendingLogo = ""
        var pendingGroup = "General"
        var pendingTvgId = ""
        var pendingCatchupSource = ""
        var pendingManifestType = ""
        var pendingLicenseType = ""
        var pendingLicenseKey = ""
        val pendingHeaders = LinkedHashMap<String, String>()

        fun resetPending() {
            pendingName = null
            pendingLogo = ""
            pendingGroup = "General"
            pendingTvgId = ""
            pendingCatchupSource = ""
            pendingManifestType = ""
            pendingLicenseType = ""
            pendingLicenseKey = ""
            pendingHeaders.clear()
        }

        var channelCounter = 1

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                resetPending()

                val infoPart = line.substringAfter(":", "")
                val commaIdx = infoPart.lastIndexOf(',')
                val rawName = if (commaIdx >= 0) {
                    infoPart.substring(commaIdx + 1).trim().removeSuffix("#").trim()
                } else {
                    "Channel $channelCounter"
                }

                val attrsPart = if (commaIdx >= 0) infoPart.substring(0, commaIdx) else infoPart

                pendingName = rawName.ifEmpty { "Channel $channelCounter" }
                pendingLogo = extractAttribute(attrsPart, "tvg-logo")
                pendingTvgId = extractAttribute(attrsPart, "tvg-id")
                pendingCatchupSource = extractAttribute(attrsPart, "catchup-source")
                val parsedGroup = extractAttribute(attrsPart, "group-title").trim()
                pendingGroup = parsedGroup.ifEmpty { "General" }
                continue
            }

            if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = line.substringAfter(":", "").trim()
                val eqIdx = opt.indexOf('=')
                if (eqIdx > 0) {
                    val key = opt.substring(0, eqIdx).trim().lowercase()
                    val value = opt.substring(eqIdx + 1).trim()
                    when (key) {
                        "http-user-agent" -> pendingHeaders["User-Agent"] = value
                        "http-referrer", "http-referer" -> pendingHeaders["Referer"] = value
                        "http-origin" -> pendingHeaders["Origin"] = value
                        "http-cookie" -> pendingHeaders["Cookie"] = value
                    }
                }
                continue
            }

            if (line.startsWith("#EXTHTTP:", ignoreCase = true)) {
                val jsonRaw = line.substringAfter(":", "").trim()
                parseJsonHeadersInto(jsonRaw, pendingHeaders)
                continue
            }

            if (line.startsWith("#KODIPROP:", ignoreCase = true)) {
                val prop = line.substringAfter(":", "").trim()
                val eqIdx = prop.indexOf('=')
                if (eqIdx > 0) {
                    val key = prop.substring(0, eqIdx).trim().lowercase()
                    val value = prop.substring(eqIdx + 1).trim()
                    when (key) {
                        "inputstream.adaptive.manifest_type" -> pendingManifestType = value
                        "inputstream.adaptive.license_type" -> pendingLicenseType = value
                        "inputstream.adaptive.license_key" -> pendingLicenseKey = value
                        "inputstream.adaptive.stream_headers" -> parsePipeOrQueryHeadersInto(value, pendingHeaders)
                    }
                }
                continue
            }

            if (line.startsWith("#")) {
                if (pendingName != null &&
                    (line.startsWith("#http://", ignoreCase = true) || line.startsWith("#https://", ignoreCase = true))
                ) {
                    resetPending()
                }
                continue
            }

            val rawUrl = line.removeSuffix("#").trim()
            if (rawUrl.startsWith("http://", ignoreCase = true) ||
                rawUrl.startsWith("https://", ignoreCase = true) ||
                rawUrl.startsWith("rtsp://", ignoreCase = true) ||
                rawUrl.startsWith("rtmp://", ignoreCase = true)
            ) {
                val (cleanUrl, pipeHeaders) = splitUrlAndPipeHeaders(rawUrl)
                val mergedHeaders = LinkedHashMap<String, String>().apply {
                    putAll(pendingHeaders)
                    putAll(pipeHeaders)
                }

                val finalName = pendingName ?: "Channel $channelCounter"
                channels.add(
                    Channel(
                        number = channelCounter++,
                        name = finalName,
                        url = cleanUrl,
                        logo = pendingLogo,
                        group = pendingGroup,
                        tvgId = pendingTvgId,
                        userAgent = mergedHeaders["User-Agent"].orEmpty(),
                        referrer = mergedHeaders["Referer"].orEmpty(),
                        licenseType = pendingLicenseType,
                        licenseKey = pendingLicenseKey,
                        manifestType = pendingManifestType,
                        catchupSource = pendingCatchupSource,
                        headers = mergedHeaders
                    )
                )
                resetPending()
            }
        }

        return channels
    }

    private fun splitUrlAndPipeHeaders(rawUrl: String): Pair<String, Map<String, String>> {
        val pipeIdx = rawUrl.indexOf('|')
        if (pipeIdx < 0) return rawUrl to emptyMap()

        val baseUrl = rawUrl.substring(0, pipeIdx).trim()
        val headerPart = rawUrl.substring(pipeIdx + 1).trim()
        val headers = LinkedHashMap<String, String>()
        parsePipeOrQueryHeadersInto(headerPart, headers)
        return baseUrl to headers
    }

    private fun parsePipeOrQueryHeadersInto(raw: String, target: MutableMap<String, String>) {
        if (raw.isBlank()) return
        for (pair in raw.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = normalizeHeaderName(URLDecoder.decode(pair.substring(0, eq).trim(), "UTF-8"))
            val v = pair.substring(eq + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                target[k] = v
            }
        }
    }

    private fun parseJsonHeadersInto(jsonRaw: String, target: MutableMap<String, String>) {
        if (!jsonRaw.startsWith("{")) return
        try {
            val obj = JSONObject(jsonRaw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val value = obj.optString(rawKey, "").trim()
                val k = normalizeHeaderName(rawKey)
                if (k.isNotEmpty() && value.isNotEmpty()) {
                    target[k] = value
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun normalizeHeaderName(raw: String): String = when (raw.lowercase()) {
        "user-agent", "useragent", "http-user-agent" -> "User-Agent"
        "referer", "referrer", "http-referrer", "http-referer" -> "Referer"
        "origin", "http-origin" -> "Origin"
        "cookie", "http-cookie" -> "Cookie"
        else -> raw.trim()
    }

    private fun extractAttribute(text: String, attrName: String): String {
        val pattern = "$attrName=\""
        val start = text.indexOf(pattern, ignoreCase = true)
        if (start < 0) return ""
        val valueStart = start + pattern.length
        val end = text.indexOf('"', startIndex = valueStart)
        if (end < 0) return ""
        return text.substring(valueStart, end).trim()
    }
}
```[cite: 4]

---

### 4. `MainActivity.kt`
```kotlin
package com.example.atvplayer

import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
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
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var leftDrawer: LinearLayout
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var rvChannels: RecyclerView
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

    private val maxRetries = 2
    private val maxAutoSkipChannels = 8
    private val openTimeoutMs = 6500L
    private var retryCount = 0
    private var consecutiveAutoSkips = 0
    private var isFirstLaunch = true
    private var wasPlayingBeforeBackground = false
    private var resumeChannelOnStart: Channel? = null
    private var isHolidayThemeEnabled = true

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

    private val retryRunnable = Runnable {
        val ch = activeChannel ?: return@Runnable
        executePlayChannel(ch, isRetry = true)
    }

    private val autoNextChannelRunnable = Runnable {
        moveToNextChannelAfterError()
    }

    private val openTimeoutRunnable = Runnable {
        onChannelPlaybackError("Timeout")
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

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
        super.onCreate(savedInstanceState)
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
        initPlayer()
        loadFavorites()

        if (isAndroidTvDevice()) {
            appScope.launch(Dispatchers.IO) {
                try {
                    TvHomeChannelHelper.getOrCreateRecentChannel(applicationContext)
                } catch (_: Exception) {
                }
            }
        }

        fetchChannelsFromRemote(getActiveM3uUrl())
        checkForApkUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = extractChannelUrlFromIntent(intent) ?: return
        pendingLaunchChannelUrl = url
        val target = allChannels.find { it.url == url }
        if (target != null) {
            pendingLaunchChannelUrl = null
            consecutiveAutoSkips = 0
            playChannel(target, keepCurrentTab = false, debounceMs = 0L)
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
        val raw = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getString("recent_channel_urls", "")
            .orEmpty()
        recentChannelUrls.clear()
        if (raw.isNotEmpty()) {
            recentChannelUrls.addAll(
                raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            )
        }
    }

    private fun recordRecentChannelAndSyncHome(channel: Channel) {
        recentChannelUrls.remove(channel.url)
        recentChannelUrls.add(0, channel.url)
        while (recentChannelUrls.size > 10) {
            recentChannelUrls.removeAt(recentChannelUrls.lastIndex)
        }
        getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("recent_channel_urls", recentChannelUrls.joinToString("\n"))
            .apply()

        if (!isAndroidTvDevice() || allChannels.isEmpty()) return
        val byUrl = allChannels.associateBy { it.url }
        val recentList = recentChannelUrls.mapNotNull { byUrl[it] }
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
        cancelRecoveryTimers()
        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        retryCount = 0
        consecutiveAutoSkips = 0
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
                val p = player
                if (ch != null && p?.isPlaying != true) {
                    pendingNetworkRecoveryChannel = null
                    retryCount = 0
                    consecutiveAutoSkips = 0
                    executePlayChannel(ch, isRetry = false)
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

    private fun cancelRecoveryTimers() {
        recoveryHandler.removeCallbacks(retryRunnable)
        recoveryHandler.removeCallbacks(autoNextChannelRunnable)
        recoveryHandler.removeCallbacks(openTimeoutRunnable)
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
            val density = resources.displayMetrics.density
            width = (380 * density).toInt()
        }
        rvChannels.isFocusable = true
        rvChannels.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        rvChannels.itemAnimator = null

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

        rvChannels.layoutManager = LinearLayoutManager(this)
        rvChannels.setItemViewCacheSize(20)
        adapter = ChannelAdapter(emptyList(), isChineseLang) { channel ->
            consecutiveAutoSkips = 0
            playChannel(channel, keepCurrentTab = true, debounceMs = 0L)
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
                val grp = GroupLocalization.localize(ch.group, isChineseLang)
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

    private fun createLiveLoadControl(): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                3_000,
                15_000,
                1_500,
                3_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

    private fun initPlayer() {
        if (player != null) return
        val newPlayer = ExoPlayer.Builder(this)
            .setLoadControl(createLiveLoadControl())
            .build()
        player = newPlayer
        playerView.player = newPlayer

        newPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isFinishing || isDestroyed) return
                onChannelPlaybackError(error.errorCodeName)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (isFinishing || isDestroyed) return
                currentSignalBars = when (playbackState) {
                    Player.STATE_READY -> if ((player?.videoFormat?.bitrate ?: 0) >= 2_500_000) 4 else 3
                    Player.STATE_BUFFERING -> 2
                    else -> 1
                }
                if (playbackState == Player.STATE_READY) {
                    cancelRecoveryTimers()
                    pendingNetworkRecoveryChannel = null
                    retryCount = 0
                    consecutiveAutoSkips = 0
                    wasPlayingBeforeBackground = true
                    loaderOverlay.visibility = View.GONE
                    updateNetworkBanner(true)
                } else if (playbackState == Player.STATE_BUFFERING && activeChannel != null) {
                    loaderOverlay.visibility = View.VISIBLE
                }
                refreshStreamQualityLabel()
                adapter.updateSignalBars(currentSignalBars)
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
                adapter.updateSignalBars(currentSignalBars)
            }
        })
    }

    private fun onChannelPlaybackError(reason: String) {
        if (!isNetworkAvailable || !isOnlineNow()) {
            markOfflineImmediately()
            return
        }

        cancelRecoveryTimers()
        val channel = activeChannel ?: return

        if (retryCount < maxRetries) {
            retryCount++
            loaderOverlay.visibility = View.VISIBLE
            tvLoaderStatus.text = if (isChineseLang) {
                "正在重试 ${channel.name} ($retryCount/$maxRetries)..."
            } else {
                "Retrying ${channel.name} ($retryCount/$maxRetries)..."
            }
            recoveryHandler.postDelayed(retryRunnable, 450L)
            return
        }

        consecutiveAutoSkips++
        if (consecutiveAutoSkips >= maxAutoSkipChannels) {
            loaderOverlay.visibility = View.GONE
            consecutiveAutoSkips = 0
            Toast.makeText(
                this,
                if (isChineseLang) "多个频道连续无法打开" else "Multiple channels failed ($reason)",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        loaderOverlay.visibility = View.VISIBLE
        tvLoaderStatus.text = if (isChineseLang) {
            "打开失败，切换下一频道..."
        } else {
            "Failed, switching to next channel..."
        }
        recoveryHandler.postDelayed(autoNextChannelRunnable, 500L)
    }

    private fun moveToNextChannelAfterError() {
        val list = if (displayedChannels.isNotEmpty()) displayedChannels else allChannels
        if (list.isEmpty()) return
        val base = currentChannelIndex.coerceIn(0, list.size - 1)
        val nextIndex = if (base + 1 < list.size) base + 1 else 0
        retryCount = 0
        playChannel(list[nextIndex], keepCurrentTab = true, debounceMs = 0L)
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

    private fun buildMediaSourceForChannel(channel: Channel): MediaSource {
        val mergedHeaders = LinkedHashMap<String, String>().apply {
            putAll(channel.headers)
            if (channel.referrer.isNotBlank() && containsKey("Referer").not()) {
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

        val licenseType = channel.licenseType.trim().lowercase()
        val licenseKey = channel.licenseKey.trim()

        val clearKeyBytes = if (licenseType.contains("clearkey")) {
            resolveClearKeyJsonBytes(licenseKey)
        } else {
            null
        }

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

        val manifestHint = channel.manifestType.trim().lowercase()
        val urlLower = channel.url.lowercase()

        val (mimeType, streamKind) = when {
            manifestHint == "mpd" || urlLower.contains(".mpd") ->
                MimeTypes.APPLICATION_MPD to "DASH"
            manifestHint == "hls" || manifestHint == "m3u8" || urlLower.contains(".m3u8") ->
                MimeTypes.APPLICATION_M3U8 to "HLS"
            manifestHint == "ism" || urlLower.contains(".ism") || urlLower.contains("manifest") ->
                MimeTypes.APPLICATION_SS to "SS"
            else -> null to "AUTO"
        }

        val mediaItem = MediaItem.Builder()
            .setUri(channel.url.trim())
            .apply {
                if (mimeType != null) setMimeType(mimeType)
                if (clearKeyBytes != null) {
                    setDrmConfiguration(
                        MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID).build()
                    )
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
                val list = M3uParser.fetchAndParse(url)
                if (list.isNotEmpty() && !isFinishing && !isDestroyed) {
                    allChannels = list
                    buildGroupTabs()
                    selectTabByIndex(0, requestFocusOnTab = false, debounceMs = 0L)

                    val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                    val lastUrl = prefs.getString("last_channel_url", null)
                    val lastNumber = prefs.getInt("last_channel_number", -1)

                    val launchUrl = pendingLaunchChannelUrl
                    pendingLaunchChannelUrl = null

                    val channelToResume = launchUrl?.let { targetUrl ->
                        allChannels.find { it.url == targetUrl }
                    }
                        ?: allChannels.find { it.url == lastUrl }
                        ?: allChannels.find { it.number == lastNumber }
                        ?: allChannels.first()

                    consecutiveAutoSkips = 0
                    playChannel(channelToResume, keepCurrentTab = true, debounceMs = 0L)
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
        debounceMs: Long = 120L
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
                adapter.updateData(displayedChannels, activeChannel?.url, currentSignalBars, isChineseLang)
                if (displayedChannels.isNotEmpty()) {
                    rvChannels.scrollToPosition(0)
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

    private fun executePlayChannel(channel: Channel, isRetry: Boolean) {
        if (isFinishing || isDestroyed) return
        cancelRecoveryTimers()
        initPlayer()
        val p = player ?: return

        val attemptNum = (retryCount + 1).coerceAtMost(maxRetries)
        loaderOverlay.visibility = View.VISIBLE
        tvLoaderStatus.text = if (isRetry) {
            if (isChineseLang) "正在打开 ${channel.name} ($attemptNum/$maxRetries)..."
            else "Opening ${channel.name} ($attemptNum/$maxRetries)..."
        } else {
            if (isChineseLang) "正在打开 ${channel.name}..."
            else "Opening ${channel.name}..."
        }

        try {
            val mediaSource = buildMediaSourceForChannel(channel)
            p.stop()
            p.clearMediaItems()
            p.setMediaSource(mediaSource)
            p.prepare()
            p.playWhenReady = true
            recoveryHandler.postDelayed(openTimeoutRunnable, openTimeoutMs)
        } catch (e: Exception) {
            onChannelPlaybackError(e.message ?: "Error")
        }
    }

    private fun playChannel(
        channel: Channel,
        keepCurrentTab: Boolean = false,
        debounceMs: Long = 0L
    ) {
        try {
            cancelRecoveryTimers()
            retryCount = 0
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

            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE).edit()
                .putString("last_channel_url", channel.url)
                .putInt("last_channel_number", channel.number)
                .apply()

            recordRecentChannelAndSyncHome(channel)

            updateBottomChannelInfo(channel)
            adapter.updateActiveUrl(activeChannel?.url, currentSignalBars)

            pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
            val startPlayback = Runnable {
                executePlayChannel(channel, isRetry = false)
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
        consecutiveAutoSkips = 0
        val safeBase = currentChannelIndex.coerceIn(0, list.size - 1)
        val newIndex = ((safeBase + offset) % list.size + list.size) % list.size
        playChannel(list[newIndex], keepCurrentTab = true, debounceMs = 250L)
    }

    private fun hideAllMenus() {
        cancelBottomOverlayTimer()
        leftDrawer.visibility = View.GONE
        bottomOverlay.visibility = View.GONE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val keyCode = event.keyCode

            recoveryHandler.removeCallbacks(autoNextChannelRunnable)
            consecutiveAutoSkips = 0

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
                            selectTabByIndex(focusedIdx - 1, requestFocusOnTab = true, debounceMs = 120L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            selectTabByIndex(focusedIdx + 1, requestFocusOnTab = true, debounceMs = 120L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            selectTabByIndex(focusedIdx, requestFocusOnTab = true, debounceMs = 0L)
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (displayedChannels.isNotEmpty()) {
                                rvChannels.scrollToPosition(0)
                                rvChannels.post {
                                    if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                                        rvChannels.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                                            ?: rvChannels.requestFocus()
                                    }
                                }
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
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            focusCurrentTab()
                            return true
                        }
                        KeyEvent.KEYCODE_BACK -> {
                            hideAllMenus()
                            return true
                        }
                    }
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
            rvChannels.scrollToPosition(targetPos)
            rvChannels.post {
                if (!isFinishing && !isDestroyed && leftDrawer.visibility == View.VISIBLE) {
                    val holderView = rvChannels.findViewHolderForAdapterPosition(targetPos)?.itemView
                    if (holderView != null) {
                        holderView.requestFocus()
                    } else {
                        rvChannels.requestFocus()
                    }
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
                    consecutiveAutoSkips = 0
                    playChannel(found, keepCurrentTab = false, debounceMs = 0L)
                    hideAllMenus()
                } else {
                    Toast.makeText(this, getString(R.string.channel_not_found), Toast.LENGTH_SHORT).show()
                }
            }
        }, 1500)
    }

    private fun toggleSubtitle() {
        subtitleEnabled = !subtitleEnabled
        val p = player ?: return
        val params = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitleEnabled)
            .build()
        p.trackSelectionParameters = params
        val btn = findViewById<Button>(R.id.btnSubtitle)
        btn.text = if (subtitleEnabled) "Subtitles: On / 字幕: 开" else getString(R.string.menu_subtitle)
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
        selectTabByIndex(currentTabIndex, requestFocusOnTab = false, debounceMs = 0L)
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
            text = if (isChineseLang) "外部 M3U 链接（留空为默认）：" else "Custom M3U URL (empty = default):"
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
            text = if (isChineseLang) "保存并加载此 M3U" else "Save & Load M3U"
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
            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("holiday_theme_enabled", nextState)
                .apply()
            isHolidayThemeEnabled = nextState
            dialog.dismiss()
            recreate()
        }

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
                    if (isChineseLang) "请输入以 http:// 或 https:// 开头的链接" else "Please enter a URL starting with http:// or https://",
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
                .getString("lang", "en")
            val nextLang = if (currentLang == "zh") "en" else "zh"
            getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
                .edit().putString("lang", nextLang).apply()
            dialog.dismiss()
            recreate()
        }

        dialog.show()
    }

    private fun applySavedLocale() {
        val prefs = getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
        val savedLang = prefs.getString("lang", "en") ?: "en"
        val lang = if (savedLang == "zh") "zh" else "en"
        isChineseLang = lang == "zh"
        val locale = if (lang == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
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
                val request = Request.Builder()
                    .url(repoApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@launch

                    val body = response.body?.string() ?: return@launch
                    val json = JSONObject(body)
                    val latestTag = json.optString("tag_name", "").removePrefix("v").trim()
                    val cleanCurrent = currentVersion.removePrefix("v").trim()

                    val assets = json.optJSONArray("assets")
                    var releaseApkUrl = ""
                    var fallbackApkUrl = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val downloadUrl = asset.optString("browser_download_url", "")
                            val name = asset.optString("name", "").lowercase(Locale.ROOT)
                            if (downloadUrl.endsWith(".apk", ignoreCase = true)) {
                                if (fallbackApkUrl.isEmpty()) fallbackApkUrl = downloadUrl
                                if (name.contains("release") && !name.contains("debug")) {
                                    releaseApkUrl = downloadUrl
                                    break
                                }
                            }
                        }
                    }
                    val apkDownloadUrl = releaseApkUrl.ifEmpty { fallbackApkUrl }

                    if (latestTag.isNotEmpty() && latestTag != cleanCurrent && apkDownloadUrl.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            if (!isFinishing && !isDestroyed) {
                                val dialog = AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Update available ($latestTag)")
                                    .setMessage("Current version: $currentVersion\nDownload and install now?")
                                    .setPositiveButton("Update") { _, _ ->
                                        downloadAndInstallApk(apkDownloadUrl, "ATV-IPTV-Player-$latestTag.apk")
                                    }
                                    .setNegativeButton("Later (10s)", null)
                                    .setCancelable(true)
                                    .create()

                                val autoDismissHandler = Handler(Looper.getMainLooper())
                                var secondsLeft = 10
                                val countdownRunnable = object : Runnable {
                                    override fun run() {
                                        if (isFinishing || isDestroyed || !dialog.isShowing) return
                                        secondsLeft--
                                        if (secondsLeft <= 0) {
                                            try {
                                                dialog.dismiss()
                                            } catch (_: Exception) {
                                            }
                                            return
                                        }
                                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = "Later (${secondsLeft}s)"
                                        autoDismissHandler.postDelayed(this, 1000L)
                                    }
                                }

                                dialog.setOnShowListener {
                                    autoDismissHandler.postDelayed(countdownRunnable, 1000L)
                                }
                                dialog.setOnDismissListener {
                                    autoDismissHandler.removeCallbacksAndMessages(null)
                                }
                                dialog.show()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun downloadAndInstallApk(apkUrl: String, fileName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                this,
                "Please enable Install unknown apps permission",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        val targetDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
        if (!targetDir.exists()) targetDir.mkdirs()

        val apkFile = File(targetDir, fileName)
        if (apkFile.exists()) apkFile.delete()

        Toast.makeText(this, "Downloading update...", Toast.LENGTH_SHORT).show()

        appScope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "ATV-IPTV-Player")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val responseBody = response.body
                    if (!response.isSuccessful || responseBody == null) return@launch

                    responseBody.byteStream().use { input ->
                        apkFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }

                if (!apkFile.exists() || apkFile.length() < 100_000L) return@launch

                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        launchApkInstaller(apkFile)
                    }
                }
            } catch (_: Exception) {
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
                grantUriPermission(
                    resolveInfo.activityInfo.packageName,
                    apkUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            startActivity(installIntent)
        } catch (_: Exception) {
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
        retryCount = 0
        consecutiveAutoSkips = 0
        executePlayChannel(ch, isRetry = false)
    }

    override fun onStop() {
        super.onStop()
        val p = player
        wasPlayingBeforeBackground =
            activeChannel != null && (p?.isPlaying == true || p?.playWhenReady == true || loaderOverlay.visibility == View.VISIBLE)
        resumeChannelOnStart = activeChannel

        cancelRecoveryTimers()
        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        loaderOverlay.visibility = View.GONE
        p?.pause()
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
        cancelRecoveryTimers()
        pendingTabApplyRunnable?.let { tabSwitchHandler.removeCallbacks(it) }
        pendingPlayRunnable?.let { playHandler.removeCallbacks(it) }
        overlayHandler.removeCallbacksAndMessages(null)
        numberHandler.removeCallbacksAndMessages(null)
        tabSwitchHandler.removeCallbacksAndMessages(null)
        playHandler.removeCallbacksAndMessages(null)
        recoveryHandler.removeCallbacksAndMessages(null)
        touchBarHandler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
    }
}
```[cite: 5]

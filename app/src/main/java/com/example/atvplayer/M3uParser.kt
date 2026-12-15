package com.example.atvplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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
        var pendingUserAgent = ""
        var pendingReferrer = ""
        var pendingLicenseType = ""
        var pendingLicenseKey = ""

        fun resetPending() {
            pendingName = null
            pendingLogo = ""
            pendingGroup = "General"
            pendingTvgId = ""
            pendingUserAgent = ""
            pendingReferrer = ""
            pendingLicenseType = ""
            pendingLicenseKey = ""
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
                val parsedGroup = extractAttribute(attrsPart, "group-title").trim()
                pendingGroup = if (parsedGroup.isNotEmpty()) parsedGroup else "General"
                continue
            }

            if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = line.substringAfter(":", "").trim()
                when {
                    opt.startsWith("http-user-agent=", ignoreCase = true) -> {
                        pendingUserAgent = opt.substringAfter("=").trim()
                    }
                    opt.startsWith("http-referrer=", ignoreCase = true) ||
                        opt.startsWith("http-referer=", ignoreCase = true) -> {
                        pendingReferrer = opt.substringAfter("=").trim()
                    }
                }
                continue
            }

            if (line.startsWith("#KODIPROP:", ignoreCase = true)) {
                val prop = line.substringAfter(":", "").trim()
                when {
                    prop.startsWith("inputstream.adaptive.license_type=", ignoreCase = true) -> {
                        pendingLicenseType = prop.substringAfter("=").trim()
                    }
                    prop.startsWith("inputstream.adaptive.license_key=", ignoreCase = true) -> {
                        pendingLicenseKey = prop.substringAfter("=").trim()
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

            val cleanUrl = line.removeSuffix("#").trim()
            if (cleanUrl.startsWith("http://", ignoreCase = true) ||
                cleanUrl.startsWith("https://", ignoreCase = true) ||
                cleanUrl.startsWith("rtsp://", ignoreCase = true) ||
                cleanUrl.startsWith("rtmp://", ignoreCase = true)
            ) {
                val finalName = pendingName ?: "Channel $channelCounter"
                channels.add(
                    Channel(
                        number = channelCounter++,
                        name = finalName,
                        url = cleanUrl,
                        logo = pendingLogo,
                        group = pendingGroup,
                        tvgId = pendingTvgId,
                        userAgent = pendingUserAgent,
                        referrer = pendingReferrer,
                        licenseType = pendingLicenseType,
                        licenseKey = pendingLicenseKey
                    )
                )
                resetPending()
            }
        }

        return channels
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

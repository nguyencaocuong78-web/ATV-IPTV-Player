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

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
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) ATV-Player/1.0")
            .build()

        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            throw Exception("HTTP ${response.code}: ${response.message}")
        }
        val content = response.body?.string().orEmpty()
        parse(content)
    }

    fun parse(content: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        val lines = content.lines()

        var pendingName: String? = null
        var pendingLogo = ""
        var pendingGroup = "General"
        var pendingUserAgent = ""
        var pendingReferrer = ""
        var pendingLicenseType = ""
        var pendingLicenseKey = ""

        fun resetPending() {
            pendingName = null
            pendingLogo = ""
            pendingGroup = "General"
            pendingUserAgent = ""
            pendingReferrer = ""
            pendingLicenseType = ""
            pendingLicenseKey = ""
        }

        var channelCounter = 1

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            // 1. Gặp dòng khai báo kênh mới (#EXTINF:)
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                // Nếu kênh trước đó chưa có URL hợp lệ (do URL bị comment #https://...), bỏ qua kênh trước
                resetPending()

                val infoPart = line.substringAfter(":", "")
                // Tách phần tên kênh sau dấu phẩy cuối cùng (bỏ dấu # thừa ở cuối tên nếu có)
                val commaIdx = infoPart.lastIndexOf(',')
                val rawName = if (commaIdx >= 0) {
                    infoPart.substring(commaIdx + 1).trim().removeSuffix("#").trim()
                } else {
                    "Channel $channelCounter"
                }

                val attrsPart = if (commaIdx >= 0) infoPart.substring(0, commaIdx) else infoPart

                pendingName = rawName.ifEmpty { "Channel $channelCounter" }
                pendingLogo = extractAttribute(attrsPart, "tvg-logo")
                val parsedGroup = extractAttribute(attrsPart, "group-title").trim()
                pendingGroup = if (parsedGroup.isNotEmpty()) parsedGroup else "General"
                continue
            }

            // 2. Đọc các thẻ cấu hình đi kèm kênh (#EXTVLCOPT / #KODIPROP)
            if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = line.substringAfter(":", "").trim()
                when {
                    opt.startsWith("http-user-agent=", ignoreCase = true) -> {
                        pendingUserAgent = opt.substringAfter("=").trim()
                    }
                    opt.startsWith("http-referrer=", ignoreCase = true) -> {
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

            // 3. Nếu dòng bắt đầu bằng '#' (ví dụ #EXTM3U, ##EXTINF, #https://..., #---JAPAN---)
            if (line.startsWith("#")) {
                // Nếu đang chờ URL cho một #EXTINF mà gặp dòng #https:// bị comment tắt -> hủy kênh đang chờ này
                if (pendingName != null && (line.startsWith("#http://", ignoreCase = true) || line.startsWith("#https://", ignoreCase = true))) {
                    resetPending()
                }
                continue
            }

            // 4. Dòng không có '#' ở đầu -> chính là URL luồng phát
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
                        userAgent = pendingUserAgent,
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
        val regex = Regex("""$attrName\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
        return regex.find(text)?.groupValues?.get(1)?.trim().orEmpty()
    }
}

package com.example.atvplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

data class Channel(
    val number: Int,
    val name: String,
    val logo: String,
    val group: String,
    val url: String
)

object M3uParser {
    private val client = OkHttpClient()

    suspend fun fetchAndParse(m3uUrl: String): List<Channel> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(m3uUrl).build()
        val response = client.newCall(request).execute()
        val body = response.body?.string() ?: return@withContext emptyList()
        parseM3uText(body)
    }

    fun parseM3uText(content: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        val lines = content.lines()
        var currentName = ""
        var currentLogo = ""
        var rawGroup = ""
        var index = 1

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith("#EXTINF:")) {
                currentLogo = Regex("""tvg-logo="([^"]*)"""").find(line)?.groupValues?.get(1)?.trim() ?: ""
                rawGroup = Regex("""group-title="([^"]*)"""").find(line)?.groupValues?.get(1)?.trim() ?: ""
                currentName = line.substringAfterLast(",").trim()
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                val resolvedName = currentName.ifBlank { "Channel ${index}" }
                val resolvedGroup = detectCategoryOrRegion(rawGroup, resolvedName, line)
                channels.add(
                    Channel(
                        number = index++,
                        name = resolvedName,
                        logo = currentLogo,
                        group = resolvedGroup,
                        url = line
                    )
                )
                currentName = ""
                currentLogo = ""
                rawGroup = ""
            }
        }
        return channels
    }

    private fun detectCategoryOrRegion(rawGroup: String, name: String, url: String): String {
        val source = "$rawGroup $name $url".lowercase(Locale.ROOT)

        // Nếu file M3U đã có group-title rõ ràng (khác rỗng và khác general/other) thì chuẩn hóa nhẹ hoặc giữ nguyên
        val cleanGroup = rawGroup.trim()
        if (cleanGroup.isNotEmpty() &&
            !cleanGroup.equals("general", ignoreCase = true) &&
            !cleanGroup.equals("uncategorized", ignoreCase = true)
        ) {
            return cleanGroup
        }

        // Tự phân loại theo vùng / quốc gia / thể loại
        return when {
            listOf("nhk", "nippon", "fuji", "tbs", "asahi", "tokyo", "japan", "jp", "bs ", "cs ", "anime").any { source.contains(it) } ->
                if (source.contains("anime")) "Anime / Nhật" else "Nhật Bản"
            listOf("kbs", "mbc", "sbs", "jtbc", "tvn", "korea", "kr", "hàn").any { source.contains(it) } ->
                "Hàn Quốc"
            listOf("cctv", "hunan", "zhejiang", "dragon tv", "china", "cn", "hong kong", "hk", "taiwan", "tw", "trung").any { source.contains(it) } ->
                "Trung Quốc"
            listOf("vtv", "htv", "thvl", "hanoi", "vietnam", "vn", "việt").any { source.contains(it) } ->
                "Việt Nam"
            listOf("sport", "thể thao", "football", "soccer", "nba", "ufc").any { source.contains(it) } ->
                "Thể thao"
            listOf("news", "tin tức", "cnn", "bbc", "nhk world").any { source.contains(it) } ->
                "Tin tức"
            listOf("movie", "film", "phim", "cinema", "hbo").any { source.contains(it) } ->
                "Phim truyện"
            else -> "Khác"
        }
    }
}

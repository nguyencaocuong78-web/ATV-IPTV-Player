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
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun fetchAndParse(m3uUrl: String): List<Channel> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(m3uUrl)
            .header("User-Agent", "Mozilla/5.0")
            .build()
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

        val logoAttrRegexes = listOf(
            Regex("""tvg-logo\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""tvg-icon\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""\blogo\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        )
        val groupRegex = Regex("""group-title\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                var extractedLogo = ""
                for (regex in logoAttrRegexes) {
                    val match = regex.find(line)?.groupValues?.get(1)?.trim().orEmpty()
                    if (match.isNotEmpty()) {
                        extractedLogo = normalizeLogoUrl(match)
                        break
                    }
                }
                currentLogo = extractedLogo
                rawGroup = groupRegex.find(line)?.groupValues?.get(1)?.trim() ?: ""
                currentName = line.substringAfterLast(",").trim()
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                val resolvedName = currentName.ifBlank { "Channel $index" }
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

    private fun normalizeLogoUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim()
        if (cleaned.isEmpty()) return ""
        return if (cleaned.startsWith("//")) "https:$cleaned" else cleaned
    }

    private fun detectCategoryOrRegion(rawGroup: String, name: String, url: String): String {
        val cleanGroup = rawGroup.trim()
        val groupLower = cleanGroup.lowercase(Locale.ROOT)
        val nameAndGroup = "$cleanGroup $name".lowercase(Locale.ROOT)
        val fullSource = "$cleanGroup $name $url".lowercase(Locale.ROOT)

        if (groupLower in listOf("japan", "jp", "japanese", "nhật", "nhật bản")) return "Nhật Bản"
        if (groupLower in listOf("korea", "south korea", "korean", "hàn", "hàn quốc")) return "Hàn Quốc"
        if (groupLower in listOf("china", "chinese", "trung", "trung quốc", "hong kong", "taiwan")) return "Trung Quốc"
        if (groupLower in listOf("vietnam", "viet nam", "việt", "việt nam")) return "Việt Nam"

        if (cleanGroup.isNotEmpty() &&
            groupLower !in listOf("general", "other", "others", "uncategorized", "undefined", "all", "tv", "live")
        ) {
            return cleanGroup
        }

        val japanKeywords = listOf(
            "nhk", "nippon", "ntv", "fuji", "tbs", "asahi", "tv tokyo", "tokyo mx",
            "bs1", "bs2", "bs4", "bs5", "bs6", "bs7", "bs8", "bs11", "bs12", "bs-tbs", "bs fuji", "bs asahi",
            "wowow", "mbs", "ytv", "ktv", "abc tv", "tokai", "chubu", "kansai", "kyushu", "hokkaido",
            "japan", "japanese", "nhật", ".jp/", ".jp:", "jodx", "joax", "jocx", "jorx", "joex", "jotx", "animax", "at-x"
        )
        if (japanKeywords.any { fullSource.contains(it) }) {
            return "Nhật Bản"
        }

        val koreaKeywords = listOf(
            "kbs1", "kbs2", "kbs world", "kbs ", "mbc ", "sbs ", "jtbc", "tvn", "ytn", "mbn", "chosun", "arirang", "korea", "korean", "hàn quốc"
        )
        if (koreaKeywords.any { nameAndGroup.contains(it) }) {
            return "Hàn Quốc"
        }

        val chinaKeywords = listOf(
            "cctv", "cgtn", "hunan", "zhejiang", "jiangsu", "dragon tv", "phoenix", "tvb", "china", "chinese", "trung quốc", "đài loan"
        )
        if (chinaKeywords.any { nameAndGroup.contains(it) }) {
            return "Trung Quốc"
        }

        val vietnamKeywords = listOf(
            "vtv", "htv", "thvl", "vtc", "vtvcab", "antv", "qpvn", "quochoi", "hanoi", "vietnam", "việt nam"
        )
        if (vietnamKeywords.any { nameAndGroup.contains(it) }) {
            return "Việt Nam"
        }

        return when {
            listOf("sport", "thể thao", "football", "soccer", "espn", "fox sports", "bein").any { nameAndGroup.contains(it) } -> "Thể thao"
            listOf("news", "tin tức", "cnn", "bbc", "cnbc", "bloomberg", "al jazeera").any { nameAndGroup.contains(it) } -> "Tin tức"
            listOf("movie", "film", "phim", "cinema", "hbo", "cinemax", "axn").any { nameAndGroup.contains(it) } -> "Phim truyện"
            else -> "Quốc tế"
        }
    }
}

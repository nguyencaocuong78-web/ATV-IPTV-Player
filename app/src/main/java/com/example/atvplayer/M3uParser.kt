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
    val url: String,
    val tvgId: String = "",
    val userAgent: String = "",
    val licenseType: String = "",
    val licenseKey: String = ""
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
        var currentTvgId = ""
        var rawGroup = ""
        var currentUserAgent = ""
        var currentLicenseType = ""
        var currentLicenseKey = ""
        var index = 1

        val logoAttrRegexes = listOf(
            Regex("""tvg-logo\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""tvg-icon\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""\blogo\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        )
        val tvgIdRegex = Regex("""tvg-id\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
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
                currentTvgId = tvgIdRegex.find(line)?.groupValues?.get(1)?.trim().orEmpty()
                rawGroup = groupRegex.find(line)?.groupValues?.get(1)?.trim().orEmpty()
                currentName = line.substringAfterLast(",").trim()
            } else if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = line.removePrefix("#EXTVLCOPT:").trim()
                if (opt.startsWith("http-user-agent=", ignoreCase = true)) {
                    currentUserAgent = opt.substringAfter("=").trim()
                }
            } else if (line.startsWith("#KODIPROP:", ignoreCase = true)) {
                val prop = line.removePrefix("#KODIPROP:").trim()
                when {
                    prop.startsWith("inputstream.adaptive.license_type=", ignoreCase = true) ->
                        currentLicenseType = prop.substringAfter("=").trim().lowercase(Locale.ROOT)
                    prop.startsWith("inputstream.adaptive.license_key=", ignoreCase = true) ->
                        currentLicenseKey = prop.substringAfter("=").trim()
                }
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                val resolvedName = currentName.ifBlank { "Channel $index" }
                val resolvedGroup = detectCategoryOrRegion(
                    rawGroup = rawGroup,
                    name = resolvedName,
                    tvgId = currentTvgId
                )
                channels.add(
                    Channel(
                        number = index++,
                        name = resolvedName,
                        logo = currentLogo,
                        group = resolvedGroup,
                        url = line,
                        tvgId = currentTvgId,
                        userAgent = currentUserAgent,
                        licenseType = currentLicenseType,
                        licenseKey = currentLicenseKey
                    )
                )
                currentName = ""
                currentLogo = ""
                currentTvgId = ""
                rawGroup = ""
                currentUserAgent = ""
                currentLicenseType = ""
                currentLicenseKey = ""
            }
        }
        return channels
    }

    private fun normalizeLogoUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim()
        if (cleaned.isEmpty()) return ""
        return if (cleaned.startsWith("//")) "https:$cleaned" else cleaned
    }

    private fun mapCountryCodeToCanonical(code: String): String? {
        return when (code.lowercase(Locale.ROOT)) {
            "vn" -> "Vietnam"
            "kr" -> "South Korea"
            "jp" -> "Japan"
            "cn" -> "China"
            "tw" -> "Taiwan"
            "hk" -> "Hong Kong"
            "th" -> "Thailand"
            "fr" -> "France"
            "it" -> "Italy"
            "es" -> "Spain"
            "ru" -> "Russia"
            "in" -> "India"
            "uk", "gb" -> "UK"
            "us" -> "USA"
            else -> null
        }
    }

    private fun detectCategoryOrRegion(
        rawGroup: String,
        name: String,
        tvgId: String
    ): String {
        val cleanGroup = rawGroup.trim()
        val groupLower = cleanGroup.lowercase(Locale.ROOT)
        val nameLower = name.lowercase(Locale.ROOT)
        val nameAndGroup = "$cleanGroup $name".lowercase(Locale.ROOT)

        val tvgCountryMatch = Regex("""\.([a-z]{2})(?:@|$)""", RegexOption.IGNORE_CASE)
            .find(tvgId.trim())
            ?.groupValues
            ?.get(1)
        tvgCountryMatch?.let { mapCountryCodeToCanonical(it) }?.let { return it }

        val regionAliases = mapOf(
            "Vietnam" to listOf("vietnam", "viet nam", "vn", "越南", "vtv"),
            "France" to listOf("france", "french", "fr", "法国"),
            "Italy" to listOf("italy", "italian", "it", "意大利"),
            "Spain" to listOf("spain", "spanish", "es", "西班牙"),
            "China" to listOf("china", "chinese", "cn", "中国"),
            "Russia" to listOf("russia", "russian", "ru", "俄罗斯"),
            "Japan" to listOf("japan", "jp", "japanese", "日本"),
            "South Korea" to listOf("korea", "south korea", "korean", "kr", "韩国"),
            "India" to listOf("india", "indian", "hindi", "in", "印度"),
            "Taiwan" to listOf("taiwan", "taiwanese", "tw", "台湾"),
            "Hong Kong" to listOf("hong kong", "hongkong", "hk", "香港"),
            "Thailand" to listOf("thailand", "thai", "th", "泰国"),
            "UK" to listOf("uk", "united kingdom", "britain", "british", "gb", "英国"),
            "USA" to listOf("usa", "united states", "us", "american", "美国")
        )

        for ((canonical, aliases) in regionAliases) {
            if (groupLower in aliases || aliases.any { groupLower.contains(it) }) return canonical
        }

        if (cleanGroup.isNotEmpty() &&
            groupLower !in listOf("general", "other", "others", "uncategorized", "undefined", "all", "tv", "live")
        ) {
            return cleanGroup
        }

        val chinaKeywords = listOf(
            "cctv", "cgtn", "hunan", "zhejiang", "jiangsu", "dragon tv", "phoenix",
            "china", "chinese", "中央", "卫视"
        )
        if (chinaKeywords.any { nameAndGroup.contains(it) }) return "China"

        val koreaExactWords = listOf(
            "kbs1", "kbs2", "kbs world", "mbc", "sbs", "jtbc", "tvn", "ytn", "mbn", "chosun", "arirang", "korea", "korean"
        )
        if (koreaExactWords.any {
                Regex("""\b${Regex.escape(it)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(nameLower)
            }) return "South Korea"

        val japanExactWords = listOf(
            "nhk", "ntv", "fuji", "tbs", "asahi", "wowow", "mbs", "ytv", "ktv",
            "bs1", "bs2", "bs4", "bs5", "bs6", "bs7", "bs8", "bs11", "bs12",
            "jodx", "joax", "jocx", "jorx", "joex", "jotx", "animax", "at-x"
        )
        val japanContains = listOf(
            "nippon", "tv tokyo", "tokyo mx", "bs-tbs", "bs fuji", "bs asahi",
            "abc tv", "tokai", "chubu", "kansai", "kyushu", "hokkaido", "japan", "japanese"
        )
        if (japanContains.any { nameLower.contains(it) } ||
            japanExactWords.any {
                Regex("""\b${Regex.escape(it)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(nameLower)
            }
        ) return "Japan"

        return when {
            listOf("sport", "football", "soccer", "espn", "fox sports", "bein").any { nameAndGroup.contains(it) } -> "Sports"
            listOf("news", "cnn", "bbc", "cnbc", "bloomberg", "al jazeera").any { nameAndGroup.contains(it) } -> "News"
            listOf("movie", "film", "cinema", "hbo", "cinemax", "axn").any { nameAndGroup.contains(it) } -> "Movies"
            else -> "International"
        }
    }
}

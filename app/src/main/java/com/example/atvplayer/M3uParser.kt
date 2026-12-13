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
                    tvgId = currentTvgId,
                    url = line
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
        tvgId: String,
        url: String
    ): String {
        val cleanGroup = rawGroup.trim()
        val groupLower = cleanGroup.lowercase(Locale.ROOT)
        val nameLower = name.lowercase(Locale.ROOT)
        val nameAndGroup = "$cleanGroup $name".lowercase(Locale.ROOT)

        // 1. Ưu tiên mã quốc gia trong tvg-id kiểu "CCTV1.cn@SD" hoặc "NHK.jp@SD"
        val tvgCountryMatch = Regex("""\.([a-z]{2})(?:@|$)""", RegexOption.IGNORE_CASE)
            .find(tvgId.trim())
            ?.groupValues
            ?.get(1)
        tvgCountryMatch?.let { mapCountryCodeToCanonical(it) }?.let { return it }

        // 2. Khớp tên nhóm rõ ràng
        val regionAliases = mapOf(
            "Vietnam" to listOf("vietnam", "viet nam", "việt", "việt nam", "vn", "越南"),
            "France" to listOf("france", "french", "pháp", "fr", "法国"),
            "Italy" to listOf("italy", "italian", "ý", "it", "意大利"),
            "Spain" to listOf("spain", "spanish", "tây ban nha", "es", "西班牙"),
            "China" to listOf("china", "chinese", "trung", "trung quốc", "cn", "中国"),
            "Russia" to listOf("russia", "russian", "nga", "ru", "俄罗斯"),
            "Japan" to listOf("japan", "jp", "japanese", "nhật", "nhật bản", "日本"),
            "South Korea" to listOf("korea", "south korea", "korean", "hàn", "hàn quốc", "kr", "韩国"),
            "India" to listOf("india", "indian", "hindi", "ấn độ", "in", "印度"),
            "Taiwan" to listOf("taiwan", "taiwanese", "đài loan", "tw", "台湾"),
            "Hong Kong" to listOf("hong kong", "hongkong", "hồng kông", "hk", "香港"),
            "Thailand" to listOf("thailand", "thai", "thái lan", "th", "泰国"),
            "UK" to listOf("uk", "united kingdom", "britain", "british", "anh", "gb", "英国"),
            "USA" to listOf("usa", "united states", "us", "american", "mỹ", "美国")
        )

        for ((canonical, aliases) in regionAliases) {
            if (groupLower in aliases) return canonical
        }

        if (cleanGroup.isNotEmpty() &&
            groupLower !in listOf("general", "other", "others", "uncategorized", "undefined", "all", "tv", "live")
        ) {
            return cleanGroup
        }

        // 3. Từ khóa tên kênh Trung Quốc (đặt trước Nhật để tránh nhầm ký tự/từ khóa)
        val chinaKeywords = listOf(
            "cctv", "cgtn", "hunan", "zhejiang", "jiangsu", "dragon tv", "phoenix",
            "anhui", "shandong", "sichuan", "guangdong", "beijing tv", "shanghai tv",
            "china", "chinese", "中央", "卫视"
        )
        if (chinaKeywords.any { nameAndGroup.contains(it) }) return "China"

        val vietnamKeywords = listOf(
            "vtv", "htv", "thvl", "vtc", "vtvcab", "antv", "qpvn", "quochoi", "hanoi", "vietnam", "việt nam"
        )
        if (vietnamKeywords.any { nameAndGroup.contains(it) }) return "Vietnam"

        val koreaKeywords = listOf(
            "kbs1", "kbs2", "kbs world", "mbc", "sbs", "jtbc", "tvn", "ytn", "mbn", "chosun", "arirang", "korea", "korean"
        )
        if (koreaKeywords.any {
                Regex("""\b${Regex.escape(it)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(nameLower)
            }) return "South Korea"

        // 4. Từ khóa kênh Nhật Bản (chỉ kiểm tra trên tên kênh và dùng ranh giới từ cho mã ngắn)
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

        val franceKeywords = listOf("france 24", "france24", "bfm", "cnews", "m6", "tf1", "canal+", "gulli", "lci", "equipe", "arte")
        if (franceKeywords.any { nameAndGroup.contains(it) }) return "France"

        val taiwanKeywords = listOf("taiwan", "ttv", "ctv", "cts", "ftv", "pts", "ebc")
        if (taiwanKeywords.any { nameAndGroup.contains(it) }) return "Taiwan"

        val hkKeywords = listOf("hong kong", "tvb", "rthk", "viu", "hoy")
        if (hkKeywords.any { nameAndGroup.contains(it) }) return "Hong Kong"

        val thaiKeywords = listOf("thailand", "thai", "ch3", "ch7", "thairath", "mcot", "pptv")
        if (thaiKeywords.any { nameAndGroup.contains(it) }) return "Thailand"

        return when {
            listOf("sport", "football", "soccer", "espn", "fox sports", "bein").any { nameAndGroup.contains(it) } -> "Sports"
            listOf("news", "cnn", "bbc", "cnbc", "bloomberg", "al jazeera").any { nameAndGroup.contains(it) } -> "News"
            listOf("movie", "film", "cinema", "hbo", "cinemax", "axn").any { nameAndGroup.contains(it) } -> "Movies"
            else -> "International"
        }
    }
}

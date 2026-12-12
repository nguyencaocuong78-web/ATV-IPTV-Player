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
            "vn" -> "Việt Nam"
            "kr" -> "Hàn Quốc"
            "jp" -> "Nhật Bản"
            "cn" -> "Trung Quốc"
            "tw" -> "Đài Loan"
            "hk" -> "Hồng Kông"
            "th" -> "Thái Lan"
            "fr" -> "Pháp"
            "it" -> "Ý"
            "es" -> "Tây Ban Nha"
            "ru" -> "Nga"
            "in" -> "Ấn Độ"
            "uk", "gb" -> "Anh"
            "us" -> "Mỹ"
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
        val nameAndGroup = "$cleanGroup $name".lowercase(Locale.ROOT)
        val fullSource = "$cleanGroup $name $tvgId $url".lowercase(Locale.ROOT)

        // 1. Ưu tiên nhận diện mã quốc gia từ tvg-id kiểu "ArirangTV.kr@SD" hoặc "France24.fr@English"
        val tvgCountryMatch = Regex("""\.([a-z]{2})(?:@|$)""", RegexOption.IGNORE_CASE)
            .find(tvgId.trim())
            ?.groupValues
            ?.get(1)
        tvgCountryMatch?.let { mapCountryCodeToCanonical(it) }?.let { return it }

        val regionAliases = mapOf(
            "Việt Nam" to listOf("vietnam", "viet nam", "việt", "việt nam", "vn"),
            "Pháp" to listOf("france", "french", "pháp", "fr"),
            "Ý" to listOf("italy", "italian", "ý", "it"),
            "Tây Ban Nha" to listOf("spain", "spanish", "tây ban nha", "es"),
            "Trung Quốc" to listOf("china", "chinese", "trung", "trung quốc", "cn"),
            "Nga" to listOf("russia", "russian", "nga", "ru"),
            "Nhật Bản" to listOf("japan", "jp", "japanese", "nhật", "nhật bản"),
            "Hàn Quốc" to listOf("korea", "south korea", "korean", "hàn", "hàn quốc", "kr"),
            "Ấn Độ" to listOf("india", "indian", "hindi", "ấn độ", "in"),
            "Đài Loan" to listOf("taiwan", "taiwanese", "đài loan", "tw"),
            "Hồng Kông" to listOf("hong kong", "hongkong", "hồng kông", "hk"),
            "Thái Lan" to listOf("thailand", "thai", "thái lan", "th"),
            "Anh" to listOf("uk", "united kingdom", "britain", "british", "anh", "gb"),
            "Mỹ" to listOf("usa", "united states", "us", "american", "mỹ")
        )

        for ((canonical, aliases) in regionAliases) {
            if (groupLower in aliases) return canonical
        }

        if (cleanGroup.isNotEmpty() &&
            groupLower !in listOf("general", "other", "others", "uncategorized", "undefined", "all", "tv", "live")
        ) {
            return cleanGroup
        }

        val vietnamKeywords = listOf(
            "vtv", "htv", "thvl", "vtc", "vtvcab", "antv", "qpvn", "quochoi", "hanoi", "vietnam", "việt nam"
        )
        if (vietnamKeywords.any { nameAndGroup.contains(it) }) return "Việt Nam"

        val koreaKeywords = listOf(
            "kbs1", "kbs2", "kbs world", "kbs ", "mbc ", "sbs ", "jtbc", "tvn", "ytn", "mbn", "chosun", "arirang", "korea", "korean", "hàn quốc"
        )
        if (koreaKeywords.any { nameAndGroup.contains(it) }) return "Hàn Quốc"

        val japanKeywords = listOf(
            "nhk", "nippon", "ntv", "fuji", "tbs", "asahi", "tv tokyo", "tokyo mx",
            "bs1", "bs2", "bs4", "bs5", "bs6", "bs7", "bs8", "bs11", "bs12", "bs-tbs", "bs fuji", "bs asahi",
            "wowow", "mbs", "ytv", "ktv", "abc tv", "tokai", "chubu", "kansai", "kyushu", "hokkaido",
            "japan", "japanese", "nhật", ".jp/", ".jp:", "jodx", "joax", "jocx", "jorx", "joex", "jotx", "animax", "at-x"
        )
        if (japanKeywords.any { fullSource.contains(it) }) return "Nhật Bản"

        val franceKeywords = listOf("france 24", "france24", "bfm", "cnews", "m6", "tf1", "canal+", "gulli", "lci", "equipe", "arte")
        if (franceKeywords.any { nameAndGroup.contains(it) }) return "Pháp"

        val taiwanKeywords = listOf("taiwan", "ttv", "ctv", "cts", "ftv", "pts", "đài loan", "ebc", "set ")
        if (taiwanKeywords.any { nameAndGroup.contains(it) }) return "Đài Loan"

        val hkKeywords = listOf("hong kong", "tvb", "rthk", "viu", "hoy", "hồng kông")
        if (hkKeywords.any { nameAndGroup.contains(it) }) return "Hồng Kông"

        val chinaKeywords = listOf(
            "cctv", "cgtn", "hunan", "zhejiang", "jiangsu", "dragon tv", "phoenix", "china", "chinese", "trung quốc"
        )
        if (chinaKeywords.any { nameAndGroup.contains(it) }) return "Trung Quốc"

        val thaiKeywords = listOf("thailand", "thai", "ch3", "ch7", "thairath", "mcot", "pptv", "thái lan")
        if (thaiKeywords.any { nameAndGroup.contains(it) }) return "Thái Lan"

        return when {
            listOf("sport", "thể thao", "football", "soccer", "espn", "fox sports", "bein").any { nameAndGroup.contains(it) } -> "Thể thao"
            listOf("news", "tin tức", "cnn", "bbc", "cnbc", "bloomberg", "al jazeera").any { nameAndGroup.contains(it) } -> "Tin tức"
            listOf("movie", "film", "phim", "cinema", "hbo", "cinemax", "axn").any { nameAndGroup.contains(it) } -> "Phim truyện"
            else -> "Quốc tế"
        }
    }
}
```[cite: 3]

---

### 2. `LogoResolver.kt`

```kotlin
package com.example.atvplayer

import java.util.Locale

object LogoResolver {
    // Điền URL ảnh logo (.png / .jpg) đã kiểm tra vào đây để tự ghép khi M3U thiếu tvg-logo.
    // Key là mã kênh chuẩn hóa từ tvg-id (bỏ hậu tố .xx@..., chữ thường, chỉ giữ a-z và 0-9).
    private val byNormalizedTvgId: Map<String, String> = mapOf(
        // Ví dụ: "arirangtv" to "https://.../arirang.png"
    )

    private val byNameKeyword: List<Pair<String, String>> = listOf(
        // Ví dụ: "arirang" to "https://.../arirang.png"
    )

    fun resolve(channel: Channel): String {
        val explicitLogo = channel.logo.trim()
        if (explicitLogo.isNotEmpty()) {
            return if (explicitLogo.startsWith("//")) "https:$explicitLogo" else explicitLogo
        }

        val baseId = channel.tvgId
            .substringBefore("@")
            .substringBefore(".")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "")

        if (baseId.isNotEmpty()) {
            byNormalizedTvgId[baseId]?.takeIf { it.isNotBlank() }?.let { return it }
        }

        val lowerName = channel.name.lowercase(Locale.ROOT)
        for ((keyword, url) in byNameKeyword) {
            if (url.isNotBlank() && lowerName.contains(keyword)) {
                return url
            }
        }

        return ""
    }
}

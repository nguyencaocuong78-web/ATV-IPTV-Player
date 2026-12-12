package com.example.atvplayer

import java.util.Locale

object LogoResolver {
    private val byNormalizedTvgId: Map<String, String> = mapOf(
        // Điền URL ảnh logo (.png / .jpg) nếu cần fallback theo tvg-id
    )

    private val byNameKeyword: List<Pair<String, String>> = listOf(
        // Điền URL ảnh logo (.png / .jpg) nếu cần fallback theo tên kênh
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

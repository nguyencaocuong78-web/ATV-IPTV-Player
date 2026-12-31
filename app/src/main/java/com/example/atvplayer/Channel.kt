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

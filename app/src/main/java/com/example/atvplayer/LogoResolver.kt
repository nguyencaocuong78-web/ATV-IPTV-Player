package com.example.atvplayer

object LogoResolver {
    fun resolve(channel: Channel): String {
        val direct = channel.logo.trim()
        if (direct.startsWith("http://", ignoreCase = true) ||
            direct.startsWith("https://", ignoreCase = true)
        ) {
            return direct
        }
        return ""
    }
}

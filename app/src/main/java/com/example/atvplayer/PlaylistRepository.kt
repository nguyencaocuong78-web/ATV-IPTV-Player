package com.example.atvplayer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaylistRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_M3U_URL =
            "https://raw.githubusercontent.com/nguyencaocuong78-web/ATV-IPTV-Player/main/channels.m3u"
        private const val KEY_CUSTOM_M3U_URL = "custom_m3u_url"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_RECENT_URLS = "recent_channel_urls"
        private const val KEY_LAST_URL = "last_channel_url"
        private const val KEY_LAST_NUMBER = "last_channel_number"
    }

    fun getActiveM3uUrl(): String {
        val savedCustom = getCustomM3uUrl()
        return if (savedCustom.isNotEmpty()) savedCustom else DEFAULT_M3U_URL
    }

    fun getCustomM3uUrl(): String =
        prefs.getString(KEY_CUSTOM_M3U_URL, "")?.trim().orEmpty()

    fun saveCustomM3uUrl(url: String) {
        prefs.edit().putString(KEY_CUSTOM_M3U_URL, url.trim()).apply()
    }

    suspend fun fetchPlaylist(url: String = getActiveM3uUrl()): List<Channel> =
        withContext(Dispatchers.IO) {
            M3uParser.fetchAndParse(url)
        }

    fun loadFavorites(): MutableSet<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toMutableSet() ?: mutableSetOf()

    fun saveFavorites(favorites: Set<String>) {
        prefs.edit().putStringSet(KEY_FAVORITES, favorites.toSet()).apply()
    }

    fun loadRecentUrls(): MutableList<String> {
        val raw = prefs.getString(KEY_RECENT_URLS, "").orEmpty()
        if (raw.isEmpty()) return mutableListOf()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    }

    fun recordRecentUrl(url: String, maxSize: Int = 10): List<String> {
        val list = loadRecentUrls()
        list.remove(url)
        list.add(0, url)
        while (list.size > maxSize) {
            list.removeAt(list.lastIndex)
        }
        prefs.edit().putString(KEY_RECENT_URLS, list.joinToString("\n")).apply()
        return list
    }

    fun saveLastPlayed(channel: Channel) {
        prefs.edit()
            .putString(KEY_LAST_URL, channel.url)
            .putInt(KEY_LAST_NUMBER, channel.number)
            .apply()
    }

    fun resolveResumeChannel(allChannels: List<Channel>, launchUrl: String?): Channel {
        val lastUrl = prefs.getString(KEY_LAST_URL, null)
        val lastNumber = prefs.getInt(KEY_LAST_NUMBER, -1)
        return launchUrl?.let { target -> allChannels.find { it.url == target } }
            ?: allChannels.find { it.url == lastUrl }
            ?: allChannels.find { it.number == lastNumber }
            ?: allChannels.first()
    }
}

package com.example.atvplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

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
        var currentGroup = "General"
        var index = 1

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith("#EXTINF:")) {
                currentLogo = Regex("""tvg-logo="([^"]*)"""").find(line)?.groupValues?.get(1) ?: ""
                currentGroup = Regex("""group-title="([^"]*)"""").find(line)?.groupValues?.get(1)
                    ?.ifBlank { "General" } ?: "General"
                currentName = line.substringAfterLast(",").trim()
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                channels.add(
                    Channel(
                        number = index++,
                        name = currentName.ifBlank { "Channel ${index - 1}" },
                        logo = currentLogo,
                        group = currentGroup,
                        url = line
                    )
                )
                currentName = ""
                currentLogo = ""
                currentGroup = "General"
            }
        }
        return channels
    }
}

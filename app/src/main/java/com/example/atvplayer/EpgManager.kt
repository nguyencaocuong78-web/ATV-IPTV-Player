package com.example.atvplayer

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class EpgProgramme(
    val channelId: String,
    val title: String,
    val startMillis: Long,
    val stopMillis: Long
)

class EpgManager(private val httpClient: OkHttpClient) {

    private var cachedUrl: String? = null
    private var cachedAtMillis: Long = 0L
    private var programmesByChannel: Map<String, List<EpgProgramme>> = emptyMap()

    private val xmltvFormats = listOf(
        "yyyyMMddHHmmss Z",
        "yyyyMMddHHmmss",
        "yyyyMMddHHmm Z"
    )

    suspend fun loadIfNeeded(epgUrl: String, forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        val cleanUrl = epgUrl.trim()
        if (cleanUrl.isEmpty()) return@withContext

        val now = System.currentTimeMillis()
        val cacheValid = !forceRefresh &&
            cachedUrl == cleanUrl &&
            programmesByChannel.isNotEmpty() &&
            (now - cachedAtMillis) < 6 * 60 * 60 * 1000L
        if (cacheValid) return@withContext

        try {
            val req = Request.Builder().url(cleanUrl).build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext
                val stream = res.body?.byteStream() ?: return@withContext
                val parsed = parseXmltv(stream)
                programmesByChannel = parsed
                cachedUrl = cleanUrl
                cachedAtMillis = now
            }
        } catch (_: Exception) {
        }
    }

    fun getNowAndNext(channelId: String?, nowMillis: Long = System.currentTimeMillis()): Pair<EpgProgramme?, EpgProgramme?> {
        val key = channelId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (key.isEmpty()) return null to null
        val list = programmesByChannel[key].orEmpty()
        if (list.isEmpty()) return null to null

        val current = list.firstOrNull { nowMillis in it.startMillis until it.stopMillis }
        val next = if (current != null) {
            list.firstOrNull { it.startMillis >= current.stopMillis }
        } else {
            list.firstOrNull { it.startMillis > nowMillis }
        }
        return current to next
    }

    fun formatSlot(prog: EpgProgramme?): String {
        if (prog == null) return "--"
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return "${fmt.format(Date(prog.startMillis))}-${fmt.format(Date(prog.stopMillis))} ${prog.title}"
    }

    private fun parseXmltv(input: java.io.InputStream): Map<String, List<EpgProgramme>> {
        val map = linkedMapOf<String, MutableList<EpgProgramme>>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "programme") {
                val chId = parser.getAttributeValue(null, "channel")?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val start = parseXmltvTime(parser.getAttributeValue(null, "start"))
                val stop = parseXmltvTime(parser.getAttributeValue(null, "stop"))
                var title = ""

                while (!(event == XmlPullParser.END_TAG && parser.name == "programme")) {
                    if (event == XmlPullParser.START_TAG && parser.name == "title") {
                        title = parser.nextText().trim()
                    }
                    event = parser.next()
                }

                if (chId.isNotEmpty() && start > 0L && title.isNotEmpty()) {
                    val end = if (stop > start) stop else start + 30 * 60 * 1000L
                    map.getOrPut(chId) { mutableListOf() }
                        .add(EpgProgramme(chId, title, start, end))
                }
            }
            event = parser.next()
        }

        map.values.forEach { it.sortBy { p -> p.startMillis } }
        return map
    }

    private fun parseXmltvTime(raw: String?): Long {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return 0L
        for (pattern in xmltvFormats) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                    if (!pattern.endsWith("Z")) {
                        timeZone = TimeZone.getDefault()
                    }
                }
                val date = fmt.parse(value)
                if (date != null) return date.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}

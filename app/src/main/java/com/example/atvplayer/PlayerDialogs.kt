package com.example.atvplayer

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.media3.common.C
import kotlinx.coroutines.launch

object PlayerDialogs {

    fun showAudioSubtitle(
        context: Context,
        playbackController: PlaybackController,
        subtitleEnabled: Boolean,
        onSubtitleStateChanged: (Boolean) -> Unit,
        onDismissed: () -> Unit
    ) {
        val player = playbackController.player() ?: return
        val tracks = player.currentTracks
        val options = mutableListOf<Pair<String, () -> Unit>>()

        options.add("Subtitles: OFF" to {
            onSubtitleStateChanged(false)
            playbackController.setSubtitleEnabled(false)
        })

        for (group in tracks.groups) {
            val type = group.type
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue
            val prefix = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Sub"
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val lang = fmt.language ?: "und"
                val label = fmt.label?.takeIf { it.isNotBlank() } ?: lang
                val marker = if (group.isTrackSelected(i)) " [✓]" else ""
                options.add("$prefix: $label$marker" to {
                    if (type == C.TRACK_TYPE_TEXT) onSubtitleStateChanged(true)
                    playbackController.selectTrack(type, group, i)
                })
            }
        }

        val labels = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.menu_subtitle))
            .setItems(labels) { _, which ->
                options.getOrNull(which)?.second?.invoke()
                onDismissed()
            }
            .setOnCancelListener { onDismissed() }
            .show()
    }

    fun showEpg(
        context: Context,
        lifecycleScope: LifecycleCoroutineScope,
        epgManager: EpgManager,
        channel: Channel?,
        isChineseLang: Boolean,
        onDismissed: () -> Unit
    ) {
        val ch = channel ?: run {
            onDismissed()
            return
        }
        val epgUrl = context.getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)
            .getString("epg_url", "").orEmpty()

        if (epgUrl.isBlank()) {
            val grp = GroupLocalization.localize(ch.group, isChineseLang)
            Toast.makeText(context, "EPG: ${ch.name} ($grp) — set epg_url in Options", Toast.LENGTH_SHORT).show()
            onDismissed()
            return
        }

        lifecycleScope.launch {
            epgManager.loadIfNeeded(epgUrl)
            val (nowProg, nextProg) = epgManager.getNowAndNext(ch.name)
            val msg = buildString {
                appendLine(ch.name)
                appendLine("Now: ${epgManager.formatSlot(nowProg)}")
                append("Next: ${epgManager.formatSlot(nextProg)}")
            }
            AlertDialog.Builder(context)
                .setTitle("EPG")
                .setMessage(msg)
                .setPositiveButton("OK") { _, _ -> onDismissed() }
                .setOnCancelListener { onDismissed() }
                .show()
        }
    }

    interface OptionsCallbacks {
        fun onLoadPlaylist(url: String)
        fun onReloadCurrent()
        fun onToggleLanguage(nextLang: String)
        fun onToggleHolidayTheme(nextEnabled: Boolean)
    }

    fun showOptions(
        context: Context,
        playlistRepo: PlaylistRepository,
        isChineseLang: Boolean,
        isHolidayThemeEnabled: Boolean,
        callbacks: OptionsCallbacks
    ) {
        val density = context.resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padV = (16 * density).toInt()
        val gap = (10 * density).toInt()
        val prefs = context.getSharedPreferences("atv_prefs", Context.MODE_PRIVATE)

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }

        val tvM3uLabel = TextView(context).apply {
            text = if (isChineseLang) "外部 M3U 链接（留空为默认）：" else "Custom M3U URL (empty = default):"
            textSize = 13f
            setPadding(0, 0, 0, gap / 2)
        }

        val etCustomM3u = EditText(context).apply {
            hint = "https://example.com/playlist.m3u"
            setText(playlistRepo.getCustomM3uUrl())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }

        val tvEpgLabel = TextView(context).apply {
            text = if (isChineseLang) "EPG XMLTV 链接：" else "EPG XMLTV URL:"
            textSize = 13f
            setPadding(0, 0, 0, gap / 2)
        }

        val etEpgUrl = EditText(context).apply {
            hint = "https://example.com/epg.xml"
            setText(prefs.getString("epg_url", "").orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }

        val btnLoadCustomM3u = Button(context).apply {
            text = if (isChineseLang) "保存并加载 M3U / EPG" else "Save & Load M3U / EPG"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }

        val btnResetDefaultM3u = Button(context).apply {
            text = if (isChineseLang) "恢复默认 M3U" else "Reset Default M3U"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap * 2 }
        }

        val btnReload = Button(context).apply {
            text = context.getString(R.string.btn_reload)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }

        val btnLang = Button(context).apply {
            text = context.getString(R.string.btn_lang)
            isAllCaps = false
        }

        val btnHolidayTheme = Button(context).apply {
            text = if (isChineseLang) {
                if (isHolidayThemeEnabled) "圣诞主题：已开启（点击关闭）" else "圣诞主题：已关闭（点击开启）"
            } else {
                if (isHolidayThemeEnabled) "Christmas Theme: ON (Tap to OFF)" else "Christmas Theme: OFF (Tap to ON)"
            }
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = gap }
        }

        layout.addView(tvM3uLabel)
        layout.addView(etCustomM3u)
        layout.addView(tvEpgLabel)
        layout.addView(etEpgUrl)
        layout.addView(btnLoadCustomM3u)
        layout.addView(btnResetDefaultM3u)
        layout.addView(btnReload)
        layout.addView(btnLang)
        layout.addView(btnHolidayTheme)

        val dialog = AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.menu_options))
            .setView(layout)
            .create()

        btnHolidayTheme.setOnClickListener {
            val nextState = !isHolidayThemeEnabled
            prefs.edit().putBoolean("holiday_theme_enabled", nextState).apply()
            dialog.dismiss()
            callbacks.onToggleHolidayTheme(nextState)
        }

        btnLoadCustomM3u.setOnClickListener {
            val enteredEpg = etEpgUrl.text.toString().trim()
            prefs.edit().putString("epg_url", enteredEpg).apply()

            val enteredUrl = etCustomM3u.text.toString().trim()
            if (enteredUrl.isEmpty()) {
                playlistRepo.saveCustomM3uUrl("")
                dialog.dismiss()
                callbacks.onLoadPlaylist(PlaylistRepository.DEFAULT_M3U_URL)
                return@setOnClickListener
            }
            if (!enteredUrl.startsWith("http://", ignoreCase = true) &&
                !enteredUrl.startsWith("https://", ignoreCase = true)
            ) {
                Toast.makeText(
                    context,
                    if (isChineseLang) "请输入以 http:// 或 https:// 开头的链接" else "Please enter a URL starting with http:// or https://",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            playlistRepo.saveCustomM3uUrl(enteredUrl)
            dialog.dismiss()
            callbacks.onLoadPlaylist(enteredUrl)
        }

        btnResetDefaultM3u.setOnClickListener {
            playlistRepo.saveCustomM3uUrl("")
            etCustomM3u.setText("")
            dialog.dismiss()
            callbacks.onLoadPlaylist(PlaylistRepository.DEFAULT_M3U_URL)
        }

        btnReload.setOnClickListener {
            dialog.dismiss()
            callbacks.onReloadCurrent()
        }

        btnLang.setOnClickListener {
            val currentLang = prefs.getString("lang", "en")
            val nextLang = if (currentLang == "zh") "en" else "zh"
            prefs.edit().putString("lang", nextLang).apply()
            dialog.dismiss()
            callbacks.onToggleLanguage(nextLang)
        }

        dialog.show()
    }
}

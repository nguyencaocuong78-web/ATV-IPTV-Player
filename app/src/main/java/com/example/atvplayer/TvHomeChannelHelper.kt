package com.example.atvplayer

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.tvprovider.media.tv.Channel as TvChannel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat

object TvHomeChannelHelper {

    private const val PREFS_NAME = "atv_tv_channel_prefs"
    private const val KEY_CHANNEL_ID = "home_channel_id"
    private const val KEY_RECENT_URLS = "recent_urls_order"
    private const val MAX_RECENT = 10

    fun getOrCreateRecentChannel(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getLong(KEY_CHANNEL_ID, -1L)
        if (savedId != -1L) {
            return savedId
        }

        val channel = TvChannel.Builder()
            .setType(TvContractCompat.Channels.TYPE_PREVIEW)
            .setDisplayName("Kênh vừa xem")
            .setAppLinkIntentUri(Uri.parse("atvplayer://open"))
            .build()

        val uri = context.contentResolver.insert(
            TvContractCompat.Channels.CONTENT_URI,
            channel.toContentValues()
        ) ?: return -1L

        val channelId = ContentUris.parseId(uri)
        prefs.edit().putLong(KEY_CHANNEL_ID, channelId).apply()

        // Đề nghị hệ thống cho hiển thị mặc định ra màn hình chính
        TvContractCompat.requestChannelBrowsable(context, channelId)
        return channelId
    }

    fun updateRecentPrograms(context: Context, recentChannels: List<Channel>) {
        val channelId = getOrCreateRecentChannel(context)
        if (channelId == -1L) return

        val resolver = context.contentResolver
        // Xóa danh sách cũ trong hàng để cập nhật lại đúng thứ tự mới nhất
        resolver.delete(
            TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
            null,
            null
        )

        recentChannels.take(MAX_RECENT).forEachIndexed { index, ch ->
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("atvplayer://channel?url=${Uri.encode(ch.url)}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

            val logoUrl = LogoResolver.resolve(ch).trim()
            val builder = PreviewProgram.Builder()
                .setChannelId(channelId)
                .setType(TvContractCompat.PreviewPrograms.TYPE_CHANNEL)
                .setTitle(ch.name)
                .setDescription(ch.group)
                .setWeight(MAX_RECENT - index)
                .setIntent(intent)

            if (logoUrl.isNotEmpty()) {
                builder.setPosterArtUri(Uri.parse(logoUrl))
                builder.setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
            }

            resolver.insert(
                TvContractCompat.PreviewPrograms.CONTENT_URI,
                builder.build().toContentValues()
            )
        }
    }
}

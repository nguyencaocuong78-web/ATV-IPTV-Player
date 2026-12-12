package com.example.atvplayer

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.size.Scale

class ChannelAdapter(
    private var items: List<Channel>,
    private var isEnglish: Boolean = false,
    private val onItemClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private var playingUrl: String? = null
    private var signalBars: Int = 3

    fun updateData(
        newItems: List<Channel>,
        activeUrl: String?,
        bars: Int = signalBars,
        english: Boolean = isEnglish
    ) {
        items = newItems
        playingUrl = activeUrl
        signalBars = bars
        isEnglish = english
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val channel = items[position]
        holder.tvNumber.text = String.format("%02d", channel.number)
        holder.tvName.text = channel.name
        holder.tvGroupTag.text = GroupLocalization.localize(channel.group, isEnglish)

        val density = holder.itemView.resources.displayMetrics.density
        holder.ivLogo.adjustViewBounds = true
        holder.ivLogo.layoutParams = holder.ivLogo.layoutParams.apply {
            width = (76 * density).toInt()
            height = (32 * density).toInt()
        }
        holder.ivLogo.minimumWidth = (76 * density).toInt()
        holder.ivLogo.setPadding(2, 2, 2, 2)
        holder.ivLogo.scaleType = ImageView.ScaleType.FIT_CENTER

        val finalLogoUrl = LogoResolver.resolve(channel)
        if (finalLogoUrl.isNotEmpty()) {
            holder.ivLogo.load(finalLogoUrl) {
                placeholder(R.drawable.app_logo)
                error(R.drawable.app_logo)
                scale(Scale.FIT)
            }
        } else {
            holder.ivLogo.setImageResource(R.drawable.app_logo)
        }

        val isPlaying = channel.url == playingUrl
        val barsForItem = if (isPlaying) signalBars else 3
        holder.tvSignal.text = when (barsForItem) {
            4 -> "▂▄▆█"
            3 -> "▂▄▆ "
            2 -> "▂▄  "
            else -> "▂   "
        }
        holder.tvSignal.setTextColor(
            when (barsForItem) {
                4 -> Color.parseColor("#00E676")
                3 -> Color.parseColor("#66BB6A")
                2 -> Color.parseColor("#FFA726")
                else -> Color.parseColor("#EF5350")
            }
        )

        holder.tvName.setTextColor(
            if (isPlaying) Color.parseColor("#80D8FF") else Color.WHITE
        )
        holder.tvNumber.setTextColor(
            if (isPlaying) Color.parseColor("#80D8FF") else Color.parseColor("#E0F7FA")
        )

        holder.itemView.setOnClickListener { onItemClick(channel) }
    }

    override fun getItemCount(): Int = items.size

    class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvNumber: TextView = itemView.findViewById(R.id.tvChannelNumber)
        val ivLogo: ImageView = itemView.findViewById(R.id.ivChannelLogo)
        val tvName: TextView = itemView.findViewById(R.id.tvChannelName)
        val tvSignal: TextView = itemView.findViewById(R.id.tvSignal)
        val tvGroupTag: TextView = itemView.findViewById(R.id.tvGroupTag)
    }
}

object GroupLocalization {
    private val viToEnMap = mapOf(
        "Việt Nam" to "Vietnam",
        "Nhật Bản" to "Japan",
        "Hàn Quốc" to "South Korea",
        "Trung Quốc" to "China",
        "Đài Loan" to "Taiwan",
        "Hồng Kông" to "Hong Kong",
        "Thái Lan" to "Thailand",
        "Pháp" to "France",
        "Ý" to "Italy",
        "Tây Ban Nha" to "Spain",
        "Nga" to "Russia",
        "Ấn Độ" to "India",
        "Anh" to "UK",
        "Mỹ" to "USA",
        "Thể thao" to "Sports",
        "Tin tức" to "News",
        "Phim truyện" to "Movies",
        "Quốc tế" to "International"
    )

    private val enToViMap = viToEnMap.entries.associate { (vi, en) -> en.lowercase() to vi } + mapOf(
        "japanese" to "Nhật Bản",
        "vietnamese" to "Việt Nam",
        "korean" to "Hàn Quốc",
        "chinese" to "Trung Quốc",
        "thai" to "Thái Lan",
        "french" to "Pháp",
        "italian" to "Ý",
        "spanish" to "Tây Ban Nha",
        "russian" to "Nga",
        "hindi" to "Ấn Độ",
        "indian" to "Ấn Độ",
        "movie" to "Phim truyện",
        "sport" to "Thể thao"
    )

    fun localize(rawGroup: String, isEnglish: Boolean): String {
        val trimmed = rawGroup.trim()
        if (trimmed.isEmpty()) return trimmed
        return if (isEnglish) {
            viToEnMap[trimmed] ?: trimmed
        } else {
            enToViMap[trimmed.lowercase()] ?: trimmed
        }
    }
}

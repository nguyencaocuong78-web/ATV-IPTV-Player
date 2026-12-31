package com.example.atvplayer

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import coil.size.Scale
import java.util.Locale

class ChannelAdapter(
    private var isChinese: Boolean = false,
    private val onItemClick: (Channel) -> Unit
) : ListAdapter<Channel, ChannelAdapter.ChannelViewHolder>(ChannelDiffCallback()) {

    companion object {
        private const val PAYLOAD_PLAY_STATE = "payload_play_state"
    }

    init {
        setHasStableIds(true)
    }

    private var playingUrl: String? = null
    private var signalBars: Int = 3

    override fun getItemId(position: Int): Long {
        val ch = getItem(position)
        return "${ch.number}_${ch.url}".hashCode().toLong()
    }

    fun updateData(
        newItems: List<Channel>,
        activeUrl: String?,
        bars: Int = signalBars,
        chinese: Boolean = isChinese,
        onCommitted: (() -> Unit)? = null
    ) {
        val oldUrl = playingUrl
        val oldBars = signalBars
        val langChanged = isChinese != chinese

        playingUrl = activeUrl
        signalBars = bars
        isChinese = chinese

        submitList(newItems.toList()) {
            if (langChanged || oldUrl != activeUrl || oldBars != bars) {
                currentList.forEachIndexed { index, ch ->
                    if (langChanged || ch.url == oldUrl || ch.url == activeUrl) {
                        notifyItemChanged(index, if (langChanged) null else PAYLOAD_PLAY_STATE)
                    }
                }
            }
            onCommitted?.invoke()
        }
    }

    fun updateActiveUrl(activeUrl: String?, bars: Int = signalBars) {
        val oldUrl = playingUrl
        val oldBars = signalBars
        playingUrl = activeUrl
        signalBars = bars

        if (currentList.isEmpty()) return
        if (oldUrl == activeUrl && oldBars == bars) return

        currentList.forEachIndexed { index, channel ->
            if (channel.url == oldUrl || channel.url == activeUrl) {
                notifyItemChanged(index, PAYLOAD_PLAY_STATE)
            }
        }
    }

    fun updateSignalBars(bars: Int) {
        if (signalBars == bars) return
        signalBars = bars
        if (currentList.isEmpty() || playingUrl.isNullOrEmpty()) return

        currentList.forEachIndexed { index, channel ->
            if (channel.url == playingUrl) {
                notifyItemChanged(index, PAYLOAD_PLAY_STATE)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val channel = getItem(position)
        holder.tvNumber.text = String.format(Locale.US, "%02d", channel.number)
        holder.tvName.text = channel.name
        holder.tvGroupTag.text = GroupLocalization.localize(channel.group, isChinese)

        bindLogo(holder, channel)
        bindPlayState(holder, channel)

        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                onItemClick(getItem(pos))
            }
        }
    }

    override fun onBindViewHolder(
        holder: ChannelViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_PLAY_STATE)) {
            bindPlayState(holder, getItem(position))
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private fun bindLogo(holder: ChannelViewHolder, channel: Channel) {
        val density = holder.itemView.resources.displayMetrics.density
        val logoWidthPx = (76 * density).toInt()
        val logoHeightPx = (32 * density).toInt()

        holder.ivLogo.adjustViewBounds = true
        val lp = holder.ivLogo.layoutParams
        if (lp.width != logoWidthPx || lp.height != logoHeightPx) {
            lp.width = logoWidthPx
            lp.height = logoHeightPx
            holder.ivLogo.layoutParams = lp
        }
        holder.ivLogo.minimumWidth = logoWidthPx
        holder.ivLogo.setPadding(2, 2, 2, 2)
        holder.ivLogo.scaleType = ImageView.ScaleType.FIT_CENTER

        val finalLogoUrl = LogoResolver.resolve(channel).trim()
        if (finalLogoUrl.isEmpty()) {
            holder.lastBoundUrl = null
            holder.ivLogo.setImageResource(R.drawable.app_logo)
            return
        }

        if (holder.lastBoundUrl == finalLogoUrl && holder.ivLogo.drawable != null) {
            return
        }

        holder.lastBoundUrl = finalLogoUrl
        holder.ivLogo.load(finalLogoUrl) {
            placeholder(R.drawable.app_logo)
            error(R.drawable.app_logo)
            size(logoWidthPx, logoHeightPx)
            scale(Scale.FIT)
            memoryCachePolicy(CachePolicy.ENABLED)
            diskCachePolicy(CachePolicy.ENABLED)
        }
    }

    private fun bindPlayState(holder: ChannelViewHolder, channel: Channel) {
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
    }

    class ChannelDiffCallback : DiffUtil.ItemCallback<Channel>() {
        override fun areItemsTheSame(oldItem: Channel, newItem: Channel): Boolean {
            return oldItem.url == newItem.url && oldItem.number == newItem.number
        }

        override fun areContentsTheSame(oldItem: Channel, newItem: Channel): Boolean {
            return oldItem == newItem
        }
    }

    class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvNumber: TextView = itemView.findViewById(R.id.tvChannelNumber)
        val ivLogo: ImageView = itemView.findViewById(R.id.ivChannelLogo)
        val tvName: TextView = itemView.findViewById(R.id.tvChannelName)
        val tvSignal: TextView = itemView.findViewById(R.id.tvSignal)
        val tvGroupTag: TextView = itemView.findViewById(R.id.tvGroupTag)
        var lastBoundUrl: String? = null
    }
}

object GroupLocalization {
    private val enToZhMap = mapOf(
        "Vietnam" to "越南",
        "Japan" to "日本",
        "South Korea" to "韩国",
        "China" to "中国",
        "Taiwan" to "台湾",
        "Hong Kong" to "香港",
        "Thailand" to "泰国",
        "France" to "法国",
        "Italy" to "意大利",
        "Spain" to "西班牙",
        "Russia" to "俄罗斯",
        "India" to "印度",
        "UK" to "英国",
        "USA" to "美国",
        "Sports" to "体育",
        "News" to "新闻",
        "Movies" to "电影",
        "International" to "国际"
    )

    private val zhToEnMap = enToZhMap.entries.associate { (en, zh) -> zh to en } + mapOf(
        "日本频道" to "Japan",
        "韩国频道" to "South Korea",
        "中国频道" to "China",
        "国际频道" to "International",
        "体育频道" to "Sports",
        "新闻频道" to "News",
        "电影频道" to "Movies"
    )

    fun localize(rawGroup: String, isChinese: Boolean): String {
        val trimmed = rawGroup.trim()
        if (trimmed.isEmpty()) return trimmed

        enToZhMap[trimmed]?.let { if (isChinese) return it }
        zhToEnMap[trimmed]?.let { if (!isChinese) return it }

        val match = Regex("^([^\\p{L}\\p{N}]+\\s*)(.+)$").find(trimmed)
        if (match != null) {
            val prefix = match.groupValues[1]
            val body = match.groupValues[2].trim()
            val translatedBody = if (isChinese) {
                enToZhMap[body] ?: enToZhMap[body.replaceFirstChar { it.uppercase() }] ?: body
            } else {
                zhToEnMap[body] ?: body
            }
            return "$prefix$translatedBody"
        }

        return if (isChinese) {
            enToZhMap[trimmed] ?: enToZhMap[trimmed.replaceFirstChar { it.uppercase() }] ?: trimmed
        } else {
            zhToEnMap[trimmed] ?: trimmed
        }
    }
}

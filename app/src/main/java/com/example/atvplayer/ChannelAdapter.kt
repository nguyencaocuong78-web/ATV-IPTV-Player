package com.example.atvplayer

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ChannelAdapter(
    private var channels: List<Channel>,
    private var activeChannelUrl: String? = null,
    private var signalBars: Int = 3,
    private val onChannelClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvNumber: TextView = view.findViewById(R.id.tvChannelNumber)
        val tvSignal: TextView = view.findViewById(R.id.tvSignal)
        val tvGroup: TextView = view.findViewById(R.id.tvGroupTag)
        val ivLogo: ImageView = view.findViewById(R.id.ivChannelLogo)
        val tvName: TextView = view.findViewById(R.id.tvChannelName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = channels[position]
        val isPlaying = item.url == activeChannelUrl

        holder.tvNumber.text = String.format("%02d", item.number)
        holder.tvName.text = item.name
        holder.tvGroup.text = item.group

        // Cột sóng ăng-ten: kênh đang phát dùng mức sóng thực, kênh chưa phát dùng mức tín hiệu mặc định tốt
        val bars = if (isPlaying) signalBars.coerceIn(1, 4) else 3
        holder.tvSignal.text = when (bars) {
            4 -> "▂▄▆█"
            3 -> "▂▄▆▁"
            2 -> "▂▄▁▁"
            else -> "▂▁▁▁"
        }
        holder.tvSignal.setTextColor(
            when (bars) {
                4, 3 -> Color.parseColor("#00C853")
                2 -> Color.parseColor("#FFAB00")
                else -> Color.parseColor("#FF5252")
            }
        )

        // Chỉ dùng app_logo khi kênh không có logo hoặc load lỗi
        if (item.logo.isNotBlank()) {
            holder.ivLogo.load(item.logo) {
                placeholder(R.drawable.app_logo)
                error(R.drawable.app_logo)
            }
        } else {
            holder.ivLogo.setImageResource(R.drawable.app_logo)
        }

        holder.itemView.setOnClickListener { onChannelClick(item) }
    }

    override fun getItemCount(): Int = channels.size

    fun updateData(newChannels: List<Channel>, activeUrl: String?, bars: Int) {
        channels = newChannels
        activeChannelUrl = activeUrl
        signalBars = bars
        notifyDataSetChanged()
    }
}

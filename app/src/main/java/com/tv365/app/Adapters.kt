package com.tv365.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GroupAdapter(
    private val onClick: (String) -> Unit
) : RecyclerView.Adapter<GroupAdapter.VH>() {
    private var items = listOf<String>()

    fun submit(list: List<String>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_group, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val g = items[position]
        holder.tv.text = g
        holder.tv.setOnClickListener { onClick(g) }
    }

    override fun getItemCount() = items.size
    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tv: TextView = v.findViewById(R.id.tvGroup)
    }
}

class ChannelAdapter(
    private val getNowProg: (Channel) -> String,
    private val isFav: (Channel) -> Boolean,
    private val onClick: (Channel) -> Unit,
    private val onLongClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {
    private var items = listOf<Channel>()

    fun submit(list: List<Channel>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        holder.name.text = ch.name
        holder.now.text = getNowProg(ch)
        holder.fav.visibility = if (isFav(ch)) View.VISIBLE else View.GONE
        if (ch.logo.isNotEmpty()) {
            holder.logo.load(ch.logo)
        } else {
            holder.logo.setImageResource(R.mipmap.ic_launcher)
        }
        holder.itemView.setOnClickListener { onClick(ch) }
        holder.itemView.setOnLongClickListener {
            onLongClick(ch)
            true
        }
    }

    override fun getItemCount() = items.size
    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val logo: ImageView = v.findViewById(R.id.ivLogo)
        val name: TextView = v.findViewById(R.id.tvChannelName)
        val now: TextView = v.findViewById(R.id.tvNowProg)
        val fav: TextView = v.findViewById(R.id.tvFavStar)
    }
}

class EpgAdapter : RecyclerView.Adapter<EpgAdapter.VH>() {
    private var items = listOf<EpgProgram>()
    private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun submit(list: List<EpgProgram>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_epg, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val p = items[position]
        val now = System.currentTimeMillis()
        val live = p.startMs <= now && p.stopMs > now
        val timeRange = "${fmt.format(Date(p.startMs))} - ${fmt.format(Date(p.stopMs))}"
        holder.time.text = if (live) "$timeRange  • ĐANG PHÁT" else timeRange
        holder.title.text = p.title
        holder.desc.text = p.desc
        holder.desc.visibility = if (p.desc.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun getItemCount() = items.size
    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val time: TextView = v.findViewById(R.id.tvEpgTime)
        val title: TextView = v.findViewById(R.id.tvEpgTitle)
        val desc: TextView = v.findViewById(R.id.tvEpgDesc)
    }
}

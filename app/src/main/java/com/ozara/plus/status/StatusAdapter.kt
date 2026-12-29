package com.ozara.plus.status

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemStatusBinding
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraUiUtils

class StatusAdapter(
    private val onClick: (StatusEntity) -> Unit
) : ListAdapter<StatusEntity, StatusAdapter.Holder>(Diff) {

    inner class Holder(private val b: ItemStatusBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: StatusEntity) {
            b.tvStatusUser.text = item.username
            OzaraUiUtils.bindBlueTick(b.ivStatusVerified, item.isVerified)
            val musicSuffix = if (item.songTitle.isNotBlank()) " • 🎵 ${item.songTitle}" else ""
            val typeTag = when (item.mediaType) {
                "VIDEO" -> "Video • "
                "IMAGE" -> "Photo • "
                else -> ""
            }
            b.tvStatusTime.text = "$typeTag${OzaraFormatters.formatDateChip(item.createdAtMs)}, ${OzaraFormatters.formatTime(item.createdAtMs)}$musicSuffix"
            b.statusRing.setBackgroundResource(
                if (item.isViewed) R.drawable.bg_status_ring_light_grey else R.drawable.bg_status_ring_purple_3dp
            )
            b.tvPendingTag.visibility = View.GONE

            val preview = item.mediaLocalPath.ifBlank { item.userAvatarUrl }
            OzaraUiUtils.bindAvatar(b.imgStatusThumb, b.tvStatusInitial, item.username, preview)
            if (item.mediaLocalPath.isNotBlank()) {
                b.imgStatusRightThumb.visibility = View.VISIBLE
                OzaraUiUtils.bindMediaImage(b.imgStatusRightThumb, item.mediaLocalPath)
            } else {
                b.imgStatusRightThumb.visibility = View.GONE
            }

            b.root.setOnClickListener { onClick(item) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemStatusBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    private object Diff : DiffUtil.ItemCallback<StatusEntity>() {
        override fun areItemsTheSame(oldItem: StatusEntity, newItem: StatusEntity) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: StatusEntity, newItem: StatusEntity) = oldItem == newItem
    }
}

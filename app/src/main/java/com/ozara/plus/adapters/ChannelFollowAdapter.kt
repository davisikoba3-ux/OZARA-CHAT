package com.ozara.plus.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemChannelFollowBinding
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.utils.OzaraUiUtils
import java.util.Locale

class ChannelFollowAdapter(
    private val isFollowed: (String) -> Boolean,
    private val onOpenChannel: (ChatThreadEntity) -> Unit,
    private val onToggleFollow: (ChatThreadEntity) -> Unit
) : ListAdapter<ChatThreadEntity, ChannelFollowAdapter.Holder>(Diff) {

    inner class Holder(private val b: ItemChannelFollowBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: ChatThreadEntity) {
            val ctx = b.root.context
            b.tvChannelName.text = item.peerName
            b.tvChannelSubscribers.text = formatSubscribers(item.memberCount)
            OzaraUiUtils.bindAvatar(b.imgChannelAvatar, b.tvChannelInitial, item.peerName, item.peerAvatarUrl)

            val following = isFollowed(item.chatId)
            b.tvFollowButton.text = if (following) "Following" else "Follow"
            b.tvFollowButton.setBackgroundResource(
                if (following) R.drawable.bg_following_pill else R.drawable.bg_follow_pill_blue
            )
            b.tvFollowButton.setTextColor(
                ContextCompat.getColor(ctx, if (following) R.color.ozara_white else R.color.ozara_blue_primary)
            )
            b.btnFollowContainer.contentDescription = if (following) "Following ${item.peerName}" else "Follow ${item.peerName}"

            b.root.setOnClickListener { onOpenChannel(item) }
            b.btnFollowContainer.setOnClickListener { onToggleFollow(item) }
        }

        private fun formatSubscribers(count: Int): String {
            return when {
                count >= 1_000_000 -> String.format(Locale.US, "%.1fM subscribers", count / 1_000_000.0)
                count >= 1_000 -> "${count / 1_000}K subscribers"
                else -> "$count subscribers"
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemChannelFollowBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    private object Diff : DiffUtil.ItemCallback<ChatThreadEntity>() {
        override fun areItemsTheSame(oldItem: ChatThreadEntity, newItem: ChatThreadEntity) = oldItem.chatId == newItem.chatId
        override fun areContentsTheSame(oldItem: ChatThreadEntity, newItem: ChatThreadEntity) = oldItem == newItem
    }
}

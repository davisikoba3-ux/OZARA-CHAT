package com.ozara.plus.adapters

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemChatThreadBinding
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraUiUtils

class ChatThreadAdapter(
    private val onClick: (ChatThreadEntity) -> Unit,
    private val onLongClick: (ChatThreadEntity) -> Unit
) : ListAdapter<ChatThreadEntity, ChatThreadAdapter.Holder>(Diff) {

    inner class Holder(private val b: ItemChatThreadBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: ChatThreadEntity) {
            val ctx = b.root.context
            val isLocked = AppLockManager.isChatLocked(ctx, item.chatId)

            b.tvPeerName.text = item.peerName
            OzaraUiUtils.bindBlueTick(b.ivPeerVerified, item.isPeerVerified)
            b.tvTime.text = OzaraFormatters.formatTime(item.lastMessageTimeMs)

            b.icSecretLock.visibility = if (item.isSecretChat || isLocked) View.VISIBLE else View.GONE
            b.icChannelMegaphone.visibility = if (item.isGroup || item.isChannel) View.VISIBLE else View.GONE
            if (item.isGroup) {
                b.icChannelMegaphone.setImageResource(R.drawable.ic_group_24)
            } else if (item.isChannel) {
                b.icChannelMegaphone.setImageResource(R.drawable.ic_megaphone_24)
            }
            b.icSavedBookmark.visibility = View.GONE
            b.icMuted.visibility = if (item.isMuted) View.VISIBLE else View.GONE
            b.icPinned.visibility = if (item.isPinned) View.VISIBLE else View.GONE
            b.onlineDot.visibility = if (item.isOnline && !item.isGroup && !item.isChannel) View.VISIBLE else View.GONE

            b.groupDualCircles.visibility = View.GONE
            OzaraUiUtils.bindAvatar(b.imgAvatar, b.tvAvatarInitial, item.peerName, item.peerAvatarUrl)

            if (isLocked) {
                b.icPreviewTick.visibility = View.GONE
                b.tvLastMessage.text = "Locked chat"
                b.tvLastMessage.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_blue_light))
            } else if (item.draftText.isNotBlank()) {
                b.icPreviewTick.visibility = View.GONE
                val prefix = "Draft: "
                val ssb = SpannableStringBuilder(prefix + item.draftText)
                ssb.setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.ozara_blue_primary)),
                    0,
                    prefix.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                b.tvLastMessage.text = ssb
                b.tvLastMessage.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_text_grey))
            } else {
                val showPreviewTick = item.lastMessage.startsWith("You: ")
                b.icPreviewTick.visibility = if (showPreviewTick) View.VISIBLE else View.GONE
                if (showPreviewTick) {
                    b.icPreviewTick.setImageResource(R.drawable.ic_tick_double_blue_14)
                }
                b.tvLastMessage.text = item.lastMessage
                b.tvLastMessage.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_text_grey))
            }

            b.tvTime.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_text_grey))
            b.tvTime.setTypeface(null, android.graphics.Typeface.NORMAL)

            if (item.unreadCount > 0 && !isLocked) {
                b.tvUnreadBadge.visibility = View.VISIBLE
                b.tvUnreadBadge.text = if (item.unreadCount > 99) "99+" else item.unreadCount.toString()
            } else {
                b.tvUnreadBadge.visibility = View.GONE
            }

            b.root.setOnClickListener { onClick(item) }
            b.root.setOnLongClickListener {
                onLongClick(item)
                true
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val b = ItemChatThreadBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(b)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    private object Diff : DiffUtil.ItemCallback<ChatThreadEntity>() {
        override fun areItemsTheSame(oldItem: ChatThreadEntity, newItem: ChatThreadEntity) = oldItem.chatId == newItem.chatId
        override fun areContentsTheSame(oldItem: ChatThreadEntity, newItem: ChatThreadEntity) = oldItem == newItem
    }
}

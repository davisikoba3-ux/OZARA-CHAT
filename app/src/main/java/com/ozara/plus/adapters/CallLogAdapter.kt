package com.ozara.plus.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemCallLogBinding
import com.ozara.plus.database.CallLogEntity
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraUiUtils

class CallLogAdapter(
    private val onStartCall: (CallLogEntity, String) -> Unit
) : ListAdapter<CallLogEntity, CallLogAdapter.Holder>(Diff) {

    inner class Holder(private val b: ItemCallLogBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: CallLogEntity) {
            val ctx = b.root.context
            b.tvCallName.text = item.peerName
            b.tvCallTime.text = "${OzaraFormatters.formatDateChip(item.timestampMs)}, ${OzaraFormatters.formatTime(item.timestampMs)}"
            OzaraUiUtils.bindAvatar(b.imgCallAvatar, b.tvCallInitial, item.peerName, item.peerAvatarUrl)

            when (item.direction) {
                "MISSED" -> {
                    b.imgDirectionArrow.setImageResource(R.drawable.ic_call_missed_24)
                    b.imgDirectionArrow.setColorFilter(ContextCompat.getColor(ctx, R.color.ozara_error_red))
                    b.tvDirectionLabel.text = ctx.getString(R.string.missed_label)
                    b.tvDirectionLabel.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_error_red))
                }
                "INCOMING" -> {
                    b.imgDirectionArrow.setImageResource(R.drawable.ic_call_received_24)
                    b.imgDirectionArrow.setColorFilter(ContextCompat.getColor(ctx, R.color.ozara_blue_primary))
                    b.tvDirectionLabel.text = "Incoming"
                    b.tvDirectionLabel.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_blue_light))
                }
                else -> {
                    b.imgDirectionArrow.setImageResource(R.drawable.ic_call_made_24)
                    b.imgDirectionArrow.setColorFilter(ContextCompat.getColor(ctx, R.color.ozara_blue_primary))
                    b.tvDirectionLabel.text = "Outgoing"
                    b.tvDirectionLabel.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_blue_light))
                }
            }

            b.btnVoiceCallRow.setOnClickListener { onStartCall(item, "VOICE") }
            b.btnVideoCallRow.setOnClickListener { onStartCall(item, "VIDEO") }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemCallLogBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    private object Diff : DiffUtil.ItemCallback<CallLogEntity>() {
        override fun areItemsTheSame(oldItem: CallLogEntity, newItem: CallLogEntity) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: CallLogEntity, newItem: CallLogEntity) = oldItem == newItem
    }
}

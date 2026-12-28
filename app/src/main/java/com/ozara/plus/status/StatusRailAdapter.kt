package com.ozara.plus.status

import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemStatusRailBinding
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.utils.OzaraUiUtils

data class StatusRailItem(
    val id: String,
    val label: String,
    val avatarUrl: String,
    val count: Int,
    val isMyStatus: Boolean,
    val hasUnviewed: Boolean,
    val segmentUnseenFlags: List<Boolean>,
    val firstStatusId: String,
    val latestTimestampMs: Long,
    val latestCaption: String
)

class StatusRailAdapter(
    private val onTapMyStatus: () -> Unit,
    private val onLongPressMyStatus: () -> Unit,
    private val onTapStatus: (view: View, statusId: String) -> Unit,
    private val onLongPressStatus: (item: StatusRailItem) -> Unit
) : RecyclerView.Adapter<StatusRailAdapter.Holder>() {

    private var items: List<StatusRailItem> = emptyList()
    private val animatedKeys = mutableSetOf<String>()
    private val springInterp = OvershootInterpolator(1.35f)

    fun submitData(
        myAvatar: String,
        myStatuses: List<StatusEntity>,
        friendStatuses: List<StatusEntity>
    ) {
        val grouped = friendStatuses
            .groupBy { it.userId }
            .map { (uid, list) ->
                val chrono = list.sortedBy { it.createdAtMs }
                val newest = chrono.last()
                val firstUnseen = chrono.firstOrNull { !it.isViewed } ?: chrono.first()
                val flags = chrono.map { !it.isViewed }
                StatusRailItem(
                    id = uid,
                    label = newest.username.substringBefore(" ").take(10),
                    avatarUrl = newest.userAvatarUrl,
                    count = chrono.size,
                    isMyStatus = false,
                    hasUnviewed = flags.any { it },
                    segmentUnseenFlags = flags,
                    firstStatusId = firstUnseen.id,
                    latestTimestampMs = newest.createdAtMs,
                    latestCaption = newest.caption.ifBlank { newest.overlayText }
                )
            }
            .sortedWith(
                compareByDescending<StatusRailItem> { it.hasUnviewed }
                    .thenByDescending { it.latestTimestampMs }
            )

        val myChrono = myStatuses.sortedBy { it.createdAtMs }
        val myItem = StatusRailItem(
            id = "my_status",
            label = "My Status",
            avatarUrl = myAvatar,
            count = myChrono.size,
            isMyStatus = true,
            hasUnviewed = false,
            segmentUnseenFlags = List(myChrono.size.coerceAtLeast(1)) { false },
            firstStatusId = myChrono.firstOrNull()?.id.orEmpty(),
            latestTimestampMs = myChrono.lastOrNull()?.createdAtMs ?: 0L,
            latestCaption = myChrono.lastOrNull()?.caption.orEmpty()
        )
        items = listOf(myItem) + grouped
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemStatusRailBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position], position)
    }

    override fun getItemCount(): Int = items.size

    inner class Holder(private val b: ItemStatusRailBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: StatusRailItem, position: Int) {
            val ctx = b.root.context
            b.tvRailName.text = item.label
            b.tvRailName.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (item.hasUnviewed || item.isMyStatus) R.color.ozara_white else R.color.ozara_text_grey
                )
            )

            b.statusRingView.setSegments(
                unseenFlags = item.segmentUnseenFlags,
                isMyOwnNoGlow = item.isMyStatus
            )
            b.tvRailPlusBadge.visibility = if (item.isMyStatus) View.VISIBLE else View.GONE

            OzaraUiUtils.bindAvatar(
                b.ivRailAvatar,
                b.tvRailInitial,
                if (item.isMyStatus) "Me" else item.label,
                item.avatarUrl
            )

            // Staggered Right -> Left entrance animation on first bind (+40ms per item)
            if (animatedKeys.add(item.id)) {
                val dp = ctx.resources.displayMetrics.density
                b.root.alpha = 0f
                b.root.translationX = 20f * dp
                b.root.scaleX = 0.8f
                b.root.scaleY = 0.8f
                b.root.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay((position * 40L).coerceAtMost(280L))
                    .setDuration(250L)
                    .setInterpolator(springInterp)
                    .start()
            } else {
                b.root.alpha = 1f
                b.root.translationX = 0f
                b.root.scaleX = 1f
                b.root.scaleY = 1f
            }

            b.root.setOnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                b.statusRingView.pulseRing()
                view.animate().cancel()
                view.animate()
                    .scaleX(0.85f)
                    .scaleY(0.85f)
                    .setDuration(75L)
                    .withEndAction {
                        view.animate()
                            .scaleX(1.05f)
                            .scaleY(1.05f)
                            .setDuration(75L)
                            .withEndAction {
                                view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(80L).start()
                            }
                            .start()
                    }
                    .start()
                if (item.isMyStatus) {
                    onTapMyStatus()
                } else {
                    onTapStatus(view, item.firstStatusId)
                }
            }

            b.root.setOnLongClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                view.animate()
                    .scaleX(0.92f)
                    .scaleY(0.92f)
                    .setDuration(100L)
                    .withEndAction {
                        view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140L).start()
                    }
                    .start()
                if (item.isMyStatus) {
                    onLongPressMyStatus()
                } else {
                    onLongPressStatus(item)
                }
                true
            }
        }
    }
}

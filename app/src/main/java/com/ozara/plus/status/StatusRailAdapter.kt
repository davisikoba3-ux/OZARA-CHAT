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
    val previewMediaPath: String = "",
    val count: Int,
    val isMyStatus: Boolean,
    val isOwnEntry: Boolean = false,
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
    private val springInterp = OvershootInterpolator(1.28f)

    fun submitData(
        myAvatar: String,
        myStatuses: List<StatusEntity>,
        friendStatuses: List<StatusEntity>
    ) {
        val myChrono = myStatuses.sortedByDescending { it.createdAtMs }
        val myItem = StatusRailItem(
            id = "my_status_add",
            label = if (myChrono.isEmpty()) "Add Status" else "My Status (${myChrono.size})",
            avatarUrl = myAvatar,
            previewMediaPath = myChrono.firstOrNull()?.mediaLocalPath.orEmpty(),
            count = myChrono.size,
            isMyStatus = true,
            isOwnEntry = true,
            hasUnviewed = true,
            segmentUnseenFlags = List(myChrono.size.coerceAtLeast(1)) { true },
            firstStatusId = myChrono.firstOrNull()?.id.orEmpty(),
            latestTimestampMs = myChrono.firstOrNull()?.createdAtMs ?: 0L,
            latestCaption = myChrono.firstOrNull()?.caption.orEmpty()
        )

        // Show ALL active statuses individually at once in the horizontal left-scrolling rail
        val allStatuses = (myStatuses + friendStatuses)
            .sortedWith(
                compareBy<StatusEntity> { it.isViewed }
                    .thenByDescending { it.createdAtMs }
            )
            .map { st ->
                val isOwn = myStatuses.any { it.id == st.id }
                val baseLabel = if (isOwn) {
                    "You"
                } else {
                    st.username.substringBefore(" ").ifBlank { "Status" }.take(10)
                }
                val snippet = st.caption.ifBlank { st.overlayText }
                StatusRailItem(
                    id = "status_${st.id}",
                    label = baseLabel,
                    avatarUrl = st.userAvatarUrl,
                    previewMediaPath = if (st.mediaType == "IMAGE" || st.mediaType == "VIDEO") st.mediaLocalPath else "",
                    count = 1,
                    isMyStatus = false,
                    isOwnEntry = isOwn,
                    hasUnviewed = !st.isViewed || isOwn,
                    segmentUnseenFlags = listOf(!st.isViewed || isOwn),
                    firstStatusId = st.id,
                    latestTimestampMs = st.createdAtMs,
                    latestCaption = snippet
                )
            }

        items = listOf(myItem) + allStatuses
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
                    if (item.hasUnviewed || item.isMyStatus || item.isOwnEntry) R.color.ozara_white else R.color.ozara_text_grey
                )
            )

            b.statusRingView.setSegments(
                unseenFlags = item.segmentUnseenFlags,
                isMyOwnNoGlow = false
            )
            b.tvRailPlusBadge.visibility = if (item.isMyStatus) View.VISIBLE else View.GONE

            val thumbOrAvatar = item.previewMediaPath.ifBlank { item.avatarUrl }
            OzaraUiUtils.bindAvatar(
                b.ivRailAvatar,
                b.tvRailInitial,
                if (item.isMyStatus) "+" else item.label,
                thumbOrAvatar
            )

            // Smooth Right -> Left staggered entrance animation
            if (animatedKeys.add(item.id)) {
                val dp = ctx.resources.displayMetrics.density
                b.root.alpha = 0f
                b.root.translationX = 28f * dp
                b.root.scaleX = 0.84f
                b.root.scaleY = 0.84f
                b.root.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay((position * 35L).coerceAtMost(280L))
                    .setDuration(260L)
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
                    .scaleX(0.86f)
                    .scaleY(0.86f)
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

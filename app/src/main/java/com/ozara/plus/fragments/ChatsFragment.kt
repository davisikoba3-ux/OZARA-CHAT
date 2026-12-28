package com.ozara.plus.fragments

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.FragmentChatsBinding
import com.ozara.plus.activities.AppLockActivity
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.MainSearchViewModel
import com.ozara.plus.adapters.ChatThreadAdapter
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.status.StatusCreatorActivity
import com.ozara.plus.status.StatusRailAdapter
import com.ozara.plus.status.StatusRailItem
import com.ozara.plus.status.StatusViewerActivity
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ChatsFragment : Fragment() {

    private var _binding: FragmentChatsBinding? = null
    private val binding get() = _binding!!
    private val searchViewModel: MainSearchViewModel by activityViewModels()

    private lateinit var adapter: ChatThreadAdapter
    private lateinit var statusRailAdapter: StatusRailAdapter
    private var isRailCollapsed = false
    private var railAnimator: ValueAnimator? = null
    private var fullRailHeightPx = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentChatsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        fullRailHeightPx = (92f * resources.displayMetrics.density).toInt()

        statusRailAdapter = StatusRailAdapter(
            onTapMyStatus = {
                startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                    putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "TEXT")
                })
            },
            onLongPressMyStatus = { showMyStatusOptions() },
            onTapStatus = { anchor, statusId ->
                val intent = Intent(requireContext(), StatusViewerActivity::class.java).apply {
                    putExtra(StatusViewerActivity.EXTRA_STATUS_ID, statusId)
                }
                val opts = ActivityOptionsCompat.makeScaleUpAnimation(
                    anchor,
                    0,
                    0,
                    anchor.width,
                    anchor.height
                )
                startActivity(intent, opts.toBundle())
            },
            onLongPressStatus = { item -> showFriendStatusPreview(item) }
        )
        binding.rvStatusRail.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvStatusRail.adapter = statusRailAdapter

        adapter = ChatThreadAdapter(
            onClick = { thread ->
                if (AppLockManager.isChatLocked(requireContext(), thread.chatId)) {
                    pendingUnlockChatId = thread.chatId
                    unlockChatLauncher.launch(
                        Intent(requireContext(), AppLockActivity::class.java).apply {
                            putExtra(AppLockActivity.EXTRA_MODE, AppLockActivity.MODE_UNLOCK_CHAT)
                            putExtra(AppLockActivity.EXTRA_CHAT_TITLE, thread.peerName)
                        }
                    )
                } else {
                    OzaraMotion.openActivityIos(
                        requireActivity(),
                        Intent(requireContext(), ChatActivity::class.java).apply {
                            putExtra(ChatActivity.EXTRA_CHAT_ID, thread.chatId)
                        }
                    )
                }
            },
            onLongClick = { thread -> showThreadOptions(thread) }
        )

        binding.rvChats.layoutManager = LinearLayoutManager(requireContext())
        binding.rvChats.adapter = adapter

        // Smooth 92dp <-> 0dp Status Rail collapse on vertical scroll
        binding.rvChats.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 14 && !isRailCollapsed) {
                    setStatusRailCollapsed(true)
                } else if (dy < -14 && isRailCollapsed) {
                    setStatusRailCollapsed(false)
                } else if (recyclerView.computeVerticalScrollOffset() == 0 && isRailCollapsed) {
                    setStatusRailCollapsed(false)
                }
            }
        })

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                OzaraRepository.observeStatuses(requireContext()),
                AccountManager.observeActiveAccount(requireContext())
            ) { statuses, acc ->
                val myUid = acc?.uid.orEmpty()
                val mine = statuses.filter { it.userId == myUid }
                val others = statuses.filter { it.userId != myUid }
                Triple(acc, mine, others)
            }.collect { (acc, mine, others) ->
                statusRailAdapter.submitData(
                    myAvatar = acc?.profilePicUrl.orEmpty(),
                    myStatuses = mine,
                    friendStatuses = others
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                OzaraRepository.observeChats(requireContext()),
                searchViewModel.searchQuery
            ) { threads, query ->
                val cleanQuery = query.trim().lowercase()
                threads.filter { t ->
                    val chatOrGroupMatch = !t.isArchived && !t.isChannel && !t.isBot && !t.isSavedMessages
                    val searchMatch = cleanQuery.isBlank() ||
                        t.peerName.lowercase().contains(cleanQuery) ||
                        t.peerHandle.lowercase().contains(cleanQuery) ||
                        t.peerOzaraNumber.lowercase().contains(cleanQuery) ||
                        t.lastMessage.lowercase().contains(cleanQuery)
                    chatOrGroupMatch && searchMatch
                }
            }.collect { filtered ->
                adapter.submitList(filtered) {
                    animateChatsEntranceIfNeeded()
                }
                binding.emptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun setStatusRailCollapsed(collapsed: Boolean) {
        val b = _binding ?: return
        isRailCollapsed = collapsed
        railAnimator?.cancel()
        val startH = b.rvStatusRail.height
        val endH = if (collapsed) 0 else fullRailHeightPx
        val startAlpha = b.rvStatusRail.alpha
        val endAlpha = if (collapsed) 0f else 1f
        railAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val bNow = _binding ?: return@addUpdateListener
                val frac = anim.animatedValue as Float
                val lp = bNow.rvStatusRail.layoutParams
                lp.height = (startH + (endH - startH) * frac).toInt()
                bNow.rvStatusRail.layoutParams = lp
                val a = startAlpha + (endAlpha - startAlpha) * frac
                bNow.rvStatusRail.alpha = a
                bNow.statusRailDivider.alpha = a
            }
            start()
        }
    }

    private fun showMyStatusOptions() {
        val items = arrayOf("Add New Status", "View My Statuses", "Status Privacy (My Contacts)")
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle("My Status")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(requireContext(), StatusCreatorActivity::class.java))
                    1 -> viewLifecycleOwner.lifecycleScope.launch {
                        val myUid = AccountManager.getActiveUid(requireContext()).orEmpty()
                        val mine = OzaraDatabase.getInstance(requireContext()).statusDao()
                            .getAllActiveSync().firstOrNull { it.userId == myUid }
                        if (mine == null) {
                            OzaraUiUtils.showToast(requireContext(), "No active status yet")
                        } else {
                            startActivity(Intent(requireContext(), StatusViewerActivity::class.java).apply {
                                putExtra(StatusViewerActivity.EXTRA_STATUS_ID, mine.id)
                            })
                        }
                    }
                    2 -> OzaraUiUtils.showToast(requireContext(), "Status visible to OZARA+ contacts")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFriendStatusPreview(item: StatusRailItem) {
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle("${item.label} (${item.count})")
            .setMessage(item.latestCaption.ifBlank { "Tap Open to view ${item.count} status update(s)." })
            .setPositiveButton("View Status") { _, _ ->
                if (item.firstStatusId.isNotBlank()) {
                    startActivity(Intent(requireContext(), StatusViewerActivity::class.java).apply {
                        putExtra(StatusViewerActivity.EXTRA_STATUS_ID, item.firstStatusId)
                    })
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private var hasPlayedEntrance = false

    private fun animateChatsEntranceIfNeeded() {
        val b = _binding ?: return
        if (hasPlayedEntrance) return
        hasPlayedEntrance = true
        b.rvChats.post {
            val rv = _binding?.rvChats ?: return@post
            val interp = FastOutSlowInInterpolator()
            val count = rv.childCount.coerceAtMost(12)
            for (i in 0 until count) {
                val child = rv.getChildAt(i) ?: continue
                child.alpha = 0f
                child.translationY = 18f
                child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(420L)
                    .setStartDelay(i * 12L)
                    .setInterpolator(interp)
                    .start()
            }
        }
    }

    private var pendingUnlockChatId: String? = null

    private val unlockChatLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val cid = pendingUnlockChatId
        pendingUnlockChatId = null
        if (res.resultCode == Activity.RESULT_OK && !cid.isNullOrBlank()) {
            OzaraMotion.openActivityIos(
                requireActivity(),
                Intent(requireContext(), ChatActivity::class.java).apply {
                    putExtra(ChatActivity.EXTRA_CHAT_ID, cid)
                }
            )
        }
    }

    private fun showThreadOptions(thread: ChatThreadEntity) {
        val isLocked = AppLockManager.isChatLocked(requireContext(), thread.chatId)
        val options = arrayOf(
            if (thread.isPinned) "Unpin chat" else "Pin chat",
            if (thread.isMuted) "Unmute notifications" else "Mute notifications",
            if (isLocked) "Unlock chat" else "Lock chat",
            "Archive chat",
            "Delete chat"
        )
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle(thread.peerName)
            .setItems(options) { _, idx ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val dao = OzaraDatabase.getInstance(requireContext()).chatDao()
                    when (idx) {
                        0 -> dao.setPinned(thread.chatId, !thread.isPinned)
                        1 -> dao.setMuted(thread.chatId, !thread.isMuted)
                        2 -> {
                            if (!AppLockManager.isEnabled(requireContext())) {
                                OzaraUiUtils.showToast(requireContext(), "Set up App Lock PIN in Settings -> Privacy first")
                            } else {
                                AppLockManager.setChatLocked(requireContext(), thread.chatId, !isLocked)
                                adapter.notifyDataSetChanged()
                                OzaraUiUtils.showToast(
                                    requireContext(),
                                    if (isLocked) "Chat unlocked" else "Chat locked"
                                )
                            }
                        }
                        3 -> dao.setArchived(thread.chatId, true)
                        4 -> {
                            dao.deleteMessagesForChat(thread.chatId)
                            dao.deleteThread(thread.chatId)
                            OzaraUiUtils.showToast(requireContext(), "Chat deleted")
                        }
                    }
                }
            }
            .show()
    }

    override fun onDestroyView() {
        railAnimator?.cancel()
        super.onDestroyView()
        _binding = null
    }
}

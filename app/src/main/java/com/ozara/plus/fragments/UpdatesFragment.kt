package com.ozara.plus.fragments

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.databinding.FragmentUpdatesBinding
import com.google.firebase.firestore.ListenerRegistration
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.LiveBroadcastActivity
import com.ozara.plus.activities.MainSearchViewModel
import com.ozara.plus.activities.MainSheetsHelper
import com.ozara.plus.adapters.ChannelFollowAdapter
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.status.StatusAdapter
import com.ozara.plus.status.StatusCreatorActivity
import com.ozara.plus.status.StatusViewerActivity
import com.ozara.plus.sync.OzaraSyncWorker
import com.ozara.plus.sync.SyncStatusBus
import com.ozara.plus.sync.SyncUiState
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UpdatesFragment : Fragment() {

    private var _binding: FragmentUpdatesBinding? = null
    private val binding get() = _binding!!
    private val searchViewModel: MainSearchViewModel by activityViewModels()
    private var liveRoomsReg: ListenerRegistration? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentUpdatesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val followPrefs = requireContext().getSharedPreferences(PREFS_FOLLOWED_CHANNELS, Context.MODE_PRIVATE)
        lateinit var channelsAdapter: ChannelFollowAdapter

        val recentAdapter = StatusAdapter { st -> openViewer(st.id) }
        val viewedAdapter = StatusAdapter { st -> openViewer(st.id) }
        channelsAdapter = ChannelFollowAdapter(
            isFollowed = { chatId -> followPrefs.getBoolean(chatId, false) },
            onOpenChannel = { ch ->
                startActivity(Intent(requireContext(), ChatActivity::class.java).apply {
                    putExtra(ChatActivity.EXTRA_CHAT_ID, ch.chatId)
                })
            },
            onToggleFollow = { ch ->
                val nowFollowed = !followPrefs.getBoolean(ch.chatId, false)
                followPrefs.edit().putBoolean(ch.chatId, nowFollowed).apply()
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        val delta = if (nowFollowed) 1 else -1
                        val updatedCount = (ch.memberCount + delta).coerceAtLeast(1)
                        OzaraDatabase.getInstance(requireContext()).chatDao().upsertThread(
                            ch.copy(memberCount = updatedCount)
                        )
                    }
                }
                channelsAdapter.notifyDataSetChanged()
                OzaraUiUtils.showToast(
                    requireContext(),
                    if (nowFollowed) "Following ${ch.peerName}" else "Unfollowed ${ch.peerName}"
                )
            }
        )

        binding.rvRecentStatuses.layoutManager = LinearLayoutManager(requireContext())
        binding.rvRecentStatuses.adapter = recentAdapter
        binding.rvViewedStatuses.layoutManager = LinearLayoutManager(requireContext())
        binding.rvViewedStatuses.adapter = viewedAdapter
        binding.rvChannels.layoutManager = LinearLayoutManager(requireContext())
        binding.rvChannels.adapter = channelsAdapter

        var latestMyStatuses: List<com.ozara.plus.database.StatusEntity> = emptyList()

        binding.btnGoLiveUpdates.setOnClickListener {
            (activity as? AppCompatActivity)?.let { MainSheetsHelper.showStartLiveSheet(it) }
        }
        binding.btnCreateChannelUpdates.setOnClickListener {
            (activity as? AppCompatActivity)?.let { MainSheetsHelper.showCreateChannelSheet(it) }
        }

        binding.fabAddStatus.setOnClickListener {
            startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "IMAGE")
            })
        }
        binding.rowMyStatus.setOnClickListener {
            val firstMine = latestMyStatuses.firstOrNull()
            if (firstMine == null) {
                showAddStatusChooser()
            } else {
                val opts = arrayOf(
                    "View My Status (${latestMyStatuses.size}/${OzaraRepository.MAX_ACTIVE_STATUSES_24H})",
                    "Add Photo Status",
                    "Add Video Status",
                    "Add Text Status",
                    "Delete Oldest Status",
                    "Clear All My Statuses"
                )
                androidx.appcompat.app.AlertDialog.Builder(requireContext(), com.example.R.style.OzaraAlertDialogTheme)
                    .setTitle("My Status")
                    .setItems(opts) { _, which ->
                        when (which) {
                            0 -> openViewer(firstMine.id)
                            1 -> launchCreator("IMAGE")
                            2 -> launchCreator("VIDEO")
                            3 -> launchCreator("TEXT")
                            4 -> viewLifecycleOwner.lifecycleScope.launch {
                                val removed = OzaraRepository.deleteMyOldestStatus(requireContext())
                                OzaraUiUtils.showToast(
                                    requireContext(),
                                    if (removed) "Oldest status deleted" else "No active status"
                                )
                            }
                            5 -> androidx.appcompat.app.AlertDialog.Builder(requireContext(), com.example.R.style.OzaraAlertDialogTheme)
                                .setTitle("Clear All My Statuses")
                                .setMessage("Remove all ${latestMyStatuses.size} active status updates?")
                                .setPositiveButton("Clear All") { _, _ ->
                                    viewLifecycleOwner.lifecycleScope.launch {
                                        val count = OzaraRepository.clearAllMyStatuses(requireContext())
                                        OzaraUiUtils.showToast(requireContext(), "Cleared $count status update(s)")
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    }
                    .show()
            }
        }
        binding.btnCreateVideoStatus.setOnClickListener {
            launchCreator("IMAGE")
        }
        binding.btnCreateTextStatus.setOnClickListener {
            launchCreator("TEXT")
        }
        binding.btnSyncStatuses.setOnClickListener {
            OzaraSyncWorker.triggerImmediate(requireContext())
            OzaraUiUtils.showToast(requireContext(), "Refreshing status updates...")
        }

        listenActiveLiveStreams()

        viewLifecycleOwner.lifecycleScope.launch {
            AccountManager.observeActiveAccount(requireContext()).collect { acc ->
                if (acc != null) {
                    OzaraUiUtils.bindAvatar(binding.imgMyStatusAvatar, binding.tvMyStatusInitial, acc.displayName, acc.profilePicUrl)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            SyncStatusBus.state.collect { state ->
                if (state == SyncUiState.SYNCING) {
                    binding.tvSyncLabel.visibility = View.VISIBLE
                    binding.tvSyncLabel.text = "Syncing"
                } else {
                    binding.tvSyncLabel.visibility = View.GONE
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                OzaraRepository.observeStatuses(requireContext()),
                searchViewModel.searchQuery
            ) { list, q ->
                val clean = q.trim().lowercase()
                if (clean.isBlank()) list else list.filter {
                    it.username.lowercase().contains(clean) || it.caption.lowercase().contains(clean)
                }
            }.collect { all ->
                val myUid = AccountManager.getActiveUid(requireContext())
                val myStatuses = all.filter { it.userId == myUid }
                latestMyStatuses = myStatuses
                binding.tvMyStatusSub.text = if (myStatuses.isEmpty()) {
                    "Tap to add status update"
                } else {
                    val latestTime = com.ozara.plus.models.OzaraFormatters.formatTime(myStatuses.first().createdAtMs)
                    "${myStatuses.size} active update${if (myStatuses.size == 1) "" else "s"} • $latestTime"
                }
                binding.myStatusRing.setBackgroundResource(
                    if (myStatuses.isNotEmpty()) com.example.R.drawable.bg_status_ring_purple_3dp
                    else com.example.R.drawable.bg_status_ring_light_grey
                )

                val recent = all.filter { !it.isViewed }
                val viewed = all.filter { it.isViewed }
                recentAdapter.submitList(recent)
                viewedAdapter.submitList(viewed)
                binding.tvRecentLabel.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
                binding.tvViewedLabel.visibility = if (viewed.isEmpty()) View.GONE else View.VISIBLE
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                OzaraRepository.observeChats(requireContext()),
                searchViewModel.searchQuery
            ) { threads, q ->
                val clean = q.trim().lowercase()
                threads.filter { it.isChannel }.filter {
                    clean.isBlank() || it.peerName.lowercase().contains(clean)
                }
            }.collect { channels ->
                binding.tvNoChannelsHint.visibility = if (channels.isEmpty()) View.VISIBLE else View.GONE
                channelsAdapter.submitList(channels)
            }
        }
    }

    private fun listenActiveLiveStreams() {
        liveRoomsReg?.remove()
        val fs = runCatching { OzaraFirebase.firestore(requireContext()) }.getOrNull() ?: return
        liveRoomsReg = fs.collection("liveBroadcasts")
            .whereEqualTo("status", "LIVE")
            .addSnapshotListener { snap, err ->
                val container = _binding?.liveRoomsContainer ?: return@addSnapshotListener
                container.removeAllViews()
                if (err != null || snap == null || snap.isEmpty) {
                    val dp = resources.displayMetrics.density
                    container.addView(TextView(requireContext()).apply {
                        text = "No one is streaming right now — tap Go Live to broadcast!"
                        textSize = 13f
                        setTextColor(Color.parseColor("#FF6B7280"))
                        setPadding(0, (4 * dp).toInt(), 0, (6 * dp).toInt())
                    })
                    return@addSnapshotListener
                }
                val dp = resources.displayMetrics.density
                snap.documents.forEach { doc ->
                    val roomId = doc.id
                    val hostName = doc.getString("hostName").orEmpty().ifBlank { "Member" }
                    val title = doc.getString("title").orEmpty().ifBlank { "Live Broadcast" }
                    val viewers = (doc.getLong("viewerCount") ?: 0L).toInt().coerceAtLeast(0)
                    val card = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = (60 * dp).toInt()
                        background = GradientDrawable().apply {
                            cornerRadius = 14f * dp
                            setColor(Color.parseColor("#FFFDF2F2"))
                            setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#FFFCA5A5"))
                        }
                        setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (8 * dp).toInt() }
                        setOnClickListener {
                            startActivity(Intent(requireContext(), LiveBroadcastActivity::class.java).apply {
                                putExtra(LiveBroadcastActivity.EXTRA_ROOM_ID, roomId)
                                putExtra(LiveBroadcastActivity.EXTRA_IS_HOST, false)
                                putExtra(LiveBroadcastActivity.EXTRA_LIVE_TITLE, "$hostName — $title")
                            })
                        }
                    }
                    val col = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(requireContext()).apply {
                        text = "$hostName • LIVE"
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor("#FF991B1B"))
                    })
                    col.addView(TextView(requireContext()).apply {
                        text = "$title • $viewers watching"
                        textSize = 12f
                        setTextColor(Color.parseColor("#FF4B5563"))
                    })
                    card.addView(col)
                    card.addView(TextView(requireContext()).apply {
                        text = "Watch"
                        textSize = 12f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        minHeight = (36 * dp).toInt()
                        setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                        background = GradientDrawable().apply {
                            cornerRadius = 18f * dp
                            setColor(Color.parseColor("#FFE53935"))
                        }
                    })
                    container.addView(card)
                }
            }
    }

    private fun launchCreator(mode: String) {
        startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
            putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, mode)
        })
    }

    private fun showAddStatusChooser() {
        val opts = arrayOf("Photo Status", "Video Status", "Text Status")
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), com.example.R.style.OzaraAlertDialogTheme)
            .setTitle("New Status Update")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> launchCreator("IMAGE")
                    1 -> launchCreator("VIDEO")
                    2 -> launchCreator("TEXT")
                }
            }
            .show()
    }

    private fun openViewer(statusId: String) {
        startActivity(Intent(requireContext(), StatusViewerActivity::class.java).apply {
            putExtra(StatusViewerActivity.EXTRA_STATUS_ID, statusId)
        })
    }

    override fun onDestroyView() {
        liveRoomsReg?.remove()
        liveRoomsReg = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val PREFS_FOLLOWED_CHANNELS = "ozara_followed_channels"
    }
}

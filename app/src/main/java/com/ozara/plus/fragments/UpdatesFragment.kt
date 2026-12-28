package com.ozara.plus.fragments

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.databinding.FragmentUpdatesBinding
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.MainSearchViewModel
import com.ozara.plus.adapters.ChannelFollowAdapter
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.OzaraDatabase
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

        binding.fabAddStatus.setOnClickListener {
            startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "VIDEO")
            })
        }
        binding.rowMyStatus.setOnClickListener {
            startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "VIDEO")
            })
        }
        binding.btnCreateVideoStatus.setOnClickListener {
            startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "VIDEO")
            })
        }
        binding.btnCreateTextStatus.setOnClickListener {
            startActivity(Intent(requireContext(), StatusCreatorActivity::class.java).apply {
                putExtra(StatusCreatorActivity.EXTRA_INITIAL_MODE, "TEXT")
            })
        }
        binding.btnSyncStatuses.setOnClickListener {
            OzaraSyncWorker.triggerImmediate(requireContext())
            OzaraUiUtils.showToast(requireContext(), "Syncing status & chats...")
        }

        viewLifecycleOwner.lifecycleScope.launch {
            AccountManager.observeActiveAccount(requireContext()).collect { acc ->
                if (acc != null) {
                    OzaraUiUtils.bindAvatar(binding.imgMyStatusAvatar, binding.tvMyStatusInitial, acc.displayName, acc.profilePicUrl)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            SyncStatusBus.state.collect { state ->
                when (state) {
                    SyncUiState.SYNCING -> {
                        binding.tvSyncLabel.visibility = View.VISIBLE
                        binding.tvSyncLabel.text = "Syncing..."
                    }
                    SyncUiState.OFFLINE -> {
                        binding.tvSyncLabel.visibility = View.VISIBLE
                        binding.tvSyncLabel.text = "Waiting..."
                    }
                    SyncUiState.DONE -> {
                        binding.tvSyncLabel.visibility = View.VISIBLE
                        binding.tvSyncLabel.text = "Synced ✓"
                    }
                    SyncUiState.IDLE -> binding.tvSyncLabel.visibility = View.GONE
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
                binding.tvMyStatusSub.text = if (myStatuses.isEmpty()) {
                    "Tap to add status update"
                } else {
                    "${myStatuses.size} active • ${if (myStatuses.any { it.pendingSync }) "Waiting..." else "Synced"}"
                }
                binding.myStatusRing.setBackgroundResource(
                    if (myStatuses.isNotEmpty()) com.example.R.drawable.bg_status_ring_green_3dp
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
                binding.tvChannelsSectionLabel.visibility = if (channels.isEmpty()) View.GONE else View.VISIBLE
                channelsAdapter.submitList(channels)
            }
        }
    }

    private fun openViewer(statusId: String) {
        startActivity(Intent(requireContext(), StatusViewerActivity::class.java).apply {
            putExtra(StatusViewerActivity.EXTRA_STATUS_ID, statusId)
        })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val PREFS_FOLLOWED_CHANNELS = "ozara_followed_channels"
    }
}

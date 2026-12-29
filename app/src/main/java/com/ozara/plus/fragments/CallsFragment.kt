package com.ozara.plus.fragments

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.databinding.FragmentCallsBinding
import com.ozara.plus.activities.CallActivity
import com.ozara.plus.activities.MainSearchViewModel
import com.ozara.plus.adapters.CallLogAdapter
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

class CallsFragment : Fragment() {

    private var _binding: FragmentCallsBinding? = null
    private val binding get() = _binding!!
    private val searchViewModel: MainSearchViewModel by activityViewModels()
    private val localCallsQuery = MutableStateFlow("")
    private val selectedFilter = MutableStateFlow("ALL")

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCallsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val adapter = CallLogAdapter { item, type ->
            startActivity(Intent(requireContext(), CallActivity::class.java).apply {
                putExtra(CallActivity.EXTRA_PEER_UID, item.peerUid)
                putExtra(CallActivity.EXTRA_PEER_NAME, item.peerName)
                putExtra(CallActivity.EXTRA_CALL_TYPE, type)
            })
        }
        binding.rvCalls.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCalls.adapter = adapter

        val filterChips = listOf(
            binding.chipCallsAll to "ALL",
            binding.chipCallsMissed to "MISSED",
            binding.chipCallsGroups to "GROUPS",
            binding.chipCallsVideo to "VIDEO"
        )
        filterChips.forEach { (chip, key) ->
            chip.setOnClickListener {
                selectedFilter.value = key
                filterChips.forEach { (v, tag) ->
                    v.setBackgroundResource(
                        if (tag == key) R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
                    )
                }
            }
        }

        binding.etSearchCalls.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                localCallsQuery.value = s?.toString().orEmpty()
            }
        })

        binding.fabNewCall.setOnClickListener {
            showNewCallContactPicker()
        }

        binding.rowCreateCallLink.setOnClickListener {
            showCreateCallLinkDialog()
        }

        binding.btnClearCalls.setOnClickListener {
            confirmClearCallLog()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                OzaraRepository.observeCalls(requireContext()),
                searchViewModel.searchQuery,
                localCallsQuery,
                selectedFilter
            ) { list, globalQ, localQ, filter ->
                val clean = (localQ.ifBlank { globalQ }).trim().lowercase()
                list.filter { item ->
                    val filterMatch = when (filter) {
                        "MISSED" -> item.direction.equals("MISSED", ignoreCase = true)
                        "GROUPS" -> item.peerName.contains("Group", ignoreCase = true) ||
                            item.peerName.contains("Room", ignoreCase = true) ||
                            item.peerUid.contains("group", ignoreCase = true) ||
                            item.callType.equals("GROUP", ignoreCase = true)
                        "VIDEO" -> item.callType.equals("VIDEO", ignoreCase = true)
                        else -> true
                    }
                    val searchMatch = clean.isBlank() || item.peerName.lowercase().contains(clean)
                    filterMatch && searchMatch
                }
            }.collect { filtered ->
                adapter.submitList(filtered)
                binding.emptyCalls.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun showNewCallContactPicker() {
        viewLifecycleOwner.lifecycleScope.launch {
            val peers = OzaraRepository.observeChats(requireContext()).first()
                .filter { !it.isSavedMessages && !it.isChannel && !it.isBot }
            if (peers.isEmpty()) {
                (activity as? androidx.appcompat.app.AppCompatActivity)?.let {
                    com.ozara.plus.activities.MainSheetsHelper.showFindFriendByNumberSheet(it)
                }
                return@launch
            }
            val names = peers.map { it.peerName }.toTypedArray()
            AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
                .setTitle("Start New Call")
                .setItems(names) { _, idx ->
                    val picked = peers.getOrNull(idx) ?: return@setItems
                    AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
                        .setTitle("Call ${picked.peerName}")
                        .setPositiveButton("Video Call") { _, _ ->
                            launchCall(picked.peerUid, picked.peerName, "VIDEO")
                        }
                        .setNegativeButton("Voice Call") { _, _ ->
                            launchCall(picked.peerUid, picked.peerName, "VOICE")
                        }
                        .show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun showCreateCallLinkDialog() {
        val code = UUID.randomUUID().toString().replace("-", "").take(10)
        val link = "https://ozara.app/call/$code"
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle("Call Link Created")
            .setMessage("Anyone on OZARA+ can use this link to join your call:\n\n$link")
            .setPositiveButton("Share Link") { _, _ ->
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Join my OZARA+ call: $link")
                        },
                        "Share call link"
                    )
                )
            }
            .setNeutralButton("Copy") { _, _ ->
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("OZARA+ Call Link", link))
                OzaraUiUtils.showToast(requireContext(), "Call link copied")
            }
            .setNegativeButton("Join Now") { _, _ ->
                launchCall("call_link_$code", "Call Link Room", "VIDEO")
            }
            .show()
    }

    private fun confirmClearCallLog() {
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle("Clear call log?")
            .setMessage("Remove all call history entries from this device?")
            .setPositiveButton("Clear") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    OzaraDatabase.getInstance(requireContext()).callDao().clearAll()
                    OzaraUiUtils.showToast(requireContext(), "Call log cleared")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun launchCall(peerUid: String, peerName: String, type: String) {
        startActivity(Intent(requireContext(), CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_PEER_UID, peerUid)
            putExtra(CallActivity.EXTRA_PEER_NAME, peerName)
            putExtra(CallActivity.EXTRA_CALL_TYPE, type)
        })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

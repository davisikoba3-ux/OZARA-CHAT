package com.ozara.plus.fragments

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch
import com.example.R
import com.example.databinding.FragmentToolsBinding
import com.ozara.plus.activities.AdminStudioActivity
import com.ozara.plus.activities.BrowserActivity
import com.ozara.plus.activities.MainActivity
import com.ozara.plus.activities.ProfileActivity
import com.ozara.plus.activities.SettingsActivity
import com.ozara.plus.activities.StorageBackupActivity
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.telegram.StickerMakerActivity
import com.ozara.plus.tv.TvActivity

class ToolsFragment : Fragment() {

    private var _binding: FragmentToolsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentToolsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnToolsBack.setOnClickListener {
            (activity as? MainActivity)?.switchToTab(R.id.nav_chats)
        }

        binding.btnToolsSearch.setOnClickListener {
            val showing = binding.toolsSearchBar.visibility == View.VISIBLE
            binding.toolsSearchBar.visibility = if (showing) View.GONE else View.VISIBLE
            if (showing) {
                binding.etToolsSearch.setText("")
                filterToolRows("")
            } else {
                binding.etToolsSearch.requestFocus()
            }
        }

        binding.btnToolsSearchClear.setOnClickListener {
            binding.etToolsSearch.setText("")
            filterToolRows("")
            binding.toolsSearchBar.visibility = View.GONE
        }

        binding.etToolsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                filterToolRows(s?.toString().orEmpty())
            }
        })

        binding.btnToolsMore.setOnClickListener {
            (activity as? AppCompatActivity)?.let { act ->
                com.ozara.plus.activities.MainSheetsHelper.showToolsOverflowMenu(act)
            }
        }

        binding.rowToolAdmin.visibility = View.GONE
        binding.divToolAdmin.visibility = View.GONE
        viewLifecycleOwner.lifecycleScope.launch {
            val isAdminUser = com.ozara.plus.firebase.OzaraCountryControl.verifyIsAdmin(requireContext())
            if (_binding != null) {
                binding.rowToolAdmin.visibility = if (isAdminUser) View.VISIBLE else View.GONE
                binding.divToolAdmin.visibility = if (isAdminUser) View.VISIBLE else View.GONE
            }
        }

        // 10 Clean WhatsApp-style Tool Rows
        binding.rowToolStickers.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), StickerMakerActivity::class.java))
        }
        binding.rowToolAiAssistant.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), com.ozara.plus.activities.AiAssistantActivity::class.java))
        }
        binding.rowToolAvatar.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), ProfileActivity::class.java))
        }
        binding.rowToolLiveTv.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), TvActivity::class.java))
        }
        binding.rowToolBrowser.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), BrowserActivity::class.java))
        }
        binding.rowToolDvr.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), TvActivity::class.java))
        }
        binding.rowToolVault.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), StorageBackupActivity::class.java))
        }
        binding.rowToolFiles.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), StorageBackupActivity::class.java))
        }
        binding.rowToolSettings.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), SettingsActivity::class.java))
        }
        binding.rowToolAdmin.setOnClickListener {
            com.ozara.plus.utils.OzaraMotion.openActivityIos(requireActivity(), Intent(requireContext(), AdminStudioActivity::class.java))
        }
        binding.rowToolHelp.setOnClickListener {
            AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
                .setTitle("OZARA+ Help")
                .setMessage(
                    "• Chats: Tap + to start direct chats, groups, or broadcast channels.\n" +
                        "• Updates: Share Text, Photo, or Video Status (24h auto-expiry).\n" +
                        "• Live TV & DVR: Watch, record offline, or cast HD channels to your TV."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun filterToolRows(query: String) {
        val q = query.trim().lowercase()
        val entries: List<Triple<View, View?, String>> = listOf(
            Triple(binding.rowToolStickers, binding.divToolStickers, "stickers express fun packs"),
            Triple(binding.rowToolAiAssistant, binding.divToolAiAssistant, "oza ai meta style chat images"),
            Triple(binding.rowToolAvatar, binding.divToolAvatar, "avatar personal 3d profile"),
            Triple(binding.rowToolLiveTv, binding.divToolLiveTv, "live tv watch channels hd"),
            Triple(binding.rowToolBrowser, binding.divToolBrowser, "browser fast private web"),
            Triple(binding.rowToolDvr, binding.divToolDvr, "dvr record replay shows"),
            Triple(binding.rowToolVault, binding.divToolVault, "vault keep files safe hidden backup"),
            Triple(binding.rowToolFiles, binding.divToolFiles, "files manage shared documents storage"),
            Triple(binding.rowToolSettings, binding.divToolSettings, "settings app preferences"),
            Triple(binding.rowToolAdmin, binding.divToolAdmin, "admin manage groups controls"),
            Triple(binding.rowToolHelp, null, "help faqs support center")
        )
        val isAdminUser = com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail(
            runCatching { com.google.firebase.Firebase.auth.currentUser?.email }.getOrNull()
        )
        entries.forEach { (row, divider, keywords) ->
            val allowed = if (row === binding.rowToolAdmin) isAdminUser else true
            val visible = allowed && (q.isBlank() || keywords.contains(q))
            row.visibility = if (visible) View.VISIBLE else View.GONE
            divider?.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

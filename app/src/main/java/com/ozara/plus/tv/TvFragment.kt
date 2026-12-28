package com.ozara.plus.tv

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.data.LiveTvCatalog
import com.example.R
import com.example.databinding.FragmentTvBinding
import com.example.databinding.ItemChannelBinding
import com.example.databinding.ItemLiveBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.activities.ProfileActivity
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.TvChannelItem
import com.ozara.plus.utils.TvFilterCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TvFragment : Fragment() {

    private var _binding: FragmentTvBinding? = null
    private val binding get() = _binding!!

    private var allChannels: List<TvChannelItem> = emptyList()
    private var selectedCategory: TvFilterCategory = TvFilterCategory.ALL
    private var searchQuery: String = ""
    private var currentFeatured: TvChannelItem? = null
    private var pendingExportFile: File? = null

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private val exportRecordingLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val src = pendingExportFile ?: return@registerForActivityResult
        pendingExportFile = null
        if (destUri != null && src.exists()) {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    requireContext().contentResolver.openOutputStream(destUri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main) {
                        OzaraUiUtils.showToast(requireContext(), "Exported recording")
                    }
                }.onFailure {
                    withContext(Dispatchers.Main) {
                        OzaraUiUtils.showToast(requireContext(), "Export failed")
                    }
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTvBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupWordmark()
        binding.btnTvBack.setOnClickListener { requireActivity().finish() }
        binding.btnTvProfile.setOnClickListener {
            startActivity(Intent(requireContext(), ProfileActivity::class.java))
        }
        binding.btnTvRecordingsLibrary.setOnClickListener { showSavedRecordingsSheet() }
        binding.btnTvObPayPass.setOnClickListener { ObPayPassSheet.show(requireContext()) }
        binding.btnTvHeaderCast.setOnClickListener {
            val ch = currentFeatured ?: allChannels.firstOrNull() ?: return@setOnClickListener
            TvCastHelper.showCastSheet(requireActivity(), ch)
        }
        LiveTvCatalog.loadLocal(requireContext())
        allChannels = OzaraRepository.getAllTvAndRadioChannels()
        binding.btnStopBannerRec.setOnClickListener {
            val saved = TvStreamRecorder.stopRecording(requireContext())
            if (saved != null) {
                OzaraUiUtils.showToast(requireContext(), "Saved recording (${TvStreamRecorder.formatBytes(saved.length())})")
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            AccountManager.observeActiveAccount(requireContext()).collect { acc ->
                if (acc != null) {
                    OzaraUiUtils.bindAvatar(binding.imgTvProfilePic, binding.tvTvProfileInitial, acc.displayName, acc.profilePicUrl)
                }
            }
        }

        categoryAdapter = CategoryAdapter(
            listOf(
                TvFilterCategory.ALL,
                TvFilterCategory.NEWS,
                TvFilterCategory.MUSIC,
                TvFilterCategory.SPORTS,
                TvFilterCategory.MOVIES
            )
        ) { cat ->
            selectedCategory = cat
            categoryAdapter.notifyDataSetChanged()
            applyFilter()
        }
        binding.rvTvCategories.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvTvCategories.adapter = categoryAdapter

        channelAdapter = ChannelAdapter(
            onPlay = { ch -> openPlayer(ch) },
            onToggleRecord = { ch -> toggleChannelRecording(ch) },
            onCast = { ch -> TvCastHelper.showCastSheet(requireActivity(), ch) }
        )
        // Clean full-width Broadcast List Layout (NO GRID)
        binding.rvTvChannels.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTvChannels.adapter = channelAdapter

        binding.etTvSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                applyFilter()
            }
        })

        observeRecordingState()
        viewLifecycleOwner.lifecycleScope.launch {
            LiveTvCatalog.activeChannelsFlow.collect {
                allChannels = OzaraRepository.getAllTvAndRadioChannels()
                applyFilter()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            LiveTvHealthStore.offlineChannelIds.collect { offlineIds ->
                channelAdapter.offlineIds = offlineIds
                channelAdapter.notifyDataSetChanged()
            }
        }
        applyFilter()
    }

    private fun setupWordmark() {
        val text = "OZARA+ TV"
        val span = SpannableString(text).apply {
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.ozara_white)),
                0,
                5,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.ozara_blue_primary)),
                5,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvBrandWordmark.text = span
    }

    private fun observeRecordingState() {
        viewLifecycleOwner.lifecycleScope.launch {
            TvStreamRecorder.state.collect { rec ->
                if (rec.isRecording) {
                    binding.tvActiveRecBanner.visibility = View.VISIBLE
                    binding.tvActiveRecText.text =
                        "REC • ${rec.channelName} • ${TvStreamRecorder.formatElapsed(rec.elapsedSec)} (${TvStreamRecorder.formatBytes(rec.bytesWritten)})"
                } else {
                    binding.tvActiveRecBanner.visibility = View.GONE
                }
                updateHeroCard(currentFeatured, rec)
                channelAdapter.activeRecordingChannelId = if (rec.isRecording) rec.channelId else ""
                channelAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun applyFilter() {
        val q = searchQuery.trim().lowercase()
        val filtered = allChannels.filter { ch ->
            val catMatch = when (selectedCategory) {
                TvFilterCategory.ALL -> true
                TvFilterCategory.LIVE -> ch.isLive
                TvFilterCategory.MUSIC -> ch.categoryTag == TvFilterCategory.MUSIC || ch.categoryTag == TvFilterCategory.RADIO
                else -> ch.categoryTag == selectedCategory
            }
            val searchMatch = q.isBlank() ||
                ch.name.lowercase().contains(q) ||
                ch.displayCategory.lowercase().contains(q) ||
                ch.epgNow.lowercase().contains(q)
            catMatch && searchMatch
        }

        val hero = filtered.firstOrNull { it.streamUrl.isNotBlank() } ?: filtered.firstOrNull() ?: allChannels.firstOrNull()
        currentFeatured = hero
        updateHeroCard(hero, TvStreamRecorder.state.value)
        channelAdapter.submit(filtered)
    }

    private fun updateHeroCard(hero: TvChannelItem?, rec: TvRecordingState) {
        if (hero == null) {
            binding.heroBroadcastCard.visibility = View.GONE
            return
        }
        binding.heroBroadcastCard.visibility = View.VISIBLE
        binding.imgHeroBanner.setImageResource(
            OzaraUiUtils.resolveTvArtworkRes(hero.name, hero.isRadioAudioOnly, hero.displayCategory)
        )
        binding.tvHeroCategory.text = hero.displayCategory
        binding.tvHeroTitle.text = hero.name
        binding.tvHeroEpg.text = "Now: ${hero.epgNow}"
        binding.tvHeroNext.text = "Next: ${hero.epgNext}"

        val isRecThis = rec.isRecording && rec.channelId == hero.id
        binding.btnHeroRecord.text = if (isRecThis) "■ Stop REC" else "● Record"
        binding.btnHeroRecord.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (isRecThis) R.color.ozara_error_red else R.color.ozara_white
            )
        )

        binding.btnHeroWatch.setOnClickListener { openPlayer(hero) }
        binding.btnHeroRecord.setOnClickListener { toggleChannelRecording(hero) }
        binding.btnHeroCast.setOnClickListener { TvCastHelper.showCastSheet(requireActivity(), hero) }
    }

    private fun toggleChannelRecording(ch: TvChannelItem) {
        val cur = TvStreamRecorder.state.value
        if (cur.isRecording && cur.channelId == ch.id) {
            val saved = TvStreamRecorder.stopRecording(requireContext())
            if (saved != null) {
                OzaraUiUtils.showToast(
                    requireContext(),
                    "Saved ${ch.name} (${TvStreamRecorder.formatBytes(saved.length())})"
                )
            }
            return
        }
        if (ch.streamUrl.isBlank()) {
            OzaraUiUtils.showToast(requireContext(), "${ch.name} is an embed channel; use Cast or Watch Live")
            return
        }
        val labels = arrayOf(
            "Record Continuously (background)",
            "Stop after 15 minutes",
            "Stop after 30 minutes",
            "Stop after 1 hour",
            "Stop after 2 hours"
        )
        val seconds = intArrayOf(0, 15 * 60, 30 * 60, 60 * 60, 120 * 60)
        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
            .setTitle("Record ${ch.name}")
            .setItems(labels) { _, idx ->
                val started = TvStreamRecorder.startRecording(requireContext(), ch, seconds[idx])
                if (started) {
                    OzaraUiUtils.showToast(
                        requireContext(),
                        "Recording ${ch.name} in background — safe to exit app"
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openPlayer(ch: TvChannelItem) {
        startActivity(Intent(requireContext(), TvPlayerActivity::class.java).apply {
            putExtra(TvPlayerActivity.EXTRA_CHANNEL_ID, ch.id)
        })
    }

    private fun showSavedRecordingsSheet() {
        val list = TvStreamRecorder.listRecordings(requireContext())
        val sheet = BottomSheetDialog(requireContext(), R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 44)
        }
        val title = TextView(requireContext()).apply {
            text = "Saved TV & Radio Recordings (${list.size})"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, 16)
        }
        root.addView(title)

        if (list.isEmpty()) {
            val empty = TextView(requireContext()).apply {
                text = "No saved recordings yet.\nTap the Record button on any live TV or Radio channel to capture it offline."
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                setPadding(0, 8, 0, 16)
            }
            root.addView(empty)
        } else {
            list.forEach { rec ->
                val card = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    setPadding(28, 22, 28, 22)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 16 }
                }

                val nameTv = TextView(requireContext()).apply {
                    text = rec.title
                    textSize = 15f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                }
                val metaTv = TextView(requireContext()).apply {
                    val kind = if (rec.isAudioOnly) "Audio Recording" else "Video TS"
                    text = "$kind • ${TvStreamRecorder.formatBytes(rec.sizeBytes)} • ${OzaraFormatters.formatTime(rec.modifiedMs)}"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                    setPadding(0, 4, 0, 12)
                }

                val actionsRow = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                val playBtn = TextView(requireContext()).apply {
                    text = "▶ Play"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                    setBackgroundResource(R.drawable.bg_blue_button_20)
                    setPadding(24, 12, 24, 12)
                    setOnClickListener {
                        sheet.dismiss()
                        startActivity(Intent(requireContext(), TvPlayerActivity::class.java).apply {
                            putExtra(TvPlayerActivity.EXTRA_LOCAL_RECORDING_PATH, rec.file.absolutePath)
                            putExtra(TvPlayerActivity.EXTRA_LOCAL_RECORDING_TITLE, rec.title)
                        })
                    }
                }
                val shareBtn = TextView(requireContext()).apply {
                    text = "Share"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                    setBackgroundResource(R.drawable.bg_outline_white_20)
                    setPadding(20, 12, 20, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = 10 }
                    setOnClickListener {
                        sheet.dismiss()
                        runCatching {
                            val uri = FileProvider.getUriForFile(
                                requireContext(),
                                "${requireContext().packageName}.fileprovider",
                                rec.file
                            )
                            val mime = if (rec.isAudioOnly) "audio/*" else "video/*"
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = mime
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }, "Share ${rec.title}"))
                        }.onFailure {
                            OzaraUiUtils.showToast(requireContext(), "Unable to share recording")
                        }
                    }
                }
                val renameBtn = TextView(requireContext()).apply {
                    text = "Rename"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                    setPadding(16, 12, 12, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = 6 }
                    setOnClickListener {
                        val et = EditText(requireContext()).apply {
                            setText(rec.title)
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                            setPadding(32, 24, 32, 24)
                        }
                        AlertDialog.Builder(requireContext(), R.style.OzaraAlertDialogTheme)
                            .setTitle("Rename Recording")
                            .setView(et)
                            .setPositiveButton("Save") { _, _ ->
                                val renamed = TvStreamRecorder.renameRecording(rec.file, et.text?.toString().orEmpty())
                                if (renamed != null) {
                                    sheet.dismiss()
                                    OzaraUiUtils.showToast(requireContext(), "Renamed")
                                    showSavedRecordingsSheet()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
                val exportBtn = TextView(requireContext()).apply {
                    text = "Export"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                    setPadding(12, 12, 12, 12)
                    setOnClickListener {
                        sheet.dismiss()
                        pendingExportFile = rec.file
                        exportRecordingLauncher.launch(rec.file.name)
                    }
                }
                val deleteBtn = TextView(requireContext()).apply {
                    text = "Delete"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
                    setPadding(12, 12, 8, 12)
                    setOnClickListener {
                        TvStreamRecorder.deleteRecording(rec.file)
                        sheet.dismiss()
                        OzaraUiUtils.showToast(requireContext(), "Recording deleted")
                        showSavedRecordingsSheet()
                    }
                }

                val secondaryRow = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 8, 0, 0)
                }
                actionsRow.addView(playBtn)
                actionsRow.addView(shareBtn)
                secondaryRow.addView(renameBtn)
                secondaryRow.addView(exportBtn)
                secondaryRow.addView(deleteBtn)
                card.addView(nameTv)
                card.addView(metaTv)
                card.addView(actionsRow)
                card.addView(secondaryRow)
                root.addView(card)
            }
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private inner class CategoryAdapter(
        private val items: List<TvFilterCategory>,
        private val onSelect: (TvFilterCategory) -> Unit
    ) : RecyclerView.Adapter<CategoryAdapter.Holder>() {
        inner class Holder(val b: ItemLiveBinding) : RecyclerView.ViewHolder(b.root)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemLiveBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val cat = items[position]
            holder.b.tvCategoryChip.text = cat.title
            holder.b.tvCategoryChip.setBackgroundResource(
                if (cat == selectedCategory) R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
            )
            holder.b.tvCategoryChip.setOnClickListener { onSelect(cat) }
        }
    }

    private class ChannelAdapter(
        private val onPlay: (TvChannelItem) -> Unit,
        private val onToggleRecord: (TvChannelItem) -> Unit,
        private val onCast: (TvChannelItem) -> Unit
    ) : RecyclerView.Adapter<ChannelAdapter.Holder>() {
        private var list: List<TvChannelItem> = emptyList()
        var activeRecordingChannelId: String = ""
        var offlineIds: Set<String> = emptySet()

        fun submit(newList: List<TvChannelItem>) {
            list = newList
            notifyDataSetChanged()
        }

        inner class Holder(val b: ItemChannelBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemChannelBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ch = list[position]
            val ctx = holder.b.root.context
            val isOffline = ch.id in offlineIds
            holder.b.channelCardRoot.alpha = if (isOffline) 0.65f else 1.0f
            holder.b.tvChannelName.text = ch.name
            holder.b.tvChannelCategory.text = ch.displayCategory
            holder.b.tvChannelEpg.text = "Now: ${ch.epgNow}"
            holder.b.imgChannelArt.setImageResource(
                OzaraUiUtils.resolveTvArtworkRes(ch.name, ch.isRadioAudioOnly, ch.displayCategory)
            )

            holder.b.liveBadge.visibility = if (ch.isLive || isOffline) View.VISIBLE else View.GONE
            if (isOffline) {
                holder.b.liveBadge.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 4f * ctx.resources.displayMetrics.density
                    setColor(android.graphics.Color.parseColor("#6B7280"))
                }
                holder.b.liveBadgeDot.visibility = View.GONE
                holder.b.tvLiveBadgeLabel.text = "Offline"
            } else {
                holder.b.liveBadge.setBackgroundResource(R.drawable.bg_live_badge_4)
                holder.b.liveBadgeDot.visibility = View.VISIBLE
                holder.b.tvLiveBadgeLabel.text = if (ch.isRadioAudioOnly) "RADIO" else ctx.getString(R.string.live_badge)
            }

            val isRecordingThis = activeRecordingChannelId == ch.id
            holder.b.btnRowRecord.setImageResource(
                if (isRecordingThis) R.drawable.ic_stop_24 else R.drawable.ic_record_24
            )
            holder.b.btnRowRecord.setColorFilter(
                ContextCompat.getColor(
                    ctx,
                    when {
                        isRecordingThis -> R.color.ozara_error_red
                        ch.streamUrl.isBlank() -> R.color.ozara_white_60
                        else -> R.color.ozara_white
                    }
                )
            )
            holder.b.btnRowRecord.setOnClickListener { onToggleRecord(ch) }
            holder.b.btnRowCast.setOnClickListener { onCast(ch) }

            holder.b.channelCardRoot.setOnFocusChangeListener { v, hasFocus ->
                val scale = if (hasFocus) 1.02f else 1.0f
                v.animate().scaleX(scale).scaleY(scale).setDuration(120L).start()
                v.elevation = if (hasFocus) v.resources.getDimension(R.dimen._8dp) else 0f
            }
            holder.b.channelCardRoot.setOnClickListener { onPlay(ch) }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

package com.ozara.plus.activities

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.example.R
import com.example.data.LiveTvCatalog
import com.example.databinding.ActivityAdminStudioBinding
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.tv.TvStreamRecorder
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AdminStudioActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminStudioBinding
    private var latestSnapshot: AdminDashboardSnapshot? = null
    private var activeSection: AdminSection? = null

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { destUri ->
        if (destUri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val json = buildDiagnosticsJson()
                contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(json.toString(2).toByteArray())
                }
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    OzaraUiUtils.showToast(this@AdminStudioActivity, "Exported JSON diagnostics & backup")
                }
            }.onFailure {
                withContext(Dispatchers.Main) {
                    OzaraUiUtils.showToast(this@AdminStudioActivity, "Export failed")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.adminHomeContainer.visibility = View.GONE
        binding.adminDetailContainer.visibility = View.GONE

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeSection != null) {
                    showHomeDashboard()
                } else {
                    finish()
                }
            }
        })

        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (currentUser == null || !OzaraCountryControl.isBossAdminEmail(currentUser.email)) {
            denyAccessAndClose()
            return
        }

        lifecycleScope.launch {
            val isAdmin = OzaraCountryControl.verifyIsAdmin(this@AdminStudioActivity)
            if (!isAdmin) {
                denyAccessAndClose()
                return@launch
            }
            binding.tvAdminHeaderSub.text = "Logged in as ${currentUser.email}"
            setupControls()
            LiveTvCatalog.loadLocal(this@AdminStudioActivity)
            loadDashboardData()
        }
    }

    private fun denyAccessAndClose() {
        if (isFinishing || isDestroyed) return
        OzaraUiUtils.showToast(this, "Access Denied")
        finish()
    }

    private fun setupControls() {
        binding.btnAdminBack.setOnClickListener {
            if (activeSection != null) {
                showHomeDashboard()
            } else {
                finish()
            }
        }
        binding.btnAdminRefresh.setOnClickListener {
            OzaraUiUtils.showToast(this, "Refreshing cloud dashboard...")
            loadDashboardData()
        }
        binding.btnAdminQuickCountry.setOnClickListener {
            openSection(AdminSection.BROADCAST_PUSH)
        }
        binding.btnAdminExportJson.setOnClickListener {
            exportJsonLauncher.launch("ozara_admin_backup_${System.currentTimeMillis()}.json")
        }
        binding.btnAdminClearCache.setOnClickListener {
            clearAppCache()
        }
    }

    private fun loadDashboardData() {
        lifecycleScope.launch {
            val snap = AdminCloudRepository.loadSnapshot(this@AdminStudioActivity)
            latestSnapshot = snap

            binding.tvStatTotalUsers.text = snap.users.size.toString()
            binding.tvStatLiveTvs.text = LiveTvCatalog.activeChannelsFlow.value.size.toString()
            binding.tvStatBannedUsers.text = snap.users.count { it.isBanned || it.isSuspended }.toString()
            binding.tvStatTotalStatuses.text = snap.statuses.size.toString()

            AdminPanelRenderers.renderMenuRows(
                activity = this@AdminStudioActivity,
                container = binding.adminMenuListCard,
                snapshot = snap
            ) { section ->
                openSection(section)
            }

            val currentSection = activeSection
            if (currentSection == null) {
                showHomeDashboard()
            } else {
                renderSectionDetail(currentSection, snap)
            }
        }
    }

    private fun showHomeDashboard() {
        activeSection = null
        binding.tvAdminHeaderTitle.text = "Admin Dashboard"
        binding.adminDetailContainer.visibility = View.GONE
        binding.adminHomeContainer.visibility = View.VISIBLE
        binding.adminScrollView.scrollTo(0, 0)
    }

    private fun openSection(section: AdminSection) {
        val snap = latestSnapshot ?: return
        activeSection = section
        renderSectionDetail(section, snap)
    }

    private fun renderSectionDetail(section: AdminSection, snapshot: AdminDashboardSnapshot) {
        binding.tvAdminHeaderTitle.text = section.title
        binding.adminHomeContainer.visibility = View.GONE
        binding.adminDetailContainer.visibility = View.VISIBLE
        binding.adminDetailContainer.removeAllViews()

        val refreshAction: () -> Unit = { loadDashboardData() }

        when (section) {
            AdminSection.BLUETICK -> AdminPanelRenderers.renderBlueTickPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.ALL_USERS -> AdminPanelRenderers.renderAllUsersPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.SUSPEND_BAN -> AdminPanelRenderers.renderSuspendBanPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.CHANNELS -> AdminAdvancedPanels.renderChannelsPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.GROUPS -> AdminPanelRenderers.renderGroupsPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.LINK_MONITOR -> AdminAdvancedPanels.renderLinkMonitorPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.LIVE_TVS -> AdminPanelRenderers.renderLiveTvsPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.TV_LINKS -> AdminContentPanels.renderTvLinksPanel(
                this, binding.adminDetailContainer, lifecycleScope, refreshAction
            )
            AdminSection.DELETE_EDIT -> AdminContentPanels.renderDeleteEditPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.BROADCAST_PUSH -> AdminContentPanels.renderBroadcastAndCountryPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.APP_UPDATE -> AdminContentPanels.renderAppUpdatePanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.ADD_CONTENT -> AdminContentPanels.renderAddContentPanel(
                this, binding.adminDetailContainer, lifecycleScope, refreshAction
            )
            AdminSection.SUPABASE_SERVERS -> AdminAdvancedPanels.renderSupabaseServersPanel(
                this, binding.adminDetailContainer, snapshot, lifecycleScope, refreshAction
            )
            AdminSection.AUDIT_MONITOR -> AdminAdvancedPanels.renderAuditMonitorPanel(
                this, binding.adminDetailContainer, snapshot
            )
        }
        binding.adminScrollView.scrollTo(0, 0)
    }

    private fun clearAppCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = dirSizeBytes(cacheDir) + dirSizeBytes(externalCacheDir)
            cacheDir?.deleteRecursively()
            externalCacheDir?.deleteRecursively()
            val kb = (bytes / 1024L).coerceAtLeast(0L)
            withContext(Dispatchers.Main) {
                OzaraUiUtils.showToast(this@AdminStudioActivity, "Cleared $kb KB cache")
            }
        }
    }

    private suspend fun buildDiagnosticsJson(): JSONObject {
        val db = OzaraDatabase.getInstance(this)
        val accounts = db.accountDao().getAllAccounts()
        val threads = db.chatDao().observeAllThreads().first()
        val messages = db.chatDao().getRecentMessages()
        val recordings = TvStreamRecorder.listRecordings(this)
        return JSONObject().apply {
            put("app", "OZARA+")
            put("version", BuildConfig.VERSION_NAME)
            put("exportedAtMs", System.currentTimeMillis())
            put("accountsCount", accounts.size)
            put("threadsCount", threads.size)
            put("recentMessagesCount", messages.size)
            put("recordingsCount", recordings.size)
            put("customTvChannels", JSONArray().apply {
                LiveTvCatalog.customAddedChannels.value.forEach {
                    put(JSONObject().apply {
                        put("id", it.id)
                        put("name", it.name)
                        put("streamUri", it.streamUri)
                    })
                }
            })
        }
    }

    private fun dirSizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSizeBytes(it) } ?: 0L
    }
}

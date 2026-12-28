package com.ozara.plus.activities

import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.databinding.ActivityStorageBackupBinding
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.sync.OzaraSyncWorker
import com.ozara.plus.utils.ChatLocalBackupHelper
import com.ozara.plus.utils.LocalMessageStorePrefs
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import java.util.Locale

class StorageBackupActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStorageBackupBinding

    private val createBackupFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                lifecycleScope.launch {
                    val (jsonText, stats) = ChatLocalBackupHelper.exportFullBackupJson(this@StorageBackupActivity)
                    withContext(Dispatchers.IO) {
                        contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                            writer.write(jsonText)
                        }
                    }
                    refreshStorageInfo()
                    OzaraUiUtils.showToast(
                        this@StorageBackupActivity,
                        "Exported ${stats.threadsCount} chats & ${stats.messagesCount} messages"
                    )
                }
            }
        }

    private val openBackupFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                lifecycleScope.launch {
                    runCatching {
                        val raw = withContext(Dispatchers.IO) {
                            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                        }
                        ChatLocalBackupHelper.restoreFromBackupJson(this@StorageBackupActivity, raw)
                    }.onSuccess { stats ->
                        refreshStorageInfo()
                        OzaraUiUtils.showToast(
                            this@StorageBackupActivity,
                            "Restored ${stats.threadsCount} chats & ${stats.messagesCount} messages to phone"
                        )
                    }.onFailure {
                        OzaraUiUtils.showToast(this@StorageBackupActivity, "Invalid backup file")
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStorageBackupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnStorageBack.setOnClickListener { finish() }
        val dbId = OzaraFirebase.databaseId(this)
        val pid = OzaraFirebase.projectId(this)
        binding.etVpsBaseUrl.setText("Google Cloud Firestore • $pid ($dbId)")
        binding.etVpsBaseUrl.isEnabled = false

        binding.switchAutoClearRelay.isChecked =
            LocalMessageStorePrefs.isAutoClearDeliveredRelayEnabled(this)
        binding.switchAutoClearRelay.setOnCheckedChangeListener { _, checked ->
            LocalMessageStorePrefs.setAutoClearDeliveredRelayEnabled(this, checked)
            OzaraUiUtils.showToast(
                this,
                if (checked) "Delivered 1:1 cloud relays will auto-clean after read" else "Cloud relay retention restored"
            )
        }

        refreshStorageInfo()

        binding.btnQuickSnapshotNow.setOnClickListener {
            lifecycleScope.launch {
                val (_, stats) = ChatLocalBackupHelper.exportFullBackupJson(this@StorageBackupActivity)
                refreshStorageInfo()
                OzaraUiUtils.showToast(
                    this@StorageBackupActivity,
                    "Backed up ${stats.messagesCount} messages across ${stats.threadsCount} chats on phone"
                )
            }
        }

        binding.btnRestorePhoneSnapshot.setOnClickListener {
            lifecycleScope.launch {
                val snapshot = ChatLocalBackupHelper.getLocalSnapshotFile(this@StorageBackupActivity)
                if (!snapshot.exists()) {
                    OzaraUiUtils.showToast(this@StorageBackupActivity, "No on-phone snapshot saved yet")
                    return@launch
                }
                runCatching {
                    val raw = withContext(Dispatchers.IO) { snapshot.readText() }
                    ChatLocalBackupHelper.restoreFromBackupJson(this@StorageBackupActivity, raw)
                }.onSuccess { stats ->
                    refreshStorageInfo()
                    OzaraUiUtils.showToast(
                        this@StorageBackupActivity,
                        "Restored ${stats.messagesCount} messages from phone snapshot"
                    )
                }.onFailure {
                    OzaraUiUtils.showToast(this@StorageBackupActivity, "Snapshot restore failed")
                }
            }
        }

        binding.btnClearMediaCache.setOnClickListener {
            cacheDir.deleteRecursively()
            cacheDir.mkdirs()
            refreshStorageInfo()
            OzaraUiUtils.showToast(this, "Temporary cache cleared (chats preserved)")
        }

        binding.btnSaveAndSyncNow.setOnClickListener {
            OzaraSyncWorker.triggerImmediate(this)
            lifecycleScope.launch {
                val status = OzaraFirebase.testConnection(this@StorageBackupActivity)
                OzaraUiUtils.showToast(
                    this@StorageBackupActivity,
                    if (status.connected) "Relay connected & syncing pending messages" else "Offline • Messages safe on phone"
                )
            }
        }

        binding.btnExportLocalBackup.setOnClickListener {
            createBackupFile.launch("ozara_phone_backup_${System.currentTimeMillis()}.json")
        }

        binding.btnImportLocalBackup.setOnClickListener {
            openBackupFile.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
    }

    private fun refreshStorageInfo() {
        lifecycleScope.launch {
            val (mediaLabel, threadsCount, msgCount, stickersCount) = withContext(Dispatchers.IO) {
                val mediaDir = File(filesDir, "ozara_media")
                val bytes = mediaDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                val label = if (bytes >= 1024L * 1024L) {
                    String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
                } else {
                    "${(bytes / 1024L).coerceAtLeast(0L)} KB"
                }
                val db = OzaraDatabase.getInstance(this@StorageBackupActivity)
                val tCount = db.chatDao().getThreadsCountSync()
                val mCount = db.chatDao().getMessagesCountSync()
                val sCount = db.stickerDao().getAllStickersSync().size
                Quad(label, tCount, mCount, sCount)
            }
            val lastMs = LocalMessageStorePrefs.getLastBackupMs(this@StorageBackupActivity)
            val lastStr = if (lastMs > 0L) {
                DateFormat.format("MMM d, h:mm a", Date(lastMs)).toString()
            } else {
                "Never"
            }
            val snapshotExists = ChatLocalBackupHelper.getLocalSnapshotFile(this@StorageBackupActivity).exists()
            binding.btnRestorePhoneSnapshot.visibility = if (snapshotExists) View.VISIBLE else View.GONE
            binding.tvStorageSummary.text =
                "Chats on Phone: $threadsCount\n" +
                    "Messages Kept on Phone: $msgCount\n" +
                    "Custom Stickers Saved: $stickersCount\n" +
                    "Media Saved on Phone: $mediaLabel\n" +
                    "Last Local Backup: $lastStr"
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}

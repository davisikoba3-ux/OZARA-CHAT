package com.ozara.plus.sync

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OperationType
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.firebase.OzaraFirestoreSync
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import java.util.concurrent.TimeUnit

enum class SyncUiState {
    IDLE,
    SYNCING,
    DONE,
    OFFLINE
}

object SyncStatusBus {
    private val _state = MutableStateFlow(SyncUiState.IDLE)
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    fun update(newState: SyncUiState) {
        _state.value = newState
    }
}

class OzaraSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!OzaraFormatters.isOnline(applicationContext)) {
            SyncStatusBus.update(SyncUiState.OFFLINE)
            return@withContext Result.retry()
        }

        SyncStatusBus.update(SyncUiState.SYNCING)
        val db = OzaraDatabase.getInstance(applicationContext)
        val now = System.currentTimeMillis()
        db.statusDao().purgeExpired(now)
        db.chatDao().purgeExpiredMessages(now)

        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        val account = AccountManager.getActiveAccount(applicationContext)
        if (firebaseUid.isNullOrBlank() || account == null) {
            SyncStatusBus.update(SyncUiState.DONE)
            return@withContext Result.success()
        }

        // Ensure real-time Firestore listeners are active and FCM token is up to date
        OzaraFirestoreSync.start(applicationContext)
        AccountManager.syncFcmTokenBestEffort(applicationContext)

        // 1. Retry any pending / failed local outgoing messages via Firestore + Storage
        val pendingMsgs = db.chatDao().getPendingMessages()
        for (msg in pendingMsgs) {
            runCatching {
                OzaraRepository.retryFailedMessage(applicationContext, msg.id)
            }
        }

        // 2. Push any pending offline statuses to Firestore + Storage
        val pendingStatuses = db.statusDao().getPendingStatuses(now)
        for (st in pendingStatuses) {
            try {
                var mediaUrl = st.mediaLocalPath
                if (mediaUrl.isNotBlank() && !mediaUrl.startsWith("http") && File(mediaUrl).exists()) {
                    val file = File(mediaUrl)
                    val safeName = file.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val ref = OzaraFirebase.storage().reference.child("statuses/${st.id}/$safeName")
                    ref.putFile(Uri.fromFile(file)).await()
                    mediaUrl = ref.downloadUrl.await().toString()
                }
                OzaraFirebase.firestore(applicationContext)
                    .collection("statuses")
                    .document(st.id)
                    .set(
                        hashMapOf(
                            "id" to st.id,
                            "userId" to firebaseUid,
                            "username" to st.username,
                            "userAvatarUrl" to st.userAvatarUrl,
                            "caption" to st.caption,
                            "mediaType" to st.mediaType,
                            "mediaUrl" to mediaUrl,
                            "bgColorHex" to st.bgColorHex,
                            "overlayText" to st.overlayText,
                            "overlayColorHex" to st.overlayColorHex,
                            "privacyMode" to st.privacyMode,
                            "active" to true,
                            "expiresAt" to Timestamp(Date(st.expiresAtMs)),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    )
                    .await()
                db.statusDao().upsert(
                    st.copy(
                        mediaLocalPath = mediaUrl.ifBlank { st.mediaLocalPath },
                        pendingSync = false
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "statuses/${st.id}")
            }
        }

        SyncStatusBus.update(SyncUiState.DONE)
        Result.success()
    }

    companion object {
        private const val PERIODIC_SYNC_NAME = "ozara_v5_periodic_sync"

        fun schedulePeriodic(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<OzaraSyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_SYNC_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun triggerImmediate(context: Context) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<OzaraSyncWorker>().build()
                WorkManager.getInstance(context).enqueue(req)
            }
        }
    }
}

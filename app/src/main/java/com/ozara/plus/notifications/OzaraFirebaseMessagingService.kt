package com.ozara.plus.notifications

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.sync.OzaraSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OzaraFirebaseMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        if (token.isBlank()) return
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull() ?: return
        if (uid.isBlank()) return
        scope.launch {
            AccountManager.syncFcmTokenBestEffort(applicationContext)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"].orEmpty().lowercase()

        when (type) {
            "message" -> {
                val chatId = data["chatId"].orEmpty()
                val senderName = data["senderName"].orEmpty().ifBlank { "OZARA+" }
                val body = data["body"].orEmpty().ifBlank { data["preview"].orEmpty().ifBlank { "New message" } }
                val isGroup = data["isGroup"] == "true"
                val groupTitle = data["groupTitle"]?.takeIf { it.isNotBlank() }
                val unreadCount = data["unreadCount"]?.toIntOrNull() ?: 0
                OzaraSyncWorker.triggerImmediate(applicationContext)
                if (chatId.isNotBlank()) {
                    OzaraNotificationManager.showMessageNotification(
                        context = applicationContext,
                        chatId = chatId,
                        senderName = senderName,
                        messageText = body,
                        unreadCount = unreadCount,
                        isGroup = isGroup,
                        groupTitle = groupTitle
                    )
                }
            }

            "call" -> {
                val callId = data["callId"].orEmpty()
                val callerId = data["callerId"].orEmpty().ifBlank { data["peerUid"].orEmpty() }
                val callerName = data["callerName"].orEmpty().ifBlank { "OZARA+ Caller" }
                val callType = data["callType"].orEmpty().ifBlank { "VOICE" }
                if (callerId.isNotBlank()) {
                    OzaraNotificationManager.showIncomingCallNotification(
                        context = applicationContext,
                        peerUid = callerId,
                        peerName = callerName,
                        callType = callType,
                        callId = callId
                    )
                }
            }

            "status" -> {
                val user = data["username"].orEmpty().ifBlank { "Contact" }
                val caption = data["caption"].orEmpty().ifBlank { "Posted a new 24h status update" }
                OzaraNotificationManager.showUpdateNotification(
                    context = applicationContext,
                    title = "$user posted a Status",
                    body = caption
                )
            }

            "announcement" -> {
                val title = data["title"].orEmpty().ifBlank { "OZARA+ Official" }
                val body = data["body"].orEmpty()
                if (body.isNotBlank()) {
                    OzaraNotificationManager.showUpdateNotification(
                        context = applicationContext,
                        title = title,
                        body = body
                    )
                }
            }

            "country_control" -> {
                val iso = data["countryCode"].orEmpty().ifBlank {
                    getSharedPreferences("ozara_v5_account_prefs", MODE_PRIVATE)
                        .getString("country_code", "UG").orEmpty()
                }.ifBlank { "UG" }
                scope.launch {
                    runCatching {
                        com.ozara.plus.firebase.OzaraCountryControl.refreshForCountry(applicationContext, iso)
                    }
                }
                val notice = data["notice"].orEmpty().ifBlank { data["body"].orEmpty() }
                if (notice.isNotBlank()) {
                    OzaraNotificationManager.showUpdateNotification(
                        context = applicationContext,
                        title = "OZARA+ Region Notice",
                        body = notice
                    )
                }
            }

            "tv_catalog", "catalog" -> {
                scope.launch {
                    runCatching {
                        com.ozara.plus.firebase.OzaraFirestoreSync.refreshTvCatalog(applicationContext)
                    }
                }
            }

            else -> {
                val notifTitle = message.notification?.title ?: data["title"].orEmpty()
                val notifBody = message.notification?.body ?: data["body"].orEmpty()
                if (notifTitle.isNotBlank() || notifBody.isNotBlank()) {
                    OzaraNotificationManager.showUpdateNotification(
                        context = applicationContext,
                        title = notifTitle.ifBlank { "OZARA+" },
                        body = notifBody
                    )
                }
            }
        }
    }
}

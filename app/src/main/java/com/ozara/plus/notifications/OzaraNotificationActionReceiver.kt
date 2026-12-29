package com.ozara.plus.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.ozara.plus.utils.OzaraRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OzaraNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                when (intent.action) {
                    ACTION_INLINE_REPLY -> {
                        val results = RemoteInput.getResultsFromIntent(intent)
                        val replyText = results?.getCharSequence(OzaraNotificationManager.KEY_TEXT_REPLY)
                            ?.toString()
                            ?.trim()
                            .orEmpty()
                        val chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
                        val peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty()
                        val isGroup = intent.getBooleanExtra(EXTRA_IS_GROUP, false)
                        val groupTitle = intent.getStringExtra(EXTRA_GROUP_TITLE)?.takeIf { it.isNotBlank() }

                        if (chatId.isNotBlank() && replyText.isNotBlank()) {
                            val sent = OzaraRepository.sendChatMessage(context, chatId, replyText)
                            if (sent != null && sent.deliveryState != "FAILED") {
                                OzaraRepository.markChatRead(context, chatId)
                                OzaraNotificationManager.appendInlineReplyAndUpdate(
                                    context = context,
                                    chatId = chatId,
                                    peerName = peerName,
                                    replyText = replyText,
                                    isGroup = isGroup,
                                    groupTitle = groupTitle
                                )
                            } else {
                                OzaraNotificationManager.showReplyFailedNotification(
                                    context = context,
                                    chatId = chatId,
                                    peerName = peerName,
                                    isGroup = isGroup,
                                    groupTitle = groupTitle
                                )
                            }
                        }
                    }

                    ACTION_MARK_READ -> {
                        val chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
                        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, chatId.hashCode())
                        if (chatId.isNotBlank()) {
                            OzaraRepository.markChatRead(context, chatId)
                            OzaraNotificationManager.cancelChatNotification(context, chatId)
                        } else {
                            OzaraNotificationManager.cancelNotification(context, notifId)
                        }
                    }

                    ACTION_DISMISS_CHAT -> {
                        val chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
                        if (chatId.isNotBlank()) {
                            OzaraNotificationManager.clearChatHistory(context, chatId)
                        }
                    }

                    ACTION_DECLINE_CALL -> {
                        val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
                        val peerUid = intent.getStringExtra(EXTRA_PEER_UID).orEmpty()
                        val peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty()
                        val callType = intent.getStringExtra(EXTRA_CALL_TYPE) ?: "VOICE"
                        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
                        if (callId.isNotBlank()) {
                            runCatching {
                                com.ozara.plus.firebase.OzaraFirebase.firestore(context)
                                    .collection("calls")
                                    .document(callId)
                                    .update(
                                        mapOf(
                                            "status" to "DECLINED",
                                            "endedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                                        )
                                    )
                            }
                        }
                        if (peerUid.isNotBlank()) {
                            OzaraRepository.recordCall(
                                context = context,
                                peerUid = peerUid,
                                peerName = peerName.ifBlank { "Contact" },
                                callType = callType,
                                direction = "MISSED",
                                durationSec = 0
                            )
                        }
                        OzaraNotificationManager.stopVibration(context)
                        OzaraNotificationManager.cancelNotification(context, notifId)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_INLINE_REPLY = "com.ozara.plus.ACTION_INLINE_REPLY"
        const val ACTION_MARK_READ = "com.ozara.plus.ACTION_MARK_READ"
        const val ACTION_DISMISS_CHAT = "com.ozara.plus.ACTION_DISMISS_CHAT"
        const val ACTION_DECLINE_CALL = "com.ozara.plus.ACTION_DECLINE_CALL"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CHAT_ID = "extra_chat_id"
        const val EXTRA_PEER_NAME = "extra_peer_name"
        const val EXTRA_PEER_UID = "extra_peer_uid"
        const val EXTRA_IS_GROUP = "extra_is_group"
        const val EXTRA_GROUP_TITLE = "extra_group_title"
        const val EXTRA_CALL_TYPE = "extra_call_type"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
    }
}

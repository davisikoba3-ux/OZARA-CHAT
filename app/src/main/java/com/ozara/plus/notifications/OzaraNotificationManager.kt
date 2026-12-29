package com.ozara.plus.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.R
import com.ozara.plus.activities.CallActivity
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.MainActivity
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraSoundManager

object OzaraNotificationManager {

    const val CHANNEL_MESSAGES = "ozara_chats_v2"
    const val CHANNEL_CALLS = "ozara_calls_v2"
    const val CHANNEL_UPDATES = "ozara_updates_channel"
    const val CHANNEL_RECORDING = "ozara_recording_channel"

    private const val LEGACY_CHANNEL_MESSAGES = "ozara_chats"
    private const val LEGACY_CHANNEL_CALLS = "ozara_calls_channel"

    internal val MSG_VIBRATION_PATTERN = longArrayOf(0L, 140L, 80L, 140L)
    internal val CALL_VIBRATION_PATTERN = longArrayOf(0L, 480L, 260L, 480L, 260L, 480L)
    internal const val MONOCHROME_NOTIF_ACCENT = 0xFFD32F2F.toInt()

    const val KEY_TEXT_REPLY = "key_ozara_inline_reply"
    const val GROUP_KEY_MESSAGES = "ozara_messages_group"
    const val SUMMARY_NOTIF_ID = 900900

    private const val PREFS_NOTIF = "ozara_notif_prefs"
    private const val MAX_POPUPS_PER_CHAT = 3
    internal const val MAX_HISTORY_MESSAGES = 8
    private const val DEDUPE_WINDOW_MS = 2000L

    internal data class ConversationEntry(
        val senderName: String,
        val text: String,
        val timestampMs: Long,
        val isMe: Boolean
    )

    private data class ChatNotifSession(
        val chatId: String,
        var peerName: String,
        var isGroup: Boolean,
        var groupTitle: String?,
        var hideContent: Boolean,
        val entries: MutableList<ConversationEntry> = mutableListOf(),
        var lastUnreadCount: Int = 0
    )

    private val historyLock = Any()
    private val activeSessions = LinkedHashMap<String, ChatNotifSession>()

    internal fun appendConversationEntry(
        existing: MutableList<ConversationEntry>,
        incoming: ConversationEntry,
        maxMessages: Int = MAX_HISTORY_MESSAGES,
        dedupeWindowMs: Long = DEDUPE_WINDOW_MS
    ): Boolean {
        if (!incoming.isMe) {
            val dup = existing.lastOrNull()?.let { prev ->
                !prev.isMe &&
                    prev.senderName == incoming.senderName &&
                    prev.text == incoming.text &&
                    kotlin.math.abs(incoming.timestampMs - prev.timestampMs) <= dedupeWindowMs
            } ?: false
            if (dup) return false
        }
        existing.add(incoming)
        while (existing.size > maxMessages) {
            existing.removeAt(0)
        }
        return true
    }

    internal fun formatSummaryLine(
        title: String,
        lastText: String,
        isMe: Boolean,
        hideContent: Boolean
    ): String {
        if (hideContent) return "New message"
        return if (isMe) "You → $title: $lastText" else "$title: $lastText"
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        runCatching {
            nm.deleteNotificationChannel(LEGACY_CHANNEL_MESSAGES)
            nm.deleteNotificationChannel(LEGACY_CHANNEL_CALLS)
        }

        val msgAudioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val callAudioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val messagesChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "OZARA+ Chats",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming WhatsApp-style red monochrome chat alerts with vibration"
            enableLights(true)
            lightColor = Color.RED
            enableVibration(true)
            vibrationPattern = MSG_VIBRATION_PATTERN
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), msgAudioAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(true)
        }

        val callsChannel = NotificationChannel(
            CHANNEL_CALLS,
            "Voice & Video Calls",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming OZARA+ voice and video calls with vibration"
            enableLights(true)
            lightColor = Color.RED
            enableVibration(true)
            vibrationPattern = CALL_VIBRATION_PATTERN
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), callAudioAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "Status & Channels",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Channel broadcasts and 24-hour status updates"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 110L)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }

        val recordingChannel = NotificationChannel(
            CHANNEL_RECORDING,
            "Live TV & Radio Recording",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing background DVR recording status and stop control"
            setShowBadge(false)
        }

        nm.createNotificationChannels(
            listOf(messagesChannel, callsChannel, updatesChannel, recordingChannel)
        )
    }

    internal fun triggerIncomingVibration(context: Context, isCall: Boolean = false) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("vibrate", true)) return
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null && audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) {
                return
            }

            val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator ?: return
            } else {
                @Suppress("DEPRECATION")
                (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator) ?: return
            }
            if (!vibrator.hasVibrator()) return

            val pattern = if (isCall) CALL_VIBRATION_PATTERN else MSG_VIBRATION_PATTERN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(pattern, -1)
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        }
    }

    fun stopVibration(context: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.cancel()
            } else {
                @Suppress("DEPRECATION")
                (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.cancel()
            }
        }
    }

    internal fun createMonochromeSenderBadge(label: String): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size / 2f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MONOCHROME_NOTIF_ACCENT
            style = Paint.Style.FILL
        }
        val innerAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE53935.toInt()
            style = Paint.Style.FILL
        }
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawCircle(cx, cx, cx - 2f, bgPaint)
        canvas.drawCircle(cx, cx, cx - 10f, innerAccentPaint)
        canvas.drawCircle(cx, cx, cx - 4f, ringPaint)
        val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "O"
        val yOffset = cx - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(initial, cx, yOffset, textPaint)
        return bmp
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun showMessageNotification(
        context: Context,
        chatId: String,
        senderName: String,
        messageText: String,
        unreadCount: Int = 1,
        isGroup: Boolean = false,
        groupTitle: String? = null,
        forceShowEvenIfForeground: Boolean = false
    ) {
        ensureChannels(context)

        // Never pop up inside the exact same open chat
        if (!forceShowEvenIfForeground && OzaraAppState.isViewingSameChat(chatId)) {
            return
        }
        // In foreground on another screen, still trigger audible ding & red monochrome heads-up popup
        if (OzaraAppState.isAppForeground) {
            OzaraSoundManager.playMessageReceived(context)
        }
        if (!hasNotificationPermission(context)) {
            if (OzaraAppState.isAppForeground) {
                triggerIncomingVibration(context, isCall = false)
            }
            return
        }

        val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("msg_alerts", true)) return
        if (isGroup && !(prefs.getBoolean("group_alerts", true) && prefs.getBoolean("groups", true))) return

        val hideContent = AppLockManager.isEnabled(context) &&
            !AppLockManager.showNotificationContentWhenLocked(context)
        val cleanSender = senderName.ifBlank { "OZARA+" }
        val cleanText = messageText.ifBlank { "New message" }
        val now = System.currentTimeMillis()

        val snapshotEntries: List<ConversationEntry>
        val effectiveUnreadCount: Int
        val resolvedGroupTitle: String?
        synchronized(historyLock) {
            val session = activeSessions.getOrPut(chatId) {
                ChatNotifSession(
                    chatId = chatId,
                    peerName = cleanSender,
                    isGroup = isGroup,
                    groupTitle = groupTitle?.takeIf { it.isNotBlank() },
                    hideContent = hideContent
                )
            }
            session.peerName = cleanSender
            session.isGroup = isGroup
            if (!groupTitle.isNullOrBlank()) {
                session.groupTitle = groupTitle
            }
            session.hideContent = hideContent
            val added = appendConversationEntry(
                session.entries,
                ConversationEntry(
                    senderName = cleanSender,
                    text = cleanText,
                    timestampMs = now,
                    isMe = false
                )
            )
            if (!added && !forceShowEvenIfForeground) {
                return
            }
            val incomingCount = session.entries.count { !it.isMe }.coerceAtLeast(1)
            effectiveUnreadCount = maxOf(unreadCount, incomingCount)
            session.lastUnreadCount = effectiveUnreadCount
            snapshotEntries = session.entries.toList()
            resolvedGroupTitle = session.groupTitle
        }

        val alertQuietly = effectiveUnreadCount > MAX_POPUPS_PER_CHAT
        postChatMessagingNotification(
            context = context,
            chatId = chatId,
            peerName = cleanSender,
            isGroup = isGroup,
            groupTitle = resolvedGroupTitle,
            hideContent = hideContent,
            entries = snapshotEntries,
            unreadCount = effectiveUnreadCount,
            silentUpdate = alertQuietly
        )
        updateGroupSummary(context)
    }

    fun appendInlineReplyAndUpdate(
        context: Context,
        chatId: String,
        peerName: String,
        replyText: String,
        isGroup: Boolean = false,
        groupTitle: String? = null
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val cleanPeer = peerName.ifBlank { "OZARA+" }
        val cleanReply = replyText.trim()
        if (chatId.isBlank() || cleanReply.isBlank()) return

        val hideContent = AppLockManager.isEnabled(context) &&
            !AppLockManager.showNotificationContentWhenLocked(context)
        val now = System.currentTimeMillis()
        val snapshotEntries: List<ConversationEntry>
        val resolvedGroup: Boolean
        val resolvedGroupTitle: String?

        synchronized(historyLock) {
            val session = activeSessions.getOrPut(chatId) {
                ChatNotifSession(
                    chatId = chatId,
                    peerName = cleanPeer,
                    isGroup = isGroup,
                    groupTitle = groupTitle?.takeIf { it.isNotBlank() },
                    hideContent = hideContent
                )
            }
            if (isGroup) session.isGroup = true
            if (!groupTitle.isNullOrBlank()) session.groupTitle = groupTitle
            session.hideContent = hideContent
            appendConversationEntry(
                session.entries,
                ConversationEntry(
                    senderName = "You",
                    text = cleanReply,
                    timestampMs = now,
                    isMe = true
                )
            )
            session.lastUnreadCount = 0
            snapshotEntries = session.entries.toList()
            resolvedGroup = session.isGroup
            resolvedGroupTitle = session.groupTitle
        }

        // Re-post the exact MessagingStyle thread quietly so the user sees "You: <reply>" in-shade like WhatsApp
        postChatMessagingNotification(
            context = context,
            chatId = chatId,
            peerName = cleanPeer,
            isGroup = resolvedGroup,
            groupTitle = resolvedGroupTitle,
            hideContent = hideContent,
            entries = snapshotEntries,
            unreadCount = 0,
            silentUpdate = true
        )
        updateGroupSummary(context)
    }

    fun showReplyFailedNotification(
        context: Context,
        chatId: String,
        peerName: String,
        isGroup: Boolean = false,
        groupTitle: String? = null
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val notifId = chatId.hashCode()
        val monoAccent = ContextCompat.getColor(context, R.color.ozara_notif_red)
        val displayTitle = when {
            isGroup && !groupTitle.isNullOrBlank() -> groupTitle
            else -> peerName.ifBlank { "OZARA+" }
        }
        val contentPendingIntent = buildOpenChatPendingIntent(context, chatId, notifId)

        val failedNotif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setColor(monoAccent)
            .setContentTitle(displayTitle)
            .setContentText("Message not sent — tap to open chat and retry")
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setGroup(GROUP_KEY_MESSAGES)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(contentPendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, failedNotif)
        }
    }

    private fun postChatMessagingNotification(
        context: Context,
        chatId: String,
        peerName: String,
        isGroup: Boolean,
        groupTitle: String?,
        hideContent: Boolean,
        entries: List<ConversationEntry>,
        unreadCount: Int,
        silentUpdate: Boolean
    ) {
        val notifId = chatId.hashCode()
        val monoAccent = MONOCHROME_NOTIF_ACCENT
        val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        val lastEntry = entries.lastOrNull() ?: return

        val displayTitle = when {
            hideContent -> "OZARA+"
            isGroup && !groupTitle.isNullOrBlank() -> groupTitle
            else -> peerName
        }
        val displaySummaryBody = when {
            hideContent -> "New message"
            lastEntry.isMe -> "You: ${lastEntry.text}"
            unreadCount > MAX_POPUPS_PER_CHAT -> "$unreadCount new messages"
            isGroup -> "${lastEntry.senderName}: ${lastEntry.text}"
            else -> lastEntry.text
        }
        val monoLargeIcon = createMonochromeSenderBadge(displayTitle)

        val contentPendingIntent = buildOpenChatPendingIntent(context, chatId, notifId)

        val deleteIntent = Intent(context, OzaraNotificationActionReceiver::class.java).apply {
            action = OzaraNotificationActionReceiver.ACTION_DISMISS_CHAT
            putExtra(OzaraNotificationActionReceiver.EXTRA_CHAT_ID, chatId)
            putExtra(OzaraNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val deletePendingIntent = PendingIntent.getBroadcast(
            context,
            notifId + 4004,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val replyTarget = if (isGroup && !groupTitle.isNullOrBlank()) groupTitle else peerName
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply to $replyTarget")
            .build()

        val replyIntent = Intent(context, OzaraNotificationActionReceiver::class.java).apply {
            action = OzaraNotificationActionReceiver.ACTION_INLINE_REPLY
            putExtra(OzaraNotificationActionReceiver.EXTRA_CHAT_ID, chatId)
            putExtra(OzaraNotificationActionReceiver.EXTRA_PEER_NAME, peerName)
            putExtra(OzaraNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(OzaraNotificationActionReceiver.EXTRA_IS_GROUP, isGroup)
            putExtra(OzaraNotificationActionReceiver.EXTRA_GROUP_TITLE, groupTitle.orEmpty())
        }
        val replyPendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId + 1001,
            replyIntent,
            replyPendingFlags
        )
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_send_24,
            "Reply",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()

        val markReadIntent = Intent(context, OzaraNotificationActionReceiver::class.java).apply {
            action = OzaraNotificationActionReceiver.ACTION_MARK_READ
            putExtra(OzaraNotificationActionReceiver.EXTRA_CHAT_ID, chatId)
            putExtra(OzaraNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val markReadPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId + 2002,
            markReadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val markReadAction = NotificationCompat.Action.Builder(
            R.drawable.ic_check_24,
            "Mark as read",
            markReadPendingIntent
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val mePerson = Person.Builder().setName("You").build()
        val messagingStyle = NotificationCompat.MessagingStyle(mePerson)
            .setGroupConversation(isGroup && !hideContent)

        if (hideContent) {
            val hiddenSender = Person.Builder()
                .setName("OZARA+")
                .setIcon(IconCompat.createWithBitmap(monoLargeIcon))
                .build()
            messagingStyle.addMessage("New message", lastEntry.timestampMs, hiddenSender)
        } else {
            if (isGroup && !groupTitle.isNullOrBlank()) {
                messagingStyle.setConversationTitle(groupTitle)
            }
            val personCache = HashMap<String, Person>()
            entries.forEach { entry ->
                val author: Person? = if (entry.isMe) {
                    null
                } else {
                    personCache.getOrPut(entry.senderName) {
                        Person.Builder()
                            .setName(entry.senderName)
                            .setIcon(IconCompat.createWithBitmap(createMonochromeSenderBadge(entry.senderName)))
                            .build()
                    }
                }
                messagingStyle.addMessage(entry.text, entry.timestampMs, author)
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setLargeIcon(monoLargeIcon)
            .setColor(monoAccent)
            .setStyle(messagingStyle)
            .setContentTitle(displayTitle)
            .setContentText(displaySummaryBody)
            .setTicker("$displayTitle: $displaySummaryBody")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(
                if (silentUpdate) NotificationCompat.PRIORITY_DEFAULT
                else NotificationCompat.PRIORITY_HIGH
            )
            .setVisibility(
                if (hideContent) NotificationCompat.VISIBILITY_PRIVATE
                else NotificationCompat.VISIBILITY_PUBLIC
            )
            .setWhen(lastEntry.timestampMs)
            .setShowWhen(true)
            .setShortcutId(chatId)
            .setGroup(GROUP_KEY_MESSAGES)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setNumber(unreadCount)
            .setOnlyAlertOnce(silentUpdate)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(deletePendingIntent)

        if (!hideContent) {
            builder.addAction(replyAction)
            builder.addAction(markReadAction)
        }

        val soundEnabled = prefs.getBoolean("sound", true)
        val vibrateEnabled = prefs.getBoolean("vibrate", true)
        if (!silentUpdate && vibrateEnabled) {
            builder.setVibrate(MSG_VIBRATION_PATTERN)
        }
        if (!soundEnabled || silentUpdate) {
            builder.setSilent(true)
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            var defaults = Notification.DEFAULT_LIGHTS or Notification.DEFAULT_SOUND
            if (vibrateEnabled) defaults = defaults or Notification.DEFAULT_VIBRATE
            builder.setDefaults(defaults)
        }

        val notifyResult = runCatching {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        }
        if (notifyResult.isFailure) {
            runCatching {
                val fallback = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_notif_ozara)
                    .setLargeIcon(monoLargeIcon)
                    .setColor(monoAccent)
                    .setContentTitle(displayTitle)
                    .setContentText(displaySummaryBody)
                    .setTicker("$displayTitle: $displaySummaryBody")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setVibrate(if (vibrateEnabled) MSG_VIBRATION_PATTERN else longArrayOf(0L))
                    .setGroup(GROUP_KEY_MESSAGES)
                    .setAutoCancel(true)
                    .setContentIntent(contentPendingIntent)
                    .setDeleteIntent(deletePendingIntent)
                    .build()
                NotificationManagerCompat.from(context).notify(notifId, fallback)
            }
        }
        if (!silentUpdate) {
            triggerIncomingVibration(context, isCall = false)
        }
    }

    private fun updateGroupSummary(context: Context) {
        if (!hasNotificationPermission(context)) return

        val snapshot: List<ChatNotifSession>
        synchronized(historyLock) {
            snapshot = activeSessions.values
                .filter { it.entries.isNotEmpty() }
                .map { s ->
                    s.copy(entries = s.entries.toMutableList())
                }
        }

        val nm = NotificationManagerCompat.from(context)
        if (snapshot.size < 2) {
            nm.cancel(SUMMARY_NOTIF_ID)
            return
        }

        val anyHidden = snapshot.any { it.hideContent }
        val totalMessages = snapshot.sumOf { s ->
            s.lastUnreadCount.takeIf { it > 0 } ?: s.entries.count { !it.isMe }.coerceAtLeast(1)
        }
        val summaryTitle = "$totalMessages messages from ${snapshot.size} chats"
        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle("OZARA+")
            .setSummaryText(summaryTitle)

        snapshot.takeLast(6).asReversed().forEach { session ->
            val last = session.entries.lastOrNull() ?: return@forEach
            val rowTitle = if (session.isGroup && !session.groupTitle.isNullOrBlank()) {
                session.groupTitle.orEmpty()
            } else {
                session.peerName
            }
            inboxStyle.addLine(
                formatSummaryLine(
                    title = rowTitle,
                    lastText = last.text,
                    isMe = last.isMe,
                    hideContent = session.hideContent || anyHidden
                )
            )
        }

        val openMainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val summaryPi = PendingIntent.getActivity(
            context,
            SUMMARY_NOTIF_ID,
            openMainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val summaryNotif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setColor(ContextCompat.getColor(context, R.color.ozara_notif_red))
            .setContentTitle("OZARA+")
            .setContentText(summaryTitle)
            .setStyle(inboxStyle)
            .setGroup(GROUP_KEY_MESSAGES)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setNumber(totalMessages)
            .setVisibility(
                if (anyHidden) NotificationCompat.VISIBILITY_PRIVATE
                else NotificationCompat.VISIBILITY_PUBLIC
            )
            .setContentIntent(summaryPi)
            .build()

        runCatching {
            nm.notify(SUMMARY_NOTIF_ID, summaryNotif)
        }
    }

    private fun buildOpenChatPendingIntent(
        context: Context,
        chatId: String,
        notifId: Int
    ): PendingIntent? {
        val openChatIntent = Intent(context, ChatActivity::class.java).apply {
            putExtra(ChatActivity.EXTRA_CHAT_ID, chatId)
        }
        return TaskStackBuilder.create(context).run {
            addNextIntentWithParentStack(Intent(context, MainActivity::class.java))
            addNextIntent(openChatIntent)
            getPendingIntent(
                notifId,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    fun showIncomingCallNotification(
        context: Context,
        peerUid: String,
        peerName: String,
        callType: String = "VOICE",
        callId: String = ""
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        if (!(prefs.getBoolean("call_alerts", true) && prefs.getBoolean("calls", true))) return

        val notifId = ("call_${callId.ifBlank { peerUid }}").hashCode()
        val ringIntent = Intent(context, CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_CALL_ID, callId)
            putExtra(CallActivity.EXTRA_IS_INCOMING, true)
            putExtra(CallActivity.EXTRA_AUTO_ACCEPT, false)
            putExtra(CallActivity.EXTRA_PEER_UID, peerUid)
            putExtra(CallActivity.EXTRA_PEER_NAME, peerName)
            putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val ringPi = PendingIntent.getActivity(
            context,
            notifId + 3001,
            ringIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(context, CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_CALL_ID, callId)
            putExtra(CallActivity.EXTRA_IS_INCOMING, true)
            putExtra(CallActivity.EXTRA_AUTO_ACCEPT, true)
            putExtra(CallActivity.EXTRA_PEER_UID, peerUid)
            putExtra(CallActivity.EXTRA_PEER_NAME, peerName)
            putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val answerPi = PendingIntent.getActivity(
            context,
            notifId + 3003,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(context, OzaraNotificationActionReceiver::class.java).apply {
            action = OzaraNotificationActionReceiver.ACTION_DECLINE_CALL
            putExtra(OzaraNotificationActionReceiver.EXTRA_CALL_ID, callId)
            putExtra(OzaraNotificationActionReceiver.EXTRA_PEER_UID, peerUid)
            putExtra(OzaraNotificationActionReceiver.EXTRA_PEER_NAME, peerName)
            putExtra(OzaraNotificationActionReceiver.EXTRA_CALL_TYPE, callType)
            putExtra(OzaraNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val declinePi = PendingIntent.getBroadcast(
            context,
            notifId + 3002,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val monoCallBadge = createMonochromeSenderBadge(peerName)
        val callBuilder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setLargeIcon(monoCallBadge)
            .setColor(MONOCHROME_NOTIF_ACCENT)
            .setColorized(true)
            .setContentTitle("Incoming ${if (callType == "VIDEO") "Video" else "Voice"} Call")
            .setContentText("$peerName is calling on OZARA+")
            .setTicker("$peerName is calling on OZARA+")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVibrate(CALL_VIBRATION_PATTERN)
            .setOngoing(true)
            .setAutoCancel(true)
            .setFullScreenIntent(ringPi, true)
            .setContentIntent(ringPi)
            .addAction(R.drawable.ic_call_24, "Answer", answerPi)
            .addAction(R.drawable.ic_close_24, "Decline", declinePi)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            callBuilder.setDefaults(
                Notification.DEFAULT_SOUND or
                    Notification.DEFAULT_VIBRATE or
                    Notification.DEFAULT_LIGHTS
            )
        }
        val notif = callBuilder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notif)
        }
        triggerIncomingVibration(context, isCall = true)
    }

    fun cancelIncomingCallNotification(context: Context, callId: String, peerUid: String = "") {
        stopVibration(context)
        val notifId = ("call_${callId.ifBlank { peerUid }}").hashCode()
        NotificationManagerCompat.from(context).cancel(notifId)
    }

    fun showLiveStreamNotification(
        context: Context,
        roomId: String,
        hostName: String,
        title: String
    ) {
        if (OzaraAppState.currentLiveRoomId == roomId) return
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val cleanHost = hostName.ifBlank { "Member" }
        val cleanTitle = title.ifBlank { "Live Stream" }
        val notifId = ("live_$roomId").hashCode()
        val watchIntent = Intent(context, com.ozara.plus.activities.LiveBroadcastActivity::class.java).apply {
            putExtra(com.ozara.plus.activities.LiveBroadcastActivity.EXTRA_ROOM_ID, roomId)
            putExtra(com.ozara.plus.activities.LiveBroadcastActivity.EXTRA_IS_HOST, false)
            putExtra(com.ozara.plus.activities.LiveBroadcastActivity.EXTRA_LIVE_TITLE, cleanTitle)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            watchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setLargeIcon(createMonochromeSenderBadge(cleanHost))
            .setColor(MONOCHROME_NOTIF_ACCENT)
            .setContentTitle("LIVE • $cleanHost is streaming")
            .setContentText(cleanTitle)
            .setTicker("LIVE: $cleanHost — $cleanTitle")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setVibrate(MSG_VIBRATION_PATTERN)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notif)
        }
        triggerIncomingVibration(context, isCall = false)
    }

    fun showUpdateNotification(context: Context, title: String, body: String) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            title.hashCode(),
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setLargeIcon(createMonochromeSenderBadge(title))
            .setColor(MONOCHROME_NOTIF_ACCENT)
            .setContentTitle(title)
            .setContentText(body)
            .setTicker("$title: $body")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVibrate(MSG_VIBRATION_PATTERN)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(title.hashCode(), notif)
        }
        triggerIncomingVibration(context, isCall = false)
    }

    fun clearChatHistory(context: Context, chatId: String) {
        synchronized(historyLock) {
            activeSessions.remove(chatId)
        }
        updateGroupSummary(context)
    }

    fun cancelChatNotification(context: Context, chatId: String) {
        synchronized(historyLock) {
            activeSessions.remove(chatId)
        }
        NotificationManagerCompat.from(context).cancel(chatId.hashCode())
        updateGroupSummary(context)
    }

    fun cancelNotification(context: Context, notifId: Int) {
        val removed = synchronized(historyLock) {
            val keyToRemove = activeSessions.keys.firstOrNull { it.hashCode() == notifId }
            if (keyToRemove != null) {
                activeSessions.remove(keyToRemove)
                true
            } else {
                false
            }
        }
        NotificationManagerCompat.from(context).cancel(notifId)
        if (removed) {
            updateGroupSummary(context)
        }
    }
}

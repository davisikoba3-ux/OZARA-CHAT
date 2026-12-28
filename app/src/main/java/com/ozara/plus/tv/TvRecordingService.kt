package com.ozara.plus.tv

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.utils.TvChannelItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Real foreground service that keeps TV/Radio DVR stream recording alive
 * when the user exits OZARA+, switches apps, or locks the screen.
 */
class TvRecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        OzaraNotificationManager.ensureChannels(this)
        when (intent?.action) {
            ACTION_STOP -> {
                val saved = TvStreamRecorder.stopRecordingInternal()
                if (saved != null && OzaraNotificationManager.hasNotificationPermission(this)) {
                    val doneNotif = NotificationCompat.Builder(this, OzaraNotificationManager.CHANNEL_RECORDING)
                        .setSmallIcon(R.drawable.ic_notif_ozara)
                        .setColor(ContextCompat.getColor(this, R.color.ozara_blue_primary))
                        .setContentTitle("Recording Saved")
                        .setContentText("${saved.name} (${TvStreamRecorder.formatBytes(saved.length())})")
                        .setAutoCancel(true)
                        .build()
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.notify(NOTIF_ID_DONE, doneNotif)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty().ifBlank { "Live Broadcast" }
                val autoStopSec = intent.getIntExtra(EXTRA_AUTO_STOP_SEC, 0)
                startCompatForeground(buildNotification(channelName, 0, 0L, autoStopSec))
                observeRecorderState(autoStopSec)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startCompatForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID_ACTIVE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_ACTIVE, notification)
        }
    }

    private fun observeRecorderState(autoStopSec: Int) {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            TvStreamRecorder.state.collect { st ->
                if (!st.isRecording) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                nm?.notify(
                    NOTIF_ID_ACTIVE,
                    buildNotification(st.channelName, st.elapsedSec, st.bytesWritten, autoStopSec)
                )
            }
        }
    }

    private fun buildNotification(
        channelName: String,
        elapsedSec: Int,
        bytesWritten: Long,
        autoStopSec: Int
    ): Notification {
        val openIntent = Intent(this, TvActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            5101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TvRecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            5102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timerSuffix = if (autoStopSec > 0) " / ${TvStreamRecorder.formatElapsed(autoStopSec)}" else ""
        val content = "REC ${TvStreamRecorder.formatElapsed(elapsedSec)}$timerSuffix • ${TvStreamRecorder.formatBytes(bytesWritten)}"

        return NotificationCompat.Builder(this, OzaraNotificationManager.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_notif_ozara)
            .setColor(ContextCompat.getColor(this, R.color.ozara_error_red))
            .setContentTitle("Recording $channelName")
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_stop_24, "Stop & Save", stopPi)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        observerJob?.cancel()
        serviceScope.cancel()
    }

    companion object {
        const val ACTION_START = "com.ozara.plus.tv.action.START_RECORDING"
        const val ACTION_STOP = "com.ozara.plus.tv.action.STOP_RECORDING"
        const val EXTRA_CHANNEL_NAME = "extra_channel_name"
        const val EXTRA_AUTO_STOP_SEC = "extra_auto_stop_sec"
        private const val NOTIF_ID_ACTIVE = 7701
        private const val NOTIF_ID_DONE = 7702

        fun startService(context: Context, channel: TvChannelItem, autoStopSec: Int = 0) {
            val intent = Intent(context.applicationContext, TvRecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CHANNEL_NAME, channel.name)
                putExtra(EXTRA_AUTO_STOP_SEC, autoStopSec)
            }
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context.applicationContext, TvRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.applicationContext.startService(intent)
            }
        }
    }
}

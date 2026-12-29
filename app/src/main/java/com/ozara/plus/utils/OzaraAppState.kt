package com.ozara.plus.utils

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks foreground/background state, currently open chat/group,
 * and active call status so FCM/local notifications only pop up when outside the app
 * and App Lock never interrupts an active voice/video call.
 */
object OzaraAppState : Application.ActivityLifecycleCallbacks {

    private val startedCount = AtomicInteger(0)

    private val _isForegroundFlow = MutableStateFlow(false)
    val isForegroundFlow: StateFlow<Boolean> = _isForegroundFlow.asStateFlow()

    @Volatile
    var isAppForeground: Boolean = false
        private set

    @Volatile
    var currentChatId: String? = null

    @Volatile
    var currentGroupId: String? = null

    @Volatile
    var isCallActive: Boolean = false

    @Volatile
    var currentLiveRoomId: String? = null

    @Volatile
    var lastBackgroundedAtMs: Long = 0L
        private set

    @Volatile
    var isAppUnlockedThisSession: Boolean = false

    private var registered = false

    fun register(app: Application) {
        if (registered) return
        registered = true
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        val count = startedCount.incrementAndGet()
        if (count > 0) {
            isAppForeground = true
            _isForegroundFlow.value = true
        }
    }

    override fun onActivityStopped(activity: Activity) {
        val count = startedCount.decrementAndGet().coerceAtLeast(0)
        startedCount.set(count)
        if (count == 0) {
            isAppForeground = false
            _isForegroundFlow.value = false
            lastBackgroundedAtMs = System.currentTimeMillis()
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    fun isViewingSameChat(chatId: String): Boolean {
        if (!isAppForeground || chatId.isBlank()) return false
        return currentChatId == chatId || currentGroupId == chatId
    }
}

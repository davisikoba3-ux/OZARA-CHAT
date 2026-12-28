package com.example

import android.app.Application
import android.util.Log
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraSoundManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OliOtyaApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("OzaraPlusApp", "Uncaught exception on ${thread.name}", throwable)
            if (thread.name == "main") {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }

        runCatching { OzaraFirebase.ensureInitialized(this) }
        runCatching { OzaraAppState.register(this) }
        runCatching { OzaraSoundManager.preload(this) }
        runCatching { OzaraNotificationManager.ensureChannels(this) }

        appScope.launch {
            runCatching {
                OzaraFirebase.firestore(this@OliOtyaApplication)
                OzaraDatabase.getInstance(this@OliOtyaApplication)
                AccountManager.getActiveAccount(this@OliOtyaApplication)
            }
        }
    }
}

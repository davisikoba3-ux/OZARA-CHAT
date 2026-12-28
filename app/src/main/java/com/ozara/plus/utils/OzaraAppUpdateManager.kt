package com.ozara.plus.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Patterns
import androidx.appcompat.app.AlertDialog
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.firebase.OzaraFirebase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class AppUpdateConfig(
    val versionName: String = "",
    val whatsNew: String = "",
    val gdriveUrl: String = "",
    val forceUpdate: Boolean = false,
    val active: Boolean = false
)

object OzaraAppUpdateManager {

    private var promptedThisSessionForVersion: String = ""

    fun isValidUpdateUrl(raw: String): Boolean {
        val url = raw.trim()
        if (url.isBlank()) return false
        if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
            return false
        }
        return Patterns.WEB_URL.matcher(url).matches()
    }

    fun isNewerVersion(remoteVersionRaw: String, currentVersionRaw: String = BuildConfig.VERSION_NAME): Boolean {
        val remoteParts = parseNumericParts(remoteVersionRaw)
        val currentParts = parseNumericParts(currentVersionRaw)
        if (remoteParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun parseNumericParts(version: String): List<Int> {
        val cleaned = version.trim().lowercase().removePrefix("v")
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.', '-', '_')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
    }

    suspend fun fetchRemoteUpdateConfig(context: Context): AppUpdateConfig? = withContext(Dispatchers.IO) {
        runCatching {
            val snap = OzaraFirebase.firestore(context)
                .collection("appConfig")
                .document("appUpdate")
                .get()
                .await()
            if (!snap.exists()) return@runCatching null
            AppUpdateConfig(
                versionName = snap.getString("versionName").orEmpty().trim(),
                whatsNew = snap.getString("whatsNew").orEmpty().trim(),
                gdriveUrl = snap.getString("gdriveUrl").orEmpty().trim(),
                forceUpdate = snap.getBoolean("forceUpdate") == true,
                active = snap.getBoolean("active") != false
            )
        }.getOrNull()
    }

    suspend fun syncCurrentUserVersion(context: Context) = withContext(Dispatchers.IO) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull() ?: return@withContext
        runCatching {
            OzaraFirebase.firestore(context).collection("users").document(uid).set(
                mapOf(
                    "installedAppVersion" to BuildConfig.VERSION_NAME,
                    "versionCode" to BuildConfig.VERSION_CODE,
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }
    }

    suspend fun checkAndShowUpdateIfAvailable(activity: Activity) {
        val cfg = fetchRemoteUpdateConfig(activity) ?: return
        if (!cfg.active) return
        if (!isValidUpdateUrl(cfg.gdriveUrl)) return
        if (!isNewerVersion(cfg.versionName, BuildConfig.VERSION_NAME)) return
        if (!cfg.forceUpdate && promptedThisSessionForVersion == cfg.versionName) return

        withContext(Dispatchers.Main) {
            if (activity.isFinishing || activity.isDestroyed) return@withContext
            promptedThisSessionForVersion = cfg.versionName
            val msg = buildString {
                appendLine("Version ${cfg.versionName} is now available (you have ${BuildConfig.VERSION_NAME}).")
                if (cfg.whatsNew.isNotBlank()) {
                    appendLine()
                    appendLine("What's New:")
                    append(cfg.whatsNew)
                }
            }
            val builder = AlertDialog.Builder(activity, R.style.OzaraAlertDialogTheme)
                .setTitle("OZARA+ Update Available")
                .setMessage(msg)
                .setCancelable(!cfg.forceUpdate)
                .setPositiveButton("Update Now") { _, _ ->
                    openGDriveUrl(activity, cfg.gdriveUrl)
                    if (cfg.forceUpdate) {
                        // Re-open update prompt if user returns without updating
                        promptedThisSessionForVersion = ""
                    }
                }
            if (!cfg.forceUpdate) {
                builder.setNegativeButton("Later", null)
            }
            val dialog = builder.create()
            dialog.setCanceledOnTouchOutside(!cfg.forceUpdate)
            dialog.show()
        }
    }

    fun openGDriveUrl(context: Context, url: String) {
        val trimmed = url.trim()
        if (!isValidUpdateUrl(trimmed)) {
            OzaraUiUtils.showToast(context, "Update link is invalid")
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            OzaraUiUtils.showToast(context, "No browser found to open update link")
        }
    }
}

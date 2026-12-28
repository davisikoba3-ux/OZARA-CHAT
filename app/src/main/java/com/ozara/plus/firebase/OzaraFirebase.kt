package com.ozara.plus.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.database
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.functions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.messaging
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

data class FirebaseConnectionStatus(
    val connected: Boolean,
    val projectId: String,
    val databaseId: String,
    val uid: String?,
    val summary: String
)

object OzaraFirebase {

    @Volatile
    private var firestoreInstance: FirebaseFirestore? = null

    fun ensureInitialized(context: Context): FirebaseApp? = runCatching {
        val appCtx = context.applicationContext
        FirebaseApp.getApps(appCtx).firstOrNull() ?: FirebaseApp.initializeApp(appCtx)
    }.getOrNull()

    fun firestore(context: Context): FirebaseFirestore {
        firestoreInstance?.let { return it }
        synchronized(this) {
            firestoreInstance?.let { return it }
            ensureInitialized(context)
            val appCtx = context.applicationContext
            val databaseId = appCtx.getString(R.string.firestore_database_id)
            val db = FirebaseFirestore.getInstance(databaseId)
            runCatching {
                db.firestoreSettings = firestoreSettings {
                    setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                }
            }
            firestoreInstance = db
            return db
        }
    }

    fun auth(): FirebaseAuth = Firebase.auth

    fun storage(): FirebaseStorage = Firebase.storage

    fun messaging(): FirebaseMessaging = Firebase.messaging

    fun functions(): FirebaseFunctions = Firebase.functions

    fun realtimeDb(): FirebaseDatabase = Firebase.database

    fun projectId(context: Context): String {
        return runCatching {
            ensureInitialized(context)?.options?.projectId ?: context.getString(R.string.project_id)
        }.getOrDefault("gen-lang-client-0840040859")
    }

    fun databaseId(context: Context): String {
        return runCatching {
            context.applicationContext.getString(R.string.firestore_database_id)
        }.getOrDefault("")
    }

    fun handleFirestoreError(exception: Throwable, operationType: OperationType, path: String?): String {
        val causes = generateSequence(exception) { it.cause }
        val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
            ?: causes.firstOrNull { it !is CancellationException }
            ?: exception

        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()

        val providerInfoList = currentUser?.providerData?.map { provider ->
            JSONObject().apply {
                put("providerId", provider.providerId)
                put("email", provider.email)
            }
        } ?: emptyList()

        val authInfoJson = JSONObject().apply {
            put("userId", currentUser?.uid)
            put("email", currentUser?.email)
            put("emailVerified", currentUser?.isEmailVerified)
            put("tenantId", currentUser?.tenantId)
            put("providerInfo", JSONArray(providerInfoList))
        }

        val errorInfoJson = JSONObject().apply {
            put("error", rootError.message ?: rootError.toString())
            put("operationType", operationType.value)
            put("path", path)
            put("authInfo", authInfoJson)
        }

        val jsonString = errorInfoJson.toString()
        Log.e("FirestoreError", "Firestore Error: $jsonString")
        return jsonString
    }

    suspend fun testConnection(context: Context): FirebaseConnectionStatus = withContext(Dispatchers.IO) {
        val pid = projectId(context)
        val dbId = databaseId(context)
        val user = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (user == null) {
            return@withContext FirebaseConnectionStatus(
                connected = false,
                projectId = pid,
                databaseId = dbId,
                uid = null,
                summary = "Project: $pid • Not signed in with Google yet"
            )
        }
        val db = firestore(context)
        val pingPath = "users/${user.uid}"
        try {
            val snap = db.collection("users").document(user.uid).get().await()
            if (snap.exists()) {
                db.collection("users").document(user.uid)
                    .update("lastSeen", FieldValue.serverTimestamp())
                    .await()
            }
            FirebaseConnectionStatus(
                connected = true,
                projectId = pid,
                databaseId = dbId,
                uid = user.uid,
                summary = "Connected ✅ Project: $pid"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, pingPath)
            FirebaseConnectionStatus(
                connected = false,
                projectId = pid,
                databaseId = dbId,
                uid = user.uid,
                summary = "Connection failed: ${e.localizedMessage ?: "Firestore unreachable"}"
            )
        }
    }
}

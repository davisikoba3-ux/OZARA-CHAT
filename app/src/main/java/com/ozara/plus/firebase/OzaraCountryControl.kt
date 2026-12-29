package com.ozara.plus.firebase

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

enum class CountryAccessMode {
    ALLOW,
    READ_ONLY,
    BLOCK
}

data class CountryAccessStatus(
    val countryCode: String,
    val mode: CountryAccessMode,
    val message: String = ""
)

object OzaraCountryControl {

    const val BOSS_ADMIN_EMAIL = "davisikoba3@gmail.com"

    fun isBossAdminEmail(email: String?): Boolean {
        return email?.trim()?.equals(BOSS_ADMIN_EMAIL, ignoreCase = true) == true
    }

    private val _statusFlow = MutableStateFlow(
        CountryAccessStatus(countryCode = "UG", mode = CountryAccessMode.ALLOW, message = "")
    )
    val statusFlow: StateFlow<CountryAccessStatus> = _statusFlow.asStateFlow()

    private val _allCountryModes = MutableStateFlow<Map<String, CountryAccessMode>>(emptyMap())
    val allCountryModes: StateFlow<Map<String, CountryAccessMode>> = _allCountryModes.asStateFlow()

    private val _allCountryMessages = MutableStateFlow<Map<String, String>>(emptyMap())
    val allCountryMessages: StateFlow<Map<String, String>> = _allCountryMessages.asStateFlow()

    suspend fun refreshForCountry(context: Context, countryCode: String): CountryAccessStatus =
        withContext(Dispatchers.IO) {
            val iso = countryCode.trim().uppercase(Locale.ROOT).ifBlank { "UG" }
            val user = runCatching { Firebase.auth.currentUser }.getOrNull()
            if (user == null) {
                val fallback = CountryAccessStatus(iso, CountryAccessMode.ALLOW, "")
                _statusFlow.value = fallback
                return@withContext fallback
            }
            val db = OzaraFirebase.firestore(context)
            try {
                val snap = db.collection("appConfig").document("countryControl").get().await()
                if (!snap.exists()) {
                    val allowed = CountryAccessStatus(iso, CountryAccessMode.ALLOW, "")
                    _statusFlow.value = allowed
                    _allCountryModes.value = emptyMap()
                    _allCountryMessages.value = emptyMap()
                    return@withContext allowed
                }
                val parsedMap = mutableMapOf<String, CountryAccessMode>()
                val rawStatuses = snap.get("statuses") as? Map<*, *>
                rawStatuses?.forEach { (k, v) ->
                    val code = k?.toString()?.uppercase(Locale.ROOT).orEmpty()
                    val mode = when (v?.toString()?.uppercase(Locale.ROOT)) {
                        "BLOCK" -> CountryAccessMode.BLOCK
                        "READ_ONLY" -> CountryAccessMode.READ_ONLY
                        else -> CountryAccessMode.ALLOW
                    }
                    if (code.isNotBlank()) parsedMap[code] = mode
                }
                val blockedList = (snap.get("blockedCountries") as? List<*>)
                    ?.mapNotNull { it?.toString()?.uppercase(Locale.ROOT) }
                    .orEmpty()
                val readOnlyList = (snap.get("readOnlyCountries") as? List<*>)
                    ?.mapNotNull { it?.toString()?.uppercase(Locale.ROOT) }
                    .orEmpty()

                blockedList.forEach { parsedMap[it] = CountryAccessMode.BLOCK }
                readOnlyList.forEach { code ->
                    if (parsedMap[code] != CountryAccessMode.BLOCK) {
                        parsedMap[code] = CountryAccessMode.READ_ONLY
                    }
                }
                _allCountryModes.value = parsedMap

                val parsedMsgs = mutableMapOf<String, String>()
                val rawMsgs = snap.get("countryMessages") as? Map<*, *>
                rawMsgs?.forEach { (k, v) ->
                    val code = k?.toString()?.uppercase(Locale.ROOT).orEmpty()
                    val m = v?.toString()?.trim().orEmpty()
                    if (code.isNotBlank() && m.isNotBlank()) parsedMsgs[code] = m
                }
                _allCountryMessages.value = parsedMsgs

                val resolvedMode = parsedMap[iso] ?: CountryAccessMode.ALLOW
                val perCountryMsg = parsedMsgs[iso].orEmpty()
                val customMsg = perCountryMsg.ifBlank { snap.getString("cutOffMessage").orEmpty() }
                val msg = when (resolvedMode) {
                    CountryAccessMode.BLOCK -> customMsg.ifBlank {
                        "OZARA+ is currently suspended in $iso by administrator country control."
                    }
                    CountryAccessMode.READ_ONLY -> customMsg.ifBlank {
                        "OZARA+ is in Read-Only mode in $iso. Sending new messages and calls is paused."
                    }
                    CountryAccessMode.ALLOW -> ""
                }
                val result = CountryAccessStatus(iso, resolvedMode, msg)
                _statusFlow.value = result
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.GET, "appConfig/countryControl")
                CountryAccessStatus(iso, CountryAccessMode.ALLOW, "")
            }
        }

    suspend fun setCountryMode(
        context: Context,
        countryCode: String,
        mode: CountryAccessMode,
        cutOffMessage: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val iso = countryCode.trim().uppercase(Locale.ROOT)
        val user = Firebase.auth.currentUser
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val db = OzaraFirebase.firestore(context)
        try {
            val docRef = db.collection("appConfig").document("countryControl")
            val snap = docRef.get().await()
            val currentMap = mutableMapOf<String, String>()
            val existingStatuses = snap.get("statuses") as? Map<*, *>
            existingStatuses?.forEach { (k, v) ->
                val code = k?.toString()?.uppercase(Locale.ROOT).orEmpty()
                if (code.isNotBlank() && v != null) currentMap[code] = v.toString().uppercase(Locale.ROOT)
            }
            val currentMsgs = mutableMapOf<String, String>()
            val existingMsgs = snap.get("countryMessages") as? Map<*, *>
            existingMsgs?.forEach { (k, v) ->
                val code = k?.toString()?.uppercase(Locale.ROOT).orEmpty()
                val m = v?.toString()?.trim().orEmpty()
                if (code.isNotBlank() && m.isNotBlank()) currentMsgs[code] = m
            }
            if (mode == CountryAccessMode.ALLOW) {
                currentMap.remove(iso)
                currentMsgs.remove(iso)
            } else {
                currentMap[iso] = mode.name
                if (cutOffMessage.isNotBlank()) {
                    currentMsgs[iso] = cutOffMessage.trim()
                }
            }
            val blocked = currentMap.filterValues { it == "BLOCK" }.keys.toList()
            val readOnly = currentMap.filterValues { it == "READ_ONLY" }.keys.toList()
            val payload = hashMapOf<String, Any>(
                "statuses" to currentMap,
                "countryMessages" to currentMsgs,
                "blockedCountries" to blocked,
                "readOnlyCountries" to readOnly,
                "updatedBy" to user.uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cutOffMessage.isNotBlank()) {
                payload["cutOffMessage"] = cutOffMessage.trim()
            }
            docRef.set(payload).await()
            refreshForCountry(context, _statusFlow.value.countryCode)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "appConfig/countryControl")
            Result.failure(e)
        }
    }

    suspend fun allowAllCountries(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val user = Firebase.auth.currentUser
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val db = OzaraFirebase.firestore(context)
        try {
            val payload = hashMapOf<String, Any>(
                "statuses" to emptyMap<String, String>(),
                "countryMessages" to emptyMap<String, String>(),
                "blockedCountries" to emptyList<String>(),
                "readOnlyCountries" to emptyList<String>(),
                "cutOffMessage" to "",
                "updatedBy" to user.uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("appConfig").document("countryControl").set(payload).await()
            refreshForCountry(context, _statusFlow.value.countryCode)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "appConfig/countryControl")
            Result.failure(e)
        }
    }

    suspend fun verifyIsAdmin(context: Context): Boolean = withContext(Dispatchers.IO) {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return@withContext false
        if (!isBossAdminEmail(user.email)) return@withContext false
        if (!user.isEmailVerified) {
            runCatching { user.reload().await() }
        }
        isBossAdminEmail(user.email) && user.isEmailVerified
    }
}

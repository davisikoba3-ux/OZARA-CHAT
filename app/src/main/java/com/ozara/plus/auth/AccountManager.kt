package com.ozara.plus.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.database.AccountEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OperationType
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

sealed class UsernameCheckState {
    data object Idle : UsernameCheckState()
    data class Invalid(val reason: String) : UsernameCheckState()
    data object Available : UsernameCheckState()
    data class Taken(val reason: String, val suggestions: List<String>) : UsernameCheckState()
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

object AccountManager {
    private const val PREFS_ACCOUNT = "ozara_v5_account_prefs"
    private const val KEY_ACTIVE_UID = "active_uid"
    private const val KEY_USERNAME = "username"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_EMAIL = "email"
    private const val KEY_GOOGLE_ID = "google_id"
    private const val KEY_PROFILE_PIC = "profile_pic_url"
    private const val KEY_CREATED_AT = "created_at"
    private const val KEY_IS_ADMIN = "is_admin"
    private const val KEY_OZARA_NUMBER = "ozara_number"
    private const val KEY_OZARA_NUMBER_FMT = "ozara_number_formatted"
    private const val KEY_OZARA_DIAL = "ozara_dial_code"
    private const val KEY_COUNTRY = "country"
    private const val KEY_COUNTRY_CODE = "country_code"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_PROFILE_COMPLETE = "profile_complete"

    const val MAX_ACCOUNTS = 3

    private val USERNAME_REGEX = Regex("^[a-zA-Z0-9_.]{3,20}$")
    private val RESERVED_USERNAMES = setOf("admin", "system", "ozara", "support", "root")

    private val _activeUidFlow = MutableStateFlow<String?>(null)
    val activeUidFlow: StateFlow<String?> = _activeUidFlow.asStateFlow()

    fun getActiveUid(context: Context): String? {
        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()?.trim()
        if (!firebaseUid.isNullOrBlank()) {
            _activeUidFlow.value = firebaseUid
            return firebaseUid
        }
        val cached = _activeUidFlow.value
        if (!cached.isNullOrBlank()) return cached
        val stored = context.applicationContext
            .getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_UID, null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        _activeUidFlow.value = stored
        return stored
    }

    fun isSignedIn(context: Context): Boolean {
        val firebaseUser = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return false
        return firebaseUser.uid.isNotBlank() && !getActiveUid(context).isNullOrBlank()
    }

    fun isOnboardingProfileComplete(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PROFILE_COMPLETE, false) &&
            !prefs.getString(KEY_OZARA_NUMBER, null).isNullOrBlank()
    }

    fun observeActiveAccount(context: Context): Flow<AccountEntity?> {
        val uid = getActiveUid(context) ?: return flowOf(null)
        return OzaraDatabase.getInstance(context).accountDao().observeAccount(uid)
    }

    fun observeAllAccounts(context: Context): Flow<List<AccountEntity>> =
        OzaraDatabase.getInstance(context).accountDao().observeAllAccounts()

    suspend fun getActiveAccount(context: Context): AccountEntity? = withContext(Dispatchers.IO) {
        val firebaseUser = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return@withContext null
        val uid = firebaseUser.uid
        val dao = OzaraDatabase.getInstance(context).accountDao()
        val found = dao.getByUid(uid)
        if (found != null) return@withContext found

        // Try hydrating from Firestore if Room cache doesn't have this Firebase user yet
        val hydrated = runCatching { hydrateFromFirestoreUser(context, firebaseUser) }.getOrNull()
        if (hydrated != null) return@withContext hydrated

        val prefs = context.applicationContext.getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
        val uname = prefs.getString(KEY_USERNAME, null)?.trim().orEmpty()
        if (uname.isBlank()) return@withContext null
        val restored = AccountEntity(
            uid = uid,
            username = uname,
            displayName = prefs.getString(KEY_DISPLAY_NAME, uname) ?: uname,
            email = prefs.getString(KEY_EMAIL, firebaseUser.email.orEmpty()) ?: "",
            googleId = prefs.getString(KEY_GOOGLE_ID, "") ?: "",
            profilePicUrl = prefs.getString(KEY_PROFILE_PIC, "") ?: "",
            ozaraNumber = prefs.getString(KEY_OZARA_NUMBER, "") ?: "",
            ozaraNumberFormatted = prefs.getString(KEY_OZARA_NUMBER_FMT, "") ?: "",
            ozaraCountryCode = prefs.getString(KEY_OZARA_DIAL, "+256") ?: "+256",
            country = prefs.getString(KEY_COUNTRY, "Uganda") ?: "Uganda",
            countryCode = prefs.getString(KEY_COUNTRY_CODE, "UG") ?: "UG",
            language = prefs.getString(KEY_LANGUAGE, "en") ?: "en",
            isProfileComplete = prefs.getBoolean(KEY_PROFILE_COMPLETE, false),
            isAdmin = OzaraCountryControl.isBossAdminEmail(firebaseUser.email),
            installedAppVersion = com.example.BuildConfig.VERSION_NAME,
            createdAt = prefs.getLong(KEY_CREATED_AT, System.currentTimeMillis())
        )
        dao.upsert(restored)
        restored
    }

    fun validateUsernameFormat(raw: String): String? {
        if (raw.isEmpty()) return "Enter a username"
        if (raw.contains(" ")) return "Spaces are not allowed"
        if (raw.length < 3) return "Must be at least 3 characters"
        if (raw.length > 20) return "Maximum 20 characters"
        if (!USERNAME_REGEX.matches(raw)) return "Use letters, numbers, _ or . only"
        return null
    }

    fun manualSuggestionsFor(rawBase: String): List<String> {
        val clean = rawBase.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_.]"), "")
            .trim('_', '.')
            .ifBlank { "ozara" }
            .take(12)
        return listOf("${clean}_123", "${clean}.ug", "real$clean")
    }

    suspend fun checkUsernameAvailability(
        context: Context,
        rawUsername: String,
        allowExistingLogin: Boolean = false
    ): UsernameCheckState = withContext(Dispatchers.IO) {
        val trimmed = rawUsername.trim()
        val formatErr = validateUsernameFormat(trimmed)
        if (formatErr != null) {
            return@withContext UsernameCheckState.Invalid(formatErr)
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower in RESERVED_USERNAMES) {
            return@withContext UsernameCheckState.Taken(
                "Username @$lower is reserved",
                manualSuggestionsFor(lower)
            )
        }
        val myUid = getActiveUid(context)
        val existingLocal = OzaraDatabase.getInstance(context).accountDao().findByUsername(lower)
        if (existingLocal != null && existingLocal.uid != myUid && !allowExistingLogin) {
            return@withContext UsernameCheckState.Taken(
                "Username @$lower is taken",
                manualSuggestionsFor(lower)
            )
        }

        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (currentUser != null) {
            try {
                val snap = OzaraFirebase.firestore(context)
                    .collection("directory")
                    .whereEqualTo("username", lower)
                    .limit(2)
                    .get()
                    .await()
                val takenByOther = snap.documents.any { it.id != myUid }
                if (takenByOther && !allowExistingLogin) {
                    return@withContext UsernameCheckState.Taken(
                        "Username @$lower is taken",
                        manualSuggestionsFor(lower)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.LIST, "directory")
            }
        }
        UsernameCheckState.Available
    }

    suspend fun switchActiveAccount(context: Context, uid: String): Result<AccountEntity> =
        withContext(Dispatchers.IO) {
            val firebaseUid = Firebase.auth.currentUser?.uid
            if (firebaseUid == null || firebaseUid != uid) {
                return@withContext Result.failure(
                    IllegalStateException("Sign in with Google for this account to switch active Firebase session")
                )
            }
            val acc = OzaraDatabase.getInstance(context).accountDao().getByUid(uid)
                ?: return@withContext Result.failure(IllegalStateException("Account not found"))
            persistToPrefs(context, acc)
            OzaraRepository.purgeLegacyDemoDataIfNeeded(context)
            Result.success(acc)
        }

    fun hasInternetConnection(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    fun mapGoogleSignInError(statusCode: Int, fallback: String? = null): String = when (statusCode) {
        7 -> "Network error (7): Your phone couldn't reach Google Sign-In servers. Check your Wi-Fi or mobile data, turn off any VPN or DNS blocker, or use Continue with Email."
        10 -> "Google Sign-In configuration error (10): Check the app signing SHA-1 in Firebase Console, or use Continue with Email."
        12500 -> "Google Play Services sign-in failed (12500). Please update Google Play Services or use Continue with Email."
        12501 -> "Google Sign-In cancelled."
        12502 -> "Sign-in is already in progress. Please wait a moment and try again."
        16 -> "Google Sign-In API unavailable on this device. Please use Continue with Email."
        else -> fallback?.takeIf { it.isNotBlank() }
            ?: "Google Sign-In failed (code $statusCode). Please try again or use Continue with Email."
    }

    suspend fun signInWithCredentialManager(
        context: Context,
        silentOnly: Boolean = false
    ): Result<AccountEntity> {
        val activity = context.findActivity()
            ?: return Result.failure(IllegalStateException("Activity context required for Google Sign-In"))
        val clientId = runCatching {
            activity.getString(R.string.default_web_client_id).trim()
        }.getOrDefault("")
        if (clientId.isBlank() || clientId.startsWith("YOUR_")) {
            return Result.failure(IllegalStateException("Google Web Client ID not configured in google-services.json"))
        }
        if (!hasInternetConnection(activity)) {
            return Result.failure(
                IllegalStateException(mapGoogleSignInError(7))
            )
        }
        return try {
            val cm = CredentialManager.create(activity)
            val option = if (silentOnly) {
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(true)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(true)
                    .build()
            } else {
                GetSignInWithGoogleOption.Builder(clientId).build()
            }
            val req = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val resp = cm.getCredential(activity, req)
            val cred = resp.credential
            if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val idToken = googleCred.idToken
                if (idToken.isBlank()) {
                    return Result.failure(IllegalStateException("Google ID token was empty"))
                }
                val authResult = Firebase.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null))
                    .await()
                val firebaseUser = authResult.user
                    ?: return Result.failure(IllegalStateException("Firebase authentication did not return a user"))
                hydrateAndSaveAuthenticatedUser(activity, firebaseUser)
            } else {
                Result.failure(IllegalStateException("Unsupported credential response"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Result.failure(e)
        } catch (e: NoCredentialException) {
            Result.failure(e)
        } catch (e: com.google.firebase.FirebaseNetworkException) {
            Result.failure(IllegalStateException(mapGoogleSignInError(7)))
        } catch (e: Exception) {
            val msg = e.localizedMessage.orEmpty()
            if (msg.contains("network", ignoreCase = true) || msg.contains("7:")) {
                Result.failure(IllegalStateException(mapGoogleSignInError(7)))
            } else {
                Result.failure(e)
            }
        }
    }

    fun buildGoogleSignInClient(context: Context): GoogleSignInClient {
        val webClientId = runCatching {
            context.getString(R.string.default_web_client_id).trim()
        }.getOrDefault("")
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
        if (webClientId.isNotBlank() && !webClientId.startsWith("YOUR_")) {
            runCatching { builder.requestIdToken(webClientId) }
        }
        return GoogleSignIn.getClient(context, builder.build())
    }

    fun buildGoogleSignInIntent(context: Context): Intent = buildGoogleSignInClient(context).signInIntent

    suspend fun handleGoogleSignInAccount(
        context: Context,
        googleAccount: GoogleSignInAccount
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        val idToken = googleAccount.idToken?.trim().orEmpty()
        if (idToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Google ID token missing. Check SHA-1 in Firebase Console or use Continue with Email.")
            )
        }
        try {
            val authResult = Firebase.auth
                .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null))
                .await()
            val firebaseUser = authResult.user
                ?: return@withContext Result.failure(IllegalStateException("Firebase user missing after sign-in"))
            hydrateAndSaveAuthenticatedUser(context, firebaseUser)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.google.firebase.FirebaseNetworkException) {
            Result.failure(IllegalStateException(mapGoogleSignInError(7)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthError(e)))
        }
    }

    suspend fun signUpWithEmailPassword(
        context: Context,
        rawEmail: String,
        rawPassword: String
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        val email = rawEmail.trim().lowercase(Locale.ROOT)
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid email address"))
        }
        if (rawPassword.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("Password must be at least 6 characters"))
        }
        try {
            val authResult = Firebase.auth
                .createUserWithEmailAndPassword(email, rawPassword)
                .await()
            val firebaseUser = authResult.user
                ?: return@withContext Result.failure(IllegalStateException("Account creation did not return a user"))
            // Send verification email best-effort without blocking ordinary signup
            runCatching { firebaseUser.sendEmailVerification().await() }
            hydrateAndSaveAuthenticatedUser(context, firebaseUser)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthError(e)))
        }
    }

    suspend fun signInWithEmailPassword(
        context: Context,
        rawEmail: String,
        rawPassword: String
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        val email = rawEmail.trim().lowercase(Locale.ROOT)
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid email address"))
        }
        if (rawPassword.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your password"))
        }
        try {
            val authResult = Firebase.auth
                .signInWithEmailAndPassword(email, rawPassword)
                .await()
            val firebaseUser = authResult.user
                ?: return@withContext Result.failure(IllegalStateException("Sign-in did not return a user"))
            hydrateAndSaveAuthenticatedUser(context, firebaseUser)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthError(e)))
        }
    }

    suspend fun sendPasswordReset(rawEmail: String): Result<Unit> = withContext(Dispatchers.IO) {
        val email = rawEmail.trim().lowercase(Locale.ROOT)
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your email address first"))
        }
        try {
            Firebase.auth.sendPasswordResetEmail(email).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthError(e)))
        }
    }

    private fun mapAuthError(e: Exception): String {
        val msg = e.localizedMessage.orEmpty()
        val code = (e as? com.google.firebase.auth.FirebaseAuthException)?.errorCode.orEmpty()
        return when {
            e is com.google.firebase.auth.FirebaseAuthUserCollisionException ||
                code == "ERROR_EMAIL_ALREADY_IN_USE" ||
                msg.contains("email address is already in use", ignoreCase = true) ->
                "This email already has an account (or was used with Google Sign-In). Switch to Sign In or tap Continue with Google."
            code == "ERROR_OPERATION_NOT_ALLOWED" ||
                msg.contains("operation is not allowed", ignoreCase = true) ||
                msg.contains("OPERATION_NOT_ALLOWED", ignoreCase = true) ->
                "Email/Password sign-in is disabled in Firebase Console. Enable it under Authentication → Sign-in method."
            code == "ERROR_WEAK_PASSWORD" ||
                msg.contains("weak password", ignoreCase = true) ->
                "Password is too weak. Use at least 6 characters with letters and numbers."
            code == "ERROR_INVALID_EMAIL" ||
                msg.contains("badly formatted", ignoreCase = true) ->
                "Enter a valid email address."
            code == "ERROR_TOO_MANY_REQUESTS" ||
                msg.contains("too many requests", ignoreCase = true) ->
                "Too many attempts. Please wait a few minutes and try again."
            code == "ERROR_WRONG_PASSWORD" ||
                code == "ERROR_INVALID_CREDENTIAL" ||
                msg.contains("password is invalid", ignoreCase = true) ||
                msg.contains("invalid_login_credentials", ignoreCase = true) ||
                msg.contains("credential is incorrect", ignoreCase = true) ||
                msg.contains("incorrect", ignoreCase = true) ->
                "Incorrect email or password. If you originally signed up with Google, tap Continue with Google or reset your password."
            code == "ERROR_USER_NOT_FOUND" ||
                msg.contains("no user record", ignoreCase = true) ->
                "No account found for this email. Switch to Create Account."
            e is com.google.firebase.FirebaseNetworkException ||
                msg.contains("network", ignoreCase = true) ->
                "Network error. Check your internet connection."
            msg.isNotBlank() -> msg
            else -> "Authentication failed"
        }
    }

    private suspend fun hydrateAndSaveAuthenticatedUser(
        context: Context,
        firebaseUser: FirebaseUser
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        try {
            val account = hydrateFromFirestoreUser(context, firebaseUser)
            val dao = OzaraDatabase.getInstance(context).accountDao()
            dao.upsert(account)
            persistToPrefs(context, account)
            OzaraRepository.purgeLegacyDemoDataIfNeeded(context)
            Result.success(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun hydrateFromFirestoreUser(
        context: Context,
        firebaseUser: FirebaseUser
    ): AccountEntity {
        val uid = firebaseUser.uid
        val db = OzaraFirebase.firestore(context)
        val snap = try {
            db.collection("users").document(uid).get().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.GET, "users/$uid")
            throw e
        }

        if (snap.exists() && snap.getBoolean("isBanned") == true) {
            val reason = snap.getString("bannedReason").orEmpty().ifBlank { "Banned by OZARA+ administrator" }
            signOut(context)
            throw IllegalStateException("Account banned: $reason")
        }

        val isAdmin = OzaraCountryControl.isBossAdminEmail(firebaseUser.email)
        val fallbackCountry = OzaraNumberManager.detectCountryByLocale(context)
        val rawEmail = firebaseUser.email.orEmpty()
        val rawDisplay = firebaseUser.displayName.orEmpty()
            .ifBlank { rawEmail.substringBefore("@") }
            .ifBlank { "Member" }
            .take(25)

        if (snap.exists()) {
            val countryCode = snap.getString("countryCode")?.takeIf { it.isNotBlank() } ?: fallbackCountry.countryCode
            val countryCfg = OzaraNumberManager.findCountry(countryCode)
            val ozaraNum = snap.getString("ozaraNumber").orEmpty()
            val ozaraFmt = snap.getString("ozaraNumberFormatted").orEmpty()
                .ifBlank { if (ozaraNum.isNotBlank()) OzaraNumberManager.formatNumber(ozaraNum, countryCfg) else "" }
            val username = snap.getString("username")?.takeIf { it.isNotBlank() } ?: autoGenerateUsername(rawDisplay)
            val profileComplete = (snap.getBoolean("isProfileComplete") == true) && ozaraNum.isNotBlank()
            val hasBlueTick = (snap.getBoolean("hasBlueTick") == true) ||
                (snap.getBoolean("isVerified") == true)
            val isSuspended = snap.getBoolean("isSuspended") == true
            val suspendedReason = snap.getString("suspendedReason").orEmpty()

            // Refresh online presence, lastSeen & installed app version on login
            runCatching {
                db.collection("users").document(uid).set(
                    mapOf(
                        "isOnline" to true,
                        "installedAppVersion" to com.example.BuildConfig.VERSION_NAME,
                        "versionCode" to com.example.BuildConfig.VERSION_CODE,
                        "lastSeen" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
                if (profileComplete) {
                    val dirRef = db.collection("directory").document(uid)
                    val dirSnap = runCatching { dirRef.get().await() }.getOrNull()
                    if (dirSnap != null && dirSnap.exists()) {
                        dirRef.set(
                            mapOf(
                                "isOnline" to true,
                                "online" to true,
                                "lastSeenText" to "Online",
                                "updatedAt" to FieldValue.serverTimestamp()
                            ),
                            SetOptions.merge()
                        ).await()
                    } else {
                        dirRef.set(
                            hashMapOf(
                                "uid" to uid,
                                "userId" to uid,
                                "username" to username,
                                "displayName" to (snap.getString("displayName")?.takeIf { it.isNotBlank() } ?: rawDisplay),
                                "avatarUrl" to (snap.getString("avatarUrl") ?: firebaseUser.photoUrl?.toString().orEmpty()),
                                "bio" to (snap.getString("bio")?.takeIf { it.isNotBlank() } ?: "Hey, I'm on OZARA+"),
                                "phoneVerified" to true,
                                "ozaraNumber" to ozaraNum,
                                "ozaraNumberFormatted" to ozaraFmt,
                                "ozaraCountryCode" to (snap.getString("ozaraCountryCode")?.takeIf { it.isNotBlank() } ?: countryCfg.dialCode),
                                "country" to (snap.getString("country")?.takeIf { it.isNotBlank() } ?: countryCfg.countryName),
                                "countryCode" to countryCfg.countryCode,
                                "numberFindPrivacy" to (snap.getString("numberFindPrivacy")?.takeIf { it.isNotBlank() } ?: "EVERYONE"),
                                "showNumberInGroups" to (snap.getBoolean("showNumberInGroups") ?: true),
                                "accountStatus" to if (isSuspended) "SUSPENDED" else "ACTIVE",
                                "online" to true,
                                "isOnline" to true,
                                "lastSeenText" to "Online",
                                "lastSeen" to FieldValue.serverTimestamp(),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }
            }

            return AccountEntity(
                uid = uid,
                username = username,
                displayName = snap.getString("displayName")?.takeIf { it.isNotBlank() } ?: rawDisplay,
                email = snap.getString("email")?.takeIf { it.isNotBlank() } ?: rawEmail,
                googleId = uid,
                profilePicUrl = snap.getString("avatarUrl")?.takeIf { it.isNotBlank() }
                    ?: firebaseUser.photoUrl?.toString().orEmpty(),
                bio = snap.getString("bio")?.takeIf { it.isNotBlank() } ?: "Hey, I'm on OZARA+",
                ozaraNumber = ozaraNum,
                ozaraNumberFormatted = ozaraFmt,
                ozaraCountryCode = snap.getString("ozaraCountryCode")?.takeIf { it.isNotBlank() } ?: countryCfg.dialCode,
                country = snap.getString("country")?.takeIf { it.isNotBlank() } ?: countryCfg.countryName,
                countryCode = countryCfg.countryCode,
                language = snap.getString("language")?.takeIf { it.isNotBlank() } ?: "en",
                numberFindPrivacy = snap.getString("numberFindPrivacy")?.takeIf { it.isNotBlank() } ?: "EVERYONE",
                showNumberInGroups = snap.getBoolean("showNumberInGroups") ?: true,
                isProfileComplete = profileComplete,
                showOnlineStatus = snap.getBoolean("showOnlineStatus") ?: true,
                readReceipts = snap.getBoolean("readReceipts") ?: true,
                vpsSyncEnabled = true,
                isAdmin = isAdmin,
                isVerified = hasBlueTick,
                isSuspended = isSuspended,
                suspendedReason = suspendedReason,
                installedAppVersion = com.example.BuildConfig.VERSION_NAME,
                createdAt = snap.getTimestamp("createdAt")?.toDate()?.time ?: System.currentTimeMillis()
            )
        }

        // First-time Firebase user: reserve unique local username candidate and send to Create Profile
        val dao = OzaraDatabase.getInstance(context).accountDao()
        val autoBase = autoGenerateUsername(rawDisplay)
        var candidate = autoBase
        var suffix = 1
        while (dao.findByUsername(candidate) != null) {
            candidate = "${autoBase.take(16)}$suffix"
            suffix++
        }

        val initial = AccountEntity(
            uid = uid,
            username = candidate,
            displayName = rawDisplay,
            email = rawEmail,
            googleId = uid,
            profilePicUrl = firebaseUser.photoUrl?.toString().orEmpty(),
            bio = "Hey, I'm on OZARA+",
            country = fallbackCountry.countryName,
            countryCode = fallbackCountry.countryCode,
            ozaraCountryCode = fallbackCountry.dialCode,
            isProfileComplete = false,
            usernameEditedOnce = false,
            isAdmin = isAdmin,
            isVerified = false,
            installedAppVersion = com.example.BuildConfig.VERSION_NAME,
            createdAt = System.currentTimeMillis()
        )
        return initial
    }

    suspend fun completeProfileAndAssignNumber(
        context: Context,
        displayName: String,
        bio: String,
        countryCode: String,
        languageCode: String,
        avatarPathOrUrl: String?
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        val firebaseUser = runCatching { Firebase.auth.currentUser }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Please sign in with Google first"))
        val cleanName = displayName.trim()
        if (cleanName.length !in 3..25) {
            return@withContext Result.failure(IllegalArgumentException("Name must be 3–25 characters"))
        }

        val cfg = OzaraNumberManager.findCountry(countryCode)
        val countryAccess = OzaraCountryControl.refreshForCountry(context, cfg.countryCode)
        if (countryAccess.mode == CountryAccessMode.BLOCK) {
            return@withContext Result.failure(IllegalStateException(countryAccess.message))
        }

        val current = getActiveAccount(context) ?: AccountEntity(
            uid = firebaseUser.uid,
            username = autoGenerateUsername(cleanName),
            displayName = cleanName,
            email = firebaseUser.email.orEmpty(),
            googleId = firebaseUser.uid,
            profilePicUrl = firebaseUser.photoUrl?.toString().orEmpty(),
            isProfileComplete = false
        )

        val uid = firebaseUser.uid
        val assigned = if (current.ozaraNumber.isNotBlank() && current.countryCode == cfg.countryCode) {
            com.ozara.plus.utils.GeneratedOzaraNumber(
                raw = current.ozaraNumber,
                formatted = current.ozaraNumberFormatted.ifBlank {
                    OzaraNumberManager.formatNumber(current.ozaraNumber, cfg)
                },
                dialCode = cfg.dialCode,
                countryCode = cfg.countryCode,
                countryName = cfg.countryName
            )
        } else {
            val res = OzaraNumberManager.reserveUniqueNumberInFirestore(context, uid, cfg.countryCode)
            res.getOrElse { err ->
                return@withContext Result.failure(err)
            }
        }

        var resolvedAvatarUrl = avatarPathOrUrl?.takeIf { it.isNotBlank() } ?: current.profilePicUrl
        if (resolvedAvatarUrl.startsWith("/") && File(resolvedAvatarUrl).exists()) {
            val uploaded = uploadAvatarFileToStorage(uid, File(resolvedAvatarUrl))
            if (!uploaded.isNullOrBlank()) {
                resolvedAvatarUrl = uploaded
            }
        }

        val cleanBio = bio.trim().ifBlank { "Hey, I'm on OZARA+" }.take(120)
        val cleanLang = languageCode.ifBlank { "en" }
        val db = OzaraFirebase.firestore(context)

        val existingUserSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
        val existingDirSnap = runCatching { db.collection("directory").document(uid).get().await() }.getOrNull()

        val userDoc = hashMapOf<String, Any>(
            "uid" to uid,
            "userId" to uid,
            "displayName" to cleanName,
            "username" to current.username,
            "email" to (current.email.ifBlank { firebaseUser.email.orEmpty() }),
            "avatarUrl" to resolvedAvatarUrl,
            "bio" to cleanBio,
            "phoneVerified" to true,
            "ozaraNumber" to assigned.raw,
            "ozaraNumberFormatted" to assigned.formatted,
            "ozaraCountryCode" to assigned.dialCode,
            "country" to assigned.countryName,
            "countryCode" to assigned.countryCode,
            "language" to cleanLang,
            "numberFindPrivacy" to current.numberFindPrivacy,
            "showNumberInGroups" to current.showNumberInGroups,
            "showOnlineStatus" to current.showOnlineStatus,
            "readReceipts" to current.readReceipts,
            "isProfileComplete" to true,
            "isOnline" to true,
            "isBanned" to false,
            "installedAppVersion" to com.example.BuildConfig.VERSION_NAME,
            "versionCode" to com.example.BuildConfig.VERSION_CODE,
            "lastSeen" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (existingUserSnap == null || !existingUserSnap.exists() || existingUserSnap.getTimestamp("createdAt") == null) {
            userDoc["createdAt"] = FieldValue.serverTimestamp()
        }

        val directoryDoc = hashMapOf<String, Any>(
            "uid" to uid,
            "userId" to uid,
            "displayName" to cleanName,
            "username" to current.username,
            "avatarUrl" to resolvedAvatarUrl,
            "bio" to cleanBio,
            "phoneVerified" to true,
            "ozaraNumber" to assigned.raw,
            "ozaraNumberFormatted" to assigned.formatted,
            "ozaraCountryCode" to assigned.dialCode,
            "country" to assigned.countryName,
            "countryCode" to assigned.countryCode,
            "numberFindPrivacy" to current.numberFindPrivacy,
            "showNumberInGroups" to current.showNumberInGroups,
            "accountStatus" to "ACTIVE",
            "online" to true,
            "isOnline" to true,
            "lastSeenText" to "Online",
            "lastSeen" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (existingDirSnap == null || !existingDirSnap.exists() || existingDirSnap.getTimestamp("createdAt") == null) {
            directoryDoc["createdAt"] = FieldValue.serverTimestamp()
        }

        try {
            db.collection("users").document(uid).set(userDoc, SetOptions.merge()).await()
            db.collection("directory").document(uid).set(directoryDoc, SetOptions.merge()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "users/$uid")
            return@withContext Result.failure(
                IllegalStateException("Could not save profile to Firebase: ${e.localizedMessage ?: "network error"}")
            )
        }

        val updated = current.copy(
            uid = uid,
            displayName = cleanName,
            bio = cleanBio,
            profilePicUrl = resolvedAvatarUrl,
            ozaraNumber = assigned.raw,
            ozaraNumberFormatted = assigned.formatted,
            ozaraCountryCode = assigned.dialCode,
            country = assigned.countryName,
            countryCode = assigned.countryCode,
            language = cleanLang,
            isProfileComplete = true,
            vpsSyncEnabled = true
        )
        OzaraDatabase.getInstance(context).accountDao().upsert(updated)
        persistToPrefs(context, updated)
        OzaraRepository.purgeLegacyDemoDataIfNeeded(context)
        syncFcmTokenBestEffort(context)
        Result.success(updated)
    }

    /**
     * Ensures the active signed-in user has valid Firestore documents in both `users/{uid}` and
     * `directory/{uid}` (e.g. if Firebase was freshly provisioned after onboarding).
     */
    suspend fun ensureCurrentUserCloudProfileSynced(context: Context) = withContext(Dispatchers.IO) {
        val firebaseUser = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return@withContext
        val uid = firebaseUser.uid.trim()
        if (uid.isBlank() || OzaraRepository.isSyntheticFakeUid(uid)) return@withContext
        val acc = getActiveAccount(context) ?: return@withContext
        if (!acc.isProfileComplete) return@withContext

        val db = OzaraFirebase.firestore(context)
        val userRef = db.collection("users").document(uid)
        val dirRef = db.collection("directory").document(uid)

        runCatching {
            val userSnap = userRef.get().await()
            if (!userSnap.exists()) {
                userRef.set(
                    hashMapOf(
                        "uid" to uid,
                        "userId" to uid,
                        "displayName" to acc.displayName.ifBlank { "Member" },
                        "username" to acc.username.ifBlank { autoGenerateUsername(acc.displayName) },
                        "email" to acc.email.ifBlank { firebaseUser.email.orEmpty() },
                        "avatarUrl" to acc.profilePicUrl,
                        "bio" to acc.bio.ifBlank { "Hey, I'm on OZARA+" },
                        "phoneVerified" to true,
                        "ozaraNumber" to acc.ozaraNumber,
                        "ozaraNumberFormatted" to acc.ozaraNumberFormatted,
                        "ozaraCountryCode" to acc.ozaraCountryCode,
                        "country" to acc.country,
                        "countryCode" to acc.countryCode,
                        "language" to acc.language,
                        "numberFindPrivacy" to acc.numberFindPrivacy,
                        "showNumberInGroups" to acc.showNumberInGroups,
                        "showOnlineStatus" to acc.showOnlineStatus,
                        "readReceipts" to acc.readReceipts,
                        "isProfileComplete" to true,
                        "isOnline" to true,
                        "isBanned" to false,
                        "installedAppVersion" to com.example.BuildConfig.VERSION_NAME,
                        "versionCode" to com.example.BuildConfig.VERSION_CODE,
                        "lastSeen" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }

        runCatching {
            val dirSnap = dirRef.get().await()
            if (!dirSnap.exists()) {
                dirRef.set(
                    hashMapOf(
                        "uid" to uid,
                        "userId" to uid,
                        "displayName" to acc.displayName.ifBlank { "Member" },
                        "username" to acc.username.ifBlank { autoGenerateUsername(acc.displayName) },
                        "avatarUrl" to acc.profilePicUrl,
                        "bio" to acc.bio.ifBlank { "Hey, I'm on OZARA+" },
                        "phoneVerified" to true,
                        "ozaraNumber" to acc.ozaraNumber,
                        "ozaraNumberFormatted" to acc.ozaraNumberFormatted,
                        "ozaraCountryCode" to acc.ozaraCountryCode,
                        "country" to acc.country,
                        "countryCode" to acc.countryCode,
                        "numberFindPrivacy" to acc.numberFindPrivacy,
                        "showNumberInGroups" to acc.showNumberInGroups,
                        "accountStatus" to if (acc.isSuspended) "SUSPENDED" else "ACTIVE",
                        "online" to true,
                        "isOnline" to true,
                        "lastSeenText" to if (acc.showOnlineStatus) "Online" else "Last seen hidden",
                        "lastSeen" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
    }

    private suspend fun uploadAvatarFileToStorage(uid: String, file: File): String? {
        return runCatching {
            val ref = OzaraFirebase.storage().reference.child("avatars/$uid.jpg")
            ref.putFile(Uri.fromFile(file)).await()
            ref.downloadUrl.await().toString()
        }.getOrNull()
    }

    suspend fun syncFcmTokenBestEffort(context: Context) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull() ?: return
        val messaging = runCatching { OzaraFirebase.messaging() }.getOrNull() ?: return
        val token = runCatching { messaging.token.await() }.getOrNull()?.trim().orEmpty()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
        val countryIso = prefs.getString(KEY_COUNTRY_CODE, "UG")
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.ifBlank { "UG" } ?: "UG"
        val countryTopic = "country_$countryIso"
        val topics = listOf("all_users", "announcements", countryTopic)
        topics.forEach { topic ->
            runCatching { messaging.subscribeToTopic(topic).await() }
        }
        if (token.isBlank()) return
        val db = OzaraFirebase.firestore(context)
        runCatching {
            val fcmRef = db.collection("fcmDevices").document(uid)
            val fcmSnap = runCatching { fcmRef.get().await() }.getOrNull()
            val payload = hashMapOf<String, Any>(
                "uid" to uid,
                "userId" to uid,
                "fcmToken" to token,
                "token" to token,
                "countryCode" to countryIso,
                "topics" to topics,
                "platform" to "android",
                "appVersion" to com.example.BuildConfig.VERSION_NAME,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (fcmSnap == null || !fcmSnap.exists() || fcmSnap.getTimestamp("createdAt") == null) {
                payload["createdAt"] = FieldValue.serverTimestamp()
            }
            fcmRef.set(payload, SetOptions.merge()).await()
            db.collection("users").document(uid).set(
                mapOf(
                    "fcmTokens" to FieldValue.arrayUnion(token),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }
    }

    fun autoGenerateUsername(displayName: String): String {
        val cleaned = displayName.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), "_")
            .replace(Regex("[^a-z0-9_.]"), "")
            .trim('_', '.')
        return when {
            cleaned.length >= 3 -> cleaned.take(20)
            cleaned.isNotEmpty() -> "${cleaned}_user".take(20)
            else -> "ozara_user_${(100..999).random()}"
        }
    }

    suspend fun updateProfile(
        context: Context,
        displayName: String? = null,
        newUsername: String? = null,
        bio: String? = null,
        profilePicPathOrUrl: String? = null,
        showOnlineStatus: Boolean? = null,
        readReceipts: Boolean? = null,
        vpsSyncEnabled: Boolean? = null,
        twoStepEnabled: Boolean? = null,
        fingerprintLockEnabled: Boolean? = null,
        fontSizeMode: String? = null,
        language: String? = null,
        numberFindPrivacy: String? = null,
        showNumberInGroups: Boolean? = null
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        val current = getActiveAccount(context)
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val dao = OzaraDatabase.getInstance(context).accountDao()

        var resolvedUsername = current.username
        var editedOnce = current.usernameEditedOnce
        if (!newUsername.isNullOrBlank()) {
            val cleanNew = newUsername.trim().lowercase(Locale.ROOT)
            if (cleanNew != current.username) {
                if (current.googleId.isNotBlank() && current.usernameEditedOnce) {
                    return@withContext Result.failure(IllegalStateException("Auto-username can only be edited once"))
                }
                val err = validateUsernameFormat(cleanNew)
                if (err != null) return@withContext Result.failure(IllegalArgumentException(err))
                when (val avail = checkUsernameAvailability(context, cleanNew, allowExistingLogin = false)) {
                    is UsernameCheckState.Taken -> return@withContext Result.failure(IllegalArgumentException(avail.reason))
                    is UsernameCheckState.Invalid -> return@withContext Result.failure(IllegalArgumentException(avail.reason))
                    else -> Unit
                }
                resolvedUsername = cleanNew
                editedOnce = true
            }
        }

        var resolvedAvatar = profilePicPathOrUrl ?: current.profilePicUrl
        if (profilePicPathOrUrl != null && profilePicPathOrUrl.startsWith("/") && File(profilePicPathOrUrl).exists()) {
            val uploaded = uploadAvatarFileToStorage(current.uid, File(profilePicPathOrUrl))
            if (!uploaded.isNullOrBlank()) {
                resolvedAvatar = uploaded
            }
        }

        val updated = current.copy(
            displayName = displayName?.trim()?.take(25)?.ifBlank { current.displayName } ?: current.displayName,
            username = resolvedUsername,
            usernameEditedOnce = editedOnce,
            bio = bio?.trim()?.take(120) ?: current.bio,
            profilePicUrl = resolvedAvatar,
            showOnlineStatus = showOnlineStatus ?: current.showOnlineStatus,
            readReceipts = readReceipts ?: current.readReceipts,
            vpsSyncEnabled = vpsSyncEnabled ?: current.vpsSyncEnabled,
            twoStepEnabled = twoStepEnabled ?: current.twoStepEnabled,
            fingerprintLockEnabled = fingerprintLockEnabled ?: current.fingerprintLockEnabled,
            fontSizeMode = fontSizeMode ?: current.fontSizeMode,
            language = language ?: current.language,
            numberFindPrivacy = numberFindPrivacy ?: current.numberFindPrivacy,
            showNumberInGroups = showNumberInGroups ?: current.showNumberInGroups
        )

        val db = OzaraFirebase.firestore(context)
        try {
            db.collection("users").document(updated.uid).set(
                mapOf(
                    "displayName" to updated.displayName,
                    "username" to updated.username,
                    "bio" to updated.bio,
                    "avatarUrl" to updated.profilePicUrl,
                    "showOnlineStatus" to updated.showOnlineStatus,
                    "readReceipts" to updated.readReceipts,
                    "language" to updated.language,
                    "numberFindPrivacy" to updated.numberFindPrivacy,
                    "showNumberInGroups" to updated.showNumberInGroups,
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            if (updated.isProfileComplete) {
                db.collection("directory").document(updated.uid).set(
                    mapOf(
                        "displayName" to updated.displayName,
                        "username" to updated.username,
                        "bio" to updated.bio,
                        "avatarUrl" to updated.profilePicUrl,
                        "numberFindPrivacy" to updated.numberFindPrivacy,
                        "isOnline" to updated.showOnlineStatus,
                        "lastSeenText" to if (updated.showOnlineStatus) "Online" else "Last seen hidden",
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.UPDATE, "users/${updated.uid}")
            return@withContext Result.failure(e)
        }

        dao.upsert(updated)
        persistToPrefs(context, updated)
        Result.success(updated)
    }

    suspend fun deleteCurrentAccount(context: Context) = withContext(Dispatchers.IO) {
        val uid = getActiveUid(context) ?: return@withContext
        OzaraDatabase.getInstance(context).accountDao().deleteByUid(uid)
        signOut(context)
    }

    fun persistToPrefs(context: Context, account: AccountEntity) {
        context.applicationContext
            .getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_UID, account.uid)
            .putString(KEY_USERNAME, account.username)
            .putString(KEY_DISPLAY_NAME, account.displayName)
            .putString(KEY_EMAIL, account.email)
            .putString(KEY_GOOGLE_ID, account.googleId)
            .putString(KEY_PROFILE_PIC, account.profilePicUrl)
            .putBoolean(KEY_IS_ADMIN, account.isAdmin)
            .putString(KEY_OZARA_NUMBER, account.ozaraNumber)
            .putString(KEY_OZARA_NUMBER_FMT, account.ozaraNumberFormatted)
            .putString(KEY_OZARA_DIAL, account.ozaraCountryCode)
            .putString(KEY_COUNTRY, account.country)
            .putString(KEY_COUNTRY_CODE, account.countryCode)
            .putString(KEY_LANGUAGE, account.language)
            .putBoolean(KEY_PROFILE_COMPLETE, account.isProfileComplete)
            .putLong(KEY_CREATED_AT, account.createdAt)
            .apply()
        _activeUidFlow.value = account.uid
    }

    fun signOut(context: Context) {
        val appCtx = context.applicationContext
        com.ozara.plus.firebase.OzaraFirestoreSync.stopAll()
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        appCtx.getSharedPreferences(PREFS_ACCOUNT, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        _activeUidFlow.value = null
        runCatching { Firebase.auth.signOut() }
        CoroutineScope(NonCancellable + Dispatchers.IO).launch {
            if (!uid.isNullOrBlank()) {
                runCatching {
                    OzaraFirebase.firestore(appCtx).collection("users").document(uid)
                        .update(
                            mapOf(
                                "isOnline" to false,
                                "lastSeen" to FieldValue.serverTimestamp()
                            )
                        ).await()
                }
            }
            runCatching {
                CredentialManager.create(appCtx).clearCredentialState(ClearCredentialStateRequest())
            }
            runCatching { buildGoogleSignInClient(appCtx).signOut() }
        }
    }
}

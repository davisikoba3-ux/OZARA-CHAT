package com.ozara.plus.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.ozara.plus.database.OzaraDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Locale

data class OzaraCountryConfig(
    val countryCode: String,   // ISO-2 e.g. "UG"
    val countryName: String,   // Display name e.g. "Uganda"
    val flagEmoji: String,
    val dialCode: String,      // e.g. "+256"
    val nationalLength: Int,   // 9 for UG/KE/TZ/RW, 10 for US/GB/NG
    val preferredFirstDigits: IntArray = intArrayOf(7),
    val groupSizes: IntArray = intArrayOf(3, 3, 3)
) {
    override fun equals(other: Any?): Boolean =
        other is OzaraCountryConfig && other.countryCode == countryCode

    override fun hashCode(): Int = countryCode.hashCode()
}

data class GeneratedOzaraNumber(
    val raw: String,           // "+256789123456"
    val formatted: String,     // "+256 789 123 456"
    val dialCode: String,      // "+256"
    val countryCode: String,   // "UG"
    val countryName: String    // "Uganda"
)

object OzaraNumberManager {

    private val random = SecureRandom()

    val supportedCountries: List<OzaraCountryConfig> = listOf(
        OzaraCountryConfig("UG", "Uganda", "🇺🇬", "+256", 9, intArrayOf(7), intArrayOf(3, 3, 3)),
        OzaraCountryConfig("KE", "Kenya", "🇰🇪", "+254", 9, intArrayOf(7, 1), intArrayOf(3, 3, 3)),
        OzaraCountryConfig("TZ", "Tanzania", "🇹🇿", "+255", 9, intArrayOf(7, 6), intArrayOf(3, 3, 3)),
        OzaraCountryConfig("RW", "Rwanda", "🇷🇼", "+250", 9, intArrayOf(7), intArrayOf(3, 3, 3)),
        OzaraCountryConfig("NG", "Nigeria", "🇳🇬", "+234", 10, intArrayOf(7, 8, 9), intArrayOf(3, 3, 4)),
        OzaraCountryConfig("ZA", "South Africa", "🇿🇦", "+27", 9, intArrayOf(6, 7, 8), intArrayOf(2, 3, 4)),
        OzaraCountryConfig("GH", "Ghana", "🇬🇭", "+233", 9, intArrayOf(2, 5), intArrayOf(2, 3, 4)),
        OzaraCountryConfig("US", "United States", "🇺🇸", "+1", 10, intArrayOf(2, 3, 4, 5, 6, 7, 8, 9), intArrayOf(3, 3, 4)),
        OzaraCountryConfig("GB", "United Kingdom", "🇬🇧", "+44", 10, intArrayOf(7), intArrayOf(4, 6)),
        OzaraCountryConfig("IN", "India", "🇮🇳", "+91", 10, intArrayOf(7, 8, 9), intArrayOf(5, 5)),
        OzaraCountryConfig("AE", "United Arab Emirates", "🇦🇪", "+971", 9, intArrayOf(5), intArrayOf(2, 3, 4))
    )

    fun detectCountryByLocale(context: Context): OzaraCountryConfig {
        val localeCountry = runCatching {
            val resLocale = context.resources.configuration.locales.get(0)
            resLocale?.country?.uppercase(Locale.ROOT)
        }.getOrNull().orEmpty().ifBlank { Locale.getDefault().country.uppercase(Locale.ROOT) }
        return supportedCountries.firstOrNull { it.countryCode == localeCountry } ?: supportedCountries.first()
    }

    fun findCountry(codeOrDial: String): OzaraCountryConfig {
        val clean = codeOrDial.trim().uppercase(Locale.ROOT)
        return supportedCountries.firstOrNull {
            it.countryCode == clean || it.dialCode == clean || it.countryName.equals(clean, ignoreCase = true)
        } ?: supportedCountries.first()
    }

    suspend fun generateUniqueNumber(context: Context, countryCode: String): GeneratedOzaraNumber {
        val cfg = findCountry(countryCode)
        val db = OzaraDatabase.getInstance(context)
        val accountDao = db.accountDao()
        val dirDao = db.directoryDao()

        repeat(40) {
            val subscriber = buildRandomSubscriber(cfg)
            val raw = "${cfg.dialCode}$subscriber"
            val takenInAccount = accountDao.findByOzaraNumber(raw) != null
            val takenInDir = dirDao.findByNumber(raw) != null
            if (!takenInAccount && !takenInDir) {
                return GeneratedOzaraNumber(
                    raw = raw,
                    formatted = formatNumber(raw, cfg),
                    dialCode = cfg.dialCode,
                    countryCode = cfg.countryCode,
                    countryName = cfg.countryName
                )
            }
        }
        val fallback = buildRandomSubscriber(cfg)
        val raw = "${cfg.dialCode}$fallback"
        return GeneratedOzaraNumber(
            raw = raw,
            formatted = formatNumber(raw, cfg),
            dialCode = cfg.dialCode,
            countryCode = cfg.countryCode,
            countryName = cfg.countryName
        )
    }

    suspend fun reserveUniqueNumberInFirestore(
        context: Context,
        uid: String,
        countryCode: String
    ): Result<GeneratedOzaraNumber> = withContext(Dispatchers.IO) {
        val cfg = findCountry(countryCode)
        val fs = com.ozara.plus.firebase.OzaraFirebase.firestore(context)

        // Try Cloud Function first if deployed
        val fnResult = runCatching {
            val res = com.ozara.plus.firebase.OzaraFirebase.functions()
                .getHttpsCallable("assignOzaraNumber")
                .call(mapOf("countryCode" to cfg.countryCode))
                .await()
            val map = res.data as? Map<*, *>
            val raw = map?.get("ozaraNumber")?.toString().orEmpty()
            val formatted = map?.get("ozaraNumberFormatted")?.toString().orEmpty()
            if (raw.isNotBlank()) {
                GeneratedOzaraNumber(
                    raw = raw,
                    formatted = formatted.ifBlank { formatNumber(raw, cfg) },
                    dialCode = cfg.dialCode,
                    countryCode = cfg.countryCode,
                    countryName = cfg.countryName
                )
            } else null
        }.getOrNull()
        if (fnResult != null) return@withContext Result.success(fnResult)

        // Transactional Firestore fallback against /ozaraNumbers/{rawNumber}
        repeat(15) {
            val subscriber = buildRandomSubscriber(cfg)
            val raw = "${cfg.dialCode}$subscriber"
            val formatted = formatNumber(raw, cfg)
            val docRef = fs.collection("ozaraNumbers").document(raw)
            val reserved = try {
                fs.runTransaction { tx ->
                    val existing = tx.get(docRef)
                    if (existing.exists() && existing.getString("uid") != uid) {
                        false
                    } else {
                        tx.set(
                            docRef,
                            hashMapOf(
                                "uid" to uid,
                                "ozaraNumber" to raw,
                                "ozaraNumberFormatted" to formatted,
                                "countryCode" to cfg.countryCode,
                                "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                            )
                        )
                        true
                    }
                }.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.ozara.plus.firebase.OzaraFirebase.handleFirestoreError(
                    e,
                    com.ozara.plus.firebase.OperationType.WRITE,
                    "ozaraNumbers/$raw"
                )
                return@withContext Result.failure(e)
            }
            if (reserved) {
                return@withContext Result.success(
                    GeneratedOzaraNumber(
                        raw = raw,
                        formatted = formatted,
                        dialCode = cfg.dialCode,
                        countryCode = cfg.countryCode,
                        countryName = cfg.countryName
                    )
                )
            }
        }
        Result.failure(IllegalStateException("Could not reserve a unique OZARA+ number. Try again."))
    }

    private fun buildRandomSubscriber(cfg: OzaraCountryConfig): String {
        val sb = StringBuilder(cfg.nationalLength)
        val firstDigit = cfg.preferredFirstDigits[random.nextInt(cfg.preferredFirstDigits.size)]
            .coerceIn(1, 9)
        sb.append(firstDigit)
        for (i in 1 until cfg.nationalLength) {
            sb.append(random.nextInt(10))
        }
        return sb.toString()
    }

    fun formatNumber(rawNumber: String, explicitConfig: OzaraCountryConfig? = null): String {
        val clean = rawNumber.replace(Regex("[^+0-9]"), "")
        if (clean.isBlank()) return ""
        val cfg = explicitConfig ?: supportedCountries
            .sortedByDescending { it.dialCode.length }
            .firstOrNull { clean.startsWith(it.dialCode) }
            ?: return clean
        val national = clean.removePrefix(cfg.dialCode)
        if (national.isEmpty()) return cfg.dialCode
        val parts = mutableListOf(cfg.dialCode)
        var cursor = 0
        for (groupLen in cfg.groupSizes) {
            if (cursor >= national.length) break
            val end = (cursor + groupLen).coerceAtMost(national.length)
            parts.add(national.substring(cursor, end))
            cursor = end
        }
        if (cursor < national.length) {
            parts.add(national.substring(cursor))
        }
        return parts.joinToString(" ")
    }

    fun normalizeInputDigits(input: String): String =
        input.replace(Regex("[^0-9+]"), "")

    /**
     * Checks if user query matches an OZARA+ number regardless of spaces, +, or leading 0.
     * Supports "+256 789 123 456", "256789123456", "0789 123 456", or "789123456".
     */
    fun matchesOzaraNumber(candidateRaw: String, queryRaw: String, myCountryDial: String = "+256"): Boolean {
        val qDigits = queryRaw.replace(Regex("[^0-9]"), "")
        if (qDigits.length < 4) return false
        val cDigits = candidateRaw.replace(Regex("[^0-9]"), "")
        if (cDigits == qDigits) return true
        val noZeroQ = qDigits.trimStart('0')
        if (noZeroQ.length >= 6 && cDigits.endsWith(noZeroQ)) return true
        val dialDigits = myCountryDial.replace("+", "")
        if (qDigits.startsWith("0") && noZeroQ.isNotEmpty() && cDigits == "$dialDigits$noZeroQ") return true
        return cDigits.contains(noZeroQ.ifBlank { qDigits })
    }

    fun buildQrPayload(ozaraNumberRaw: String, displayName: String): String {
        val safeName = android.net.Uri.encode(displayName.take(24))
        val safeNum = android.net.Uri.encode(ozaraNumberRaw)
        return "ozara://u?n=$safeNum&d=$safeName"
    }

    fun copyOzaraNumber(context: Context, formattedNumber: String) {
        if (formattedNumber.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("OZARA+ Number", formattedNumber))
        OzaraUiUtils.showToast(context, "Number copied")
    }

    fun shareOzaraNumber(context: Context, formattedNumber: String) {
        if (formattedNumber.isBlank()) return
        val message = "Chat with me on OZARA+ — My number is $formattedNumber. Download OZARA+ and add me!"
        val intent = Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            },
            "Share OZARA+ Number"
        )
        context.startActivity(intent)
    }
}

package com.example.crypto

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class IdentityKeys(
    val publicKeyB64: String,
    val fingerprint: String
)

data class EncryptedPayload(
    val ciphertextB64: String,
    val ivB64: String,
    val senderPublicKeyB64: String
)

object MobiLabsCrypto {
    private const val PREFS_NAME = "mobilabs_e2ee_keystore_v1"
    private const val EC_CURVE = "secp256r1"
    private const val AES_GCM_MODE = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    const val SCHEME_DIRECT = "MOBILABS-ECDH-AESGCM-V1"
    const val SCHEME_GROUP = "MOBILABS-GROUP-AESGCM-V1"

    private val secureRandom = SecureRandom()

    fun getOrCreateIdentityKeys(context: Context, uid: String): IdentityKeys {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val privKeyKey = "priv_$uid"
        val pubKeyKey = "pub_$uid"

        val existingPriv = prefs.getString(privKeyKey, null)
        val existingPub = prefs.getString(pubKeyKey, null)

        if (!existingPriv.isNullOrBlank() && !existingPub.isNullOrBlank()) {
            return IdentityKeys(
                publicKeyB64 = existingPub,
                fingerprint = computeKeyFingerprint(existingPub)
            )
        }

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        val pair = kpg.generateKeyPair()

        val privB64 = Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP)
        val pubB64 = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)

        prefs.edit()
            .putString(privKeyKey, privB64)
            .putString(pubKeyKey, pubB64)
            .apply()

        return IdentityKeys(
            publicKeyB64 = pubB64,
            fingerprint = computeKeyFingerprint(pubB64)
        )
    }

    private fun loadPrivateKey(context: Context, uid: String): PrivateKey {
        getOrCreateIdentityKeys(context, uid)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val privB64 = requireNotNull(prefs.getString("priv_$uid", null)) {
            "Missing E2EE private key for $uid"
        }
        val bytes = Base64.decode(privB64, Base64.NO_WRAP)
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    private fun decodePublicKey(publicKeyB64: String): PublicKey {
        val bytes = Base64.decode(publicKeyB64, Base64.NO_WRAP)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    private fun deriveSharedAesKey(privateKey: PrivateKey, peerPublicKeyB64: String): SecretKey {
        val peerPublicKey = decodePublicKey(peerPublicKeyB64)
        val keyAgreement = KeyAgreement.getInstance("ECDH")
        keyAgreement.init(privateKey)
        keyAgreement.doPhase(peerPublicKey, true)
        val sharedSecret = keyAgreement.generateSecret()
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("MobiLabs-E2EE-v1".toByteArray(Charsets.UTF_8))
        digest.update(sharedSecret)
        val derivedKey = digest.digest()
        return SecretKeySpec(derivedKey, "AES")
    }

    fun encryptDirectMessage(
        context: Context,
        uid: String,
        peerPublicKeyB64: String,
        plaintextBytes: ByteArray
    ): EncryptedPayload {
        val myKeys = getOrCreateIdentityKeys(context, uid)
        val privateKey = loadPrivateKey(context, uid)
        val aesKey = deriveSharedAesKey(privateKey, peerPublicKeyB64)
        val (ctB64, ivB64) = encryptAesGcm(aesKey, plaintextBytes)
        return EncryptedPayload(
            ciphertextB64 = ctB64,
            ivB64 = ivB64,
            senderPublicKeyB64 = myKeys.publicKeyB64
        )
    }

    fun decryptDirectMessage(
        context: Context,
        uid: String,
        peerPublicKeyB64: String,
        ciphertextB64: String,
        ivB64: String
    ): ByteArray? {
        return try {
            val privateKey = loadPrivateKey(context, uid)
            val aesKey = deriveSharedAesKey(privateKey, peerPublicKeyB64)
            decryptAesGcm(aesKey, ciphertextB64, ivB64)
        } catch (_: Exception) {
            null
        }
    }

    fun generateGroupAesKey(): ByteArray {
        val key = ByteArray(32)
        secureRandom.nextBytes(key)
        return key
    }

    fun wrapGroupKeyForMember(
        context: Context,
        uid: String,
        memberPublicKeyB64: String,
        groupAesKey: ByteArray
    ): String {
        val privateKey = loadPrivateKey(context, uid)
        val sharedKey = deriveSharedAesKey(privateKey, memberPublicKeyB64)
        val (ctB64, ivB64) = encryptAesGcm(sharedKey, groupAesKey)
        return "$ivB64:$ctB64"
    }

    fun unwrapGroupKey(
        context: Context,
        uid: String,
        creatorPublicKeyB64: String,
        wrappedKeyStr: String
    ): ByteArray? {
        return try {
            val parts = wrappedKeyStr.split(":")
            if (parts.size != 2) return null
            val privateKey = loadPrivateKey(context, uid)
            val sharedKey = deriveSharedAesKey(privateKey, creatorPublicKeyB64)
            decryptAesGcm(sharedKey, parts[1], parts[0])
        } catch (_: Exception) {
            null
        }
    }

    fun encryptWithGroupKey(
        groupAesKey: ByteArray,
        senderPublicKeyB64: String,
        plaintextBytes: ByteArray
    ): EncryptedPayload {
        val secretKey = SecretKeySpec(groupAesKey, "AES")
        val (ctB64, ivB64) = encryptAesGcm(secretKey, plaintextBytes)
        return EncryptedPayload(
            ciphertextB64 = ctB64,
            ivB64 = ivB64,
            senderPublicKeyB64 = senderPublicKeyB64
        )
    }

    fun decryptWithGroupKey(
        groupAesKey: ByteArray,
        ciphertextB64: String,
        ivB64: String
    ): ByteArray? {
        return try {
            val secretKey = SecretKeySpec(groupAesKey, "AES")
            decryptAesGcm(secretKey, ciphertextB64, ivB64)
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptAesGcm(key: SecretKey, plaintext: ByteArray): Pair<String, String> {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(AES_GCM_MODE)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return Base64.encodeToString(ciphertext, Base64.NO_WRAP) to
            Base64.encodeToString(iv, Base64.NO_WRAP)
    }

    private fun decryptAesGcm(key: SecretKey, ciphertextB64: String, ivB64: String): ByteArray {
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(ciphertextB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(AES_GCM_MODE)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    fun saveGroupAesKey(context: Context, chatId: String, groupAesKey: ByteArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("grp_key_$chatId", Base64.encodeToString(groupAesKey, Base64.NO_WRAP))
            .apply()
    }

    fun loadGroupAesKey(context: Context, chatId: String): ByteArray? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val b64 = prefs.getString("grp_key_$chatId", null) ?: return null
        return try {
            Base64.decode(b64, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSentPlaintextCache(context: Context, ciphertextB64: String, plaintext: String) {
        if (ciphertextB64.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "sent_txt_${sha256Hex(ciphertextB64).take(24)}"
        prefs.edit().putString(key, plaintext).apply()
    }

    fun loadSentPlaintextCache(context: Context, ciphertextB64: String): String? {
        if (ciphertextB64.isBlank()) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "sent_txt_${sha256Hex(ciphertextB64).take(24)}"
        return prefs.getString(key, null)
    }

    fun computeKeyFingerprint(publicKeyB64: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(publicKeyB64.toByteArray(Charsets.UTF_8))
        return hash.take(12).joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString("-")
    }

    fun computeSafetyNumber(key1B64: String, key2B64: String): String {
        val sorted = listOf(key1B64, key2B64).sorted()
        val combined = "${sorted[0]}|${sorted[1]}"
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(combined.toByteArray(Charsets.UTF_8))
        return hash.take(16).joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString(" ")
    }

    fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

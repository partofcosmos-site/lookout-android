package com.partofcosmos.lookout.protocol

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.nio.charset.StandardCharsets
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM vault for Lapse device tokens,
 * Hackatime API keys, and local loopback proxy tokens.
 * Uses StrongBox when available on API 28+ with automatic TEE Keystore fallback.
 */
object SecureTokenStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "lookout_v3_aes_gcm_key"
    private const val VAULT_PREFS = "lookout_secure_vault"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    private val lock = Any()

    private fun getOrCreateKey(): SecretKey {
        synchronized(lock) {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

            fun generate(strongBox: Boolean): SecretKey {
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val builder = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    builder.setIsStrongBoxBacked(true)
                }
                gen.init(builder.build())
                return gen.generateKey()
            }

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { generate(strongBox = true) }.getOrElse { generate(strongBox = false) }
            } else {
                generate(strongBox = false)
            }
        }
    }

    fun putString(context: Context, key: String, value: String) {
        val prefs = context.applicationContext.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE)
        if (value.isBlank()) {
            prefs.edit().remove(key).apply()
            return
        }
        val encoded = runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(key.toByteArray(StandardCharsets.UTF_8))
            val iv = cipher.iv
            val ct = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
            "v1:${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(ct, Base64.NO_WRAP)}"
        }.getOrNull() ?: return
        prefs.edit().putString(key, encoded).apply()
    }

    fun getString(context: Context, key: String): String? {
        val prefs = context.applicationContext.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(key, null) ?: return null
        if (!raw.startsWith("v1:")) return null
        val parts = raw.split(":")
        if (parts.size != 3) return null
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val ct = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(key.toByteArray(StandardCharsets.UTF_8))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }.onFailure { err ->
            val unrecoverable = err is AEADBadTagException ||
                err is KeyPermanentlyInvalidatedException ||
                err is InvalidKeyException ||
                err is IllegalArgumentException
            if (unrecoverable) {
                prefs.edit().remove(key).apply()
            }
        }.getOrNull()
    }

    fun remove(context: Context, key: String) {
        context.applicationContext
            .getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(key)
            .apply()
    }

    /**
     * Atomically migrates a legacy plaintext SharedPreferences secret into Keystore-backed storage
     * and deletes the plaintext key on success.
     */
    fun migrateFromPlaintext(
        context: Context,
        legacyPrefsName: String,
        legacyKey: String,
        secureKey: String
    ): String? {
        val existing = getString(context, secureKey)
        if (!existing.isNullOrBlank()) return existing
        val legacyPrefs = context.applicationContext.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
        val legacyVal = legacyPrefs.getString(legacyKey, null)?.trim()
        if (legacyVal.isNullOrBlank()) return null
        putString(context, secureKey, legacyVal)
        if (getString(context, secureKey) == legacyVal) {
            legacyPrefs.edit().remove(legacyKey).apply()
        }
        return legacyVal
    }
}

package com.minosuko.kitsunebox.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the 32-byte CDI_Leaf seed with an Android Keystore AES-GCM key before storing it in
 * app-private SharedPreferences. The plaintext seed is never persisted or logged.
 */
class RkpSeedStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasSeed(): Boolean =
        !prefs.getString(KEY_IV, null).isNullOrBlank() &&
            !prefs.getString(KEY_CIPHERTEXT, null).isNullOrBlank()

    fun saveSeed(seedHex: String) {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ciphertext = cipher.doFinal(seedHex.toByteArray(Charsets.UTF_8))
        val ok = prefs.edit()
            .putString(KEY_IV, Base64.getEncoder().encodeToString(cipher.iv))
            .putString(KEY_CIPHERTEXT, Base64.getEncoder().encodeToString(ciphertext))
            .commit()
        if (!ok) error("Could not persist encrypted seed")
    }

    /** Returns the stored seed hex, or null when missing or undecryptable. */
    fun loadSeed(): String? {
        if (!hasSeed()) return null
        return runCatching {
            val iv = Base64.getDecoder().decode(prefs.getString(KEY_IV, "").orEmpty())
            val ciphertext = Base64.getDecoder().decode(prefs.getString(KEY_CIPHERTEXT, "").orEmpty())
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    /** Removes the encrypted seed and its Keystore key. */
    fun clear() {
        prefs.edit()
            .remove(KEY_IV)
            .remove(KEY_CIPHERTEXT)
            .commit()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ALIAS = "kitsunebox_rkp_seed_v1"
        const val PREFS_NAME = "kitsunebox_rkp_secrets"
        const val KEY_IV = "seed_iv"
        const val KEY_CIPHERTEXT = "seed_ciphertext"
    }
}

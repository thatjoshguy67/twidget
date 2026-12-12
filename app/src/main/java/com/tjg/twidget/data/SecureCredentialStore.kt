@file:Suppress("UseKtx") // This project intentionally excludes AndroidX core-ktx.

package com.tjg.twidget.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey


/**
 * Stores connector credentials as authenticated ciphertext whose key remains in
 * Android Keystore. Call [migrateFrom] before reading settings from legacy prefs.
 */
object SecureCredentialStore {
    const val BRIDGE_API_TOKEN = "api_key"
    const val X_API_TOKEN = "x_api_token"
    const val X_API_KEY = "x_api_key"
    const val X_API_SECRET = "x_api_secret"
    const val X_API_BEARER = "x_api_bearer"
    const val BUFFER_ACCESS_TOKEN = "buffer_access_token"
    const val BUFFER_REFRESH_TOKEN = "buffer_refresh_token"
    const val BUFFER_TOKEN_EXPIRY = "buffer_token_expiry"
    const val LEGACY_POSTPONE_API_KEY = "postpone_api_key"
    const val TWITTERAPIS_API_KEY = "twitterapis_api_key"
    const val GEMINI_API_KEY = "gemini_api_key"
    const val PRIMARY_PROFILE_BRIDGE_TOKEN = "primary_profile_bridge_token"
    const val PRIMARY_PROFILE_INSTALL_KEY = "primary_profile_install_key"

    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "com.tjg.twidget.credentials.v1"
    private const val PREFS = "twidget_secure_credentials"
    private const val MIGRATION_COMPLETE = "migration_complete_v1"
    private val credentialNames = setOf(
        BRIDGE_API_TOKEN,
        X_API_TOKEN,
        X_API_KEY,
        X_API_SECRET,
        X_API_BEARER,
        BUFFER_ACCESS_TOKEN,
        BUFFER_REFRESH_TOKEN,
        BUFFER_TOKEN_EXPIRY,
        LEGACY_POSTPONE_API_KEY,
        TWITTERAPIS_API_KEY,
        GEMINI_API_KEY,
        "openai_api_key",
        "chatgpt_accounts",
        PRIMARY_PROFILE_BRIDGE_TOKEN,
        PRIMARY_PROFILE_INSTALL_KEY,
    )
    private val lock = Any()

    /** Returns an empty string when a credential has not been configured. */
    fun read(context: Context, name: String): String = synchronized(lock) {
        requireCredentialName(name)
        val prefs = securePrefs(context)
        val envelope = prefs.getString(name, null) ?: return@synchronized ""
        try {
            EncryptedCredentialCodec.decrypt(envelope, name, secretKey())
        } catch (_: EncryptedCredentialCodec.MalformedEnvelopeException) {
            prefs.edit().remove(name).apply()
            ""
        } catch (_: GeneralSecurityException) {
            ""
        } catch (_: ProviderException) {
            ""
        }
    }

    /** Mutations must distinguish a missing credential from an unreadable one. */
    internal fun readForUpdate(context: Context, name: String): String = synchronized(lock) {
        requireCredentialName(name)
        val envelope = securePrefs(context).getString(name, null) ?: return@synchronized ""
        EncryptedCredentialCodec.decrypt(envelope, name, secretKey())
    }

    /** Preserve an existing capability if Keystore access fails. */
    internal fun readOrCreate(context: Context, name: String, initialValue: () -> String): String = synchronized(lock) {
        requireCredentialName(name)
        val existing = securePrefs(context).getString(name, null)
        if (existing != null) return@synchronized EncryptedCredentialCodec.decrypt(existing, name, secretKey())
        val value = initialValue()
        write(context, mapOf(name to value))
        value
    }

    internal fun containsAny(context: Context, names: Set<String>): Boolean = synchronized(lock) {
        val prefs = securePrefs(context)
        names.any(prefs::contains)
    }

    /** Atomically updates a set of credentials; blank values remove them. */
    fun write(context: Context, values: Map<String, String>) = synchronized(lock) {
        values.keys.forEach(::requireCredentialName)
        val key by lazy(::secretKey)
        val encrypted = values.mapValues { (name, value) ->
            value.trim().takeIf { it.isNotEmpty() }
                ?.let { EncryptedCredentialCodec.encrypt(it, name, key) }
        }
        val prefs = securePrefs(context)
        val previous = encrypted.keys.associateWith { prefs.getString(it, null) }
        fun editor(entries: Map<String, String?>) = prefs.edit().apply {
            entries.forEach { (name, value) -> if (value == null) remove(name) else putString(name, value) }
        }
        try {
            check(editor(encrypted).commit()) { "Unable to persist encrypted credentials" }
        } catch (failure: Exception) {
            // SharedPreferences updates its in-memory map before reporting a disk error.
            editor(previous).apply()
            throw failure
        }
    }

    fun clear(context: Context, name: String) = write(context, mapOf(name to ""))

    /**
     * Copies legacy plaintext credentials into secure storage. Plaintext is
     * removed only after every encrypted value has been durably committed.
     */
    fun migrateFrom(context: Context, legacyPrefs: SharedPreferences) = synchronized(lock) {
        val secure = securePrefs(context)
        if (secure.getBoolean(MIGRATION_COMPLETE, false)) {
            removeLegacyValues(legacyPrefs)
            return@synchronized
        }

        val key by lazy(::secretKey)
        val secureEditor = secure.edit()
        try {
            credentialNames.forEach { name ->
                val legacy = legacyPrefs.getString(name, null)?.trim()?.takeIf { it.isNotEmpty() }
                val existing = secure.getString(name, null)
                if (existing != null) {
                    try {
                        EncryptedCredentialCodec.decrypt(existing, name, key)
                    } catch (error: EncryptedCredentialCodec.MalformedEnvelopeException) {
                        secure.edit().remove(name).apply()
                        throw error
                    }
                } else if (legacy != null) {
                    secureEditor.putString(name, EncryptedCredentialCodec.encrypt(legacy, name, key))
                }
            }
        } catch (_: GeneralSecurityException) {
            return@synchronized
        } catch (_: ProviderException) {
            return@synchronized
        }
        secureEditor.putBoolean(MIGRATION_COMPLETE, true)
        if (!secureEditor.commit()) return@synchronized
        removeLegacyValues(legacyPrefs)
    }

    private fun removeLegacyValues(legacyPrefs: SharedPreferences) {
        if (credentialNames.none(legacyPrefs::contains)) return
        val editor = legacyPrefs.edit()
        credentialNames.forEach(editor::remove)
        editor.apply()
    }

    private fun securePrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    private fun requireCredentialName(name: String) {
        require(name in credentialNames) { "Unknown credential name" }
    }
}

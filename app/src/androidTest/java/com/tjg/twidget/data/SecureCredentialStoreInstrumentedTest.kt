package com.tjg.twidget.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureCredentialStoreInstrumentedTest {
    private lateinit var context: android.content.Context

    @Before
    fun setUp() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        // A dedicated preference namespace exercises first migration without touching real keys.
        context = object : android.content.ContextWrapper(app) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("credential_test_$name", mode)
        }
        context.getSharedPreferences("twidget_secure_credentials", 0).edit().clear().commit()
        context.getSharedPreferences(TwidgetStore.PREFS, 0).edit().clear().commit()
        SecureCredentialStore.write(
            context,
            mapOf(
                SecureCredentialStore.BRIDGE_API_TOKEN to "",
                SecureCredentialStore.X_API_TOKEN to "",
            ),
        )
    }

    @Test
    fun blankOrStaleEditorCannotOverwriteARecoveredCredential() {
        val name = SecureCredentialStore.GEMINI_API_KEY
        SecureCredentialStore.write(context, mapOf(name to "recovered"))
        val provider = com.tjg.twidget.brief.BriefOpenAi
        provider.select(context, "key")
        for (replacement in listOf("", "new")) {
            val result = runCatching { provider.saveKey(context, "gemini", replacement, original = "") }
            assertTrue(result.exceptionOrNull() is IllegalStateException)
            assertEquals("key", provider.method(context))
            assertEquals("recovered", SecureCredentialStore.read(context, name))
        }
        provider.saveKey(context, "gemini", "new", original = "recovered")
        assertEquals("gemini", provider.method(context))
        assertEquals("new", SecureCredentialStore.read(context, name))
    }

    @Test
    fun failedCommitRestoresThePreviousEncryptedValue() {
        val name = SecureCredentialStore.GEMINI_API_KEY
        SecureCredentialStore.write(context, mapOf(name to "original"))
        val failing = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                val prefs = super.getSharedPreferences(name, mode)
                return object : android.content.SharedPreferences by prefs {
                    override fun edit(): android.content.SharedPreferences.Editor {
                        val editor = prefs.edit()
                        return object : android.content.SharedPreferences.Editor by editor {
                            override fun commit(): Boolean {
                                editor.commit()
                                return false
                            }
                        }
                    }
                }
            }
        }
        val failure = runCatching { SecureCredentialStore.write(failing, mapOf(name to "replacement")) }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEquals("original", SecureCredentialStore.read(context, name))
    }

    @Test
    fun writeReadRoundTrip_persistsEncryptedCredential() {
        SecureCredentialStore.write(context, mapOf(SecureCredentialStore.BRIDGE_API_TOKEN to "bridge-secret"))

        assertEquals("bridge-secret", SecureCredentialStore.read(context, SecureCredentialStore.BRIDGE_API_TOKEN))
    }

    @Test
    fun clearCredential_removesStoredValue() {
        SecureCredentialStore.write(context, mapOf(SecureCredentialStore.X_API_TOKEN to "token-value"))
        SecureCredentialStore.clear(context, SecureCredentialStore.X_API_TOKEN)

        assertEquals("", SecureCredentialStore.read(context, SecureCredentialStore.X_API_TOKEN))
    }

    @Test
    fun migrateFrom_movesLegacyPlaintextIntoSecureStore() {
        val legacy = context.getSharedPreferences(TwidgetStore.PREFS, android.content.Context.MODE_PRIVATE)
        legacy.edit().putString("api_key", "legacy-bridge-token").commit()
        SecureCredentialStore.migrateFrom(context, legacy)

        assertEquals("legacy-bridge-token", SecureCredentialStore.read(context, SecureCredentialStore.BRIDGE_API_TOKEN))
        assertTrue(legacy.getString("api_key", null).isNullOrEmpty())
    }
}

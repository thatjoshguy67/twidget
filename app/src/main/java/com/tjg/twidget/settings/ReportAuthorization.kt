package com.tjg.twidget.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.TwidgetStore
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** One fresh, hardware-attested signing key per attempt. No shared client secret. */
internal object ReportAuthorization {
    // Debug reports never use production, even if the data source is switched.
    val endpoint = (if (BuildConfig.DEBUG) TwidgetStore.STAGING_BRIDGE_URL else TwidgetStore.DEFAULT_BRIDGE_URL) +
        "/problem-reports"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val URL_FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    private val token = Regex("[A-Za-z0-9_-]{43}")

    // Hash precisely what writeReport will upload, without duplicating large attachments in memory.
    fun digest(contentType: String, write: (OutputStream) -> Unit): String {
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update((contentType + "\n").toByteArray())
        val discard = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        DigestOutputStream(discard, hash).use(write)
        return Base64.encodeToString(hash.digest(), URL_FLAGS)
    }

    class Denied(val status: Int) : Exception("Report verification failed (HTTP $status)")

    fun grant(digest: String): String {
        check(BuildConfig.APPLICATION_ID == if (BuildConfig.DEBUG) "com.tjg.twidget.debug" else "com.tjg.twidget")
        val challenge = post("$endpoint/challenge", JSONObject(), "challenge")
        val proof = sign(challenge, digest)
        return post("$endpoint/authorize", proof, "grant")
    }

    private fun post(url: String, body: JSONObject, field: String): String {
        val connection = HttpTransport.openConnection(url, "POST", mapOf("Content-Type" to "application/json"),
            readTimeoutMs = 15_000)
        try {
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            val bytes = body.toString().toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            if (connection.responseCode != 200) throw Denied(connection.responseCode)
            val json = connection.inputStream.use { HttpTransport.readUtf8(it, 1024) }
            return JSONObject(json).getString(field).also { require(token.matches(it)) }
        } finally {
            connection.disconnect()
        }
    }

    // This identity is scoped to feedback and resets on uninstall. It never appears in an issue.
    @Synchronized
    private fun installationKey(store: KeyStore): String {
        val alias = "twidget.feedback.installation"
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
        }
        return alias
    }

    private fun signature(key: PrivateKey, data: ByteArray): String =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(data)
            Base64.encodeToString(sign(), Base64.NO_WRAP)
        }

    private fun sign(challenge: String, digest: String): JSONObject {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val alias = "twidget.report." + UUID.randomUUID()
        try {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
            generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setAttestationChallenge(Base64.decode(challenge, URL_FLAGS))
                .build())
            val pair = generator.generateKeyPair()
            val chain = JSONArray()
            for (cert in store.getCertificateChain(alias)) {
                chain.put(Base64.encodeToString(cert.encoded, Base64.NO_WRAP))
            }
            val installation = installationKey(store)
            val publicKey = Base64.encodeToString(store.getCertificate(installation).publicKey.encoded, Base64.NO_WRAP)
            val data = "twidget-report-v2\n$challenge\n$digest\n$publicKey".toByteArray()
            return JSONObject().put("challenge", challenge).put("digest", digest).put("chain", chain)
                .put("signature", signature(pair.private, data))
                .put("installation", publicKey)
                .put("installationSignature", signature(store.getKey(installation, null) as PrivateKey, data))
        } finally {
            store.deleteEntry(alias)
        }
    }
}

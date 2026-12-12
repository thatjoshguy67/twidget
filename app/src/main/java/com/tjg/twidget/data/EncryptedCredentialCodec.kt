package com.tjg.twidget.data

import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versioned AES-GCM envelope used by [SecureCredentialStore]. */
internal object EncryptedCredentialCodec {
    private const val VERSION = "v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    fun encrypt(value: String, credentialName: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(credentialName.toByteArray(StandardCharsets.UTF_8))
        val ciphertext = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return listOf(
            VERSION,
            encoder.encodeToString(cipher.iv),
            encoder.encodeToString(ciphertext),
        ).joinToString(":")
    }

    fun decrypt(envelope: String, credentialName: String, key: SecretKey): String {
        val parts = envelope.split(':', limit = 3)
        if (parts.size != 3 || parts[0] != VERSION) throw MalformedEnvelopeException()
        val (iv, ciphertext) = try {
            val decoder = Base64.getUrlDecoder()
            decoder.decode(parts[1]) to decoder.decode(parts[2])
        } catch (_: IllegalArgumentException) {
            throw MalformedEnvelopeException()
        }
        if (iv.size != 12 || ciphertext.size < TAG_BITS / 8) throw MalformedEnvelopeException()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(credentialName.toByteArray(StandardCharsets.UTF_8))
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    class MalformedEnvelopeException : GeneralSecurityException("Invalid encrypted credential format")
}

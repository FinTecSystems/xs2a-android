package com.fintecsystems.xs2awizard.networking.encryption

import com.fintecsystems.xs2awizard.telemetry.Telemetry
import com.fintecsystems.xs2awizard.telemetry.XS2AEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

class EncryptorTest {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply {
        initialize(2048)
    }.generateKeyPair()

    private fun createTestEncryptor(): Encryptor {
        val publicKey = keyPair.public as RSAPublicKey

        return Encryptor(publicKey.modulus.toString(16), publicKey.publicExponent.toString(16))
    }

    /** Parts of a "v2" message, split the way `Encryption::decryptAesGcm()` does. */
    private class Parts(message: String) {
        val versionAndKey = message.substringBefore(":::")
        val version = versionAndKey.take(2)
        val hexKey = versionAndKey.drop(2)
        val payload = message.substringAfter(":::")
        val iv = payload.take(16)
        val ciphertextAndTag = payload.drop(16)
    }

    /** Counterpart of `Encryption::decryptAesGcm()`. */
    private fun decrypt(message: String): String {
        val parts = Parts(message)

        val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                keyPair.private,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
            )
        }
        val encryptedKey = parts.hexKey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val base64UrlKey = String(rsaCipher.doFinal(encryptedKey), Charsets.UTF_8)
        val key = Base64.getUrlDecoder().decode(base64UrlKey)

        val aesCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, Base64.getDecoder().decode(parts.iv))
            )
        }

        return String(aesCipher.doFinal(Base64.getDecoder().decode(parts.ciphertextAndTag)), Charsets.UTF_8)
    }

    @Test
    fun `encodeMessage output starts with v2 and contains the triple-colon separator`() {
        val result = createTestEncryptor().encodeMessage("hello")

        assertTrue(result.startsWith("v2"))
        assertEquals(1, result.split(":::").size - 1)
    }

    @Test
    fun `encodeMessage never produces the legacy format`() {
        val result = createTestEncryptor().encodeMessage("hello")

        assertTrue(!result.replace(":::", "").contains("::"))
    }

    @Test
    fun `encodeMessage left part after the version is a hex string`() {
        val parts = Parts(createTestEncryptor().encodeMessage("hello"))

        // 2048 bit modulus -> 256 bytes
        assertEquals(512, parts.hexKey.length)
        assertTrue(parts.hexKey.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
    }

    @Test
    fun `encodeMessage IV part is 16 characters of base64`() {
        val parts = Parts(createTestEncryptor().encodeMessage("hello"))

        assertEquals(16, parts.iv.length)
        assertEquals(12, Base64.getDecoder().decode(parts.iv).size)
    }

    @Test
    fun `encodeMessage appends the 16 byte tag to the ciphertext`() {
        val message = "hello"
        val parts = Parts(createTestEncryptor().encodeMessage(message))

        assertEquals(
            message.length + 16,
            Base64.getDecoder().decode(parts.ciphertextAndTag).size
        )
    }

    @Test
    fun `encodeMessage wraps the key as base64url without padding`() {
        val encryptor = createTestEncryptor()
        val parts = Parts(encryptor.encodeMessage("hello"))

        val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                keyPair.private,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
            )
        }
        val wrappedKey = String(
            rsaCipher.doFinal(parts.hexKey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()),
            Charsets.UTF_8
        )

        // 32 bytes -> 43 base64 characters without padding
        assertEquals(43, wrappedKey.length)
        assertTrue(wrappedKey.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' })
        assertEquals(32, Base64.getUrlDecoder().decode(wrappedKey).size)
    }

    @Test
    fun `encodeMessage round-trips`() {
        val encryptor = createTestEncryptor()

        listOf("hello", "", "äöü €😀", "a".repeat(10_000)).forEach {
            assertEquals(it, decrypt(encryptor.encodeMessage(it)))
        }
    }

    @Test
    fun `encodeMessage produces different output on repeated calls`() {
        val encryptor = createTestEncryptor()

        assertNotEquals(encryptor.encodeMessage("same input"), encryptor.encodeMessage("same input"))
    }

    @Test
    fun `encodeMessage preserves the double-encoding of telemetry messages`() {
        val message = Telemetry.buildMessage(
            XS2AEvent.generic("hello"),
            "session-key",
            1234L
        )

        val decrypted = decrypt(createTestEncryptor().encodeMessage(message))

        assertEquals(message, decrypted)
        // One level is unwrapped by the server while decrypting, the rest by `eventLog`.
        val unwrapped = Json.parseToJsonElement(decrypted)
        assertTrue(unwrapped is JsonPrimitive && unwrapped.isString)
        assertTrue(Json.parseToJsonElement((unwrapped as JsonPrimitive).content) is JsonObject)
    }
}

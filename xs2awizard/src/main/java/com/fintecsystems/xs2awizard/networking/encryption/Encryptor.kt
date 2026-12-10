package com.fintecsystems.xs2awizard.networking.encryption

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Helper class for hybrid encryption using RSA-OAEP and AES-GCM.
 *
 * Produces the "v2" format of the js-api, see `Encryption::decryptAesGcm()` in xs2a-com:
 * `"v2" + hex(rsaOutput) + ":::" + base64(iv) + base64(ciphertext + tag)`.
 */
internal class Encryptor(
    private val publicKey: PublicKey
) {
    private val secureRandom = SecureRandom()
    private val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
    private val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")

    constructor(modulus: String, exponent: String) : this(constructKey(modulus, exponent))

    // Synchronized, because the shared Cipher instances are not thread-safe and telemetry events
    // may be encoded while a regular request is being encoded.
    @Synchronized
    fun encodeMessage(message: String): String {
        val key = ByteArray(KEY_BYTES).also(secureRandom::nextBytes)
        val iv = ByteArray(IV_BYTES).also(secureRandom::nextBytes)

        // The JCE appends the authentication tag to the ciphertext, like the WebCrypto API does.
        val encryptedMessage = aesCipher.let {
            it.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            it.doFinal(message.toByteArray(Charsets.UTF_8))
        }

        // The server expects the base64url representation of the key (as text) to be wrapped.
        val wrappedKey = Base64Encoder.encodeUrlSafeNoPadding(key).toByteArray(Charsets.UTF_8)

        // The MGF1 digest has to be set explicitly, the Android provider defaults it to SHA-1.
        val encryptedKey = rsaCipher.let {
            it.init(Cipher.ENCRYPT_MODE, publicKey, OAEP_PARAMETERS)
            it.doFinal(wrappedKey)
        }.joinToString(separator = "", transform = { String.format("%02x", it) })

        return "$VERSION_PREFIX$encryptedKey$SEPARATOR${Base64Encoder.encode(iv)}${Base64Encoder.encode(encryptedMessage)}"
    }

    companion object {
        private const val VERSION_PREFIX = "v2"
        private const val SEPARATOR = ":::"
        private const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        private val OAEP_PARAMETERS = OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA256,
            PSource.PSpecified.DEFAULT
        )

        private fun constructKey(modulus: String, exponent: String): PublicKey {
            val keySpec = RSAPublicKeySpec(BigInteger(modulus, 16), BigInteger(exponent, 16))
            return KeyFactory.getInstance("RSA").generatePublic(keySpec)
        }
    }
}

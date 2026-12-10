package com.fintecsystems.xs2awizard.networking.encryption

/**
 * Minimal Base64 encoder.
 *
 * `java.util.Base64` requires API 26 (minSdk is 21) and `android.util.Base64` is not available in
 * plain JVM unit tests, so the few lines needed for encoding live here.
 */
internal object Base64Encoder {
    private const val STANDARD_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL_SAFE_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** Standard alphabet (RFC 4648 §4) with padding. */
    fun encode(bytes: ByteArray): String = encode(bytes, STANDARD_ALPHABET, pad = true)

    /** URL-safe alphabet (RFC 4648 §5) without padding. */
    fun encodeUrlSafeNoPadding(bytes: ByteArray): String =
        encode(bytes, URL_SAFE_ALPHABET, pad = false)

    private fun encode(bytes: ByteArray, alphabet: String, pad: Boolean): String {
        val result = StringBuilder((bytes.size + 2) / 3 * 4)

        var i = 0
        while (i < bytes.size) {
            val remaining = bytes.size - i
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (remaining > 1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (remaining > 2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2

            result.append(alphabet[(triple shr 18) and 0x3F])
            result.append(alphabet[(triple shr 12) and 0x3F])
            if (remaining > 1) result.append(alphabet[(triple shr 6) and 0x3F]) else if (pad) result.append('=')
            if (remaining > 2) result.append(alphabet[triple and 0x3F]) else if (pad) result.append('=')

            i += 3
        }

        return result.toString()
    }
}

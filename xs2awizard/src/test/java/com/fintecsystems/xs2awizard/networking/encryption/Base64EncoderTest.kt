package com.fintecsystems.xs2awizard.networking.encryption

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64
import kotlin.random.Random

class Base64EncoderTest {
    @Test
    fun `encode matches the standard encoder for all remainders`() {
        (0..64).forEach {
            val bytes = Random.nextBytes(it)

            assertEquals(Base64.getEncoder().encodeToString(bytes), Base64Encoder.encode(bytes))
        }
    }

    @Test
    fun `encodeUrlSafeNoPadding matches the url encoder without padding`() {
        (0..64).forEach {
            val bytes = Random.nextBytes(it)

            assertEquals(
                Base64.getUrlEncoder().withoutPadding().encodeToString(bytes),
                Base64Encoder.encodeUrlSafeNoPadding(bytes)
            )
        }
    }

    @Test
    fun `url safe alphabet is used`() {
        val bytes = byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xFE.toByte())

        assertEquals("+//+", Base64Encoder.encode(bytes))
        assertEquals("-__-", Base64Encoder.encodeUrlSafeNoPadding(bytes))
    }
}

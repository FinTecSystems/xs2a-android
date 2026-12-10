package com.fintecsystems.xs2awizard.networking

import com.fintecsystems.xs2awizard.telemetry.Telemetry
import com.fintecsystems.xs2awizard.telemetry.XS2AEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NetworkingServiceTest {
    @Test
    fun `addRandom adds __xs2a_random to jsonp bodies and keeps the other fields`() {
        val result = Json.parseToJsonElement(
            NetworkingService.addRandom("""{"action":"submit","fields":{"a":"b"}}""", 512)
        ).jsonObject

        assertEquals(512, result["__xs2a_random"]!!.jsonPrimitive.int)
        assertEquals("submit", result["action"]!!.jsonPrimitive.content)
        assertEquals("b", result["fields"]!!.jsonObject["a"]!!.jsonPrimitive.content)
    }

    @Test
    fun `addRandom overrides an existing value`() {
        val result = Json.parseToJsonElement(NetworkingService.addRandom("""{"__xs2a_random":1}""", 999))

        assertEquals(999, (result as JsonObject)["__xs2a_random"]!!.jsonPrimitive.int)
    }

    @Test
    fun `telemetry events do not contain __xs2a_random`() {
        val message = Telemetry.buildMessage(XS2AEvent.generic("hello"), "session-key", 1234L)

        assertFalse(message.contains("__xs2a_random"))
    }
}

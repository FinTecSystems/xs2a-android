package com.fintecsystems.xs2awizard.telemetry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryTest {
    /**
     * Mirrors `LogWizardClientEvent::EVENTS` of the backend, which identifies events by their index.
     */
    private val backendEvents = listOf(
        "GENERIC",
        "INIT",
        "INPUT_FOCUS",
        "INPUT_GIVEN",
        "SUBMIT_CLICKED",
        "BACK_CLICKED",
        "ABORT_CLICKED",
        "RESTART_CLICKED",
        "REDIRECT_CLICKED",
        "TAB_CLICKED",
        "RENDER",
        "CALLBACK_EXEC",
        "LINK_CLICKED",
        "AUTOSUBMIT_LINK_CLICKED",
        "INFO_SHOWN",
        "WARNING_SHOWN",
        "ERROR_SHOWN",
        "ALERT_SHOWN",
        "CLOSE_ALERT_CLICKED",
        "VISIBILITY_CHANGED",
        "CONNECTION_RESET",
        "PAGEHIDE",
        "BEFOREUNLOAD",
        "AUTOCOMPLETE_RESULT_CLICKED",
        "OPENING_REDIRECT_TAB_FAILED",
        "REDIRECTING_IN_SAME_TAB",
        "REDIRECT_TAB_OPENED",
        "REDIRECT_TAB_CLOSED",
        "REDIRECT_DONE_RECEIVED",
        "REDIRECT_FAIL_RECEIVED",
        "ERROR",
    )

    /**
     * Reverses the encoding the backend applies: unwrap the string literal, then parse the object.
     */
    private fun decode(message: String): JsonObject {
        val inner = Json.parseToJsonElement(message).jsonPrimitive
        assertTrue("message must be a JSON string literal", inner.isString)

        return Json.parseToJsonElement(inner.content).jsonObject
    }

    @Test
    fun `event ids match the backend event list`() {
        assertEquals(backendEvents, XS2AEventType.entries.map { it.name })

        backendEvents.forEachIndexed { index, name ->
            assertEquals(name, index, XS2AEventType.valueOf(name).id)
        }
    }

    @Test
    fun `message is double encoded like the js-api`() {
        val message = Telemetry.buildMessage(XS2AEvent.submitClicked(), "session_1", 1700000000000)

        // First level is a JSON string, second level the event object.
        val event = decode(message)

        assertEquals(XS2AEventType.SUBMIT_CLICKED.id, event["evt"]!!.jsonPrimitive.int)
        assertEquals(1700000000000, event["ts"]!!.jsonPrimitive.long)
        assertEquals("session_1", event["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `event without payload sends empty array`() {
        val event = decode(Telemetry.buildMessage(XS2AEvent.backClicked(), "k", 1))

        assertEquals(JsonArray(emptyList()), event["pl"])
    }

    @Test
    fun `generic event carries the message as payload`() {
        val event = decode(Telemetry.buildMessage(XS2AEvent.generic("hello \"world\""), "k", 1))

        assertEquals(XS2AEventType.GENERIC.id, event["evt"]!!.jsonPrimitive.int)
        assertEquals("hello \"world\"", event["pl"]!!.jsonPrimitive.content)
    }

    @Test
    fun `callback exec carries name and parameter count`() {
        val event = decode(Telemetry.buildMessage(XS2AEvent.callbackExec("finish", 1), "k", 1))

        val payload = event["pl"]!!.jsonArray
        assertEquals("finish", payload[0].jsonPrimitive.content)
        assertEquals(1, payload[1].jsonPrimitive.int)
    }

    @Test
    fun `init wraps its payload in an array`() {
        val init = XS2AEvent.init(buildJsonObject { put("client", JsonPrimitive("android_sdk")) })
        val event = decode(Telemetry.buildMessage(init, "k", 1))

        assertEquals(
            "android_sdk",
            event["pl"]!!.jsonArray[0].jsonObject["client"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun `visibility change carries a boolean`() {
        val event = decode(Telemetry.buildMessage(XS2AEvent.visibilityChanged(false), "k", 1))

        assertEquals(false, event["pl"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `log sends the built message with the current time`() {
        val sent = mutableListOf<String>()
        val telemetry = Telemetry("session", { sent.add(it) }, { 42 })

        telemetry.log(XS2AEvent.restartClicked())

        assertEquals(1, sent.size)
        assertEquals(42, decode(sent.single())["ts"]!!.jsonPrimitive.long)
    }

    @Test
    fun `log never throws when sending fails`() {
        val telemetry = Telemetry("session", { error("boom") })

        telemetry.log(XS2AEvent.pagehide())
    }

    @Test
    fun `iso timestamp matches Date toISOString`() {
        assertEquals("2023-11-14T22:13:20.000Z", Telemetry.isoTimestamp(1700000000000))
        assertEquals("1970-01-01T00:00:00.123Z", Telemetry.isoTimestamp(123))
    }
}

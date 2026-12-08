package com.fintecsystems.xs2awizard.telemetry

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class InputTrackerTest {
    private val events = mutableListOf<XS2AEvent>()
    private val tracker = InputTracker("LOGIN", { events.add(it) })

    private fun types() = events.map { it.type }

    @Test
    fun `focus is reported every time`() {
        tracker.focused()
        tracker.focused()

        assertEquals(listOf(XS2AEventType.INPUT_FOCUS, XS2AEventType.INPUT_FOCUS), types())
        assertEquals(JsonPrimitive("LOGIN"), events.first().payload)
    }

    @Test
    fun `given is reported only once when requested`() {
        tracker.given(onlyOnce = true)
        tracker.given(onlyOnce = true)
        tracker.given(onlyOnce = true)

        assertEquals(listOf(XS2AEventType.INPUT_GIVEN), types())
    }

    @Test
    fun `given is reported on every change by default`() {
        tracker.given()
        tracker.given()

        assertEquals(listOf(XS2AEventType.INPUT_GIVEN, XS2AEventType.INPUT_GIVEN), types())
    }

    @Test
    fun `a new tracker reports again like a re-rendered element`() {
        tracker.given(onlyOnce = true)
        InputTracker("LOGIN", { events.add(it) }).given(onlyOnce = true)

        assertEquals(2, events.size)
    }
}

package com.fintecsystems.xs2awizard.telemetry

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Reports interactions with a single input form line to the telemetry.
 *
 * Counterpart of the `INPUT_FOCUS` / `INPUT_GIVEN` events of the form elements of the js-api.
 * An instance lives as long as its form line, so the "once" semantics of the js-api apply per
 * rendered element.
 *
 * @param name name of the input, as sent by the backend.
 * @param track receiver of the events.
 */
internal class InputTracker(
    private val name: String,
    private val track: (XS2AEvent) -> Unit,
) {
    private var givenReported = false

    /**
     * The input gained focus. Reported on every focus, like the `focus` event of the js-api.
     */
    fun focused() = track(XS2AEvent.inputFocus(name))

    /**
     * The user changed the value of the input.
     *
     * @param onlyOnce text-like inputs only report the first change (the js-api registers
     *                 `{ once: true }`), select-like inputs report every change.
     */
    fun given(onlyOnce: Boolean = false) {
        if (onlyOnce) {
            if (givenReported) return
            givenReported = true
        }

        track(XS2AEvent.inputGiven(name))
    }
}

/**
 * [InputTracker] of the form line that is currently being composed.
 * Null outside of value form lines.
 */
internal val LocalInputTracker = staticCompositionLocalOf<InputTracker?> { null }

/**
 * Receiver for telemetry events of the current wizard. Does nothing by default, e.g. in previews and tests.
 */
internal val LocalEventTracker = staticCompositionLocalOf<(XS2AEvent) -> Unit> { {} }

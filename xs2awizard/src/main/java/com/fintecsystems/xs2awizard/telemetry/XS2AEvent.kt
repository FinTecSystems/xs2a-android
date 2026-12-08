package com.fintecsystems.xs2awizard.telemetry

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * All event types understood by the XS2A backend (see `LogWizardClientEvent::EVENTS`).
 *
 * The backend identifies events by their position in this list, so the **order must never change**.
 * New events may only be appended. The list mirrors `lib/events.ts` of the js-api.
 */
internal enum class XS2AEventType {
    GENERIC,
    INIT,
    INPUT_FOCUS,
    INPUT_GIVEN,
    SUBMIT_CLICKED,
    BACK_CLICKED,
    ABORT_CLICKED,
    RESTART_CLICKED,
    REDIRECT_CLICKED,
    TAB_CLICKED,
    RENDER,
    CALLBACK_EXEC,
    LINK_CLICKED,
    AUTOSUBMIT_LINK_CLICKED,
    INFO_SHOWN,
    WARNING_SHOWN,
    ERROR_SHOWN,
    ALERT_SHOWN,
    CLOSE_ALERT_CLICKED,
    VISIBILITY_CHANGED,
    CONNECTION_RESET,
    PAGEHIDE,
    BEFOREUNLOAD,
    AUTOCOMPLETE_RESULT_CLICKED,
    OPENING_REDIRECT_TAB_FAILED,
    REDIRECTING_IN_SAME_TAB,
    REDIRECT_TAB_OPENED,
    REDIRECT_TAB_CLOSED,
    REDIRECT_DONE_RECEIVED,
    REDIRECT_FAIL_RECEIVED,
    ERROR;

    /**
     * Integer representation of this event, as expected by the backend.
     */
    val id: Int
        get() = ordinal
}

/**
 * A single telemetry event.
 *
 * Mirrors `eventObject(eventInt, payload)` of the js-api: [payload] defaults to an empty array.
 */
internal class XS2AEvent private constructor(
    val type: XS2AEventType,
    val payload: JsonElement = JsonArray(emptyList()),
) {
    override fun toString() = "XS2AEvent(${type.name}, $payload)"

    companion object {
        fun generic(message: String) = XS2AEvent(XS2AEventType.GENERIC, JsonPrimitive(message))

        fun init(payload: JsonObject) = XS2AEvent(XS2AEventType.INIT, JsonArray(listOf(payload)))

        fun inputFocus(inputName: String) =
            XS2AEvent(XS2AEventType.INPUT_FOCUS, JsonPrimitive(inputName))

        fun inputGiven(inputName: String) =
            XS2AEvent(XS2AEventType.INPUT_GIVEN, JsonPrimitive(inputName))

        fun submitClicked() = XS2AEvent(XS2AEventType.SUBMIT_CLICKED)

        fun backClicked() = XS2AEvent(XS2AEventType.BACK_CLICKED)

        fun abortClicked() = XS2AEvent(XS2AEventType.ABORT_CLICKED)

        fun restartClicked() = XS2AEvent(XS2AEventType.RESTART_CLICKED)

        fun redirectClicked() = XS2AEvent(XS2AEventType.REDIRECT_CLICKED)

        fun tabClicked(tabName: String) =
            XS2AEvent(XS2AEventType.TAB_CLICKED, JsonPrimitive(tabName))

        fun render(stateName: String) = XS2AEvent(XS2AEventType.RENDER, JsonPrimitive(stateName))

        fun callbackExec(callbackName: String, parameterCount: Int) = XS2AEvent(
            XS2AEventType.CALLBACK_EXEC,
            JsonArray(listOf(JsonPrimitive(callbackName), JsonPrimitive(parameterCount)))
        )

        fun linkClicked(linkUrl: String) =
            XS2AEvent(XS2AEventType.LINK_CLICKED, JsonPrimitive(linkUrl))

        fun autosubmitLinkClicked(payload: JsonObject) =
            XS2AEvent(XS2AEventType.AUTOSUBMIT_LINK_CLICKED, payload)

        fun infoShown() = XS2AEvent(XS2AEventType.INFO_SHOWN)

        fun warningShown() = XS2AEvent(XS2AEventType.WARNING_SHOWN)

        fun errorShown() = XS2AEvent(XS2AEventType.ERROR_SHOWN)

        fun alertShown(type: String) = XS2AEvent(XS2AEventType.ALERT_SHOWN, JsonPrimitive(type))

        fun closeAlertClicked() = XS2AEvent(XS2AEventType.CLOSE_ALERT_CLICKED)

        fun visibilityChanged(visible: Boolean) =
            XS2AEvent(XS2AEventType.VISIBILITY_CHANGED, JsonPrimitive(visible))

        fun connectionReset(wentOfflineTimestamp: String) =
            XS2AEvent(XS2AEventType.CONNECTION_RESET, JsonPrimitive(wentOfflineTimestamp))

        fun pagehide() = XS2AEvent(XS2AEventType.PAGEHIDE)

        fun beforeunload() = XS2AEvent(XS2AEventType.BEFOREUNLOAD)

        fun autocompleteResultClicked(resultValue: String) =
            XS2AEvent(XS2AEventType.AUTOCOMPLETE_RESULT_CLICKED, JsonPrimitive(resultValue))

        fun openingRedirectTabFailed() = XS2AEvent(XS2AEventType.OPENING_REDIRECT_TAB_FAILED)

        fun redirectingInSameTab() = XS2AEvent(XS2AEventType.REDIRECTING_IN_SAME_TAB)

        fun redirectTabOpened() = XS2AEvent(XS2AEventType.REDIRECT_TAB_OPENED)

        fun redirectTabClosed() = XS2AEvent(XS2AEventType.REDIRECT_TAB_CLOSED)

        fun redirectDoneReceived() = XS2AEvent(XS2AEventType.REDIRECT_DONE_RECEIVED)

        fun redirectFailReceived() = XS2AEvent(XS2AEventType.REDIRECT_FAIL_RECEIVED)

        fun error(message: String) = XS2AEvent(XS2AEventType.ERROR, JsonPrimitive(message))
    }
}

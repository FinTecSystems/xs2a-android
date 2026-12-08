package com.fintecsystems.xs2awizard.telemetry

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Sends telemetry events of a single wizard session to the XS2A backend.
 *
 * This is the counterpart of `Net.log` of the js-api. Telemetry is strictly best effort:
 * it never throws and never influences the wizard flow.
 *
 * @param sessionKey wizard session key, sent as `id` with every event.
 * @param send transport function, receives the plaintext message built by [buildMessage].
 * @param now time source in milliseconds since epoch.
 */
internal class Telemetry(
    private val sessionKey: String,
    private val send: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Logs the [event]. Failures are swallowed on purpose.
     */
    fun log(event: XS2AEvent) {
        try {
            send(buildMessage(event, sessionKey, now()))
        } catch (_: Exception) {
            /* no-op: telemetry must never break the wizard. */
        }
    }

    companion object {
        /**
         * Builds the plaintext message for an event.
         *
         * The event object (`evt`, `pl`, `ts`, `id`) is serialized to a JSON string, which is then
         * serialized *again* into a JSON string literal. This double encoding is intentional and
         * identical to the js-api (`_encrypt(JSON.stringify(object))`): the backend unwraps one
         * level while decrypting and `json_decode`s the remaining string in `eventLog`.
         */
        fun buildMessage(event: XS2AEvent, sessionKey: String, timestampMillis: Long): String {
            val eventObject = buildJsonObject {
                put("evt", event.type.id)
                put("pl", event.payload)
                put("ts", timestampMillis)
                put("id", sessionKey)
            }

            return JsonPrimitive(eventObject.toString()).toString()
        }

        /**
         * ISO-8601 UTC timestamp, equivalent to `new Date().toISOString()`.
         * Does not use `java.time`, because the minSdk is below 26.
         */
        fun isoTimestamp(timestampMillis: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(timestampMillis))
    }
}

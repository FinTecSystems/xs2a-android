package com.fintecsystems.xs2awizard.networking

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.android.volley.DefaultRetryPolicy
import com.android.volley.Request
import com.android.volley.VolleyError
import com.android.volley.toolbox.StringRequest
import com.android.volley.toolbox.Volley
import com.fintecsystems.xs2awizard.R
import com.fintecsystems.xs2awizard.networking.encryption.Encryptor
import com.fintecsystems.xs2awizard.networking.utils.registerNetworkCallback
import com.fintecsystems.xs2awizard.networking.utils.unregisterNetworkCallback
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Singleton for everything network related.
 */
internal class NetworkingService(
    private val context: Context,
    private val sessionKey: String,
    private val backendURL: String
) : ConnectivityManager.NetworkCallback() {
    private val requestQueue = Volley.newRequestQueue(context)
    private val encryptor = Encryptor(
        context.getString(R.string.networking_public_key_modulus),
        context.getString(R.string.networking_public_key_exponent)
    )

    /**
     * URL of the telemetry endpoint. Sits next to the `jsonp` endpoint of the backend.
     */
    private val eventURL = backendURL.substringBeforeLast('/', "").let {
        if (it.isEmpty()) "event" else "$it/event"
    }

    @Volatile
    private var isConnected = false

    // Accessed by the main thread and the network callback thread.
    private val offlineRequests = CopyOnWriteArrayList<Request<*>>()

    init {
        context.registerNetworkCallback(this)
    }

    fun finalize() {
        context.unregisterNetworkCallback(this)
    }

    fun encodeAndSendMessage(
        message: String,
        onSuccess: (String) -> Unit,
        onError: (VolleyError) -> Unit,
    ) {
        val request = UrlEncodedRequest(Request.Method.POST,
            backendURL,
            constructBody(message),
            { onSuccess(it) },
            { onError(it) }
        )

        request.retryPolicy = DefaultRetryPolicy(
            180 * 1000, // 180s timeout
            Int.MAX_VALUE,
            DefaultRetryPolicy.DEFAULT_BACKOFF_MULT,
        )

        if (isConnected) {
            requestQueue.add(request)
        } else {
            offlineRequests.add(request)
        }
    }

    /**
     * Sends a telemetry event to the `event` endpoint of the backend.
     *
     * Equivalent of the image beacon `event?msg=<encrypted>` of the js-api.
     * Fire and forget: the response (a 1x1 gif) and any errors are ignored and the request is
     * never retried. While offline, events are queued with the other requests (up to
     * [MAX_QUEUED_EVENTS]) and sent once the connection is back.
     *
     * @param message plaintext message, see [com.fintecsystems.xs2awizard.telemetry.Telemetry.buildMessage].
     */
    fun sendEvent(message: String) {
        val encodedMessage = URLEncoder.encode(encryptor.encodeMessage(message), "UTF-8")

        val request = StringRequest(
            Request.Method.GET,
            "$eventURL?msg=$encodedMessage",
            { /* no-op */ },
            { /* no-op */ }
        ).apply {
            setShouldCache(false)
            retryPolicy = DefaultRetryPolicy(EVENT_TIMEOUT_MS, 0, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT)
        }

        if (isConnected) {
            requestQueue.add(request)
        } else if (offlineRequests.size < MAX_QUEUED_EVENTS) {
            offlineRequests.add(request)
        }
    }

    override fun onAvailable(network: Network) {
        isConnected = true

        offlineRequests.forEach { requestQueue.add(it) }
        offlineRequests.clear()
    }

    override fun onLost(network: Network) {
        isConnected = false
    }

    private fun constructBody(message: String) = mapOf(
        Pair(
            "data",
            encryptor.encodeMessage(message)
        ),
        Pair("key", sessionKey),
    )

    private companion object {
        const val EVENT_TIMEOUT_MS = 10 * 1000
        const val MAX_QUEUED_EVENTS = 100
    }
}

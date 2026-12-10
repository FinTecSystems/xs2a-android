package com.fintecsystems.xs2awizard.components

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.ui.text.LinkAnnotation
import androidx.core.net.toUri
import androidx.core.util.Consumer
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.fintecsystems.xs2awizard.BuildConfig
import com.fintecsystems.xs2awizard.R
import com.fintecsystems.xs2awizard.components.networking.ConnectionState
import com.fintecsystems.xs2awizard.form.CheckBoxLineData
import com.fintecsystems.xs2awizard.form.CredentialFormLineData
import com.fintecsystems.xs2awizard.form.FormLineData
import com.fintecsystems.xs2awizard.form.FormResponse
import com.fintecsystems.xs2awizard.form.ParagraphLineData
import com.fintecsystems.xs2awizard.helper.Crypto
import com.fintecsystems.xs2awizard.helper.JSONFormatter
import com.fintecsystems.xs2awizard.helper.MarkupParser
import com.fintecsystems.xs2awizard.helper.Utils
import com.fintecsystems.xs2awizard.helper.buildFormJsonBody
import com.fintecsystems.xs2awizard.helper.filterFormLines
import com.fintecsystems.xs2awizard.helper.isBackButtonPresent
import com.fintecsystems.xs2awizard.networking.NetworkingService
import com.fintecsystems.xs2awizard.networking.utils.registerNetworkCallback
import com.fintecsystems.xs2awizard.networking.utils.unregisterNetworkCallback
import com.fintecsystems.xs2awizard.telemetry.Telemetry
import com.fintecsystems.xs2awizard.telemetry.XS2AEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Holds data of the Wizard-Instance and performs all Business-Logic.
 */
class XS2AWizardViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {
    var callbackListener: XS2AWizardCallbackListener? = null

    private var networkingService: NetworkingService? = null

    /**
     * Wizard language. If null the device language will be used.
     */
    private var language: XS2AWizardLanguage? = null

    /**
     * If enabled, the form will add an vertical scroll component.
     * Disable this if the wizard is wrapped inside another scrollable view to avoid crashes.
     */
    internal var enableScroll: Boolean = true

    /**
     * If enabled, the back button of the form will be rendered.
     * Only disable this if you need to implement your own back button logic.
     * See [XS2AWizardViewModel.goBack] and [XS2AWizardViewModel.backButtonIsPresent] for your own implementation.
     */
    internal var enableBackButton: Boolean = true

    /**
     * If enabled, all network request will be automatically retried if the device is offline.
     * Otherwise the requests will be directly aborted and the loading indicator hides.
     */
    private var enableAutomaticRetry: Boolean = true

    /**
     * Used for App2App redirection.
     * URL of Host-App to return to.
     */
    private var redirectDeepLink: String? = null

    private val _form = MutableLiveData<List<FormLineData>?>()
    internal val form: LiveData<List<FormLineData>?>
        get() = _form

    private val _loadingIndicatorLock = MutableLiveData(false)
    internal val loadingIndicatorLock: LiveData<Boolean>
        get() = _loadingIndicatorLock

    private val _currentWebViewUrl = MutableLiveData<String?>(null)
    internal val currentWebViewUrl: LiveData<String?>
        get() = _currentWebViewUrl

    private val _connectionState = MutableLiveData(ConnectionState.UNKNOWN)
    internal val connectionState: LiveData<ConnectionState>
        get() = _connectionState

    /**
     * Sends telemetry events of the current session. Only set while the wizard is running.
     */
    private var telemetry: Telemetry? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Timestamp of the moment the device went offline, null while online.
     */
    @Volatile
    private var wentOfflineTimestamp: String? = null

    /**
     * Current state of the session, used for telemetry. Equals the callback or step of the last response.
     */
    private var telemetryState = ""

    /**
     * True if the host went to the background, so we only report returning to the foreground.
     */
    private var wasHidden = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _connectionState.postValue(ConnectionState.CONNECTED)

            wentOfflineTimestamp?.let { timestamp ->
                wentOfflineTimestamp = null
                mainHandler.post { telemetry?.log(XS2AEvent.connectionReset(timestamp)) }
            }
        }

        override fun onLost(network: Network) {
            _connectionState.postValue(ConnectionState.DISCONNECTED)

            wentOfflineTimestamp = Telemetry.isoTimestamp(System.currentTimeMillis())
        }
    }

    /**
     * Reports the visibility of the host to the telemetry.
     * Counterpart of the `visibilitychange` listener of the js-api.
     */
    private val visibilityObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> {
                wasHidden = true
                telemetry?.log(XS2AEvent.visibilityChanged(false))
            }

            Lifecycle.Event.ON_START -> if (wasHidden) {
                wasHidden = false
                telemetry?.log(XS2AEvent.visibilityChanged(true))
            }

            else -> Unit
        }
    }

    private val context: Context
        get() = getApplication<Application>().applicationContext

    private var currentStep: XS2AWizardStep? = null

    /**
     * Bank-Transport of this session.
     */
    private var provider: String? = null

    private var currentActivity: WeakReference<Activity?> = WeakReference(null)

    private var currentBiometricPromp: BiometricPrompt? = null

    private var currentState: String? = null

    private val onNewIntentListener = Consumer<Intent> {
        if (it.action != Intent.ACTION_VIEW || it.data == null) return@Consumer

        if (isRedirectDeepLink(it.dataString)) {
            redirectionCallback(true)
        }
    }

    init {
        val xs2aWizardBundle = savedStateHandle.get<Bundle>(XS2AWizardBundleKeys.bundleName)

        if (xs2aWizardBundle != null) {
            _currentWebViewUrl.value =
                xs2aWizardBundle.getString(XS2AWizardBundleKeys.currentWebViewUrl)
        }

        savedStateHandle.setSavedStateProvider(XS2AWizardBundleKeys.bundleName) {
            Bundle().apply {
                putString(XS2AWizardBundleKeys.currentWebViewUrl, currentWebViewUrl.value)
            }
        }
    }

    internal fun onStart(
        sessionKey: String,
        backendURL: String?,
        language: XS2AWizardLanguage?,
        enableScroll: Boolean,
        enableBackButton: Boolean,
        enableAutomaticRetry: Boolean,
        redirectDeepLink: String?,
        enableTelemetry: Boolean,
        activity: Activity
    ) {
        this.language = language?.conformToSupportedLanguage()
        this.enableScroll = enableScroll
        this.enableBackButton = enableBackButton
        this.enableAutomaticRetry = enableAutomaticRetry
        this.redirectDeepLink = redirectDeepLink
        currentActivity = WeakReference(activity)

        val networkingService = NetworkingService(
            context,
            sessionKey,
            backendURL ?: context.getString(R.string.networking_backend_url)
        )
        this.networkingService = networkingService

        // Without a Telemetry instance, every `telemetry?.log(...)` call is a no-op.
        telemetry = if (enableTelemetry) Telemetry(sessionKey, networkingService::sendEvent) else null
        telemetryState = ""
        wasHidden = false
        wentOfflineTimestamp = null

        telemetry?.log(
            XS2AEvent.init(
                buildJsonObject {
                    put("client", JsonPrimitive(context.getString(R.string.networking_xs2a_client_tag)))
                    put("version", JsonPrimitive(BuildConfig.VERSION))
                    put("configuration", buildJsonObject {
                        put("language", JsonPrimitive(this@XS2AWizardViewModel.language?.name?.lowercase()))
                        put("enableScroll", JsonPrimitive(enableScroll))
                        put("enableBackButton", JsonPrimitive(enableBackButton))
                        put("enableAutomaticRetry", JsonPrimitive(enableAutomaticRetry))
                        put("redirectDeepLink", JsonPrimitive(redirectDeepLink))
                    })
                }
            )
        )

        if (backendURL != null) {
            telemetry?.log(XS2AEvent.generic("Base URL changed to: $backendURL"))
        }

        context.registerNetworkCallback(networkCallback)

        (activity as? ComponentActivity)?.addOnNewIntentListener(onNewIntentListener)
        (activity as? LifecycleOwner)?.lifecycle?.addObserver(visibilityObserver)

        initForm()
    }

    internal fun onStop() {
        // The wizard is being torn down, which is the closest equivalent to the page being hidden.
        // Has to happen before the networking service gets cleaned up.
        telemetry?.log(XS2AEvent.pagehide())
        telemetry = null
        (currentActivity.get() as? LifecycleOwner)?.lifecycle?.removeObserver(visibilityObserver)

        // Cleanup in case the viewModel gets reused for a future request.
        _loadingIndicatorLock.value = false
        _currentWebViewUrl.value = null
        _form.value = emptyList()
        language = null
        currentStep = null
        enableScroll = true
        enableBackButton = true
        enableAutomaticRetry = true
        redirectDeepLink = null
        (currentActivity.get() as? ComponentActivity)?.removeOnNewIntentListener(
            onNewIntentListener
        )
        currentActivity = WeakReference(null)
        _connectionState.value = ConnectionState.UNKNOWN
        context.unregisterNetworkCallback(networkCallback)
        networkingService?.finalize()
        networkingService = null
    }

    /**
     * Initializes the Form
     *
     * This function does the very first API call to XS2A
     * and gets a form to render as response.
     */
    private fun initForm() = submitForm(
        buildJsonObject {
            put("version", JsonPrimitive(BuildConfig.VERSION))
            put(
                "client",
                JsonPrimitive(context.getString(R.string.networking_xs2a_client_tag))
            )

            if (redirectDeepLink != null) {
                put("location", JsonPrimitive(redirectDeepLink))
            }
        },
        true
    )

    /**
     *  Returns true if a back button is present on the current form.
     */
    @Suppress("MemberVisibilityCanBePrivate")
    fun backButtonIsPresent() = isBackButtonPresent(form.value)

    /**
     * Returns true, if network requests should abort.
     * This only may return true if [enableAutomaticRetry] is false.
     */
    private fun shouldAbortNetworkRequest() =
        !enableAutomaticRetry && connectionState.value == ConnectionState.DISCONNECTED

    /**
     * Tells the server to go one step back and calls onBack if supplied but only if a back button is present.
     */
    fun goBack() {
        if (!backButtonIsPresent()) return

        callbackListener?.onBack()

        submitForm(
            buildJsonObject
            {
                put("action", JsonPrimitive("back"))
            }
        )
    }


    /**
     * Tells the server to abort the session
     */
    fun abort() {
        submitForm(
            buildJsonObject {
                put("action", JsonPrimitive("abort"))
            }
        )
    }

    /**
     * Tells the server to restarts the session
     */
    fun restart() = submitForm(
        buildJsonObject {
            put("action", JsonPrimitive("restart"))
        }
    )

    /**
     * Construct the JSON body for the form request to the backend.
     *
     * @param action [String] that describes the action of the form request.
     * @param values [JsonObject] used to override fields of request body.
     *
     * @return built [JsonObject]
     */
    internal fun constructJsonBody(action: String, values: JsonObject? = null) =
        buildFormJsonBody(form.value, action, values)

    /**
     * Submits form using standard "submit" action.
     * Will not fire when [enableAutomaticRetry] is not set and device is offline.
     */
    internal fun submitForm(): Unit = submitForm("submit")

    /**
     * Constructs request body and submits form using the specified action.
     * Will not fire when [enableAutomaticRetry] is not set and device is offline.
     *
     * @param action action to use.
     */
    internal fun submitForm(action: String): Unit = submitForm(constructJsonBody(action), true)

    /**
     * Submits form using the specified request body.
     * Will not fire when [enableAutomaticRetry] is not set and device is offline.
     *
     * @param jsonBody request body.
     * @param showIndicator show loading indicator during request.
     * @param trackAction report the action of [jsonBody] to the telemetry.
     *                    Disable for submissions that were not triggered by the user.
     */
    internal fun submitForm(
        jsonBody: JsonElement,
        showIndicator: Boolean = true,
        trackAction: Boolean = true
    ) {
        if (trackAction) trackSubmittedAction(jsonBody)

        submitForm(jsonBody.toString(), showIndicator)
    }

    /**
     * Reports the action of a submitted request body to the telemetry.
     *
     * Counterpart of the click events (`SUBMIT_CLICKED`, `BACK_CLICKED`, ...) and the
     * `Submitting with action: ...` event of the js-api.
     * Actions that are not triggered by the user (autosubmit polling etc.) are not reported.
     */
    private fun trackSubmittedAction(jsonBody: JsonElement) {
        val telemetry = telemetry ?: return
        val body = jsonBody as? JsonObject ?: return
        val action = (body["action"] as? JsonPrimitive)?.contentOrNull ?: return

        when (action) {
            "autosubmit", "post-code", "change-language" -> return

            "submit" -> telemetry.log(XS2AEvent.submitClicked())
            "back" -> telemetry.log(XS2AEvent.backClicked())
            "abort" -> telemetry.log(XS2AEvent.abortClicked())
            "restart" -> telemetry.log(XS2AEvent.restartClicked())
            // TAB_CLICKED is reported by the TabsLine itself, because its action is defined by the backend.
        }

        telemetry.log(XS2AEvent.generic("Submitting with action: $action"))
    }

    /**
     * Submits form using the specified request body.
     * Will not fire when [enableAutomaticRetry] is not set and device is offline.
     *
     * @param jsonBody stringified request body.
     * @param showIndicator show loading indicator during request.
     */
    private fun submitForm(jsonBody: String, showIndicator: Boolean) {
        // When networkingService is null, the ViewModel is not yet initialized or already cleaned up, so we have to abort.
        val networkingService = networkingService ?: return

        if (shouldAbortNetworkRequest()) {
            return
        }

        if (showIndicator) {
            _loadingIndicatorLock.value = true
        }

        // Cancel and close any open biometric prompt.
        currentBiometricPromp?.cancelAuthentication()

        if (Utils.isMarshmallow && Crypto.isDeviceSecure(context))
            tryToStoreCredentials()

        return networkingService.encodeAndSendMessage(
            jsonBody,
            onSuccess = ::onFormReceived,
            onError = {
                // The js-api executes its error callback with status and statusText.
                telemetry?.log(XS2AEvent.callbackExec("error", 2))
                callbackListener?.onNetworkError()
                _loadingIndicatorLock.value = false
            }
        )
    }

    /**
     * Submits form with specified action and calls specified callback on success.
     * Will not fire when [enableAutomaticRetry] is not set and device is offline.
     *
     * @param action action to use.
     * @param onSuccess on success callback to use.
     */
    internal fun submitFormWithCallback(action: String, onSuccess: (String) -> Unit) {
        // When networkingService is null, the ViewModel is not yet initialized or already cleaned up, so we have to abort.
        val networkingService = networkingService ?: return

        if (shouldAbortNetworkRequest()) {
            return
        }

        networkingService.encodeAndSendMessage(
            constructJsonBody(action).toString(),
            onSuccess = onSuccess,
            onError = {
                // The js-api executes its error callback with status and statusText.
                telemetry?.log(XS2AEvent.callbackExec("error", 2))
                callbackListener?.onNetworkError()
                _loadingIndicatorLock.value = false
            }
        )
    }

    /**
     * Handles onClick of [LinkAnnotation]
     *
     * @param annotation clicked annotation
     */
    internal fun handleLinkAnnotationClick(
        annotation: LinkAnnotation.Clickable
    ) {
        val jsonBody = MarkupParser.parseAutoSubmitPayloadAsJson(annotation.tag)
        telemetry?.log(XS2AEvent.autosubmitLinkClicked(jsonBody))
        submitForm(constructJsonBody("autosubmit", jsonBody))
    }

    /**
     * Parses form response and possibly re-/builds the form.
     *
     * @param jsonString form response as a JSON [String].
     */
    private fun onFormReceived(jsonString: String) {
        val formResponse = try {
            JSONFormatter.formatter.decodeFromString<FormResponse>(jsonString)
        } catch (e: Exception) {
            // Report the failure like the error logging of the js-api, then let it propagate as before.
            telemetry?.log(XS2AEvent.error("Error[Context=process]: [${e.javaClass.simpleName}:${e.message}]"))
            throw e
        }

        // Check if we're in the right language. If not change it.
        if (Utils.checkIfLanguageNeedsToBeChanged(
                formResponse.language,
                language
            )
        ) {
            val languageToChangeTo = language ?: XS2AWizardLanguage.fromString(
                Locale.getDefault().language
            )

            submitForm(
                buildJsonObject {
                    put("action", "change-language")
                    put(
                        "language",
                        languageToChangeTo.toString().lowercase()
                    )
                }
            )

            return
        }

        parseCallback(formResponse)

        _form.value = filterFormLines(formResponse.form)

        telemetryState = formResponse.callback ?: formResponse.step ?: ""
        _form.value?.let { trackRenderedForm(it) }

        if (Utils.isMarshmallow && Crypto.isDeviceSecure(context)) {
            tryToAutoFillCredentials()
        }

        _loadingIndicatorLock.value = false
    }

    /**
     * Reports an event of a form line to the telemetry.
     * Does nothing while the wizard is not running.
     */
    internal fun track(event: XS2AEvent) {
        telemetry?.log(event)
    }

    /**
     * Reports a rendered form to the telemetry.
     *
     * Counterpart of `_execCallback('render')` and `RENDER` of the js-api and of the
     * `INFO_SHOWN` / `WARNING_SHOWN` / `ERROR_SHOWN` events of the paragraph form element.
     */
    private fun trackRenderedForm(form: List<FormLineData>) {
        val telemetry = telemetry ?: return

        form.forEach {
            if (it is ParagraphLineData) {
                when (it.severity) {
                    "error" -> telemetry.log(XS2AEvent.errorShown())
                    "warning" -> telemetry.log(XS2AEvent.warningShown())
                    "info" -> telemetry.log(XS2AEvent.infoShown())
                }
            }
        }

        telemetry.log(XS2AEvent.callbackExec("render", 0))
        telemetry.log(XS2AEvent.render(telemetryState))
    }

    /**
     * Checks if specified provider is in store.
     *
     * @param providerName - Provider to check.
     *
     * @return true if exists.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private suspend fun isProviderInStore(providerName: String) =
        Crypto.dataStoreContainsProvider(context, providerName)

    /**
     * Tries to encrypt and store credentials if
     *  - [provider] exists.
     *  - Consent has been checked.
     *  - the phone is secure.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private fun tryToStoreCredentials() {
        val providerName = provider

        if (providerName.isNullOrEmpty() || form.value == null) return

        val consentCheckBoxLineData =
            form.value!!.firstOrNull { it is CheckBoxLineData && it.name == rememberLoginName } as CheckBoxLineData?

        if (consentCheckBoxLineData?.value?.jsonPrimitive?.boolean != true) return

        // We need to keep a reference to the current form, because the new form will be received by then.
        val formCopy = form.value!!

        currentBiometricPromp = Crypto.openBiometricPrompt(
            currentActivity.get() as FragmentActivity,
            context.getString(R.string.save_credentials_prompt_title),
            context.getString(R.string.save_credentials_prompt_description),
            context.getString(R.string.cancel),
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
            {
                viewModelScope.launch {
                    storeCredentials(formCopy, providerName)
                }
            },
            { _, _ -> /* no-op */ }
        )
    }

    /**
     * Saves credentials to the store.
     *
     * @param form - Form to save.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private suspend fun storeCredentials(form: List<FormLineData>, providerName: String) {
        val valuesToSave = form.mapNotNull { formLineData ->
            if (formLineData is CredentialFormLineData && formLineData.isLoginCredential == true) {
                formLineData.value?.jsonPrimitive?.contentOrNull?.let {
                    formLineData.name to it
                }
            } else {
                null
            }
        }

        Crypto.saveProviderDataToDataStore(
            context,
            providerName,
            valuesToSave
        )
    }

    /**
     * Tries to AutoFill stored credentials if:
     *  - [provider] exists.
     *  - The Phone is secure.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private fun tryToAutoFillCredentials() {
        val providerName = this.provider
        if (providerName.isNullOrEmpty() || form.value == null || form.value?.none { it is CredentialFormLineData && it.isLoginCredential == true } == true) return


        viewModelScope.launch {
            if (!isProviderInStore(providerName)) return@launch

            currentBiometricPromp = Crypto.openBiometricPrompt(
                currentActivity.get() as FragmentActivity,
                context.getString(R.string.fill_credentials_prompt_title),
                context.getString(R.string.fill_credentials_prompt_description),
                context.getString(R.string.cancel),
                BiometricManager.Authenticators.BIOMETRIC_STRONG,
                {
                    viewModelScope.launch {
                        autoFillCredentials(providerName)
                    }
                },
                { _, _ -> /* no-op */ }
            )
        }
    }

    /**
     * AutoFills credentials from the store.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private suspend fun autoFillCredentials(providerName: String) {
        val providerData = Crypto.loadProviderDataFromDataStore(
            context,
            providerName
        )

        if (providerData.isNotEmpty()) {
            telemetry?.log(XS2AEvent.generic("Auto-filled stored credentials."))

            form.value!!.forEach { formLineData ->
                if (formLineData is CredentialFormLineData
                    && formLineData.isLoginCredential == true
                ) {
                    providerData[formLineData.name]?.let { providerDataValue ->
                        formLineData.value = JsonPrimitive(providerDataValue)
                    }
                }
            }
        }

        // Submitted without any user interaction, so it must not count as a click on the submit button.
        submitForm(constructJsonBody("submit"), true, trackAction = false)
    }

    /**
     * Parses [FormResponse] for possible callbacks and calls onStep if necessary and provided.
     *
     * @param response [FormResponse] to parse.
     */
    private fun parseCallback(response: FormResponse) {
        currentState = response.step

        // The js-api executes the error callback before all others.
        if (response.error != null) {
            telemetry?.log(XS2AEvent.callbackExec("error", 3))
        }

        if (!response.callback.isNullOrEmpty()) {
            telemetry?.log(
                XS2AEvent.callbackExec(response.callback, response.callbackParams?.size ?: 0)
            )
        }

        when (response.callback) {
            "finish" -> callbackListener?.onFinish((response.callbackParams?.getOrNull(0)?.jsonPrimitive?.content))
            "abort" -> callbackListener?.onAbort()
            else -> {
                currentStep = XS2AWizardStep.getRelevantStep(response.callback)

                if (currentStep != null)
                    callbackListener?.onStep((currentStep!!))
            }
        }

        response.callbackParams?.first().let {
            if (it is JsonObject && it.containsKey("provider")) {
                provider = (it["provider"] as JsonPrimitive).content
            }
        }

        if (response.error != null) {
            callbackListener?.onError(
                XS2AWizardError.getRelevantError(
                    response.error,
                    response.isErrorRecoverable ?: false
                )
            )
        }
    }

    /**
     * Opens specified url in a WebView and hides the form.
     *
     * @param url url to open.
     */
    private fun openWebView(url: String) {
        telemetry?.apply {
            log(XS2AEvent.generic("Opening redirect URL in the in-app WebView."))
            log(XS2AEvent.redirectTabOpened())
        }

        _currentWebViewUrl.value = url
    }

    /**
     * Hides the WebView and shows the form again.
     */
    internal fun closeWebView() {
        if (_currentWebViewUrl.value != null) {
            telemetry?.log(XS2AEvent.redirectTabClosed())
        }

        _currentWebViewUrl.value = null
    }

    /**
     * Opens the provided [url] in an external Browser.
     *
     * @param url The URl to open.
     */
    private fun openExternalUrl(url: String) {
        telemetry?.apply {
            log(XS2AEvent.generic("Opening redirect URL in the banking app."))
            log(XS2AEvent.redirectTabOpened())
        }

        val webIntent = Intent(Intent.ACTION_VIEW, url.toUri())

        currentActivity.get()!!.startActivity(webIntent)
    }

    /**
     * Open supplied [url] in either an external Browser or internal Webview,
     * depending if the current provider supports it and if the host app configured a [redirectDeepLink] for App2App redirection.
     *
     * @param url the URL to open.
     */
    internal fun openRedirectURL(url: String) {
        telemetry?.log(XS2AEvent.redirectClicked())

        if (!redirectDeepLink.isNullOrEmpty() && urlSupportsAppRedirection(url)) {
            telemetry?.log(XS2AEvent.alertShown("redirect"))

            AlertDialog.Builder(currentActivity.get()!!).apply {
                setTitle(R.string.redirect_dialog_title)
                setMessage(R.string.redirect_dialog_message)
                setPositiveButton(R.string.redirect_dialog_banking_app_button_title) { _, _ ->
                    openExternalUrl(url)
                }
                setNegativeButton(R.string.redirect_dialog_website_button_title) { _, _ ->
                    openWebView(url)
                }
                show()
            }
        } else {
            openWebView(url)
        }
    }

    /**
     * Checks if the current form is the bank search.
     */
    @Suppress("unused")
    fun isBankSearch() = currentState == "bank"

    /**
     * Checks if the current form is the first login screen.
     */
    @Suppress("unused")
    fun isLogin() = currentState == "login"

    /**
     * Checks if provided [url] is known to support App2App redirection.
     *
     * @param url URL to check
     * @return true if URL supports App2App redirection
     */
    private fun urlSupportsAppRedirection(url: String) =
        supportedAppRedirectionURLs.contains(url.toUri().host)

    /**
     * Checks if provided [url] is the [redirectDeepLink].
     *
     * @param url URL to check
     * @return true if it's the [redirectDeepLink]
     */
    internal fun isRedirectDeepLink(url: String?) = url == redirectDeepLink

    /**
     * Callback method for the redirection result.
     *
     * @param success True if redirection operation was successful.
     */
    internal fun redirectionCallback(success: Boolean) {
        // Counterpart of the 'done' / 'fail' post messages of the js-api.
        telemetry?.log(
            if (success) XS2AEvent.redirectDoneReceived() else XS2AEvent.redirectFailReceived()
        )

        closeWebView()

        if (success)
            submitForm("post-code")
    }

    companion object {
        private const val rememberLoginName = "store_credentials"

        private val supportedAppRedirectionURLs = listOf(
            "manage.xs2a.com",
            "myaccount.ing.com"
        )

        /**
         * Delete all saved credentials.
         *
         * @param context - Context to use.
         */
        @Suppress("unused")
        suspend fun clearCredentialsAsync(context: Context) {
            if (Utils.isMarshmallow) {
                Crypto.clearDataStore(context)
            }
        }

        /**
         * Delete all saved credentials.
         *
         * @param context - Context to use.
         * @param scope - CoroutineScope to launch the operation in. Defaults to GlobalScope for
         *                backward compatibility, but using a lifecycle-aware scope is recommended.
         * @return Job that can be used to wait for completion or cancel the operation.
         */
        @Deprecated(
            message = "Use the suspend function clearCredentialsAsync(context) from within a coroutine scope instead. " +
                    "Example: lifecycleScope.launch { clearCredentialsAsync(context) }",
            replaceWith = ReplaceWith(
                "clearCredentialsAsync(context)",
                "androidx.lifecycle.lifecycleScope"
            ),
            level = DeprecationLevel.WARNING
        )
        @OptIn(DelicateCoroutinesApi::class)
        @Suppress("unused")
        fun clearCredentials(
            context: Context,
            scope: CoroutineScope = GlobalScope
        ): Job? {
            return if (Utils.isMarshmallow) {
                scope.launch(Dispatchers.IO) {
                    clearCredentialsAsync(context)
                }
            } else {
                null
            }
        }
    }
}

package com.invoke.mobile.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.invoke.mobile.R
import com.invoke.mobile.data.AppLanguage
import com.invoke.mobile.data.ConnectivityObserver
import com.invoke.mobile.data.HttpClientProvider
import com.invoke.mobile.data.MediaRepository
import com.invoke.mobile.data.ProbeResult
import com.invoke.mobile.data.QueueEventListener
import com.invoke.mobile.data.QueueMonitor
import com.invoke.mobile.data.SecureStore
import com.invoke.mobile.data.ServerProfile
import com.invoke.mobile.data.ServerProbe
import com.invoke.mobile.data.SettingsStore
import com.invoke.mobile.data.ThemeMode
import com.invoke.mobile.data.UploadOutcome
import com.invoke.mobile.service.GenerationMonitorService
import com.invoke.mobile.service.GenerationStateBus
import com.invoke.mobile.util.ServerUrl
import com.invoke.mobile.util.UrlValidation
import com.invoke.mobile.util.UrlUtils
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class UiSettings(
    val theme: ThemeMode,
    val dynamicColor: Boolean,
    val language: AppLanguage,
    val autoSwitch: Boolean,
    val webViewZoom: Boolean,
    val desktopWidth: Boolean,
    val landscape: Boolean,
    val keepScreenOn: Boolean,
    val biometricLock: Boolean,
    val generationNotifications: Boolean,
    val backgroundMonitor: Boolean,
)

sealed interface ConnectionUi {
    data object Idle : ConnectionUi
    data object Testing : ConnectionUi
    data class Ok(val server: ServerUrl) : ConnectionUi
    data class Failed(val errorRes: Int, val detail: String?) : ConnectionUi
}

sealed interface ToastEvent {
    data class Res(val id: Int, val args: List<String> = emptyList()) : ToastEvent
    data class Text(val message: String) : ToastEvent
}

/** A TLS trust failure for a specific server profile; drives the "certificate not trusted" screen. */
data class CertificateIssue(
    val profileId: String?,
    val serverName: String,
    val message: String?,
)

class InvokeViewModel(app: Application) : AndroidViewModel(app) {

    private val secureStore = SecureStore(app)
    private val settingsStore = SettingsStore(app)
    private val serverProbe = ServerProbe(app)
    private val connectivity = ConnectivityObserver(app)

    private val _uiSettings = MutableStateFlow(loadSettings())
    val uiSettings: StateFlow<UiSettings> = _uiSettings

    private val _profiles = MutableStateFlow(secureStore.profiles)
    val profiles: StateFlow<List<ServerProfile>> = _profiles

    private val _activeProfile = MutableStateFlow(secureStore.activeProfile())
    val activeProfile: StateFlow<ServerProfile?> = _activeProfile

    private val _connection = MutableStateFlow<ConnectionUi>(ConnectionUi.Idle)
    val connection: StateFlow<ConnectionUi> = _connection

    private val _reloadKey = MutableStateFlow(0)
    val reloadKey: StateFlow<Int> = _reloadKey

    private val _pendingRoute = MutableStateFlow<String?>(null)
    val pendingRoute: StateFlow<String?> = _pendingRoute

    private val _pendingShareUris = MutableStateFlow<List<Uri>>(emptyList())
    val pendingShareUris: StateFlow<List<Uri>> = _pendingShareUris

    private val _pendingShareUrl = MutableStateFlow<String?>(null)
    val pendingShareUrl: StateFlow<String?> = _pendingShareUrl

    private val _lastSaved = MutableStateFlow<com.invoke.mobile.data.SavedMedia?>(null)
    val lastSaved: StateFlow<com.invoke.mobile.data.SavedMedia?> = _lastSaved

    private val _locked = MutableStateFlow(settingsStore.biometricLock)
    val locked: StateFlow<Boolean> = _locked

    private val _certificateIssue = MutableStateFlow<CertificateIssue?>(null)

    /** Non-null while the "certificate not trusted" screen should be visible. */
    val certificateIssue: StateFlow<CertificateIssue?> = _certificateIssue

    private val _events = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ToastEvent> = _events

    val isOnline: StateFlow<Boolean> = connectivity.isOnline
    val queueActive: StateFlow<Boolean> = GenerationStateBus.queueActive

    private val httpClient: HttpClientProvider = HttpClientProvider(secureStore, currentServerUrl())
    private val mediaRepository = MediaRepository(app, httpClient)
    private var inAppMonitor: QueueMonitor? = null

    val currentServer: ServerUrl? get() = currentServerUrl()

    /**
     * Last-resort guard: an unexpected exception in any background flow (keystore failure,
     * OEM TLS quirk, malformed data) must never kill the process — it becomes an error toast.
     */
    private val crashGuard = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
        emit(
            ToastEvent.Text(
                throwable.message ?: throwable.javaClass.simpleName.substringAfterLast('.')
            )
        )
    }

    private fun launchGuarded(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
        viewModelScope.launch(crashGuard, block = block)

    init {
        launchGuarded {
            if (_uiSettings.value.autoSwitch) {
                autoSwitchIfPossible(initial = true)
            }
        }
        launchGuarded {
            if (_uiSettings.value.backgroundMonitor && _activeProfile.value != null) {
                GenerationMonitorService.start(getApplication())
            }
        }
        launchGuarded {
            connectInAppMonitor()
        }
        // Re-check reachability when connectivity changes.
        launchGuarded {
            connectivity.isOnline.collect { online ->
                if (online && _uiSettings.value.autoSwitch) {
                    autoSwitchIfPossible(initial = false)
                }
            }
        }
    }

    private fun loadSettings(): UiSettings = UiSettings(
        theme = settingsStore.theme,
        dynamicColor = settingsStore.dynamicColor,
        language = settingsStore.language,
        autoSwitch = settingsStore.autoSwitch,
        webViewZoom = settingsStore.webViewZoom,
        desktopWidth = settingsStore.desktopWidth,
        landscape = settingsStore.landscape,
        keepScreenOn = settingsStore.keepScreenOn,
        biometricLock = settingsStore.biometricLock,
        generationNotifications = settingsStore.generationNotifications,
        backgroundMonitor = settingsStore.backgroundMonitor,
    )

    private fun currentServerUrl(): ServerUrl? {
        val profile = _activeProfile.value ?: return null
        return (UrlUtils.validate(profile.baseUrl, R.string.error_invalid_url) as? UrlValidation.Valid)?.value
    }

    private fun emit(event: ToastEvent) {
        _events.tryEmit(event)
    }

    private suspend fun autoSwitchIfPossible(initial: Boolean) {
        val profiles = _profiles.value
        if (profiles.isEmpty()) return
        val result = serverProbe.resolveReachableProfile(profiles, _activeProfile.value?.id, httpClient.client)
        if (result != null) {
            val (profile, switched) = result
            if (switched || _activeProfile.value == null) {
                setActiveProfileInternal(profile)
                emit(ToastEvent.Res(R.string.toast_auto_switched, listOf(profile.name)))
            }
        } else if (initial && _activeProfile.value != null) {
            // Keep the current profile; the WebView will show the offline/error screen.
        }
    }

    private fun setActiveProfileInternal(profile: ServerProfile) {
        secureStore.activeProfileId = profile.id
        _activeProfile.value = profile
        httpClient.setServerUrl(currentServerUrl())
        _reloadKey.value++
        launchGuarded { connectInAppMonitor() }
    }

    private suspend fun connectInAppMonitor() {
        val server = currentServerUrl() ?: return
        inAppMonitor?.disconnect()
        val appContext = getApplication<Application>()
        val settings = _uiSettings.value
        val profileId = _activeProfile.value?.id
        val listener = object : QueueEventListener {
            override fun onQueueItemCompleted(batchId: String?, itemId: String?) {
                GenerationStateBus.setActive(false)
                if (settings.generationNotifications && batchId != null) {
                    val name = _activeProfile.value?.name ?: server.displayHost
                    com.invoke.mobile.notifications.Notifier.notifyGeneration(
                        appContext,
                        finished = true,
                        title = appContext.getString(R.string.notify_finished_title),
                        body = appContext.getString(R.string.notify_finished_body, batchId, name),
                        dedupKey = "done:$batchId",
                    )
                }
            }

            override fun onQueueItemFailed(batchId: String?, itemId: String?, errorMessage: String?) {
                GenerationStateBus.setActive(false)
                if (settings.generationNotifications) {
                    val name = _activeProfile.value?.name ?: server.displayHost
                    com.invoke.mobile.notifications.Notifier.notifyGeneration(
                        appContext,
                        finished = true,
                        title = appContext.getString(R.string.notify_failed_title),
                        body = appContext.getString(
                            R.string.notify_failed_body,
                            batchId ?: itemId ?: "",
                            name,
                            errorMessage ?: "",
                        ),
                        dedupKey = "fail:${batchId ?: itemId}",
                    )
                }
            }

            override fun onQueueBusy() {
                GenerationStateBus.setActive(true)
            }

            override fun onConnectionChanged(connected: Boolean) {
                if (!connected) GenerationStateBus.setActive(false)
            }

            override fun onCertificateProblem(detail: String?) {
                reportCertificateIssue(detail)
            }
        }
        val monitor = QueueMonitor(
            server = server,
            tokenProvider = { profileId?.let { secureStore.getToken(it) } },
            client = httpClient.client,
            listener = listener,
        )
        inAppMonitor = monitor
        monitor.connect()
    }

    // --- Profiles ---

    fun addProfile(name: String, rawUrl: String, isTailscale: Boolean) {
        launchGuarded {
            val validated = UrlUtils.validate(rawUrl, R.string.error_invalid_url)
            when (validated) {
                is UrlValidation.Invalid -> emit(ToastEvent.Res(validated.errorRes))
                is UrlValidation.Valid -> {
                    val profile = ServerProfile.new(name.ifBlank { validated.value.displayHost }, rawUrl, isTailscale)
                    secureStore.addOrUpdate(profile)
                    _profiles.value = secureStore.profiles
                    _connection.value = ConnectionUi.Testing
                    // The profile is activated only after the probe succeeds, so a broken or
                    // untrusted server never throws the user out of the setup screen.
                    when (val result = serverProbe.probeProfile(profile, httpClient.client)) {
                        is ProbeResult.Success -> {
                            markReachable(profile, true)
                            _connection.value = ConnectionUi.Ok((result as ProbeResult.Success).url)
                            setActiveProfileInternal(profile)
                        }
                        is ProbeResult.Failure -> {
                            markReachable(profile, false)
                            _connection.value = ConnectionUi.Failed(result.errorRes, result.detail)
                            if (result.errorRes == R.string.error_certificate) {
                                _certificateIssue.value = CertificateIssue(
                                    profileId = profile.id,
                                    serverName = validated.value.displayHost,
                                    message = result.detail,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun markReachable(profile: ServerProfile, reachable: Boolean) {
        val updated = profile.copy(lastCheckedAt = System.currentTimeMillis(), lastReachable = reachable)
        secureStore.addOrUpdate(updated)
        _profiles.value = secureStore.profiles
    }

    fun testProfile(profileId: String) {
        val profile = _profiles.value.firstOrNull { it.id == profileId } ?: return
        launchGuarded {
            when (val result = serverProbe.probeProfile(profile, httpClient.client)) {
                is ProbeResult.Success -> {
                    markReachable(profile, true)
                    if (profileId == _activeProfile.value?.id) {
                        _connection.value = ConnectionUi.Ok((result as ProbeResult.Success).url)
                    }
                }
                is ProbeResult.Failure -> {
                    markReachable(profile, false)
                    if (profileId == _activeProfile.value?.id) {
                        _connection.value = ConnectionUi.Failed(result.errorRes, result.detail)
                    }
                }
            }
        }
    }

    fun testAllProfiles() {
        _profiles.value.forEach { testProfile(it.id) }
    }

    fun setActiveProfile(profileId: String) {
        val profile = _profiles.value.firstOrNull { it.id == profileId } ?: return
        setActiveProfileInternal(profile)
        _connection.value = ConnectionUi.Idle
        testProfile(profileId)
    }

    fun updateProfile(profile: ServerProfile) {
        secureStore.addOrUpdate(profile)
        _profiles.value = secureStore.profiles
        if (_activeProfile.value?.id == profile.id) setActiveProfileInternal(profile)
    }

    fun deleteProfile(profileId: String) {
        secureStore.delete(profileId)
        _profiles.value = secureStore.profiles
        if (_activeProfile.value?.id == profileId) {
            _activeProfile.value = secureStore.activeProfile()
            httpClient.setServerUrl(currentServerUrl())
            _reloadKey.value++
            launchGuarded { connectInAppMonitor() }
        }
    }

    // --- Settings ---

    fun setTheme(mode: ThemeMode) = updateSettings { settingsStore.theme = mode; copy(theme = mode) }
    fun setDynamicColor(enabled: Boolean) = updateSettings { settingsStore.dynamicColor = enabled; copy(dynamicColor = enabled) }
    fun setLanguage(language: AppLanguage) = updateSettings { settingsStore.language = language; copy(language = language) }
    fun setAutoSwitch(enabled: Boolean) = updateSettings { settingsStore.autoSwitch = enabled; copy(autoSwitch = enabled) }
    fun setWebViewZoom(enabled: Boolean) = updateSettings { settingsStore.webViewZoom = enabled; copy(webViewZoom = enabled) }
    fun setDesktopWidth(enabled: Boolean) = updateSettings { settingsStore.desktopWidth = enabled; copy(desktopWidth = enabled) }
    fun setLandscape(enabled: Boolean) = updateSettings { settingsStore.landscape = enabled; copy(landscape = enabled) }
    fun setKeepScreenOn(enabled: Boolean) = updateSettings { settingsStore.keepScreenOn = enabled; copy(keepScreenOn = enabled) }
    fun setGenerationNotifications(enabled: Boolean) = updateSettings {
        settingsStore.generationNotifications = enabled
        copy(generationNotifications = enabled)
    }

    fun setBackgroundMonitor(enabled: Boolean) = updateSettings {
        settingsStore.backgroundMonitor = enabled
        if (enabled) GenerationMonitorService.start(getApplication()) else GenerationMonitorService.stop(getApplication())
        copy(backgroundMonitor = enabled)
    }

    fun setBiometricLock(enabled: Boolean) = updateSettings {
        settingsStore.biometricLock = enabled
        if (!enabled) _locked.value = false
        copy(biometricLock = enabled)
    }

    private fun updateSettings(update: UiSettings.() -> UiSettings) {
        _uiSettings.value = _uiSettings.value.update()
    }

    // --- Lock ---

    fun unlock() {
        _locked.value = false
    }

    fun onAppHidden() {
        if (_uiSettings.value.biometricLock) _locked.value = true
    }

    // --- Web actions ---

    fun reload() {
        _reloadKey.value++
        launchGuarded { _events.emit(ToastEvent.Res(R.string.toast_reloaded)) }
    }

    fun navigateToHash(hash: String) {
        _pendingRoute.value = hash
    }

    fun clearPendingRoute() {
        _pendingRoute.value = null
    }

    // --- Certificate failures ---

    /** Surfaces the "certificate not trusted" screen for the active profile (WebView / Socket.IO path). */
    fun reportCertificateIssue(detail: String?) {
        val profile = _activeProfile.value ?: return
        val server = (UrlUtils.validate(profile.baseUrl, R.string.error_invalid_url) as? UrlValidation.Valid)?.value
        _certificateIssue.value = CertificateIssue(
            profileId = profile.id,
            serverName = server?.displayHost ?: profile.baseUrl,
            message = detail,
        )
    }

    fun dismissCertificateIssue() {
        _certificateIssue.value = null
    }

    /**
     * Retry from the certificate screen: re-probes the affected profile with full TLS
     * validation. Success reloads the web UI; another trust failure re-shows the screen.
     */
    fun retryCertificateIssue() {
        val issue = _certificateIssue.value ?: return
        _certificateIssue.value = null
        launchGuarded {
            val profile = _profiles.value.firstOrNull { it.id == issue.profileId } ?: _activeProfile.value
            if (profile == null) return@launchGuarded
            _connection.value = ConnectionUi.Testing
            when (val result = serverProbe.probeProfile(profile, httpClient.client)) {
                is ProbeResult.Success -> {
                    markReachable(profile, true)
                    _connection.value = ConnectionUi.Ok((result as ProbeResult.Success).url)
                    if (_activeProfile.value?.id != profile.id) {
                        setActiveProfileInternal(profile)
                    } else {
                        _reloadKey.value++
                    }
                }
                is ProbeResult.Failure -> {
                    markReachable(profile, false)
                    _connection.value = ConnectionUi.Failed(result.errorRes, result.detail)
                    if (result.errorRes == R.string.error_certificate) {
                        _certificateIssue.value = CertificateIssue(
                            profileId = profile.id,
                            serverName = issue.serverName,
                            message = result.detail,
                        )
                    } else {
                        emit(ToastEvent.Res(result.errorRes))
                    }
                }
            }
        }
    }

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> handleShare(intent)
        }
    }

    private fun handleShare(intent: Intent) {
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
            }
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.isNotEmpty()) {
            _pendingShareUris.value = _pendingShareUris.value + uris
            return
        }
        if (text != null && text.startsWith("https://")) {
            _pendingShareUrl.value = text
        }
    }

    fun uploadPendingShares() {
        val uris = _pendingShareUris.value
        val server = currentServerUrl()
        if (uris.isEmpty()) return
        if (server == null) {
            emit(ToastEvent.Res(R.string.upload_no_server))
            _pendingShareUris.value = emptyList()
            return
        }
        _pendingShareUris.value = emptyList()
        launchGuarded {
            emit(ToastEvent.Res(R.string.upload_progress, listOf(uris.size.toString())))
            when (val outcome = mediaRepository.uploadMedia(server, uris)) {
                is UploadOutcome.Success -> emit(ToastEvent.Res(R.string.upload_success, listOf(outcome.uploaded.toString())))
                is UploadOutcome.NeedsSignIn -> emit(ToastEvent.Text(outcome.detail))
                is UploadOutcome.Failure -> emit(ToastEvent.Res(R.string.upload_failed, listOf(outcome.detail)))
            }
        }
    }

    fun uploadSingle(uris: List<Uri>) {
        val server = currentServerUrl() ?: run {
            emit(ToastEvent.Res(R.string.upload_no_server))
            return
        }
        launchGuarded {
            emit(ToastEvent.Res(R.string.upload_progress, listOf(uris.size.toString())))
            when (val outcome = mediaRepository.uploadMedia(server, uris)) {
                is UploadOutcome.Success -> emit(ToastEvent.Res(R.string.upload_success, listOf(outcome.uploaded.toString())))
                is UploadOutcome.NeedsSignIn -> emit(ToastEvent.Text(outcome.detail))
                is UploadOutcome.Failure -> emit(ToastEvent.Res(R.string.upload_failed, listOf(outcome.detail)))
            }
        }
    }

    fun saveBlob(bytes: ByteArray, mime: String) {
        launchGuarded {
            when (val outcome = mediaRepository.saveBytes(bytes, mime, null)) {
                is com.invoke.mobile.data.SaveOutcome.Saved -> {
                    markSaved(outcome)
                    emit(ToastEvent.Res(R.string.download_saved, listOf(outcome.displayName)))
                }
                is com.invoke.mobile.data.SaveOutcome.Failure -> emit(ToastEvent.Res(R.string.download_failed, listOf(mime, outcome.detail)))
            }
        }
    }

    private fun markSaved(outcome: com.invoke.mobile.data.SaveOutcome.Saved) {
        _lastSaved.value = com.invoke.mobile.data.SavedMedia(outcome.shareableUri, outcome.kind, outcome.displayName)
    }

    fun shareLastSaved(context: android.content.Context) {
        val saved = _lastSaved.value ?: return
        mediaRepository.share(context, saved.uri, saved.kind)
    }

    fun saveMediaFromPage(scriptResult: String?) {
        val server = currentServerUrl() ?: return
        if (scriptResult.isNullOrBlank() || scriptResult == "null" || scriptResult == "[]") {
            emit(ToastEvent.Res(R.string.download_batch_empty))
            return
        }
        launchGuarded {
            val parsed = runCatching { org.json.JSONArray(scriptResult) }.getOrNull()
            if (parsed == null || parsed.length() == 0) {
                emit(ToastEvent.Res(R.string.download_batch_empty))
                return@launchGuarded
            }
            var saved = 0
            for (i in 0 until parsed.length()) {
                val entry = parsed.getJSONObject(i)
                val url = entry.getString("url")
                val kind = if (entry.optString("kind") == "video") {
                    com.invoke.mobile.util.MediaKind.VIDEO
                } else {
                    com.invoke.mobile.util.MediaKind.IMAGE
                }
                when (val outcome = mediaRepository.download(server, url, kind, null)) {
                    is com.invoke.mobile.data.SaveOutcome.Saved -> saved++
                    is com.invoke.mobile.data.SaveOutcome.Failure -> emit(
                        ToastEvent.Res(
                            R.string.download_failed,
                            listOf(url.substringAfterLast('/'), outcome.detail),
                        ),
                    )
                }
            }
            if (saved > 0) emit(ToastEvent.Res(R.string.download_batch_done, listOf(saved.toString())))
        }
    }

    fun downloadUrl(url: String) {
        val server = currentServerUrl() ?: return
        val kind = UrlUtils.guessMediaKind(url, null)
        launchGuarded {
            when (val outcome = mediaRepository.download(server, url, kind, null)) {
                is com.invoke.mobile.data.SaveOutcome.Saved -> {
                    markSaved(outcome)
                    emit(ToastEvent.Res(R.string.download_saved, listOf(outcome.displayName)))
                }
                is com.invoke.mobile.data.SaveOutcome.Failure -> emit(ToastEvent.Res(R.string.download_failed, listOf(url, outcome.detail)))
            }
        }
    }

    fun consumeShareUrl(): String? {
        val url = _pendingShareUrl.value
        _pendingShareUrl.value = null
        return url
    }

    override fun onCleared() {
        inAppMonitor?.disconnect()
        connectivity.unregister()
        super.onCleared()
    }
}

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
import com.invoke.mobile.data.api.GalleryItem
import com.invoke.mobile.data.api.InvokeApi
import com.invoke.mobile.data.api.InvokeApiException
import com.invoke.mobile.data.api.BoardInfo
import com.invoke.mobile.data.api.ModelInfo
import com.invoke.mobile.data.api.QueueItem
import com.invoke.mobile.data.api.QueueStatus
import com.invoke.mobile.service.GenerationMonitorService
import com.invoke.mobile.service.GenerationStateBus
import com.invoke.mobile.util.MediaKind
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

/** State of the native gallery grid (paginated GET api/v1/gallery/items/). */
data class GalleryUiState(
    val items: List<GalleryItem> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val mediaKind: String? = null,
    val starredOnly: Boolean = false,
    val search: String = "",
    /** null = everything ("all"), "none" = uncategorized, otherwise a board id. */
    val boardFilter: String? = "all",
    val sortDescending: Boolean = true,
    val boards: List<com.invoke.mobile.data.api.BoardInfo> = emptyList(),
    /** Names of items selected in long-press selection mode. */
    val selected: Set<String> = emptySet(),
    val uploading: Boolean = false,
)

/** State of the native queue screen (list_all + status). */
data class QueueUiState(
    val items: List<QueueItem> = emptyList(),
    val status: QueueStatus? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** State of the native dashboard (queue summary + recent outputs + models). */
data class DashboardUiState(
    val status: QueueStatus? = null,
    val recent: List<GalleryItem> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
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

    /**
     * Set when a native-screen API call is rejected (401/403): the app's own sign-in screen
     * opens. The user signs in with the same account as the web page; the token is stored
     * encrypted and sent as a Bearer header on every API request and image load.
     */
    private val _authRequired = MutableStateFlow(false)
    val authRequired: StateFlow<Boolean> = _authRequired

    fun dismissSignIn() {
        _authRequired.value = false
    }

    fun requestSignIn() {
        _authRequired.value = true
    }

    fun login(identifier: String, password: String) {
        val server = currentServerUrl() ?: return
        val profile = activeProfile.value ?: return
        if (identifier.isBlank() || password.isBlank()) {
            emit(ToastEvent.Res(R.string.error_login_failed))
            return
        }
        launchGuarded {
            try {
                val token = invokeApi.login(server, identifier.trim(), password)
                secureStore.setToken(profile.id, token)
                // Keep the credentials so future sessions can sign in automatically.
                secureStore.setLogin(profile.id, identifier.trim(), password)
                _authRequired.value = false
                emit(ToastEvent.Res(R.string.login_success_toast))
                loadGalleryPage(reset = true)
                refreshBoards()
                refreshDashboard()
            } catch (e: InvokeApiException) {
                if (e.httpCode == 403) {
                    // Single-user server: no login needed (or required) — just carry on.
                    _authRequired.value = false
                    emit(ToastEvent.Res(R.string.login_not_needed_toast))
                } else {
                    emit(ToastEvent.Res(R.string.error_login_failed))
                }
            } catch (_: Exception) {
                emit(ToastEvent.Res(R.string.error_login_failed))
            }
        }
    }

    private val _events = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ToastEvent> = _events

    val isOnline: StateFlow<Boolean> = connectivity.isOnline
    val queueActive: StateFlow<Boolean> = GenerationStateBus.queueActive

    private val httpClient: HttpClientProvider = HttpClientProvider(secureStore, currentServerUrl())
    private val mediaRepository = MediaRepository(app, httpClient)
    private var inAppMonitor: QueueMonitor? = null

    /** Typed REST client for the native screens; shares the HTTPS-only client + auth. */
    private val invokeApi = InvokeApi(httpClient.client)
    val apiClient: okhttp3.OkHttpClient get() = httpClient.client

    /** Native Generate screen: family graph builders + queue submission + per-family settings. */
    val generation = com.invoke.mobile.ui.generation.GenerationController(
        app,
        invokeApi,
        { currentServerUrl() },
        { emit(it) },
    )

    // --- Native app shell: tabs (Home / Gallery / Queue / Invoke UI) ---

    private val _appTab = MutableStateFlow(AppTab.HOME)
    val appTab: StateFlow<AppTab> = _appTab

    fun setAppTab(tab: AppTab) {
        _appTab.value = tab
    }

    /** Dashboard quick actions jump into the full web UI at a specific tool. */
    fun openWebRoute(hash: String) {
        _pendingRoute.value = hash
        _appTab.value = AppTab.WEBUI
    }

    // --- Native screens state ---

    private val _gallery = MutableStateFlow(GalleryUiState())
    val gallery: StateFlow<GalleryUiState> = _gallery

    private val _queue = MutableStateFlow(QueueUiState())
    val queue: StateFlow<QueueUiState> = _queue

    private val _dashboard = MutableStateFlow(DashboardUiState())
    val dashboard: StateFlow<DashboardUiState> = _dashboard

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
        launchGuarded { loginIfNeeded(profile) }
        launchGuarded { resetNativeScreenState() }
    }

    /**
     * Multiuser servers need a Bearer token for the REST API the native screens use.
     * If optional credentials were saved for this profile (encrypted), log in once and
     * keep the token. Single-user servers answer 403 — no login needed.
     */
    private suspend fun loginIfNeeded(profile: ServerProfile) {
        val user = secureStore.getLoginUser(profile.id) ?: return
        val pass = secureStore.getLoginPassword(profile.id) ?: return
        if (!secureStore.getToken(profile.id).isNullOrBlank()) return
        val server = currentServerUrl() ?: return
        try {
            val token = invokeApi.login(server, user, pass)
            secureStore.setToken(profile.id, token)
        } catch (e: InvokeApiException) {
            if (e.httpCode == 401) emit(ToastEvent.Res(R.string.error_login_failed))
            // 403: single-user server (no login required) — stay quiet.
        } catch (_: Exception) {
            // Network hiccup — the native screens surface errors on their next load.
        }
    }

    /** Drops stale native-screen data so a server switch never shows the old server's gallery. */
    private suspend fun resetNativeScreenState() {
        _gallery.value = GalleryUiState()
        _queue.value = QueueUiState()
        _dashboard.value = DashboardUiState()
    }

    /** Certificate failures get the dedicated "certificate not trusted" screen; anything else is a toast. */
    private fun routeNativeError(e: Exception, fallbackRes: Int? = null) {
        if (com.invoke.mobile.util.CertIssues.isCertificateFailure(e)) {
            reportCertificateIssue(e.message)
        } else {
            emit(ToastEvent.Text(e.message ?: e.javaClass.simpleName.substringAfterLast('.')))
        }
        if (fallbackRes != null) emit(ToastEvent.Res(fallbackRes))
    }

    // --- Gallery ---

    fun setGalleryFilter(mediaKind: String?, starredOnly: Boolean) {
        _gallery.value = _gallery.value.copy(mediaKind = mediaKind, starredOnly = starredOnly)
        loadGalleryPage(reset = true)
    }

    fun setGallerySearch(query: String) {
        _gallery.value = _gallery.value.copy(search = query)
    }

    fun applyGallerySearch() {
        loadGalleryPage(reset = true)
    }

    fun loadGalleryPage(reset: Boolean) {
        val server = currentServerUrl() ?: return
        val state = _gallery.value
        if (reset) {
            _gallery.value = state.copy(loading = true, error = null)
        } else {
            if (state.loadingMore || state.loading || !state.hasMore) return
            _gallery.value = state.copy(loadingMore = true)
        }
        launchGuarded {
            try {
                val current = _gallery.value
                val offset = if (reset) 0 else current.items.size
                val page = invokeApi.galleryItems(
                    server,
                    offset = offset,
                    limit = 50,
                    mediaKind = current.mediaKind,
                    starred = if (current.starredOnly) true else null,
                    search = current.search.takeIf { it.isNotBlank() },
                    orderDir = if (current.sortDescending) "DESC" else "ASC",
                    boardId = current.boardFilter,
                )
                _gallery.value = current.copy(
                    items = if (reset) page.items else (current.items + page.items).distinctBy { it.name },
                    total = page.total,
                    loading = false,
                    loadingMore = false,
                    hasMore = page.hasMore,
                    error = null,
                    selected = current.selected.filter { name ->
                        (if (reset) page.items else current.items).any { it.name == name }
                    }.toSet(),
                )
            } catch (e: InvokeApiException) {
                _gallery.value = _gallery.value.copy(loading = false, loadingMore = false, error = e.message)
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                _gallery.value = _gallery.value.copy(loading = false, loadingMore = false, error = e.message)
                routeNativeError(e)
            }
        }
    }

    // --- Gallery: boards ---

    fun refreshBoards() {
        val server = currentServerUrl() ?: return
        launchGuarded {
            try {
                _gallery.value = _gallery.value.copy(boards = invokeApi.boards(server))
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (_: Exception) {
                // Boards are a filter source; the grid still works if they fail.
            }
        }
    }

    fun setBoardFilter(boardId: String?) {
        _gallery.value = _gallery.value.copy(boardFilter = boardId)
        loadGalleryPage(reset = true)
    }

    fun toggleSortOrder() {
        _gallery.value = _gallery.value.copy(sortDescending = !_gallery.value.sortDescending)
        loadGalleryPage(reset = true)
    }

    fun createBoard(name: String) {
        val server = currentServerUrl() ?: return
        if (name.isBlank()) return
        launchGuarded {
            try {
                val board = invokeApi.createBoard(server, name.trim())
                _gallery.value = _gallery.value.copy(
                    boards = _gallery.value.boards + board,
                    boardFilter = board.boardId,
                )
                loadGalleryPage(reset = true)
                emit(ToastEvent.Res(R.string.board_created_toast, listOf(board.name)))
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    /** Creates a board and immediately moves the selected images into it (move-mode "new board"). */
    fun createBoardAndMoveSelected(name: String) {
        val server = currentServerUrl() ?: return
        if (name.isBlank()) return
        val selected = _gallery.value.selected
        val imageNames = _gallery.value.items.filter { it.name in selected && !it.isVideo }.map { it.name }
        val videoSkipped = _gallery.value.items.count { it.name in selected && it.isVideo }
        launchGuarded {
            try {
                val board = invokeApi.createBoard(server, name.trim())
                if (imageNames.isNotEmpty()) invokeApi.moveImagesToBoard(server, board.boardId, imageNames)
                _gallery.value = _gallery.value.copy(
                    boards = _gallery.value.boards + board,
                    selected = emptySet(),
                )
                if (videoSkipped > 0) {
                    emit(ToastEvent.Res(R.string.gallery_moved_videos_skipped, listOf(videoSkipped.toString())))
                } else {
                    emit(ToastEvent.Res(R.string.gallery_moved_toast, listOf(imageNames.size.toString())))
                }
                loadGalleryPage(reset = true)
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    fun renameBoard(boardId: String, name: String) {        val server = currentServerUrl() ?: return
        if (name.isBlank()) return
        launchGuarded {
            try {
                invokeApi.renameBoard(server, boardId, name.trim())
                _gallery.value = _gallery.value.copy(
                    boards = _gallery.value.boards.map {
                        if (it.boardId == boardId) it.copy(name = name.trim()) else it
                    },
                )
                emit(ToastEvent.Res(R.string.board_renamed_toast))
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    // --- Gallery: selection actions ---

    fun toggleSelected(name: String) {
        val selected = _gallery.value.selected
        _gallery.value = _gallery.value.copy(
            selected = if (name in selected) selected - name else selected + name,
        )
    }

    fun clearSelection() {
        _gallery.value = _gallery.value.copy(selected = emptySet())
    }

    /** Stars/unstars the selected images and videos (each has its own star route). */
    fun starSelected() {
        val server = currentServerUrl() ?: return
        val selected = _gallery.value.selected
        if (selected.isEmpty()) return
        val imageNames = _gallery.value.items.filter { it.name in selected && !it.isVideo }.map { it.name }
        val videoNames = _gallery.value.items.filter { it.name in selected && it.isVideo }.map { it.name }
        val anyUnstarred = _gallery.value.items.any { it.name in selected && !it.starred }
        launchGuarded {
            try {
                invokeApi.setMediaStarred(server, imageNames, videoNames, anyUnstarred)
                _gallery.value = _gallery.value.copy(
                    items = _gallery.value.items.map { if (it.name in selected) it.copy(starred = anyUnstarred) else it },
                    selected = emptySet(),
                )
                emit(ToastEvent.Res(if (anyUnstarred) R.string.gallery_starred_toast else R.string.gallery_unstarred_toast))
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    /**
     * Moves the selected items into a board ("none" removes them from any board).
     * The server API moves images (board_images/batch) but only copies videos
     * (videos/copy — there is no video-move route), so videos are skipped and the
     * user is told honestly rather than silently copying them.
     */
    fun moveSelectedToBoard(boardId: String?) {
        val server = currentServerUrl() ?: return
        val selected = _gallery.value.selected
        if (selected.isEmpty()) return
        val imageNames = _gallery.value.items.filter { it.name in selected && !it.isVideo }.map { it.name }
        val videoSkipped = _gallery.value.items.count { it.name in selected && it.isVideo }
        launchGuarded {
            try {
                if (imageNames.isNotEmpty()) {
                    if (boardId == null) {
                        invokeApi.removeImagesFromBoards(server, imageNames)
                    } else {
                        invokeApi.moveImagesToBoard(server, boardId, imageNames)
                    }
                }
                _gallery.value = _gallery.value.copy(selected = emptySet())
                if (videoSkipped > 0) {
                    emit(ToastEvent.Res(R.string.gallery_moved_videos_skipped, listOf(videoSkipped.toString())))
                } else {
                    emit(ToastEvent.Res(R.string.gallery_moved_toast, listOf(imageNames.size.toString())))
                }
                loadGalleryPage(reset = true)
                refreshBoards()
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    fun deleteSelected() {
        val server = currentServerUrl() ?: return
        val selected = _gallery.value.selected
        if (selected.isEmpty()) return
        val imageNames = _gallery.value.items.filter { it.name in selected && !it.isVideo }.map { it.name }
        val videoNames = _gallery.value.items.filter { it.name in selected && it.isVideo }.map { it.name }
        val names = imageNames + videoNames
        launchGuarded {
            try {
                invokeApi.deleteMedia(server, imageNames, videoNames)
                _gallery.value = _gallery.value.copy(
                    items = _gallery.value.items.filterNot { it.name in names },
                    total = (_gallery.value.total - names.size).coerceAtLeast(0),
                    selected = emptySet(),
                )
                emit(ToastEvent.Res(R.string.gallery_deleted_toast, listOf(names.size.toString())))
                refreshBoards()
            } catch (e: InvokeApiException) {
                if (e.httpCode == 401 || e.httpCode == 403) _authRequired.value = true else routeNativeError(e)
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    /** Saves every selected item to Pictures/Invoke / Movies/Invoke. */
    fun saveSelected() {
        val server = currentServerUrl() ?: return
        val selected = _gallery.value.selected
        if (selected.isEmpty()) return
        launchGuarded {
            var saved = 0
            _gallery.value.items.filter { it.name in selected }.forEach { item ->
                val kind = if (item.isVideo) UrlUtils.guessMediaKind(item.fullUrl, null) else MediaKind.IMAGE
                val outcome = mediaRepository.download(server, item.fullUrl, kind, item.name)
                if (outcome is com.invoke.mobile.data.SaveOutcome.Saved) saved++
            }
            _gallery.value = _gallery.value.copy(selected = emptySet())
            if (saved > 0) {
                emit(ToastEvent.Res(R.string.download_batch_done, listOf(saved.toString())))
            } else {
                emit(ToastEvent.Res(R.string.download_batch_empty))
            }
        }
    }

    /** Downloads every selected item and opens the system share sheet on the first one. */
    fun shareSelected(context: android.content.Context) {
        val server = currentServerUrl() ?: return
        val selected = _gallery.value.selected
        if (selected.isEmpty()) return
        launchGuarded {
            var firstUri: android.net.Uri? = null
            var firstKind: MediaKind? = null
            var saved = 0
            _gallery.value.items.filter { it.name in selected }.forEach { item ->
                val kind = if (item.isVideo) UrlUtils.guessMediaKind(item.fullUrl, null) else MediaKind.IMAGE
                val outcome = mediaRepository.download(server, item.fullUrl, kind, item.name)
                if (outcome is com.invoke.mobile.data.SaveOutcome.Saved) {
                    saved++
                    if (firstUri == null) {
                        firstUri = outcome.shareableUri
                        firstKind = outcome.kind
                    }
                }
            }
            _gallery.value = _gallery.value.copy(selected = emptySet())
            if (saved > 0) {
                emit(ToastEvent.Res(R.string.download_batch_done, listOf(saved.toString())))
                val uri = firstUri
                val kind = firstKind
                if (uri != null && kind != null) mediaRepository.share(context, uri, kind)
            } else {
                emit(ToastEvent.Res(R.string.download_batch_empty))
            }
        }
    }

    /** Uploads pictures/videos from the phone into the server's USER category. */

    /** Uploads picked images as intermediate inputs and attaches them as Generate references. */
    fun uploadGenerationReference(uris: List<android.net.Uri>, kind: String, isControl: Boolean, controlModelKey: String?) {
        val server = currentServerUrl() ?: run {
            emit(ToastEvent.Res(R.string.upload_no_server))
            return
        }
        launchGuarded {
            for (uri in uris) {
                try {
                    val name = mediaRepository.uploadReferenceImage(server, uri)
                    if (name != null) {
                        generation.addReferenceImage(name, kind, controlModelKey, isControl)
                    } else {
                        emit(ToastEvent.Text("Upload failed: server returned no image name"))
                    }
                } catch (e: Exception) {
                    emit(ToastEvent.Text(e.message ?: "Upload failed"))
                }
            }
        }
    }

    fun uploadFromPhone(uris: List<android.net.Uri>) {
        val server = currentServerUrl() ?: return
        if (uris.isEmpty()) return
        _gallery.value = _gallery.value.copy(uploading = true)
        launchGuarded {
            try {
                when (val outcome = mediaRepository.uploadMedia(server, uris)) {
                    is com.invoke.mobile.data.UploadOutcome.Success -> {
                        emit(ToastEvent.Res(R.string.upload_success, listOf(outcome.uploaded.toString())))
                        loadGalleryPage(reset = true)
                    }
                    is com.invoke.mobile.data.UploadOutcome.NeedsSignIn -> {
                        _authRequired.value = true
                        emit(ToastEvent.Res(R.string.gallery_upload_needs_signin))
                    }
                    is com.invoke.mobile.data.UploadOutcome.Failure ->
                        emit(ToastEvent.Res(R.string.upload_failed, listOf(outcome.detail)))
                }
            } finally {
                _gallery.value = _gallery.value.copy(uploading = false)
            }
        }
    }

    /** Generation details for the viewer (metadata dict + workflow display name). */
    data class ImageDetails(val metadataRows: List<Pair<String, String>>, val workflowName: String?)

    suspend fun loadItemDetails(item: GalleryItem): ImageDetails {
        val server = currentServerUrl() ?: return ImageDetails(emptyList(), null)
        val metadata = try {
            invokeApi.imageMetadata(server, item.name)
        } catch (_: Exception) {
            null
        }
        val workflowName = try {
            invokeApi.imageWorkflowName(server, item.name)
        } catch (_: Exception) {
            null
        }
        return ImageDetails(
            metadataRows = metadata?.let { com.invoke.mobile.data.api.InvokeApiParsing.parseMetadataRows(it) } ?: emptyList(),
            workflowName = workflowName,
        )
    }

    /** Stars/unstars an image (POST api/v1/images/star|unstar). Videos have no star route. */
    fun toggleStar(item: GalleryItem) {
        val server = currentServerUrl() ?: return
        launchGuarded {
            try {
                if (item.isVideo) {
                    invokeApi.setMediaStarred(server, emptyList(), listOf(item.name), !item.starred)
                } else {
                    invokeApi.setMediaStarred(server, listOf(item.name), emptyList(), !item.starred)
                }
                _gallery.value = _gallery.value.copy(
                    items = _gallery.value.items.map {
                        if (it.name == item.name) it.copy(starred = !item.starred) else it
                    },
                )
                _dashboard.value = _dashboard.value.copy(
                    recent = _dashboard.value.recent.map {
                        if (it.name == item.name) it.copy(starred = !item.starred) else it
                    },
                )
                emit(ToastEvent.Res(if (!item.starred) R.string.gallery_starred_toast else R.string.gallery_unstarred_toast))
            } catch (e: Exception) {
                routeNativeError(e)
            }
        }
    }

    // --- Queue ---

    fun refreshQueue() {
        val server = currentServerUrl() ?: return
        if (_queue.value.loading) return
        _queue.value = _queue.value.copy(loading = _queue.value.items.isEmpty(), error = null)
        launchGuarded {
            try {
                val status = invokeApi.queueStatus(server)
                val items = invokeApi.queueItems(server)
                _queue.value = _queue.value.copy(status = status, items = items, loading = false, error = null)
            } catch (e: Exception) {
                _queue.value = _queue.value.copy(loading = false, error = e.message ?: e.javaClass.simpleName)
                routeNativeError(e)
            }
        }
    }

    fun cancelQueueItem(itemId: Long) {
        val server = currentServerUrl() ?: return
        launchGuarded {
            try {
                invokeApi.cancelQueueItem(server, itemId)
                emit(ToastEvent.Res(R.string.queue_item_canceled_toast))
            } catch (e: Exception) {
                routeNativeError(e)
            }
            refreshQueue()
        }
    }

    fun clearQueue() {
        val server = currentServerUrl() ?: return
        launchGuarded {
            try {
                invokeApi.clearQueue(server)
                emit(ToastEvent.Res(R.string.queue_cleared_toast))
            } catch (e: Exception) {
                routeNativeError(e)
            }
            refreshQueue()
        }
    }

    fun setQueueProcessorPaused(paused: Boolean) {
        val server = currentServerUrl() ?: return
        launchGuarded {
            try {
                if (paused) invokeApi.pauseQueueProcessor(server) else invokeApi.resumeQueueProcessor(server)
            } catch (e: Exception) {
                routeNativeError(e)
            }
            refreshQueue()
            refreshDashboard()
        }
    }

    // --- Dashboard ---

    fun refreshDashboard() {
        val server = currentServerUrl() ?: return
        if (_dashboard.value.loading) return
        _dashboard.value = _dashboard.value.copy(loading = true, error = null)
        launchGuarded {
            try {
                val status = invokeApi.queueStatus(server)
                val recent = invokeApi.galleryItems(server, offset = 0, limit = 12).items
                val models = try {
                    invokeApi.models(server)
                } catch (_: Exception) {
                    // The models list is a dashboard nicety; queue/gallery errors still surface.
                    emptyList()
                }
                _dashboard.value = DashboardUiState(
                    status = status,
                    recent = recent,
                    models = models,
                    loading = false,
                    error = null,
                )
            } catch (e: Exception) {
                _dashboard.value = _dashboard.value.copy(loading = false, error = e.message ?: e.javaClass.simpleName)
                routeNativeError(e)
            }
        }
    }

    // --- Viewer actions ---

    /** Cookie + Bearer headers so the platform MediaPlayer can play authenticated videos. */
    fun mediaHeaders(url: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val cookie = android.webkit.CookieManager.getInstance().getCookie(url)
        if (!cookie.isNullOrBlank()) map["Cookie"] = cookie
        val token = activeProfile.value?.let { secureStore.getToken(it.id) }
        if (!token.isNullOrBlank()) map["Authorization"] = "Bearer $token"
        return map
    }

    /** Downloads media to Pictures/Invoke or Movies/Invoke, then opens the system share sheet. */
    fun downloadAndShare(url: String) {
        val server = currentServerUrl() ?: return
        val kind = UrlUtils.guessMediaKind(url, null)
        launchGuarded {
            when (val outcome = mediaRepository.download(server, url, kind, null)) {
                is com.invoke.mobile.data.SaveOutcome.Saved -> {
                    markSaved(outcome)
                    emit(ToastEvent.Res(R.string.download_saved, listOf(outcome.displayName)))
                    mediaRepository.share(getApplication(), outcome.shareableUri, outcome.kind)
                }
                is com.invoke.mobile.data.SaveOutcome.Failure ->
                    emit(ToastEvent.Res(R.string.download_failed, listOf(url, outcome.detail)))
            }
        }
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
                generation.onQueueItemFinished(batchId, failed = false, errorMessage = null)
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
                generation.onQueueItemFinished(batchId, failed = true, errorMessage = errorMessage)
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

            override fun onGenerationProgress(batchId: String?, itemId: String?, message: String?, percentage: Double?, previewDataUrl: String?) {
                generation.onGenerationProgress(batchId, itemId, message, percentage, previewDataUrl)
            }

            override fun onGenerationImage(batchId: String?, itemId: String?, imageName: String) {
                generation.onGenerationImage(batchId, itemId, imageName)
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

    fun addProfile(
        name: String,
        rawUrl: String,
        isTailscale: Boolean,
        loginUsername: String? = null,
        loginPassword: String? = null,
    ) {
        launchGuarded {
            val validated = UrlUtils.validate(rawUrl, R.string.error_invalid_url)
            when (validated) {
                is UrlValidation.Invalid -> emit(ToastEvent.Res(validated.errorRes))
                is UrlValidation.Valid -> {
                    val profile = ServerProfile.new(name.ifBlank { validated.value.displayHost }, rawUrl, isTailscale)
                    secureStore.addOrUpdate(profile)
                    if (!loginUsername.isNullOrBlank() && !loginPassword.isNullOrBlank()) {
                        secureStore.setLogin(profile.id, loginUsername, loginPassword)
                    }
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

package com.invoke.mobile.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import com.invoke.mobile.R
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.components.FileChooserHolder
import com.invoke.mobile.ui.components.DemoWebView
import com.invoke.mobile.ui.components.InvokeWebView
import kotlinx.coroutines.launch

private data class Shortcut(val labelRes: Int, val hash: String, val icon: ImageVector)

private val drawerShortcuts = listOf(
    Shortcut(R.string.nav_generate, "#/app?intent=generate", Icons.Filled.AutoAwesome),
    Shortcut(R.string.nav_canvas, "#/app?intent=canvas", Icons.Filled.Brush),
    Shortcut(R.string.nav_gallery, "#/", Icons.Filled.PhotoLibrary),
    Shortcut(R.string.nav_workflows, "#/app?intent=workflow", Icons.Filled.AccountTree),
    Shortcut(R.string.nav_upscale, "#/app?intent=upscale", Icons.Filled.PhotoSizeSelectLarge),
    Shortcut(R.string.nav_video, "#/app?intent=video", Icons.Filled.Movie),
    Shortcut(R.string.nav_models, "#/models", Icons.Filled.Memory),
    Shortcut(R.string.nav_queue, "#/app", Icons.Filled.ReceiptLong),
)

private val bottomBarShortcuts = listOf(
    Shortcut(R.string.nav_generate, "#/app?intent=generate", Icons.Filled.AutoAwesome),
    Shortcut(R.string.nav_canvas, "#/app?intent=canvas", Icons.Filled.Brush),
    Shortcut(R.string.nav_gallery, "#/", Icons.Filled.PhotoLibrary),
    Shortcut(R.string.nav_upscale, "#/app?intent=upscale", Icons.Filled.PhotoSizeSelectLarge),
    Shortcut(R.string.nav_video, "#/app?intent=video", Icons.Filled.Movie),
)

private fun selectedShortcutIndex(hash: String, list: List<Shortcut>): Int? {
    // Longest matching hash first so "#/app?intent=canvas" wins over "#/app".
    val ordered = list.withIndex().sortedByDescending { it.value.hash.length }
    for ((index, shortcut) in ordered) {
        if (hash.startsWith(shortcut.hash)) return index
    }
    return null
}

/**
 * Main app screen: full-screen WebView with top bar, drawer, bottom bar (phone) or no bar on
 * tablets (Invoke gets the full width), progress bar, offline/error overlays and fullscreen mode.
 * The WebView never leaves composition, so the page (and its sign-in) survives overlays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    activity: android.app.Activity,
    viewModel: InvokeViewModel,
    windowSizeClass: WindowSizeClass,
    fullscreen: Boolean,
    demoMode: Boolean,
    onFullScreenChanged: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenServers: () -> Unit,
    fileChooserHolder: FileChooserHolder,
) {
    val context = LocalContext.current
    val uiSettings by viewModel.uiSettings.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val reloadKey by viewModel.reloadKey.collectAsState()
    val pendingRoute by viewModel.pendingRoute.collectAsState()
    val pendingShareUrl by viewModel.pendingShareUrl.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val queueActive by viewModel.queueActive.collectAsState()
    val pendingShares by viewModel.pendingShareUris.collectAsState()

    var progress by remember { mutableStateOf(0) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var currentHash by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val serverUrl = remember(activeProfile?.baseUrl) {
        activeProfile?.let { profile ->
            (com.invoke.mobile.util.UrlUtils.validate(
                profile.baseUrl,
                R.string.error_invalid_url,
            ) as? com.invoke.mobile.util.UrlValidation.Valid)?.value
        }
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            uiSettings.generationNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Keep the screen awake during generations, if enabled.
    LaunchedEffect(uiSettings.keepScreenOn, queueActive) {
        val activity = context as? android.app.Activity
        if (activity != null) {
            if (uiSettings.keepScreenOn && queueActive) {
                activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Apply pending uploads from the share target once the web UI is live.
    LaunchedEffect(pendingShares) {
        if (pendingShares.isNotEmpty()) viewModel.uploadPendingShares()
    }

    if (!demoMode && (serverUrl == null || activeProfile == null)) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = false, // never steal edge swipes from the Canvas
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                )
                drawerShortcuts.forEach { shortcut ->
                    NavigationDrawerItem(
                        label = { Text(stringResource(shortcut.labelRes)) },
                        selected = currentHash.startsWith(shortcut.hash),
                        onClick = {
                            scope.launch { drawerState.close() }
                            viewModel.navigateToHash(shortcut.hash)
                        },
                        icon = { Icon(shortcut.icon, contentDescription = null) },
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch { drawerState.close() }
                            onOpenSettings()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = null)
                    Text(stringResource(R.string.nav_settings), modifier = Modifier.padding(start = 12.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch { drawerState.close() }
                            onOpenServers()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Dns, contentDescription = null)
                    Text(stringResource(R.string.nav_profiles), modifier = Modifier.padding(start = 12.dp))
                }
                if (demoMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { drawerState.close() }
                                viewModel.exitDemo()
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                        Text(stringResource(R.string.demo_exit), modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                if (!fullscreen) {
                    TopAppBar(
                        title = {
                            Text(
                                if (demoMode) stringResource(R.string.demo_title) else activeProfile?.name ?: "",
                                maxLines = 1,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.nav_open_drawer))
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.reload() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.nav_reload))
                            }
                            IconButton(onClick = { onFullScreenChanged(true) }) {
                                Icon(Icons.Filled.Fullscreen, contentDescription = stringResource(R.string.nav_fullscreen))
                            }
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.nav_open_drawer))
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_zoom)) },
                                    onClick = { menuOpen = false; viewModel.setWebViewZoom(!uiSettings.webViewZoom) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_desktop_width)) },
                                    onClick = { menuOpen = false; viewModel.setDesktopWidth(!uiSettings.desktopWidth) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_landscape)) },
                                    onClick = { menuOpen = false; viewModel.setLandscape(!uiSettings.landscape) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_download_media)) },
                                    onClick = {
                                        menuOpen = false
                                        webViewRef?.evaluateJavascript(
                                            com.invoke.mobile.bridge.WebScripts.collectMediaScript(),
                                        ) { result -> viewModel.saveMediaFromPage(result) }
                                    },
                                    leadingIcon = { Icon(Icons.Filled.Save, contentDescription = null) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_share_page)) },
                                    onClick = {
                                        menuOpen = false
                                        val url = webViewRef?.url ?: return@DropdownMenuItem
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, url)
                                        }
                                        context.startActivity(Intent.createChooser(send, null))
                                    },
                                    leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                )
                            }
                        },
                    )
                }
            },
            bottomBar = {
                if (!fullscreen && windowSizeClass.widthSizeClass == WindowWidthSizeClass.Compact) {
                    NavigationBar {
                        bottomBarShortcuts.forEach { shortcut ->
                            NavigationBarItem(
                                selected = selectedShortcutIndex(currentHash, bottomBarShortcuts) ==
                                    bottomBarShortcuts.indexOf(shortcut),
                                onClick = { viewModel.navigateToHash(shortcut.hash) },
                                icon = { Icon(shortcut.icon, contentDescription = stringResource(shortcut.labelRes)) },
                                label = { Text(stringResource(shortcut.labelRes)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (demoMode) {
                    DemoWebView(
                        activity = activity,
                        pendingRoute = pendingRoute,
                        fileChooserHolder = fileChooserHolder,
                        onRouteApplied = { viewModel.clearPendingRoute() },
                        onProgress = { progress = it },
                        onCanGoBack = { canGoBack = it },
                        onHashChanged = { currentHash = it },
                        onExternalLink = { url ->
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        onSaveBlob = { bytes, mime -> viewModel.saveBlob(bytes, mime) },
                        onWebViewCreated = { webViewRef = it },
                    )
                } else {
                    val currentServer = serverUrl
                    if (currentServer == null) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        InvokeWebView(
                            activity = activity,
                            server = currentServer,
                            uiSettings = uiSettings,
                            reloadKey = reloadKey,
                            pendingRoute = pendingRoute,
                            pendingShareUrl = pendingShareUrl,
                            fileChooserHolder = fileChooserHolder,
                            onRouteApplied = { viewModel.clearPendingRoute() },
                            onShareUrlApplied = { viewModel.consumeShareUrl() },
                            onExternalLink = { url ->
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                            onProgress = { progress = it },
                            onPageError = { pageError = it },
                            onCanGoBack = { canGoBack = it },
                            onHashChanged = { currentHash = it },
                            onDownloadRequest = { url -> viewModel.downloadUrl(url) },
                            onSaveBlob = { bytes, mime -> viewModel.saveBlob(bytes, mime) },
                            onCertificateError = { detail -> viewModel.reportCertificateIssue(detail) },
                            onWebViewCreated = { webViewRef = it },
                        )
                    }
                }

                if (progress < 100 && pageError == null) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                    )
                }

                if (!isOnline && pageError == null) {
                    OfflineOverlay(onRetry = { pageError = null; webViewRef?.reload() })
                } else if (pageError != null) {
                    ErrorOverlay(
                        message = pageError ?: "",
                        onRetry = {
                            pageError = null
                            webViewRef?.reload()
                        },
                    )
                }

                if (fullscreen) {
                    IconButton(
                        onClick = { onFullScreenChanged(false) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(36.dp),
                    ) {
                        Icon(Icons.Filled.FullscreenExit, contentDescription = stringResource(R.string.nav_exit_fullscreen))
                    }
                }

                // Share chip for the most recent saved file.
                val lastSaved by viewModel.lastSaved.collectAsState()
                if (lastSaved != null && !fullscreen) {
                    androidx.compose.material3.Surface(
                        shadowElevation = 4.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        ) {
                            Text(
                                stringResource(R.string.download_saved, lastSaved!!.displayName),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            IconButton(onClick = { viewModel.shareLastSaved(context) }) {
                                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.download_share))
                            }
                        }
                    }
                }
            }
        }
    }

    // Back button: navigate web history before exiting the app.
    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }
    BackHandler(enabled = fullscreen && !canGoBack) {
        onFullScreenChanged(false)
    }
}

@Composable
private fun OfflineOverlay(onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.home_offline_title)) },
            text = { Text(stringResource(R.string.home_offline_body)) },
            confirmButton = {
                Button(onClick = onRetry) { Text(stringResource(R.string.home_retry)) }
            },
        )
    }
}

@Composable
private fun ErrorOverlay(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.home_error_title)) },
            text = { Text(stringResource(R.string.home_error_body, message)) },
            confirmButton = {
                Button(onClick = onRetry) { Text(stringResource(R.string.home_retry)) }
            },
        )
    }
}

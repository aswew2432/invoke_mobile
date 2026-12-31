package com.invoke.mobile

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.invoke.mobile.ui.AppTab
import com.invoke.mobile.ui.ConnectionUi
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.ToastEvent
import com.invoke.mobile.ui.components.FileChooserHolder
import com.invoke.mobile.ui.components.FileChooserResult
import com.invoke.mobile.ui.i18n.applyAppLocale
import com.invoke.mobile.ui.i18n.isRtlLanguage
import com.invoke.mobile.ui.screens.GenerationScreen
import com.invoke.mobile.ui.screens.GalleryScreen
import com.invoke.mobile.ui.screens.HomeScreen
import com.invoke.mobile.ui.screens.LockScreen
import com.invoke.mobile.ui.screens.LoginScreen
import com.invoke.mobile.ui.screens.NativeDashboardScreen
import com.invoke.mobile.ui.screens.QueueScreen
import com.invoke.mobile.ui.screens.SettingsScreen
import com.invoke.mobile.ui.screens.SetupScreen
import com.invoke.mobile.ui.theme.InvokeTheme

private val appTabs = listOf(
    Triple(AppTab.HOME, Icons.Filled.Home, R.string.nav_home),
    Triple(AppTab.GENERATE, Icons.Filled.AutoAwesome, R.string.nav_generate),
    Triple(AppTab.GALLERY, Icons.Filled.PhotoLibrary, R.string.nav_gallery),
    Triple(AppTab.QUEUE, Icons.Filled.ReceiptLong, R.string.nav_queue),
    Triple(AppTab.WEBUI, Icons.Filled.Public, R.string.nav_webui),
)

class MainActivity : FragmentActivity() {

    private val viewModel: InvokeViewModel by viewModels()
    private val fileChooserHolder = FileChooserHolder()

    private var fullscreen by mutableStateOf(false)
    private var settingsOpen by mutableStateOf(false)
    private var serversOpen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        viewModel.handleIntent(intent)
        setContent {
            Root()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIntent(intent)
    }

    override fun onStop() {
        viewModel.onAppHidden()
        CookieManager.getInstance().flush()
        super.onStop()
    }

    @Deprecated("Used by the WebView file chooser bridge")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FileChooserResult.REQUEST) {
            FileChooserResult.deliver(fileChooserHolder, resultCode, data)
        }
    }

    private fun toast(event: ToastEvent) {
        val message = when (event) {
            is ToastEvent.Res -> getString(event.id, *event.args.toTypedArray())
            is ToastEvent.Text -> event.message
        }
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun applyFullScreen(fullscreenOn: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreenOn) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun applyOrientation(landscape: Boolean) {
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    @Composable
    private fun Root() {
        val windowSizeClass = calculateWindowSizeClass(this)
        val uiSettings by viewModel.uiSettings.collectAsStateWithLifecycle()
        val locked by viewModel.locked.collectAsStateWithLifecycle()
        val profiles by viewModel.profiles.collectAsStateWithLifecycle()
        val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
        val connection by viewModel.connection.collectAsStateWithLifecycle()
        val certIssue by viewModel.certificateIssue.collectAsStateWithLifecycle()

        // Language switching + RTL for the app's own screens.
        val wrappedContext = remember(uiSettings.language) {
            applyAppLocale(this@MainActivity, uiSettings.language)
        }
        CompositionLocalProvider(
            // The locale-wrapped context below is a ContextWrapper, not the Activity, so the
            // ActivityResult registry owner must be provided explicitly — otherwise
            // rememberLauncherForActivityResult cannot find the real registry and crashes.
            LocalActivityResultRegistryOwner provides this@MainActivity,
            LocalOnBackPressedDispatcherOwner provides this@MainActivity,
            LocalContext provides wrappedContext,
            LocalLayoutDirection provides if (isRtlLanguage(uiSettings.language)) LayoutDirection.Rtl else LayoutDirection.Ltr,
        ) {
            InvokeTheme(settings = uiSettings) {
                LaunchedEffect(Unit) {
                    viewModel.events.collect { event -> toast(event) }
                }
                LaunchedEffect(fullscreen) { applyFullScreen(fullscreen) }
                LaunchedEffect(uiSettings.landscape) { applyOrientation(uiSettings.landscape) }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (activeProfile != null) {
                        val appTab by viewModel.appTab.collectAsStateWithLifecycle()
                        val expanded = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            ) {
                                if (expanded && !fullscreen) {
                                    NavigationRail {
                                        appTabs.forEach { (tab, icon, labelRes) ->
                                            NavigationRailItem(
                                                selected = appTab == tab,
                                                onClick = { viewModel.setAppTab(tab) },
                                                icon = { Icon(icon, contentDescription = stringResource(labelRes)) },
                                                label = { Text(stringResource(labelRes)) },
                                            )
                                        }
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    // The WebView stays composed so the page (and its sign-in)
                                    // survive tab switches; it is simply hidden under native tabs.
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .alpha(if (appTab == AppTab.WEBUI) 1f else 0f),
                                    ) {
                                        HomeScreen(
                                            activity = this@MainActivity,
                                            viewModel = viewModel,
                                            windowSizeClass = windowSizeClass,
                                            fullscreen = fullscreen,
                                            onFullScreenChanged = { fullscreen = it },
                                            onOpenSettings = { settingsOpen = true },
                                            onOpenServers = { serversOpen = true },
                                            fileChooserHolder = fileChooserHolder,
                                            tabActive = appTab == AppTab.WEBUI,
                                        )
                                    }
                                    if (appTab == AppTab.HOME) {
                                        NativeDashboardScreen(
                                            viewModel = viewModel,
                                            onOpenSettings = { settingsOpen = true },
                                        )
                                    }
                                    if (appTab == AppTab.GENERATE) {
                                        GenerationScreen(viewModel)
                                    }
                                    if (appTab == AppTab.GALLERY) {
                                        GalleryScreen(viewModel)
                                    }
                                    if (appTab == AppTab.QUEUE) {
                                        QueueScreen(viewModel)
                                    }
                                }
                            }
                            if (!expanded && !fullscreen) {
                                NavigationBar {
                                    appTabs.forEach { (tab, icon, labelRes) ->
                                        NavigationBarItem(
                                            selected = appTab == tab,
                                            onClick = { viewModel.setAppTab(tab) },
                                            icon = { Icon(icon, contentDescription = stringResource(labelRes)) },
                                            label = { Text(stringResource(labelRes)) },
                                        )
                                    }
                                }
                            }
                        }

                        if (settingsOpen) {
                            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                                SettingsScreen(
                                    uiSettings = uiSettings,
                                    profiles = profiles,
                                    activeId = activeProfile?.id,
                                    onSetTheme = viewModel::setTheme,
                                    onSetDynamicColor = viewModel::setDynamicColor,
                                    onSetLanguage = viewModel::setLanguage,
                                    onSetAutoSwitch = viewModel::setAutoSwitch,
                                    onSetZoom = viewModel::setWebViewZoom,
                                    onSetDesktopWidth = viewModel::setDesktopWidth,
                                    onSetLandscape = viewModel::setLandscape,
                                    onSetKeepScreenOn = viewModel::setKeepScreenOn,
                                    onSetBiometric = viewModel::setBiometricLock,
                                    onSetNotifications = viewModel::setGenerationNotifications,
                                    onSetBackgroundMonitor = viewModel::setBackgroundMonitor,
                                    onSetActiveProfile = { viewModel.setActiveProfile(it); settingsOpen = false },
                                    onTestAll = viewModel::testAllProfiles,
                                    onDeleteProfile = viewModel::deleteProfile,
                                    onOpenServers = { settingsOpen = false; serversOpen = true },
                                    onClose = { settingsOpen = false },
                                )
                            }
                        }

                        if (serversOpen) {
                            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                                SetupScreen(
                                    profiles = profiles,
                                    activeId = activeProfile?.id,
                                    testing = connection is ConnectionUi.Testing,
                                    testResult = connection,
                                    autoSwitch = uiSettings.autoSwitch,
                                    onAddProfile = { name, url, isTailscale, username, password ->
                                        viewModel.addProfile(name, url, isTailscale, username, password)
                                    },
                                    onSetActive = {
                                        viewModel.setActiveProfile(it)
                                        serversOpen = false
                                    },
                                    onDelete = viewModel::deleteProfile,
                                    onTestAll = viewModel::testAllProfiles,
                                    onSetAutoSwitch = viewModel::setAutoSwitch,
                                    onContinue = { serversOpen = false },
                                )
                            }
                        }
                    } else {
                        SetupScreen(
                            profiles = profiles,
                            activeId = activeProfile?.id,
                            testing = connection is ConnectionUi.Testing,
                            testResult = connection,
                            autoSwitch = uiSettings.autoSwitch,
                            onAddProfile = { name, url, isTailscale, username, password ->
                                viewModel.addProfile(name, url, isTailscale, username, password)
                            },
                            onSetActive = viewModel::setActiveProfile,
                            onDelete = viewModel::deleteProfile,
                            onTestAll = viewModel::testAllProfiles,
                            onSetAutoSwitch = viewModel::setAutoSwitch,
                            onContinue = { },
                        )
                    }

                    if (locked) {
                        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            LockScreen(activity = this@MainActivity, onUnlocked = viewModel::unlock)
                        }
                    }

                    certIssue?.let { issue ->
                        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            com.invoke.mobile.ui.screens.CertificateScreen(
                                serverName = issue.serverName,
                                message = issue.message,
                                onRetry = viewModel::retryCertificateIssue,
                                onChangeServer = {
                                    viewModel.dismissCertificateIssue()
                                    if (activeProfile != null) {
                                        settingsOpen = false
                                        serversOpen = true
                                    }
                                },
                            )
                        }
                    }

                    val authRequired by viewModel.authRequired.collectAsStateWithLifecycle()
                    if (authRequired && certIssue == null && !locked) {
                        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            LoginScreen(
                                serverName = activeProfile?.name ?: activeProfile?.baseUrl ?: "",
                                onSignIn = viewModel::login,
                                onDismiss = viewModel::dismissSignIn,
                            )
                        }
                    }
                }
            }
        }
    }
}

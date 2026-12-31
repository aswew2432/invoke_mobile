package com.invoke.mobile.ui.components

import android.annotation.SuppressLint
import android.app.Activity
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.invoke.mobile.bridge.InvokeBridge

/** Synthetic https origin for the bundled demo page; nothing outside this page is contacted. */
private const val DEMO_BASE_URL = "https://demo.invoke.local/"

private fun hashOf(url: String): String {
    val index = url.indexOf('#')
    return if (index >= 0) url.substring(index) else ""
}

/**
 * Demo mode WebView: loads the bundled mock Invoke UI from assets with the same JavaScript
 * bridge and file chooser as the real view, so the app chrome is fully explorable offline.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DemoWebView(
    activity: Activity,
    pendingRoute: String?,
    fileChooserHolder: FileChooserHolder,
    onRouteApplied: () -> Unit,
    onProgress: (Int) -> Unit,
    onCanGoBack: (Boolean) -> Unit,
    onHashChanged: (String) -> Unit,
    onExternalLink: (String) -> Unit,
    onSaveBlob: (ByteArray, String) -> Unit,
    onWebViewCreated: (WebView) -> Unit = {},
) {
    val context = LocalContext.current
    val demoHtml = remember {
        runCatching {
            context.assets.open("demo/index.html").use { stream -> stream.readBytes().toString(Charsets.UTF_8) }
        }.getOrDefault(
            "<!doctype html><html><body style=\"background:#0b0b10;color:#eee;font-family:sans-serif\">" +
                "<h2 style=\"padding:24px\">Demo unavailable</h2></body></html>",
        )
    }
    val webView = remember {
        WebView(context).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            addJavascriptInterface(InvokeBridge(onSaveBlob), InvokeBridge.NAME)
        }.also { onWebViewCreated(it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    DisposableEffect(Unit) {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith(DEMO_BASE_URL)) return false
                onExternalLink(url)
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                // Policy: SSL errors are never ignored, also in demo mode.
                handler.cancel()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                onCanGoBack(view.canGoBack())
                onHashChanged(hashOf(url))
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                onCanGoBack(view.canGoBack())
                onHashChanged(hashOf(url))
            }
        }
        webView.webChromeClient = makeChromeClient(activity, fileChooserHolder, onProgress)
        webView.loadDataWithBaseURL(DEMO_BASE_URL, demoHtml, "text/html", "utf-8", null)
        onDispose { }
    }

    DisposableEffect(pendingRoute) {
        val route = pendingRoute
        if (route != null) {
            val safe = route.replace("\\", "\\\\").replace("'", "\\'")
            webView.evaluateJavascript("window.location.hash = '$safe';", null)
            onRouteApplied()
        }
        onDispose { }
    }

    AndroidView(
        factory = { webView },
        modifier = androidx.compose.ui.Modifier,
    )
}

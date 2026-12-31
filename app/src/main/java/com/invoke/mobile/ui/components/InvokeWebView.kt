package com.invoke.mobile.ui.components

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.viewinterop.AndroidView
import com.invoke.mobile.bridge.InvokeBridge
import com.invoke.mobile.bridge.WebScripts
import com.invoke.mobile.ui.UiSettings
import com.invoke.mobile.util.ServerUrl
import java.io.File

/** Holds the file-chooser callback between the WebChromeClient request and the ActivityResult. */
class FileChooserHolder {
    var callback: ValueCallback<Array<Uri>>? = null
}

/**
 * The single full-screen WebView hosting the complete Invoke web UI.
 * JavaScript, DOM storage, cookies, WebSockets, multi-part file chooser and downloads are enabled;
 * external links go to the browser; SSL errors are never ignored.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InvokeWebView(
    activity: Activity,
    server: ServerUrl,
    uiSettings: UiSettings,
    reloadKey: Int,
    pendingRoute: String?,
    pendingShareUrl: String?,
    fileChooserHolder: FileChooserHolder,
    onRouteApplied: () -> Unit,
    onShareUrlApplied: () -> Unit,
    onExternalLink: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onPageError: (String?) -> Unit,
    onCanGoBack: (Boolean) -> Unit,
    onHashChanged: (String) -> Unit,
    onDownloadRequest: (String) -> Unit,
    onSaveBlob: (ByteArray, String) -> Unit,
    onCertificateError: (String) -> Unit = {},
    onWebViewCreated: (WebView) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.safeBrowsingEnabled = true
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            addJavascriptInterface(InvokeBridge(onSaveBlob), InvokeBridge.NAME)
            setDownloadListener { url, _, _, _, _ ->
                if (url.startsWith("blob:")) {
                    evaluateJavascript(WebScripts.fetchBlobScript(url), null)
                } else {
                    onDownloadRequest(url)
                }
            }
        }.also { onWebViewCreated(it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    DisposableEffect(server.baseUrl, reloadKey) {
        val sameServer = webView.url != null && webView.url?.startsWith(server.baseUrl) == true
        if (!sameServer || reloadKey == 0) {
            webView.webViewClient = makeClient(
                server,
                onExternalLink,
                onPageError,
                onCanGoBack,
                onHashChanged,
                uiSettings,
                onCertificateError,
            )
            webView.webChromeClient = makeChromeClient(activity, fileChooserHolder, onProgress)
            webView.loadUrl(server.baseUrl)
        } else {
            webView.reload()
        }
        onDispose { }
    }

    // Apply the desktop-width viewport override live, without waiting for a reload.
    DisposableEffect(uiSettings.desktopWidth) {
        val content = if (uiSettings.desktopWidth) "width=1280" else "width=device-width, initial-scale=1"
        val safe = content.replace("'", "\\'")
        webView.evaluateJavascript(
            """
            (function() {
              var m = document.querySelector('meta[name="viewport"]');
              if (!m) {
                m = document.createElement('meta');
                m.setAttribute('name', 'viewport');
                if (document.head) document.head.appendChild(m);
              }
              m.setAttribute('content', '$safe');
            })();
            """.trimIndent(),
            null,
        )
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

    DisposableEffect(pendingShareUrl) {
        val url = pendingShareUrl
        if (url != null) {
            if (server.isSameOrigin(url) || url.startsWith(server.baseUrl)) {
                webView.loadUrl(url)
            } else {
                onExternalLink(url)
            }
            onShareUrlApplied()
        }
        onDispose { }
    }

    AndroidView(
        factory = { webView },
        update = { wv ->
            wv.settings.setSupportZoom(uiSettings.webViewZoom)
            wv.settings.builtInZoomControls = uiSettings.webViewZoom
            wv.settings.displayZoomControls = false
        },
        modifier = androidx.compose.ui.Modifier,
    )
}

private fun extractHash(url: String): String? {
    val index = url.indexOf('#')
    return if (index >= 0) url.substring(index) else null
}

private fun makeClient(
    server: ServerUrl,
    onExternalLink: (String) -> Unit,
    onPageError: (String?) -> Unit,
    onCanGoBack: (Boolean) -> Unit,
    onHashChanged: (String) -> Unit,
    uiSettings: UiSettings,
    onCertificateError: (String) -> Unit,
): WebViewClient = object : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (server.isSameOrigin(url) || url.startsWith(server.baseUrl)) return false
        // Anything else (external https, mailto, tel, intent, http) opens in the normal browser.
        onExternalLink(url)
        return true
    }

    override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
        // Security policy: never ignore SSL errors. Block the load and surface the
        // dedicated "certificate not trusted" screen; the user must fix trust on the device.
        handler.cancel()
        onPageError(null)
        onCertificateError(com.invoke.mobile.util.CertIssues.describeSslError(error.primaryError))
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame && error.errorCode != WebViewClient.ERROR_FAILED_SSL_HANDSHAKE) {
            // SSL handshake failures are handled by onReceivedSslError above.
            onPageError(error.description?.toString() ?: error.errorCode.toString())
        }
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: android.webkit.WebResourceResponse) {
        if (request.isForMainFrame && errorResponse.statusCode >= 400) {
            onPageError("HTTP ${errorResponse.statusCode}")
        }
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        onCanGoBack(view.canGoBack())
        extractHash(url)?.let { onHashChanged(it) }
    }

    override fun onPageFinished(view: WebView, url: String) {
        super.onPageFinished(view, url)
        onPageError(null)
        onCanGoBack(view.canGoBack())
        extractHash(url)?.let { onHashChanged(it) }
        val content = if (uiSettings.desktopWidth) "width=1280" else "width=device-width, initial-scale=1"
        val safe = content.replace("'", "\\'")
        view.evaluateJavascript(
            """
            (function() {
              var m = document.querySelector('meta[name="viewport"]');
              if (!m) {
                m = document.createElement('meta');
                m.setAttribute('name', 'viewport');
                if (document.head) document.head.appendChild(m);
              }
              m.setAttribute('content', '$safe');
            })();
            """.trimIndent(),
            null,
        )
    }

    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        onPageError("WebView renderer crashed. Reload to try again.")
        return true
    }
}

internal fun makeChromeClient(
    activity: Activity,
    holder: FileChooserHolder,
    onProgress: (Int) -> Unit,
): WebChromeClient = object : WebChromeClient() {

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        onProgress(newProgress)
    }

    override fun onShowFileChooser(
        view: WebView?,
        callback: ValueCallback<Array<Uri>>,
        params: FileChooserParams,
    ): Boolean {
        holder.callback?.onReceiveValue(null)
        holder.callback = callback

        val acceptTypes = params.acceptTypes.filter { it.isNotBlank() }
        val pickType = when {
            acceptTypes.size == 1 && acceptTypes[0].contains('/') -> acceptTypes[0]
            acceptTypes.isNotEmpty() && acceptTypes.all { it.startsWith("image") } -> "image/*"
            acceptTypes.isNotEmpty() && acceptTypes.all { it.startsWith("video") } -> "video/*"
            else -> "*/*"
        }
        val getContent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = pickType
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
        }
        val chooser = Intent.createChooser(getContent, null)
        val cameraIntents = buildCameraIntents(activity)
        if (cameraIntents.isNotEmpty()) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, cameraIntents.toTypedArray())
        }
        return try {
            activity.startActivityForResult(chooser, FileChooserResult.REQUEST)
            true
        } catch (_: Exception) {
            holder.callback = null
            false
        }
    }

    private fun buildCameraIntents(activity: Activity): List<Intent> {
        val captureDir = File(activity.cacheDir, "camera").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val imageFile = File(captureDir, "capture_$stamp.jpg")
        val videoFile = File(captureDir, "capture_$stamp.mp4")
        val imageUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", imageFile)
        val videoUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", videoFile)
        val image = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, imageUri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val video = Intent(android.provider.MediaStore.ACTION_VIDEO_CAPTURE).apply {
            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, videoUri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val result = mutableListOf<Intent>()
        runCatching { if (image.resolveActivity(activity.packageManager) != null) result.add(image) }
        runCatching { if (video.resolveActivity(activity.packageManager) != null) result.add(video) }
        return result
    }

    override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
        // Minimal permissions policy: the WebView never gets camera/mic access.
        request.deny()
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) {
        callback?.invoke(origin, false, false)
    }
}

/** Result bridge for the file chooser, called by MainActivity's ActivityResult handler. */
object FileChooserResult {
    const val REQUEST = 4210

    fun deliver(holder: FileChooserHolder, resultCode: Int, data: Intent?) {
        val parsed = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        holder.callback?.onReceiveValue(parsed)
        holder.callback = null
    }
}

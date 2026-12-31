package com.invoke.mobile.bridge

import android.webkit.JavascriptInterface

/**
 * JavaScript bridge exposed to the Invoke web UI as `window.InvokeMobile`.
 * It only receives blob data the page itself hands over — the bearer token is never exposed to JS.
 */
class InvokeBridge(
    private val onSaveBlob: (bytes: ByteArray, mime: String) -> Unit,
) {
    @JavascriptInterface
    fun saveBlob(base64: String, suggestedName: String?, mime: String?) {
        val bytes = runCatching { android.util.Base64.decode(base64, android.util.Base64.DEFAULT) }.getOrNull() ?: return
        onSaveBlob(bytes, mime ?: "application/octet-stream")
    }

    companion object {
        const val NAME = "InvokeMobile"
    }
}

object WebScripts {

    /**
     * Collects gallery image/video URLs rendered on the current page (Invoke renders real
     * /api/v1/images/i/... and /api/v1/videos/i/... media URLs for gallery content).
     */
    fun collectMediaScript(): String = """
        (function() {
          var seen = {}; var out = [];
          var base = window.location.origin + window.location.pathname;
          function scan(el) {
            var raw = el.currentSrc || el.src || el.href;
            if (!raw || raw.indexOf('http') !== 0) return;
            if (raw.indexOf('/api/v1/images/i/') === -1 && raw.indexOf('/api/v1/videos/i/') === -1) return;
            var abs; try { abs = new URL(raw, base).toString(); } catch (e) { return; }
            if (seen[abs]) return; seen[abs] = 1;
            out.push({url: abs, kind: raw.indexOf('/videos/') !== -1 ? 'video' : 'image'});
          }
          var els = document.querySelectorAll('img, video, a');
          for (var i = 0; i < els.length; i++) scan(els[i]);
          return JSON.stringify(out);
        })();
    """.trimIndent()

    /** Fetches a blob: URL with the page's own credentials and posts it to the native bridge. */
    fun fetchBlobScript(blobUrl: String): String {
        val safeUrl = blobUrl.replace("\\", "\\\\").replace("'", "\\'")
        return """
        (function() {
          var url = '@BLOB_URL@';
          fetch(url).then(function(r) {
            if (!r.ok) throw new Error('HTTP ' + r.status);
            return r.blob();
          }).then(function(b) {
            var fr = new FileReader();
            fr.onload = function() {
              var dataUrl = String(fr.result);
              var idx = dataUrl.indexOf(',');
              if (idx === -1) return;
              window.InvokeMobile.saveBlob(dataUrl.substring(idx + 1), 'invoke_media', b.type || 'application/octet-stream');
            };
            fr.readAsDataURL(b);
          }).catch(function(e) { console.warn('InvokeMobile blob fetch failed', e); });
        })();
        """.trimIndent().replace("@BLOB_URL@", safeUrl)
    }
}

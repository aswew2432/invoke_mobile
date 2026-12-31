package com.invoke.mobile.ui

/**
 * Top-level tabs of the app shell. WEBUI hosts the complete Invoke web page (Canvas,
 * workflows editor, everything); HOME / GALLERY / QUEUE are native screens that talk
 * to the server's REST API directly.
 */
enum class AppTab {
    HOME,
    GENERATE,
    GALLERY,
    QUEUE,
    WEBUI,
}

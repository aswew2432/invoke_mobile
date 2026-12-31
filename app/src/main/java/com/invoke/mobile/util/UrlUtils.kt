package com.invoke.mobile.util

import java.net.URL

/**
 * Normalized, validated HTTPS address of an InvokeAI deployment.
 * `baseUrl` always ends with "/", so hash routes and relative API paths can be appended safely.
 */
data class ServerUrl(
    val scheme: String,
    val host: String,
    val port: Int,
    val basePath: String,
    val baseUrl: String,
    val origin: String,
) {
    val displayHost: String get() = if (port == -1) host else "$host:$port"

    fun apiUrl(path: String): String = baseUrl + path.removePrefix("/")

    fun hashUrl(hash: String): String = baseUrl + hash.removePrefix("#").let { "#$it" }

    fun socketPath(): String = basePath.trimEnd('/') + "/ws/socket.io"

    fun isSameOrigin(candidate: String): Boolean {
        val parsed = runCatching { URL(candidate) }.getOrNull() ?: return false
        if (parsed.protocol != scheme || !parsed.host.equals(host, ignoreCase = true)) return false
        val candidatePort = if (parsed.port == -1) parsed.defaultPort else parsed.port
        val expectedPort = if (port == -1) URL(scheme, host, "").defaultPort else port
        if (candidatePort != expectedPort) return false
        val prefix = basePath.trimEnd('/')
        return prefix.isEmpty() || parsed.path == prefix || parsed.path.startsWith("$prefix/")
    }
}

sealed interface UrlValidation {
    data class Valid(val value: ServerUrl) : UrlValidation
    data class Invalid(val errorRes: Int) : UrlValidation
}

object UrlUtils {

    /** Strictly accepts https:// only, with optional port and optional deployment subpath. */
    fun validate(input: String, errorRes: Int): UrlValidation {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return UrlValidation.Invalid(com.invoke.mobile.R.string.error_empty_url)

        val url = runCatching { URL(trimmed) }.getOrNull()
            ?: return UrlValidation.Invalid(errorRes)
        if (!url.protocol.equals("https", ignoreCase = true)) {
            return UrlValidation.Invalid(com.invoke.mobile.R.string.error_http_not_allowed)
        }
        if (url.host.isBlank()) {
            return UrlValidation.Invalid(errorRes)
        }
        if (url.userInfo != null) {
            return UrlValidation.Invalid(com.invoke.mobile.R.string.error_credentials_in_url)
        }
        if (url.query != null || url.ref != null) {
            return UrlValidation.Invalid(errorRes)
        }
        if (url.port < -1 || url.port > 65535) {
            return UrlValidation.Invalid(errorRes)
        }
        val path = url.path.ifEmpty { "/" }
        if (path.contains("..") || path.contains('\\')) {
            return UrlValidation.Invalid(errorRes)
        }
        val basePath = if (path == "/") "" else path.trimEnd('/')
        val origin = if (url.port == -1) "https://${url.host}" else "https://${url.host}:${url.port}"
        val baseUrl = "$origin$basePath/"
        return UrlValidation.Valid(
            ServerUrl(
                scheme = "https",
                host = url.host,
                port = url.port,
                basePath = basePath,
                baseUrl = baseUrl,
                origin = origin,
            )
        )
    }

    /** Routes that exist in InvokeAI 7.0.2's hash router. */
    const val ROUTE_HOME = "#/"
    const val ROUTE_APP = "#/app"
    const val ROUTE_MODELS = "#/models"
    const val ROUTE_PREFERENCES = "#/preferences"
    const val ROUTE_WORKFLOWS_NODE = "#/nodes"
    const val ROUTE_PROJECTS = "#/projects"

    fun intentRoute(intent: String): String = "$ROUTE_APP?intent=$intent"

    fun guessMediaKind(url: String, contentType: String?): MediaKind {
        val lowerUrl = url.lowercase()
        val type = contentType?.lowercase().orEmpty()
        return when {
            type.startsWith("video/") || lowerUrl.contains("/videos/") || lowerUrl.endsWith(".mp4") ||
                lowerUrl.endsWith(".webm") || lowerUrl.endsWith(".mov") -> MediaKind.VIDEO
            else -> MediaKind.IMAGE
        }
    }
}

enum class MediaKind(val folder: String, val mime: String) {
    IMAGE("Pictures/Invoke", "image/png"),
    VIDEO("Movies/Invoke", "video/mp4");
}

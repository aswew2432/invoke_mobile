package com.invoke.mobile.data.api

import com.invoke.mobile.util.ServerUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Typed client for the InvokeAI REST API used by the app's native screens.
 *
 * All requests go through the shared [OkHttpClient] (HTTPS-only, system+user CA trust,
 * WebView cookie jar, Bearer token from SecureStore). Endpoints verified against the
 * InvokeAI 7.0.2 source:
 *  - GET  api/v1/gallery/items/            (OffsetPaginatedResults[GalleryItem])
 *  - GET  api/v1/queue/default/list_all    (list[SessionQueueItem])
 *  - GET  api/v1/queue/default/status      (SessionQueueAndProcessorStatus)
 *  - PUT  api/v1/queue/default/i/{id}/cancel
 *  - PUT  api/v1/queue/default/clear
 *  - PUT  api/v1/queue/default/processor/pause | resume
 *  - GET  api/v2/models/                   (ModelsList)
 *  - POST api/v1/auth/login                (multiuser token login)
 */
class InvokeApi(private val client: OkHttpClient) {

    suspend fun galleryItems(
        server: ServerUrl,
        offset: Int,
        limit: Int = 50,
        mediaKind: String? = null,
        starred: Boolean? = null,
        search: String? = null,
    ): GalleryPage = withContext(Dispatchers.IO) {
        val base = server.apiUrl("api/v1/gallery/items/").toHttpUrlOrNull()
            ?: throw InvokeApiException("Invalid server URL")
        val url = base.newBuilder()
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("order_dir", "DESCENDING")
            .addQueryParameter("starred_first", "true")
            .apply {
                if (!mediaKind.isNullOrBlank()) addQueryParameter("media_kind", mediaKind)
                if (starred != null) addQueryParameter("starred", starred.toString())
                if (!search.isNullOrBlank()) addQueryParameter("search_term", search)
            }
            .build()
        val body = execute(url)
        InvokeApiParsing.parseGalleryPage(body, server.origin, offset)
    }

    suspend fun queueItems(server: ServerUrl): List<QueueItem> = withContext(Dispatchers.IO) {
        val body = execute(server.apiUrl("api/v1/queue/default/list_all").toHttpUrl()!!)
        InvokeApiParsing.parseQueueItems(body)
    }

    suspend fun queueStatus(server: ServerUrl): QueueStatus = withContext(Dispatchers.IO) {
        val body = execute(server.apiUrl("api/v1/queue/default/status").toHttpUrl()!!)
        InvokeApiParsing.parseQueueStatus(body)
    }

    /** Returns the number of items the server deleted. */
    suspend fun clearQueue(server: ServerUrl): Int = withContext(Dispatchers.IO) {
        val response = put(server, "api/v1/queue/default/clear")
        runCatching { JSONObject(response).optInt("deleted", -1) }.getOrDefault(-1)
    }

    suspend fun cancelQueueItem(server: ServerUrl, itemId: Long) = withContext(Dispatchers.IO) {
        put(server, "api/v1/queue/default/i/$itemId/cancel")
        Unit
    }

    suspend fun pauseQueueProcessor(server: ServerUrl) = withContext(Dispatchers.IO) {
        put(server, "api/v1/queue/default/processor/pause")
        Unit
    }

    suspend fun resumeQueueProcessor(server: ServerUrl) = withContext(Dispatchers.IO) {
        put(server, "api/v1/queue/default/processor/resume")
        Unit
    }

    suspend fun models(server: ServerUrl): List<ModelInfo> = withContext(Dispatchers.IO) {
        val body = execute(server.apiUrl("api/v2/models/").toHttpUrl()!!)
        InvokeApiParsing.parseModels(body)
    }

    /** Stars/unstars images (POST api/v1/images/star or /unstar with {"image_names": [...]}). */
    suspend fun setImagesStarred(server: ServerUrl, imageNames: List<String>, starred: Boolean) =
        withContext(Dispatchers.IO) {
            val path = if (starred) "api/v1/images/star" else "api/v1/images/unstar"
            val payload = JSONObject().put("image_names", JSONArray(imageNames))
            val request = Request.Builder()
                .url(server.apiUrl(path))
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
            }
            Unit
        }

    /**
     * Logs a multiuser server user in and returns the JWT access token.
     * Single-user servers answer 403 ("multiuser disabled") — callers treat that as "no login needed".
     */
    suspend fun login(server: ServerUrl, identifier: String, password: String): String =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("identifier", identifier)
                .put("password", password)
                .put("remember_me", true)
            val request = Request.Builder()
                .url(server.apiUrl("api/v1/auth/login"))
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val token = JSONObject(response.body?.string() ?: "{}").optString("token")
                        if (token.isBlank()) throw InvokeApiException("Login response had no token")
                        token
                    }
                    response.code == 401 -> throw InvokeApiException("Incorrect username or password", 401)
                    response.code == 403 -> throw InvokeApiException("Server does not require login", 403)
                    else -> throw InvokeApiException("Login failed (HTTP ${response.code})", response.code)
                }
            }
        }

    private fun execute(url: HttpUrl): String {
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
            return response.body?.string() ?: throw InvokeApiException("Empty response body")
        }
    }

    private fun put(server: ServerUrl, path: String): String {
        val request = Request.Builder()
            .url(server.apiUrl(path))
            .put("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
            return response.body?.string().orEmpty()
        }
    }
}

class InvokeApiException(message: String, val httpCode: Int? = null) : IOException(message)

data class GalleryItem(
    val isVideo: Boolean,
    val name: String,
    val fullUrl: String,
    val thumbnailUrl: String,
    val width: Int,
    val height: Int,
    val starred: Boolean,
    val isIntermediate: Boolean,
    val createdAt: String?,
    val durationSeconds: Double?,
)

data class GalleryPage(val total: Int, val items: List<GalleryItem>, val hasMore: Boolean)

data class QueueItem(
    val itemId: Long,
    val status: String,
    val priority: Int,
    val batchId: String,
)

data class QueueStatus(
    val currentItemId: Long?,
    val pending: Int,
    val inProgress: Int,
    val completed: Int,
    val failed: Int,
    val canceled: Int,
    val total: Int,
    val processorPaused: Boolean,
)

data class ModelInfo(
    val key: String?,
    val name: String,
    val base: String?,
    val type: String?,
    val format: String?,
)

/**
 * Pure JSON parsing for [InvokeApi], split out so it can be unit-tested on the JVM.
 */
object InvokeApiParsing {

    /** InvokeAI returns root-relative media URLs such as "api/v1/images/i/x/full". */
    fun resolveMediaUrl(origin: String, raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return raw
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) return trimmed
        val base = if (origin.endsWith("/")) origin else "$origin/"
        return base + trimmed.trimStart('/')
    }

    fun parseGalleryPage(body: String, origin: String, offset: Int): GalleryPage {
        val root = JSONObject(body)
        val total = root.optInt("total", 0)
        val array = root.optJSONArray("items") ?: JSONArray()
        val items = mutableListOf<GalleryItem>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val kind = o.optString("kind", "image")
            val name = o.optString("name", "").ifBlank { continue }
            items.add(
                GalleryItem(
                    isVideo = kind == "video",
                    name = name,
                    fullUrl = resolveMediaUrl(origin, o.optString("full_url", "")),
                    thumbnailUrl = resolveMediaUrl(origin, o.optString("thumbnail_url", "")),
                    width = o.optInt("width", 0),
                    height = o.optInt("height", 0),
                    starred = o.optBoolean("starred", false),
                    isIntermediate = o.optBoolean("is_intermediate", false),
                    createdAt = o.optString("created_at", null),
                    // `has()` guard: isNull() on a *missing* key differs between Android's
                    // org.json (true) and the JVM artifact (false) — make it explicit.
                    durationSeconds = if (o.has("duration") && !o.isNull("duration")) o.optDouble("duration") else null,
                )
            )
        }
        return GalleryPage(total = total, items = items, hasMore = offset + items.size < total)
    }

    fun parseQueueItems(body: String): List<QueueItem> {
        val array = JSONArray(body)
        val items = mutableListOf<QueueItem>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            items.add(
                QueueItem(
                    itemId = o.optLong("item_id", -1L),
                    status = o.optString("status", "pending"),
                    priority = o.optInt("priority", 0),
                    batchId = o.optString("batch_id", ""),
                )
            )
        }
        return items
    }

    /**
     * The status route wraps counts in {"queue": {...}, "processor": {...}} — but if the shape
     * ever changes to a flat object, reading from the root keeps this working.
     */
    fun parseQueueStatus(body: String): QueueStatus {
        val root = JSONObject(body)
        val q = root.optJSONObject("queue") ?: root
        val processor = root.optJSONObject("processor")
        return QueueStatus(
            currentItemId = if (q.isNull("item_id")) null else q.optLong("item_id", -1L).takeIf { it >= 0 },
            pending = q.optInt("pending", 0),
            inProgress = q.optInt("in_progress", 0),
            completed = q.optInt("completed", 0),
            failed = q.optInt("failed", 0),
            canceled = q.optInt("canceled", 0),
            total = q.optInt("total", 0),
            processorPaused = processor?.optString("status", "") == "paused",
        )
    }

    /** ModelsList wraps records in "models"; a bare array is accepted defensively. */
    fun parseModels(body: String): List<ModelInfo> {
        val root = JSONObject(body)
        val array = root.optJSONArray("models") ?: JSONArray()
        val models = mutableListOf<ModelInfo>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val name = o.optString("name", "").ifBlank { continue }
            models.add(
                ModelInfo(
                    key = if (o.has("key") && !o.isNull("key")) o.optString("key") else null,
                    name = name,
                    base = if (o.has("base") && !o.isNull("base")) o.optString("base") else null,
                    type = if (o.has("type") && !o.isNull("type")) o.optString("type") else null,
                    format = if (o.has("format") && !o.isNull("format")) o.optString("format") else null,
                )
            )
        }
        return models
    }
}

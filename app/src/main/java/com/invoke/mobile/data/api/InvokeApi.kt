package com.invoke.mobile.data.api

import com.invoke.mobile.data.generation.FamilyCaps
import com.invoke.mobile.data.generation.Submission
import com.invoke.mobile.data.generation.parseCapabilities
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
        orderDir: String = "DESC",
        boardId: String? = null,
    ): GalleryPage = withContext(Dispatchers.IO) {
        val base = server.apiUrl("api/v1/gallery/items/").toHttpUrlOrNull()
            ?: throw InvokeApiException("Invalid server URL")
        val url = base.newBuilder()
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("limit", limit.toString())
            // The server's SQLiteDirection enum only accepts ASC / DESC (anything else is a 422).
            .addQueryParameter("order_dir", orderDir)
            .addQueryParameter("starred_first", "true")
            .apply {
                if (!mediaKind.isNullOrBlank()) addQueryParameter("media_kind", mediaKind)
                if (starred != null) addQueryParameter("starred", starred.toString())
                if (!search.isNullOrBlank()) addQueryParameter("search_term", search)
                if (!boardId.isNullOrBlank()) addQueryParameter("board_id", boardId)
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

    /** Lists every board (GET api/v1/boards/?all=true → bare list[BoardDTO]). */
    suspend fun boards(server: ServerUrl): List<BoardInfo> = withContext(Dispatchers.IO) {
        val base = server.apiUrl("api/v1/boards/").toHttpUrlOrNull()
            ?: throw InvokeApiException("Invalid server URL")
        val body = execute(base.newBuilder().addQueryParameter("all", "true").build())
        InvokeApiParsing.parseBoards(body)
    }

    /** Creates a board (POST api/v1/boards/ with board_name as a query parameter, per the 7.0.2 route). */
    suspend fun createBoard(server: ServerUrl, name: String): BoardInfo = withContext(Dispatchers.IO) {
        val base = server.apiUrl("api/v1/boards/").toHttpUrlOrNull()
            ?: throw InvokeApiException("Invalid server URL")
        val url = base.newBuilder().addQueryParameter("board_name", name).build()
        val request = Request.Builder().url(url).post("{}".toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
            InvokeApiParsing.parseBoard(response.body?.string() ?: "{}")
        }
    }

    /** Renames a board (PATCH api/v1/boards/{id} with {"board_name": ...}). */
    suspend fun renameBoard(server: ServerUrl, boardId: String, name: String) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("board_name", name)
        val request = Request.Builder()
            .url(server.apiUrl("api/v1/boards/$boardId"))
            .patch(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
        }
        Unit
    }

    /** Moves images into a board (POST api/v1/board_images/batch {"board_id", "image_names"}). */
    suspend fun moveImagesToBoard(server: ServerUrl, boardId: String, imageNames: List<String>) =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("board_id", boardId).put("image_names", JSONArray(imageNames))
            postJson(server, "api/v1/board_images/batch", payload)
        }

    /** Removes images from their board (POST api/v1/board_images/batch/delete {"image_names"}). */
    suspend fun removeImagesFromBoards(server: ServerUrl, imageNames: List<String>) =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("image_names", JSONArray(imageNames))
            postJson(server, "api/v1/board_images/batch/delete", payload)
        }

    /** Batch-deletes images (POST api/v1/images/delete) and videos (POST api/v1/videos/delete). */
    suspend fun deleteMedia(server: ServerUrl, imageNames: List<String>, videoNames: List<String>) =
        withContext(Dispatchers.IO) {
            if (imageNames.isNotEmpty()) {
                postJson(server, "api/v1/images/delete", JSONObject().put("image_names", JSONArray(imageNames)))
            }
            if (videoNames.isNotEmpty()) {
                postJson(server, "api/v1/videos/delete", JSONObject().put("video_names", JSONArray(videoNames)))
            }
        }

    /** Raw generation metadata (GET api/v1/images/i/{name}/metadata → a dict; 404 = none stored). */
    suspend fun imageMetadata(server: ServerUrl, imageName: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val body = execute(server.apiUrl("api/v1/images/i/$imageName/metadata").toHttpUrl()!!)
            runCatching { JSONObject(body) }.getOrNull()
        } catch (e: InvokeApiException) {
            if (e.httpCode == 404) null else throw e
        }
    }

    /** The workflow used to generate the image; returns its display name or null (GET .../workflow). */
    suspend fun imageWorkflowName(server: ServerUrl, imageName: String): String? = withContext(Dispatchers.IO) {
        try {
            val body = execute(server.apiUrl("api/v1/images/i/$imageName/workflow").toHttpUrl()!!)
            InvokeApiParsing.parseWorkflowName(body)
        } catch (e: InvokeApiException) {
            if (e.httpCode == 404) null else throw e
        }
    }

    private fun postJson(server: ServerUrl, path: String, payload: JSONObject) {
        val request = Request.Builder()
            .url(server.apiUrl(path))
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
        }
    }

    /** Stars/unstars images (POST api/v1/images/star|unstar) and videos (POST api/v1/videos/star|unstar). */
    suspend fun setMediaStarred(server: ServerUrl, imageNames: List<String>, videoNames: List<String>, starred: Boolean) =
        withContext(Dispatchers.IO) {
            if (imageNames.isNotEmpty()) {
                val path = if (starred) "api/v1/images/star" else "api/v1/images/unstar"
                postJson(server, path, JSONObject().put("image_names", JSONArray(imageNames)))
            }
            if (videoNames.isNotEmpty()) {
                val path = if (starred) "api/v1/videos/star" else "api/v1/videos/unstar"
                postJson(server, path, JSONObject().put("video_names", JSONArray(videoNames)))
            }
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

    // ------------------------------------------------------------------
    // Generation: capabilities, enqueue_batch, acknowledge, cancel (7.0.2 routes)
    // ------------------------------------------------------------------

    /** Architecture capabilities table (GET api/v2/models/capabilities → list[ArchitectureCapabilities]). */
    suspend fun capabilities(server: ServerUrl): List<FamilyCaps> = withContext(Dispatchers.IO) {
        val body = execute(server.apiUrl("api/v2/models/capabilities").toHttpUrl()!!)
        parseCapabilities(body)
    }

    /**
     * POST api/v1/queue/default/enqueue_batch — the exact call the web frontend's
     * enqueueGenerate makes (submissionApi.ts:77). Server errors surface in full:
     * FastAPI {detail: …} bodies are extracted verbatim.
     */
    suspend fun enqueueBatch(server: ServerUrl, body: JSONObject): Triple<String, Int, List<Long>> =
        withContext(Dispatchers.IO) {
            val response = postForBody(server, "api/v1/queue/default/enqueue_batch", body)
            Submission.parseEnqueueResult(response)
        }

    /** POST api/v1/queue/default/enqueue_batch/acknowledge {idempotency_key} (submissionApi.ts:26). */
    suspend fun acknowledgeBatch(server: ServerUrl, idempotencyKey: String) = withContext(Dispatchers.IO) {
        postForBody(
            server,
            "api/v1/queue/default/enqueue_batch/acknowledge",
            JSONObject().put("idempotency_key", idempotencyKey),
        )
        Unit
    }

    /** PUT api/v1/queue/default/cancel_by_batch_ids {batch_ids: [...]} (session_queue.py:625). */
    suspend fun cancelByBatchIds(server: ServerUrl, batchId: String) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(server.apiUrl("api/v1/queue/default/cancel_by_batch_ids"))
            .put(JSONObject().put("batch_ids", JSONArray(listOf(batchId))).toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InvokeApiException("HTTP ${response.code}", response.code)
        }
        Unit
    }

    /** POST returning the body; non-2xx throws with the server's full detail text. */
    private fun postForBody(server: ServerUrl, path: String, payload: JSONObject): String {
        val request = Request.Builder()
            .url(server.apiUrl(path))
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw InvokeApiException(serverErrorText(response.code, text), response.code)
            return text
        }
    }
}

/** Full server error text: FastAPI {"detail": "..."} or {"detail": [{loc, msg}...]} shown verbatim. */
fun serverErrorText(code: Int, body: String): String {
    val detail = runCatching {
        val root = JSONObject(body)
        val d = root.opt("detail")
        when (d) {
            is String -> d
            is org.json.JSONArray -> (0 until d.length()).joinToString("; ") { i ->
                val o = d.optJSONObject(i)
                if (o != null) {
                    val la = o.optJSONArray("loc")
                    var loc = ""
                    if (la != null) {
                        for (j in 0 until la.length()) {
                            if (j > 0) loc += "."
                            loc += la.optString(j)
                        }
                    }
                    "${if (loc.isBlank()) "" else "$loc: "}${o.optString("msg")}"
                } else d.optString(i)
            }
            else -> null
        }
    }.getOrNull()
    return if (detail.isNullOrBlank()) "HTTP $code${if (body.isBlank()) "" else "\n$body"}" else "HTTP $code: $detail"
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
    val variant: String? = null,
    /** The full server record, used to build exact ModelIdentifier fields for graph nodes. */
    val raw: JSONObject? = null,
)

data class BoardInfo(
    val boardId: String,
    val name: String,
    val imageCount: Int,
    val videoCount: Int,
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
                    variant = if (o.has("variant") && !o.isNull("variant")) o.optString("variant") else null,
                    raw = o,
                )
            )
        }
        return models
    }

    /** GET api/v1/boards/?all=true returns a bare JSON array of BoardDTO objects. */
    fun parseBoards(body: String): List<BoardInfo> {
        val array = if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body).optJSONArray("items") ?: JSONArray()
        val boards = mutableListOf<BoardInfo>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("board_id", "").ifBlank { continue }
            boards.add(
                BoardInfo(
                    boardId = id,
                    name = o.optString("board_name", id),
                    imageCount = o.optInt("image_count", 0),
                    videoCount = o.optInt("video_count", 0),
                )
            )
        }
        return boards
    }

    /** Parses a single BoardDTO (create/rename responses). */
    fun parseBoard(body: String): BoardInfo {
        val o = JSONObject(body)
        val id = o.optString("board_id", "")
        return BoardInfo(
            boardId = id,
            name = o.optString("board_name", id),
            imageCount = o.optInt("image_count", 0),
            videoCount = o.optInt("video_count", 0),
        )
    }

    /**
     * Extracts a display name from the /workflow response, whose `workflow` field is a
     * stringified JSON document (InvokeAI stores it that way); null when absent/unparseable.
     */
    fun parseWorkflowName(body: String): String? {
        val root = JSONObject(body)
        val workflowRaw = if (root.has("workflow") && !root.isNull("workflow")) root.optString("workflow") else return null
        if (workflowRaw.isBlank()) return null
        val workflow = runCatching { JSONObject(workflowRaw) }.getOrNull() ?: return null
        val name = workflow.optString("name", "").trim()
        return name.ifBlank { null }
    }

    /**
     * Flattens generation metadata (a dict keyed by invocation title) into display rows.
     * Known fields are surfaced with friendly names; everything else is summarized.
     */
    fun parseMetadataRows(metadata: JSONObject): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        val keys = metadata.keys()
        while (keys.hasNext()) {
            val sectionKey = keys.next()
            val section = metadata.optJSONObject(sectionKey) ?: continue
            fun add(label: String, key: String, transform: (Any) -> String = { it.toString() }) {
                if (!section.has(key) || section.isNull(key)) return
                val raw = section.get(key)
                val value = transform(raw)
                if (value.isNotBlank()) rows.add(label to value)
            }
            add("Model", "model") { raw ->
                (raw as? JSONObject)?.optString("name")?.takeIf { it.isNotBlank() } ?: ""
            }
            add("Prompt", "positive_prompt")
            add("Negative prompt", "negative_prompt")
            add("Steps", "steps") { (it as? Number)?.toString() ?: it.toString() }
            add("CFG scale", "cfg_scale") { (it as? Number)?.toString() ?: it.toString() }
            add("Scheduler", "scheduler")
            add("Seed", "seed") { (it as? Number)?.toString() ?: it.toString() }
            add("Width", "width") { (it as? Number)?.toString() ?: it.toString() }
            add("Height", "height") { (it as? Number)?.toString() ?: it.toString() }
        }
        return rows.distinctBy { it.first }
    }
}

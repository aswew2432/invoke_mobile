package com.invoke.mobile.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.invoke.mobile.util.MediaKind
import com.invoke.mobile.util.ServerUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.source
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface UploadOutcome {
    data class Success(val uploaded: Int, val names: List<String>) : UploadOutcome
    data class NeedsSignIn(val detail: String) : UploadOutcome
    data class Failure(val detail: String) : UploadOutcome
}

sealed interface SaveOutcome {
    data class Saved(val displayName: String, val shareableUri: Uri, val kind: MediaKind) : SaveOutcome
    data class Failure(val detail: String) : SaveOutcome
}

/** A media file saved by the app, available for sharing from the UI. */
data class SavedMedia(val uri: Uri, val kind: MediaKind, val displayName: String)

/** Streams a content URI straight into the request body — no full-size memory copy. */
private class UriRequestBody(
    private val stream: InputStream?,
    private val mime: String,
    private val length: Long,
) : RequestBody() {
    override fun contentType() = mime.toMediaTypeOrNull()
    override fun contentLength(): Long = length
    override fun writeTo(sink: okio.BufferedSink) {
        if (stream == null) throw IOException("Cannot open source")
        sink.writeAll(stream.source())
    }
}

/**
 * Uploads media into InvokeAI's real API and saves/downloads media with authentication.
 * Images land in Pictures/Invoke, videos in Movies/Invoke (MediaStore, API 29+;
 * app-specific storage with share on older Android versions).
 */
class MediaRepository(
    private val context: Context,
    private val http: HttpClientProvider,
) {
    suspend fun uploadMedia(server: ServerUrl, uris: List<Uri>): UploadOutcome = withContext(Dispatchers.IO) {
        var uploaded = 0
        val names = mutableListOf<String>()
        var signInDetail: String? = null
        var failureDetail: String? = null
        for (uri in uris) {
            try {
                when (uploadOne(server, uri)) {
                    is SaveOutcome.Saved -> {
                        uploaded++
                        names.add(displayNameOf(uri) ?: "upload")
                    }
                    is SaveOutcome.Failure -> failureDetail = "upload rejected"
                }
            } catch (e: HttpStatusException) {
                if (e.code == 401 || e.code == 403) {
                    signInDetail = "HTTP ${e.code} — open InvokeAI in the app and sign in, then retry"
                    break
                } else {
                    failureDetail = "HTTP ${e.code}"
                }
            } catch (e: Exception) {
                failureDetail = e.message ?: e.javaClass.simpleName
            }
        }
        when {
            uploaded > 0 -> UploadOutcome.Success(uploaded, names)
            signInDetail != null -> UploadOutcome.NeedsSignIn(signInDetail)
            else -> UploadOutcome.Failure(failureDetail ?: "unknown error")
        }
    }

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    /**
     * Uploads one image as an intermediate generation input (POST api/v1/images/upload
     * with image_category=user&is_intermediate=true, the 7.0.2 route the web frontend's
     * reference-image upload uses) and returns the server's image_name.
     */
    suspend fun uploadReferenceImage(server: ServerUrl, uri: Uri): String? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "image/jpeg"
        val name = displayNameOf(uri) ?: "reference.jpg"
        val size = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        val body = UriRequestBody(runCatching { resolver.openInputStream(uri) }.getOrNull(), mime, size)
        val part = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", name, body)
            .build()
        val request = Request.Builder()
            .url(server.apiUrl("api/v1/images/upload?image_category=user&is_intermediate=true"))
            .post(part)
            .header("Content-Type", part.contentType().toString())
            .build()
        http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}: ${response.message.ifEmpty { "upload failed" }}")
            val json = response.body?.string()?.let { org.json.JSONObject(it) } ?: return@use null
            json.optString("image_name").takeIf { it.isNotBlank() }
        }
    }

    private suspend fun uploadOne(server: ServerUrl, uri: Uri): SaveOutcome = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: guessMime(uri)
        val isVideo = mime.startsWith("video/")
        val endpoint = if (isVideo) "api/v1/videos/upload" else "api/v1/images/upload"
        val query = if (isVideo) "video_category=user&is_intermediate=false" else "image_category=user&is_intermediate=false"
        val name = displayNameOf(uri) ?: defaultName(if (isVideo) "mp4" else "jpg")
        val size = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        val body = UriRequestBody(runCatching { resolver.openInputStream(uri) }.getOrNull(), mime, size)
        val part = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", name, body)
            .build()
        val request = Request.Builder()
            .url(server.apiUrl("$endpoint?$query"))
            .post(part)
            .header("Content-Type", part.contentType().toString())
            .build()
        http.client.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> SaveOutcome.Saved(name, uri, if (isVideo) MediaKind.VIDEO else MediaKind.IMAGE)
                else -> throw HttpStatusException(response.code, response.message.ifEmpty { "upload failed" })
            }
        }
    }

    /** Downloads `url` with InvokeAI authentication (bearer token + media cookie) and saves it. */
    suspend fun download(server: ServerUrl, url: String, kind: MediaKind, suggestedName: String?): SaveOutcome =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).get().build()
            try {
                http.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext SaveOutcome.Failure("HTTP ${response.code}")
                    }
                    val contentType = response.header("Content-Type")
                    val resolvedKind = if (kind == MediaKind.IMAGE && contentType?.startsWith("video/") == true) {
                        MediaKind.VIDEO
                    } else kind
                    val name = suggestedName ?: urlName(url) ?: defaultName(if (resolvedKind == MediaKind.VIDEO) "mp4" else "png")
                    val body = response.body ?: return@withContext SaveOutcome.Failure("empty body")
                    save(body, resolvedKind, name)
                }
            } catch (e: Exception) {
                SaveOutcome.Failure(e.message ?: e.javaClass.simpleName)
            }
        }

    /** Saves raw bytes (used by the blob: JS bridge). */
    suspend fun saveBytes(bytes: ByteArray, mime: String, suggestedName: String?): SaveOutcome =
        withContext(Dispatchers.IO) {
            try {
                val kind = if (mime.startsWith("video/")) MediaKind.VIDEO else MediaKind.IMAGE
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                    ?: if (kind == MediaKind.VIDEO) "mp4" else "png"
                val name = suggestedName?.takeIf { it.contains('.') } ?: defaultName(ext)
                save(bytes.inputStream(), kind, name)
            } catch (e: Exception) {
                SaveOutcome.Failure(e.message ?: e.javaClass.simpleName)
            }
        }

    private fun save(body: ResponseBody, kind: MediaKind, name: String): SaveOutcome =
        save(body.byteStream(), kind, name)

    private fun save(stream: InputStream, kind: MediaKind, displayName: String): SaveOutcome {
        try {
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (kind == MediaKind.VIDEO) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, kind.mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, kind.folder)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val item = resolver.insert(collection, values)
                    ?: return SaveOutcome.Failure("MediaStore rejected the insert")
                resolver.openOutputStream(item)?.use { out -> stream.copyTo(out) }
                    ?: return SaveOutcome.Failure("Could not open MediaStore stream")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(item, values, null, null)
                return SaveOutcome.Saved(displayName, item, kind)
            } else {
                // Android 8/9 without WRITE_EXTERNAL_STORAGE: save app-privately, share via FileProvider.
                val dir = File(context.getExternalFilesDir(null), "Invoke").apply { mkdirs() }
                val file = File(dir, displayName)
                file.outputStream().use { out -> stream.copyTo(out) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                return SaveOutcome.Saved(displayName, uri, kind)
            }
        } catch (e: Exception) {
            return SaveOutcome.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Share intent for a saved media URI (MediaStore URI on API 29+, FileProvider below). */
    fun share(context: Context, uri: Uri, kind: MediaKind) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = kind.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(com.invoke.mobile.R.string.download_share)))
    }

    private fun displayNameOf(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun guessMime(uri: Uri): String {
        val name = displayNameOf(uri)?.lowercase().orEmpty()
        val ext = name.substringAfterLast('.', "")
        val fromMap = if (ext.isNotEmpty()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null
        return fromMap ?: "application/octet-stream"
    }

    private fun urlName(url: String): String? = runCatching {
        val parsed = url.toHttpUrlOrNull() ?: return@runCatching null
        parsed.pathSegments.filter { it.isNotBlank() }.lastOrNull()?.takeIf { it.contains('.') }
    }.getOrNull()

    private fun defaultName(ext: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "invoke_$stamp.$ext"
    }
}

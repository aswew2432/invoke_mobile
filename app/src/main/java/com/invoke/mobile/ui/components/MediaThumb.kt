package com.invoke.mobile.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Small bitmap cache for gallery thumbnails and viewer images. Requests go through the
 * shared HTTPS-only OkHttp client (cookie jar + Bearer token), so authenticated media
 * endpoints work without extra wiring.
 */
object MediaCache {
    private const val MAX_MEMORY = 32 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_MEMORY) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(url: String): Bitmap? = cache.get(url)

    suspend fun load(url: String, client: OkHttpClient): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(url)?.let { return@withContext it }
        val decoded = runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
        if (decoded != null) cache.put(url, decoded)
        decoded
    }

    /**
     * Loads a full-resolution image, downsampled to [maxDimension] on its longest side,
     * so multi-megabyte PNGs cannot exhaust memory in the viewer.
     */
    suspend fun loadFull(url: String, client: OkHttpClient, maxDimension: Int = 2048): Bitmap? =
        withContext(Dispatchers.IO) {
            val key = "full:$url"
            cache.get(key)?.let { return@withContext it }
            val decoded = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val bytes = response.body?.bytes() ?: return@use null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDimension) sample *= 2
                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }.getOrNull()
            if (decoded != null) cache.put(key, decoded)
            decoded
        }
}

/**
 * Grid thumbnail for a gallery item. Shows a spinner while loading, a play badge on videos.
 */
@Composable
fun MediaThumb(
    url: String,
    client: OkHttpClient,
    isVideo: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(url) { mutableStateOf(MediaCache.get(url)) }
    LaunchedEffect(url) {
        if (bitmap == null) {
            MediaCache.load(url, client)?.let { bitmap = it }
        }
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.size(22.dp))
        }
        if (isVideo) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp),
            )
        }
    }
}

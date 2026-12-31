package com.invoke.mobile.ui.components

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Plays a server video (MP4) with authentication headers via the platform MediaPlayer.
 * The headers map carries the WebView cookies (Invoke's media cookie) and the Bearer
 * token, mirroring what the OkHttp client sends for images.
 */
@Composable
fun AuthVideoPlayer(
    url: String,
    headers: Map<String, String>,
    modifier: Modifier = Modifier,
    onError: (String) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var player by remember(url) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceReady by remember(url) { mutableStateOf(false) }

    DisposableEffect(url, surfaceReady) {
        val mp = MediaPlayer()
        var released = false
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIES)
                .build(),
        )
        mp.isLooping = true
        mp.setOnErrorListener { _, what, extra ->
            if (!released) onError("MediaPlayer error $what/$extra")
            true
        }
        player = mp
        try {
            mp.setDataSource(context, Uri.parse(url), if (headers.isEmpty()) null else headers)
            mp.prepareAsync()
            mp.setOnPreparedListener { ready ->
                // Start once the surface exists; videos without a surface would only play audio.
                ready.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                if (surfaceReady) ready.start()
            }
        } catch (e: Exception) {
            if (!released) onError(e.message ?: e.javaClass.simpleName)
            released = true
            mp.release()
        }
        onDispose {
            released = true
            runCatching {
                mp.stop()
            }
            mp.release()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceView(ctx).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        val mp = player
                        if (mp != null) {
                            mp.setSurface(holder.surface)
                            surfaceReady = true
                            if (mp.isPlaying || mp.duration > 0) runCatching { mp.start() }
                        }
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        surfaceReady = false
                    }
                })
            }
        },
    )
}

/** Lightweight wrapper used by the viewer to show playback problems. */
@Composable
fun VideoError(message: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

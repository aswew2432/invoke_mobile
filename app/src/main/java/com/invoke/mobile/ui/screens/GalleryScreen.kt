package com.invoke.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.invoke.mobile.R
import com.invoke.mobile.data.api.GalleryItem
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.components.MediaCache
import com.invoke.mobile.ui.components.MediaThumb
import com.invoke.mobile.ui.components.AuthVideoPlayer

/**
 * Native gallery: paginated grid straight from GET /api/v1/gallery/items/ with
 * image/video/starred filters and search. Tapping an item opens the full-screen viewer
 * with save / share / star actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(viewModel: InvokeViewModel) {
    val gallery by viewModel.gallery.collectAsState()
    var viewerItem by remember { mutableStateOf<GalleryItem?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_gallery)) },
                actions = {
                    IconButton(onClick = { viewModel.loadGalleryPage(reset = true) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.gallery_refresh))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = gallery.mediaKind == null && !gallery.starredOnly,
                    onClick = { viewModel.setGalleryFilter(null, false) },
                    label = { Text(stringResource(R.string.gallery_filter_all)) },
                )
                FilterChip(
                    selected = gallery.mediaKind == "image",
                    onClick = { viewModel.setGalleryFilter("image", false) },
                    label = { Text(stringResource(R.string.gallery_filter_images)) },
                )
                FilterChip(
                    selected = gallery.mediaKind == "video",
                    onClick = { viewModel.setGalleryFilter("video", false) },
                    label = { Text(stringResource(R.string.gallery_filter_videos)) },
                )
                FilterChip(
                    selected = gallery.starredOnly,
                    onClick = { viewModel.setGalleryFilter(null, !gallery.starredOnly) },
                    label = { Text(stringResource(R.string.gallery_filter_starred)) },
                )
            }
            OutlinedTextField(
                value = gallery.search,
                onValueChange = { viewModel.setGallerySearch(it) },
                placeholder = { Text(stringResource(R.string.gallery_search_hint)) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.applyGallerySearch() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )

            when {
                gallery.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                gallery.error != null && gallery.items.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(R.string.gallery_error, listOf(gallery.error ?: "")),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { viewModel.loadGalleryPage(reset = true) }) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
                gallery.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.gallery_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> GalleryGrid(viewModel, gallery, { viewerItem = it })
            }
        }
    }

    GalleryViewerDialog(
        item = viewerItem,
        viewModel = viewModel,
        onDismiss = { viewerItem = null },
    )
}

@Composable
private fun GalleryGrid(viewModel: InvokeViewModel, gallery: com.invoke.mobile.ui.GalleryUiState, onOpen: (GalleryItem) -> Unit) {
    val gridState = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gallery.items.size - 6
        }
    }
    LaunchedEffect(nearEnd, gallery.items.size, gallery.hasMore) {
        if (nearEnd && gallery.hasMore && !gallery.loading && !gallery.loadingMore) {
            viewModel.loadGalleryPage(reset = false)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = when {
            maxWidth < 400.dp -> 3
            maxWidth < 700.dp -> 4
            else -> 6
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(gallery.items, key = { "${it.kindTag}:${it.name}" }) { item ->
                MediaThumb(
                    url = item.thumbnailUrl,
                    client = viewModel.apiClient,
                    isVideo = item.isVideo,
                    contentDescription = item.name,
                    modifier = Modifier
                        .aspectRatio(if (item.width > 0 && item.height > 0) item.width.toFloat() / item.height.toFloat() else 1.33f)
                        .clickable { onOpen(item) },
                )
            }
        }
        if (gallery.loadingMore) {
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .size(26.dp),
            )
        }
    }
}

private val GalleryItem.kindTag: String get() = if (isVideo) "video" else "image"

/**
 * Full-screen viewer: images load downsampled through MediaCache, videos play through
 * the authenticated MediaPlayer. Actions: save to Pictures/Movies, share, star (images).
 */
@Composable
fun GalleryViewerDialog(item: GalleryItem?, viewModel: InvokeViewModel, onDismiss: () -> Unit) {
    if (item == null) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            when {
                item.isVideo -> {
                    var videoError by remember(item.name) { mutableStateOf<String?>(null) }
                    val headers = remember(item.fullUrl) { viewModel.mediaHeaders(item.fullUrl) }
                    AuthVideoPlayer(
                        url = item.fullUrl,
                        headers = headers,
                        onError = { videoError = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (videoError != null) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                stringResource(R.string.viewer_video_error),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { viewModel.downloadUrl(item.fullUrl) }) {
                                Text(stringResource(R.string.viewer_save))
                            }
                        }
                    }
                }
                else -> {
                    var bitmap by remember(item.fullUrl) { mutableStateOf(MediaCache.get("full:${item.fullUrl}")) }
                    LaunchedEffect(item.fullUrl) {
                        if (bitmap == null) {
                            MediaCache.loadFull(item.fullUrl, viewModel.apiClient)?.let { bitmap = it }
                        }
                    }
                    val loaded = bitmap
                    if (loaded != null) {
                        androidx.compose.foundation.Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = item.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.viewer_close), tint = Color.White)
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = { viewModel.downloadUrl(item.fullUrl) }) {
                    Icon(Icons.Filled.Download, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.viewer_save), color = Color.White)
                }
                TextButton(onClick = { viewModel.downloadAndShare(item.fullUrl) }) {
                    Icon(Icons.Filled.Share, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.viewer_share), color = Color.White)
                }
                if (!item.isVideo) {
                    TextButton(onClick = { viewModel.toggleStar(item) }) {
                        Icon(
                            if (item.starred) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = stringResource(R.string.viewer_star),
                            tint = if (item.starred) MaterialTheme.colorScheme.primary else Color.White,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (item.starred) stringResource(R.string.gallery_unstarred_toast) else stringResource(R.string.viewer_star),
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

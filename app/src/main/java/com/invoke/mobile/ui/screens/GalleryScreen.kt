package com.invoke.mobile.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
// material3 1.4.x moved the pull-to-refresh APIs to their own package.
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.invoke.mobile.R
import com.invoke.mobile.data.api.BoardInfo
import com.invoke.mobile.data.api.GalleryItem
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.components.AuthVideoPlayer
import com.invoke.mobile.ui.components.MediaCache
import com.invoke.mobile.ui.components.MediaThumb

/**
 * The native gallery: a real Android screen wired to the InvokeAI REST API — no WebView,
 * no hash routes, no page rendering anywhere in this file. Thumbnails stream from
 * GET /api/v1/gallery/items/ with infinite scroll and pull to refresh; boards are listed,
 * created and renamed (GET/POST/PATCH api/v1/boards/); images move between boards
 * (POST api/v1/board_images/batch); deletion, starring, saving and sharing work on
 * multi-selects; videos play in-app; upload goes through the photo picker.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(viewModel: InvokeViewModel) {
    val context = LocalContext.current
    val gallery by viewModel.gallery.collectAsState()
    val selecting = gallery.selected.isNotEmpty()
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    var boardDialogMode by remember { mutableStateOf<BoardDialogMode?>(null) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var signInPrompt by remember { mutableStateOf(false) }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.uploadFromPhone(uris)
    }

    LaunchedEffect(Unit) { viewModel.refreshBoards() }

    if (deleteConfirm) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text(stringResource(R.string.gallery_delete_confirm_title)) },
            text = {
                Text(stringResource(R.string.gallery_delete_confirm_text, listOf(gallery.selected.size.toString())))
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = false
                    viewModel.deleteSelected()
                }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    boardDialogMode?.let { mode ->
        BoardPickerDialog(
            mode = mode,
            boards = gallery.boards,
            currentFilter = gallery.boardFilter,
            onPickFilter = { boardId ->
                boardDialogMode = null
                viewModel.setBoardFilter(boardId)
            },
            onMoveTo = { boardId ->
                boardDialogMode = null
                viewModel.moveSelectedToBoard(boardId)
            },
            onCreateAndMove = { name ->
                boardDialogMode = null
                viewModel.createBoardAndMoveSelected(name)
            },
            onCreateBoard = { name ->
                boardDialogMode = null
                viewModel.createBoard(name)
            },
            onRename = { id, name -> viewModel.renameBoard(id, name) },
            onDismiss = { boardDialogMode = null },
        )
    }

    viewerIndex?.let { index ->
        GalleryViewerDialog(
            items = gallery.items,
            initialIndex = index,
            viewModel = viewModel,
            onDismiss = { viewerIndex = null },
        )
    }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(stringResource(R.string.gallery_selected_count, listOf(gallery.selected.size.toString()))) },
                    navigationIcon = {
                        IconButton(onClick = { viewModel.clearSelection() }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.viewer_close))
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.starSelected() }) {
                            Icon(Icons.Filled.Star, contentDescription = stringResource(R.string.viewer_star))
                        }
                        IconButton(onClick = { boardDialogMode = BoardDialogMode.MOVE }) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = stringResource(R.string.action_move))
                        }
                        IconButton(onClick = { deleteConfirm = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
                        }
                        IconButton(onClick = { viewModel.saveSelected() }) {
                            Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.viewer_save))
                        }
                        IconButton(onClick = { viewModel.shareSelected(context) }) {
                            Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.viewer_share))
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.nav_gallery)) },
                    actions = {
                        IconButton(onClick = { searchOpen = !searchOpen }) {
                            Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.gallery_search_hint))
                        }
                        Box {
                            IconButton(onClick = { sortMenuOpen = true }) {
                                Icon(Icons.Filled.Sort, contentDescription = stringResource(R.string.gallery_sort))
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                            ) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(stringResource(R.string.gallery_sort_newest)) },
                                    onClick = {
                                        sortMenuOpen = false
                                        if (!gallery.sortDescending) viewModel.toggleSortOrder()
                                    },
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(stringResource(R.string.gallery_sort_oldest)) },
                                    onClick = {
                                        sortMenuOpen = false
                                        if (gallery.sortDescending) viewModel.toggleSortOrder()
                                    },
                                )
                            }
                        }
                        IconButton(onClick = { boardDialogMode = BoardDialogMode.FILTER }) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = stringResource(R.string.board_pick_title))
                        }
                        IconButton(onClick = { viewModel.requestSignIn() }) {
                            Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.login_title))
                        }
                        IconButton(onClick = { viewModel.loadGalleryPage(reset = true) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.gallery_refresh))
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selecting && !gallery.uploading) {
                androidx.compose.material3.FloatingActionButton(onClick = {
                    uploadLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                    )
                }) {
                    Icon(Icons.Filled.Upload, contentDescription = stringResource(R.string.gallery_upload))
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (searchOpen && !selecting) {
                OutlinedTextField(
                    value = gallery.search,
                    onValueChange = { viewModel.setGallerySearch(it) },
                    placeholder = { Text(stringResource(R.string.gallery_search_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.applyGallerySearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = gallery.mediaKind == null,
                    onClick = { viewModel.setGalleryFilter(null, gallery.starredOnly) },
                    label = { Text(stringResource(R.string.gallery_filter_all)) },
                )
                FilterChip(
                    selected = gallery.mediaKind == "image",
                    onClick = { viewModel.setGalleryFilter("image", gallery.starredOnly) },
                    label = { Text(stringResource(R.string.gallery_filter_images)) },
                    leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null, Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = gallery.mediaKind == "video",
                    onClick = { viewModel.setGalleryFilter("video", gallery.starredOnly) },
                    label = { Text(stringResource(R.string.gallery_filter_videos)) },
                    leadingIcon = { Icon(Icons.Filled.Movie, contentDescription = null, Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = gallery.starredOnly,
                    onClick = { viewModel.setGalleryFilter(gallery.mediaKind, !gallery.starredOnly) },
                    label = { Text(stringResource(R.string.gallery_filter_starred)) },
                    leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null, Modifier.size(16.dp)) },
                )
            }
            val boardName = when (gallery.boardFilter) {
                null -> stringResource(R.string.board_all)
                "none" -> stringResource(R.string.board_none)
                else -> gallery.boards.firstOrNull { it.boardId == gallery.boardFilter }?.name ?: gallery.boardFilter
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = gallery.boardFilter != null,
                    onClick = { boardDialogMode = BoardDialogMode.FILTER },
                    label = { Text(stringResource(R.string.board_chip, listOf(boardName))) },
                )
                if (gallery.uploading) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.gallery_uploading), style = MaterialTheme.typography.labelMedium)
                }
            }

            when {
                gallery.loading && gallery.items.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                gallery.error != null && gallery.items.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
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
                gallery.items.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.gallery_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> PullToRefreshBox(
                    isRefreshing = gallery.loading && gallery.items.isNotEmpty(),
                    onRefresh = { viewModel.loadGalleryPage(reset = true) },
                ) {
                    GalleryGrid(
                        gallery = gallery,
                        viewModel = viewModel,
                        onOpen = { item ->
                            viewerIndex = gallery.items.indexOfFirst { it.name == item.name }
                        },
                        onToggleSelect = { viewModel.toggleSelected(it) },
                    )
                }
            }
        }
    }
}

private enum class BoardDialogMode { FILTER, MOVE }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGrid(
    gallery: com.invoke.mobile.ui.GalleryUiState,
    viewModel: InvokeViewModel,
    onOpen: (GalleryItem) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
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
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(gallery.items, key = { "${if (it.isVideo) "video" else "image"}:${it.name}" }) { item ->
                val selected = item.name in gallery.selected
                Box(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .combinedClickable(
                            onClick = {
                                if (gallery.selected.isNotEmpty()) onToggleSelect(item.name) else onOpen(item)
                            },
                            onLongClick = { onToggleSelect(item.name) },
                        ),
                ) {
                    MediaThumb(
                        url = item.thumbnailUrl,
                        client = viewModel.apiClient,
                        isVideo = item.isVideo,
                        contentDescription = item.name,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        )
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(20.dp),
                        )
                    }
                }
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

/**
 * Boards dialog, two modes: FILTER (pick the board the grid shows; create/rename boards)
 * and MOVE (pick a destination board for the selection, or "No board").
 */
@Composable
private fun BoardPickerDialog(
    mode: BoardDialogMode,
    boards: List<BoardInfo>,
    currentFilter: String?,
    onPickFilter: (String?) -> Unit,
    onMoveTo: (String?) -> Unit,
    onCreateAndMove: (String) -> Unit,
    onCreateBoard: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<BoardInfo?>(null) }
    var renameValue by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (mode == BoardDialogMode.MOVE) R.string.board_move_title else R.string.board_pick_title,
                ),
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (creating) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(stringResource(R.string.board_name_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { creating = false; newName = "" }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                        TextButton(onClick = {
                            if (mode == BoardDialogMode.MOVE) onCreateAndMove(newName) else onCreateBoard(newName)
                            newName = ""
                            creating = false
                        }) {
                            Text(stringResource(R.string.board_create_action))
                        }
                    }
                } else {
                    TextButton(onClick = { creating = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.board_create_action))
                    }
                }

                if (mode == BoardDialogMode.FILTER) {
                    BoardRow(
                        label = stringResource(R.string.board_all),
                        selected = currentFilter == "all",
                        onClick = { onPickFilter("all") },
                    )
                    BoardRow(
                        label = stringResource(R.string.board_none),
                        selected = currentFilter == "none",
                        onClick = { onPickFilter("none") },
                    )
                } else {
                    BoardRow(
                        label = stringResource(R.string.board_move_none),
                        selected = false,
                        onClick = { onMoveTo(null) },
                    )
                }
                boards.forEach { board ->
                    BoardRow(
                        label = "${board.name} (${board.imageCount + board.videoCount})",
                        selected = mode == BoardDialogMode.FILTER && currentFilter == board.boardId,
                        onClick = {
                            if (mode == BoardDialogMode.FILTER) onPickFilter(board.boardId) else onMoveTo(board.boardId)
                        },
                        onRename = {
                            renaming = board
                            renameValue = board.name
                        },
                    )
                }
                renaming?.let { board ->
                    OutlinedTextField(
                        value = renameValue,
                        onValueChange = { renameValue = it },
                        label = { Text(stringResource(R.string.board_name_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { renaming = null }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                        TextButton(onClick = {
                            onRename(board.boardId, renameValue)
                            renaming = null
                        }) {
                            Text(stringResource(R.string.action_rename))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_done)) }
        },
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun BoardRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRename: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Checkbox(checked = selected, onCheckedChange = { onClick() })
        if (onRename != null) {
            IconButton(onClick = onRename) {
                Icon(Icons.Filled.Create, contentDescription = stringResource(R.string.action_rename))
            }
        }
    }
}

/**
 * Full-screen viewer: HorizontalPager swipes through the given listing, images pinch-zoom,
 * videos play in-app, and a bottom sheet shows the generation details fetched from
 * GET /images/i/{name}/metadata + /workflow. Public so the dashboard's recent-outputs
 * strip can reuse it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryViewerDialog(
    items: List<GalleryItem>,
    initialIndex: Int,
    viewModel: InvokeViewModel,
    onDismiss: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) {
        items.size
    }
    var detailsSheet by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<InvokeViewModel.ImageDetails?>(null) }
    var detailsLoading by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = items.getOrNull(page)
                if (item != null) {
                    ViewerPage(item, viewModel)
                }
            }

            Text(
                stringResource(
                    R.string.viewer_page_indicator,
                    listOf((pagerState.currentPage + 1).toString(), items.size.toString()),
                ),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .background(Color.Black.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.viewer_close), tint = Color.White)
            }

            val currentItem = items.getOrNull(pagerState.currentPage)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (currentItem != null) {
                    IconButton(onClick = { viewModel.downloadUrl(currentItem.fullUrl) }) {
                        Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.viewer_save), tint = Color.White)
                    }
                    IconButton(onClick = { viewModel.downloadAndShare(currentItem.fullUrl) }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.viewer_share), tint = Color.White)
                    }
                    IconButton(onClick = { viewModel.toggleStar(currentItem) }) {
                        Icon(
                            if (currentItem.starred) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = stringResource(R.string.viewer_star),
                            tint = if (currentItem.starred) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                    IconButton(onClick = { detailsSheet = true }) {
                        Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.details_title), tint = Color.White)
                    }
                    IconButton(onClick = {
                        viewModel.toggleSelected(currentItem.name)
                        onDismiss()
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete), tint = Color.White)
                    }
                }
            }

            if (detailsSheet) {
                LaunchedEffect(currentItem?.name) {
                    detailsLoading = true
                    details = currentItem?.let { viewModel.loadItemDetails(it) }
                    detailsLoading = false
                }
                ModalBottomSheet(onDismissRequest = { detailsSheet = false }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 32.dp),
                    ) {
                        Text(stringResource(R.string.details_title), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        currentItem?.let { item ->
                            Text(item.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${item.width} × ${item.height}" + if (item.isVideo && item.durationSeconds != null) {
                                    " · ${"%.1f".format(item.durationSeconds)}s"
                                } else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            details?.workflowName?.let {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.details_workflow, listOf(it)), style = MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(Modifier.height(12.dp))
                            if (detailsLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            } else {
                                val rows = details?.metadataRows.orEmpty()
                                if (rows.isEmpty()) {
                                    Text(
                                        stringResource(R.string.details_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    rows.forEach { (label, value) ->
                                        Row(modifier = Modifier.padding(vertical = 4.dp)) {
                                            Text(
                                                "$label: ",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.width(120.dp),
                                            )
                                            Text(value, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One viewer page: a zoomable image or an authenticated video player. */
@Composable
private fun ViewerPage(item: GalleryItem, viewModel: InvokeViewModel) {
    if (item.isVideo) {
        var videoError by remember(item.name) { mutableStateOf(false) }
        val headers = remember(item.fullUrl) { viewModel.mediaHeaders(item.fullUrl) }
        Box(modifier = Modifier.fillMaxSize()) {
            AuthVideoPlayer(
                url = item.fullUrl,
                headers = headers,
                onError = { videoError = true },
                modifier = Modifier.fillMaxSize(),
            )
            if (videoError) {
                Text(
                    stringResource(R.string.viewer_video_error),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    } else {
        var bitmap by remember(item.fullUrl) { mutableStateOf(MediaCache.get("full:${item.fullUrl}")) }
        LaunchedEffect(item.fullUrl) {
            if (bitmap == null) {
                MediaCache.loadFull(item.fullUrl, viewModel.apiClient)?.let { bitmap = it }
            }
        }
        val loaded = bitmap
        if (loaded != null) {
            ZoomableImage(loaded.asImageBitmap(), item.name)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

/** Pinch-zoom + pan image viewer page (resets when the bitmap changes). */
@Composable
private fun ZoomableImage(image: androidx.compose.ui.graphics.ImageBitmap, description: String?) {
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(image) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale > 1f) offset + pan else Offset.Zero
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            bitmap = image,
            contentDescription = description,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentScale = ContentScale.Fit,
        )
    }
}

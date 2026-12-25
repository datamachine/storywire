package app.storywire.player.ui.details

import app.storywire.player.catalog.ListeningCatalog
import app.storywire.player.catalog.BookView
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.ui.platform.LocalDensity
import app.storywire.player.ui.components.BookTool
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.ui.player.BookLaunchFeedback
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.formatDurationReadable
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadState
import app.storywire.model.source.BookProgressSyncState
import app.storywire.player.ui.downloads.DeletePartialDownloadButton
import app.storywire.player.ui.downloads.downloadAction
import app.storywire.player.ui.downloads.downloadStatus
import app.storywire.player.ui.downloads.offlineCopyLabel
import app.storywire.player.ui.downloads.formatOfflineBytes
import app.storywire.player.ui.downloads.rememberDownloadStartAction
import app.storywire.player.ui.player.PlaybackAction
import app.storywire.player.ui.player.playbackAction
import app.storywire.player.ui.sync.ProgressSyncConflictBanner
import app.storywire.player.ui.sync.ProgressSyncErrorRow

internal fun useWideBookDetailsLayout(widthDp: Float): Boolean = widthDp >= 600f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailsScreen(
    container: AppContainer,
    bookId: String,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onBookmarks: () -> Unit = {},
    onHistory: () -> Unit = {},
    onLibraryGroup: (BookView, String) -> Unit,
    onDownloadSignIn: (String) -> Unit,
) {
    val vm: BookDetailsViewModel = viewModel(factory = BookDetailsViewModel.factory(bookId))
    BookLaunchFeedback(vm.playback, onPlay)
    val book by vm.book.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val syncResolution by vm.syncResolution.collectAsStateWithLifecycle()
    val checkingServerPosition by vm.checkingServerPosition.collectAsStateWithLifecycle()
    val playbackState by container.playbackController.state.collectAsStateWithLifecycle()
    val playingBook by container.playbackController.currentBook.collectAsStateWithLifecycle()
    val startsDownload = download?.state == null || download?.state in setOf(
        OfflineDownloadState.PAUSED,
        OfflineDownloadState.FAILED,
        OfflineDownloadState.NEEDS_SIGN_IN,
    )
    val startDownload = rememberDownloadStartAction(startsDownload, vm::toggleDownload)
    val cancelDownload = rememberDownloadStartAction(false) { vm.cancelDownload() }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val removeLabel = if (book?.sourceRef == null) "Remove book" else "Clear device data"
    if (confirm != null) AlertDialog(
        onDismissRequest = { confirm = null },
        title = { Text(if (confirm == "remove") "$removeLabel?" else "Restart book?") },
        text = { Text(when {
            confirm != "remove" -> "Your listening position will return to the beginning."
            book?.sourceRef != null -> "Remove this book’s download and progress on this device? The server copy stays in your library."
            else -> "Remove this book and its progress? Original audio files will remain on your device."
        }) },
        confirmButton = { TextButton(onClick = {
            if (confirm == "remove") {
                vm.delete(onDeleted = onBack)
            } else {
                vm.playFromStart()
            }
            confirm = null
        }) { Text(if (confirm == "remove") "Remove" else "Restart") } },
        dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    book?.let { current ->
                        val settings by container.listening.settings.collectAsStateWithLifecycle()
                        app.storywire.player.ui.remote.OrganizeBook(
                            container.listening,
                            current.id,
                            settings.profiles[current.id] ?: app.storywire.player.catalog.BookProfile(),
                        )
                    }
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Book options")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (book?.progress?.hasStarted == true) DropdownMenuItem(text = { Text("Restart book") }, onClick = { menu = false; confirm = "restart" })
                        DropdownMenuItem(text = { Text(removeLabel) }, onClick = { menu = false; confirm = "remove" })
                    }
                },
            )
        },
    ) { padding ->
        val b = book
        if (b == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val pauseDownload: () -> Unit = { vm.pauseDownload() }
            val currentDownload = download
            val downloadAction: () -> Unit = when (currentDownload?.state) {
                OfflineDownloadState.QUEUED,
                OfflineDownloadState.WAITING_FOR_WIFI,
                -> cancelDownload
                OfflineDownloadState.DOWNLOADING -> pauseDownload
                OfflineDownloadState.NEEDS_SIGN_IN -> ({ onDownloadSignIn(currentDownload.accountConnectionId) })
                else -> startDownload
            }
            val progress = bookDetailsProgress(b.id, b.progress, playingBook?.id, playbackState)
            val isCurrentBook = progress?.isLive == true
            val action = playbackAction(
                isActive = isCurrentBook,
                isPlaying = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                hasError = isCurrentBook && playbackState.hasError,
                hasSavedProgress = b.progress?.let { it.hasStarted && !it.isComplete } == true,
            )
            BookDetailsContent(
                onLibraryGroup = onLibraryGroup,
                book = b,
                library = container.listening,
                progress = progress,
                onOpenPlayer = { if (isCurrentBook) onPlay() else vm.resume() },
                playbackAction = action,
                onPlaybackAction = {
                    when (action) {
                        PlaybackAction.Pause,
                        PlaybackAction.Resume,
                        PlaybackAction.Play,
                        -> if (isCurrentBook) container.playbackController.playPause() else {
                            vm.resume()
                        }
                        PlaybackAction.Retry -> container.playbackController.retry()
                        PlaybackAction.Loading -> Unit
                    }
                },
                onPlayAt = { pos -> vm.playAt(pos) },
                onPlayPart = { index -> vm.playPart(index) },
                onBookmarks = onBookmarks,
                onHistory = onHistory,
                currentChapterIndex = if (isCurrentBook) playbackState.currentChapterIndex else null,
                currentPartIndex = if (isCurrentBook) playbackState.currentPartIndex else null,
                download = download,
                onDownloadAction = downloadAction,
                onRemoveDownload = vm::removeDownload,
                syncState = syncState,
                syncResolution = syncResolution,
                checkingServerPosition = checkingServerPosition,
                onKeepLocalSync = vm::resolveKeepLocal,
                onUseServerSync = vm::resolveUseServer,
                onRetryProgressSync = vm::retryProgressSync,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
internal fun BookDetailsContent(
    onLibraryGroup: (BookView, String) -> Unit,
    library: ListeningCatalog,
    book: Book,
    progress: BookDetailsProgress?,
    onOpenPlayer: () -> Unit,
    playbackAction: PlaybackAction,
    onPlaybackAction: () -> Unit,
    onPlayAt: (Long) -> Unit,
    onPlayPart: (Int) -> Unit,
    onBookmarks: () -> Unit,
    onHistory: () -> Unit,
    currentChapterIndex: Int?,
    currentPartIndex: Int?,
    download: OfflineDownload?,
    onDownloadAction: () -> Unit,
    onRemoveDownload: () -> Unit,
    modifier: Modifier = Modifier,
    syncState: BookProgressSyncState? = null,
    syncResolution: ProgressSyncResolutionState = ProgressSyncResolutionState(),
    checkingServerPosition: Boolean = false,
    onKeepLocalSync: () -> Unit = {},
    onUseServerSync: () -> Unit = {},
    onRetryProgressSync: () -> Unit = {},
) {
    val saved by library.saved.collectAsStateWithLifecycle()
    val settings by library.settings.collectAsStateWithLifecycle()
    val profile = settings.profiles[book.id] ?: app.storywire.player.catalog.BookProfile()
    val display = book.copy(seriesName = profile.series.ifBlank { book.seriesName }, seriesPosition = profile.number ?: book.seriesPosition)
    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (useWideBookDetailsLayout(maxWidth.value)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        CoverImage(
                            cover = book.cover,
                            title = book.title,
                            modifier = Modifier.size(180.dp),
                        )
                        Spacer(Modifier.width(24.dp))
                        BookIdentity(display, onLibraryGroup, Alignment.Start, Modifier.weight(1f))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CoverImage(
                            cover = book.cover,
                            title = book.title,
                            modifier = Modifier.size(180.dp),
                        )
                        BookIdentity(display, onLibraryGroup, Alignment.CenterHorizontally)
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(16.dp))
            syncState?.conflict?.let { conflict ->
                ProgressSyncConflictBanner(
                    conflict = conflict,
                    resolving = syncResolution.resolving,
                    error = syncResolution.error,
                    onKeepLocal = onKeepLocalSync,
                    onUseServer = onUseServerSync,
                )
                Spacer(Modifier.height(12.dp))
            }
            syncState?.lastError?.takeIf { syncState.conflict == null }?.let { message ->
                ProgressSyncErrorRow(message = message, onRetry = onRetryProgressSync)
                Spacer(Modifier.height(8.dp))
            }
            if (checkingServerPosition && syncState?.conflict == null && book.progress == null) {
                Text(
                    "Checking the server for your listening position…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
            }
            val labels = listOf("★".repeat(profile.rating.coerceIn(0, 5))) + profile.shelves + profile.tags.map { "#$it" }
            if (labels.any { it.isNotBlank() }) {
                Text(
                    labels.filter(String::isNotBlank).joinToString(" · "),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (progress != null) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(onClickLabel = if (progress.isLive) "Open player" else "Resume in player", onClick = onOpenPlayer)
                        .heightIn(min = 48.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier.fillMaxWidth(),
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (progress.durationMs > 0L) {
                            "${formatTime(progress.positionMs)} of ${formatTime(progress.durationMs)}"
                        } else {
                            "${formatTime(progress.positionMs)} listened"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxWidth / LocalDensity.current.fontScale
                val compact = width < 312.dp
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        maxItemsInEachRow = if (compact) 1 else 2,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onPlaybackAction,
                            enabled = playbackAction != PlaybackAction.Loading,
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        ) {
                            Icon(
                                if (playbackAction == PlaybackAction.Pause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(when (playbackAction) {
                                PlaybackAction.Play -> "Play"
                                PlaybackAction.Resume -> "Resume"
                                PlaybackAction.Pause -> "Pause"
                                PlaybackAction.Loading -> "Loading…"
                                PlaybackAction.Retry -> "Retry playback"
                            })
                        }
                        if (book.sourceRef != null && download == null) {
                            FilledTonalButton(
                                onClick = onDownloadAction,
                                shape = MaterialTheme.shapes.small,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(downloadAction(null))
                            }
                        }
                    }
                    if (book.sourceRef != null && download?.state == OfflineDownloadState.DOWNLOADED) {
                        OfflineCopyRow(download, onRemoveDownload)
                    } else if (book.sourceRef != null && download != null) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val action = downloadAction(download.state)
                            val totalBytes = download.totalBytes
                            if (totalBytes != null || download.bytesDownloaded > 0L) {
                                if (totalBytes != null && totalBytes > 0L) {
                                    LinearProgressIndicator(
                                        progress = { (download.bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else if (download.state == OfflineDownloadState.DOWNLOADING) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                                Text(
                                    "${formatOfflineBytes(download.bytesDownloaded)} downloaded · ${downloadStatus(download.state, download.errorMessage)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (totalBytes == null && download.bytesDownloaded == 0L &&
                                download.state !in setOf(OfflineDownloadState.VERIFYING, OfflineDownloadState.REMOVING)
                            ) {
                                Text(downloadStatus(download.state, download.errorMessage), style = MaterialTheme.typography.bodySmall)
                            }
                            when (download.state) {
                                OfflineDownloadState.REMOVING,
                                OfflineDownloadState.VERIFYING,
                                -> Text(action, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> FilledTonalButton(onClick = onDownloadAction, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) {
                                    Text(action)
                                }
                            }
                            DeletePartialDownloadButton(download, onRemoveDownload)
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (compact) 2 else 4) {
                        val queued = book.id in saved.later
                        val favorite = book.id in saved.favorites
                        BookTool(
                            if (queued) Icons.AutoMirrored.Filled.PlaylistAddCheck else Icons.AutoMirrored.Outlined.PlaylistAdd,
                            "Listen Later",
                            { library.toggle(book.id, false) },
                            active = queued,
                            toggle = true,
                        )
                        BookTool(
                            if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            "Favorite",
                            { library.toggle(book.id, true) },
                            active = favorite,
                            toggle = true,
                        )
                        BookTool(Icons.Outlined.Bookmarks, "Bookmarks", onBookmarks)
                        BookTool(Icons.Outlined.History, "History", onHistory)
                    }
                }
            }
        }

        book.description?.takeIf { it.isNotBlank() }?.let { description ->
            item {
                Spacer(Modifier.height(20.dp))
                Text("About", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(description, style = MaterialTheme.typography.bodyMedium)
            }
        }

        val useParts = book.chapters.isEmpty() || (book.parts.size > 1 && book.chapters.size == book.parts.size && book.chapters.map { it.title } == book.parts.map { it.title })
        val entries = if (!useParts) book.chapters
        else book.parts.mapIndexed { i, part ->
            app.storywire.model.Chapter(
                id = part.id,
                title = part.title,
                startMs = book.wholeBookPosition(i, 0L),
                endMs = book.wholeBookPosition(i, part.durationMs.coerceAtLeast(0L)),
            )
        }
        if (entries.isNotEmpty()) {
            item {
                Spacer(Modifier.height(20.dp))
                Text(
                    if (!useParts) "Chapters" else "Parts",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            itemsIndexed(entries, key = { _, e -> e.id }) { index, entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { if (useParts) onPlayPart(index) else onPlayAt(entry.startMs) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(32.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val duration = if (partDurationKnown(book, index, useParts)) {
                            (entry.endMs - entry.startMs).coerceAtLeast(0L)
                        } else 0L
                        if (duration > 0) {
                            Text(
                                formatTime(duration),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if ((useParts && currentPartIndex == index) || (!useParts && currentChapterIndex == index)) {
                        Icon(Icons.Filled.Check, contentDescription = "Current ${if (useParts) "part" else "chapter"}")
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun OfflineCopyRow(download: OfflineDownload, onRemove: () -> Unit) {
    var confirmRemoval by remember(download.bookId, download.generation) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = color)
        Text(
            offlineCopyLabel(download.bytesDownloaded),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
        )
        IconButton(onClick = { confirmRemoval = true }) {
            Icon(Icons.Outlined.DeleteOutline, "Remove download", tint = color)
        }
    }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text("Remove download?") },
            text = { Text("This removes the offline audio from this device. Your listening progress will be kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoval = false
                    onRemove()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BookIdentity(
    book: Book,
    onLibraryGroup: (BookView, String) -> Unit,
    horizontalAlignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = horizontalAlignment) {
        Text(
            book.title,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = if (horizontalAlignment == Alignment.CenterHorizontally) {
                androidx.compose.ui.text.style.TextAlign.Center
            } else {
                androidx.compose.ui.text.style.TextAlign.Start
            },
        )
        book.author?.trim()?.takeIf { it.isNotEmpty() }?.let { author ->
            Text(
                author,
                modifier = Modifier.clickable { onLibraryGroup(BookView.AUTHORS, author) }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = if (horizontalAlignment == Alignment.CenterHorizontally) {
                    androidx.compose.ui.text.style.TextAlign.Center
                } else {
                    androidx.compose.ui.text.style.TextAlign.Start
                },
            )
        }
        book.seriesName?.trim()?.takeIf { it.isNotEmpty() }?.let { series ->
            val position = book.seriesPosition?.let { p -> " #${p.toString().removeSuffix(".0")}" } ?: ""
            Text(
                "$series$position",
                modifier = Modifier.clickable { onLibraryGroup(BookView.SERIES, series) }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = if (horizontalAlignment == Alignment.CenterHorizontally) {
                    androidx.compose.ui.text.style.TextAlign.Center
                } else {
                    androidx.compose.ui.text.style.TextAlign.Start
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        val durationText = if (book.totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
            "Unknown length"
        } else {
            formatDurationReadable(book.totalDurationMs)
        }
        Text(durationText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun partDurationKnown(book: Book, index: Int, useParts: Boolean): Boolean =
    !useParts || book.parts.getOrNull(index)?.durationMs?.let { it > 0L } == true

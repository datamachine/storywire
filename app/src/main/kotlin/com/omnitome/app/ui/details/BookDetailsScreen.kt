package com.omnitome.app.ui.details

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
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.material3.OutlinedButton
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
import com.omnitome.app.ui.player.BookLaunchFeedback
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.app.ui.formatTime
import com.omnitome.app.ui.formatDurationReadable
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import com.omnitome.model.OfflineDownload
import com.omnitome.model.OfflineDownloadState
import com.omnitome.app.ui.downloads.downloadAction
import com.omnitome.app.ui.downloads.downloadStatus
import com.omnitome.app.ui.downloads.formatOfflineBytes
import com.omnitome.app.ui.downloads.rememberDownloadStartAction
import com.omnitome.app.ui.player.PlaybackAction
import com.omnitome.app.ui.player.playbackAction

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
    onOpenSettings: () -> Unit = {},
) {
    val vm: BookDetailsViewModel = viewModel(factory = BookDetailsViewModel.factory(bookId))
    BookLaunchFeedback(vm.playback, onPlay)
    val book by vm.book.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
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
            val downloadAction: () -> Unit = when (download?.state) {
                OfflineDownloadState.QUEUED,
                OfflineDownloadState.WAITING_FOR_WIFI,
                -> cancelDownload
                OfflineDownloadState.DOWNLOADING -> pauseDownload
                OfflineDownloadState.NEEDS_SIGN_IN -> onOpenSettings
                else -> startDownload
            }
            val isCurrentBook = playingBook?.id == b.id && playbackState.isActive
            val action = playbackAction(
                isActive = isCurrentBook,
                isPlaying = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                hasError = isCurrentBook && playbackState.hasError,
                hasSavedProgress = b.progress?.let { it.hasStarted && !it.isComplete } == true,
            )
            BookDetailsContent(
                book = b,
                library = container.listening,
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
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun BookDetailsContent(
    library: com.omnitome.app.ui.remote.ListeningCatalog,
    book: Book,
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
) {
    val progress = book.progress
    val saved by library.saved.collectAsStateWithLifecycle()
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
                        BookIdentity(book, Alignment.Start, Modifier.weight(1f))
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
                        BookIdentity(book, Alignment.CenterHorizontally)
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val queued = book.id in saved.later
                val favorite = book.id in saved.favorites
                androidx.compose.material3.FilterChip(queued, { library.toggle(book.id, false) },
                    { Text(if (queued) "✓ Listen Later" else "Listen Later") })
                androidx.compose.material3.FilterChip(favorite, { library.toggle(book.id, true) },
                    { Text(if (favorite) "♥ Favorite" else "Favorite") })
            }
            if (progress != null && progress.hasStarted && !progress.isComplete) {
                LinearProgressIndicator(
                    progress = { if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (progress.durationMs > 0L) {
                        "${formatTime(progress.positionMs)} of ${formatTime(progress.durationMs)}"
                    } else {
                        "${formatTime(progress.positionMs)} listened"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPlaybackAction,
                    enabled = playbackAction != PlaybackAction.Loading,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        if (playbackAction == PlaybackAction.Pause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (playbackAction) {
                            PlaybackAction.Play -> "Play"
                            PlaybackAction.Resume -> "Resume listening"
                            PlaybackAction.Pause -> "Pause"
                            PlaybackAction.Loading -> "Loading…"
                            PlaybackAction.Retry -> "Retry playback"
                        },
                    )
                }
            }
            if (book.sourceRef != null) {
                if (download == null) {
                    OutlinedButton(onClick = onDownloadAction, modifier = Modifier.fillMaxWidth()) {
                        Text(downloadAction(null))
                    }
                } else {
                    val action = downloadAction(download.state)
                    val totalBytes = download.totalBytes
                    if (totalBytes != null || download.bytesDownloaded > 0L) {
                        Spacer(Modifier.height(10.dp))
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
                    when (download.state) {
                        OfflineDownloadState.DOWNLOADED -> {
                            Text(
                                "Available for offline playback",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            OutlinedButton(onClick = onRemoveDownload, modifier = Modifier.fillMaxWidth()) {
                                Text("Remove download")
                            }
                        }
                        OfflineDownloadState.REMOVING,
                        OfflineDownloadState.VERIFYING,
                        -> Text(action, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> OutlinedButton(onClick = onDownloadAction, modifier = Modifier.fillMaxWidth()) {
                            Text(action)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(onClick = onBookmarks, modifier = Modifier.weight(1f)) {
                    Text("Bookmarks", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = onHistory, modifier = Modifier.weight(1f)) {
                    Text("History", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            com.omnitome.model.Chapter(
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
private fun BookIdentity(
    book: Book,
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
        book.author?.let { author ->
            Text(
                author,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = if (horizontalAlignment == Alignment.CenterHorizontally) {
                    androidx.compose.ui.text.style.TextAlign.Center
                } else {
                    androidx.compose.ui.text.style.TextAlign.Start
                },
            )
        }
        book.seriesName?.let { series ->
            val position = book.seriesPosition?.let { p -> " #${p.toString().removeSuffix(".0")}" } ?: ""
            Text(
                "$series$position",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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

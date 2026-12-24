package app.storywire.player.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.di.AppContainer
import app.storywire.model.Book
import app.storywire.model.records.Bookmark
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.launch

/** Lists personal bookmarks for either a stable catalog ID or an already-known record ID. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    container: AppContainer,
    catalogBookId: String? = null,
    recordBookId: String? = null,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit = {},
    onOpenRecord: (String) -> Unit = {},
) {
    val books by container.libraryRepository.observeBooks().collectAsStateWithLifecycle(emptyList())
    val catalogBook = catalogBookId?.let { id -> books.firstOrNull { it.id == id } }
    val vm: BookmarksViewModel? = when {
        catalogBook != null -> viewModel(
            key = "bookmarks-catalog-${catalogBook.id}",
            factory = BookmarksViewModel.factory(catalogBook),
        )
        recordBookId != null -> viewModel(
            key = "bookmarks-record-$recordBookId",
            factory = BookmarksViewModel.factory(recordBookId),
        )
        else -> null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bookmarks") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (vm == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    if (catalogBookId != null) {
                        "Book media is unavailable. Choose a retained record to inspect its bookmarks."
                    } else {
                        "No bookmark record selected"
                    },
                    modifier = Modifier.padding(24.dp),
                )
            }
        } else {
            BookmarksContent(
                vm = vm,
                catalogBook = catalogBook,
                container = container,
                onOpenPlayer = onOpenPlayer,
                onOpenRecord = onOpenRecord,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun BookmarksContent(
    vm: BookmarksViewModel,
    catalogBook: Book?,
    container: AppContainer,
    onOpenPlayer: () -> Unit,
    onOpenRecord: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val recordState by vm.recordState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Bookmark?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val recordBook = recordState.recordBook
    val title = recordBook?.title ?: catalogBook?.title ?: "Book bookmarks"
    val mediaUnavailable = !bookmarkPlaybackEnabled(catalogBook, recordBook, recordState.isUnavailable)

    Column(modifier.fillMaxSize()) {
        if (catalogBook == null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    "Playback is unavailable for this retained record. Bookmarks remain inspectable.",
                    Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (recordState.isUnavailable) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Bookmarks are temporarily unavailable", style = MaterialTheme.typography.titleSmall)
                    Text(
                        recordState.attachmentError ?: "Try again when this book is available.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (recordState.retainedBooks.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Retained records", style = MaterialTheme.typography.labelMedium)
                        recordState.retainedBooks.forEach { retained ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${retained.title} · ${retained.id}",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = { onOpenRecord(retained.id) }) { Text("Inspect") }
                            }
                        }
                    }
                }
            }
        }
        uiState.editError?.let { error ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text(error, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (actionError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(actionError!!, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { actionError = null }) { Text("Dismiss") }
                }
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        if (bookmarks.isEmpty()) {
            Text(
                "No bookmarks yet. Save one from the player while listening.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(bookmarks, key = { it.id }) { bookmark ->
                    BookmarkRow(
                        bookmark = bookmark,
                        recordBook = recordBook,
                        catalogBook = catalogBook,
                        playbackEnabled = !mediaUnavailable,
                        onJump = {
                            scope.launch {
                                val result = jumpToBookmark(container, catalogBook, recordBook, bookmark)
                                if (result.isSuccess) onOpenPlayer()
                                else actionError = result.exceptionOrNull()?.message ?: "Could not restore bookmark"
                            }
                        },
                        onEdit = { editing = bookmark },
                        onDelete = { scope.launch { vm.delete(bookmark.id) } },
                    )
                }
            }
        }
        uiState.deletedBookmark?.let { deleted ->
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Bookmark deleted", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { scope.launch { vm.undoDelete() } }) { Text("Undo") }
                }
            }
        }
    }

    editing?.let { bookmark ->
        BookmarkEditor(
            bookmark = bookmark,
            positionLabel = bookmarkPositionLabel(bookmark, catalogBook, recordBook),
            onSave = { edited ->
                scope.launch {
                    vm.edit(edited)
                    editing = null
                }
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
internal fun BookmarkRow(
    bookmark: Bookmark,
    recordBook: RecordBook?,
    catalogBook: Book?,
    playbackEnabled: Boolean,
    onJump: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = bookmarkPositionLabel(bookmark, catalogBook, recordBook)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val hasTitle = !bookmark.title.isNullOrBlank()
                    Text(
                        if (hasTitle) bookmarkDisplayTitle(bookmark) else context,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (hasTitle) Text(context, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            bookmark.note?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    onClick = onJump,
                    enabled = playbackEnabled,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Go to bookmark position at $context" },
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Restore, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(bookmarkPositionActionLabel(playbackEnabled), style = MaterialTheme.typography.labelLarge)
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, "Edit bookmark", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, "Delete bookmark", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private suspend fun jumpToBookmark(
    container: AppContainer,
    catalogBook: Book?,
    recordBook: RecordBook?,
    bookmark: Bookmark,
): Result<Unit> {
    val book = catalogBook ?: return Result.failure(IllegalStateException("Book media is unavailable"))
    val record = recordBook ?: return Result.failure(IllegalStateException("Bookmark record is unavailable"))
    return jumpToBookmarkForUi(book, record, bookmark, object : BookmarkPlaybackActions {
        override val currentBookId: String? get() = container.playbackController.currentBookId()

        override suspend fun restore(position: SavedPosition): Result<Unit> =
            container.playbackController.restore(position)

        override suspend fun play(book: Book, wholeBookPositionMs: Long): Result<Unit> = runCatching {
            // Supplying only a whole-book coordinate lets AppContainer derive the saved part offset.
            container.playBook(book, positionMs = wholeBookPositionMs, navigationCause = "bookmark")
        }
    })
}

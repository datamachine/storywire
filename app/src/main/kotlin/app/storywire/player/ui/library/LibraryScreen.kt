package app.storywire.player.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.catalog.BookView
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.StorywireMark
import app.storywire.player.ui.components.StorywireWordmark
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.components.ShelfTabs
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.player.BookLaunchFeedback
import app.storywire.model.Book
import app.storywire.model.source.RemoteProvider

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    onBookClick: (String) -> Unit,
    onHistory: (String) -> Unit,
    onOpenPlayer: () -> Unit,
    onSettingsClick: () -> Unit,
    onRemoteSourcesClick: () -> Unit,
    onPlexClick: () -> Unit,
    onRecent: (BookView) -> Unit,
    onRemoteLibraryClick: () -> Unit,
    onDownloadsClick: () -> Unit,
) {
    val vm: LibraryViewModel = viewModel(factory = LibraryViewModel.factory)
    BookLaunchFeedback(vm.playback, onOpenPlayer)
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val downloadedIds by vm.downloadedIds.collectAsStateWithLifecycle()
    val importError by vm.importError.collectAsStateWithLifecycle()
    val isImporting by vm.isImporting.collectAsStateWithLifecycle()
    val connection by container.remoteConnectionRegistry.state.collectAsStateWithLifecycle()

    val cached by remember(container) {
        container.remoteLibraryIndex.observeHasCachedLibraries()
    }.collectAsStateWithLifecycle(initialValue = false)
    val canBrowse = connection.connections.any { it.config.enabledLibraryIds.isNotEmpty() } ||
        (cached && connection.connections.isEmpty())
    val hasPlex = connection.connections.any { it.config.provider == RemoteProvider.PLEX }
    val plexEnabled = connection.connections.any {
        it.config.provider == RemoteProvider.PLEX && it.config.enabledLibraryIds.isNotEmpty()
    }

    val showShelves = plexEnabled || (cached && connection.connections.isEmpty())

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(importError) {
        importError?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearImportError()
        }
    }

    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importSingleFile)
    }
    val openTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::importFolder)
    }

    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    Scaffold(
        topBar = {
            Column {
                var addMenuExpanded by remember { mutableStateOf(false) }
                var moreMenuExpanded by remember { mutableStateOf(false) }
                TopAppBar(
                    title = { StorywireWordmark() },
                    actions = {
                        if (!canBrowse && uiState.books.isNotEmpty()) {
                            TextButton(onClick = onRemoteSourcesClick) { Text("Connect") }
                        }
                        IconButton(onClick = { addMenuExpanded = true }, enabled = !isImporting) {
                            Icon(Icons.Filled.Add, contentDescription = "Add audiobook")
                        }
                        DropdownMenu(expanded = addMenuExpanded, onDismissRequest = { addMenuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Connect Plex") },
                                onClick = { addMenuExpanded = false; onPlexClick() },
                            )
                            DropdownMenuItem(
                                text = { Text("Manage remote sources") },
                                onClick = { addMenuExpanded = false; onRemoteSourcesClick() },
                            )
                            DropdownMenuItem(
                                text = { Text("Add audiobook") },
                                onClick = {
                                    addMenuExpanded = false
                                    openDocument.launch(arrayOf("*/*"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Add audiobook folder") },
                                onClick = {
                                    addMenuExpanded = false
                                    openTree.launch(null)
                                },
                            )
                        }
                        IconButton(onClick = { moreMenuExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More library options")
                        }
                        DropdownMenu(expanded = moreMenuExpanded, onDismissRequest = { moreMenuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Downloads") },
                                onClick = {
                                    moreMenuExpanded = false
                                    onDownloadsClick()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                onClick = {
                                    moreMenuExpanded = false
                                    onSettingsClick()
                                },
                            )
                        }
                    },
                )
                if (canBrowse || showShelves || uiState.books.isNotEmpty() || searchQuery.isNotEmpty()) {
                    HomeSearchField(searchQuery, vm::setSearchQuery)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val personal by container.listening.settings.collectAsStateWithLifecycle()
        val books = remember(uiState.books, downloadedIds, personal) {
            uiState.books.filterNot { personal.profiles[it.id]?.let { p -> p.hidden || p.abandoned } == true }.filter { it.sourceRef == null || it.lastPlayedAtMs != null || it.id in downloadedIds }
        }
        var shelf by rememberSaveable { mutableStateOf(LibraryShelf.ALL) }
        val filtered = remember(books, shelf, downloadedIds) {
            libraryBooks(books, shelf, downloadedIds, "")
        }
        val continueListening = remember(books) {
            books.filter { it.progress?.let { p -> p.hasStarted && !p.isComplete } == true }
                .maxByOrNull { it.lastPlayedAtMs ?: 0L }
        }
        val remaining = filtered.filterNot { shelf == LibraryShelf.ALL && it.id == continueListening?.id }

        when {
            searchQuery.isNotBlank() -> HomeSearchResults(
                container = container,
                query = searchQuery,
                onOpen = onBookClick,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            books.isEmpty() && !showShelves && !canBrowse -> EmptyLibrary(
                onAddBook = { openDocument.launch(arrayOf("*/*")) },
                onAddFolder = { openTree.launch(null) },
                isConnected = canBrowse,
                onBrowseRemote = onRemoteLibraryClick,
                onConnect = onRemoteSourcesClick,
                onPlex = onPlexClick,
                hasPlex = hasPlex,
                isImporting = isImporting,
                modifier = Modifier.padding(padding),
            )
            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (isImporting) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text("Adding audiobook…", modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    if (continueListening != null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Continue listening", style = MaterialTheme.typography.titleLarge)
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val current by container.playbackController.currentBook.collectAsStateWithLifecycle()
                            val state by container.playbackController.state.collectAsStateWithLifecycle()
                            val playing = current?.id == continueListening.id && state.isPlaying
                            ContinueListeningItem(
                                book = continueListening,
                                onClick = { onBookClick(continueListening.id) },
                                playing = playing,
                                onResume = {
                                    if (playing) onOpenPlayer() else vm.playBook(continueListening)
                                },
                            )
                        }
                    }
                    if (showShelves || canBrowse || books.isNotEmpty()) {
                        item(key = "home-shelves", span = { GridItemSpan(maxLineSpan) }) {
                            HomeShelves(container, onRecent, onBookClick)
                        }
                    }
                    if (books.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PrimaryAction(onClick = onRemoteLibraryClick, modifier = Modifier.fillMaxWidth()) {
                                Text("Open library")
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            TextButton(onClick = onRemoteSourcesClick, modifier = Modifier.fillMaxWidth()) {
                                Text("Manage remote sources")
                            }
                        }
                        return@LazyVerticalGrid
                    }
                    if (books.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ShelfTabs(LibraryShelf.entries, shelf, { it.label }) { shelf = it }
                        }
                    }
                    if (remaining.isNotEmpty() || filtered.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val heading = when {
                                shelf == LibraryShelf.RECENT -> "Recently played"
                                shelf == LibraryShelf.DOWNLOADED -> "Downloaded books"
                                else -> "On this device and recently played"
                            }
                            Text(heading, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (filtered.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        val message = when {
                            shelf == LibraryShelf.RECENT -> "Books appear here after you play them."
                            else -> "No downloads yet. Open a book in Library to download it."
                        }
                        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(remaining, key = { it.id }) { book ->
                        Column {
                            BookGridItem(book) { onBookClick(book.id) }
                            if (shelf == LibraryShelf.RECENT) {
                                TextButton(onClick = { onHistory(book.id) }) { Text("History") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueListeningItem(book: Book, playing: Boolean, onClick: () -> Unit, onResume: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(cover = book.cover, title = book.title, modifier = Modifier.size(88.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        book.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    book.author?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).widthIn(min = 104.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${formatTime(book.progress?.positionMs ?: 0L)} listened", style = MaterialTheme.typography.bodySmall)
                    book.progress?.let { progress ->
                        LinearProgressIndicator(
                            progress = { if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f },
                            modifier = Modifier.fillMaxWidth(),
                            drawStopIndicator = {},
                        )
                    }
                }
                Button(
                    onClick = onResume,
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (!playing) Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(if (playing) "Open player" else "Resume", Modifier.padding(start = if (playing) 0.dp else 6.dp))
                }
            }
        }
    }
}

@Composable
private fun BookGridItem(book: Book, onClick: () -> Unit) {
    Column(modifier = Modifier.clickable(onClick = onClick)) {
        CoverImage(
            cover = book.cover,
            title = book.title,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        )
        Text(
            book.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            book.author ?: "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (book.progress?.isComplete == true) {
            Text("Finished", style = MaterialTheme.typography.labelMedium)
        }
        book.progress?.takeIf { it.hasStarted && !it.isComplete }?.let { progress ->
            LinearProgressIndicator(
                progress = { if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Text("Resume at ${formatTime(progress.positionMs)}", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun EmptyLibrary(
    onAddBook: () -> Unit,
    onAddFolder: () -> Unit,
    isConnected: Boolean,
    onBrowseRemote: () -> Unit,
    onConnect: () -> Unit,
    onPlex: () -> Unit,
    hasPlex: Boolean,
    isImporting: Boolean,
    modifier: Modifier = Modifier,
) {
    val copy = emptyLibraryCopy(isConnected)
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StorywireMark(Modifier.padding(bottom = 18.dp).size(96.dp))
        Text(copy.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            copy.description,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Box(Modifier.height(24.dp))
        if (isImporting) {
            CircularProgressIndicator()
            Text("Adding audiobook…")
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isConnected) {
                    PrimaryAction(onClick = onBrowseRemote, modifier = Modifier.fillMaxWidth()) {
                        Text("Open library")
                    }
                }
                if (!hasPlex) {
                    PrimaryAction(onClick = onPlex, modifier = Modifier.fillMaxWidth()) { Text("Connect Plex") }
                }
                SecondaryAction(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hasPlex || isConnected) "Manage remote sources" else "Connect Audiobookshelf")
                }
                SecondaryAction(onClick = onAddBook, modifier = Modifier.fillMaxWidth()) {
                    Text("Add local audiobook")
                }
                androidx.compose.material3.TextButton(onClick = onAddFolder) {
                    Text("Add an audiobook folder")
                }
            }
        }
    }
}

package com.omnitome.app.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import com.omnitome.app.ui.formatTime
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.model.Book

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    onBookClick: (String) -> Unit,
    onSettingsClick: () -> Unit,
    onRemoteLibraryClick: () -> Unit,
    onDownloadsClick: () -> Unit,
) {
    val vm: LibraryViewModel = viewModel(factory = LibraryViewModel.factory)
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val downloadedIds by vm.downloadedIds.collectAsStateWithLifecycle()
    val importError by vm.importError.collectAsStateWithLifecycle()
    val isImporting by vm.isImporting.collectAsStateWithLifecycle()
    val connection by container.remoteConnectionCoordinator.state.collectAsStateWithLifecycle()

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

    Scaffold(
        topBar = {
            var addMenuExpanded by remember { mutableStateOf(false) }
            var moreMenuExpanded by remember { mutableStateOf(false) }
            TopAppBar(
                title = { Text("Omnitome") },
                actions = {
                    IconButton(onClick = { addMenuExpanded = true }, enabled = !isImporting) {
                        Icon(Icons.Filled.Add, contentDescription = "Add audiobook")
                    }
                    DropdownMenu(expanded = addMenuExpanded, onDismissRequest = { addMenuExpanded = false }) {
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
                        if (connection.isConnected) {
                            DropdownMenuItem(
                                text = { Text("Browse Audiobookshelf") },
                                onClick = {
                                    moreMenuExpanded = false
                                    onRemoteLibraryClick()
                                },
                            )
                        }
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
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val books = uiState.books
        var offlineOnly by remember { mutableStateOf(false) }
        val visibleBooks = if (offlineOnly) books.filter { it.id in downloadedIds } else books
        val continueListening = remember(visibleBooks) {
            visibleBooks.filter { it.progress?.let { progress -> progress.hasStarted && !progress.isComplete } == true }
                .maxByOrNull { it.lastPlayedAtMs ?: 0L }
        }
        val filtered = remember(visibleBooks, searchQuery) {
            if (searchQuery.isBlank()) visibleBooks.filter { it.id != continueListening?.id }
            else visibleBooks.filter {
                it.title.contains(searchQuery, ignoreCase = true) ||
                    it.author?.contains(searchQuery, ignoreCase = true) == true
            }
        }

        when {
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            books.isEmpty() -> EmptyLibrary(
                onAddBook = { openDocument.launch(arrayOf("*/*")) },
                onAddFolder = { openTree.launch(null) },
                isConnected = connection.isConnected,
                onBrowseRemote = onRemoteLibraryClick,
                onConnect = onSettingsClick,
                isImporting = isImporting,
                modifier = Modifier.padding(padding),
            )
            offlineOnly && visibleBooks.isEmpty() -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text("No downloaded books yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        if (isImporting) {
                            Column {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text("Adding audiobook…", modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(
                                selected = !offlineOnly,
                                onClick = { offlineOnly = false },
                                label = { Text("All") },
                            )
                            androidx.compose.material3.FilterChip(
                                selected = offlineOnly,
                                onClick = { offlineOnly = true },
                                label = { Text("Downloaded") },
                            )
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = vm::setSearchQuery,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search library") },
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            trailingIcon = if (searchQuery.isNotBlank()) {
                                {
                                    IconButton(onClick = { vm.setSearchQuery("") }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "Clear library search")
                                    }
                                }
                            } else null,
                            singleLine = true,
                        )
                    }
                    if (continueListening != null && searchQuery.isBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Continue listening", style = MaterialTheme.typography.titleMedium)
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ContinueListeningItem(continueListening,
                                onClick = { onBookClick(continueListening.id) },
                                onResume = { vm.playBook(continueListening) })
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(if (searchQuery.isBlank()) "Your books" else "Search results", style = MaterialTheme.typography.titleMedium)
                    }
                    if (filtered.isEmpty() && searchQuery.isNotBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("No books match “$searchQuery”. Try a title or author.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(filtered, key = { it.id }) { book ->
                        BookGridItem(book) { onBookClick(book.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueListeningItem(book: Book, onClick: () -> Unit, onResume: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
    Row(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CoverImage(
            cover = book.cover,
            title = book.title,
            modifier = Modifier.size(96.dp),
        )
        Column(Modifier.weight(1f)) {
        Text(
            book.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        book.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
        Text("${formatTime(book.progress?.positionMs ?: 0L)} listened", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
        book.progress?.let { progress ->
            LinearProgressIndicator(
                progress = { if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(onClick = onResume, modifier = Modifier.padding(top = 12.dp)) { Text("Resume") }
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
        book.progress?.takeIf { it.hasStarted && !it.isComplete }?.let { progress ->
            LinearProgressIndicator(
                progress = { if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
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
    isImporting: Boolean,
    modifier: Modifier = Modifier,
) {
    val copy = emptyLibraryCopy(isConnected)
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(copy.title, style = MaterialTheme.typography.headlineSmall)
        Text(
            copy.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Box(Modifier.height(24.dp))
        if (isImporting) {
            CircularProgressIndicator()
            Text("Adding audiobook…")
        } else {
            if (isConnected) {
                Button(onClick = onBrowseRemote, modifier = Modifier.fillMaxWidth()) {
                    Text("Browse Audiobookshelf")
                }
                androidx.compose.material3.OutlinedButton(onClick = onAddBook, modifier = Modifier.fillMaxWidth()) {
                    Text("Add local audiobook")
                }
            } else {
                Button(onClick = onAddBook, modifier = Modifier.fillMaxWidth()) {
                    Text("Add audiobook")
                }
                androidx.compose.material3.OutlinedButton(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
                    Text("Connect Audiobookshelf")
                }
            }
            androidx.compose.material3.TextButton(onClick = onAddFolder) {
                Text("Add an audiobook folder")
            }
        }
    }
}

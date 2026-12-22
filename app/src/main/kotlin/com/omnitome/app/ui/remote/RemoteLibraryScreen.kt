package com.omnitome.app.ui.remote

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.size
import com.omnitome.app.ui.formatDurationReadable
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.model.source.RemoteBrowseFilter
import com.omnitome.model.source.RemoteLibraryKey

internal fun remoteLibraryFilterLabel(
    filter: RemoteBrowseFilter,
    connectionNames: Map<String, String> = emptyMap(),
    libraryNames: Map<RemoteLibraryKey, String> = emptyMap(),
): String = when (filter) {
    RemoteBrowseFilter.All -> "All libraries"
    is RemoteBrowseFilter.Connection -> connectionNames[filter.connectionId] ?: filter.connectionId
    is RemoteBrowseFilter.Library -> {
        val connection = connectionNames[filter.key.account.connectionId] ?: filter.key.account.connectionId
        val library = libraryNames[filter.key] ?: filter.key.libraryId
        remoteLibraryOriginLabel(connection, library)
    }
}

internal fun remoteLibraryOriginLabel(connectionName: String, libraryName: String): String =
    "$connectionName · $libraryName"

internal fun remoteLibraryStatusMessage(state: RemoteLibraryUiState): String? {
    val selectedKeys = state.libraries.filter { library ->
        library.enabled && when (val filter = state.filter) {
            RemoteBrowseFilter.All -> true
            is RemoteBrowseFilter.Connection -> library.key.account.connectionId == filter.connectionId
            is RemoteBrowseFilter.Library -> library.key == filter.key
        }
    }.map { it.key }
    val failed = selectedKeys.mapNotNull { key ->
        (state.syncStatuses[key] as? RemoteLibrarySyncStatus.Failed)?.let { key to it }
    }
    return when {
        failed.isNotEmpty() -> {
            val names = failed.map { (key, _) -> state.libraries.firstOrNull { it.key == key }?.name ?: key.libraryId }
            if (failed.size == 1) {
                "${names.single()}: ${remoteLibraryFailureMessage(failed.single().second.error)}"
            } else {
                "${failed.size} of ${selectedKeys.size} libraries need attention: ${names.joinToString(", ")}"
            }
        }
        state.syncErrorMessage != null -> state.syncErrorMessage
        state.isSyncing -> "Updating library index…"
        state.lastSyncedAtMs == null -> null
        state.isStale -> "Offline — showing the saved library"
        else -> "Library index up to date"
    }
}

internal fun remoteLibraryFailureMessage(error: Throwable): String = when (error) {
    is java.io.IOException -> "Could not reach the remote server."
    else -> "Remote request failed. Try again."
}

internal fun remoteLibraryGridColumnCount(widthDp: Float): Int = when {
    widthDp < 600f -> 2
    else -> ((widthDp - 32f + 12f) / (180f + 12f)).toInt().coerceAtLeast(2)
}

internal fun remoteLibraryEmptyMessage(state: RemoteLibraryUiState, hasQuery: Boolean, query: String = ""): String? = when {
    state.isLoading -> null
    hasQuery -> if (query.isBlank()) "No books match your search." else "No books match “$query”. Clear search to see all books."
    state.neverSynced && state.isSyncing -> "Building library index…"
    state.neverSynced -> "Could not build the library index."
    else -> "No books in this library."
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteLibraryScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    initialShelf: BookView? = null,
    onHistory: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val vm: RemoteLibraryViewModel = viewModel(factory = RemoteLibraryViewModel.factory)
    val connection by vm.connection.collectAsStateWithLifecycle()
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    var libraryMenuExpanded by remember { mutableStateOf(false) }

    val library = container.listening
    val books by library.books.collectAsStateWithLifecycle()
    val savedTab = initialShelf == BookView.LATER
    val historyTab = initialShelf == BookView.HISTORY
    val personal = savedTab || historyTab
    val options = when {
        savedTab -> listOf(BookView.LATER, BookView.FAVORITES)
        historyTab -> listOf(BookView.HISTORY, BookView.PLAYING, BookView.FINISHED)
        else -> listOf(
            BookView.TITLES, BookView.AUTHORS, BookView.SERIES, BookView.GENRE, BookView.NARRATORS,
            BookView.COLLECTIONS, BookView.YEAR, BookView.DURATION, BookView.NEXT, BookView.ADDED, BookView.RELEASED,
        )
    }
    var view by rememberSaveable { mutableStateOf(initialShelf ?: library.preference("view", BookView.TITLES)) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var directorySearch by rememberSaveable { mutableStateOf("") }
    var bookSearch by rememberSaveable { mutableStateOf("") }
    val directory = view.directory && selected == null
    val search = if (directory) directorySearch else bookSearch
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val directoryGrid = rememberLazyGridState()
    val bookGrid = rememberLazyGridState()
    val grid = if (directory) directoryGrid else bookGrid
    val sortKey = "sort.$view.$directory"
    val filterKey = "filter.$view"
    var order by rememberSaveable(sortKey) { mutableStateOf(library.preference(sortKey, Order.DEFAULT)) }
    var filter by rememberSaveable(filterKey) { mutableStateOf(if (personal) Selection.ALL else library.preference(filterKey, Selection.ALL)) }
    fun chooseMode(next: BookView) {
        focus.clearFocus()
        if (view != next) {
            directorySearch = ""
            directoryGrid.requestScrollToItem(0)
        }
        bookGrid.requestScrollToItem(0)
        bookSearch = ""
        selected = null
        view = next
        if (initialShelf == null) library.persist("view", next)
    }
    fun selectSource(filter: RemoteBrowseFilter) {
        chooseMode(view)
        directoryGrid.requestScrollToItem(0)
        vm.selectFilter(filter)
    }
    fun back() {
        if (selected != null) chooseMode(view) else onBack()
    }
    BackHandler(enabled = selected != null) { back() }
    val openBook = rememberBookOpener(vm, onOpenBook)
    val source = catalog.filter
    val group = selected
    val request = BrowseRequest(books, source, view, group, search, filter, order)
    val result by key(view, group, source) {
        androidx.compose.runtime.produceState<BrowseResult?>(null, request) {
            val snapshot = request
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { snapshot.run() }
        }
    }
    val matches = result?.groups.orEmpty()
    val filtered = result?.titles.orEmpty()
    val heading = group ?: when {
        savedTab -> "Listen Later"
        historyTab -> "History"
        initialShelf != null -> view.label
        else -> "Library"
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(heading, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = ::back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (directory && order != Order.COUNT && matches.size > 15 && view != BookView.YEAR) {
                        AlphabetJump(remember(matches) { matches.map { it.name } }) { index ->
                            focus.clearFocus()
                            // The search controls and result count precede the directory rows.
                            scope.launch { directoryGrid.scrollToItem(index + 2) }
                        }
                    }
                    if (grid.firstVisibleItemIndex > 0) {
                        TextButton(onClick = { scope.launch { grid.scrollToItem(0) } }) { Text("Top") }
                    }
                    if (catalog.libraries.isNotEmpty()) IconButton(onClick = vm::refresh, enabled = !catalog.isLoading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        val hasSavedOrEnabledLibrary = catalog.hasCachedLibraries ||
            connection.connections.any { it.config.enabledLibraryIds.isNotEmpty() }
        if (!personal && books.isEmpty() && !connection.isConnected && !hasSavedOrEnabledLibrary) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    connection.errorMessage ?: "Connect Plex or Audiobookshelf, or open Home to add local files.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onOpenSettings, modifier = Modifier.padding(top = 16.dp)) {
                    Text("Open Settings")
                }
            }
            return@Scaffold
        }

        if (result == null) {
            LinearProgressIndicator(Modifier.padding(padding).fillMaxWidth())
            return@Scaffold
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            key(view, group) {
                LazyVerticalGrid(
                    state = grid,
                    columns = GridCells.Fixed(remoteLibraryGridColumnCount(maxWidth.value)),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!personal) Picker(view.label, options, { it.label }, ::chooseMode)
                                else options.forEach { option ->
                                    FilterChip(view == option, { chooseMode(option) }, { Text(option.label) })
                                }
                                Picker(if (order == Order.DEFAULT) "Sort" else order.label,
                                    if (directory) listOf(Order.DEFAULT, Order.TITLE, Order.COUNT) else Order.entries - Order.COUNT,
                                    { if (directory && it == Order.TITLE) "Name A–Z" else it.label }) {
                                    order = it
                                    library.persist(sortKey, it)
                                    grid.requestScrollToItem(0)
                                }
                                if (!personal) Picker(if (filter == Selection.ALL) "Filter" else filter.label,
                                    Selection.entries, { it.label }) {
                                    filter = it
                                    library.persist(filterKey, it)
                                    grid.requestScrollToItem(0)
                                }
                            }
                            if (!personal && catalog.libraries.isNotEmpty() &&
                                (catalog.libraries.count { it.enabled } > 1 || books.any { it.device != null } || catalog.filter != RemoteBrowseFilter.All)
                            ) Box {
                                val connectionNames = catalog.connections.associate { it.config.connectionId to it.config.displayName }
                                val libraryNames = catalog.libraries.associate { it.key to it.name }
                                androidx.compose.material3.OutlinedButton(
                                    onClick = { libraryMenuExpanded = true },
                                ) {
                                    Text(remoteLibraryFilterLabel(catalog.filter, connectionNames, libraryNames))
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
                                }
                                DropdownMenu(
                                    expanded = libraryMenuExpanded,
                                    onDismissRequest = { libraryMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("All libraries") },
                                        onClick = {
                                            libraryMenuExpanded = false
                                            selectSource(RemoteBrowseFilter.All)
                                        },
                                    )
                                    catalog.connections.filter { status ->
                                        catalog.libraries.any { it.enabled && it.key.account.connectionId == status.config.connectionId }
                                    }.forEach { status ->
                                        DropdownMenuItem(
                                            text = { Text(status.config.displayName) },
                                            onClick = {
                                                libraryMenuExpanded = false
                                                selectSource(RemoteBrowseFilter.Connection(status.config.connectionId))
                                            },
                                        )
                                    }
                                    catalog.libraries.filter { it.enabled }.forEach { library ->
                                        DropdownMenuItem(
                                            text = { Text(remoteLibraryOriginLabel(library.connectionName, library.name)) },
                                            onClick = {
                                                libraryMenuExpanded = false
                                                selectSource(RemoteBrowseFilter.Library(library.key))
                                            },
                                        )
                                    }
                                }
                            }
                            if (group != null) Text(if (filtered.size == 1) "1 book" else "${filtered.size} books", style = MaterialTheme.typography.titleMedium)
                            if (!personal || filtered.size > 6 || search.isNotEmpty()) {
                                fun updateSearch(text: String) {
                                    grid.requestScrollToItem(0)
                                    if (directory) directorySearch = text else bookSearch = text
                                }
                                OutlinedTextField(
                                    value = search,
                                    onValueChange = ::updateSearch,
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = { Text(if (directory) "Search ${view.label.lowercase()}" else "Search books") },
                                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (search.isNotEmpty()) IconButton(onClick = { updateSearch("") }) {
                                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                        }
                                    },
                                    singleLine = true,
                                )
                            }
                            catalog.errorMessage?.let { message ->
                                Text(message, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { vm.clearError(); vm.refresh() }) { Text("Try again") }
                            }
                            remoteLibraryStatusMessage(catalog)?.takeUnless { it == "Library index up to date" }?.let { message ->
                                Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            catalog.syncErrorMessage?.let {
                                TextButton(onClick = { vm.clearError(); vm.refresh() }) { Text("Retry") }
                            }
                            if (catalog.isLoading || catalog.isSyncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }

                    if (directory) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(if (matches.isEmpty()) "No matching groups" else "${view.label} · ${matches.size}",
                                style = MaterialTheme.typography.titleMedium)
                        }
                        items(matches, key = { it.name }, span = { GridItemSpan(maxLineSpan) }) { entry ->
                            ListItem(
                                headlineContent = { Text(entry.name) },
                                trailingContent = { Text(if (entry.bookCount == 1) "1 book" else "${entry.bookCount} books") },
                                modifier = Modifier.clickable {
                                    focus.clearFocus()
                                    bookGrid.requestScrollToItem(0)
                                    bookSearch = ""
                                    selected = entry.name
                                },
                            )
                        }
                        return@LazyVerticalGrid
                    }
                    if (filtered.isEmpty() && !catalog.isSyncing && result != null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(when {
                                search.isNotBlank() || filter != Selection.ALL -> "No matches. Clear the search or change the filter."
                                view == BookView.LATER -> "Open a book and tap Listen Later to queue it here."
                                view == BookView.FAVORITES -> "Tap Favorite on a book to save it here."
                                view == BookView.NEXT -> "Finish a numbered book to see the next available book in its series."
                                historyTab -> "Your listening activity will appear here."
                                else -> remoteLibraryEmptyMessage(catalog, false) ?: "Loading…"
                            })
                        }
                    }
                    items(filtered, key = { it.item.id }, span = {
                        GridItemSpan(if (personal) maxLineSpan else 1)
                    }) { book ->
                        val id = book.item.id
                        val summary = book.summary
                        val cover = (book.device?.coverUri ?: catalog.coverUris[id])?.let(Uri::parse)
                        LaunchedEffect(id) { if (summary != null) vm.loadCover(summary) }
                        val open = { if (summary != null) openBook(summary) else onOpenBook(id) }
                        if (personal) {
                            ListItem(
                                modifier = Modifier.clickable(onClick = open),
                                leadingContent = { CoverImage(cover, book.item.title, Modifier.size(64.dp)) },
                                headlineContent = { Text(book.item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Column {
                                        book.author?.let { Text(it) }
                                        if (historyTab) {
                                            val date = book.state?.lastPlayedAtMs?.let { java.text.DateFormat.getDateInstance().format(java.util.Date(it)) }
                                            Text(listOfNotNull(if (book.finished) "Finished" else "In Progress", date).joinToString(" · "))
                                        }
                                    }
                                },
                                trailingContent = {
                                    if (historyTab) TextButton(onClick = { onHistory(id) }) { Text("History") }
                                    else IconButton(onClick = { library.toggle(id, view == BookView.FAVORITES) }) {
                                        Icon(Icons.Filled.Clear, "Remove from ${view.label}")
                                    }
                                },
                            )
                        } else {
                            Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                CoverImage(cover, book.item.title, Modifier.fillMaxWidth().aspectRatio(1f))
                                Text(book.item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                                book.item.series?.let { series ->
                                    val number = book.item.position?.toString()?.removeSuffix(".0")
                                    Text(if (number == null) series else "#$number · $series", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                                val info = listOfNotNull(
                                    book.duration?.let(::formatDurationReadable),
                                    if (view == BookView.ADDED) summary?.sourceAddedAtSeconds?.let {
                                        java.text.DateFormat.getDateInstance().format(java.util.Date(it * 1000L))
                                    } else book.release,
                                )
                                if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                                val origin = book.remote?.let { remoteLibraryOriginLabel(it.connectionName, it.libraryName) } ?: "On this device"
                                Text(origin, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> Picker(label: String, options: List<T>, text: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(false, { expanded = true }, { Text(label) },
            trailingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) })
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) }, onClick = { expanded = false; select(option) })
            }
        }
    }
}

@Composable
private fun AlphabetJump(names: List<String>, onJump: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("A–Z") }
    if (!open) return
    val initials = remember(names) {
        names.indices.distinctBy { names[it].first().uppercaseChar() }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Jump to a letter") },
        text = {
            LazyVerticalGrid(columns = GridCells.Adaptive(52.dp)) {
                items(initials) { index ->
                    TextButton(onClick = { open = false; onJump(index) }) {
                        Text(names[index].first().uppercase())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
    )
}

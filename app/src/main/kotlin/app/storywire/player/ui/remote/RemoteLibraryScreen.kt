package app.storywire.player.ui.remote

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.player.catalog.BookView
import app.storywire.player.catalog.BrowseRequest
import app.storywire.player.catalog.BrowseResult
import app.storywire.player.catalog.Order
import app.storywire.player.catalog.Selection
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.EmptyListMessage
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.components.ShelfTabs
import app.storywire.player.ui.formatDurationReadable
import app.storywire.player.ui.library.LibrarySearchField
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteLibraryScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    initialShelf: BookView? = null,
    initialGroup: String? = null,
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
            BookView.SHELVES, BookView.SMART, BookView.TAGS, BookView.EDITIONS, BookView.HIDDEN, BookView.ABANDONED,
            BookView.COLLECTIONS, BookView.YEAR, BookView.DURATION, BookView.NEXT, BookView.ADDED, BookView.RELEASED,
        )
    }
    var view by rememberSaveable { mutableStateOf(initialShelf ?: library.preference("view", BookView.TITLES)) }
    var selected by rememberSaveable { mutableStateOf(initialGroup) }
    var directorySearch by rememberSaveable { mutableStateOf("") }
    var bookSearch by rememberSaveable { mutableStateOf("") }
    val directory = view.directory && selected == null
    val search = if (directory) directorySearch else bookSearch
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val directoryGrid = rememberLazyGridState()
    val bookGrid = rememberLazyGridState()
    val grid = if (directory) directoryGrid else bookGrid
    val showScrollToTop by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    val sortKey = "sort.$view.$directory"
    val filterKey = "filter.$view"
    var order by rememberSaveable(sortKey) { mutableStateOf(library.preference(sortKey, Order.DEFAULT)) }
    var filter by rememberSaveable(filterKey) {
        val showAll = personal || (initialGroup != null && view == initialShelf)
        mutableStateOf(if (showAll) Selection.ALL else library.preference(filterKey, Selection.ALL))
    }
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
    val source = if (personal) RemoteBrowseFilter.All else catalog.filter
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
                    if (showScrollToTop) {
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
                PrimaryAction(onClick = onOpenSettings, modifier = Modifier.padding(top = 16.dp)) {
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
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (personal) {
                                ShelfTabs(options, view, { if (it == BookView.HISTORY) "All" else it.label }, ::chooseMode)
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!personal) {
                                    BrowseMenu(
                                        selected = view,
                                        options = options,
                                        label = { it.label },
                                        modifier = Modifier.weight(1f),
                                        select = ::chooseMode,
                                    )
                                }
                                BrowseMenu(
                                    selected = order,
                                    options = if (directory) listOf(Order.DEFAULT, Order.TITLE, Order.COUNT)
                                        else Order.entries - Order.COUNT,
                                    label = { if (directory && it == Order.TITLE) "Name A–Z" else it.label },
                                    icon = Icons.AutoMirrored.Filled.Sort,
                                    placeholder = "Sort",
                                    default = Order.DEFAULT,
                                ) {
                                    order = it
                                    library.persist(sortKey, it)
                                    grid.requestScrollToItem(0)
                                }
                                if (!personal) {
                                    BrowseMenu(
                                        selected = filter,
                                        options = Selection.entries,
                                        label = { it.label },
                                        icon = Icons.Filled.Tune,
                                        placeholder = "Filter",
                                        default = Selection.ALL,
                                    ) {
                                        filter = it
                                        library.persist(filterKey, it)
                                        grid.requestScrollToItem(0)
                                    }
                                }
                                if (savedTab && view == BookView.LATER) QueueOptions(library)
                                if (historyTab) Insights(container, books)
                            }
                            if (view == BookView.LATER && (order != Order.DEFAULT || search.isNotBlank())) {
                                Text("Clear search and use Default order to move books in the queue.")
                            }
                            if (directory && view == BookView.SMART) SmartOptions(library)
                            if (view == BookView.EDITIONS) {
                                Text(if (directory) "In Organize, give each edition the same group name."
                                    else "Each edition keeps its own listening position. Chapter layouts may differ.")
                            }
                            if (directory && view in listOf(BookView.SHELVES, BookView.TAGS) && matches.isEmpty()) {
                                Text("Open a book and tap Organize to add shelves and tags.")
                            }
                            if (view == BookView.SERIES && group != null) SeriesSummary(books.filter {
                                it.listed && it.visible(source) && it.series?.trim().equals(group, true)
                            })
                            if (!personal && catalog.libraries.isNotEmpty() &&
                                (catalog.libraries.count { it.enabled } > 1 || books.any { it.device != null } || catalog.filter != RemoteBrowseFilter.All)
                            ) Box {
                                val connectionNames = catalog.connections.associate { it.config.connectionId to it.config.displayName }
                                val libraryNames = catalog.libraries.associate { it.key to it.name }
                                SecondaryAction(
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
                                LibrarySearchField(
                                    search, ::updateSearch,
                                    if (directory) "Search ${view.label.lowercase()}" else "Search books",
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
                            val hint = when {
                                search.isNotBlank() || filter != Selection.ALL -> "Clear the search or change the filter."
                                view == BookView.LATER -> "Open a book and tap Listen Later to queue it here."
                                view == BookView.FAVORITES -> "Tap Favorite on a book to save it here."
                                view == BookView.NEXT -> "Finish a numbered book to see the next available book in its series."
                                view == BookView.HIDDEN || view == BookView.ABANDONED -> "Change a book’s status in Organize."
                                historyTab -> "Your listening activity will appear here."
                                else -> remoteLibraryEmptyMessage(catalog, false) ?: "Loading…"
                            }
                            val searching = search.isNotBlank() || filter != Selection.ALL
                            EmptyListMessage(
                                when {
                                    searching -> Icons.Filled.Search
                                    historyTab -> Icons.Filled.History
                                    else -> Icons.Filled.Bookmark
                                },
                                when {
                                    searching -> "No matches"
                                    view == BookView.LATER -> "Your queue is empty"
                                    view == BookView.FAVORITES -> "No favorites yet"
                                    else -> "No books here yet"
                                },
                                hint,
                            )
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
                                modifier = Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = open),
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                leadingContent = { CoverImage(cover, book.item.title, Modifier.size(64.dp)) },
                                headlineContent = { Text(book.item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Column {
                                        book.author?.let { Text(it) }
                                        if (view == BookView.LATER && order == Order.DEFAULT && search.isBlank()) {
                                            val index = filtered.indexOf(book)
                                            Row {
                                                for (delta in listOf(-1, 1)) {
                                                    val target = filtered.getOrNull(index + delta) ?: continue
                                                    IconButton(onClick = { library.move(id, target.item.id) }) {
                                                        Icon(
                                                            if (delta < 0) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                                            if (delta < 0) "Move up" else "Move down",
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (historyTab) {
                                            val date = book.state?.lastPlayedAtMs?.let { java.text.DateFormat.getDateInstance().format(java.util.Date(it)) }
                                            Text(listOfNotNull(if (book.finished) "Finished" else "In Progress", date).joinToString(" · "))
                                        }
                                    }
                                },
                                trailingContent = {
                                    if (historyTab) IconButton(onClick = { onHistory(id) }) {
                                        Icon(Icons.Filled.History, "Listening history for ${book.item.title}")
                                    }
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
                                book.series?.let { series ->
                                    val number = book.position?.toString()?.removeSuffix(".0")
                                    Text(if (number == null) series else "#$number · $series", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                                if (view == BookView.EDITIONS) Text(book.percent?.let { "$it% complete" } ?: "Unknown progress")
                                if (view == BookView.SERIES || view == BookView.EDITIONS) summary?.narrators?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString()) }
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
private fun <T : Any> BrowseMenu(
    selected: T,
    options: List<T>,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    placeholder: String = "",
    default: T? = null,
    select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val active = selected != default
    Box(modifier) {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 6.dp),
        ) {
            val tint = if (active || expanded) colors.primary else colors.onSurfaceVariant
            if (icon != null) {
                Icon(icon, null, Modifier.size(19.dp), tint = tint)
            }
            Text(
                text = if (active) label(selected) else placeholder,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
                color = if (icon == null) colors.onSurface else tint,
                style = if (icon == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            )
            if (icon == null) {
                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp), tint = tint)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                val isSelected = option == selected
                DropdownMenuItem(
                    modifier = Modifier.semantics { this.selected = isSelected },
                    text = { Text(label(option)) },
                    trailingIcon = {
                        if (isSelected) Icon(Icons.Filled.Check, null, tint = colors.primary)
                    },
                    onClick = {
                        expanded = false
                        select(option)
                    },
                )
            }
        }
    }
}

@Composable
internal fun <T> Picker(label: String, options: List<T>, text: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        SecondaryAction(onClick = { expanded = true }) {
            Text(label, Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp))
        }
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

package com.omnitome.app.ui.remote

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceIdentity

internal fun remoteLibraryStatusMessage(state: RemoteLibraryUiState): String? = when {
    state.isSyncing -> "Updating library index…"
    state.syncErrorMessage != null -> state.syncErrorMessage
    state.lastSyncedAtMs == null -> null
    state.isStale -> "Offline — showing the saved library"
    else -> "Library index up to date"
}

internal fun remoteLibraryImportActionLabel(isImporting: Boolean): String =
    if (isImporting) "Adding…" else "Add to library"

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
    onImported: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val vm: RemoteLibraryViewModel = viewModel(factory = RemoteLibraryViewModel.factory)
    val connection by vm.connection.collectAsStateWithLifecycle()
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    var libraryMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Remote library") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = vm::refresh, enabled = !catalog.isLoading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        val hasSavedOrEnabledLibrary = catalog.hasCachedLibraries ||
            connection.connections.any { it.config.enabledLibraryIds.isNotEmpty() }
        if (!connection.isConnected && !hasSavedOrEnabledLibrary) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    connection.errorMessage ?: "Connect a remote source in Settings first.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onOpenSettings, modifier = Modifier.padding(top = 16.dp)) {
                    Text("Open Settings")
                }
            }
            return@Scaffold
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(remoteLibraryGridColumnCount(maxWidth.value)),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Library", style = MaterialTheme.typography.titleMedium)
                    Box {
                        val selected = catalog.libraries.firstOrNull { it.id == catalog.selectedLibraryId }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { libraryMenuExpanded = true },
                            enabled = catalog.libraries.isNotEmpty(),
                        ) {
                            Text(selected?.name ?: "No library selected")
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = libraryMenuExpanded,
                            onDismissRequest = { libraryMenuExpanded = false },
                        ) {
                            catalog.libraries.forEach { library ->
                                DropdownMenuItem(
                                    text = { Text(library.name) },
                                    onClick = {
                                        libraryMenuExpanded = false
                                        vm.selectLibrary(library.id)
                                    },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = catalog.searchQuery,
                        onValueChange = vm::setSearchQuery,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search this library") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = catalog.searchQuery.takeIf { it.isNotEmpty() }?.let {
                            {
                                IconButton(onClick = { vm.setSearchQuery("") }) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                    )
                    catalog.errorMessage?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { vm.clearError(); vm.refresh() }) { Text("Try again") }
                    }
                    remoteLibraryStatusMessage(catalog)?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    catalog.syncErrorMessage?.let {
                        TextButton(onClick = { vm.clearError(); vm.refresh() }) { Text("Retry") }
                    }
                    if (catalog.isLoading || catalog.isSyncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }

            val filtered = catalog.books
            remoteLibraryEmptyMessage(catalog, hasQuery = catalog.searchQuery.isNotBlank(), query = catalog.searchQuery)?.let { message ->
                if (filtered.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(filtered, key = { it.ref.itemId }) { summary ->
                RemoteBookCard(
                    summary = summary,
                    cover = catalog.coverUris[SourceIdentity.bookId(summary.ref)]?.let(Uri::parse),
                    isImporting = SourceIdentity.bookId(summary.ref) in catalog.importingIds,
                    isImported = SourceIdentity.bookId(summary.ref) in catalog.importedIds,
                    importError = catalog.importErrors[SourceIdentity.bookId(summary.ref)],
                    onLoadCover = { vm.loadCover(summary) },
                    onImport = { vm.importBook(summary) },
                    onOpen = {
                        val id = SourceIdentity.bookId(summary.ref)
                        if (id in catalog.importedIds) onImported(id)
                    },
                )
            }
        }
        }
    }
}

@Composable
private fun RemoteBookCard(
    summary: SourceBookSummary,
    cover: Uri?,
    isImporting: Boolean,
    isImported: Boolean,
    importError: String?,
    onLoadCover: () -> Unit,
    onImport: () -> Unit,
    onOpen: () -> Unit,
) {
    androidx.compose.runtime.LaunchedEffect(summary.ref) { onLoadCover() }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = isImported, onClick = onOpen)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CoverImage(
            cover = cover,
            title = summary.title,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        )
        Text(summary.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        summary.author?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        summary.seriesName?.let { series ->
            Text(
                series,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isImported) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Added", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
        } else if (importError != null) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    Text(importError, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onImport) { Text("Retry") }
                }
            }
        } else {
            TextButton(onClick = onImport, enabled = !isImporting) {
                if (isImporting) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(end = 8.dp))
                    Text(remoteLibraryImportActionLabel(isImporting = true))
                }
                else {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(remoteLibraryImportActionLabel(isImporting = false))
                }
            }
        }
    }
}

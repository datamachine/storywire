package com.omnitome.app.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnitome.app.di.AppContainer
import com.omnitome.model.Book
import com.omnitome.model.records.RecordBook
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordLinkScreen(
    container: AppContainer,
    recordBookId: String,
    onBack: () -> Unit,
    onLinked: () -> Unit = {},
) {
    val books by container.libraryRepository.observeBooks().collectAsStateWithLifecycle(emptyList())
    var source by remember(recordBookId) { mutableStateOf<RecordBook?>(null) }
    var loading by remember(recordBookId) { mutableStateOf(true) }
    var loadError by remember(recordBookId) { mutableStateOf<String?>(null) }
    LaunchedEffect(recordBookId) {
        loading = true
        loadError = null
        try {
            source = container.recordsRepository.retainedBooks().firstOrNull { it.id == recordBookId }
            if (source == null) loadError = "This retained record is no longer available."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            loadError = failure.message ?: "Could not load retained record"
        } finally {
            loading = false
        }
    }
    val vm = remember(source, books) {
        source?.let { record ->
            RecordLinkViewModel(
                source = record,
                suggestions = books,
                linkAction = RecordLinkAction { sourceId, catalogId, mapping ->
                    container.recordLinker.link(sourceId, catalogId, mapping)
                },
            )
        }
    }
    val state = vm?.uiState?.collectAsStateWithLifecycle()?.value

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Relink retained records") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding)
            .windowInsetsPadding(WindowInsets.navigationBars)
        when {
            loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = "Loading retained record" })
            }
            loadError != null -> Column(contentModifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(loadError!!)
                OutlinedButton(onClick = onBack) { Text("Back") }
            }
            vm != null && state != null -> RecordLinkContent(vm, state, onLinked, contentModifier)
        }
    }
}

@Composable
private fun RecordLinkContent(
    vm: RecordLinkViewModel,
    state: RecordLinkUiState,
    onLinked: () -> Unit,
    modifier: Modifier,
) {
    var targetMenuExpanded by remember { mutableStateOf(false) }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Choose a catalog book and explicitly map every retained part. Title and author are suggestions only; Omnitome never auto-links a same-title book.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(state.source.title, style = MaterialTheme.typography.titleMedium)
        state.source.author?.takeIf(String::isNotBlank)?.let { author ->
            Text(author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        Text("Catalog suggestion", style = MaterialTheme.typography.titleSmall)
        Box {
            OutlinedButton(
                onClick = { targetMenuExpanded = true },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Choose catalog book" },
            ) {
                Text(
                    state.selectedTarget?.let { target -> "${target.title}${target.author?.let { author -> " · $author" } ?: ""}" } ?: "Choose a catalog book",
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = targetMenuExpanded, onDismissRequest = { targetMenuExpanded = false }) {
                state.suggestions.forEach { book ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(book.title)
                                book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        },
                        onClick = { vm.selectTarget(book.id); targetMenuExpanded = false },
                        modifier = Modifier.semantics { contentDescription = "Suggestion ${book.title}" },
                    )
                }
            }
        }
        if (state.selectedTarget != null) {
            Text("Part mapping", style = MaterialTheme.typography.titleSmall)
            Text(
                "Map each source part to a different target part. Link stays disabled until validation succeeds.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.source.layout.parts.forEach { sourcePart ->
                PartMappingRow(vm, state, sourcePart.id)
            }
        }
        state.validationError?.let { error ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(error, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        state.error?.let { error ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(error, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        if (state.linked) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text("Records linked. Playback and resume progress were not changed.", Modifier.padding(12.dp))
            }
            TextButton(onClick = onLinked, modifier = Modifier.semantics { contentDescription = "Done relinking records" }) { Text("Done") }
        } else {
            Button(
                onClick = vm::link,
                enabled = state.canLink && !state.isSaving,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Link records" },
            ) { Text(if (state.isSaving) "Linking…" else "Link records") }
        }
    }
}

@Composable
private fun PartMappingRow(vm: RecordLinkViewModel, state: RecordLinkUiState, sourcePartId: String) {
    var expanded by remember(sourcePartId, state.selectedTarget?.id) { mutableStateOf(false) }
    val selectedTargetPartId = state.sourceToTargetPartIds[sourcePartId]
    val targetParts = state.selectedTarget?.parts.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(sourcePartId, style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Map source part $sourcePartId" },
            ) {
                Text(selectedTargetPartId ?: "Choose target part", Modifier.weight(1f))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                targetParts.forEach { targetPart ->
                    DropdownMenuItem(
                        text = { Text(targetPart.id) },
                        onClick = { vm.setPartMapping(sourcePartId, targetPart.id); expanded = false },
                        modifier = Modifier.semantics { contentDescription = "Target part ${targetPart.id}" },
                    )
                }
                DropdownMenuItem(text = { Text("Clear") }, onClick = { vm.setPartMapping(sourcePartId, null); expanded = false })
            }
        }
    }
}

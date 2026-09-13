package com.omnitome.app.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import com.omnitome.app.di.AppContainer
import com.omnitome.model.records.RecordBook
import kotlinx.coroutines.CancellationException

/** Entry point for personal records whose catalog media is no longer available. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RetainedRecordsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenHistory: (String) -> Unit,
    onOpenBookmarks: (String) -> Unit,
    onOpenLink: (String) -> Unit = {},
    onOpenArchive: (String?) -> Unit = {},
) {
    var records by remember { mutableStateOf<List<RecordBook>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        records = null
        error = null
        try {
            records = container.recordsRepository.retainedBooks()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            error = failure.message ?: "Could not load retained records"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(savedRecordsTitle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
        when {
            records == null && error == null -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = "Loading retained records" })
            }
            error != null -> Column(contentModifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error!!)
                OutlinedButton(onClick = { attempt += 1 }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text("Try again", Modifier.padding(start = 8.dp))
                }
            }
            records!!.isEmpty() -> Box(contentModifier.padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(savedRecordsEmptyCopy(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { onOpenArchive(null) }, modifier = Modifier.semantics { contentDescription = retainedArchiveActionLabel(false) }) {
                        Text(retainedArchiveActionLabel(false))
                    }
                }
            }
            else -> LazyColumn(
                contentModifier.windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 48.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    OutlinedButton(onClick = { onOpenArchive(null) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = retainedArchiveActionLabel(true) }) {
                        Text(retainedArchiveActionLabel(true))
                    }
                    Text(
                        savedRecordsScopeCopy(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                items(records!!, key = { "retained-record:${it.id}" }) { record ->
                    RetainedRecordRow(record, onOpenHistory, onOpenBookmarks, onOpenLink, onOpenArchive)
                    HorizontalDivider()
                }
            }
        }
    }
}

internal fun savedRecordsTitle(): String = "Saved records"

internal fun savedRecordsEmptyCopy(): String =
    "No saved records from removed books."

internal fun savedRecordsScopeCopy(): String =
    "Bookmarks and listening history from books removed from your library appear here. Playback and restore stay disabled until a book is relinked."

internal fun retainedArchiveActionLabel(hasRecords: Boolean): String = "Export bookmarks & history"

@Composable
private fun RetainedRecordRow(
    record: RecordBook,
    onOpenHistory: (String) -> Unit,
    onOpenBookmarks: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenArchive: (String?) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(record.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        record.author?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            "Playback unavailable · records remain inspectable",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onOpenHistory(record.id) }, modifier = Modifier.semantics { contentDescription = "Inspect history for ${record.title}" }) { Text("History") }
            TextButton(onClick = { onOpenBookmarks(record.id) }, modifier = Modifier.semantics { contentDescription = "Inspect bookmarks for ${record.title}" }) { Text("Bookmarks") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onOpenLink(record.id) }, modifier = Modifier.semantics { contentDescription = "Relink ${record.title}" }) { Text("Relink") }
            TextButton(onClick = { onOpenArchive(record.id) }, modifier = Modifier.semantics { contentDescription = "Export records for ${record.title}" }) { Text("Export") }
        }
    }
}

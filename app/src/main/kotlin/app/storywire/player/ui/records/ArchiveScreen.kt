package app.storywire.player.ui.records

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.backup.BackupWorker
import app.storywire.player.backup.ListeningBackup
import app.storywire.player.di.AppContainer
import app.storywire.player.di.appViewModelFactory
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    container: AppContainer,
    onBack: () -> Unit,
    recordBookId: String? = null,
    onOpenUnmatched: () -> Unit = {},
) {
    val context = LocalContext.current
    val vm: ArchiveViewModel = viewModel(
        key = "records-archive-${recordBookId ?: "all"}",
        factory = remember(context, container) {
            appViewModelFactory {
                ArchiveViewModel(
                    archive = ListeningBackup(container),
                    recordsRepository = container.recordsRepository,
                    fileAccess = ContentResolverArchiveFileAccess(context.contentResolver),
                )
            }
        },
    )
    val state by vm.uiState.collectAsStateWithLifecycle()
    val createDocument = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> vm.exportArchive(uri, recordBookId) }
    val openDocument = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> vm.importArchive(uri) }
    val backupFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), vm::exportBackup)
    var schedule by remember { mutableStateOf(BackupWorker.status(context)) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            schedule = runCatching {
                BackupWorker.schedule(context, uri)
                BackupWorker.status(context)
            }.getOrDefault("Cannot access folder. Choose a writable folder.")
        }
    }
    val isBusy = state.phase == ArchivePhase.EXPORTING ||
        state.phase == ArchivePhase.IMPORTING ||
        state.phase == ArchivePhase.COMMITTING

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (recordBookId == null) "Backup and restore" else "Export record") },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (recordBookId == null && state.stageId == null) {
                Text("Full backup", style = MaterialTheme.typography.titleMedium)
                Text("Save progress, lists, bookmarks, history and preferences. Audio and credentials are excluded. Choose a private folder on this device.")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryAction(modifier = Modifier.weight(1f), onClick = { backupFile.launch("Storywire-backup.zip") }, enabled = !isBusy) { Text("Back up") }
                    SecondaryAction(modifier = Modifier.weight(1f), onClick = { openDocument.launch(arrayOf("application/zip", "application/octet-stream")) },
                        enabled = !isBusy) { Text("Restore") }
                }
                if (schedule.isEmpty()) {
                    TextButton(onClick = { folder.launch(null) }) { Text("Choose folder for weekly backups") }
                } else {
                    Text(schedule)
                    TextButton(onClick = {
                        BackupWorker.schedule(context, null)
                        schedule = ""
                    }) { Text("Stop weekly backups") }
                }
                HorizontalDivider()
                Text("Bookmarks and history", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                archiveScopeCopy(recordBookId),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Records-only JSON imports merge bookmarks and history without changing playback or progress.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryAction(
                    onClick = { createDocument.launch(if (recordBookId == null) "storywire-records.json" else "storywire-record.json") },
                    enabled = !isBusy && state.stageId == null,
                    modifier = Modifier.weight(1f).semantics { contentDescription = if (recordBookId == null) "Export bookmarks and listening history" else "Export this record" },
                ) {
                    Icon(Icons.Filled.FileDownload, contentDescription = null)
                    Text("Export", Modifier.padding(start = 6.dp))
                }
                SecondaryAction(
                    onClick = { openDocument.launch(arrayOf("application/json", "text/json")) },
                    enabled = !isBusy && recordBookId == null && state.stageId == null,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Import records archive" },
                ) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Text("Import", Modifier.padding(start = 6.dp))
                }
            }

            if (isBusy) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator()
                    Text(
                        when (state.phase) {
                            ArchivePhase.EXPORTING -> "Writing archive…"
                            ArchivePhase.IMPORTING -> "Reading archive…"
                            else -> "Applying archive…"
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            state.message?.let { message ->
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(message, Modifier.padding(12.dp))
                }
            }
            state.error?.let { error ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(error, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }

            if (state.phase == ArchivePhase.READY || state.completed) {
                HorizontalDivider()
                Text("Archive summary", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (state.summaryIsEstimate) {
                        "Archive contents estimate: ${state.summary.added} personal books declared. Merge counts are available after Apply."
                    } else {
                        "Added ${state.summary.added} · unchanged ${state.summary.unchanged} · conflicts ${state.summary.conflicting} · unmatched ${state.summary.unmatched}"
                    },
                    modifier = Modifier.semantics {
                        contentDescription = if (state.summaryIsEstimate) {
                            "Archive contents estimate: ${state.summary.added} personal books declared"
                        } else {
                            "Archive summary: ${state.summary.added} added, ${state.summary.unchanged} unchanged, ${state.summary.conflicting} conflicts, ${state.summary.unmatched} unmatched"
                        }
                    },
                )
                if (state.summary.unmatched > 0L) {
                    TextButton(onClick = onOpenUnmatched, modifier = Modifier.semantics { contentDescription = "Review unmatched records" }) {
                        Text("Review unmatched records")
                    }
                }
                state.conflicts.forEach { conflict ->
                    BookmarkConflictCard(conflict, onKeepLocal = { vm.resolveBookmarkConflict(conflict.id, false) }, onUseImported = { vm.resolveBookmarkConflict(conflict.id, true) })
                }
                vm.backup?.let { backup ->
                    backup.preview?.let { preview ->
                        var replace by remember(state.stageId) { mutableStateOf(backup.replaceProgress) }
                        var settings by remember(state.stageId) { mutableStateOf(backup.restoreSettings) }
                        Text("${preview.matched} books matched · ${preview.unmatched} unmatched · ${preview.conflicts} existing positions")
                        Text("Lists will merge. Import books or reconnect sources before restoring. Unmatched positions are skipped. Restoring the current book stops playback.")
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(replace, { replace = it; backup.replaceProgress = it }, enabled = !isBusy)
                            Text("Replace existing listening positions")
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(settings, { settings = it; backup.restoreSettings = it }, enabled = !isBusy)
                            Text("Restore playback, Bluetooth, sleep and appearance settings")
                        }
                    }
                }
                if (state.phase == ArchivePhase.READY) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryAction(
                            onClick = vm::commitImport,
                            enabled = state.conflicts.isEmpty() && state.summary.conflicting == 0L && !isBusy,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Apply imported records" },
                        ) { Text("Apply import") }
                        TextButton(onClick = vm::cancelImport, enabled = !isBusy, modifier = Modifier.semantics { contentDescription = "Cancel staged import" }) {
                            Text("Cancel")
                        }
                    }
                    if (state.conflicts.isNotEmpty()) {
                        Text(
                            "Choose how to handle each editable bookmark before applying the archive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

internal fun archiveScopeCopy(recordBookId: String?): String = if (recordBookId == null) {
    "Export includes bookmarks and listening history for books in your library and books in Saved records."
} else {
    "Export includes bookmarks and listening history for this book."
}

@Composable
private fun BookmarkConflictCard(
    conflict: ArchiveBookmarkConflict,
    onKeepLocal: () -> Unit,
    onUseImported: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Bookmark conflict", style = MaterialTheme.typography.titleSmall)
            Text("Local: ${conflict.localTitle ?: "Untitled"}")
            Text("Imported: ${conflict.importedTitle ?: "Untitled"}")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onKeepLocal, modifier = Modifier.semantics { contentDescription = "Keep local bookmark" }) { Text("Keep local") }
                TextButton(onClick = onUseImported, modifier = Modifier.semantics { contentDescription = "Use imported bookmark" }) { Text("Use imported") }
            }
        }
    }
}

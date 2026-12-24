package app.storywire.player.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.EmptyListMessage
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.model.OfflineDownloadState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onBookClick: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val vm: DownloadsViewModel = viewModel(factory = DownloadsViewModel.factory)
    val items = vm.items.collectAsStateWithLifecycle().value
    val storage = vm.storage.collectAsStateWithLifecycle().value

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        val partialDownloads = items.count {
            it.download.state != OfflineDownloadState.DOWNLOADED &&
                it.download.state != OfflineDownloadState.REMOVING
        }
        val storageSummary = downloadStorageSummary(storage.offlineBytes, partialDownloads, storage.availableBytes)
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                Text(
                    storageSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EmptyListMessage(
                    Icons.Filled.FileDownload,
                    "No offline downloads yet",
                    "Open a book and tap Download to listen without a connection.",
                )
            }
        } else {
            val verification by vm.verification.collectAsStateWithLifecycle()
            val report = (verification as? TravelStatus.Report)?.rows
            var expanded by remember { mutableStateOf(true) }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    val ready = items.filter { it.download.state == OfflineDownloadState.DOWNLOADED }
                    val duration = ready.sumOf { it.book?.totalDurationMs?.coerceAtLeast(0L) ?: 0L }
                    val bytes = ready.sumOf { it.download.bytesDownloaded }
                    Text("Downloaded · ${ready.size} books", style = MaterialTheme.typography.titleMedium)
                    Text("${app.storywire.player.ui.formatDurationReadable(duration)} audio · ${formatOfflineBytes(bytes)} complete")
                    Text("${formatOfflineBytes(storage.offlineBytes - bytes)} partial and temporary files")
                    Text(
                        storageSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SecondaryAction(
                        onClick = { expanded = true; vm.verifyDownloads() },
                        enabled = verification != TravelStatus.Checking,
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    ) {
                        Text(if (verification == TravelStatus.Checking) "Checking audio…" else "Check travel readiness")
                    }
                    if (report != null) {
                        Text(travelReport(report), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "Hide last check" else "Show last check")
                        }
                    }
                }
                if (report != null && expanded) items(report) { result ->
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(result.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            result.summary(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (result.problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                    }
                }
                items(items, key = { it.download.bookId }) { item ->
                    DownloadRow(item, vm, onBookClick, onOpenSettings)
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadListItem,
    vm: DownloadsViewModel,
    onBookClick: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val download = item.download
    val totalBytes = download.totalBytes
    val resume = rememberDownloadStartAction(download.state == OfflineDownloadState.PAUSED) {
        vm.resume(item)
    }
    val retry = rememberDownloadStartAction(
        download.state == OfflineDownloadState.FAILED,
    ) {
        vm.retry(item)
    }
    val cancel = rememberDownloadStartAction(false) { vm.cancel(item) }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            item.book?.let { book -> CoverImage(book.cover, book.title, Modifier.size(64.dp)) }
            Column(Modifier.weight(1f)) {
                Text(
                    item.book?.title ?: "Audiobook",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                )
                Text(
                    downloadStatus(download.state, download.errorMessage),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (download.state == OfflineDownloadState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (totalBytes != null && totalBytes > 0L) {
            LinearProgressIndicator(
                progress = { (download.bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (download.state == OfflineDownloadState.DOWNLOADING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (download.state) {
                OfflineDownloadState.DOWNLOADED -> {
                    PrimaryAction(onClick = { onBookClick(download.bookId) }) { Text("Open") }
                    SecondaryAction(onClick = { vm.remove(item) }) { Text("Remove") }
                }
                OfflineDownloadState.QUEUED,
                OfflineDownloadState.WAITING_FOR_WIFI,
                -> SecondaryAction(onClick = cancel) { Text(downloadAction(download.state)) }
                OfflineDownloadState.DOWNLOADING -> SecondaryAction(onClick = { vm.pause(item) }) { Text(downloadAction(download.state)) }
                OfflineDownloadState.PAUSED -> PrimaryAction(onClick = resume) { Text(downloadAction(download.state)) }
                OfflineDownloadState.FAILED -> PrimaryAction(onClick = retry) { Text(if (download.errorCategory == "MISSING_FILE") "Repair" else downloadAction(download.state)) }
                OfflineDownloadState.NEEDS_SIGN_IN -> PrimaryAction(onClick = onOpenSettings) { Text("Open Settings") }
                else -> Unit
            }
        }
    }
}

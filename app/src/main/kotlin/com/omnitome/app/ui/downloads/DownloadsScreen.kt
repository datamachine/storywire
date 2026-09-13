package com.omnitome.app.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.model.OfflineDownloadState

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
            Column(Modifier.fillMaxSize().padding(padding)) {
                Text(
                    storageSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No offline downloads yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Text(
                        storageSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (download.state) {
                OfflineDownloadState.DOWNLOADED -> {
                    Button(onClick = { onBookClick(download.bookId) }) { Text("Open") }
                    OutlinedButton(onClick = { vm.remove(item) }) { Text("Remove") }
                }
                OfflineDownloadState.QUEUED,
                OfflineDownloadState.WAITING_FOR_WIFI,
                -> OutlinedButton(onClick = cancel) { Text(downloadAction(download.state)) }
                OfflineDownloadState.DOWNLOADING -> OutlinedButton(onClick = { vm.pause(item) }) { Text(downloadAction(download.state)) }
                OfflineDownloadState.PAUSED -> Button(onClick = resume) { Text(downloadAction(download.state)) }
                OfflineDownloadState.FAILED -> Button(onClick = retry) { Text(downloadAction(download.state)) }
                OfflineDownloadState.NEEDS_SIGN_IN -> Button(onClick = onOpenSettings) { Text("Open Settings") }
                else -> Unit
            }
        }
    }
}

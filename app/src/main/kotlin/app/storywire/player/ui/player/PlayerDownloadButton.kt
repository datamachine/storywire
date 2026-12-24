package app.storywire.player.ui.player

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.model.Book
import app.storywire.model.OfflineDownloadState
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.downloads.downloadStatus
import app.storywire.player.ui.downloads.rememberDownloadStartAction
import kotlinx.coroutines.launch

@Composable
internal fun PlayerDownloadButton(container: AppContainer, book: Book, onDetails: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val download by remember(book.id) {
        container.offlineDownloadRepository.observeDownload(book.id)
    }.collectAsStateWithLifecycle(initialValue = null)
    var starting by remember(book.id) { mutableStateOf(false) }
    val state = download?.state
    val start = rememberDownloadStartAction(shouldRequestPermission = true) {
        if (!starting && state == null) {
            starting = true
            container.applicationScope.launch {
                try {
                    container.downloadCoordinator.startDownload(book).onFailure {
                        Toast.makeText(context, "Couldn’t start download. Check the server connection.", Toast.LENGTH_LONG).show()
                    }
                } finally {
                    starting = false
                }
            }
        }
    }
    if (state == null) {
        TextButton(onClick = start, enabled = !starting) {
            Icon(Icons.Outlined.Download, null)
            Spacer(Modifier.width(4.dp))
            Text(if (starting) "Starting…" else "Download")
        }
    } else {
        IconButton(onClick = onDetails) {
            Icon(
                when (state) {
                    OfflineDownloadState.DOWNLOADED -> Icons.Outlined.DownloadDone
                    OfflineDownloadState.PAUSED -> Icons.Outlined.PauseCircle
                    OfflineDownloadState.FAILED, OfflineDownloadState.NEEDS_SIGN_IN -> Icons.Outlined.ErrorOutline
                    else -> Icons.Outlined.Downloading
                },
                contentDescription = "${downloadStatus(state, null)}. Manage download",
            )
        }
    }
}

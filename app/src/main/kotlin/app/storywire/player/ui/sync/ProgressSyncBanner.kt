package app.storywire.player.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.storywire.model.source.SyncConflict
import app.storywire.player.ui.formatTime

internal fun progressConflictBody(conflict: SyncConflict): String {
    val server = formatTime(conflict.remotePositionMs) +
        if (conflict.remoteIsComplete) " (Finished)" else ""
    val local = formatTime(conflict.localPositionMs) +
        if (conflict.localIsComplete) " (Finished)" else ""
    return "Server is at $server · This device is at $local"
}

@Composable
internal fun ProgressSyncConflictBanner(
    conflict: SyncConflict,
    resolving: Boolean,
    error: String?,
    onKeepLocal: () -> Unit,
    onUseServer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Server has a different position", style = MaterialTheme.typography.titleMedium)
            Text(progressConflictBody(conflict), style = MaterialTheme.typography.bodyMedium)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onKeepLocal,
                    enabled = !resolving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Keep this device")
                }
                TextButton(
                    onClick = onUseServer,
                    enabled = !resolving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Go to server position")
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun ProgressSyncErrorRow(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Progress sync: $message",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text("Retry sync")
        }
    }
}

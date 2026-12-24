package app.storywire.player.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.storywire.model.records.SavedPosition

internal data class HistoryPreviewView(
    val previewing: Boolean = false,
    val preparing: Boolean = false,
    val remainingMs: Long? = null,
)

internal fun historyPositionPreviewKey(position: SavedPosition): String =
    "${position.recordBookId}:${position.layoutRevision}:${position.partId}:${position.offsetMs / 1000L}"

internal fun historyPreviewView(
    position: SavedPosition,
    activeKey: String?,
    preparing: Boolean,
    remainingMs: Long?,
): HistoryPreviewView {
    val active = activeKey == historyPositionPreviewKey(position)
    return HistoryPreviewView(
        previewing = active,
        preparing = active && preparing,
        remainingMs = if (active) remainingMs else null,
    )
}

@Composable
internal fun HistoryPositionActions(
    preview: HistoryPreviewView,
    enabled: Boolean,
    onPreview: () -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (preview.previewing && preview.remainingMs != null) {
            Text(
                historyPreviewSecondsLabel(preview.remainingMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(2.dp))
        }
        IconButton(
            onClick = onPreview,
            enabled = enabled,
            modifier = Modifier.size(48.dp),
        ) {
            when {
                preview.preparing -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).semantics { contentDescription = "Preparing preview" },
                    strokeWidth = 2.dp,
                )
                preview.previewing -> Icon(Icons.Filled.Stop, contentDescription = "Stop preview")
                else -> Icon(Icons.Filled.PlayArrow, contentDescription = "Preview position")
            }
        }
        FilledTonalButton(
            onClick = onGo,
            enabled = enabled,
            shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier.heightIn(min = 44.dp),
        ) {
            Text("Go")
        }
    }
}

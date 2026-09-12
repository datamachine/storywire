package com.omnitome.app.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.omnitome.app.ui.formatTime
import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.SavedPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Confirmation surface for a history coordinate. Nothing is restored from incidental row contact;
 * this sheet is only opened by an explicitly labelled endpoint action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestorePositionSheet(
    position: SavedPosition,
    contextLabel: String,
    restoreEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onRestore: suspend (SavedPosition) -> Result<Unit>,
    onBookmark: (suspend (SavedPosition) -> Result<Bookmark>)? = null,
) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("History position", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            Text(contextLabel)
            Text(
                "${position.partId} · ${formatTime(position.offsetMs)}",
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            )
            feedback?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.primary) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        scope.launch {
                            working = true
                            feedback = null
                            try {
                                onRestore(position).fold(
                                    onSuccess = { feedback = "Position restored. Playback is paused." },
                                    onFailure = { error -> feedback = error.message ?: "Could not restore this position" },
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } finally {
                                working = false
                            }
                        }
                    },
                    enabled = restoreEnabled && !working,
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = if (restoreEnabled) "Restore history position" else "Restore unavailable"
                    },
                ) { Text(if (restoreEnabled) "Restore here" else "Unavailable") }
                onBookmark?.let { bookmark ->
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                working = true
                                feedback = null
                                try {
                                    bookmark(position).fold(
                                        onSuccess = { feedback = "Bookmark saved" },
                                        onFailure = { error -> feedback = error.message ?: "Could not save bookmark" },
                                    )
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } finally {
                                    working = false
                                }
                            }
                        },
                        enabled = !working,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "Save history position as bookmark" },
                    ) { Text("Save bookmark") }
                }
            }
            TextButton(onClick = onDismiss, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

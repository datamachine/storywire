package app.storywire.player.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.storywire.player.ui.formatTime
import app.storywire.model.records.Bookmark

/** Small editor for the personal fields of a bookmark. Position and identity are read-only. */
@Composable
fun BookmarkEditor(
    bookmark: Bookmark,
    positionLabel: String = "Saved position · ${formatTime(bookmark.position.offsetMs)}",
    onSave: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(bookmark.id, bookmark.updatedAtMs) { mutableStateOf(bookmark.title.orEmpty()) }
    var note by remember(bookmark.id, bookmark.updatedAtMs) { mutableStateOf(bookmark.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit bookmark") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    positionLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = "Bookmark position, cannot be edited" },
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    shape = MaterialTheme.shapes.small,
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    shape = MaterialTheme.shapes.small,
                    label = { Text("Note") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                )
            }
        },
        confirmButton = {
            Button(shape = MaterialTheme.shapes.small, onClick = { onSave(editedBookmark(bookmark, title, note)) }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

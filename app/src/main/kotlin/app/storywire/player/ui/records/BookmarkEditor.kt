package app.storywire.player.ui.records

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.storywire.model.records.Bookmark
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.remote.Editor

/** Editor for the personal fields of a bookmark. Position and identity are read-only. */
@Composable
fun BookmarkEditor(
    bookmark: Bookmark,
    positionLabel: String = "Saved position · ${formatTime(bookmark.position.offsetMs)}",
    onSave: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(bookmark.id, bookmark.updatedAtMs) { mutableStateOf(bookmark.title.orEmpty()) }
    var note by remember(bookmark.id, bookmark.updatedAtMs) { mutableStateOf(bookmark.note.orEmpty()) }

    Editor(
        title = "Edit bookmark",
        close = onDismiss,
        save = { onSave(editedBookmark(bookmark, title, note)) },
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
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            label = { Text("Title") },
            singleLine = true,
        )
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            label = { Text("Note") },
            minLines = 3,
        )
    }
}

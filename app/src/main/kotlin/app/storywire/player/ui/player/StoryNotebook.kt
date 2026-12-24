package app.storywire.player.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.catalog.*
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SwitchSetting
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.remote.Editor
import java.util.UUID

@Composable
internal fun StoryNotebook(
    library: ListeningCatalog,
    id: String,
    position: Long,
    close: () -> Unit,
    seek: (Long) -> Unit,
) {
    val settings by library.settings.collectAsStateWithLifecycle()
    val books by library.books.collectAsStateWithLifecycle()
    val previous = remember(books, id) { earlierVolumes(books, id) }
    val notes = settings.profiles[id]?.notes.orEmpty()
    var reveal by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<StoryNote?>(null) }
    var remove by remember { mutableStateOf<StoryNote?>(null) }
    fun update(change: (List<StoryNote>) -> List<StoryNote>) {
        library.update { settings -> settings.changeBook(id) { it.copy(notes = change(it.notes)) } }
    }
    edit?.let { original ->
        var subject by remember { mutableStateOf(original.subject) }
        var text by remember { mutableStateOf(original.text) }
        Editor("Note at ${formatTime(original.positionMs)}", { edit = null }, if (subject.isBlank()) null else ({
            val entry = original.copy(subject = subject.trim(), text = text.trim())
            update { rows -> rows.filterNot { it.id == entry.id } + entry }
        })) {
            OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, label = { Text("Character, place or topic") }, singleLine = true)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, label = { Text("Details and connections") }, minLines = 3)
        }
        return
    }
    remove?.let { note ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("Delete note for ${note.subject}?") },
            confirmButton = { TextButton(onClick = {
                update { rows -> rows.filterNot { it.id == note.id } }
                remove = null
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancel") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Story notebook") },
        text = {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("Notes from finished earlier volumes in this library appear below.")
                    if (notes.any { it.positionMs > position }) {
                        SwitchSetting("Reveal future notes", reveal) { reveal = it }
                    }
                }
                items(notes.atPosition(position, reveal)) { note ->
                    Text(note.subject, style = MaterialTheme.typography.titleMedium)
                    Text(note.text)
                    Row(Modifier.fillMaxWidth()) {
                        TextButton(modifier = Modifier.weight(1f), onClick = { seek(note.positionMs) }) { Text("Go to ${formatTime(note.positionMs)}") }
                        IconButton(onClick = { edit = note }) { Icon(Icons.Filled.Edit, "Edit note") }
                        IconButton(onClick = { remove = note }) { Icon(Icons.Filled.Delete, "Delete note") }
                    }
                    HorizontalDivider()
                }
                for (volume in previous) {
                    item { Text(volume.item.title, style = MaterialTheme.typography.titleMedium) }
                    items(volume.profile.notes.sortedBy { it.positionMs }) { Text("${it.subject} · ${it.text}") }
                }
            }
        },
        confirmButton = {
            PrimaryAction(onClick = { edit = StoryNote(UUID.randomUUID().toString(), "", "", position) }) {
                Text("Add at ${formatTime(position)}")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

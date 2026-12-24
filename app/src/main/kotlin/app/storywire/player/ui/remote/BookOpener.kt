package app.storywire.player.ui.remote

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.storywire.model.source.SourceBookSummary
import kotlinx.coroutines.ensureActive

@Composable
internal fun rememberBookOpener(
    vm: RemoteLibraryViewModel,
    onOpen: (String) -> Unit,
): (SourceBookSummary) -> Unit {
    var pending by remember { mutableStateOf<SourceBookSummary?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val book = pending
    if (book != null) {
        if (failure == null) LaunchedEffect(book.ref) {
            val result = vm.openBook(book)
            coroutineContext.ensureActive()
            if (pending == book) {
                result.onSuccess {
                    pending = null
                    onOpen(it)
                }.onFailure { failure = vm.openingError(it) }
            }
        }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (failure == null) "Opening book…" else "Couldn’t open book") },
            text = { failure?.let { Text(it) } ?: LinearProgressIndicator() },
            confirmButton = {
                if (failure != null) TextButton(onClick = { failure = null }) { Text("Retry") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
    return { if (pending == null) { failure = null; pending = it } }
}

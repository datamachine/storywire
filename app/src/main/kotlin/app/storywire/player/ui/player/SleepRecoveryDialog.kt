package app.storywire.player.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.formatTime
import app.storywire.playback.hasFileChapters
import app.storywire.playback.sectionTitle
import app.storywire.data.local.SleepPosition
import app.storywire.data.local.SleepRecovery
import app.storywire.model.BookMath

internal fun rewindFromStop(stop: SleepPosition, durations: List<Long>, amountMs: Long): SleepPosition? {
    if (stop.partIndex !in durations.indices) return null
    var index = stop.partIndex
    var offset = stop.offsetMs - amountMs
    while (offset < 0L && index > 0) {
        val previous = durations[--index]
        if (previous == BookMath.UNKNOWN_DURATION_MS) return null
        offset += previous
    }
    return SleepPosition(index, offset.coerceAtLeast(0L))
}

@Composable
internal fun SleepRecoveryDialog(
    point: SleepRecovery,
    book: app.storywire.model.Book,
    onSeek: (SleepPosition) -> Unit,
    onHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val durations = book.parts.map { it.durationMs }
    fun label(position: SleepPosition): String {
        val time = formatTime(position.offsetMs)
        if (book.hasFileChapters()) return "${book.sectionTitle(position.partIndex, null)} · $time"
        return formatTime(book.wholeBookPosition(position.partIndex, position.offsetMs))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("After your timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Timer started at ${label(point.start)}")
                PrimaryAction(modifier = Modifier.fillMaxWidth(), onClick = { onSeek(point.start) }) { Text("Return to timer start") }
                point.stop?.let { stop ->
                    point.elapsedMs?.let { Text("Listening time · ${formatTime(it)}") }
                    Text("Timer ended at ${label(stop)}")
                    SecondaryAction(modifier = Modifier.fillMaxWidth(), onClick = { onSeek(stop) }) { Text("Go to timer end") }
                    for (minutes in listOf(5, 10)) {
                        val target = rewindFromStop(stop, durations, minutes * 60_000L) ?: continue
                        SecondaryAction(modifier = Modifier.fillMaxWidth(), onClick = { onSeek(target) }) { Text("Back $minutes minutes from end") }
                    }
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = onHistory) { Text("Open listening history") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

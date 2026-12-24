package app.storywire.player.ui.records

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.model.Book
import app.storywire.model.records.*
import app.storywire.playback.previewPosition
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PreviewPlaces(
    container: AppContainer,
    book: Book,
    layout: MediaLayout,
    places: List<HistoryPlace>,
    label: (SavedPosition) -> String,
    restore: (SavedPosition) -> Unit,
    close: () -> Unit,
) {
    val current by container.playbackController.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<HistoryPlace?>(null) }
    var status by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { selected = null }
    }
    LaunchedEffect(selected, current.isPlaying) {
        val place = selected ?: return@LaunchedEffect
        if (current.isPlaying) {
            selected = null
            return@LaunchedEffect
        }
        val point = PositionResolver.resolve(place.position, layout) as? PositionResolution.Resolved ?: return@LaunchedEffect
        status = "Loading…"
        try {
            previewPosition(container.appContext, book, point, container.offlinePlaybackResolver,
                container.remoteConnectionRegistry.playbackResolver) { status = "Playing sample" }
            status = "Sample finished"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Couldn’t play this sample"
        }
        selected = null
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("Find my place", style = MaterialTheme.typography.titleLarge)
            Text("Preview up to 12 seconds without changing your saved position.",
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (current.isPlaying) {
                TextButton(onClick = { container.playbackController.pause() }) { Text("Pause playback to preview") }
            } else if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.primary)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val date = DateFormat.getDateInstance()
                val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                places.groupBy { date.format(Date(it.atMs)) }.forEach { (day, entries) ->
                    item { Text(day, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
                    items(entries) { place ->
                        Text(place.label + " · " + time.format(Date(place.atMs)), style = MaterialTheme.typography.labelLarge)
                        Text(label(place.position))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                enabled = !current.isPlaying,
                                onClick = {
                                    status = ""
                                    selected = if (selected == place) null else place
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (selected == place) "Stop" else "Preview") }
                            PrimaryAction(onClick = { close(); restore(place.position) }, modifier = Modifier.weight(1f)) {
                                Text("Go here")
                            }
                        }
                    }
                }
            }
            TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

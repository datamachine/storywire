package app.storywire.player.ui.records

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.model.Book
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.SavedPosition
import app.storywire.playback.previewPosition
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.formatTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private sealed interface PositionPreviewState {
    data object Idle : PositionPreviewState
    data object Preparing : PositionPreviewState
    data class Playing(val remainingMs: Long) : PositionPreviewState
    data object Finished : PositionPreviewState
    data class Error(val message: String) : PositionPreviewState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedPositionSheet(
    container: AppContainer,
    catalogBook: Book?,
    layout: MediaLayout,
    selection: HistoryPositionSelection,
    isRetained: Boolean,
    isUnavailable: Boolean,
    isClearing: Boolean,
    isRestoring: Boolean,
    restoreError: String?,
    onGoTo: (SavedPosition) -> Unit,
    onViewSession: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val playbackState by container.playbackController.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val selectionKey = remember(selection) {
        "${selection.session.id}:${selection.event.id}:${selection.position.partId}:${selection.position.offsetMs}:${selection.phrase}"
    }
    var previewState by remember(selectionKey) { mutableStateOf<PositionPreviewState>(PositionPreviewState.Idle) }
    var previewJob by remember(selectionKey) { mutableStateOf<Job?>(null) }
    val unavailableReason = remember(selection.position, layout, isRetained, isUnavailable, catalogBook) {
        if (catalogBook == null && !isRetained) {
            "Audio for this book isn't available. Reconnect its source to use this position."
        } else {
            historyPositionUnavailableReason(selection.position, layout, isRetained, isUnavailable || catalogBook == null)
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        previewState = PositionPreviewState.Idle
    }

    fun dismiss() {
        if (isRestoring) return
        stopPreview()
        onDismiss()
    }

    fun startPreview() {
        val book = catalogBook ?: return
        if (unavailableReason != null) return
        stopPreview()
        previewState = PositionPreviewState.Preparing
        previewJob = scope.launch {
            var started = false
            try {
                val point = PositionResolver.resolve(selection.position, layout) as? PositionResolution.Resolved
                if (point == null) {
                    previewState = PositionPreviewState.Error("This position can't be previewed with the current audio layout.")
                    return@launch
                }
                coroutineScope {
                    var ticker: Job? = null
                    previewPosition(
                        context = container.appContext,
                        book = book,
                        position = point,
                        offline = container.offlinePlaybackResolver,
                        remote = container.remoteConnectionRegistry.playbackResolver,
                        onPlaying = {
                            started = true
                            previewState = PositionPreviewState.Playing(HISTORY_PREVIEW_DURATION_MS)
                            ticker = launch {
                                val startedAt = SystemClock.elapsedRealtime()
                                while (isActive) {
                                    val remaining = (HISTORY_PREVIEW_DURATION_MS - (SystemClock.elapsedRealtime() - startedAt))
                                        .coerceAtLeast(0L)
                                    previewState = PositionPreviewState.Playing(remaining)
                                    if (remaining == 0L) break
                                    delay(100L)
                                }
                            }
                        },
                    )
                    ticker?.cancel()
                }
                previewState = if (started) PositionPreviewState.Finished else PositionPreviewState.Error("Couldn't play this preview.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                previewState = PositionPreviewState.Error("Couldn't play this preview.")
            }
        }
    }

    LifecycleResumeEffect(selectionKey) {
        onPauseOrDispose {
            previewJob?.cancel()
            previewJob = null
            previewState = PositionPreviewState.Idle
        }
    }

    LaunchedEffect(playbackState.isPlaying) {
        if (playbackState.isPlaying) stopPreview()
    }

    ModalBottomSheet(
        onDismissRequest = ::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Saved position",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconButton(onClick = ::dismiss, enabled = !isRestoring) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    historyLocationLabel(selection.position, catalogBook, layout),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    formatTime(selection.position.offsetMs),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${selection.phrase} · ${historyDateTime(selection.event.atMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Session: ${historySessionLabel(selection.session)} · ${historySessionTimeRange(selection.session)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (unavailableReason != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        unavailableReason,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    PreviewBlock(
                        playbackIsPlaying = playbackState.isPlaying,
                        previewState = previewState,
                        onPausePlayback = { container.playbackController.pause() },
                        onStartPreview = ::startPreview,
                        onStopPreview = ::stopPreview,
                    )
                }

                if (restoreError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            restoreError,
                            modifier = Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                PrimaryAction(
                    onClick = {
                        stopPreview()
                        onGoTo(selection.position)
                    },
                    enabled = !isRestoring && !isClearing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isRestoring) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Going to position…")
                    } else {
                        Text("Go to this position")
                    }
                }
                Text(
                    "Opens the player paused here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (onViewSession != null && !isRestoring) {
                TextButton(
                    onClick = {
                        stopPreview()
                        onViewSession()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("View session")
                }
            }
        }
    }
}

@Composable
private fun PreviewBlock(
    playbackIsPlaying: Boolean,
    previewState: PositionPreviewState,
    onPausePlayback: () -> Unit,
    onStartPreview: () -> Unit,
    onStopPreview: () -> Unit,
) {
    Column(
        Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (playbackIsPlaying) {
            Text(
                "Pause current playback to preview this position.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SecondaryAction(onClick = onPausePlayback, modifier = Modifier.fillMaxWidth()) {
                Text("Pause playback")
            }
            return@Column
        }
        when (previewState) {
            PositionPreviewState.Idle -> {
                SecondaryAction(onClick = onStartPreview, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Preview 12 seconds")
                }
                Text(
                    "Plays a sample without changing your saved position.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PositionPreviewState.Preparing -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Preparing preview…", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = onStopPreview) { Text("Cancel") }
            }
            is PositionPreviewState.Playing -> {
                SecondaryAction(onClick = onStopPreview, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Stop preview")
                }
                LinearProgressIndicator(
                    progress = {
                        ((HISTORY_PREVIEW_DURATION_MS - previewState.remainingMs)
                            .coerceIn(0L, HISTORY_PREVIEW_DURATION_MS)
                            .toFloat() / HISTORY_PREVIEW_DURATION_MS)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    historyPreviewRemainingLabel(previewState.remainingMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(
                    "Saved position unchanged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PositionPreviewState.Finished -> {
                Text(
                    "Preview finished.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                SecondaryAction(onClick = onStartPreview, modifier = Modifier.fillMaxWidth()) {
                    Text("Play preview again")
                }
            }
            is PositionPreviewState.Error -> {
                Text(
                    previewState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                SecondaryAction(onClick = onStartPreview, modifier = Modifier.fillMaxWidth()) {
                    Text("Try again")
                }
            }
        }
    }
}

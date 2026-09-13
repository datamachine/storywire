package com.omnitome.app.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.app.ui.formatTime

/** Persistent compact player shown across the app when a book is loaded. */
@Composable
fun MiniPlayer(container: AppContainer, onOpen: () -> Unit) {
    val state by container.playbackController.state.collectAsStateWithLifecycle()
    val book by container.playbackController.currentBook.collectAsStateWithLifecycle()

    val b = book ?: return
    if (!state.isActive) return
    val action = playbackAction(
        isActive = state.isActive,
        isPlaying = state.isPlaying,
        isBuffering = state.isBuffering,
        hasError = state.hasError,
        hasSavedProgress = b.progress?.hasStarted == true,
    )
    val actionLabel = playbackActionLabel(action)

    Surface(
        onClick = onOpen,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = Modifier.navigationBarsPadding().semantics {
            contentDescription = "Open player for ${b.title}"
        },
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(cover = b.cover, title = b.title, modifier = Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        b.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        formatTime(state.wholeBookPositionMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        if (action == PlaybackAction.Retry) container.playbackController.retry()
                        else container.playbackController.playPause()
                    },
                    enabled = action != PlaybackAction.Loading,
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = actionLabel,
                    )
                }
            }
            if (state.wholeBookDurationMs > 0L) {
                LinearProgressIndicator(
                    progress = {
                        (state.wholeBookPositionMs.toFloat() / state.wholeBookDurationMs.toFloat())
                            .coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                )
            }
        }
    }
}

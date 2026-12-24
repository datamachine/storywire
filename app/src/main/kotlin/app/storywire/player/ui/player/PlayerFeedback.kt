package app.storywire.player.ui.player

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Returns the system-recommended duration for transient content controls when available. */
fun recommendedPlayerFeedbackTimeoutMs(context: Context): Long {
    if (Build.VERSION.SDK_INT < 29) return PLAYER_FEEDBACK_TIMEOUT_MS
    val manager = context.getSystemService(AccessibilityManager::class.java) ?: return PLAYER_FEEDBACK_TIMEOUT_MS
    return manager.getRecommendedTimeoutMillis(
        PLAYER_FEEDBACK_TIMEOUT_MS.toInt(),
        AccessibilityManager.FLAG_CONTENT_CONTROLS,
    ).toLong()
}

@Composable
fun PlayerFeedbackSlot(
    state: PlayerFeedbackState,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.isVisible) return
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = playerFeedbackSlotHeightDp(true).dp),
        color = when (state.phase) {
            PlayerFeedbackPhase.Unavailable,
            PlayerFeedbackPhase.Retry -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surface
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = playerFeedbackSlotHeightDp(true).dp)
                .padding(horizontal = 12.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = state.message ?: state.target?.destinationMessage.orEmpty()
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
            ) {
                val text = state.message ?: state.target?.destinationMessage.orEmpty()
                Text(
                    text = text,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.phase == PlayerFeedbackPhase.Unavailable ||
                        state.phase == PlayerFeedbackPhase.Retry
                    ) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
                if (state.phase == PlayerFeedbackPhase.Undoing) {
                    CircularProgressIndicator(Modifier.width(20.dp), strokeWidth = 2.dp)
                } else if (state.canUndo) {
                    TextButton(
                        onClick = onUndo,
                        enabled = state.canUndo,
                        modifier = Modifier.semantics { contentDescription = "Undo navigation" },
                    ) {
                        Text(state.actionLabel)
                    }
                }
            }
        }
    }
}

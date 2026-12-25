package app.storywire.model.source

import app.storywire.model.BookMath
import app.storywire.model.PlaybackProgress
import kotlin.math.abs

/** Provider-neutral server playback position for one remote book. */
data class RemoteBookProgress(
    val positionMs: Long,
    val durationMs: Long?,
    val isComplete: Boolean,
    val updatedAtMs: Long,
)

/** Last position both this device and the server agreed on. */
data class SyncBaseline(
    val positionMs: Long,
    val isComplete: Boolean,
    val syncedAtMs: Long,
)

/** Stored remote conflict snapshot paired with the local position at evaluation time. */
data class SyncConflict(
    val localPositionMs: Long,
    val localIsComplete: Boolean,
    val remotePositionMs: Long,
    val remoteIsComplete: Boolean,
    val remoteUpdatedAtMs: Long,
)

sealed interface ProgressSyncDecision {
    data object InSync : ProgressSyncDecision
    data object PushLocal : ProgressSyncDecision
    data class ApplyRemote(
        val positionMs: Long,
        val isComplete: Boolean,
        val remoteUpdatedAtMs: Long,
    ) : ProgressSyncDecision
    data class Conflict(val conflict: SyncConflict) : ProgressSyncDecision
    data class Unsupported(val reason: String) : ProgressSyncDecision
}

/** Device-owned sync bookkeeping for one catalog book, exposed without Room types. */
data class BookProgressSyncState(
    val bookId: String,
    val accountConnectionId: String,
    val baseline: SyncBaseline?,
    val pendingPush: Boolean,
    val pendingLocalUpdatedAtMs: Long?,
    val conflict: SyncConflict?,
    val lastError: String?,
) {
    val hasConflict: Boolean get() = conflict != null
}

/**
 * Pure, deterministic three-way merge policy between local progress, the server position, and the
 * last agreed baseline. It never guesses ambiguous part coordinates and never auto-jumps live
 * audio; callers still validate connection state before persisting any returned decision.
 */
object ProgressSyncPolicy {
    const val SYNC_POSITION_TOLERANCE_MS = 3_000L

    fun evaluate(
        local: PlaybackProgress?,
        remote: RemoteBookProgress,
        baseline: SyncBaseline?,
        totalDurationMs: Long,
        bookIsActivelyPlaying: Boolean = false,
    ): ProgressSyncDecision {
        val localPosition = local?.positionMs ?: 0L
        val localComplete = local?.isComplete ?: false
        val localHasStarted = local?.hasStarted ?: false

        if (remote.positionMs < 0L) {
            return ProgressSyncDecision.Unsupported("Remote position is negative")
        }
        if (totalDurationMs > 0L && remote.positionMs > totalDurationMs + SYNC_POSITION_TOLERANCE_MS) {
            return ProgressSyncDecision.Unsupported("Remote position is beyond the end of the book")
        }
        val normalizedRemotePosition = if (totalDurationMs > 0L) {
            remote.positionMs.coerceAtMost(totalDurationMs)
        } else {
            remote.positionMs
        }

        val remoteComplete = remote.isComplete && (
            totalDurationMs <= 0L ||
                totalDurationMs == BookMath.UNKNOWN_DURATION_MS ||
                remote.positionMs >= totalDurationMs - BookMath.COMPLETION_THRESHOLD_MS
            )

        if (matches(localPosition, localComplete, remote.positionMs, remoteComplete)) {
            return ProgressSyncDecision.InSync
        }

        fun conflict() = ProgressSyncDecision.Conflict(
            SyncConflict(
                localPositionMs = localPosition,
                localIsComplete = localComplete,
                remotePositionMs = normalizedRemotePosition,
                remoteIsComplete = remoteComplete,
                remoteUpdatedAtMs = remote.updatedAtMs,
            ),
        )

        fun applyRemoteOrUnsupported(): ProgressSyncDecision {
            if (totalDurationMs <= 0L || totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
                return ProgressSyncDecision.Unsupported("Book part durations are unknown")
            }
            return ProgressSyncDecision.ApplyRemote(
                positionMs = normalizedRemotePosition,
                isComplete = remoteComplete,
                remoteUpdatedAtMs = remote.updatedAtMs,
            )
        }

        val remoteUnstarted = remote.positionMs == 0L && !remoteComplete
        val localUnstarted = !localHasStarted && !localComplete

        if (baseline == null) {
            return when {
                localUnstarted && !remoteUnstarted -> applyRemoteOrUnsupported()
                remoteUnstarted && !localUnstarted -> ProgressSyncDecision.PushLocal
                !localUnstarted && !remoteUnstarted -> conflict()
                else -> ProgressSyncDecision.InSync
            }
        }

        val localChanged = !matches(
            localPosition,
            localComplete,
            baseline.positionMs,
            baseline.isComplete,
        )
        val remoteChanged = !matches(
            remote.positionMs,
            remoteComplete,
            baseline.positionMs,
            baseline.isComplete,
        )
        return when {
            !localChanged && !remoteChanged -> ProgressSyncDecision.InSync
            localChanged && !remoteChanged -> ProgressSyncDecision.PushLocal
            !localChanged && remoteChanged -> if (bookIsActivelyPlaying) {
                conflict()
            } else {
                applyRemoteOrUnsupported()
            }
            else -> conflict()
        }
    }

    /** Validates and clamps a remote position for safe mapping onto known part durations. */
    fun safeRemotePositionMs(positionMs: Long, totalDurationMs: Long): Long? {
        if (positionMs < 0L) return null
        if (totalDurationMs <= 0L || totalDurationMs == BookMath.UNKNOWN_DURATION_MS) return null
        if (positionMs > totalDurationMs + SYNC_POSITION_TOLERANCE_MS) return null
        return positionMs.coerceAtMost(totalDurationMs)
    }

    private fun matches(
        firstPositionMs: Long,
        firstComplete: Boolean,
        secondPositionMs: Long,
        secondComplete: Boolean,
    ): Boolean = firstComplete == secondComplete &&
        abs(firstPositionMs - secondPositionMs) <= SYNC_POSITION_TOLERANCE_MS
}

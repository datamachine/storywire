package app.storywire.model.source

import app.storywire.model.BookMath
import app.storywire.model.PlaybackProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressSyncPolicyTest {
    @Test
    fun `a finished book four seconds from the end stays finished after a round trip`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(96_000L, isComplete = true),
            remote = remote(96_000L, isComplete = true),
            baseline = SyncBaseline(96_000L, isComplete = true, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )
        assertEquals(ProgressSyncDecision.InSync, decision)
    }

    @Test
    fun `positions within the deadband and matching completion count as in sync`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(10_000L, isComplete = false),
            remote = remote(12_500L, isComplete = false),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(ProgressSyncDecision.InSync, decision)
    }

    @Test
    fun `same position with a different completion flag is a remote completion change`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(99_000L, isComplete = false),
            remote = remote(99_000L, isComplete = true, updatedAtMs = 4L),
            baseline = SyncBaseline(99_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(99_000L, isComplete = true, remoteUpdatedAtMs = 4L),
            decision,
        )
    }

    @Test
    fun `stale remote completion flag at mid book preserves the listening position`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = null,
            remote = remote(50_000L, isComplete = true, updatedAtMs = 4L),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(50_000L, isComplete = false, remoteUpdatedAtMs = 4L),
            decision,
        )
    }

    @Test
    fun `first sync applies remote progress when local is unstarted`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = null,
            remote = remote(42_000L, isComplete = false, updatedAtMs = 99L),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(42_000L, isComplete = false, remoteUpdatedAtMs = 99L),
            decision,
        )
    }

    @Test
    fun `first sync applies a finished remote position onto an unstarted local book`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(0L, isComplete = false),
            remote = remote(100_000L, isComplete = true, updatedAtMs = 7L),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(100_000L, isComplete = true, remoteUpdatedAtMs = 7L),
            decision,
        )
    }

    @Test
    fun `first sync pushes local progress when the server has no progress`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(25_000L, isComplete = false),
            remote = remote(0L, isComplete = false),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(ProgressSyncDecision.PushLocal, decision)
    }

    @Test
    fun `first sync records a conflict when both sides have progress`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(25_000L, isComplete = false),
            remote = remote(75_000L, isComplete = false, updatedAtMs = 123L),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.Conflict(
                SyncConflict(
                    localPositionMs = 25_000L,
                    localIsComplete = false,
                    remotePositionMs = 75_000L,
                    remoteIsComplete = false,
                    remoteUpdatedAtMs = 123L,
                ),
            ),
            decision,
        )
    }

    @Test
    fun `baseline sync pushes when only local progress changed`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(30_000L, isComplete = false),
            remote = remote(10_000L, isComplete = false),
            baseline = SyncBaseline(10_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )

        assertEquals(ProgressSyncDecision.PushLocal, decision)
    }

    @Test
    fun `baseline sync applies remote progress when only remote changed and playback is paused`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(10_000L, isComplete = false),
            remote = remote(40_000L, isComplete = false, updatedAtMs = 55L),
            baseline = SyncBaseline(10_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
            bookIsActivelyPlaying = false,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(40_000L, isComplete = false, remoteUpdatedAtMs = 55L),
            decision,
        )
    }

    @Test
    fun `actively playing audio is never jumped to a changed remote position`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(10_000L, isComplete = false),
            remote = remote(40_000L, isComplete = false, updatedAtMs = 55L),
            baseline = SyncBaseline(10_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
            bookIsActivelyPlaying = true,
        )

        assertEquals(
            ProgressSyncDecision.Conflict(
                SyncConflict(
                    localPositionMs = 10_000L,
                    localIsComplete = false,
                    remotePositionMs = 40_000L,
                    remoteIsComplete = false,
                    remoteUpdatedAtMs = 55L,
                ),
            ),
            decision,
        )
    }

    @Test
    fun `baseline sync records a conflict when both sides changed`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(30_000L, isComplete = false),
            remote = remote(70_000L, isComplete = false, updatedAtMs = 77L),
            baseline = SyncBaseline(10_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.Conflict(
                SyncConflict(
                    localPositionMs = 30_000L,
                    localIsComplete = false,
                    remotePositionMs = 70_000L,
                    remoteIsComplete = false,
                    remoteUpdatedAtMs = 77L,
                ),
            ),
            decision,
        )
    }

    @Test
    fun `baseline sync stays in sync when neither side changed`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(10_500L, isComplete = false),
            remote = remote(11_000L, isComplete = false),
            baseline = SyncBaseline(10_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )

        assertEquals(ProgressSyncDecision.InSync, decision)
    }

    @Test
    fun `completion transitions push from local and apply from remote`() {
        val remoteFinished = ProgressSyncPolicy.evaluate(
            local = local(95_000L, isComplete = false),
            remote = remote(100_000L, isComplete = true, updatedAtMs = 9L),
            baseline = SyncBaseline(95_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )
        assertEquals(
            ProgressSyncDecision.ApplyRemote(100_000L, isComplete = true, remoteUpdatedAtMs = 9L),
            remoteFinished,
        )

        val localFinished = ProgressSyncPolicy.evaluate(
            local = local(100_000L, isComplete = true),
            remote = remote(95_000L, isComplete = false),
            baseline = SyncBaseline(95_000L, isComplete = false, syncedAtMs = 1L),
            totalDurationMs = 100_000L,
        )
        assertEquals(ProgressSyncDecision.PushLocal, localFinished)
    }

    @Test
    fun `unknown part durations make applying remote progress unsupported`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(0L, isComplete = false),
            remote = remote(40_000L, isComplete = false),
            baseline = null,
            totalDurationMs = BookMath.UNKNOWN_DURATION_MS,
        )

        assertTrue(decision is ProgressSyncDecision.Unsupported)
    }

    @Test
    fun `negative and far out of range remote positions are unsupported`() {
        val negative = ProgressSyncPolicy.evaluate(
            local = local(0L, isComplete = false),
            remote = remote(-1L, isComplete = false),
            baseline = null,
            totalDurationMs = 100_000L,
        )
        assertTrue(negative is ProgressSyncDecision.Unsupported)

        val beyond = ProgressSyncPolicy.evaluate(
            local = local(0L, isComplete = false),
            remote = remote(100_000L + ProgressSyncPolicy.SYNC_POSITION_TOLERANCE_MS + 1L, isComplete = false),
            baseline = null,
            totalDurationMs = 100_000L,
        )
        assertTrue(beyond is ProgressSyncDecision.Unsupported)
    }

    @Test
    fun `remote position slightly beyond the known end clamps to the book duration`() {
        val decision = ProgressSyncPolicy.evaluate(
            local = local(0L, isComplete = false),
            remote = remote(100_500L, isComplete = true, updatedAtMs = 3L),
            baseline = null,
            totalDurationMs = 100_000L,
        )

        assertEquals(
            ProgressSyncDecision.ApplyRemote(100_000L, isComplete = true, remoteUpdatedAtMs = 3L),
            decision,
        )
    }

    private fun local(positionMs: Long, isComplete: Boolean) = PlaybackProgress(
        bookId = "book",
        positionMs = positionMs,
        durationMs = 100_000L,
        isComplete = isComplete,
        updatedAtMs = 1L,
    )

    private fun remote(
        positionMs: Long,
        isComplete: Boolean,
        updatedAtMs: Long = 1L,
    ) = RemoteBookProgress(
        positionMs = positionMs,
        durationMs = 100_000L,
        isComplete = isComplete,
        updatedAtMs = updatedAtMs,
    )
}

package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerFeedbackTest {
    @Test
    fun sleepRecoveryOffersUndo() {
        val feedback = PlayerNavigationFeedback("book", "sleep_recovery", "Moved to 1:00", "event")
        val state = reducePlayerFeedback(PlayerFeedbackState(), feedback, nowElapsedMs = 100L)
        assertTrue(state.canUndo)
    }

    @Test
    fun feedbackSlotDoesNotReserveSpaceWhenHidden() {
        assertEquals(0, playerFeedbackSlotHeightDp(false))
        assertEquals(64, playerFeedbackSlotHeightDp(true))
    }

    @Test
    fun feedbackHostUsesOneSlotForEitherMessage() {
        assertEquals(0, playerFeedbackHostSlotHeightDp(false, false))
        assertEquals(64, playerFeedbackHostSlotHeightDp(true, false))
        assertEquals(64, playerFeedbackHostSlotHeightDp(false, true))
        assertEquals(64, playerFeedbackHostSlotHeightDp(true, true))
    }

    @Test
    fun messageIsInertAndOnlyUndoIsActionable() {
        val state = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved to 1:20", "event-1"),
            nowElapsedMs = 100L,
        )

        assertFalse(state.messageIsActionable)
        assertTrue(state.canUndo)
        assertEquals("Undo", state.actionLabel)
    }

    @Test
    fun accessibilityTimeoutExtendsBaseWithoutShorteningIt() {
        assertEquals(8_000L, playerFeedbackTimeoutMs(8_000L, null))
        assertEquals(12_000L, playerFeedbackTimeoutMs(8_000L, 12_000L))
        assertEquals(8_000L, playerFeedbackTimeoutMs(8_000L, 2_000L))
    }

    @Test
    fun repeatedSkipsShareGroupAndRefreshDeadline() {
        val first = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved to 1:00", "event-1"),
            nowElapsedMs = 0L,
        )
        val second = reducePlayerFeedback(
            first,
            PlayerNavigationFeedback("book", "skip", "Moved to 1:30", "event-2"),
            nowElapsedMs = 7_000L,
        )

        assertEquals(first.target?.groupId, second.target?.groupId)
        assertNotEquals(first.target?.destinationMessage, second.target?.destinationMessage)
        assertEquals(15_000L, second.expiresAtElapsedMs)
    }

    @Test
    fun differentCauseOrBookReplacesGroup() {
        val first = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )
        val changedCause = reducePlayerFeedback(
            first,
            PlayerNavigationFeedback("book", "chapter", "Chapter 2", "event-2"), 1L,
        )
        val changedBook = reducePlayerFeedback(
            changedCause,
            PlayerNavigationFeedback("other", "skip", "Moved", "event-3"), 2L,
        )

        assertNotEquals(first.target?.groupId, changedCause.target?.groupId)
        assertNotEquals(changedCause.target?.groupId, changedBook.target?.groupId)
    }

    @Test
    fun bookmarkDoesNotDisplaceActiveNavigationFeedback() {
        val active = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )
        val bookmark = reducePlayerFeedback(
            active,
            PlayerNavigationFeedback("book", "bookmark", "Bookmark", "event-2"), 1L,
        )

        assertEquals(active, bookmark)
    }

    @Test
    fun nonNavigationCauseDoesNotCreateTransientUndoTarget() {
        val state = reducePlayerFeedback(
            PlayerFeedbackState(),
            PlayerNavigationFeedback("book", "details", "Opened", "event-1"),
            nowElapsedMs = 0L,
        )

        assertEquals(PlayerFeedbackPhase.Hidden, state.phase)
        assertFalse(state.isVisible)
    }

    @Test
    fun contextRewindCreatesUndoableFeedback() {
        val state = reducePlayerFeedback(
            PlayerFeedbackState(),
            PlayerNavigationFeedback("book", "context_rewind", "Rewound 30 seconds to recover context", "event-1"),
            nowElapsedMs = 0L,
        )

        assertTrue(state.isVisible)
        assertTrue(state.canUndo)
        assertEquals("Rewound 30 seconds to recover context", state.target?.destinationMessage)
    }

    @Test
    fun duplicateUndoIsDisabledUntilResultArrives() {
        val available = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )
        val pending = beginPlayerFeedbackUndo(available)

        assertTrue(pending.canUndo.not())
        assertEquals(PlayerFeedbackPhase.Undoing, pending.phase)
        assertEquals(pending, beginPlayerFeedbackUndo(pending))
    }

    @Test
    fun navigationDuringPendingUndoReplacesDisplayedTargetButKeepsUndoPending() {
        val pending = beginPlayerFeedbackUndo(
            PlayerFeedbackState.forNavigation(
                PlayerNavigationFeedback("book", "skip", "Moved to 1:00", "event-1"), 0L,
            ),
        )

        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("book", "chapter", "Chapter 2", "event-2"),
            nowElapsedMs = 100L,
        )

        assertEquals("event-2", newer.target?.eventId)
        assertEquals(PlayerFeedbackPhase.Available, newer.phase)
        assertFalse(newer.canUndo)
        assertEquals("event-1", newer.pendingUndoTarget?.eventId)
    }

    @Test
    fun oldUndoSuccessDoesNotClearNewerTarget() {
        val first = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved to 1:00", "event-1"), 0L,
        )
        val pending = beginPlayerFeedbackUndo(first)
        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("book", "chapter", "Chapter 2", "event-2"),
            nowElapsedMs = 100L,
        )

        val finished = finishPlayerFeedbackUndo(newer, PlayerFeedbackUndoOutcome.Success)

        assertEquals("event-2", finished.target?.eventId)
        assertEquals(PlayerFeedbackPhase.Available, finished.phase)
        assertTrue(finished.canUndo)
    }

    @Test
    fun oldUndoFailureDoesNotReplaceNewerTarget() {
        val first = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved to 1:00", "event-1"), 0L,
        )
        val pending = beginPlayerFeedbackUndo(first)
        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("book", "chapter", "Chapter 2", "event-2"),
            nowElapsedMs = 100L,
        )

        val finished = finishPlayerFeedbackUndo(newer, PlayerFeedbackUndoOutcome.Error("Old error"))

        assertEquals("event-2", finished.target?.eventId)
        assertEquals(PlayerFeedbackPhase.Available, finished.phase)
        assertEquals(null, finished.message)
        assertTrue(finished.canUndo)
    }

    @Test
    fun sameBookPendingUndoStartsASeparateTargetForNewEvent() {
        val pending = beginPlayerFeedbackUndo(
            PlayerFeedbackState.forNavigation(
                PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
            ),
        )

        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("book", "skip", "Moved again", "event-2"),
            nowElapsedMs = 100L,
        )

        assertEquals("event-2", newer.target?.eventId)
        assertNotEquals("event-1", newer.target?.groupId)
    }

    @Test
    fun differentBookPendingUndoReplacesTargetAndEnablesOnlyAfterCompletion() {
        val pending = beginPlayerFeedbackUndo(
            PlayerFeedbackState.forNavigation(
                PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
            ),
        )

        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("other", "skip", "Moved elsewhere", "event-2"),
            nowElapsedMs = 100L,
        )

        assertEquals("other", newer.target?.bookId)
        assertFalse(newer.canUndo)
        assertTrue(finishPlayerFeedbackUndo(newer, PlayerFeedbackUndoOutcome.Unavailable).canUndo)
    }

    @Test
    fun expiredSupersedingTargetClearsDisplayWithoutLeavingStaleRetry() {
        val pending = beginPlayerFeedbackUndo(
            PlayerFeedbackState.forNavigation(
                PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
            ),
        )
        val newer = reducePlayerFeedback(
            pending,
            PlayerNavigationFeedback("book", "chapter", "Chapter 2", "event-2"),
            nowElapsedMs = 100L,
            timeoutMs = 1_000L,
        )

        val expired = expirePlayerFeedback(newer, 1_100L)

        assertEquals(PlayerFeedbackPhase.Hidden, expired.phase)
        assertEquals(null, expired.target)
        assertFalse(expired.canUndo)
        assertEquals(PlayerFeedbackPhase.Hidden, finishPlayerFeedbackUndo(expired, PlayerFeedbackUndoOutcome.Error("Old error")).phase)
    }

    @Test
    fun undoSuccessRemovesBarButErrorKeepsRetryTarget() {
        val available = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )
        val pending = beginPlayerFeedbackUndo(available)
        val success = finishPlayerFeedbackUndo(pending, PlayerFeedbackUndoOutcome.Success)
        val error = finishPlayerFeedbackUndo(pending, PlayerFeedbackUndoOutcome.Error("Try again"))

        assertEquals(PlayerFeedbackPhase.Hidden, success.phase)
        assertTrue(success.target == null)
        assertEquals(PlayerFeedbackPhase.Retry, error.phase)
        assertTrue(error.canUndo)
        assertEquals("Try again", error.message)
    }

    @Test
    fun unavailableRecoveryIsNotPresentedAsSuccess() {
        val available = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )
        val unavailable = finishPlayerFeedbackUndo(
            beginPlayerFeedbackUndo(available),
            PlayerFeedbackUndoOutcome.Unavailable,
        )

        assertEquals(PlayerFeedbackPhase.Unavailable, unavailable.phase)
        assertEquals("Undo is no longer available", unavailable.message)
        assertFalse(unavailable.successMessageShown)
    }

    @Test
    fun expiredFeedbackRemovesTransientTarget() {
        val state = PlayerFeedbackState.forNavigation(
            PlayerNavigationFeedback("book", "skip", "Moved", "event-1"), 0L,
        )

        assertEquals(PlayerFeedbackPhase.Hidden, expirePlayerFeedback(state, 8_000L).phase)
        assertEquals(state, expirePlayerFeedback(state, 7_999L))
    }
}

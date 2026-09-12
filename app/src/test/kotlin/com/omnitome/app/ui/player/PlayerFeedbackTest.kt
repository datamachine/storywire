package com.omnitome.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerFeedbackTest {
    @Test
    fun feedbackSlotHeightIsReservedWhetherVisibleOrEmpty() {
        assertEquals(playerFeedbackSlotHeightDp(false), playerFeedbackSlotHeightDp(true))
        assertEquals(64, playerFeedbackSlotHeightDp(false))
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

package com.omnitome.app.ui.player

/** The small, transient navigation notice shown above the transport controls. */
data class PlayerNavigationFeedback(
    val bookId: String,
    val cause: String,
    val destinationMessage: String,
    val eventId: String,
)

enum class PlayerFeedbackPhase {
    Hidden,
    Available,
    Undoing,
    Retry,
    Unavailable,
}

data class PlayerFeedbackTarget(
    val bookId: String,
    val cause: String,
    val destinationMessage: String,
    val groupId: String,
    val eventId: String,
)

data class PlayerFeedbackState(
    val target: PlayerFeedbackTarget? = null,
    val phase: PlayerFeedbackPhase = PlayerFeedbackPhase.Hidden,
    val expiresAtElapsedMs: Long? = null,
    val message: String? = null,
) {
    val isVisible: Boolean get() = phase != PlayerFeedbackPhase.Hidden
    val canUndo: Boolean get() = target != null && phase != PlayerFeedbackPhase.Undoing &&
        phase != PlayerFeedbackPhase.Unavailable
    val messageIsActionable: Boolean get() = false
    val actionLabel: String get() = "Undo"
    val successMessageShown: Boolean get() = false

    companion object {
        fun forNavigation(
            feedback: PlayerNavigationFeedback,
            nowElapsedMs: Long,
            timeoutMs: Long = PLAYER_FEEDBACK_TIMEOUT_MS,
        ): PlayerFeedbackState {
            return PlayerFeedbackState(
                target = PlayerFeedbackTarget(
                    bookId = feedback.bookId,
                    cause = feedback.cause,
                    destinationMessage = feedback.destinationMessage,
                    groupId = feedback.eventId,
                    eventId = feedback.eventId,
                ),
                phase = PlayerFeedbackPhase.Available,
                expiresAtElapsedMs = nowElapsedMs + timeoutMs.coerceAtLeast(1L),
            )
        }
    }
}

sealed interface PlayerFeedbackUndoOutcome {
    data object Success : PlayerFeedbackUndoOutcome
    data object Unavailable : PlayerFeedbackUndoOutcome
    data class Error(val reason: String) : PlayerFeedbackUndoOutcome
}

const val PLAYER_FEEDBACK_TIMEOUT_MS: Long = 8_000L
const val PLAYER_FEEDBACK_SLOT_HEIGHT_DP: Int = 64

fun playerFeedbackSlotHeightDp(hasMessage: Boolean): Int = PLAYER_FEEDBACK_SLOT_HEIGHT_DP

fun playerFeedbackTimeoutMs(
    baseTimeoutMs: Long = PLAYER_FEEDBACK_TIMEOUT_MS,
    recommendedTimeoutMs: Long? = null,
): Long = maxOf(baseTimeoutMs, recommendedTimeoutMs ?: 0L)

fun reducePlayerFeedback(
    current: PlayerFeedbackState,
    feedback: PlayerNavigationFeedback,
    nowElapsedMs: Long,
    timeoutMs: Long = PLAYER_FEEDBACK_TIMEOUT_MS,
): PlayerFeedbackState {
    if (current.phase == PlayerFeedbackPhase.Undoing) return current
    val currentAtNow = expirePlayerFeedback(current, nowElapsedMs)
    if (!isEligiblePlayerFeedbackCause(feedback.cause)) return currentAtNow
    val active = currentAtNow.target
    // A bookmark jump is useful feedback when no navigation notice is active, but bookmark save
    // confirmation/editing owns its own slot and must not evict an active navigation Undo.
    if (feedback.cause == "bookmark" && active != null && currentAtNow.isVisible) return currentAtNow
    val sameGroup = active != null && currentAtNow.expiresAtElapsedMs?.let { nowElapsedMs < it } == true &&
        active.bookId == feedback.bookId && active.cause == feedback.cause
    val target = PlayerFeedbackTarget(
        bookId = feedback.bookId,
        cause = feedback.cause,
        destinationMessage = feedback.destinationMessage,
        groupId = if (sameGroup) requireNotNull(active).groupId else feedback.eventId,
        eventId = feedback.eventId,
    )
    return currentAtNow.copy(
        target = target,
        phase = PlayerFeedbackPhase.Available,
        expiresAtElapsedMs = nowElapsedMs + timeoutMs.coerceAtLeast(1L),
        message = null,
    )
}

fun beginPlayerFeedbackUndo(state: PlayerFeedbackState): PlayerFeedbackState =
    if (state.canUndo) state.copy(phase = PlayerFeedbackPhase.Undoing) else state

fun finishPlayerFeedbackUndo(
    state: PlayerFeedbackState,
    outcome: PlayerFeedbackUndoOutcome,
): PlayerFeedbackState = when (outcome) {
    PlayerFeedbackUndoOutcome.Success -> PlayerFeedbackState()
    PlayerFeedbackUndoOutcome.Unavailable -> state.copy(
        phase = PlayerFeedbackPhase.Unavailable,
        message = "Undo is no longer available",
    )
    is PlayerFeedbackUndoOutcome.Error -> state.copy(
        phase = PlayerFeedbackPhase.Retry,
        message = outcome.reason.ifBlank { "Could not undo navigation" },
    )
}

fun expirePlayerFeedback(state: PlayerFeedbackState, nowElapsedMs: Long): PlayerFeedbackState =
    if (state.expiresAtElapsedMs != null && nowElapsedMs >= state.expiresAtElapsedMs) {
        PlayerFeedbackState()
    } else {
        state
    }

private fun isEligiblePlayerFeedbackCause(cause: String): Boolean =
    cause == "scrub" || cause == "skip" || cause == "chapter" || cause == "part" ||
        cause == "bookmark" || cause.startsWith("external_")

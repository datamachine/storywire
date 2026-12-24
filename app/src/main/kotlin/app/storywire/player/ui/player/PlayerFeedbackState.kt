package app.storywire.player.ui.player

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
    /** The target captured by the currently in-flight service Undo, if any. */
    val pendingUndoTarget: PlayerFeedbackTarget? = null,
) {
    val isVisible: Boolean get() = phase != PlayerFeedbackPhase.Hidden
    val canUndo: Boolean get() = target != null && pendingUndoTarget == null &&
        phase != PlayerFeedbackPhase.Undoing &&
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

fun playerFeedbackSlotHeightDp(hasMessage: Boolean): Int =
    if (hasMessage) PLAYER_FEEDBACK_SLOT_HEIGHT_DP else 0

/** One shared slot is used for player navigation and bookmark feedback. */
fun playerFeedbackHostSlotHeightDp(hasPlayerMessage: Boolean, hasBookmarkMessage: Boolean): Int =
    if (hasPlayerMessage || hasBookmarkMessage) PLAYER_FEEDBACK_SLOT_HEIGHT_DP else 0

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
    // Keep the latest navigation visible while an older Undo request is in flight. The request's
    // captured target stays separately attached to the state so its eventual result cannot clear
    // or overwrite this newer target.
    if (current.pendingUndoTarget != null) {
        if (!isEligiblePlayerFeedbackCause(feedback.cause)) return current
        if (feedback.cause == "bookmark" && current.target != null && current.isVisible) return current
        val target = PlayerFeedbackTarget(
            bookId = feedback.bookId,
            cause = feedback.cause,
            destinationMessage = feedback.destinationMessage,
            groupId = feedback.eventId,
            eventId = feedback.eventId,
        )
        return current.copy(
            target = target,
            phase = PlayerFeedbackPhase.Available,
            expiresAtElapsedMs = nowElapsedMs + timeoutMs.coerceAtLeast(1L),
            message = null,
        )
    }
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
    if (state.canUndo) {
        state.copy(phase = PlayerFeedbackPhase.Undoing, pendingUndoTarget = state.target)
    } else {
        state
    }

fun finishPlayerFeedbackUndo(
    state: PlayerFeedbackState,
    outcome: PlayerFeedbackUndoOutcome,
): PlayerFeedbackState {
    val pending = state.pendingUndoTarget ?: return state
    val currentTarget = state.target
    val requestStillTargetsVisibleBar = currentTarget == pending

    // A navigation arrived after this request started. Its result belongs to the old target and
    // must only release the pending gate; the newer target and its deadline/message remain intact.
    if (!requestStillTargetsVisibleBar) {
        return state.copy(pendingUndoTarget = null)
    }

    return when (outcome) {
        PlayerFeedbackUndoOutcome.Success -> PlayerFeedbackState()
        PlayerFeedbackUndoOutcome.Unavailable -> state.copy(
            phase = PlayerFeedbackPhase.Unavailable,
            message = "Undo is no longer available",
            pendingUndoTarget = null,
        )
        is PlayerFeedbackUndoOutcome.Error -> state.copy(
            phase = PlayerFeedbackPhase.Retry,
            message = outcome.reason.ifBlank { "Could not undo navigation" },
            pendingUndoTarget = null,
        )
    }
}

fun expirePlayerFeedback(state: PlayerFeedbackState, nowElapsedMs: Long): PlayerFeedbackState =
    if (state.expiresAtElapsedMs != null && nowElapsedMs >= state.expiresAtElapsedMs) {
        // Keep the in-flight identity until its completion arrives, even though the newer visible
        // target has expired. This prevents a late old failure from creating a stale retry bar.
        if (state.pendingUndoTarget != null) {
            state.copy(
                target = null,
                phase = PlayerFeedbackPhase.Hidden,
                expiresAtElapsedMs = null,
                message = null,
            )
        } else {
            PlayerFeedbackState()
        }
    } else {
        state
    }

private fun isEligiblePlayerFeedbackCause(cause: String): Boolean =
    cause == "scrub" || cause == "skip" || cause == "chapter" || cause == "part" ||
        cause == "sleep_recovery" || cause == "bookmark" || cause == "context_rewind" || cause.startsWith("external_")

# Task 6C1 report: Keep Undo feedback synchronized during pending recovery

## Status

Implemented and verified. The focused change is committed as `fix: synchronize pending player undo feedback`.

## Scope

- Updated only `PlayerFeedbackState.kt` and `PlayerFeedbackTest.kt`.
- No playback service, persistence, controller, or player UI layout changes.

## Behavior

- `PlayerFeedbackState` now retains the exact target captured when Undo starts in
  `pendingUndoTarget`.
- A navigation arriving while recovery is pending replaces the displayed target and deadline,
  while `canUndo` remains false until the old request completes.
- Completion compares the visible target with the captured pending target. A stale success,
  unavailable result, or error only releases the pending gate and cannot clear, overwrite, or
  turn the newer target into an old retry message.
- Matching completion preserves the existing behavior: success clears the bar, unavailable shows
  the unavailable message, and an error retains a retry target.
- Expiry clears the visible target while retaining only the in-flight identity long enough to
  reject a late stale failure; the eventual completion clears that identity without reviving the
  expired bar.
- Existing skip grouping, bookmark priority, fixed slot height, accessibility timeout, and
  duplicate-tap behavior remain intact.

## Tests

Added deterministic reducer coverage for:

- navigation during pending Undo;
- stale success not clearing a newer target;
- stale failure not replacing a newer target;
- same-book/different-event supersession;
- different-book supersession and delayed re-enabling;
- duplicate Undo suppression;
- expiry after supersession, including no stale retry revival.

Verification:

- `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlayerFeedbackTest --console=plain` — passed.
- `./gradlew :app:testDebugUnitTest --console=plain` — passed.
- `git diff --check` — passed.
- TDD red run initially failed at test compilation because the new `pendingUndoTarget` state
  contract was not yet implemented; the green runs passed after the reducer change.

## Concerns

The existing `PlayerScreen` completion callback has no request token argument, so this reducer
uses the state-captured target identity to reject completions for superseded targets. It assumes a
single service completion per dispatched Undo, as provided by the current controller API; a future
multi-request bridge should pass an explicit operation ID into the completion reducer.

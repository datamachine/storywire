# Task 6C implementation report

## Status

Implemented and verified the focused player Undo feedback surface. The change is committed as
`feat: add player undo feedback`.

## Delivered

- Added `PlayerFeedbackState` and pure reducer helpers for:
  - fixed 64dp feedback-slot reservation;
  - eligible navigation filtering;
  - destination text and explicit Undo state;
  - monotonic expiry at the eight-second baseline;
  - repeated-skip grouping with timeout refresh;
  - replacement on a different cause or book;
  - duplicate Undo suppression while recovery is pending;
  - success removal and retry/unavailable rendering without false success;
  - bookmark navigation priority over an already-active navigation target.
- Added `PlayerFeedbackSlot`, which keeps the message surface inert and exposes only a labeled
  `Undo` `TextButton`. Pending recovery shows progress; the surrounding row announces changes via
  polite live-region semantics. The slot remains physically separate from bookmark feedback and
  transport controls.
- Added Android accessibility-timeout integration via
  `AccessibilityManager.getRecommendedTimeoutMillis`, with the pure timeout helper retaining the
  eight-second minimum on older platforms or when the manager is unavailable.
- Added a minimal `PlaybackController.navigationEvents` shared flow. Successful eligible seeks,
  bookmark restores, and eligible cross-book loads publish destination snapshots; failed commands
  publish nothing. The existing service Undo command and recovery semantics are unchanged.
- Added insets-safe player scrolling: Scaffold-applied insets are consumed before remaining IME and
  navigation-bar padding is applied, keeping bottom controls above Android system navigation
  buttons without duplicate padding.

## Tests and verification

- TDD red run: the new feedback test initially failed to compile because the feedback production
  types did not exist.
- `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlayerFeedbackTest --console=plain` — PASS.
- `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin --console=plain` — PASS.
- `git diff --check` — PASS.

## Concerns / follow-up

- No device Compose/instrumentation run was available in this focused unit-test pass; real system
  bar and accessibility-service behavior remains a device gate.
- The controller event surface reports app/service-completed eligible navigations. Media3 external
  navigation is now bridged as a service `NAVIGATION_COMPLETED` custom event. The bridge carries
  book/destination/event identity and the pre-navigation playing state, and is emitted only for
  completed `external_*` requests, so app-originated events are not duplicated.

## External-navigation bridge follow-up

- `RecordingNavigationDispatcher` invokes the bridge only after a completed external seek has been
  persisted and dispatched; notification/headset/other Media3 external requests therefore reach the
  app controller even though they do not originate in its custom-command response path.
- `PlaybackService` broadcasts the typed event through the existing MediaSession to connected app
  controllers. `PlaybackController` installs a `MediaController.Listener` at build time and feeds
  the event into `navigationEvents`, preserving destination identity and `wasPlaying`.
- Added deterministic playback tests for one-event external completion, duplicate suppression, and
  controller-listener delivery.

### Review correction

- The bridge payload now derives part index, offset, and whole-book destination from the same
  `actual` coordinate selected for completion persistence, rather than the earlier Media3 callback
  snapshot. A regression test covers a callback at 2,000ms followed by a persisted/latest position
  at 2,300ms and asserts that 2,300ms is delivered.
- Added an injectable controller-listener bridge test asserting one external delivery with book ID,
  event ID, persisted destination, and pre-navigation playing state.

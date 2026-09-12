# Task 7B report: history and retained-record screens

## Status

Implemented the Compose history and retained-record UI/navigation scope. Changes remain limited to the app UI, navigation wiring, one UI eligibility helper, and focused unit tests. Persistence, playback state-machine, and record repository code were not changed.

## Delivered

- Added `HistoryScreen` for catalog-linked and retained personal records.
  - Session rows are newest-first through the existing ordinal-paged `HistoryViewModel`.
  - Rows show date/time, listening/navigation-only/interrupted labels, and start/last position context once events are expanded.
  - Explicit expand/collapse controls use stable session IDs; event pages remain 50 items and checkpoint details have independent stable-ID expansion.
  - Origin and completed destination controls are explicit actions. Pending, failed, interrupted, or missing destinations are visibly disabled and never offered as completed restore targets.
  - Restore and bookmark actions use the existing approved ViewModel seams. Restore success reports paused playback; failures surface actionable text. Bookmarking does not invoke playback.
  - Clear history is confirmed with copy that explicitly preserves bookmarks and current resume position.
  - Loading, empty, error/retry, retained/unavailable messaging, and bottom-inset-safe Scaffold handling are included.
- Added `RestorePositionSheet` with explicit restore/save-bookmark/cancel actions, minimum-sized Material controls, accessibility descriptions, and durable action feedback.
- Added `RetainedRecordsScreen` reachable from Settings. Missing catalog rows do not spin indefinitely; retained records remain inspectable with playback/restore-disabled explanation and links to history/bookmarks.
- Added book-details History action and navigation routes for catalog and retained records.
- Added focused tests for destination eligibility and independent checkpoint expansion; existing Task 7A/history tests continue to cover stable paging, restore validation, clear routing, bookmark-without-move, and retained messaging.

## Verification

- `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.records.HistoryViewModelTest.destinationRestoreIsEnabledOnlyForCompletedActualPosition --console=plain` — passed.
- `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.records.HistoryViewModelTest.checkpointExpansionIsTrackedByStableEventId --console=plain` — passed.
- `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin --console=plain` — passed.
- `git diff --check` — passed before commit.

## Concerns / follow-up

- No Compose instrumentation dependency exists in this project, so UI behavior is covered through pure workflow tests and compilation rather than device Compose tests.
- Export/import is intentionally not included, per Task 7B scope.
- Date/time text uses the device locale via `DateFormat`; no new localization resources were introduced in this task.

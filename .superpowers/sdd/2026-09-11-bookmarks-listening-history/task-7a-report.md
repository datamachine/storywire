# Task 7A report: history browsing and recovery workflow state

## Status

Implemented the focused history workflow and pure interaction rules. No Compose screens,
service code, repository implementation, or persistence schema was changed.

## Changes

- Added `HistoryViewModel` with bounded 50-item session and event paging. Session requests use
  the repository's `before` cursor, which is the persisted local session ordinal; event requests
  use the persisted sequence cursor.
- Added stable session, event, and seek-endpoint IDs, plus expanded-session and checkpoint sets.
  Refresh keeps expansion IDs, while clear drops transient rows and cursors.
- Added session summaries exposing start/last known coordinates, event kinds, interrupted and
  navigation-only labels, and an explicit `impliesListening` flag so navigation-only history does
  not imply listening activity.
- Added endpoint selection that supports seek origin and completed destination without presenting
  failed/unresolved requested coordinates as completed jumps.
- Added validated restore and bookmark workflows. Restore delegates to the playback seam and
  reports failures without claiming success; bookmark writes the selected coordinate through an
  injected writer and never calls playback.
- Added service-vs-repository clear routing based on whether the record is loaded. Refresh/clear
  generation tokens discard late page responses, preventing stale data from repopulating history.
- Added unavailable/retained state flags. Unavailable media remains inspectable/bookmarkable, while
  restore returns an actionable unavailable result and never approximates a coordinate.
- Added `HistoryPlaybackController` and `HistoryBookmarkWriter` seams for deterministic tests.

## Tests

`HistoryViewModelTest` covers:

1. Session ordinal cursor and 50-item paging.
2. Sequence cursor and 50-item event paging.
3. Stable expansion across refresh.
4. Interrupted/navigation-only labels and listening semantics.
5. Origin/destination seek selection.
6. Restore validation, success, and controller failure.
7. Bookmark-without-move behavior.
8. Loaded-service clear, unloaded-repository clear, and stale-page generation race.
9. Retained/unavailable restore handling.

Verification:

- `./gradlew :app:testDebugUnitTest --console=plain` — passed (12 focused history tests plus
  the existing app unit-test suite).
- `git diff --check` — passed.

## Concerns

- AndroidX `ViewModel.clear()` is final, so a class inheriting AndroidX ViewModel cannot expose the
  requested suspending `clear()` method. This workflow class therefore owns a cancellable scope
  and exposes the exact suspending API plus `close()`; a later Compose integration should retain
  the scope or provide an adapter lifecycle owner.
- The service currently exposes catalog-book state rather than a direct record-book ID. The
  injected playback seam's `isLoaded(recordBookId)` is intentionally the integration point for
  deciding whether clear must go through the service/coordinator.
- Default bookmark IDs use UUIDs; injected writers can provide deterministic IDs in tests or an
  app-specific capture/write coordinator.

## Review follow-up

- Detached/retained `RecordBook` values (`catalogBookId == null`) are now restore-disabled even
  when their stored layout is complete. They remain available for inspection and bookmark/write
  workflows.
- Seek destination selection now requires `OperationStatus.COMPLETED` for every event kind;
  failed, pending, interrupted, and non-completed recovery records expose their valid origin but
  never an unobserved destination.
- Added regression tests using a real retained `RecordBook` and failed/pending/interrupted
  recovery events.

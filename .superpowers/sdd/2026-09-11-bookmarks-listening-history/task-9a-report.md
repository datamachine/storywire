# Task 9A — archive merge/reconciliation

Status: implemented in the data-local module.

## Changes

- Added `ArchiveMerger`, which validates and preflights the complete staged document inside a Room transaction before writing any rows.
- Merges personal books/layout snapshots, bookmarks, sessions, and events by stable IDs.
- Keeps imported source/catalog links detached for unmatched cross-install books and assigns fresh local session ordinals.
- Supports compatible open-to-closed sessions and pending-to-completed event finalization, while preserving locally closed/interrupted state and refusing immutable identity/destination conflicts.
- Keeps local bookmark title/note values by default. Added staged `resolveBookmarkConflict` decisions with a commit-time snapshot check so a concurrent local edit is never overwritten.
- `RecordsArchive.commit` now consumes a stage only after a conflict-free merge; conflicted stages remain available for resolution/retry.
- Added DAO queries/updates needed for merge preflight and reconciliation.
- Added Android Room tests for idempotence, immutable rollback, bookmark decisions, finalization/stale snapshots, and unmatched retention.
- Review fix: editable bookmark conflicts (including a local edit after an explicit choice) are now
  preflighted before any writes, so conflicted commits cannot partially add books, layouts, sessions,
  or events. Regression coverage asserts all other row types remain untouched.
- Follow-up hardening: direct merger calls with a null expected bookmark snapshot and deletion after
  a staged choice are both renewed conflicts, with no re-import or partial writes.

## Verification

- `./gradlew :data:local:testDebugUnitTest :data:local:compileDebugAndroidTestKotlin --console=plain` — passed.
- `git diff --check` — passed.
- `./gradlew :data:local:connectedDebugAndroidTest --console=plain` — could not execute because no connected Android device is available; APK/test compilation completed successfully.

## Concerns

- Task 9B’s explicit catalog relinking/part-mapping UI and persistence are intentionally not included. Unknown imported books are retained detached and reported as `unmatched`.
- Existing Task 8 behavior expects a differing imported book title to report `added` while retaining the local title; this compatibility behavior is preserved. No progress/catalog rows or playback APIs are touched by merge.

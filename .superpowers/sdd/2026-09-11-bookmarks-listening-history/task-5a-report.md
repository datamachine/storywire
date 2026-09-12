# Task 5A report: bookmark application workflow

## Status

Implemented the bookmark ViewModel/application workflow and focused unit tests. No Compose screens were added.

## Changes

- Added `BookmarksViewModel` with a personal-record-book keyed `bookmarks: StateFlow<List<Bookmark>>`.
- Added small `BookmarkCaptureController` and `BookmarkClock` boundaries so unit tests do not construct Android Media3 sessions.
- Added `BookmarksUiState` with pending, success, failure, edit-error, and delete-Undo state.
- Save captures through the injected service boundary exactly once while pending, publishes success only after capture returns a durable bookmark, and exposes pending state for duplicate-tap disabling.
- Failed captures retain the original operation ID. A captured result supplied with an acknowledgement failure, or a durable result found by operation ID, is acknowledged on retry without another capture. If no result is available, retry reuses the original operation ID.
- Edits copy only title, note, and clock-provided `updatedAtMs` from the existing bookmark, preserving its ID, position, and creation timestamp.
- Delete stores the repository-returned full bookmark; Undo writes that exact value back, preserving identity and all original fields. Missing IDs are no-ops.
- Catalog books are attached through `RecordsRepository.attach`; observation switches to the returned personal record-book ID and uses layout part order for coordinate sorting where whole-book offsets are unavailable.
- Added the coroutines test dependency required for deterministic suspended-capture tests.

## Tests

`BookmarksViewModelTest` covers:

1. Success feedback remains false while capture is suspended and becomes true only after a durable result returns.
2. Duplicate pending saves invoke capture once.
3. A captured result retained from an acknowledgement failure retries without recapture.
4. A failed capture retry reuses the original operation ID.
5. Editing preserves bookmark identity, position, and creation timestamp.
6. Delete/Undo restores the same ID and original fields.
7. Catalog attachment observes the stable personal record-book ID.
8. Missing delete/edit IDs do not crash.

## Verification

- `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.records.BookmarksViewModelTest --console=plain` — passed (8 tests).
- `./gradlew :app:testDebugUnitTest --console=plain` — passed.
- `git diff --check` — passed.

## Concerns / follow-up

- The existing service contract returns a bookmark only on successful acknowledgement. `BookmarkCaptureFailure` provides an optional captured result for adapters/tests that can detect a write-then-acknowledgement failure; generic failures are recovered by looking up the original operation ID in the repository.
- The ViewModel does not add screen routes or UI rendering; later screen work should use `BookmarksViewModel.factory(recordBookId)` or `BookmarksViewModel.factory(book)`.

## Review follow-up

- Added durable `RecordsRepository.bookmark(id)` and catalog-link `recordBook(catalogBookId)` lookups, implemented by Room. Acknowledgement recovery now uses the operation-ID lookup, so an initial empty/delayed Flow emission cannot trigger a duplicate capture.
- Added `BookmarkRecordState`, retaining the catalog book, linked personal record (when lookup can recover it), unmatched retained records, unavailable status, and the original attachment error. No personal ID is generated when attachment and lookup both fail.
- Added tests for linked/unavailable attachment failures, no-ID retention, and a delayed bookmark Flow where capture remains single-shot and the same durable bookmark is eventually observed.

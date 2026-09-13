# Omnitome Audiobookshelf handoff

Date: 2026-09-12
Repository: `/home/vcastellano/Projects/omnitome`
Branch: `main`
HEAD: `40465e6 fix: improve Audiobookshelf password entry`

## Current user goal

The Audiobookshelf connection now works, but the library view only shows a small subset of books. The desired direction is to:

- Persist a local index of all Audiobookshelf books.
- Keep the index refreshed automatically and on explicit request.
- Search the complete index while offline, including at least title, author, and series.

The user agreed that automatic refresh after connection and when stale, plus a manual Refresh action, sounds good. The last scope question was interrupted before an answer: whether the index should cover only the selected Audiobookshelf library or all audiobook libraries. The recommended choice is selected-library-only because the existing app already has a selected-library setting and this avoids mixing libraries.

## Work already completed

### Password field fix

Commit `40465e6` updates `app/src/main/kotlin/com/omnitome/app/ui/connection/ConnectionScreen.kt`:

- `KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)` prevents normal keyboard autocomplete/autocorrect behavior.
- Password is masked by default.
- A trailing eye button toggles visibility.
- Accessibility labels are `Show password` and `Hide password`.
- Visibility is composable-local state and the password remains controlled by the existing ViewModel.

Regression coverage is in `app/src/test/kotlin/com/omnitome/app/ui/connection/ConnectionScreenTest.kt`.

The design and implementation plans are committed:

- `docs/superpowers/specs/2026-09-12-audiobookshelf-password-field-design.md`
- `docs/superpowers/plans/2026-09-12-audiobookshelf-password-field.md`

### Verification already run

These commands passed after the password change was committed:

```bash
./gradlew test --console=plain
./gradlew :app:assembleDebug --console=plain
```

The only pre-existing untracked path before this handoff was `.superpowers/brainstorm/`; do not delete or reset it.

## Root cause of the small library subset

The current implementation is intentionally page-based but exposes only the first page until the user taps a button:

- `data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfMapper.kt`
  - Requests `limit=20` and a `page` number.
  - Computes `SourcePage.nextPage` from Audiobookshelf `total`, `limit`, and `page`.
- `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModel.kt`
  - Stores only the currently loaded summaries in `RemoteLibraryUiState.books`.
  - Starts with page 0.
  - Loads more only when `loadNextPage()` is called.
- `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreen.kt`
  - Renders a `Load more` button at the bottom only when `nextPage != null` and search is blank.
  - Search is labeled `Search loaded books` and filters only the in-memory list.
  - Search currently checks title and author only; series is not present in `SourceBookSummary`.

The pagination mapper is covered by `data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfMapperTest.kt` and `AudiobookshelfSourceTest.kt`. The fixture with `total=21`, `limit=20`, and `page=0` produces `nextPage=1`, so the source layer is not silently truncating beyond the first page. Live credentials were not configured in the workspace, so no live server request was made.

## Important existing architecture

The current remote catalog is not a persisted index:

- `SourceBookSummary` in `core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt` contains only `ref`, `title`, and `author`.
- `RemoteLibraryUiState` contains the loaded summaries only.
- Full remote metadata is fetched and persisted only when the user imports a book through `RemoteConnectionCoordinator.importBook()`.
- `LocalLibraryRepository.saveSourceBook()` writes a playable aggregate into the existing `books` table, including parts/chapters. That table should not automatically become the index unless the design explicitly handles non-imported rows that are not playable.
- The existing Room catalog files are:
  - `data/local/src/main/kotlin/com/omnitome/data/local/db/BookEntity.kt`
  - `data/local/src/main/kotlin/com/omnitome/data/local/db/CatalogDao.kt`
  - `data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt`
  - `data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryRepository.kt`
  - `data/local/src/main/kotlin/com/omnitome/data/local/CatalogMapper.kt`
- The app manually assembles dependencies in `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`.
- Remote lifecycle and source creation are in `app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionCoordinator.kt`.

`MetadataDto` already has `series`, and full `Book` has `seriesName`, but `SourceBookSummary` drops series. Audiobookshelf’s library item response currently maps only the summary fields needed by the first-page UI.

## Recommended next design

Do not immediately load every page into Compose memory. Add a separate persisted remote-index boundary, likely a Room entity/DAO/repository owned by `data/local`, with source identity fields and searchable metadata. A separate table keeps “indexed on the server” distinct from “imported and playable locally.”

Likely index fields:

- connection/account identity
- selected library ID
- Audiobookshelf item ID
- title
- author(s)
- series name and series position
- any additional search field explicitly approved by the user
- last-seen/updated timestamp and sync metadata as needed

Likely behavior:

1. On connection or remote-library entry, read the persisted index immediately so offline/stale results are usable.
2. If the index is absent or older than 24 hours, start a refresh automatically.
3. Keep a visible manual Refresh action, loading state, last-successful-sync time, and stale/error status.
4. Fetch Audiobookshelf pages sequentially with bounded cancellation and replace/update the selected-library index only after a successful sync. If refresh fails, retain the last good index and show the error/stale state.
5. Search through the local DAO by title, author, and series rather than filtering only the currently loaded page in Compose.
6. Keep the existing import flow separate: selecting/importing a result should still fetch full metadata, artwork, parts, and chapters before making it playable.
7. Preserve account/library isolation and remove or invalidate index rows on account replacement/disconnect according to the approved privacy/offline policy. Do not persist tokens, passwords, signed URLs, or request headers.

Before implementation, resolve these design questions:

- Selected library only or all audiobook libraries? Recommended: selected library only.
- Exact search fields beyond title/author/series: narrator, publisher, description, tags, and/or year are possible but should not be added without scope approval.
- Whether refresh is triggered only on connection/remote-screen entry when stale, or also through WorkManager while the app is closed. The accepted baseline is connection/entry + stale threshold + manual action; background periodic work is optional and should be justified.
- Whether stale index rows remain visible after a failed refresh. Recommended: yes, with a stale/error indicator.
- Whether the index survives disconnect/account replacement. This needs an explicit privacy decision because the existing remote catalog is removed on disconnect while completed offline downloads are preserved.

## Suggested implementation sequence

Follow the project’s required workflow before editing production code:

1. Finish the brainstorming/design gate and get approval.
2. Write and commit a new design spec under `docs/superpowers/specs/`.
3. Write an implementation plan under `docs/superpowers/plans/`.
4. Use TDD: add failing Room/mapper/sync/search tests first, then implement the minimal index and refresh behavior.
5. Add tests for:
   - summary mapping of author and series fields;
   - all-page sync and replacement/retention behavior;
   - refresh failure preserving the last successful index;
   - account/library isolation;
   - case-insensitive title/author/series search;
   - stale/manual refresh state transitions;
   - existing import/playback behavior remaining unchanged.
6. Verify with at least:

```bash
./gradlew test --console=plain
./gradlew :app:assembleDebug --console=plain
```

Do not use the optional live test unless credentials are supplied through environment variables; never place credentials in this file, fixtures, logs, or commits.

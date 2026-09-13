# Persisted remote library index

Status: approved design; no implementation changes yet.

## Outcome and scope

A connected remote source (Audiobookshelf today; Plex and Jellyfin later) is fully
searchable offline. On connection or when the saved index is stale, the app fetches every
page of the selected library and persists a local index of its books. The library screen
then reads from that index instead of only the first network page, and search covers title,
author, series, and tags.

In scope:

- one persisted index per selected library of the active account;
- automatic refresh when the index is missing or older than 24 hours, plus a manual Refresh;
- offline search over the complete index;
- persistent "added to Omnitome" state derived from the local catalog;
- retention of the last good index when a refresh fails, with a stale/error indicator;
- index removal on explicit disconnect or account replacement.

Out of scope for this slice: background/periodic scheduling, cross-library or cross-provider
unified search, additional search fields beyond title/author/series/tags, server-side search,
progress synchronization, and changing the existing import/playback flows.

## Decisions

1. The index covers the **selected library only**. The existing selected-library setting
   remains the single source of truth, and switching libraries re-indexes that library.
2. Search covers **title, author, series, and tags**. No other metadata is indexed now.
3. A failed refresh **keeps the last good index** and shows a stale/error state. Index rows
   are never cleared merely because a refresh failed.
4. The index is **removed on explicit disconnect or account replacement**, matching existing
   cleanup of cached remote catalog rows and artwork.
5. v1 refresh triggers are **entry when missing/stale plus a manual action**. No background
   workers are added.
6. The design is **provider-agnostic** so Plex and Jellyfin can be added without schema or UI
   changes.

## Provider-agnostic boundaries

The index is keyed entirely by existing generic source types in `:core:model`:
`SourceAccount(connectionId, userId)`, `SourceBookRef(account, libraryId, itemId)`,
`SourceLibrary`, `SourcePage`, and the `BookSource` interface. No Audiobookshelf type is
referenced by the index table, repository, syncer, ViewModel, or UI.

`SourceBookSummary` gains generic, nullable metadata fields. Each provider adapter decides how
to populate them: Audiobookshelf maps item tags; Plex and Jellyfin can map genres,
collections, or tags later. Fields a provider cannot supply stay null or empty. No `provider`
column is added: the active `ConnectionConfig` carries provider identity, and `connectionId`
already isolates accounts.

## Data model

`SourceBookSummary` in `core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt`
becomes:

```kotlin
data class SourceBookSummary(
    val ref: SourceBookRef,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val tags: List<String>,
)
```

Audiobookshelf mapping:

- `LibraryItemDto` gains `tags: List<String>` for the item-level tags used by Audiobookshelf.
  If a compatible server exposes tags under `media.metadata`, that value is used only when the
  item-level list is empty.
- `AudiobookshelfMapper.mapSummary` maps `MetadataDto.series` to `seriesName`/`seriesPosition`
  and maps tags as trimmed, distinct, non-blank strings.
- Author mapping is unchanged.

## Persistence

Additive Room migration from schema version 6 to 7 in
`data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt`:

- `source_index_books` with composite primary key `(connectionId, userId, libraryId, itemId)`
  and columns `title`, `author`, `seriesName`, `seriesPosition`, `tags`, `searchText`,
  `indexedAtMs`. The composite key provides account and library isolation.
- `source_index_sync` with composite primary key `(connectionId, userId, libraryId)` and column
  `lastSuccessAtMs`. This distinguishes "never synced" from "synced but empty" and anchors the
  stale check.

`searchText` is a lowercased, delimiter-joined concatenation of title, author, series name,
and tags so a single `LIKE` query covers all approved fields. `tags` uses a small
control-character codec in the same style as the existing `ResourceCodec`. The query lowercases
the user's input and escapes `%` and `_` before matching.

A new `RemoteLibraryIndexRepository` in `:data:local` owns the DAO and entity types, which stay
internal. It is exposed through `createLocalData()`. Contract (implemented by a public
`RemoteLibraryIndex` interface so callers and tests avoid Room):

- `observeLibrary(account, libraryId): Flow<List<SourceBookSummary>>`
- `search(account, libraryId, query): Flow<List<SourceBookSummary>>`
- `lastSuccessAtMs(account, libraryId): Long?`
- `replaceLibrary(account, libraryId, books, syncedAtMs)` — one transaction that deletes that
  library's rows, inserts the new rows, and upserts the sync marker
- `deleteForAccount(connectionId)` — clears both tables for the account

## Sync behavior

A new app-layer `RemoteLibraryIndexSyncer`, wired in `AppContainer`, depends only on a generic
page fetcher and the index interface:

```kotlin
class RemoteLibraryIndexSyncer(
    private val fetchPage: suspend (libraryId: String, page: Int) -> Result<SourcePage>,
    private val index: RemoteLibraryIndex,
)
suspend fun sync(account: SourceAccount, libraryId: String): Result<Int>
```

The fetcher delegates to `RemoteConnectionCoordinator.books(...)`. The coordinator mutex is
acquired per page, not for the whole sync, so browsing and import are not blocked while a large
index is built.

Algorithm:

1. Fetch from page `0`, accumulating summaries until `nextPage == null`.
2. Call `ensureActive()` between pages. Cancellation (library switch, disconnect, ViewModel
   clear) abandons the sync without writing.
3. On full success, `replaceLibrary(account, libraryId, books, now)` in one transaction so
   readers never observe a partial index.
4. On any page failure, write nothing and return the error. Existing rows and `lastSuccessAtMs`
   are untouched.

Stale policy: a `24h` constant. For the selected library the ViewModel starts a sync when
`lastSuccessAtMs == null` (never synced, including empty libraries) or older than 24 hours. A
manual Refresh always syncs. Only one sync runs at a time: requests for the same library
coalesce, and a library switch cancels the in-flight sync and runs the new library's stale
check.

Bounded cost: the generic `BookSource.books(libraryId, page)` signature is unchanged, but the
Audiobookshelf adapter's page size is raised (for example 20 to 100) to reduce round trips.
Each provider chooses its own page size. A safety page cap (for example 1,000 pages) aborts a
runaway sync as a failure rather than looping indefinitely.

## ViewModel and UI

`RemoteLibraryViewModel` no longer holds paged results. It derives the account from
`connection.config` and, for the selected `(account, libraryId, query)`, uses `flatMapLatest`
over the index:

- blank query uses `observeLibrary`;
- a non-blank query uses `search`, trimmed, case-insensitive, debounced about 250 ms;
- a library or account change cancels the previous stream and runs the stale check for the new
  library.

`RemoteLibraryUiState` keeps `libraries`, `selectedLibraryId`, `searchQuery`, `importingIds`,
`importedIds`, `errorMessage`, and `isLoading` (libraries fetch). It replaces
`books`/`nextPage`/`isLoadingMore` with index-driven `books` plus `isSyncing`,
`lastSyncedAtMs`, `isStale`, `neverSynced`, and `syncErrorMessage`.

Imported state comes from the catalog rather than session memory. `CatalogDao` and
`LocalLibraryRepository` gain a Flow of source-backed catalog book IDs for a `connectionId`
(derived from `books.sourceConnectionId`), so "Added to Omnitome" survives restarts and
library switches. `importBook` behavior is otherwise unchanged: full metadata is fetched and
`saveSourceBook` persists it.

The ViewModel and syncer depend on a narrow `RemoteCatalogGateway` interface (connection
`StateFlow`, `libraries`, `books`, `selectLibrary`, `importBook`) implemented by
`RemoteConnectionCoordinator`, so the orchestration is unit-testable with fakes like existing
ViewModels. The interface lives in the app module next to the remote UI
(`app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt`) because it references
`RemoteConnectionState`. `AppContainer` wires the concrete types.

`RemoteLibraryScreen` changes:

- search placeholder becomes "Search this library";
- the `Load more` button and pagination path are removed;
- the Refresh action reflects `isSyncing`, and a status line shows the last-sync time, a stale
  indicator, or the sync error with Retry;
- empty and loading states cover: building the index, never-synced error, empty library, and no
  search matches;
- book cards keep title and author and also show series when present; tags remain search-only;
- imported state persists across restarts.

## Error handling

- A failed sync keeps the last good rows and sets a stale/error state with the last successful
  time. No destructive clear.
- Cancellation is not shown as an error.
- User-facing messages reuse the existing sanitized `toUserMessage()` mapping.
- The index stores only catalog metadata. Tokens, passwords, signed URLs, request headers, and
  raw server bodies never enter the index, its schema, or logs.

Disconnect and account replacement: `RemoteConnectionCoordinator.detachRemoteCatalog`
additionally calls `index.deleteForAccount(connectionId)`, matching existing remote-catalog and
artwork cleanup.

## Testing and acceptance

Unit tests:

- `AudiobookshelfMapperTest`: series name/position and tags mapping, trim/dedupe/blank handling,
  missing fields, unchanged author join; `AudiobookshelfSourceTest` updated for the new page
  size.
- Search-text encoding: lowercasing, delimiter, `%`/`_` escaping.
- `RemoteLibraryIndexSyncerTest` with a fake gateway and fake index: pages until
  `nextPage == null`; success atomically replaces; a mid-sync page failure leaves prior rows and
  `lastSuccessAtMs` untouched; cancellation writes nothing; the page cap aborts.
- `RemoteLibraryViewModelTest`: never-synced triggers sync, fresh does not, stale does; manual
  refresh forces; library switch cancels and re-checks; disconnect clears state; imported IDs
  are reflected; the query propagates to the index.

Instrumented tests (`data/local` androidTest, requires an emulator):

- `DatabaseMigrationTest`: 6 to 7 preserves books, records, and downloads and creates the new
  tables and indexes.
- `SourceIndexPersistenceTest`: atomic replace; account and library isolation; case-insensitive
  search across title/author/series/tags; wildcard escaping; empty-library sync marker;
  `deleteForAccount` clears both tables.

Regression and verification:

- Existing local import, remote import, playback, records, and downloads are unchanged.
- `./gradlew test --console=plain` and `./gradlew :app:assembleDebug --console=plain`.
- Instrumented tests require a connected device and are reported separately.
- Never use live credentials in committed fixtures.

## Assumptions and risks

- Audiobookshelf exposes item-level `tags` and `media.metadata.series` in the endpoints already
  used by the source adapter; the mapper falls back gracefully if a field is absent.
- Full-library accumulation in memory before the replace transaction is bounded by library
  size. Summaries are small; a page cap guards runaway cases.
- `LIKE` in SQLite is case-insensitive only for ASCII. This matches the existing search
  behavior and is acceptable for v1.
- One account and one selected library are indexed at a time, consistent with the current
  single-account remote model.

# Architecture

Start at `StorywireApplication` and `AppContainer` for object lifetimes and
`StorywireApp` for navigation. The five Gradle modules share one Android process.

| Module | Owns | Project dependencies |
| --- | --- | --- |
| [core/model](../core/model/src/main/kotlin/app/storywire/model) | Books, parts, chapters, progress, record contracts and source identity | None |
| [data/local](../data/local/src/main/kotlin/app/storywire/data/local) | Android file access, metadata, Room, preferences, archives and download storage | core/model |
| [playback](../playback/src/main/kotlin/app/storywire/playback) | Media3 service, controller, session interfaces, seeking, audio processing and recording | core/model |
| [data/remote](../data/remote/src/main/kotlin/app/storywire/data/remote) | Plex and Audiobookshelf clients, credentials, media resolvers, download transports and opt-in progress sync | core/model, playback |
| [app](../app/src/main/kotlin/app/storywire/player) | Composition, navigation, catalog views, backups, connection lifecycle, download coordination and progress sync | All four |

## Trace a title

1. A provider maps each library page to `SourceBookSummary`. `RemoteLibraryIndexSyncer` collects the pages and publishes a completed refresh. A failed refresh leaves the cached index available.
2. `ListeningCatalog` combines enabled index rows with local files, retained downloads, listening state and saved lists. `LibraryBrowse.kt` owns filtering and sorting. `HomeRecommendations.kt` owns shelf selection. `HomeSearch.kt` ranks cross-source search. All operate on lightweight book summaries.
3. Opening an uncached title fetches playback details on demand. `Book` contains ordered parts. Each part uses a local URI or an account-scoped source reference. Opening details does not start playback.
4. `AppContainer.playBook` coordinates resume and playback. Verified offline audio takes precedence. The service resolves other remote references with the matching provider session.
5. `PlaybackService` owns ExoPlayer, `NarrationRenderers`, and the `MediaLibrarySession`. When a single-part stream or file exposes embedded chapter markers and the catalog has none, `EmbeddedChapters.kt` caches them via `CatalogDao.cacheEmbeddedChapters`. Compose observes `PlaybackController`. Keep the whole-book timeline consistent with part indices and offsets.

## Playback boundaries

The media browser resolves opaque catalog IDs. The service checks controllers
at connection and library callbacks. Only same-UID clients have access to
internal recording commands. The car bookmark command generates its own ID.

`PositionPreview.kt` plays short (12-second) history previews using a separate,
short-lived `ExoPlayer` instance outside `RecordingPlayer`. Previews reuse the
same offline/remote resolvers (closing any remote session in `NonCancellable`),
pause active playback first, and never mutate saved progress or listening history.

`DownloadCoordinator` keeps each partial file open while streaming. It syncs
the file before recording progress in Room after 2 MiB or 500 ms of incoming
data, whichever comes first. It saves any remaining bytes before a pause,
retry or final verification.

For a direct stream, the service observes completion of the matching download
generation. It verifies files and ordered part identity, then checks the session
owner again under the transition lock. `DirectPlaySource` keeps buffered audio
and reads subsequent bytes locally. Ambiguous routes use playlist replacement
under the recording lock. The player samples the current part and offset on its
application looper after verification.

## Progress sync boundaries

Opt-in playback progress sync is per connection and provider-neutral.
`RemoteProgressSync` in `data/remote` binds fetch/push to one `SourceAccount`;
`AudiobookshelfProgressSync` implements `GET`/`PATCH /api/me/progress/{itemId}`
through `TokenCoordinator` with bounded responses and same-origin redirects.
`ProgressSyncCoordinator` in `app/player/sync` serializes per-book work and
evaluates pure `ProgressSyncPolicy` (three-second deadband and three-way merge
against `SyncBaseline`). `ConnectionEntryRouter.progressSyncFor` ties in-flight
calls to the connection lifecycle. Room schema v13 adds `progress_sync` for the
baseline, pending-push outbox, conflict snapshot and sanitized error, and
`RemoteRemovalLifecycle` deletes an account's sync rows without touching
preserved offline books' local progress.

Progress sync invariants: Room `progress` remains the immediate local source of
truth and never waits on or fails due to the network; the coordinator never
jumps audio that is actively playing; it never guesses part coordinates when
part durations are unknown or a server position exceeds the book; when both
sides changed beyond the deadband it records a conflict instead of overwriting;
connection existence and `syncProgress` are re-verified before every remote call
and durable write; deleting a book or clearing device data never pushes `0:00`
or clears server progress; and a stale push response cannot clear a newer local
pending write. Bookmarks, notes, history, shelves, ratings, reviews and
listening profiles stay strictly device-owned.

Room compares the saved progress with the merge input in the same transaction
that applies a server position. A concurrent edit triggers one fresh merge.
For loaded books, the playback service checks the book, progress timestamp and
paused state inside the navigation queue before an automatic seek. Playback
and sync share a five-second completion threshold. Position comparisons use
a separate three-second tolerance.

## Where to change behavior

| Change | Start here | Check |
| --- | --- | --- |
| New browse field | Provider mapper, `SourceBookSummary`, `SourceIndexMapper`, `ListeningBook` | Missing data, old database, multiple accounts |
| Recommendation / search | `HomeRecommendations.kt`, `HomeSearch.kt`, `LibraryBrowse.kt` | Ordering, repeatability, hidden/abandoned exclusion, partially played series |
| Player controls & clocks | `PlayerScreen`, `PlayerContent`, `PlayerDialogs`, `PlayerSection`, `ListeningClock`, `PlayerFeedback` | Compact layout, large text, TalkBack, speed-scaled timers |
| Audio processing | `ListeningAudio`, `NarrationProcessor`, `AudioDialog` | Bit-exact Original, stereo balance, silence-skipping clock accuracy |
| Sleep & bedtime | `SleepTimer`, `SleepTimerStartCoordinator`, `ListeningRoutine`, `RoutineEditor`, `SleepRecoveryDialog` | Midnight span, chapter boundaries, grace window, book switches |
| Seek or undo | `RecordingSeek.kt`, `RecordingNavigationDispatcher`, `RecordingPlayerDispatch`, `UndoPolicy` | Cross-part offsets, callback order, cancellation, accessibility timeouts |
| Connection removal | `RemoteConnectionRegistry`, `ConnectionEntryRouter`, `RemoteRemovalLifecycle` | In-flight requests, active sessions, verified downloads, sync metadata |
| Offline transfer | `DownloadCoordinator`, `OfflineDownloadRepository`, provider transport, `TravelReport` | Interruption, low space, changed source, SHA-256 verification |
| Progress sync | `ProgressSyncCoordinator`, `ProgressSyncPolicy`, `RemoteProgressSync`, `AudiobookshelfProgressSync`, `ProgressSyncRepository` | Deadband, conflicts, offline outbox, toggle/removal races, unknown durations |
| Saved history & previews | `RoomRecordsRepository`, `HistoryViewModel`, `HistoryPlaces`, `HistoryScreen`, `HistorySessionDetail`, `PositionPreview` | Detached records, relinking, preview isolation, clear generation |
| Backups & archives | `ListeningBackup`, `BackupWorker`, `ArchiveViewModel`, `ArchiveCodec`, `ArchiveMerger` | Staged conflict review, unmatched records, no leaked credentials |

## Invariants

- Remote identity includes connection, user, library and item. Never match by title or server item ID alone. Keep credentials encrypted in `KeystoreTokenStore` and out of persisted book metadata, playback URLs, backups and diagnostics.
- After an asynchronous request, verify that its connection is still current before publishing results. A removed account must stay removed.
- Preserve playback position through a failed switch. Record a successful start only after the player accepts the book. History previews must never alter recorded progress or sessions.
- Room schemas in [data/local/schemas](../data/local/schemas) (currently version 13) are upgrade inputs. Add a migration and schema for each version. Preserve history, downloads, sync metadata and offline index rows during refreshes.
- A local file grant can be revoked. A server can become unavailable. Surface a recoverable error and leave unrelated books usable.

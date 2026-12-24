# Architecture

Start at `StorywireApplication` and `AppContainer` for object lifetimes and
`StorywireApp` for navigation. The five Gradle modules share one Android process.

| Module | Owns | Project dependencies |
| --- | --- | --- |
| [core/model](../core/model/src/main/kotlin/app/storywire/model) | Books, parts, chapters, progress, record contracts and source identity | None |
| [data/local](../data/local/src/main/kotlin/app/storywire/data/local) | Android file access, metadata, Room, preferences, archives and download storage | core/model |
| [playback](../playback/src/main/kotlin/app/storywire/playback) | Media3 service, controller, session interfaces, seeking and recording | core/model |
| [data/remote](../data/remote/src/main/kotlin/app/storywire/data/remote) | Plex and Audiobookshelf clients, credentials, media resolvers and download transports | core/model, playback |
| [app](../app/src/main/kotlin/app/storywire/player) | Composition, navigation, catalog views, connection lifecycle and download coordination | All four |

## Trace a title

1. A provider maps each library page to `SourceBookSummary`. `RemoteLibraryIndexSyncer` collects the pages and publishes a completed refresh. A failed refresh leaves the cached index available.
2. `ListeningCatalog` combines enabled index rows with local files, retained downloads, listening state and saved lists. `LibraryBrowse.kt` owns filtering and sorting. `HomeRecommendations.kt` owns shelf selection. Both operate on lightweight book summaries.
3. Opening an uncached title fetches playback details on demand. `Book` contains ordered parts. Each part uses a local URI or an account-scoped source reference. Opening details does not start playback.
4. `AppContainer.playBook` coordinates resume and playback. Verified offline audio takes precedence. The service resolves other remote references with the matching provider session.
5. `PlaybackService` owns ExoPlayer and the MediaLibrarySession. Compose observes `PlaybackController`. Keep the whole-book timeline consistent with part indices and offsets.

## Playback boundaries

The media browser resolves opaque catalog IDs. The service checks controllers
at connection and library callbacks. Only same-UID clients have access to
internal recording commands. The car bookmark command generates its own ID.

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

## Where to change behavior

| Change | Start here | Check |
| --- | --- | --- |
| New browse field | Provider mapper, `SourceBookSummary`, `SourceIndexMapper`, `ListeningBook` | Missing data, old database, multiple accounts |
| Recommendation | `HomeRecommendations.kt` | Ordering, repeatability, partially played series |
| Player controls | `PlayerScreen`, `PlayerContent`, `PlayerDialogs` | Compact layout, large text, TalkBack |
| Seek or undo | `RecordingSeek.kt`, `RecordingNavigationDispatcher`, `RecordingPlayerDispatch` | Cross-part offsets, callback order, cancellation |
| Connection removal | `RemoteConnectionRegistry`, `ConnectionEntryRouter`, `RemoteRemovalLifecycle` | In-flight requests, active sessions, verified downloads |
| Offline transfer | `DownloadCoordinator`, `OfflineDownloadRepository`, provider transport | Interruption, low space, changed source |
| Saved history | `RoomRecordsRepository`, `ArchiveCodec` | Detached records, relinking and archive compatibility |

## Invariants

- Remote identity includes connection, user, library and item. Never match by title or server item ID alone. Keep credentials out of persisted book metadata and playback URLs.
- After an asynchronous request, verify that its connection is still current before publishing results. A removed account must stay removed.
- Preserve playback position through a failed switch. Record a successful start only after the player accepts the book.
- Room schemas in [data/local/schemas](../data/local/schemas) are upgrade inputs. Add a migration and schema for each version. Preserve history, downloads and offline index rows during refreshes.
- A local file grant can be revoked. A server can become unavailable. Surface a recoverable error and leave unrelated books usable.

# Plex and Multiple Remote Libraries Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Allow one Omnitome installation to manage many Audiobookshelf and Plex servers, enable many libraries per server, and browse, search, play, and download their books through one combined remote catalog.

**Architecture:** Replace the singleton remote connection with a persisted connection registry. Each registry entry owns provider-specific authentication, source, artwork, playback, and download capabilities, while source identities continue to use `(connectionId, userId, libraryId, itemId)`. Extend the local index with library metadata and filtered combined queries; route playback and downloads by the saved source account rather than by the currently browsed server.

**Tech Stack:** Kotlin 2.4.10, Android/Compose, Room 2.8.4, Preferences DataStore, Android Keystore AES-GCM, OkHttp, kotlinx.serialization, Media3 1.11.0, coroutines, JUnit/MockWebServer, and existing WorkManager/job-service download scheduling.

## Global Constraints

- Android only; `minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`, Java bytecode target 17.
- Preserve `SourceAccount`, `SourceBookRef`, `SourcePartRef`, existing catalog IDs, progress, records, and verified offline files.
- All credentials remain Keystore-backed and outside Room, media URLs, MediaSession extras, logs, and serialized book metadata.
- Keep platform TLS validation, acknowledged HTTP policy, redirect origin/path checks, bounded response bodies, and request-scoped authentication.
- A disabled or unavailable connection/library never clears its cached index, imported books, progress, records, artwork, or completed downloads.
- Removing a connection deletes its config, credentials, index, artwork, and incomplete transfers; verified offline books remain playable and retain records/state.
- Index replacement is atomic per library; a failed or cancelled refresh leaves the last successful rows and timestamp intact.
- Plex first release supports music-library albums as books and ordered tracks as parts; transcoding, Plex progress sync, duplicate merging, Relay, and automatic alternate-source fallback are excluded.
- No live credentials or copyrighted audiobook files may enter committed fixtures.

## File map

The implementation follows the existing module boundaries:

- `core/model`: provider-neutral provider, connection, browse-filter, and source-origin contracts.
- `data/remote`: credential/config persistence, provider adapter interfaces, Audiobookshelf adaptation, and Plex HTTP/auth/source/playback/download adapters.
- `data/local`: Room entities/DAOs/migrations for discovered libraries and combined index queries; catalog source-ID flows remain here.
- `playback`: source-session ownership and per-session authenticated data sources.
- `app`: connection registry orchestration, index refresh coordination, settings/source management, combined remote browser, and generic download routing.

The current singleton files remain the starting points: `ConnectionStore.kt`, `KeystoreTokenStore.kt`, `RemoteConnectionCoordinator.kt`, `AppContainer.kt`, `RemoteCatalogGateway.kt`, `RemoteLibraryIndex.kt`, `RemoteLibraryViewModel.kt`, `RemoteLibraryScreen.kt`, `DownloadCoordinator.kt`, `RemotePlaybackDependencies.kt`, and `PlaybackService.kt`.

### Task 1: Establish Plex protocol fixtures and parser contracts

**Files:**
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexModels.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexMapper.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/PlexMapperTest.kt`
- Create: `data/remote/src/test/resources/plex/resources.json`
- Create: `data/remote/src/test/resources/plex/music-sections.json`
- Create: `data/remote/src/test/resources/plex/albums-page.json`
- Create: `data/remote/src/test/resources/plex/album-with-tracks.json`
- Create: `data/remote/src/test/resources/plex/album-alternate-media.json`
- Create: `data/remote/src/test/resources/plex/invalid-media.json`

**Interfaces:**
- Produces `PlexMapper.mapLibraries`, `PlexMapper.mapAlbumPage`, and `PlexMapper.mapBook` pure functions for the adapter task.
- `PlexAlbumSummary` contains rating key, section key, title, artist, summary, thumb, genres/collections, and deterministic ordering metadata.
- `PlexTrack` contains rating key, parent album key, disc number, track number, title, duration, and selected media-part identity.

- [ ] **Step 1: Add representative sanitized JSON fixtures.** Include multiple music sections, paginated albums, one single-track album, multi-disc tracks, missing track numbers, equal numbers, alternate media, and an unsupported multi-part track. Include server machine identifiers and resource access tokens only as obvious redacted fixture values.
- [ ] **Step 2: Write mapper tests first.** Assert album summaries map to `SourceBookSummary`, genres/collections become trimmed distinct tags, album artist maps to author, track ordering is disc then track then natural title then stable ID, unknown durations remain `BookMath.UNKNOWN_DURATION_MS`, and unsupported media is rejected with a typed protocol error.
- [ ] **Step 3: Implement serializable Plex response models and pure mapping.** Parse the JSON shape returned by `/library/sections`, `/library/metadata`, and `/library/metadata/{ratingKey}` using `ignoreUnknownKeys = true`; never expose raw response objects outside `data:remote`.
- [ ] **Step 4: Run the focused mapper tests.**

Run: `./gradlew :data:remote:test --tests '*PlexMapperTest' --console=plain`

Expected: all mapping, ordering, missing-field, and rejection tests pass.

- [ ] **Step 5: Commit.**

```bash
git add data/remote/src/main/kotlin/com/omnitome/data/remote/PlexModels.kt data/remote/src/main/kotlin/com/omnitome/data/remote/PlexMapper.kt data/remote/src/test
git commit -m "test: define plex library mapping fixtures"
```

### Task 2: Add provider-neutral connection configuration and credential records

**Files:**
- Modify: `core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt`
- Create: `core/model/src/main/kotlin/com/omnitome/model/source/RemoteProvider.kt`
- Create: `core/model/src/main/kotlin/com/omnitome/model/source/RemoteBrowseFilter.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/ConnectionStore.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteConfiguration.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/KeystoreTokenStore.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteCredentialStore.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/ConnectionStoreMigrationTest.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/RemoteCredentialStoreTest.kt`
- Modify: `data/remote/src/test/kotlin/com/omnitome/data/remote/ServerAddressTest.kt`

**Interfaces:**
- Add `enum class RemoteProvider { AUDIOBOOKSHELF, PLEX }`.
- Add `data class RemoteLibraryKey(val account: SourceAccount, val libraryId: String)`.
- Add `sealed interface RemoteBrowseFilter { data object All; data class Connection(val connectionId: String); data class Library(val key: RemoteLibraryKey) }`.
- Add serializable `RemoteConnectionConfig(connectionId, provider, displayName, address, username, userId, serverIdentity, credentialRef, enabledLibraryIds, cleartextAcknowledged)`.
- Add serializable `RemoteConfiguration(version, connections, filter)`; `RemoteConnectionConfig.enabledLibraryIds` is the only persisted source of library enabled state, while discovered names are stored in the Room projection from Task 7.
- Add `interface RemoteCredentialStore { suspend fun read(ref: String): ProviderCredential?; suspend fun write(ref: String, credential: ProviderCredential); suspend fun delete(ref: String) }`, with provider-specific credential variants kept internal to `data:remote`.

- [ ] **Step 1: Write configuration tests.** Cover multiple connections with identical library/item IDs, filter round trips, enabled-library sets, endpoint validation, duplicate-key rejection, and edits that preserve `connectionId`.
- [ ] **Step 2: Write legacy migration tests.** Seed the existing `remote_connection` keys and singleton token file, migrate into one Audiobookshelf connection while preserving connection ID/user/address/selected library, retry migration without generating a new ID, and verify missing credentials produce Needs sign-in metadata instead of deleting the config.
- [ ] **Step 3: Implement versioned JSON configuration storage.** Store one serialized configuration document in Preferences DataStore, use one atomic edit for config and migration marker, and keep enabled library IDs plus the browse filter in the document; Room owns the offline discovered-name projection.
- [ ] **Step 4: Implement keyed Keystore credential records.** Store one AES-GCM encrypted record per credential reference, preserve existing token refresh fields for Audiobookshelf, add Plex access-token credentials, and delete only the requested record.
- [ ] **Step 5: Replace singleton `ConnectionConfig` callers with the collection model while retaining a migration-only decoder for old keys.** Do not remove the old decoder until migration tests pass.
- [ ] **Step 6: Run focused persistence tests.**

Run: `./gradlew :data:remote:test --tests '*ConnectionStoreMigrationTest' --tests '*RemoteCredentialStoreTest' --console=plain`

Expected: migration, retry, isolation, validation, and secret-redaction assertions pass.

- [ ] **Step 7: Commit.**

```bash
git add core/model/src/main/kotlin/com/omnitome/model/source data/remote/src/main/kotlin/com/omnitome/data/remote data/remote/src/test
git commit -m "feat: persist multiple remote source connections"
```

### Task 3: Define provider adapter and generic media contracts

**Files:**
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteSourceAdapter.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteDownloadContracts.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfDownloadTransport.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfSource.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfPlaybackResolver.kt`
- Modify: `data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfSourceTest.kt`
- Modify: `data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfDownloadTransportTest.kt`

**Interfaces:**
- Add `interface RemoteSourceAdapter` with `val provider`, `val account`, `suspend fun libraries()`, `suspend fun books(libraryId, page)`, `suspend fun book(ref)`, `suspend fun cover(ref)`, `val playbackResolver`, and `val downloadBackend`.
- Add `interface RemoteDownloadBackend { val account: SourceAccount; suspend fun refreshBook(ref: SourceBookRef): Book; suspend fun stream(request: AudioDownloadRequest, onResponse: suspend (AudioDownloadResponse) -> Unit, sink: suspend (ByteArray) -> Unit): AudioDownloadResponse }`.
- Keep `AudioDownloadRequest`, `AudioDownloadResponse`, and range semantics shared by all providers.

- [ ] **Step 1: Add fake-adapter tests for account routing and capability presence.** A fake adapter must reject a `SourceBookRef` from another account before any network operation.
- [ ] **Step 2: Introduce the generic adapter/backend interfaces.** Make Audiobookshelf implement them without changing its source mapping or byte-range behavior.
- [ ] **Step 3: Replace `AudiobookshelfDownloadBackend` consumers with `RemoteDownloadBackend`.** Keep an Audiobookshelf-specific implementation class only where its HTTP behavior requires it.
- [ ] **Step 4: Run all existing remote transport/source tests.**

Run: `./gradlew :data:remote:test --tests '*AudiobookshelfSourceTest' --tests '*AudiobookshelfDownloadTransportTest' --tests '*AudiobookshelfPlaybackResolverTest' --console=plain`

Expected: all existing Audiobookshelf behavior remains green under the generic interfaces.

- [ ] **Step 5: Commit.**

```bash
git add data/remote/src/main/kotlin/com/omnitome/data/remote data/remote/src/test
git commit -m "refactor: add provider-neutral remote adapter contracts"
```

### Task 4: Implement Plex authentication, discovery, source mapping, and direct media

**Files:**
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexAuthClient.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexServerClient.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexSource.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexPlaybackResolver.kt`
- Create: `data/remote/src/main/kotlin/com/omnitome/data/remote/PlexDownloadTransport.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteContracts.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/PlexClientTest.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/PlexSourceTest.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/PlexPlaybackResolverTest.kt`
- Create: `data/remote/src/test/kotlin/com/omnitome/data/remote/PlexDownloadTransportTest.kt`
- Create: `data/remote/src/test/resources/plex/pin-created.json`
- Create: `data/remote/src/test/resources/plex/pin-complete.json`
- Create: `data/remote/src/test/resources/plex/server-resource.json`
- Create: `data/remote/src/test/resources/plex/range-response.headers`

**Interfaces:**
- `PlexAuthClient.beginPin(): PlexPin`, `pollPin(pinId): PlexAuthorizationResult`, and `discoverServers(accountToken): List<PlexServerResource>`.
- `PlexSource` implements `RemoteSourceAdapter`; its account is bound at construction and its library ID is the Plex section key.
- `PlexPlaybackResolver.openBook(ref): ResolvedPlaybackSession` selects one supported original media part per track and validates every returned route against the configured server origin.
- `PlexDownloadTransport` implements `RemoteDownloadBackend` range streaming and reports 401, 403, 416, 5xx, and malformed-range responses through existing download error categories.

- [ ] **Step 1: Add client tests for the current browser/PIN protocol.** Verify pin creation, polling cancellation, completed token extraction, server-resource discovery, and that account tokens are never sent to a returned arbitrary origin.
- [ ] **Step 2: Implement the browser authorization seam.** Keep the Android browser launcher out of the HTTP client by exposing `PlexAuthClient` plus a `PlexAuthBrowser` interface that returns the link URL and accepts cancellation.
- [ ] **Step 3: Implement server/library HTTP calls.** Send JSON `Accept` headers, parse `/library/sections` and `/library/metadata`, use the selected server’s access token for that server only, and reject redirects outside the validated endpoint.
- [ ] **Step 4: Implement album-to-book mapping.** Fetch album summaries in pages, fetch album tracks on import, map tags/artwork, order tracks deterministically, reject unsupported layouts, and preserve unknown durations.
- [ ] **Step 5: Implement direct playback and permitted original-file downloads.** Use the selected media part route, preserve byte-range validators, and return a typed unsupported/permission error instead of attempting transcoding.
- [ ] **Step 6: Run all Plex adapter tests.**

Run: `./gradlew :data:remote:test --tests '*Plex*Test' --console=plain`

Expected: authentication, origin validation, pagination, mapping, track ordering, direct playback, range resume, permission denial, and unsupported-layout tests pass.

- [ ] **Step 7: Commit.**

```bash
git add data/remote/src/main/kotlin/com/omnitome/data/remote/Plex* data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteContracts.kt data/remote/src/test
git commit -m "feat: add plex music-library source adapter"
```

### Task 5: Make playback sessions source-owned

**Files:**
- Modify: `playback/src/main/kotlin/com/omnitome/playback/RemotePlaybackDependencies.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/DynamicRemoteDataSourceFactory.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/MediaItems.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/PlaybackService.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/PlaybackTransitionGuard.kt`
- Modify: `playback/src/androidTest/kotlin/com/omnitome/playback/DynamicRemoteDataSourceFactoryTest.kt`
- Modify: `playback/src/androidTest/kotlin/com/omnitome/playback/RecordingServiceTest.kt`
- Modify: `playback/src/test/kotlin/com/omnitome/playback/PlaybackTransitionGuardTest.kt`

**Interfaces:**
- Change `RemotePlaybackResolver.openBook(ref)` to return `ResolvedPlaybackSession` containing `id`, `book`, ordered parts, and the session’s `DataSource.Factory`.
- Change `closeSession(sessionId)` to `closeSession(session: ResolvedPlaybackSession)` so the owner resolver and session identity travel together.
- `DynamicRemoteDataSourceFactory` accepts `() -> DataSource.Factory?` for the current session; it never asks a global “active remote resolver” for credentials.

- [ ] **Step 1: Update playback tests to construct sessions with a factory and assert the factory selected for each playlist.** Add two fake resolvers whose session IDs intentionally collide; each must close only its own session.
- [ ] **Step 2: Implement per-session factory selection.** `PlaybackService` stores the current resolved session and supplies its factory to `DynamicRemoteDataSourceFactory`; prepared/old sessions retain their resolver owner for cleanup.
- [ ] **Step 3: Preserve transition guards.** Stale recovery, stop, process teardown, and replacement paths must close the exact session object that opened the playlist.
- [ ] **Step 4: Run playback unit and instrumentation tests.**

Run: `./gradlew :playback:test :playback:connectedDebugAndroidTest --console=plain`

Expected: existing local playback and remote data-source tests pass, with new cross-provider session-isolation assertions green.

- [ ] **Step 5: Commit.**

```bash
git add playback/src/main
git add playback/src/test playback/src/androidTest
git commit -m "feat: bind playback data sources to remote sessions"
```

### Task 6: Replace singleton coordinator with a multi-connection registry

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionCoordinator.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/OmnitomeApplication.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt`
- Create: `app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionRegistry.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/di/RemoteConnectionErrorTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/di/RemoteConnectionRegistryTest.kt`

**Interfaces:**
- `RemoteConnectionStatus(config, authState, lastError, discoveredLibraries)` represents one entry; `RemoteConnectionState` exposes `connections: List<RemoteConnectionStatus>` and global busy/error state.
- `RemoteConnectionRegistry` exposes `restore()`, `addAudiobookshelf(...)`, `beginPlexAuthorization(...)`, `reconnect(connectionId)`, `remove(connectionId)`, `setLibraryEnabled(key, enabled)`, and `state: StateFlow<RemoteConnectionState>`.
- `RemoteCatalogGateway` exposes `connections`, `libraries(connectionId)`, `books(account, libraryId, page)`, `cover(ref)`, `importBook(ref)`, and `setLibraryEnabled(key, enabled)`; no operation uses an implicit active connection.

- [ ] **Step 1: Write registry tests with two fake adapters.** Assert adding two servers preserves both, identical item IDs remain distinct, request routing follows `SourceAccount`, removing server C does not affect A/B, and a late request cannot publish after removal.
- [ ] **Step 2: Build adapter entries from `RemoteConnectionConfig`.** Each entry owns its provider client, source, artwork cache, playback resolver, download backend, lifecycle job, and generation token.
- [ ] **Step 3: Restore the collection at startup.** Read every config, load only its credential reference, mark missing/expired credentials Needs sign-in, and keep healthy entries active when another entry fails.
- [ ] **Step 4: Implement add/reconnect/remove/library-enable operations.** Reauthentication of the same verified server/user preserves its connection ID; a different server/account receives a new ID; removal cancels jobs, tears down only that entry, preserves verified offline books, and invokes per-account index/artwork cleanup.
- [ ] **Step 5: Wire `AppContainer` and `OmnitomeApplication`.** Expose a registry-backed resolver router and download backend lookup by `SourceAccount`; remove the singleton `remotePlaybackResolver` and `remoteDownloadBackend` fields.
- [ ] **Step 6: Run registry and app tests.**

Run: `./gradlew :app:testDebugUnitTest --tests '*RemoteConnectionRegistryTest' --tests '*RemoteConnectionErrorTest' --console=plain`

Expected: multi-entry restore, routing, failure isolation, removal cleanup, and existing user-message tests pass.

- [ ] **Step 7: Commit.**

```bash
git add app/src/main/kotlin/com/omnitome/app/di app/src/main/kotlin/com/omnitome/app/OmnitomeApplication.kt app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt app/src/test/kotlin/com/omnitome/app/di
git commit -m "feat: route remote operations across connection registry"
```

### Task 7: Extend Room index storage for library labels and combined filters

**Files:**
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexLibraryEntity.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexLibraryDao.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexDao.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndex.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepository.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryFactory.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryRepository.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/CatalogDao.kt`
- Create: `data/local/src/test/kotlin/com/omnitome/data/local/CombinedSourceIndexRepositoryTest.kt`
- Modify: `data/local/src/androidTest/kotlin/com/omnitome/data/local/db/DatabaseMigrationTest.kt`
- Modify: `data/local/src/androidTest/kotlin/com/omnitome/data/local/db/SourceIndexPersistenceTest.kt`

**Interfaces:**
- Add `SourceIndexLibraryEntity(connectionId, userId, libraryId, name, enabled, discoveredAtMs)` with composite key `(connectionId, userId, libraryId)`; `enabled` is a reconciled projection of `RemoteConnectionConfig.enabledLibraryIds`, not a second configuration authority.
- Add public `data class IndexedSourceBook(val summary: SourceBookSummary, val connectionName: String, val libraryName: String)` and `RemoteLibraryIndex.observe(filter, query, offset, limit): Flow<List<IndexedSourceBook>>`.
- Add `replaceLibraryMetadata(account, library, connectionName, enabled)` and `setLibraryEnabled(key, enabled)` for the projection; callers update DataStore enabled IDs first and then reconcile Room. Retain `replaceLibrary`’s atomic book/sync behavior.
- Add `LocalLibraryRepository.observeSourceBookIds(): Flow<Set<String>>` and `observeSourceBookIds(connectionId): Flow<Set<String>>`, both derived from catalog rows rather than ViewModel memory.

- [ ] **Step 1: Write migration and persistence tests.** Verify schema 8→9 preserves all existing rows, creates the label table, isolates identical IDs by account/library, atomically replaces books plus sync marker, searches all approved fields, and removes only one account’s index rows.
- [ ] **Step 2: Add the library metadata table and Room migration.** Update `@Database(version = 9)`, export schema 9, add indexes for enabled/filter queries, and register `MIGRATION_8_9` in `OmnitomeDatabase.create`.
- [ ] **Step 3: Implement deterministic combined queries.** Join books to library metadata, include only enabled libraries, apply All/Connection/Library filters, escape `%` and `_`, order by normalized title then connection/library/item IDs, and use `LIMIT/OFFSET` for UI pages.
- [ ] **Step 4: Implement metadata replacement and account cleanup transactions.** Discovered labels update independently from book rows; disabling a library excludes it from combined results while retaining its index.
- [ ] **Step 5: Add source-ID Flow queries to the local catalog repository and update existing imported-state consumers.** Imported markers must remain correct across restarts and across multiple connections.
- [ ] **Step 6: Run local unit and migration/instrumentation tests.**

Run: `./gradlew :data:local:test :data:local:connectedDebugAndroidTest --console=plain`

Expected: repository/search unit tests and migration/source-index instrumentation tests pass.

- [ ] **Step 7: Commit.**

```bash
git add data/local/src/main/kotlin data/local/src/test data/local/src/androidTest data/local/schemas
git commit -m "feat: index enabled books across remote libraries"
```

### Task 8: Refresh all enabled libraries and expose combined catalog state

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncer.kt`
- Create: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibrarySyncCoordinator.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModel.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncerTest.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModelTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibrarySyncCoordinatorTest.kt`

**Interfaces:**
- Change sync fetch to `suspend (account: SourceAccount, libraryId: String, page: Int) -> Result<SourcePage>` so it cannot capture an active server.
- `RemoteLibrarySyncCoordinator.refresh(keys: Set<RemoteLibraryKey>, force: Boolean): Result<RefreshReport>` coalesces duplicate keys, caps app-wide concurrency at two libraries, and reports per-library success/failure.
- `RemoteLibraryUiState` contains `connections`, `libraries`, `filter`, paged `books`, `searchQuery`, imported IDs, and per-library sync status; it no longer has one `selectedLibraryId` or one global remote account.

- [ ] **Step 1: Update syncer tests.** Add account-aware fetch assertions, repeated cursor/page protection, page-cap failure, cancellation without writes, and preservation of the last good index on mid-sync failure.
- [ ] **Step 2: Implement the refresh coordinator.** Determine missing/stale libraries using the existing 24-hour rule, refresh enabled libraries on entry, refresh only filtered libraries for manual Refresh, cap concurrency at two, and ignore cancellation as a user error.
- [ ] **Step 3: Rewrite ViewModel flows around `RemoteBrowseFilter`.** Observe combined index pages, debounce trimmed search about 250 ms, reset invalid filters to All, retain cached rows through connection failures, and recompute imported IDs from the catalog Flow.
- [ ] **Step 4: Add lifecycle guards.** A connection generation and enabled-library check must be validated before index publication; library disable/removal cancels only its own work.
- [ ] **Step 5: Update ViewModel tests.** Cover All/connection/library filters, two-server identical IDs, fresh/stale/never-synced libraries, partial failures, manual retry, connection removal, imported markers, and query propagation.
- [ ] **Step 6: Run focused app tests.**

Run: `./gradlew :app:testDebugUnitTest --tests '*RemoteLibrary*Test' --console=plain`

Expected: syncer, coordinator, ViewModel, and existing remote UI logic tests pass.

- [ ] **Step 7: Commit.**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/remote app/src/test/kotlin/com/omnitome/app/ui/remote
git commit -m "feat: refresh and browse combined remote indexes"
```

### Task 9: Route offline downloads by source account

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/download/DownloadCoordinator.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/download/DownloadWorker.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/download/DownloadForegroundService.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/download/DownloadTransferJobService.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/download/DownloadCoordinatorTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/download/MultiSourceDownloadRoutingTest.kt`

**Interfaces:**
- Change `DownloadCoordinator` constructor dependency to `backendProvider: (SourceAccount) -> RemoteDownloadBackend?`.
- `enqueue(book, policy)` obtains `book.sourceRef.account`; `runOnce(bookId)` obtains the account from the durable book row before selecting a backend.
- Download error text must use provider display name without hardcoding Audiobookshelf.

- [ ] **Step 1: Add failing routing tests.** Queue books from two accounts, restart with both backends, verify each transfer calls only its account backend, and verify an expired account marks only its own download Needs sign-in.
- [ ] **Step 2: Implement account-keyed backend lookup.** Keep serialized complete-book transfers, existing checkpoints, validators, 256 MB reserve, file verification, and generation invalidation unchanged.
- [ ] **Step 3: Update worker/service scheduling and queued-job restoration.** A queued job must resolve its own backend after process death; scheduling one account must not require another account to be connected.
- [ ] **Step 4: Verify offline eligibility.** `AppContainer.restoreLastBook` and playback startup use a verified offline manifest or the book’s source-account eligibility; they do not use one global `isConnected` flag.
- [ ] **Step 5: Run download tests.**

Run: `./gradlew :app:testDebugUnitTest --tests '*DownloadCoordinatorTest' --tests '*MultiSourceDownloadRoutingTest' --console=plain`

Expected: existing download behavior and new multi-account routing tests pass.

- [ ] **Step 6: Commit.**

```bash
git add app/src/main/kotlin/com/omnitome/app/download app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt app/src/test/kotlin/com/omnitome/app/download
git commit -m "feat: route offline transfers by remote account"
```

### Task 10: Add source-management and Plex setup UI

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/connection/ConnectionViewModel.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/connection/ConnectionScreen.kt`
- Create: `app/src/main/kotlin/com/omnitome/app/ui/connection/RemoteSourcesScreen.kt`
- Create: `app/src/main/kotlin/com/omnitome/app/ui/connection/RemoteSourcesViewModel.kt`
- Create: `app/src/main/kotlin/com/omnitome/app/ui/connection/PlexAuthorizationLauncher.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/navigation/OmnitomeApp.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/connection/ConnectionScreenTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/ui/connection/RemoteSourcesViewModelTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/ui/connection/PlexAuthorizationLauncherTest.kt`

**Interfaces:**
- `RemoteSourcesViewModel` exposes source rows, add-source state, library checkbox state, removal preview, and actions `addAudiobookshelf`, `startPlex`, `selectPlexServer`, `setLibraryEnabled`, `rename`, `reconnect`, and `remove`.
- `PlexAuthorizationLauncher` is injected into the ViewModel and has `open(url)` plus `awaitReturnOrCancellation()`; production launches the system browser, tests use a fake.

- [ ] **Step 1: Write UI logic tests.** Assert the list shows provider/label/enabled count/status, Add source leaves existing rows intact on cancellation/failure, and removal confirmation describes incomplete-transfer deletion versus retained verified offline books.
- [ ] **Step 2: Implement Audiobookshelf add flow.** Preserve the existing endpoint/username/password/cleartext policy, add a display-name field, discover libraries after login, and save only explicitly enabled libraries.
- [ ] **Step 3: Implement Plex browser flow.** Open the authorization URL, poll through the injected auth seam, show accessible servers, allow one or more server selections, validate endpoint identity, and show only music libraries for checkbox selection.
- [ ] **Step 4: Implement source management UI and navigation.** Replace the singleton Audiobookshelf settings section with a Remote sources list; keep Browse remote library available when at least one source is enabled or cached.
- [ ] **Step 5: Add accessibility and user-facing error copy.** Distinguish Needs sign-in, unreachable, disabled, and stale index states; do not expose tokens or raw server responses.
- [ ] **Step 6: Run connection/settings tests.**

Run: `./gradlew :app:testDebugUnitTest --tests '*ConnectionScreenTest' --tests '*RemoteSourcesViewModelTest' --tests '*PlexAuthorizationLauncherTest' --console=plain`

Expected: existing connection form tests and new multi-source/Plex setup tests pass.

- [ ] **Step 7: Commit.**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/connection app/src/main/kotlin/com/omnitome/app/ui/settings app/src/main/kotlin/com/omnitome/app/ui/navigation app/src/main/AndroidManifest.xml app/src/main/res/values/strings.xml app/src/test/kotlin/com/omnitome/app/ui/connection
git commit -m "feat: manage multiple remote sources"
```

### Task 11: Build the combined remote browser UI

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModel.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreenTest.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModelTest.kt`

**Interfaces:**
- The screen consumes the combined `RemoteLibraryUiState` from Task 8 and never calls a provider directly.
- Filter controls emit `RemoteBrowseFilter.All`, `Connection(connectionId)`, or `Library(RemoteLibraryKey)`; import callbacks continue to pass the complete `SourceBookRef`.

- [ ] **Step 1: Add screen logic tests.** Cover All libraries, server/library filter labels, stale/partial/never-indexed/error states, empty library versus no matches, persistent imported markers, and server/library labels on each card.
- [ ] **Step 2: Implement filter and source labels.** Add a combined filter selector, grouped server/library choices, and a visible origin line on each book card.
- [ ] **Step 3: Replace Load more with indexed paging and refresh status.** Use offset/limit pages, show cached results immediately, display per-library refresh errors, and make Refresh affect the current filter.
- [ ] **Step 4: Preserve import/cover behavior.** Covers and imports route using `SourceBookRef`; a connection switch cannot make a request use another source’s credentials.
- [ ] **Step 5: Run remote UI tests.**

Run: `./gradlew :app:testDebugUnitTest --tests '*RemoteLibraryScreenTest' --tests '*RemoteLibraryViewModelTest' --console=plain`

Expected: combined browsing, filter, search, refresh, import, cover, and error-state tests pass.

- [ ] **Step 6: Commit.**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/remote app/src/test/kotlin/com/omnitome/app/ui/remote
git commit -m "feat: browse and search all enabled remote libraries"
```

### Task 12: Complete lifecycle cleanup, migration verification, and end-to-end acceptance

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionRegistry.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/ConnectionStore.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/di/RemoteRemovalLifecycleTest.kt`
- Create: `app/src/test/kotlin/com/omnitome/app/di/RemoteRestoreEligibilityTest.kt`
- Modify: `README.md`
- Create: `docs/superpowers/plans/plex-multi-source-verification.md`

**Interfaces:**
- Removal lifecycle test doubles expose `preserveCompletedForAccount`, catalog deletion, index deletion, artwork cleanup, session close, and scheduler cancellation so ordering and account scope are observable.
- Verification report records local test commands separately from live Plex/Audiobookshelf protocol and selected-device results.

- [ ] **Step 1: Write removal and restore tests.** Remove connection C while A plays and B indexes; assert only C jobs, incomplete downloads, index rows, artwork, and remote-only catalog entries are removed. Remove C while its verified offline book plays; assert playback/files/records remain. Restore with C credentials missing; assert cached state remains and A/B restore normally.
- [ ] **Step 2: Implement cleanup ordering and generation invalidation.** Cancel entry work, close only its sessions, preserve completed offline books, remove incomplete transfers and index/artwork/config data, then publish state without C. Reject late cover/index/media responses.
- [ ] **Step 3: Verify configuration migration interruption and restart.** Exercise interruption before credential copy, after credential copy, and after config publication; ensure retry is idempotent and legacy singleton data is retired only after the new document is durable.
- [ ] **Step 4: Run the full local validation suite.**

Run: `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain`

Expected: build, JVM tests, and lint pass.

- [ ] **Step 5: Run the local E2E parser tests and selected-device journey.**

Run: `python3 -m unittest discover -s tools/e2e -p 'test_*.py'`

Then, on an explicitly selected disposable device, exercise two Audiobookshelf sources and two Plex sources with identical IDs, offline combined search, filter changes, playback while browsing another server, process death, expired credentials, queue/restart downloads, and connection removal. Record protocol/device outcomes in `docs/superpowers/plans/plex-multi-source-verification.md`; do not commit credentials or audio.

- [ ] **Step 6: Update product documentation.** Replace the README’s one-account/selected-library limitations with multi-source configuration, combined browsing, Plex album/track organization, cleanup semantics, and the verified limitations from the report.
- [ ] **Step 7: Commit the integration and verification documentation.**

```bash
git add app/src/main data/local/src/main data/remote/src/main README.md docs/superpowers/plans/plex-multi-source-verification.md
git commit -m "docs: verify plex multi-source integration"
```

## Self-review checklist

- [ ] Every singleton connection, token, resolver, and download-backend use has a registry/account-scoped replacement.
- [ ] Existing source IDs and offline manifests remain stable through migration.
- [ ] Combined index queries retain account/library isolation and do not clear good data on failure.
- [ ] Plex auth, server discovery, album mapping, direct playback, range downloads, and permission errors have sanitized tests before live verification.
- [ ] Playback sessions close through their owning resolver, even when another server is being browsed or has a colliding session ID.
- [ ] Settings, browser filters, labels, imported markers, and removal confirmation match the approved design.
- [ ] No plan step contains an unresolved placeholder; every referenced interface is introduced before a later task consumes it.

# Audiobookshelf Implementation Plan

> **For agentic workers:** Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Connect one Audiobookshelf account, browse an audiobook library, and directly stream books with secure authentication and local resume.

**Architecture:** Add `:data:remote` behind source/resolution contracts in `:core:model`. Keep Room as metadata/progress storage and ExoPlayer in the playback service; resolve authenticated resources at request time through an Application-provided service dependency.

**Tech Stack:** Existing Kotlin/Compose/Media3/Room/DataStore toolchain; Android Keystore AES-GCM; OkHttp with its matching MockWebServer for transport tests. Pin a compatible OkHttp release in the version catalog during Task 1. Use explicit DTO parsing and existing coroutine conventions.

## Global constraints

- Follow [the design](../specs/2026-09-11-audiobookshelf-design.md). Implementation began after the planning/spec checkpoint was approved; keep the plan checkboxes and Git history current.
- Android only: retain compile/target SDK 37, min SDK 24, JDK 25 daemon and Java 17 bytecode, and current pinned dependencies except the new transport/test libraries.
- One server/account; audiobook direct play only; progress saved on this device only. No audio downloads, server progress synchronization, OIDC/Cloudflare Access integration, or other providers.
- No secrets in catalog, logs, MediaItems, URLs, or fixtures. System TLS validation; explicit HTTP acknowledgement; request origin/prefix isolation.
- Git baseline is `359fe07`, verification ledger commit is `c08ef6e`. Commit each independently verified task with a descriptive message. Preserve local files and generated evidence; do not publish or push without direction.
- Use apply_patch for edits. Coordinate Gradle/device execution. Always install the intended APK before E2E: a stale AVD APK caused a false failure during the prior continuation.

## Shared interface and file map

Create these contracts in `core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt`. DTOs must never embed credentials:

```kotlin
data class SourceAccount(val connectionId: String, val userId: String)
data class SourceBookRef(val account: SourceAccount, val libraryId: String, val itemId: String)
data class SourcePartRef(val book: SourceBookRef, val audioFileId: String)
data class SourceLibrary(val id: String, val name: String)
data class SourceBookSummary(val ref: SourceBookRef, val title: String, val author: String?)
data class SourcePage(val items: List<SourceBookSummary>, val nextPage: Int?)
interface BookSource {
    suspend fun libraries(): List<SourceLibrary>
    suspend fun books(libraryId: String, page: Int): SourcePage
    suspend fun book(ref: SourceBookRef): Book
}
```

`SourcePartRef` is the persisted reference. Extend `PlaybackResource` with a reference-backed variant; remove its universal URI requirement and narrow URI access to local/legacy variants. `ResourceCodec` must not serialize credentials. Reject unsupported legacy authenticated remote rows safely; no shipped remote importer currently creates them.

`data/remote/src/main/kotlin/com/omnitome/data/remote/` owns `ServerAddress.kt`, `ConnectionStore.kt`, `TokenStore.kt`, `KeystoreTokenStore.kt`, `AudiobookshelfClient.kt`, `TokenCoordinator.kt`, `AudiobookshelfSource.kt`, `AudiobookshelfMapper.kt`, `RemotePlaybackResolver.kt`, and `RemoteArtworkCache.kt`.

`playback/.../RemotePlaybackDependencies.kt` defines the Application/service dependency contract. Its resolver exposes `suspend fun openBook(ref: SourceBookRef): ResolvedSession`, `suspend fun closeSession(id: String)`, and byte-request resolution using a `SourcePartRef`. `ResolvedSession` includes session ID and ordered part references/durations; authenticated transport remains private to the resolver. No token-bearing values cross the media-session boundary.

`app/.../ui/connection/` contains the connection screen/ViewModel. `app/.../di/RemoteConnectionCoordinator.kt` owns account switching/disconnect orchestration. Existing library/details/player routes consume these contracts.

## Task 1: Verify protocol and establish URL policy

Files: create `data/remote/build.gradle.kts`, `data/remote/src/main/AndroidManifest.xml`, `ServerAddress.kt`; update `settings.gradle.kts`, `gradle/libs.versions.toml`; create `data/remote/src/test/kotlin/com/omnitome/data/remote/ServerAddressTest.kt` and sanitized fixtures under `data/remote/src/test/resources/audiobookshelf/`.

- [x] Pin the tested Audiobookshelf release and source commit. Inspect matching auth, library, item, session creation/close, and file-range handlers plus the official mobile client. Record exact endpoints/headers/response fields in `docs/superpowers/plans/audiobookshelf-protocol.md`; include fixture provenance and direct-play capability selection. Do not infer current behavior from the legacy docs.
- [x] Add the remote Android library with min SDK/Java targets matching `data/local`, coroutine and model dependencies, and a pinned compatible OkHttp/MockWebServer pair. Verify resolution without upgrading existing libraries.
- [x] Write URL-policy cases before implementing parsing. Representative contract:

```kotlin
assertEquals("https://books.example/abs/", ServerAddress.parse("books.example/abs").baseUrl)
assertFailsWith<IllegalArgumentException> { ServerAddress.parse("https://user:pass@books.example/") }
assertFalse(ServerAddress.parse("https://books.example/abs/").allows("https://evil.example/audio"))
assertFalse(ServerAddress.parse("https://books.example/abs/").allows("https://books.example/admin"))
```

- [x] Implement `ServerAddress.parse(input: String)`, `baseUrl: String`, and `allows(url: String): Boolean` using parsed URL components. Cover IPv6, ports, prefix escaping, fragments/query rejection, traversal, scheme-relative URLs, and redirect limits. Represent HTTP acknowledgement in connection configuration and enforce it before sending credentials.
- [x] Run `./gradlew :data:remote:testDebugUnitTest --console=plain`; check failing tests before policy implementation and passing results afterward. Commit `feat: define Audiobookshelf endpoint policy`.

## Task 2: Encrypted JWT login and refresh

Files: create `TokenStore.kt`, `KeystoreTokenStore.kt`, `ConnectionStore.kt`, `TokenCoordinator.kt`, `AudiobookshelfClient.kt`; tests `TokenCoordinatorTest.kt`, `AudiobookshelfClientTest.kt`, and Android `KeystoreTokenStoreTest.kt` in corresponding module test roots.

Interfaces: `TokenStore.read(): TokenPair?`, `write(pair: TokenPair)`, `clear()`; `TokenCoordinator.login(username: String, password: String)`, `authorizedRequest(...)`, `disconnect()`. `TokenPair` is an internal secret container with redacted `toString`; write access/refresh tokens atomically. Request execution must carry explicit idempotency/retry eligibility.

- [x] Add MockWebServer tests: login requests modern tokens; concurrent expired requests trigger one refresh; rotated pair replaces both values; second 401 stops; 403 never refreshes; timeout preserves credentials; malformed/HTML responses produce sanitized errors; login and uncertain session POSTs are not replayed.
- [ ] Implement the verified mobile JWT flow, bounded retry rules, expiry scheduling, and coroutine cancellation. Use headers for tokens; prohibit body/header logging and automatic unvalidated redirects. The current implementation has proactive expiry refresh and bounded redirects; request-cancellation runtime validation remains open.
- [x] Implement AES-GCM storage with fresh nonce, Keystore key and atomic private no-backup file replacement. Add instrumented tests for round-trip, corruption, key deletion, and ciphertext replacement. Passwords are never persisted. Runtime instrumentation is compiled but awaits a connected Android device.
- [ ] Verify all token tests and Android storage tests; scan fixtures/log assertions for sensitive values. Commit `feat: add secure Audiobookshelf authentication`.

## Task 3: Catalog references and metadata mapping

Files: create `SourceContracts.kt`, `AudiobookshelfSource.kt`, `AudiobookshelfMapper.kt`; modify `Book.kt`, `PlaybackResource.kt`, `ResourceCodec.kt`, `BookEntity.kt`, `BookPartEntity.kt`, `CatalogMapper.kt`, `CatalogDao.kt`, `OmnitomeDatabase.kt`, and `LocalLibraryRepository.kt` under their existing module roots. Add `AudiobookshelfMapperTest.kt`, `SourceIdentityTest.kt`, and a Room migration Android test; export schema 3 alongside schema 2.

- [x] Add mapping fixtures for a single M4B with chapters, multipart book, missing cover, invalid duration, inaccessible/empty library, and paginated results. Verify identity does not depend on endpoint spelling or stream URL; two accounts with the same item ID must not collide.
- [x] Implement the exact BookSource interfaces above. Preserve track order, stable audio-file identifiers, and checked seconds-to-milliseconds conversion. Return errors for empty/unplayable books rather than inventing durations.
- [x] Add nullable source fields with a v2→v3 migration; reference-backed resources use serialized identity without credentials. Add catalog methods to save a selected source book transactionally and delete records for one SourceAccount only.
- [ ] Test migration with the exported v2 schema: local IDs, part coordinates, progress, and permissions remain usable. Test metadata refresh preserves stable-part progress and changed-part fallback rules. Fix older header serialization so authenticated remote data cannot enter new catalog writes.
- [ ] Run model/data/remote tests plus Android migration tests. Commit `feat: persist remote book identity and metadata`.

## Task 4: Service-owned authenticated direct playback

Files: create `RemotePlaybackDependencies.kt` and `RemotePlaybackResolver.kt`; modify `PlaybackService.kt`, `MediaItems.kt`, `PlaybackController.kt`, `OmnitomeApplication.kt`, `AppContainer.kt`, and app/playback module dependencies. Add `RemotePlaybackResolverTest.kt` and Android playback integration tests.

Implementation checkpoint: direct-play session negotiation, explicit transcode rejection,
origin/prefix-checked media routes, service custom-command handoff, an OkHttp-backed Media3
data-source seam, account-driven resolver assignment, one-cycle expiry recovery, and secure
account-scoped cover caching are implemented. Device streaming and full fixture/instrumentation
validation remain open below.

- [ ] Add tests for direct-play session mapping, unsupported transcode responses, byte ranges, malicious media URLs/redirects, missing files, token expiry, session-resource expiry, account mismatch, and bounded recovery. Assert captured requests never send Authorization to a second origin.
- [x] Implement session open/close and source-reference byte resolution. Configure Media3 with a request-scoped transport that applies URL policy and refreshed credentials at open time. Keep local content URI data sources working. Marshal required service dependencies through the Application contract, never a ViewModel.
- [x] Preserve part/offset, pause/play intent and speed when rebuilding an expired resource. Stop retrying after one recovery cycle and expose actionable Retry/login state. Close sessions best-effort on replacement/stop/disconnect; do not send progress sync.
- [ ] Test Activity recreation while streaming and process restart to paused resume. Verify no secret appears in MediaItem extras, metadata, or catalog; validate restricted controller access for source-backed requests.
- [ ] Run streaming fixture integration and existing local tests. Commit `feat: stream authenticated Audiobookshelf books`.

## Task 5: Authenticated artwork and account cleanup

Files: create `RemoteArtworkCache.kt`, `RemoteConnectionCoordinator.kt`; modify `AppContainer.kt`, `CoverImage.kt`, `MediaItems.kt`, existing `file_paths.xml` and backup rules if needed. Add remote-artwork and disconnect integration tests.

- [ ] Test cover requests use the configured account, invalid URLs fail before credentials are attached, and no token appears in the resulting cached URI. Test bounded download size, failed image fallback, and interrupted writes.
- [x] Implement private cached covers keyed by account/item/version; use atomic writes and scoped cache eviction. Provide readable notification artwork through verified URI grants or bytes.
- [x] Implement serialized disconnect/account replacement: checkpoint, stop affected playback, cancel timer/requests, close session best-effort, clear secrets, then delete that account's remote metadata/progress/covers. Preserve local books. Prevent late responses from restoring disconnected account state.
- [ ] Verify notification artwork using SystemUI on Android and disconnect during active playback. Commit `feat: manage remote artwork and connection cleanup`.

## Task 6: Connection, library selection, browsing and play

Files: create `app/.../ui/connection/ConnectionScreen.kt` and `ConnectionViewModel.kt`; modify `SettingsScreen.kt`, `SettingsViewModel.kt`, `LibraryScreen.kt`, `LibraryViewModel.kt`, `BookDetailsViewModel.kt`, `OmnitomeApp.kt`, `AppContainer.kt`, `ViewModelFactories.kt`, and the app manifest/network policy. Add ViewModel tests and Compose/device UI coverage.

- [ ] Test connect/loading/error/library-selection transitions, duplicate submits, cancelled pagination, account changes, empty libraries, loaded-results search, and source switching. Verify local-only progress disclosure and explicit HTTP acknowledgement.
- [x] Add URL/username/password form, local/server selector, library selection and paginated browser using existing theme/accessibility conventions. Clear password after request completion. Distinguish network/TLS/auth/proxy/version/permission errors with bounded UI messages.
- [x] On remote Play, fetch and persist selected metadata, resolve a session, then load the existing player. Update restore logic to recognize source-backed records without triggering unexpected network playback on startup. Keep an active service session intact.
- [x] Ensure global/local removal actions never call server deletion APIs and confirm disconnect consequences. UI matrix coverage remains open for small screens, large text, dark mode and both navigation modes.
- [x] Compile the app and commit `feat: add Audiobookshelf connection and browsing`; app/UI tests remain open below.

## Task 7: Integrated verification and delivery record

Files: update `README.md`, `.github/workflows/android.yml`, `tools/e2e/run_e2e.py` if selectors require changes; add `docs/superpowers/plans/audiobookshelf-verification.md` with exact commands, server version, results, and remaining runtime gates.

- [ ] Run `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain` and `python3 -m unittest discover -s tools/e2e -p 'test_*.py'`. Run the new instrumentation tests on an explicitly selected disposable device.
- [ ] Install the just-built APK, then run the local harness with explicit serial and reset consent only on disposable test state. Require all 22 local checks to pass.
- [ ] Run remote login→library→book→play→seek→pause→restart→resume using a controlled account/fixture server. Test refreshed JWT, interrupted network, resource expiry, account disconnect, path prefix, HTTPS proxy and acknowledged HTTP. Record separate evidence for actual Tunnel/Tailscale paths if available; lack of those services must not be reported as tested.
- [ ] Review implementation against every spec requirement, with special attention to origin isolation, Room secret exclusion, refresh races, notification access, and local playback regressions. Resolve important findings before completion.
- [ ] Update README with supported tested server release, connection instructions, unsupported external login barriers, local progress behavior, test commands, and actual validation limits. Commit `docs: record Audiobookshelf verification and support boundaries`.

## Plan self-review

Spec coverage: endpoint policy and compatibility→Task 1; JWT/storage→Task 2; stable identity/migration/pagination→Task 3; service playback/recovery/session ownership→Task 4; artwork/disconnect→Task 5; UX/errors→Task 6; acceptance and support claims→Task 7. Protocol pinning is an explicit first execution task because the configured server version is not established. No execution task is complete, and no remote code or infrastructure change is implied by this planning document.

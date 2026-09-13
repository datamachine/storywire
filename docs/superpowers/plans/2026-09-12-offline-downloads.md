# Audiobookshelf Offline Downloads Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (\`- [ ]\`) syntax for tracking.

**Goal:** Add explicit, resumable, complete-book Audiobookshelf downloads that persist across process death, play locally without an account, and expose clear download controls and storage state in the app.

**Architecture:** Keep the catalog \`Book\` and \`PlaybackResource.Source\` identity unchanged. Room owns durable download state and immutable manifest snapshots; a private no-backup file store owns \`.part\` and published audio files; a remote streaming transport owns authenticated/range-aware HTTP; an app-scoped coordinator serializes one whole-book transfer at a time. Playback receives an optional local resolver and chooses a verified complete local manifest before opening a remote session.

**Tech Stack:** Kotlin, coroutines/Flow, Room migrations, OkHttp streaming, Media3, Jetpack Compose, Android foreground transfer service with API 34+ user-initiated transfer jobs and API 24–33 WorkManager fallback.

## Global Constraints

- Downloads are explicit complete whole-book transfers; no automatic downloads, transcoding, export, partial offline playback, automatic eviction, or server progress sync in V1.
- Wi-Fi/unmetered is the default policy; a job may explicitly allow metered data. Only one book/file transfer runs at a time.
- Download data lives in app-private no-backup storage, never cache; tokens, passwords, manifests, job arguments, URLs, and logs must not contain credentials.
- Every downloaded part is written to \`.part\`, checkpointed durably, validated, and atomically renamed before the book becomes \`Downloaded\`.
- Resume uses \`Range\` plus \`If-Range\` with a strong ETag or Last-Modified; a mismatched validator invalidates the partial file, \`200\` restarts, and \`416\` revalidates.
- HTTP policy is one 401 refresh/retry, 403 terminal, bounded 5xx/network retries, and cancellation closes the response and leaves a resumable checkpoint.
- Playback order is local file first, then complete offline manifest, then authenticated remote stream; offline playback must not require a token or account.
- Download generation fencing prevents stale jobs from publishing or deleting newer manifests.

---

### Task 1: Add durable download model, Room schema, and private file store

**Files:**
- Create: \`core/model/src/main/kotlin/com/omnitome/model/OfflineDownload.kt\`
- Create: \`core/model/src/test/kotlin/com/omnitome/model/OfflineDownloadTest.kt\`
- Create: \`data/local/src/main/kotlin/com/omnitome/data/local/db/DownloadBookEntity.kt\`
- Create: \`data/local/src/main/kotlin/com/omnitome/data/local/db/DownloadPartEntity.kt\`
- Create: \`data/local/src/main/kotlin/com/omnitome/data/local/db/DownloadDao.kt\`
- Create: \`data/local/src/main/kotlin/com/omnitome/data/local/OfflineDownloadRepository.kt\`
- Create: \`data/local/src/main/kotlin/com/omnitome/data/local/OfflineDownloadFileStore.kt\`
- Modify: \`data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt\`
- Modify: \`data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryFactory.kt\`
- Modify: \`data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryRepository.kt\`
- Test: \`data/local/src/androidTest/kotlin/com/omnitome/data/local/db/OfflineDownloadMigrationTest.kt\`
- Test: \`data/local/src/androidTest/kotlin/com/omnitome/data/local/db/OfflineDownloadPersistenceTest.kt\`
- Create: \`data/local/src/test/kotlin/com/omnitome/data/local/OfflineDownloadFileStoreTest.kt\`

**Interfaces:**
- \`OfflineDownloadState\` values are \`QUEUED\`, \`WAITING_FOR_WIFI\`, \`DOWNLOADING\`, \`PAUSED\`, \`NEEDS_SIGN_IN\`, \`FAILED\`, \`VERIFYING\`, \`DOWNLOADED\`, and \`REMOVING\`.
- \`OfflineNetworkPolicy\` is \`UNMETERED\` or \`ANY\`.
- \`OfflineDownload\` contains \`bookId\`, \`accountConnectionId\`, \`generation\`, state, policy, byte/part totals, sanitized error category, and timestamps.
- \`OfflineDownloadPart\` contains \`bookId\`, generation, stable source part ID, order, expected byte length, source validator fields, relative published path, durable byte count, completion flag, and SHA-256.
- \`OfflineDownloadRepository\` exposes \`observeDownloads()\`, \`observeDownload(bookId)\`, \`createManifest(book, generation, policy)\`, \`download(bookId)\`, \`parts(bookId)\`, \`updateState(bookId, generation, state, errorCategory, errorMessage)\`, \`updatePartProgress(bookId, partId, generation, bytes, etag, lastModified)\`, \`publishPart(bookId, partId, generation, sha256)\`, \`remove(bookId)\`, \`localParts(bookId)\`, and \`reconcileFiles()\`.
- \`OfflineDownloadFileStore\` exposes deterministic private paths, append/read/write checkpoint operations, atomic \`publishPart\`, \`deleteBook\`, \`fileUri\`, \`publishedGenerations(bookId)\`, and \`availableBytes()\`.

- [ ] **Step 1: Write the failing state-machine test**

~~~kotlin
@Test
fun downloadedRequiresEveryManifestPartToBeComplete() {
    val manifest = OfflineDownloadManifest(
        bookId = "book",
        generation = "generation-a",
        parts = listOf(
            OfflineDownloadPart("book", "generation-a", "part-1", 0, 10L, null, null, "0.mp3", 10L, true, "sha"),
            OfflineDownloadPart("book", "generation-a", "part-2", 1, 20L, null, null, "1.mp3", 19L, false, null),
        ),
    )

    assertFalse(manifest.isComplete)
}
~~~

- [ ] **Step 2: Run the focused test and verify the missing model fails**

Run: \`./gradlew :core:model:test --tests '*OfflineDownloadTest' --console=plain\`

Expected: FAIL because the offline download model does not exist.

- [ ] **Step 3: Add the state, manifest, and repository value types**

~~~kotlin
enum class OfflineDownloadState {
    QUEUED, WAITING_FOR_WIFI, DOWNLOADING, PAUSED, NEEDS_SIGN_IN, FAILED, VERIFYING, DOWNLOADED, REMOVING
}
enum class OfflineNetworkPolicy { UNMETERED, ANY }

data class OfflineDownloadPart(
    val bookId: String, val generation: String, val sourcePartId: String, val order: Int,
    val expectedBytes: Long?, val etag: String?, val lastModified: String?,
    val relativePath: String, val bytesDownloaded: Long, val complete: Boolean, val sha256: String?,
)

data class OfflineDownloadManifest(
    val bookId: String, val generation: String, val parts: List<OfflineDownloadPart>,
) {
    val isComplete: Boolean get() = parts.isNotEmpty() && parts.all { it.complete && it.sha256 != null }
}
~~~

- [ ] **Step 4: Run the focused model tests and refactor only after green**

Run: \`./gradlew :core:model:test --tests '*OfflineDownloadTest' --console=plain\`

Expected: PASS.

- [ ] **Step 5: Write the failing Room persistence and migration tests**

~~~kotlin
@Test
fun manifestAndProgressSurviveRoomReload() = runTest {
    repository.createManifest(book, "generation-a", OfflineNetworkPolicy.UNMETERED)
    repository.updatePartProgress("book", "part-1", "generation-a", 512L, "etag-a", null)
    assertEquals(512L, repository.parts("book").single().bytesDownloaded)
}

@Test
fun migratesVersionFiveWithoutLosingCatalog() {
    helper.createDatabase("migration.db", 5).apply { close() }
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), OmnitomeDatabase::class.java,
    )
    helper.runMigrationsAndValidate(
        "migration.db", 6, true, OmnitomeDatabase.MIGRATION_5_6,
    ).close()
}
~~~

- [ ] **Step 6: Run the Android tests and verify they fail for missing tables/API**

Run: \`./gradlew :data:local:connectedDebugAndroidTest --tests '*OfflineDownload*' --console=plain\`

Expected: FAIL because the download entities, DAO, migration, and repository are not present.

- [ ] **Step 7: Implement the Room entities and DAO**

Use \`download_books\` keyed by \`bookId\` and \`download_parts\` keyed by \`(bookId, sourcePartId)\`, with foreign-key cascade to \`books\`. Store only source coordinates, generated paths, validators, counters, and sanitized error strings; do not store URLs or tokens.

~~~kotlin
@Query("SELECT * FROM download_books ORDER BY updatedAtMs DESC")
fun observeDownloads(): Flow<List<DownloadBookEntity>>

@Query("SELECT * FROM download_parts WHERE bookId = :bookId ORDER BY partIndex")
suspend fun parts(bookId: String): List<DownloadPartEntity>

@Query("UPDATE download_parts SET bytesDownloaded = :bytes, etag = :etag, lastModified = :lastModified WHERE bookId = :bookId AND sourcePartId = :partId AND generation = :generation")
suspend fun updatePartProgress(
    bookId: String, partId: String, generation: String, bytes: Long,
    etag: String?, lastModified: String?,
)
~~~

- [ ] **Step 8: Add migration 5→6 and export schema version 6**

Create both tables, indices for \`state\` and \`bookId\`, and the foreign key to \`books\`; register \`MIGRATION_5_6\` in \`OmnitomeDatabase.create\`.

- [ ] **Step 9: Implement repository mapping, no-backup file paths, and atomic publication**

Use \`context.noBackupFilesDir/offline-audio/<bookId>/<generation>/\`. Sanitize IDs to generated path segments, write \`<order>.part\`, flush the file descriptor at checkpoints, verify SHA-256, then rename to \`<order>.audio\` and update Room in one coordinator-controlled publication step. \`reconcileFiles()\` removes orphan generations and marks missing published files incomplete.

- [ ] **Step 10: Run focused JVM and connected tests**

Run: \`./gradlew :core:model:test :data:local:testDebugUnitTest :data:local:connectedDebugAndroidTest --console=plain\`

Expected: PASS, including migration from schema 5 and restart-safe byte counters.

- [ ] **Step 11: Commit the durable storage slice**

~~~bash
git add core/model data/local docs/superpowers/plans/2026-09-12-offline-downloads.md
git commit -m "feat: persist offline download manifests"
~~~

### Task 2: Add authenticated streaming and resumable Audiobookshelf transfer

**Files:**
- Modify: \`data/remote/src/main/kotlin/com/omnitome/data/remote/RemoteContracts.kt\`
- Modify: \`data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfClient.kt\`
- Modify: \`data/remote/src/main/kotlin/com/omnitome/data/remote/TokenCoordinator.kt\`
- Create: \`data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfDownloadTransport.kt\`
- Create: \`data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfDownloadTransportTest.kt\`
- Create: \`data/remote/src/test/kotlin/com/omnitome/data/remote/ResumableDownloadPolicyTest.kt\`

**Interfaces:**
- \`AudioDownloadRequest(ref, offsetBytes, ifRange)\` is replayable and contains no token or URL.
- \`AudioDownloadResponse(statusCode, contentLength, totalLength, etag, lastModified, contentRange)\` contains response metadata only.
- \`AudioDownloadTransport.stream(request, sink)\` streams chunks to a suspend sink and closes the response on return/cancellation.
- The transport requests \`GET /api/items/{itemId}/file/{audioFileId}\` and uses \`Range\`/\`If-Range\`; only configured-server redirects are accepted.

- [ ] **Step 1: Write failing MockWebServer tests for range headers and 206 streaming**

~~~kotlin
@Test
fun resumesWithRangeAndIfRangeAndStreamsWithoutResponseSizeLimit() = runTest {
    server.enqueue(
        MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes 5-9/10")
            .setHeader("ETag", "\"etag-a\"")
            .setBody("56789"),
    )
    val chunks = buildList {
        transport.stream(AudioDownloadRequest(ref, 5, "\"etag-a\"")) { add(it.decodeToString()) }
    }
    assertEquals(listOf("56789"), chunks)
    assertEquals("bytes=5-", server.takeRequest().getHeader("Range"))
    assertEquals("\"etag-a\"", server.takeRequest().getHeader("If-Range"))
}
~~~

- [ ] **Step 2: Run the tests and verify they fail before the streaming API exists**

Run: \`./gradlew :data:remote:testDebugUnitTest --tests '*Download*' --console=plain\`

Expected: FAIL because streaming transport and response types do not exist.

- [ ] **Step 3: Add the streaming contract and client response loop**

Add an \`openStream\` operation to the authenticated transport seam. It must execute on \`Dispatchers.IO\`, never call the bounded JSON reader, and return a closeable response to the transport callback. Add \`TokenCoordinator.authorizedStream\` that refreshes once on a 401 before any bytes are delivered.

- [ ] **Step 4: Implement Audiobookshelf route validation and response parsing**

Validate \`206\` and \`Content-Range\` against the requested offset. Treat \`200\` as a restart signal, reject changed \`ETag\`/Last-Modified, map \`403\` to a terminal download-permission error, and expose \`416\` for the coordinator to revalidate.

- [ ] **Step 5: Add transport retries for network and 5xx errors**

Retry at most three attempts with bounded exponential delays; never retry 401 more than the token coordinator’s one refresh/replay; propagate cancellation immediately.

- [ ] **Step 6: Run all remote unit tests**

Run: \`./gradlew :data:remote:testDebugUnitTest --console=plain\`

Expected: PASS, including existing auth/client tests and new range/redirect/permission tests.

- [ ] **Step 7: Commit the streaming slice**

~~~bash
git add data/remote
git commit -m "feat: add resumable Audiobookshelf audio transport"
~~~

### Task 3: Implement the download coordinator, retry state machine, and Android scheduling

**Files:**
- Modify: \`data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryFactory.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/download/DownloadCoordinator.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/download/DownloadScheduler.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/download/DownloadForegroundService.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/download/DownloadNotification.kt\`
- Modify: \`app/src/main/AndroidManifest.xml\`
- Modify: \`app/build.gradle.kts\`
- Modify: \`gradle/libs.versions.toml\`
- Create: \`app/src/test/kotlin/com/omnitome/app/download/DownloadCoordinatorTest.kt\`
- Create: \`app/src/test/kotlin/com/omnitome/app/download/DownloadSchedulerTest.kt\`

**Interfaces:**
- \`DownloadCoordinator.enqueue(book, policy)\`, \`pause(bookId)\`, \`resume(bookId)\`, \`retry(bookId)\`, \`cancel(bookId)\`, \`remove(bookId)\`, and \`reconcile()\` are idempotent suspend operations.
- \`DownloadScheduler.schedule(bookId)\` starts API 34+ user-initiated data transfer work with a user-visible notification; API 24–33 uses WorkManager foreground work. Job input contains only generated \`bookId\`/\`generation\` values.
- Coordinator transfers FIFO, one file at a time, and emits durable state after each checkpoint.

- [ ] **Step 1: Write failing coordinator tests for complete publication, pause/resume, and generation fencing**

~~~kotlin
@Test
fun coordinatorPublishesBookOnlyAfterAllPartsVerify() = runTest {
    coordinator.enqueue(book, OfflineNetworkPolicy.ANY)
    coordinator.runOnce(book.id)
    assertEquals(OfflineDownloadState.DOWNLOADED, repository.observeDownload(book.id).first()?.state)
    assertTrue(fileStore.publishedFiles(book.id).all { it.extension == "audio" })
}

@Test
fun staleGenerationCannotPublishAfterNewManifestIsCreated() = runTest {
    val old = repository.createManifest(book, "old", OfflineNetworkPolicy.ANY)
    repository.createManifest(book, "new", OfflineNetworkPolicy.ANY)
    coordinator.runGeneration(old.generation)
    assertEquals(emptyList<String>(), fileStore.publishedGenerations(book.id).filter { it == old.generation })
}
~~~

- [ ] **Step 2: Run focused tests and verify the coordinator is missing**

Run: \`./gradlew :app:testDebugUnitTest --tests '*DownloadCoordinatorTest' --console=plain\`

Expected: FAIL because the coordinator and scheduler do not exist.

- [ ] **Step 3: Implement enqueue and manifest generation**

Refresh current source metadata through \`BookSource.book(ref)\` before creating the manifest. Preserve catalog book ID and part IDs, record expected lengths when available, assign a generated UUID generation, and refuse download if the active account differs or metadata has no source-backed parts.

- [ ] **Step 4: Implement one-part-at-a-time transfer with durable checkpoints**

For each ordered part, open the \`.part\` file at the persisted offset, pass the saved validator, write chunks, update Room every 1 MiB or five seconds, hash the final file, atomically publish, then advance to the next part. Use \`FileDescriptor.sync()\` before each durable progress update.

- [ ] **Step 5: Implement error classification and retry policy**

Map cancellation to \`PAUSED\`, missing credentials/401 to \`NEEDS_SIGN_IN\`, 403 to \`FAILED\` with \`DOWNLOAD_NOT_ALLOWED\`, no space to \`FAILED\` with \`STORAGE_FULL\`, and bounded network/5xx exhaustion to \`FAILED\` with \`NETWORK_RETRY_EXHAUSTED\`. Retain \`.part\` files for resumable failures and delete only on cancel/remove or validator invalidation.

- [ ] **Step 6: Add network policy and scheduler wiring**

Use \`ConnectivityManager\` to move queued jobs to \`WAITING_FOR_WIFI\` when policy is \`UNMETERED\`. Add API 34 user-initiated transfer job declarations and API 24–33 WorkManager foreground fallback, including a \`POST_NOTIFICATIONS\` runtime permission request only when the user starts a download. Create a low-importance progress channel and a completion/failure notification.

- [ ] **Step 7: Reconcile on application startup**

Call \`reconcile()\` before scheduling queued work: remove orphan generations, restore \`DOWNLOADING\` to \`QUEUED\`, mark missing published files failed, and leave valid completed manifests \`DOWNLOADED\`.

- [ ] **Step 8: Run unit tests, lint, and build**

Run: \`./gradlew :app:testDebugUnitTest lintDebug assembleDebug --console=plain\`

Expected: PASS with no new lint errors.

- [ ] **Step 9: Commit the coordinator and scheduler**

~~~bash
git add app data/local gradle/libs.versions.toml
git commit -m "feat: schedule resumable offline downloads"
~~~

### Task 4: Make playback local-first and generation-safe

**Files:**
- Modify: \`playback/src/main/kotlin/com/omnitome/playback/RemotePlaybackDependencies.kt\`
- Modify: \`playback/src/main/kotlin/com/omnitome/playback/MediaItems.kt\`
- Modify: \`playback/src/main/kotlin/com/omnitome/playback/PlaybackService.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/OmnitomeApplication.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/download/OfflinePlaybackResolver.kt\`
- Test: \`playback/src/test/kotlin/com/omnitome/playback/MediaItemsOfflineTest.kt\`
- Test: \`playback/src/androidTest/kotlin/com/omnitome/playback/OfflinePlaybackInstrumentationTest.kt\`

**Interfaces:**
- Add optional \`OfflinePlaybackResolver.localParts(book): List<Uri>?\` to \`PlaybackServiceDependencies\`; it returns a complete ordered list or null and never performs network I/O.
- Add \`MediaItems.forLocalBook(book, uris)\` and require \`uris.size == book.parts.size\`.
- Before deleting/removing a download, acquire a generation lease from the repository; if the current player uses the generation, stop and flush before removal.

- [ ] **Step 1: Write a failing local-first playback test**

~~~kotlin
@Test
fun localPartsAreUsedWithoutOpeningRemoteSession() {
    val items = MediaItems.forLocalBook(book, listOf(uri0, uri1))
    assertEquals(uri0, items[0].localConfiguration?.uri)
    assertEquals(uri1, items[1].localConfiguration?.uri)
}
~~~

- [ ] **Step 2: Run the focused playback test and verify the API is absent**

Run: \`./gradlew :playback:testDebugUnitTest --tests '*Offline*' --console=plain\`

Expected: FAIL because the local resolved playlist and dependency callback do not exist.

- [ ] **Step 3: Implement local playlist construction and resolver injection**

In \`PlaybackService.loadBook\`, ask the optional local resolver first. If it returns complete local URIs, build local MediaItems and keep the remote session null; otherwise retain the existing remote resolver path. Do not change remote session recovery behavior.

- [ ] **Step 4: Add generation lease checks and removal coordination**

Make \`remove(bookId)\` transition to \`REMOVING\`, stop current playback when necessary, delete only the leased generation, and return to no download state. A stale lease must fail closed.

- [ ] **Step 5: Run playback JVM and connected tests**

Run: \`./gradlew :playback:testDebugUnitTest :playback:connectedDebugAndroidTest --console=plain\`

Expected: PASS; existing remote and local playback tests remain green.

- [ ] **Step 6: Commit local-first playback**

~~~bash
git add playback app
git commit -m "feat: prefer verified offline audio in playback"
~~~

### Task 5: Add download controls, offline library filtering, and storage management UI

**Files:**
- Modify: \`app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/details/BookDetailsViewModel.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/details/BookDetailsScreen.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/library/LibraryViewModel.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/library/LibraryScreen.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsViewModel.kt\`
- Create: \`app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsScreen.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/navigation/OmnitomeApp.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt\`
- Test: \`app/src/test/kotlin/com/omnitome/app/ui/downloads/DownloadsUiLogicTest.kt\`
- Test: \`app/src/test/kotlin/com/omnitome/app/ui/details/BookDetailsDownloadTest.kt\`

**Interfaces:**
- Details screen exposes one primary action whose label follows state: \`Download\`, \`Waiting for Wi-Fi\`, progress, \`Pause\`, \`Resume\`, \`Retry\`, \`Play offline\`, or \`Remove download\`.
- Downloads screen shows active/completed jobs, progress, failure reason, retry/pause/resume/cancel/remove actions, and available/free storage.
- Library gets an \`All\`/\`Downloaded\` filter and keeps existing catalog identity/progress/bookmarks/history.

- [ ] **Step 1: Write failing UI state tests**

~~~kotlin
@Test
fun downloadedBookUsesPlayOfflineAction() {
    assertEquals("Play offline", downloadAction(OfflineDownloadState.DOWNLOADED, 100, 100))
}

@Test
fun failedDownloadOffersRetry() {
    assertEquals("Retry", downloadAction(OfflineDownloadState.FAILED, 10, 100))
}
~~~

- [ ] **Step 2: Run focused tests and verify UI logic is absent**

Run: \`./gradlew :app:testDebugUnitTest --tests '*Download*' --console=plain\`

Expected: FAIL because download UI state/action logic does not exist.

- [ ] **Step 3: Add ViewModel state collection and actions**

Collect download state by \`bookId\`, delegate mutations to the coordinator, prevent duplicate enqueue calls, and render sanitized errors from durable state.

- [ ] **Step 4: Add details-screen controls and progress semantics**

Place the download action beside Play, show byte progress and part progress, and require confirmation before removing a complete offline copy. Keep the existing remove-book action separate.

- [ ] **Step 5: Add Downloads destination and library filter**

Add \`Routes.DOWNLOADS\`, a navigation entry from Library/Settings, and a filter that only displays books with \`DOWNLOADED\` state without deleting or re-importing catalog records.

- [ ] **Step 6: Add storage management and Wi-Fi/metered preference**

Display offline bytes, available bytes, the 256 MiB safety reserve, and a setting that controls the default network policy. Per-download “use mobile data” is explicit and persisted in the job.

- [ ] **Step 7: Run app tests and lint**

Run: \`./gradlew :app:testDebugUnitTest lintDebug --console=plain\`

Expected: PASS with accessible labels and no lint errors.

- [ ] **Step 8: Commit the UI slice**

~~~bash
git add app
git commit -m "feat: add offline download controls"
~~~

### Task 6: Integrate account lifecycle, live verification, and final acceptance

**Files:**
- Modify: \`app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionCoordinator.kt\`
- Modify: \`app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt\`
- Modify: \`README.md\`
- Modify: \`docs/superpowers/specs/2026-09-12-offline-downloads-design.md\`
- Test: \`data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfLiveTest.kt\`
- Create: \`app/src/androidTest/kotlin/com/omnitome/app/download/OfflineDownloadLiveTest.kt\`

**Interfaces:**
- Disconnect requires confirmation when downloads exist, then stops playback, detaches records, removes the account’s catalog/downloads, and clears tokens; local imports remain untouched.
- Reconnection never resumes a transfer with a stale account/generation.

- [ ] **Step 1: Write failing lifecycle and live acceptance tests**

~~~kotlin
@Test
fun disconnectRemovesOnlyDownloadsOwnedByRemoteAccount() = runTest {
    coordinator.disconnect().getOrThrow()
    assertTrue(repository.observeDownloads().first().none { it.accountConnectionId == connectionId })
    assertNotNull(libraryRepository.book(localBookId))
}
~~~

- [ ] **Step 2: Run the tests to verify the lifecycle behavior is not complete**

Run: \`./gradlew :app:testDebugUnitTest :data:remote:testDebugUnitTest --tests '*Live*' --console=plain\`

Expected: the new acceptance test fails until disconnect cleanup and opt-in live execution are wired.

- [ ] **Step 3: Wire disconnect cleanup and startup reconciliation**

Require UI confirmation before destructive account download cleanup, stop active work, remove remote-owned download manifests/files, then clear remote credentials. On restore, reconcile first and only schedule jobs for the restored account.

- [ ] **Step 4: Run deterministic verification**

Run: \`./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain\`

Expected: PASS.

- [ ] **Step 5: Run connected instrumentation on the available AVD**

Run: \`ANDROID_SERIAL=emulator-5554 ./gradlew :data:local:connectedDebugAndroidTest :playback:connectedDebugAndroidTest :app:connectedDebugAndroidTest --console=plain\`

Expected: PASS; verify offline media can start after the app’s connection credentials are unavailable.

- [ ] **Step 6: Run the opt-in Audiobookshelf live transfer test**

Run: \`ABS_TEST_SERVER=http://192.168.1.84:13378 ABS_TEST_USERNAME=test ABS_TEST_PASSWORD=test ./gradlew :data:remote:testDebugUnitTest --tests '*AudiobookshelfLiveTest' --console=plain\`

Expected: PASS for metadata, byte-range transfer, resume, completion, and cleanup; the test skips when environment variables are absent.

- [ ] **Step 7: Update docs with shipped behavior and verification commands**

Document storage location, Wi-Fi default, cancellation/resume semantics, permission behavior, disconnect cleanup, and the no-browser API testing rule.

- [ ] **Step 8: Use verification-before-completion, review the diff, and commit the integration**

~~~bash
git diff --check
git status --short
git log -1 --oneline
git add app data/local data/remote playback core/model README.md docs/superpowers/specs/2026-09-12-offline-downloads-design.md
git commit -m "feat: complete offline Audiobookshelf integration"
~~~

Expected: only intended tracked files are staged; pre-existing untracked review artifacts remain untouched.

## Spec Coverage Self-Review

- Durable schema, manifest generations, validators, counters, file publication, reconciliation: Task 1.
- Streaming HTTP, direct file route, auth refresh, range/If-Range, retries, permission handling: Task 2.
- Queue states, Wi-Fi policy, one-at-a-time transfer, notifications, API 34/API 24–33 scheduling: Task 3.
- Local-first playback, offline token independence, leases, safe removal: Task 4.
- Details controls, Downloads screen, Offline filter, storage management: Task 5.
- Account disconnect cleanup, startup restore, native/live acceptance, docs: Task 6.
- No tokens/passwords/URLs in persisted manifest or job input: enforced by the model contracts in Tasks 1–3.
- No partial offline playback and no auto-eviction/transcoding/export/server progress sync: preserved by state machine and playback resolver contracts.

# Bookmarks and Listening History Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task; use superpowers:subagent-driven-development if the user chooses delegated execution. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver quick single-position bookmarks, durable listening history, deliberate immediate Undo, historical recovery, and portable archives for 1.0.

**Architecture:** Store personal records independently from catalog rows in the existing Room database. A service-owned coordinator serializes playback observation, navigation, and resume/history persistence; Compose consumes results and exposes bookmark/history/archive flows. Share one conservative saved-position resolver across resume, bookmarks, and recovery.

**Tech Stack:** Existing Kotlin, coroutines, Room, Media3, Compose, Android Storage Access Framework, and JUnit. Keep the existing pinned toolchain; use Android streaming JSON readers/writers for archives without adding a serialization framework.

## Global Constraints

- Approved spec: [Bookmarks and listening history for 1.0](../specs/2026-09-11-bookmarks-listening-history-design.md). Baseline: `d629b53`.
- “Records remain on this device until exported.” No synchronization, remote progress writes, audio export, or passage bookmarks.
- “History remains until explicitly cleared.” Catalog removal and account disconnect retain personal records.
- “Immediate Undo preserves the playing/paused state at activation.” Historical restoration leaves playback paused.
- “Confirm ‘Bookmark saved’ only after persistence succeeds”; preserve the original captured position across retries.
- “Keep a durable recovery checkpoint at least every ten seconds while playback advances”; treat the interval as a normal-operation target, not a crash guarantee.
- “Show the bar for approximately eight seconds, extended according to Android accessibility timeout preferences.”
- “Parse away from the UI thread; bound input to 100 MiB and one million records for 1.0, reporting an explicit limit error.”
- Android only: compile/target SDK 37, min SDK 24, Java 17 bytecode, Gradle daemon JDK 25. Preserve current library pins.
- Use apply_patch for edits. Preserve unrelated changes. At execution time inspect worktree state and use the worktree skill if isolation is needed. Do not push or publish.
- This is one dependency-ordered plan: history, bookmarks, and archives share identity and persistence. Each task has an independent verification boundary; do not introduce separate competing stores.
- All tasks below are unstarted. Planning does not establish runtime compatibility or authorize clearing a device. Run device work only against an explicitly selected test device; the destructive E2E reset needs existing or new explicit consent.

## File map and conventions

Paths in task lists use these exact prefixes: `M = core/model/src/main/kotlin/com/omnitome/model`, `D = data/local/src/main/kotlin/com/omnitome/data/local`, `P = playback/src/main/kotlin/com/omnitome/playback`, `A = app/src/main/kotlin/com/omnitome/app`. Test paths replace `src/main` with `src/test` or `src/androidTest` and retain the package path. These aliases describe paths in this document, not shell variables.

- `M/records/`: immutable record contracts and position resolution; no player, DAO, URI grants, or authenticated transport.
- `D/records/`: Room-backed repositories and archive streaming. Entity/DAO files live in `D/db/` alongside existing persistence.
- `P/RecordingCoordinator.kt`: ordered persistence and recovery operations. `P/PlaybackObservation.kt`: pure event classification. `P/RecordingPlayer.kt`: command interception. `P/RecordingCommands.kt`: app/service command encoding. Keep these separate from remote session negotiation.
- `A/ui/records/`: bookmarks, history, retained-book management, archive workflow. `A/ui/player/PlayerFeedback.kt`: stable-layout feedback rendering and timeout policy.
- Existing integration points: `PlaybackService.kt`, `PlaybackController.kt`, `MediaItems.kt`, `AppContainer.kt`, `RemoteConnectionCoordinator.kt`, `OmnitomeApplication.kt`, `OmnitomeApp.kt`, details/player/settings screens.

Use UUID strings for portable IDs. Inject time and ID generation in testable policy/repository constructors. Functions below are proposed contracts to implement, not APIs claimed to exist today. Representative test blocks use JUnit 4 assertions; add imports and package declarations in their named files.

## Task 1: Define records and conservative position resolution

**Files:** Create `M/records/SavedPosition.kt`, `RecordModels.kt`, `PositionResolver.kt`, `RecordsRepository.kt`; create `core/model/src/test/kotlin/com/omnitome/model/records/PositionResolverTest.kt`. Inspect existing `Book.kt`, `BookPart.kt`, `BookMath.kt`, and source identity contracts.

**Interfaces:** Produce the following shared types; all later tasks use these names:

```kotlin
data class SavedPosition(
    val recordBookId: String, val partId: String, val offsetMs: Long,
    val wholeBookMs: Long?, val layoutRevision: String,
)
data class LayoutPart(val id: String, val durationMs: Long?)
data class MediaLayout(val revision: String, val parts: List<LayoutPart>)
sealed interface PositionResolution {
    data class Resolved(val partIndex: Int, val offsetMs: Long) : PositionResolution
    data class Unresolved(val reason: String) : PositionResolution
}
object PositionResolver {
    fun resolve(position: SavedPosition, layout: MediaLayout): PositionResolution
}
data class Bookmark(
    val id: String, val position: SavedPosition, val title: String?,
    val note: String?, val createdAtMs: Long, val updatedAtMs: Long,
)
enum class EventKind { START, RESUME, PAUSE, STOP, COMPLETE, SEEK, RECOVERY, CHECKPOINT }
enum class OperationStatus { PENDING, COMPLETED, FAILED, INTERRUPTED }
data class HistoryEvent(
    val id: String, val sessionId: String, val sequence: Long,
    val atMs: Long, val kind: EventKind, val origin: SavedPosition,
    val requested: SavedPosition?, val actual: SavedPosition?,
    val status: OperationStatus, val reason: String?, val relatedEventId: String?,
)
data class HistorySession(
    val id: String, val recordBookId: String, val startedAtMs: Long,
    val endedAtMs: Long?, val interrupted: Boolean, val navigationOnly: Boolean,
)
data class RecordBook(
    val id: String, val catalogBookId: String?, val title: String,
    val author: String?, val layout: MediaLayout,
)
```

- [ ] Write resolver tests before implementation. Include this exact same-layout example plus missing-part, negative offset, unknown preceding duration, changed-duration, reordered-part, and incompatible-edition cases:

```kotlin
@Test fun missingPartDoesNotSilentlyClamp() {
    val saved = SavedPosition("book", "old", 1000, 1000, "v1")
    val layout = MediaLayout("v2", listOf(LayoutPart("new", 5000)))
    assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
}
@Test fun stablePartResolvesWithoutWholeBookDuration() {
    val saved = SavedPosition("book", "p2", 1200, null, "v1")
    val layout = MediaLayout("v1", listOf(LayoutPart("p1", null), LayoutPart("p2", 5000)))
    assertEquals(PositionResolution.Resolved(1, 1200), PositionResolver.resolve(saved, layout))
}
```

- [ ] Run `./gradlew :core:model:testDebugUnitTest --console=plain`; confirm tests fail for the missing implementation.
- [ ] Implement immutable types and checked coordinate validation. Use this conservative resolution core: require compatible revision and stable part, validate offset against known duration, otherwise return Unresolved. Changed revision initially requires explicit validated relinking (Task 9); never equate matching titles/durations with media identity. Revision derives from ordered stable part IDs and known durations, not URLs. Unchanged unknown durations remain usable by part coordinates.

```kotlin
val index = layout.parts.indexOfFirst { it.id == position.partId }
if (position.offsetMs < 0 || index < 0 || position.layoutRevision != layout.revision)
    return PositionResolution.Unresolved("Audio layout needs review")
val duration = layout.parts[index].durationMs
if (duration != null && position.offsetMs > duration)
    return PositionResolution.Unresolved("Position exceeds this part")
return PositionResolution.Resolved(index, position.offsetMs)
```

- [ ] Define repository interface in Task 2's exact signatures before its implementation. Rerun model tests, inspect public types for transport leakage, and commit `feat: define personal records and saved positions`.

## Task 2: Persist personal records independently of catalog deletion

**Files:** Create `D/db/RecordBookEntity.kt`, `RecordLayoutEntity.kt`, `BookmarkEntity.kt`, `HistorySessionEntity.kt`, `HistoryEventEntity.kt`, `RecordsDao.kt`, `D/records/RoomRecordsRepository.kt`; modify `D/db/OmnitomeDatabase.kt`, `LocalLibraryFactory.kt`, `LocalLibraryRepository.kt`. Export `data/local/schemas/com.omnitome.data.local.db.OmnitomeDatabase/4.json`. Extend existing `DatabaseMigrationTest.kt`; create Android `RecordsPersistenceTest.kt` in the same db test package.

**Interfaces:** Consume Task 1 models. Define `RecordsRepository` with:

```kotlin
suspend fun attach(book: Book): RecordBook
suspend fun putBookmark(bookmark: Bookmark): Bookmark
suspend fun deleteBookmark(id: String): Bookmark?
fun bookmarks(recordBookId: String): Flow<List<Bookmark>>
suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession>
suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent>
suspend fun beginSession(session: HistorySession): Long // returns current history generation
suspend fun append(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean
suspend fun finish(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean
suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean)
suspend fun interruptOpenSessions(atMs: Long)
suspend fun clearHistory(recordBookId: String): Long // atomically increments generation
suspend fun detach(catalogBookIds: Set<String>)
suspend fun retainedBooks(): List<RecordBook>
suspend fun deleteRecords(recordBookId: String)
```

`before` is a local immutable session ordinal, not wall-clock time; expose that ordinal in a `sessionOrdinal: Long` field added to `HistorySession` with default `0L` for newly created sessions. `append` and `finish` reject stale generations; `finish` updates a pending event once and writes progress in the same transaction. `attach` matches only an existing catalog link, otherwise creates a new personal ID. No automatic cross-account matching.

- [ ] Add migration/persistence tests inserting a v3 local book with multipart resume, migrate to v4, then delete/replace catalog rows. Test this durable invariant using the real Room repository (construct `book`, `bookmark`, and `catalog` from the existing migration fixture):

```kotlin
val personal = records.attach(book)
records.putBookmark(bookmark.copy(position = bookmark.position.copy(recordBookId = personal.id)))
records.detach(setOf(book.id))
catalog.deleteBook(book.id)
assertEquals(1, records.bookmarks(personal.id).first().size)
assertEquals(null, records.retainedBooks().single().catalogBookId)
```

- [ ] Run `./gradlew :data:local:compileDebugAndroidTestKotlin --console=plain`; on the selected test device run the migration test before implementing schema changes and confirm the intended failure.
- [ ] Add v3→v4 tables and indexes. Personal IDs own child rows; catalog links are nullable and have no cascading delete. Persist layout snapshots separately by `(recordBookId, revision)` so metadata replacement cannot destroy old coordinates. Event positions store all coordinates and snapshots; unique `(sessionId, sequence)` prevents duplicate ordering. Add per-book generation and local session ordinal columns. Store no credentials or playable URIs.
- [ ] Implement repository transactions. `finish` requires matching operation ID, pending status, and generation; duplicate completion is idempotent. Delete/clear respects active generation. Retain legacy `progress` unchanged; expose its value as a labeled pre-history recovery point when attaching, without creating a fictitious listening session.
- [ ] Replace the factory with `createLocalData(context): LocalData`, where `LocalData(val library: LocalLibraryRepository, val records: RecordsRepository)` shares one database instance. Keep a compatibility factory only until Task 4 updates callers. Verify migration paths 1→4, 2→4, 3→4, rollback, generation rejection, duplicate writes, and catalog replacement. Commit `feat: persist bookmarks and listening history`.

## Task 3: Build the ordered recording state machine

**Files:** Create `P/PlaybackObservation.kt`, `RecordingCoordinator.kt`, `RecordingClock.kt`, and tests `PlaybackObservationTest.kt`, `RecordingCoordinatorTest.kt` under playback's test package. Add test-only coroutine scheduler dependency matching the existing coroutines version if needed.

**Interfaces:** Consume `RecordsRepository`. Produce `RecordingCoordinator` methods:

```kotlin
suspend fun load(book: Book)
suspend fun observe(observation: PlaybackObservation)
suspend fun checkpoint(position: SavedPosition)
suspend fun prepareSeek(origin: SavedPosition, requested: SavedPosition, reason: String,
    relatedEventId: String? = null, recovery: Boolean = false): HistoryEvent
suspend fun completeSeek(id: String, actual: SavedPosition, progress: PlaybackProgress)
suspend fun failSeek(id: String, reason: String)
suspend fun clearHistory(recordBookId: String)
```

Define `PlaybackObservation(val position: SavedPosition, val isPlaying: Boolean, val playWhenReady: Boolean, val buffering: Boolean, val ended: Boolean, val stopped: Boolean, val reason: String?)`. Inject repository, clock (`nowMs(): Long`, `elapsedMs(): Long`), ID supplier, and scope. Use one actor/command queue; never hold a queue handler waiting for a callback that must run through that same queue. `prepareSeek` completes after intent persistence; the Media3 adapter then dispatches; callbacks enqueue completion separately.

- [ ] Write tests with an in-memory `RecordsRepository` fake implementing every interface method, a deterministic clock, and controllable failed writes. Establish these expected event sequences:

```kotlin
assertEquals(listOf(EventKind.START, EventKind.PAUSE, EventKind.RESUME), recorded.map { it.kind })
assertEquals(1, recordedSessions.size) // pause/resume while the book remains loaded
assertEquals(listOf(EventKind.START), bufferingOnlyEvents.map { it.kind })
assertEquals(OperationStatus.INTERRUPTED, reopenedPendingSeek.status)
```

`recorded`, `recordedSessions`, `bufferingOnlyEvents`, and `reopenedPendingSeek` are fixture observations collected from the fake after feeding start→pause→resume, start→buffer→play, and process-reopen sequences respectively; define each as a separate test, not shared production state.
- [ ] Run `./gradlew :playback:testDebugUnitTest --console=plain` and confirm intended failures.
- [ ] Implement session boundaries from the spec, navigation-only groups for paused seeks, sequence allocation, injected-clock checkpoint scheduling, and startup interruption marking. Do not classify every `isPlaying=false` as pause: buffering and suppressed audio are distinct observations; use available reason evidence, otherwise generic interruption. Natural part transitions update coordinates without SEEK events.
- [ ] Implement pending→completed/failed/interrupted transitions and bounded persistence retries (three attempts with 100/300/1000 ms delays; cancellation propagates). Publish a `StateFlow<Boolean>` named `recordingDegraded`; leave it true until a successful durable write. Recovery fails before dispatch when origin cannot persist; ordinary navigation can continue with degraded status. Finalize only observed destinations. A callback never completes a different pending command.
- [ ] Test checkpoint cadence using virtual time, same-position idempotence, wall-clock reversal, interrupted intents, failed completion writes, book replacement, generation changes, and resume atomicity. Commit `feat: record ordered playback sessions and recovery points`.

## Task 4: Integrate service ownership and intercept every navigation path

**Files:** Create `P/RecordingPlayer.kt`, `RecordingCommands.kt`, `PlaybackRecordDependencies.kt`; modify `PlaybackService.kt`, `PlaybackController.kt`, `MediaItems.kt`, `RemotePlaybackDependencies.kt`, `A/OmnitomeApplication.kt`, `A/di/AppContainer.kt`, `RemoteConnectionCoordinator.kt`, and `A/ui/details/BookDetailsViewModel.kt`. Add `RecordingPlayerTest.kt` and Android `RecordingServiceTest.kt`; add instrumentation runner/dependencies to `playback/build.gradle.kts` using existing version-catalog entries.

**Interfaces:** `PlaybackRecordDependencies` exposes `fun recordsRepository(): RecordsRepository` and `suspend fun recordingBook(catalogBookId: String): Book?`. `RecordingCommands` defines own-package commands `LOAD_BOOK`, `SEEK`, `CAPTURE_BOOKMARK`, `RESTORE`, `UNDO`, `STOP_AND_FLUSH`, `CLEAR_HISTORY`. `PlaybackController` exposes suspending `stopAndFlush()`, `captureBookmark(operationId: String): Bookmark`, and `restore(position: SavedPosition): Result<Unit>`; existing UI seek/skip functions enqueue service commands with explicit cause. Use opaque book/operation IDs in Bundles, never complete histories or secrets.

- [ ] Inspect the pinned Media3 artifacts and official source for the exact `ForwardingPlayer` seek override and session command hooks before coding the adapter. Record the verified entry points in the execution ledger. This is an API compatibility check, not permission to upgrade Media3.
- [ ] Add a fake-player dispatch test proving persistence precedes dispatch, plus callbacks finalize once:

```kotlin
assertEquals(listOf("persist-origin", "dispatch-seek", "persist-result"), trace)
assertEquals(1, completedEvents.count { it.id == operationId })
assertFalse(trace.contains("dispatch-seek")) // separate test: recovery origin write failed
```

Define `trace` as the adapter fake's call log and `operationId` as its submitted seek ID. Run playback tests to confirm failures.
- [ ] Wrap ExoPlayer for the MediaSession so notification/headset seek commands also reach interception; cover every seek overload supported by the pinned library. Marshal all actual player operations to its application looper. Serialize in-flight seeks without blocking the looper, and use command IDs plus expected media identity to reject stale callbacks. Non-seek commands and natural playback retain Media3 behavior. Record observed external discontinuities even if their cause cannot be attributed.
- [ ] Load both local and remote books through service commands so service identity is authoritative before prepare/seek. Distinguish initial resume/resource rebuilding from user navigation. Preserve remote expiry retry pause/speed/position and prevent rebuilds from creating spurious seeks. Add stable book/part IDs to MediaItem extras and reconstruct controller state on reconnection from service state rather than `_currentBook` alone.
- [ ] Inject the single local data stack. Remove AppContainer's ten-second/pause progress writers and route restart, chapter/part selection, retry, restore, stop, and replacement through the coordinator. Stop/flush before deleting catalog data or disconnecting its source; await completion, detach personal links, then clean catalog/resources. Do not stop unrelated local playback on remote disconnect. Drain bounded work on orderly teardown; startup interruption handling covers force-kill.
- [ ] Compile all modules and run unit tests. On device exercise local/remote play, external seeks, reconnection, and process restart. Verify no remaining direct progress writers with `rg -n 'updateProgress|checkpointProgress' app playback data`. Commit `refactor: centralize playback recording in the service`.

## Task 5: Quick bookmark capture and editing

**Files:** Create `A/ui/records/BookmarksViewModel.kt`, `BookmarksScreen.kt`, `BookmarkEditor.kt`; modify `A/ui/player/PlayerScreen.kt`, `A/ui/details/BookDetailsScreen.kt`, `A/ui/navigation/OmnitomeApp.kt`, `A/di/ViewModelFactories.kt`, `A/di/AppContainer.kt`, `app/src/main/res/values/strings.xml`. Add `BookmarksViewModelTest.kt`.

**Interfaces:** Consume `captureBookmark(operationId)` and repository bookmark functions. `BookmarksViewModel` exposes `bookmarks: StateFlow<List<Bookmark>>`, `suspend fun saveCurrent(operationId: String)`, `suspend fun edit(bookmark: Bookmark)`, `suspend fun delete(id: String)`, `suspend fun undoDelete()`. It retains the original capture result for retries. Routes take personal book IDs, not titles; map catalog IDs through `attach`.

- [ ] Write tests using a suspended fake capture to verify duplicate taps are disabled and UI success follows the durable result:

```kotlin
assertFalse(ui.bookmarkSaved)
capture.complete(savedBookmark)
runCurrent()
assertTrue(ui.bookmarkSaved)
assertEquals(savedBookmark.position, retriedBookmark.position)
```

Define `ui` as collected ViewModel state, `capture` as the fake controller's `CompletableDeferred<Bookmark>`, and exercise failed acknowledgement/retry in a separate test.
- [ ] Run `./gradlew :app:testDebugUnitTest --console=plain` before implementation.
- [ ] Implement service capture sampling current book/part/offset once, generating bookmark ID from the submitted operation ID. Persist before acknowledging. UI offers optional Edit without stopping playback; a failed retry retains capture coordinates. Implement list ordering, default chapter/part/time display, optional title/note edit, explicit jump action, and delete Undo restoring the same ID. Editor changes never rewrite coordinates. Show unavailable records without disabling inspect/edit/export.
- [ ] Add labeled bookmark and list entry points to player/details. Keep a bounded capture-result cache for duplicate acknowledgements during the session; persisted bookmark lookup is authoritative after recreation. Run app tests and compile; manually verify tapping while audio advances captures the tap-time position. Commit `feat: add quick single-position bookmarks`.

## Task 6: Immediate Undo with stable, accessible feedback

**Files:** Create `P/UndoPolicy.kt`, `A/ui/player/PlayerFeedback.kt`, `PlayerFeedbackState.kt`; modify `P/RecordingCoordinator.kt`, `PlaybackController.kt`, `RecordingCommands.kt`, `A/ui/player/PlayerScreen.kt`. Add `playback/src/test/kotlin/com/omnitome/playback/UndoPolicyTest.kt`, app `PlayerFeedbackStateTest.kt`, and Android Compose `PlayerFeedbackTest.kt` (add Compose test dependencies from the existing BOM to `app/build.gradle.kts`).

**Interfaces:** `UndoPolicy` exposes `onSeek(event: HistoryEvent, cause: String, nowElapsedMs: Long, timeoutMs: Long)`, `target(nowElapsedMs: Long): SavedPosition?`, `consume()`, `invalidate()`. `PlaybackController.undo(): Result<Unit>` is suspending and applies playing/paused state observed at activation. Feedback state carries original operation/book ID so delayed actions cannot target another book.

- [ ] Write policy tests for the central invariant:

```kotlin
policy.onSeek(firstSkip, "skip", 0, 8000)
policy.onSeek(secondSkip, "skip", 1000, 8000)
assertEquals(firstSkip.origin, policy.target(8999))
assertNull(policy.target(9000))
```

Construct `firstSkip` and `secondSkip` as completed Task 1 events with contiguous destinations. Also test non-skip replacement, consume-once, book switch, clear-history, stop, failed seek, and elapsed-time rather than wall-clock expiry. Run playback/app unit tests before implementation.
- [ ] Implement service-authoritative grouping and invalidation. Supply UI-calculated accessibility-adjusted timeout with the foreground command; external events use the current foreground preference when available. Undo uses a new RECOVERY operation linked to the prior event, does not offer another Undo, and preserves state sampled before its dispatch.
- [ ] Implement a reserved feedback slot immediately above secondary actions, measuring for the supported text scale so visibility changes do not resize transport layout. Only explicit buttons are clickable. Keep their bounds away from skip/scrub controls and at least the platform minimum target size. Use accessibility timeout calculation, polite announcement, and no automatic focus request. Bookmark feedback cannot replace active Undo; suppress a queued success bar if older than its normal feedback lifetime and keep Edit in the bookmark list.
- [ ] Compose tests compare transport bounds before/after feedback, tap inert message areas, assert Undo semantics, and verify repeated skip taps cannot hit Undo. Run unit/Compose tests and inspect small screen, large font, dark mode, screen reader. Commit `feat: add unobtrusive navigation undo`.

## Task 7: History browsing, restoration, and retention controls

**Files:** Create `A/ui/records/HistoryViewModel.kt`, `HistoryScreen.kt`, `RestorePositionSheet.kt`, `RetainedRecordsScreen.kt`; modify navigation/details/player/settings screens, `P/RecordingCoordinator.kt`, `A/di/AppContainer.kt`, `RemoteConnectionCoordinator.kt`. Add `HistoryViewModelTest.kt`, Android `HistoryRecoveryTest.kt`.

**Interfaces:** Consume `sessions`, `events`, `restore`, `clearHistory`, `retainedBooks`, and `deleteRecords`. `HistoryViewModel` exposes `loadMoreSessions()`, `loadEvents(sessionId: String)`, `restore(position: SavedPosition)`, `bookmark(position: SavedPosition)`, and `clear()`. Page sessions/events in batches of 50 with cursor-based loading; preserve scroll/expanded IDs during updates.

- [ ] Write restoration and clear-race tests:

```kotlin
assertEquals(EventKind.RECOVERY, repository.events.last().kind)
assertEquals(beforeRestore, repository.events.last().origin)
assertEquals(selectedPosition, repository.events.last().actual)
assertFalse(player.playWhenReady)
assertFalse(records.append(staleEvent, oldGeneration, null))
```

Use the coordinator fake from Task 3 for `repository`, the adapter fake from Task 4 for `player`, and a real Room generation case for the final assertion. Run the relevant tests before implementation.
- [ ] Implement grouped history with session start/last context, expandable transitions, selectable seek endpoints, secondary checkpoint expansion, interrupted labels, and pre-history resume point. Navigation-only groups never imply listening. Restore requires explicit action, uses resolver, persists origin before move, finalizes observed destination with completion-policy progress, and pauses. Saving a history position as a bookmark does not move the player.
- [ ] Implement confirmed history clearing through the service while loaded, otherwise repository transaction. Invalidate Undo and begin a new generation/session boundary after clearing. Add retained-book management and separate confirmed personal-record deletion; stop/flush an affected loaded book before deletion so late writes cannot recreate it. Retain catalog data when only records are deleted; new listening may create fresh history after the user resumes. Update disconnect/removal confirmation text to explain retained personal records.
- [ ] Verify unavailable media offers inspection/export and explicit relinking rather than a guessed seek. Run tests and Android recovery flow, including restart-completed-book history. Commit `feat: browse and restore listening history`.

## Task 8: Stream archive export and validate import staging

**Files:** Create `D/records/ArchiveModels.kt`, `ArchiveCodec.kt`, `ArchiveValidator.kt`, `RecordsArchive.kt`; add Android `ArchiveCodecTest.kt` and JVM `ArchiveValidatorTest.kt`. Extend `RecordsDao.kt` for consistent snapshot export and private import staging. Create sanitized JSON fixtures under `data/local/src/test/resources/records/`.

**Interfaces:** Define `ArchiveReport(val added: Long, val unchanged: Long, val conflicting: Long, val unmatched: Long)`, `StagedArchive(val id: String, val report: ArchiveReport)`. `RecordsArchive` exposes `suspend fun export(recordBookId: String?, output: OutputStream)`, `suspend fun stage(input: InputStream): StagedArchive`, `suspend fun commit(stageId: String): ArchiveReport`, `suspend fun discard(stageId: String)`. Stage IDs address private app-controlled files/tables, never imported filesystem paths.

- [ ] Add codec fixtures with multipart bookmarks, interrupted and pending operations, snapshots, sessions, and immutable events. Specify schema `format: "omnitome-records", version: 1` and arrays `books`, `layouts`, `bookmarks`, `sessions`, `events`. Serialize int64 coordinates as JSON decimal integers and parse exactly; reject fractional, overflow, duplicate keys/IDs, invalid enum values, negative coordinates, missing references, and duplicate session sequences. Require UTF-8. No resource URI fields are accepted in v1.
- [ ] Write validator tests around boundaries:

```kotlin
assertEquals(100L * 1024 * 1024, ArchiveValidator.MAX_BYTES)
assertEquals(1_000_000L, ArchiveValidator.MAX_RECORDS)
assertFalse(ArchiveValidator.supportsVersion(2))
assertTrue(ArchiveValidator.supportsVersion(1))
```

Supplement with streaming fixtures that exceed bytes/records during reading, malformed trailing content, nonexistent part snapshots, and source-looking strings in ordinary notes. Strings in notes remain inert text and never become network/file requests. Run data tests before implementation.
- [ ] Implement `ArchiveCodec` with Android `JsonReader`/`JsonWriter`, IO dispatcher, cancellation checks per record, and a counted bounded input stream. Implement pure `ArchiveValidator` constants/version/record validation for JVM tests. Run codec tests instrumented because platform JSON classes are not executable under the ordinary stubbed JVM test runtime.
- [ ] Export a database snapshot to a private temporary file in one read transaction; stream that snapshot to the caller's output after releasing the transaction. Remove temporary files on completion/cancellation and sweep abandoned app-created archive files on startup. Do not hold a transaction while waiting on a slow document provider. Stage import privately; validation must finish before modifying live personal records. Failed document writes never report success; explain that a partial output may remain with the provider.
- [ ] Verify snapshot consistency under concurrent events, round-trip exact coordinates/notes, cancellation, output exceptions, huge inputs with bounded memory, unsupported schema, and excluded secrets/resources. Commit `feat: export and validate personal record archives`.

## Task 9: Merge archives and link unmatched records

**Files:** Create `D/records/ArchiveMerger.kt`, `RecordLinker.kt`, `A/ui/records/ArchiveViewModel.kt`, `ArchiveScreen.kt`, `RecordLinkScreen.kt`; modify `RecordsArchive.kt`, `RecordsDao.kt`, navigation/settings/retained-record screens. Add Android `ArchiveMergeTest.kt`, app `ArchiveViewModelTest.kt`, and model `RecordLinkTest.kt`.

**Interfaces:** `RecordLinker.link(recordBookId: String, catalogBookId: String, partMapping: Map<String, String>): Result<Unit>` validates an explicit one-to-one mapping and offsets before enabling resolution. Store a separate approved revision/part mapping without rewriting immutable imported events. Extend `PositionResolver.resolve` with optional `approvedMapping: Map<String, String> = emptyMap()` and `approvedRevision: String? = null`; only accept mappings previously validated by RecordLinker. `RecordsArchive.resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean)` records choices before commit.

- [ ] Add merge tests using a real staged archive:

```kotlin
val first = archives.commit(archives.stage(inputCopy()).id)
val second = archives.commit(archives.stage(inputCopy()).id)
assertTrue(first.added > 0)
assertEquals(0L, second.added)
assertEquals(first.added, second.unchanged)
```

`inputCopy()` returns a fresh stream over the same valid fixture. Add separate immutable-ID conflict, edited-bookmark conflict, clock reversal, cross-install book IDs, account mismatch, and stale linked catalog cases. Run tests before implementation.
- [ ] Merge immutable IDs transactionally; reject a conflicting immutable event/session payload without partial writes. Separate session identity (book, start, navigation-only flag) from closure state and local interruption bookkeeping. Accept a compatible open→closed session update only when it preserves identity and agrees with its terminal events; retain a locally closed session when importing an older open snapshot. Treat a compatible pending→completed event as operation finalization only when its origin/request and identity match; never downgrade a finalized local operation from an older archive. Conflicting completed destinations reject the import. Local session ordinals are not portable identity: assign fresh local ordinals for imported sessions while preserving within-session sequence numbers. Keep conflicting editable bookmark fields local by default; expose keep-local/use-imported choices. Revalidate at commit to detect concurrent local edits; report renewed conflicts instead of overwriting. Count only actual changes in the returned report.
- [ ] Import does not replace resume or move playback. Match only a known portable personal ID with compatible stored layout, or an existing explicitly approved link; newly imported books remain unmatched when no trustworthy local mapping exists. Relinking suggestions can use title/author but cannot auto-select. Let the user map source parts to target parts and validate offsets/revision compatibility before enabling restore. Mapping does not grant access or trigger network calls.
- [ ] Use `ActivityResultContracts.CreateDocument("application/json")` and `OpenDocument` from app routes. Show readable-history/notes disclosure, archive-merge/deletion-restoration explanation, import summary, conflicts, and unmatched links. Run on IO, retain workflow state across rotation, disable duplicate import commits, and discard cancelled staging. Single-book and all-record export are available from their respective screens.
- [ ] Verify idempotence after interruption, explicit conflict resolution, no progress overwrite, offline unmatched inspection, and same-title/different-edition rejection. Commit `feat: import and relink personal records`.

## Task 10: Integrated acceptance and release evidence

**Files:** Create `docs/superpowers/plans/bookmarks-listening-history-verification.md`; modify `README.md`, `tools/e2e/run_e2e.py` only as needed for new selectors/flows, and relevant E2E parser tests. Add Android end-to-end tests under `app/src/androidTest/kotlin/com/omnitome/app/records/` for capture→seek→Undo→history→export/import.

- [ ] Add device assertions using generated, noncopyrighted test audio. Bookmark during playback, scrub across part boundary, skip repeatedly, Undo, restore an older endpoint, kill/reopen, export, import twice, clear history, remove/relink book, and disconnect a remote source. Assert exact saved positions within measured player timing tolerance; record that tolerance with results.
- [ ] Run `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain` and `python3 -m unittest discover -s tools/e2e -p 'test_*.py'`. Run `./gradlew :data:local:connectedDebugAndroidTest :playback:connectedDebugAndroidTest :app:connectedDebugAndroidTest --console=plain` with `ANDROID_SERIAL` set to the explicitly selected device. Record unavailable gates rather than treating them as passing.
- [ ] Install the newly built APK before UI verification. Run the existing local E2E harness only with exact serial and authorized reset scope. Record regression results separately from new tests. Exercise live remote playback with a controlled account if available; no server configuration or credential changes are part of this plan.
- [ ] Capture UI evidence for small display, large text, dark mode, and screen reader. Verify reserved feedback space, inert message surfaces, minimum action targets, focus order, and extended timeout. Physically verify headset controls, screen-off capture, interruptions, and sleep timer or list them as remaining device gates.
- [ ] Fault-inject full/unavailable storage and interrupted writes; force-kill between seek preparation and completion. Populate a large history and check that browsing remains paginated and export staging does not block playback checkpoints for an unacceptable period. If snapshot copying causes missed checkpoint targets, revise export to use a bounded consistent snapshot strategy before claiming acceptance.
- [ ] Review spec criteria 1–10 and document actual command outputs, device/API/server versions, unresolved failures, and feature limitations. Update README with local-only retention, export responsibility, clear/import semantics, and recovery limits. Commit `docs: record bookmark and history verification` only after evidence is recorded accurately.

## Plan self-review and handoff

Coverage: quick bookmarks→Task 5; sessions/events/checkpoints→Tasks 2–4; stable positions→Tasks 1/9; Undo/accessibility→Task 6; restoration/clearing→Task 7; disconnect/removal retention→Tasks 2/4/7; archives/conflicts/relinking→Tasks 8/9; all acceptance/device gates→Task 10.

Critical ordering: finish Task 4 before exposing bookmark capture or history recovery; finish Task 8 validation before implementing Task 9 live merge. Task 6 consumes completed service events, never UI slider previews. Database migration, event recording, and import merge each require real persistence tests; Compose behavior requires device/UI checks.

Execution options after plan review: inline task-by-task execution with checkpoints, or delegated task execution if the user chooses it. Do not start implementation as part of this planning request.

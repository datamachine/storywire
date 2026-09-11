# Task 1 reliability delivery

Implemented targeted controller/catalog coordination without moving book identity into the service.

## Changes

- `core/model/.../BookMath.kt`: unknown-duration parts retain seek ownership instead of being skipped. `PlaybackProgress.kt`: nullable part index/offset preserve old whole-book progress compatibility.
- `data/local/.../db/{ProgressEntity,OmnitomeDatabase,CatalogDao}.kt`: Room v2 additive nullable-column migration; exported `schemas/com.omnitome.data.local.db.OmnitomeDatabase/2.json`; aggregate inserts run in one transaction; checkpoint existence check and insert run in one transaction so deletion cannot race a foreign-key insert.
- `data/local/build.gradle.kts`: Room schema export location. `CatalogMapper.kt`: round-trip part coordinates. `LocalLibraryRepository.kt`: serialized imports, same-resource-set deduplication, cancellation-preserving import results, transactional writes. `saf/SafBookImporter.kt`: persisted permission failure reaches import error.
- `playback/.../{PlaybackController,PlaybackState,SleepTimer}.kt`: connection mutex and one polling job, stop/clear, part resume and seek, retry/error message, speed on load, relative skip within current part for unknown duration, monotonic elapsed-realtime sleep countdown.
- `app/.../di/AppContainer.kt`: serialized restore/load/remove/clear, restore once with active-session guard, safe checkpoint error handling, part checkpoint coordinates, default speed, skip preference flow, timer cancellation on active-book removal/clear.
- Library, details and settings ViewModels route playback/removal through container. Library exposes import busy state with finally cleanup. Navigation startup delegates connection/restoration to container.

## UI API contract

- `LibraryViewModel.isImporting: StateFlow<Boolean>`; existing `importError` retains error details.
- `AppContainer.skipIntervalMs: StateFlow<Long>`.
- `AppContainer.playBook(book, positionMs: Long? = null, partIndex: Int? = null)`: null position resumes persisted coordinates; already active book continues without resetting; explicit position starts at a book offset; explicit part starts that part at zero.
- `BookDetailsViewModel.resume()`, `playFromStart()`, `playAt(positionMs)`, `playPart(index)`.
- `PlaybackController.seekToPart(index, offsetMs = 0L)` supports synthetic part navigation without ambiguous whole-book offsets.
- `PlaybackController.retry()` prepares and plays retained items; `PlaybackState.errorMessage: String?` supplies actionable text.
- `AppContainer.deleteBook(id)` and `clearLibrary()` stop affected playback and cancel timer before catalog deletion.

## Verification

- Observed unknown-duration regression fail before correction (20 tests, 1 failure at first-part seek assertion).
- `./gradlew :core:model:testDebugUnitTest :data:local:testDebugUnitTest :playback:testDebugUnitTest :app:compileDebugKotlin --console=plain`: successful.
- After DAO checkpoint tests, `./gradlew :data:local:testDebugUnitTest :core:model:testDebugUnitTest :app:compileDebugKotlin --console=plain`: successful. 39 JVM tests total, zero failures. Playback module has no JVM tests.
- Two added DAO-body tests verify absent-book checkpoints are discarded and part coordinates retained. These do not simulate SQLite isolation/rollback.
- Existing BookFactory redundant-Elvis compiler warning remains.
- Follow-up completed-book correction makes default Play restart at zero, including an already-loaded completed book. Follow-up app compilation encountered concurrent UI `CoverImage.kt` receiver errors; UI implementer notified and owns final integrated compilation.

## Validation limits

No physical-device validation in this task. Room migration upgrade and rollback need Android database tests; only schema v2 is exported because v1 previously disabled schema export. Process-death service identity reconciliation remains the documented subsequent milestone. Unknown-duration relative skips stay within the current part; cross-part whole-book seeking cannot infer unknown lengths. Resource deduplication compares exact URI sets, so distinct provider aliases are not canonicalized. Controller lifecycle, real permission loss, background playback and sleep expiry remain device checks. Checkpoint persistence failures are logged and do not terminate periodic checkpoint collection.

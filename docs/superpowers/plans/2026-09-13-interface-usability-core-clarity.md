# Interface Usability Core Clarity Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make playback and download state readable at a glance and remove the player’s persistent blank feedback panels without changing playback or download behavior.

**Architecture:** Keep state decisions in small pure UI-logic functions and let existing ViewModels/controllers continue to own commands. The player will render feedback only when visible, while details and downloads use explicit action/status labels for transfer state. Book details will observe the existing playback controller so its primary action agrees with the current transport state.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, Kotlin/JVM unit tests, Gradle.

## Global Constraints

- Preserve whole-book playback, seeking, bookmark, history, and verified offline-download behavior.
- Use the existing theme colors and Compose components; do not add dependencies.
- Do not expose a partial download as offline-ready.
- Do not display inferred listening duration.
- Keep all interactive controls at least 48dp and accessible by semantic label.
- Do not stage or modify the pre-existing untracked `artifacts/`, `.superpowers/brainstorm/`, or `handoff.md` files.

---

### Task 1: Explicit playback action labels

**Files:**
- Create: `app/src/main/kotlin/com/omnitome/app/ui/player/PlaybackAction.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/player/PlaybackActionTest.kt`

**Interfaces:**
- Produces `playbackActionLabel(isActive: Boolean, isPlaying: Boolean, isBuffering: Boolean, hasError: Boolean, hasSavedProgress: Boolean): String`.
- Produces `playbackAction(isActive: Boolean, isPlaying: Boolean, isBuffering: Boolean, hasError: Boolean, hasSavedProgress: Boolean): PlaybackAction` where `PlaybackAction` is `Play`, `Resume`, `Pause`, `Loading`, or `Retry`.

- [ ] **Step 1: Write the failing test**

```kotlin
@Test
fun savedProgressWithoutActiveTransportUsesResumeListening() {
    assertEquals(
        PlaybackAction.Resume,
        playbackAction(isActive = false, isPlaying = false, isBuffering = false, hasError = false, hasSavedProgress = true),
    )
    assertEquals(
        "Resume listening",
        playbackActionLabel(false, false, false, false, true),
    )
}

@Test
fun activeTransportUsesPauseAndBufferingAndErrorsHavePriority() {
    assertEquals(PlaybackAction.Pause, playbackAction(true, true, false, false, true))
    assertEquals(PlaybackAction.Loading, playbackAction(true, false, true, false, true))
    assertEquals(PlaybackAction.Retry, playbackAction(true, false, false, true, true))
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlaybackActionTest`

Expected: compilation failure because `PlaybackAction`, `playbackAction`, and `playbackActionLabel` do not exist.

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.omnitome.app.ui.player

enum class PlaybackAction { Play, Resume, Pause, Loading, Retry }

fun playbackAction(
    isActive: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasError: Boolean,
    hasSavedProgress: Boolean,
): PlaybackAction = when {
    hasError -> PlaybackAction.Retry
    isActive && isBuffering -> PlaybackAction.Loading
    isActive && isPlaying -> PlaybackAction.Pause
    hasSavedProgress -> PlaybackAction.Resume
    else -> PlaybackAction.Play
}

fun playbackActionLabel(
    isActive: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasError: Boolean,
    hasSavedProgress: Boolean,
): String = when (playbackAction(isActive, isPlaying, isBuffering, hasError, hasSavedProgress)) {
    PlaybackAction.Play -> "Play"
    PlaybackAction.Resume -> "Resume listening"
    PlaybackAction.Pause -> "Pause"
    PlaybackAction.Loading -> "Loading…"
    PlaybackAction.Retry -> "Retry playback"
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlaybackActionTest`

Expected: all tests in `PlaybackActionTest` pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/player/PlaybackAction.kt app/src/test/kotlin/com/omnitome/app/ui/player/PlaybackActionTest.kt
git commit -m "feat: add explicit playback action labels"
```

### Task 2: Explicit download status and action copy

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsUiLogic.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/downloads/DownloadsUiLogicTest.kt`

**Interfaces:**
- Keeps `downloadAction(state: OfflineDownloadState?): String` as the existing call site API, but returns explicit download-scoped labels.
- Adds `downloadStatus(state: OfflineDownloadState, errorMessage: String?): String` for list/detail status copy.

- [ ] **Step 1: Write the failing test**

Change the existing expectations and add state coverage:

```kotlin
@Test
fun pausedDownloadUsesDownloadScopedResumeLabel() {
    assertEquals("Resume download", downloadAction(OfflineDownloadState.PAUSED))
}

@Test
fun downloadingUsesDownloadScopedPauseLabel() {
    assertEquals("Pause download", downloadAction(OfflineDownloadState.DOWNLOADING))
}

@Test
fun signInAndCompleteStatesExplainAvailability() {
    assertEquals("Sign in to continue download", downloadAction(OfflineDownloadState.NEEDS_SIGN_IN))
    assertEquals("Available offline", downloadStatus(OfflineDownloadState.DOWNLOADED, null))
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.downloads.DownloadsUiLogicTest`

Expected: failures for the old `Pause`/`Resume`/`Retry` strings and an unresolved `downloadStatus` reference.

- [ ] **Step 3: Write minimal implementation**

Implement these mappings:

```kotlin
fun downloadAction(state: OfflineDownloadState?): String = when (state) {
    null -> "Download"
    OfflineDownloadState.QUEUED -> "Cancel download"
    OfflineDownloadState.WAITING_FOR_WIFI -> "Cancel download"
    OfflineDownloadState.DOWNLOADING -> "Pause download"
    OfflineDownloadState.PAUSED -> "Resume download"
    OfflineDownloadState.NEEDS_SIGN_IN -> "Sign in to continue download"
    OfflineDownloadState.FAILED -> "Retry download"
    OfflineDownloadState.VERIFYING -> "Checking download…"
    OfflineDownloadState.DOWNLOADED -> "Available offline"
    OfflineDownloadState.REMOVING -> "Removing download…"
}

fun downloadStatus(state: OfflineDownloadState, errorMessage: String?): String = when (state) {
    OfflineDownloadState.QUEUED -> "Queued"
    OfflineDownloadState.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
    OfflineDownloadState.DOWNLOADING -> "Downloading"
    OfflineDownloadState.PAUSED -> "Download paused"
    OfflineDownloadState.NEEDS_SIGN_IN -> errorMessage ?: "Sign in required to download"
    OfflineDownloadState.FAILED -> errorMessage ?: "Download failed"
    OfflineDownloadState.VERIFYING -> "Checking download"
    OfflineDownloadState.DOWNLOADED -> "Available offline"
    OfflineDownloadState.REMOVING -> "Removing download"
}
```

`QUEUED` and `WAITING_FOR_WIFI` use Cancel as their available command; the status text carries their state. Existing ViewModel callbacks remain unchanged.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.downloads.DownloadsUiLogicTest`

Expected: all download UI logic tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsUiLogic.kt app/src/test/kotlin/com/omnitome/app/ui/downloads/DownloadsUiLogicTest.kt
git commit -m "feat: clarify download state actions"
```

### Task 3: Remove persistent empty feedback surfaces

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/player/PlayerFeedbackState.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/player/PlayerFeedback.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/records/BookmarkUiLogic.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/player/PlayerScreen.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/player/PlayerFeedbackTest.kt`
- Modify: the existing bookmark UI logic test that asserts `bookmarkFeedbackSlotHeightDp`

**Interfaces:**
- `playerFeedbackSlotHeightDp(hasMessage)` and `bookmarkFeedbackSlotHeightDp(hasMessage)` return 0 when no message is visible and 64 when one is visible.
- Visible feedback remains live-region content with Undo/Edit/Retry callbacks and no behavior changes.

- [ ] **Step 1: Write the failing test**

Replace the old fixed-height assertions with:

```kotlin
@Test
fun playerFeedbackDoesNotReserveSpaceWhenHidden() {
    assertEquals(0, playerFeedbackSlotHeightDp(false))
    assertEquals(64, playerFeedbackSlotHeightDp(true))
}
```

Add the equivalent assertion to the bookmark UI logic test:

```kotlin
@Test
fun bookmarkFeedbackDoesNotReserveSpaceWhenHidden() {
    assertEquals(0, bookmarkFeedbackSlotHeightDp(false))
    assertEquals(64, bookmarkFeedbackSlotHeightDp(true))
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlayerFeedbackTest --tests com.omnitome.app.ui.records.BookmarkUiLogicTest`

Expected: the old fixed-height implementation fails the `0` assertions.

- [ ] **Step 3: Write minimal implementation**

Change both helpers to return `if (hasMessage) 64 else 0`. In `PlayerFeedbackSlot` and `BookmarkFeedbackSlot`, apply the helper’s resulting height. When height is zero, return an empty `Spacer` without a `Surface`; when height is 64, retain the current surface, semantics, progress indicator, and action content. This prevents an empty white surface from appearing between the timeline and transport controls.

`PlayerFeedbackSlot` should use the same content-sized message treatment for visible feedback but may retain a 64dp minimum to keep one-frame feedback changes stable. Do not change timeout, Undo state, error handling, or bookmark save commands.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlayerFeedbackTest --tests com.omnitome.app.ui.records.BookmarkUiLogicTest`

Expected: all selected tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/player/PlayerFeedbackState.kt app/src/main/kotlin/com/omnitome/app/ui/player/PlayerFeedback.kt app/src/main/kotlin/com/omnitome/app/ui/records/BookmarkUiLogic.kt app/src/main/kotlin/com/omnitome/app/ui/player/PlayerScreen.kt app/src/test/kotlin/com/omnitome/app/ui/player/PlayerFeedbackTest.kt app/src/test/kotlin/com/omnitome/app/ui/records/BookmarkUiLogicTest.kt
git commit -m "fix: collapse hidden player feedback slots"
```

### Task 4: Integrate explicit state into details and download list

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/details/BookDetailsScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsScreen.kt`

**Interfaces:**
- Details reads the existing playback state/current book and passes an explicit `playbackAction` and callback into `BookDetailsContent`.
- Download rows call `downloadStatus` for supporting copy and use `downloadAction` only for the transfer command.

- [ ] **Step 1: Write the failing test**

Add pure coverage to `PlaybackActionTest` for details semantics:

```kotlin
@Test
fun completedSavedProgressStartsFresh() {
    assertEquals("Play", playbackActionLabel(false, false, false, false, false))
}
```

The existing compilation and UI logic tests provide the integration guard: details and downloads must compile against the new labels/functions.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlaybackActionTest`

Expected: this fails until the new test file from Task 1 exists; after Task 1 it passes, establishing the state contract before integration.

- [ ] **Step 3: Write minimal implementation**

In `BookDetailsScreen`, collect `container.playbackController.state` and `currentBook`. Determine `isCurrentBook` by matching IDs. Derive `hasSavedProgress` from the details book progress (`hasStarted && !isComplete`) and use `playbackAction` with the current controller state only when this details book is current. Route `Pause`/`Resume` through `playbackController.playPause`; route a non-current book through the existing `vm.resume()`/`onPlay` callback. Keep the existing restart action separate. Pass the resulting label/action callback to `BookDetailsContent` and replace the bare `Resume`/`Play` text.

In the details download group, show `downloadStatus` as the supporting line. Keep `Available offline` as status and expose removal as `Remove download`; do not call the action label `Play offline` because the primary playback action already controls playback. For active transfers, use the explicit download command from `downloadAction`.

In `DownloadsScreen`, use `downloadStatus(download.state, download.errorMessage)` for the status line. Keep buttons’ callbacks and state gating unchanged, but label them `Pause download`, `Resume download`, `Retry download`, or `Cancel download` according to `downloadAction`. Add a cover thumbnail only if the existing `DownloadListItem.book?.cover` is already available; otherwise do not introduce a new data request in this slice.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlaybackActionTest --tests com.omnitome.app.ui.downloads.DownloadsUiLogicTest --tests com.omnitome.app.ui.player.PlayerNavigationTest`

Expected: selected tests pass and the Compose sources compile.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/details/BookDetailsScreen.kt app/src/main/kotlin/com/omnitome/app/ui/downloads/DownloadsScreen.kt
git commit -m "feat: align playback and download actions"
```

### Task 5: Verify the completed core-clarity slice

**Files:**
- No new files; inspect the commits and current diff.

- [ ] **Step 1: Run focused tests**

Run: `./gradlew :app:testDebugUnitTest --tests com.omnitome.app.ui.player.PlaybackActionTest --tests com.omnitome.app.ui.player.PlayerFeedbackTest --tests com.omnitome.app.ui.downloads.DownloadsUiLogicTest --tests com.omnitome.app.ui.player.PlayerNavigationTest`

Expected: `BUILD SUCCESSFUL` with zero failed tests.

- [ ] **Step 2: Run app lint and debug compilation**

Run: `./gradlew :app:lintDebug :app:compileDebugKotlin`

Expected: both tasks complete successfully without new errors.

- [ ] **Step 3: Inspect the diff for scope and semantics**

Run: `git diff --check && git status --short && git diff --stat HEAD~4..HEAD`

Confirm only the planned app UI/tests and this plan’s commits are included; pre-existing untracked artifacts remain untouched.

- [ ] **Step 4: Capture manual states when an Android target is available**

Exercise: player with no feedback, navigation feedback with Undo, bookmark save feedback, active playback, paused playback, details for the current book, paused download, failed download, and verified download. Check compact portrait at normal and enlarged text, keyboard open in connection settings, and system navigation bars. Record any device-only clipping as a follow-up; do not infer it from stale screenshots.

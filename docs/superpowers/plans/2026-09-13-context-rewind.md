# Context Rewind Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Automatically replay a bounded amount of audiobook content after a long pause, with a persisted Playback setting toggle and Undo feedback.

**Architecture:** Keep rewind thresholds in a pure playback policy. The service-owned `RecordingPlayer` applies rewind before resuming within one service lifetime so notification and headset resumes share the behavior; `AppContainer` applies the same policy to saved progress restored after process recreation. The existing recorded seek and feedback/Undo paths carry the automatic adjustment.

**Tech Stack:** Kotlin, Android Media3, Jetpack Compose, DataStore Preferences, JVM unit tests, Gradle.

## Global Constraints

- Rewind is disabled under five minutes, then 10 seconds, 30 seconds, or 60 seconds at the approved break thresholds.
- The setting is enabled by default and persisted across restarts.
- Explicit position selection suppresses automatic context rewind.
- Rewind clamps at the beginning of the book and uses existing navigation serialization.
- Do not modify unrelated dirty worktree files.

### Task 1: Pure policy and setting contract

**Files:**
- Modify: `playback/src/main/kotlin/com/omnitome/playback/PlaybackPolicy.kt`
- Create: `playback/src/test/kotlin/com/omnitome/playback/PlaybackPolicyTest.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/PreferencesStore.kt`

- [x] Write threshold and invalid-clock tests first, run them, and confirm failure.
- [x] Implement the approved `rewindForPause` thresholds and add the `contextRewindEnabled` DataStore flow/setter with default `true`.
- [x] Run playback and local unit tests.

### Task 2: Settings UI

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsViewModel.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/settings/SettingsUiLogicTest.kt`

- [x] Add a state flow and setter for the preference.
- [x] Add the Playback switch labeled `Context rewind` with helper text explaining that it replays audio after a break.
- [x] Add a small pure copy helper test so the visible label and description remain stable.
- [x] Run app unit tests.

### Task 3: Service resume rewind and recorded Undo event

**Files:**
- Modify: `playback/src/main/kotlin/com/omnitome/playback/RemotePlaybackDependencies.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/OmnitomeApplication.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/RecordingPlayer.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/PlaybackController.kt`
- Modify: `playback/src/main/kotlin/com/omnitome/playback/RecordingCommands.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/player/PlayerScreen.kt`

- [x] Add a default dependency query for the enabled setting and keep the application cache updated from DataStore.
- [x] Track a monotonic service break timestamp when active playback becomes paused; suppress it for buffering and explicit seeks.
- [x] Before an eligible resume, hold play intent, issue one recorded `context_rewind` seek, then restore play intent; clear the break even when the seek cannot be applied.
- [x] Mark context navigation as feedback/Undo eligible and transport its adjustment amount through the existing custom-command bridge.
- [x] Render `Rewound N seconds to recover context` in the player feedback slot.
- [x] Add JVM tests for the policy-to-resume decision and one-adjustment behavior before each production change.

### Task 4: Process recreation and app-level restore

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/OmnitomeApplication.kt`
- Modify: `playback/src/test/kotlin/com/omnitome/playback/PlaybackPolicyTest.kt`

- [x] Apply the same policy to saved progress when restoring the last book after process recreation, using the persisted context-resume timestamp as the break boundary.
- [x] Suppress adjustment for explicit `positionMs`/`partIndex` starts and completed books.
- [x] Ensure the pause observer persists a break boundary and does not treat buffering as a pause.
- [x] Run the focused module tests and compile the app.

### Task 5: Verification

- [x] Run `./gradlew testDebugUnitTest`.
- [x] Run `./gradlew assembleDebug`.
- [x] Run `git diff --check` and inspect the final diff for scope and copy.
- [x] Commit only the plan and implementation files for this feature.

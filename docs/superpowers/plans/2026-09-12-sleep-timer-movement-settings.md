# Sleep Timer Movement Reset Settings Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist a Playback setting that makes an active sleep timer reset to its original duration when qualifying phone movement is detected.

**Architecture:** Keep the setting in the existing DataStore-backed `PreferencesStore`. Keep motion monitoring in the `playback` module beside `SleepTimer`, behind a `MotionResetMonitor` interface so timer tests can use a fake monitor. `AppContainer` reads the setting when starting a timer and the Settings screen exposes it as a Material 3 switch.

**Tech Stack:** Kotlin 2.4.10, Android SDK 37, AndroidX DataStore Preferences 1.2.1, Android SensorManager, Kotlin coroutines, JUnit 4, Jetpack Compose Material 3.

## Global Constraints

- The persisted preference is named `resetSleepTimerOnMovement` and defaults to `false`.
- A movement reset returns the timer to the full duration originally selected by the user.
- The preference applies when a timer starts; changing it does not alter an already-running timer.
- Monitoring is active only while an enabled sleep timer is active.
- Movement uses filtered accelerometer data, a `2.5 m/s²` threshold, and a `1 second` cooldown.
- Missing or unusable accelerometer hardware leaves ordinary sleep-timer behavior working without a crash.
- No runtime permission or new production dependency is added.
- Use the existing application-scoped `SleepTimer`, `PreferencesStore`, and scrollable Settings Playback section.
- Do not modify or stage the pre-existing untracked files in the repository.

---

## Files Map

- Modify `data/local/src/main/kotlin/com/omnitome/data/local/PreferencesStore.kt` to add the DataStore key, flow, default, and setter.
- Create `data/local/src/androidTest/kotlin/com/omnitome/data/local/PreferencesStoreTest.kt` to verify the movement preference default and persistence.
- Create `playback/src/main/kotlin/com/omnitome/playback/MotionResetMonitor.kt` for the monitor interface and `SensorManager` implementation.
- Create `playback/src/main/kotlin/com/omnitome/playback/LinearAccelerationDetector.kt` for deterministic gravity filtering and threshold/cooldown decisions.
- Create `playback/src/test/kotlin/com/omnitome/playback/LinearAccelerationDetectorTest.kt` for movement classification.
- Modify `playback/src/main/kotlin/com/omnitome/playback/SleepTimer.kt` to inject the monitor and clock, store the original duration, reset deadlines, and clean up monitoring.
- Create `playback/src/test/kotlin/com/omnitome/playback/SleepTimerTest.kt` for timer/monitor lifecycle and reset behavior.
- Modify `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt` to assemble the production monitor and pass the persisted preference to new timers.
- Modify `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsViewModel.kt` to expose and persist the new setting.
- Modify `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt` to render the new Playback switch.

## Baseline

Before changing production code, run:

```bash
./gradlew test
```

Expected: the existing JVM test suites pass. If the baseline fails, record the failing task and test before proceeding so new failures are not confused with existing repository state.

## Task 1: Persist and expose the movement-reset preference

**Files:**
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/PreferencesStore.kt`
- Test: `data/local/src/androidTest/kotlin/com/omnitome/data/local/PreferencesStoreTest.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsViewModel.kt`

**Interfaces:**
- Produces `PreferencesStore.resetSleepTimerOnMovement: Flow<Boolean>` with a `false` fallback.
- Produces `PreferencesStore.setResetSleepTimerOnMovement(enabled: Boolean)`.
- Produces `SettingsViewModel.resetSleepTimerOnMovement: StateFlow<Boolean>` and `setResetSleepTimerOnMovement(enabled: Boolean)`.

- [ ] **Step 1: Write the failing persistence test**

Create an Android test that clears only the settings DataStore file for the test application context, constructs `PreferencesStore`, verifies the default, writes `true`, and reads `true` from the flow:

```kotlin
@RunWith(AndroidJUnit4::class)
class PreferencesStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clearSettingsFile() {
        context.filesDir.resolve("datastore/settings.preferences_pb").delete()
    }

    @Test
    fun movementResetDefaultsToFalseAndPersistsTrue() = runBlocking {
        val store = PreferencesStore(context)

        assertFalse(store.resetSleepTimerOnMovement.first())

        store.setResetSleepTimerOnMovement(true)

        assertTrue(store.resetSleepTimerOnMovement.first())
    }
}
```

Use the existing `AndroidJUnit4`, `ApplicationProvider`, `runBlocking`, and JUnit assertion conventions already used under `data/local/src/androidTest`.

- [ ] **Step 2: Run the new test and confirm it fails for the missing API**

Run:

```bash
./gradlew :data:local:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.PreferencesStoreTest
```

Expected: compilation fails because `resetSleepTimerOnMovement` and `setResetSleepTimerOnMovement` do not exist yet. If the environment has no connected device, use the compile output to confirm the source-level missing-symbol failure before continuing and run the test on the configured Android device when available.

- [ ] **Step 3: Add the DataStore key, flow, and setter**

In `PreferencesStore`, add the boolean import and key beside the existing playback keys:

```kotlin
import androidx.datastore.preferences.core.booleanPreferencesKey

private object Keys {
    // existing keys remain unchanged
    val RESET_SLEEP_TIMER_ON_MOVEMENT = booleanPreferencesKey("reset_sleep_timer_on_movement")
}

val resetSleepTimerOnMovement: Flow<Boolean> =
    context.dataStore.data.map { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] ?: false }

suspend fun setResetSleepTimerOnMovement(enabled: Boolean) {
    context.dataStore.edit { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] = enabled }
}
```

Keep the key inside the existing `Keys` object and keep `false` as the only default.

- [ ] **Step 4: Run the persistence test and verify it passes**

Run:

```bash
./gradlew :data:local:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.PreferencesStoreTest
```

Expected: the new test passes with zero failures.

- [ ] **Step 5: Expose the preference from `SettingsViewModel`**

Add the state flow next to the existing speed, skip, and theme flows:

```kotlin
val resetSleepTimerOnMovement: StateFlow<Boolean> = prefs.resetSleepTimerOnMovement
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

fun setResetSleepTimerOnMovement(enabled: Boolean) {
    viewModelScope.launch { prefs.setResetSleepTimerOnMovement(enabled) }
}
```

- [ ] **Step 6: Run the affected JVM compilation/tests**

Run:

```bash
./gradlew :app:testDebugUnitTest :data:local:testDebugUnitTest
```

Expected: both tasks complete successfully. The Android persistence test remains the source of truth for DataStore behavior and is rerun in Step 4 when a device is available.

- [ ] **Step 7: Commit the preference layer**

```bash
git add data/local/src/main/kotlin/com/omnitome/data/local/PreferencesStore.kt data/local/src/androidTest/kotlin/com/omnitome/data/local/PreferencesStoreTest.kt app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsViewModel.kt
git commit -m "feat: persist sleep timer movement preference"
```

## Task 2: Implement deterministic movement detection and the Android monitor

**Files:**
- Create: `playback/src/main/kotlin/com/omnitome/playback/LinearAccelerationDetector.kt`
- Create: `playback/src/main/kotlin/com/omnitome/playback/MotionResetMonitor.kt`
- Test: `playback/src/test/kotlin/com/omnitome/playback/LinearAccelerationDetectorTest.kt`

**Interfaces:**
- Consumes raw accelerometer samples `(timestampMs, x, y, z)` in the detector.
- Produces `LinearAccelerationDetector.onSample(...): Boolean`.
- Produces `MotionResetMonitor.start(onMovement: () -> Unit)` and `stop()`.
- `AccelerometerMotionResetMonitor` owns a `SensorEventListener`, is safe when no sensor exists, and unregisters safely on repeated `stop` calls.

- [ ] **Step 1: Write the failing detector tests**

Create tests covering gravity filtering, threshold detection, and cooldown:

```kotlin
class LinearAccelerationDetectorTest {
    @Test
    fun stationaryGravityDoesNotCountAsMovement() {
        val detector = LinearAccelerationDetector()

        assertFalse(detector.onSample(0L, 0f, 0f, 9.81f))
        assertFalse(detector.onSample(100L, 0f, 0f, 9.81f))
        assertFalse(detector.onSample(200L, 0f, 0f, 9.81f))
    }

    @Test
    fun accelerationAtThresholdCountsAsMovement() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 0f, 0f, 12.31f))
    }

    @Test
    fun lateralAccelerationAtThresholdCountsAsMovement() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 2.5f, 0f, 9.81f))
    }

    @Test
    fun movementReportsAreSuppressedDuringCooldown() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 0f, 0f, 12.5f))
        assertFalse(detector.onSample(500L, 0f, 0f, 12.5f))
        assertTrue(detector.onSample(1_100L, 0f, 0f, 12.5f))
    }

    @Test
    fun stationaryOrientationChangeDoesNotCountAfterGravitySettles() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        detector.onSample(100L, 3.0f, 0f, 9.34f)
        detector.onSample(200L, 5.5f, 0f, 8.12f)
        detector.onSample(300L, 7.5f, 0f, 6.32f)
        detector.onSample(400L, 8.8f, 0f, 4.33f)
        detector.onSample(500L, 9.81f, 0f, 0f)

        assertFalse(detector.onSample(1_000L, 9.81f, 0f, 0f))
    }
}
```

The detector must initialize its gravity estimate from the first sample, remove gravity with a low-pass vector, use a `2.5f` threshold, and suppress reports for `1_000L` milliseconds after a report. When the raw acceleration magnitude remains within a narrow `9.81 ± 0.25 m/s²` normal-gravity band, it must update the gravity estimate without reporting movement; this prevents stationary orientation changes from producing a reset callback. It must still evaluate acceleration vectors whose magnitude leaves that band, including lateral acceleration at the threshold. The test sequence for orientation changes must remain stationary once the estimate settles and must not produce a callback.

- [ ] **Step 2: Run the detector tests and confirm they fail**

Run:

```bash
./gradlew :playback:testDebugUnitTest --tests com.omnitome.playback.LinearAccelerationDetectorTest
```

Expected: compilation fails because `LinearAccelerationDetector` does not exist yet.

- [ ] **Step 3: Implement the detector minimally**

Implement `LinearAccelerationDetector` with these exact rules:

```kotlin
internal class LinearAccelerationDetector(
    private val thresholdMs2: Float = 2.5f,
    private val cooldownMs: Long = 1_000L,
) {
    fun onSample(timestampMs: Long, x: Float, y: Float, z: Float): Boolean
    fun reset()
}
```

Keep mutable gravity state and the last-report timestamp inside this class. The first sample initializes gravity and returns `false`. Subsequent samples update gravity using a low-pass coefficient. If the raw sample's magnitude remains within the stationary-gravity band of `9.81 ± 0.25 m/s²`, update the gravity estimate and return `false`; otherwise subtract gravity from the sample, compute the linear vector magnitude, and return `true` only when the magnitude reaches the threshold and the cooldown has elapsed. Keep `reset()` available for each new sensor registration.

- [ ] **Step 4: Run the detector tests and verify they pass**

Run:

```bash
./gradlew :playback:testDebugUnitTest --tests com.omnitome.playback.LinearAccelerationDetectorTest
```

Expected: all detector tests pass with zero failures.

- [ ] **Step 5: Implement the monitor abstraction and Android sensor adapter**

Create:

```kotlin
interface MotionResetMonitor {
    fun start(onMovement: () -> Unit)
    fun stop()
}
```

Implement `AccelerometerMotionResetMonitor(context: Context)` by obtaining `SensorManager`, finding `Sensor.TYPE_ACCELEROMETER`, and registering a listener at `SensorManager.SENSOR_DELAY_NORMAL`. On every sample, pass `SystemClock.elapsedRealtime()` and the first three sensor values to the detector; invoke the current callback only when the detector returns `true`.

Before registering, call `stop()` and reset the detector. If no accelerometer exists, clear the callback and return. If registration returns `false` or throws, clear the callback and leave the timer caller unaffected. `stop()` must clear the callback and call `unregisterListener` without assuming the listener is currently registered.

- [ ] **Step 6: Compile the playback module**

Run:

```bash
./gradlew :playback:compileDebugKotlin
```

Expected: the playback Kotlin compilation completes successfully.

- [ ] **Step 7: Commit the motion detector and monitor**

```bash
git add playback/src/main/kotlin/com/omnitome/playback/LinearAccelerationDetector.kt playback/src/main/kotlin/com/omnitome/playback/MotionResetMonitor.kt playback/src/test/kotlin/com/omnitome/playback/LinearAccelerationDetectorTest.kt
git commit -m "feat: detect movement for sleep timer resets"
```

## Task 3: Make `SleepTimer` reset and clean up monitor state

**Files:**
- Modify: `playback/src/main/kotlin/com/omnitome/playback/SleepTimer.kt`
- Test: `playback/src/test/kotlin/com/omnitome/playback/SleepTimerTest.kt`

**Interfaces:**
- `SleepTimer` consumes `MotionResetMonitor` and `nowMs: () -> Long` through its constructor.
- `SleepTimer.start(durationMs: Long, resetOnMovement: Boolean = false, onFinished: () -> Unit)` preserves the existing default behavior for callers that do not enable the preference.
- A movement callback resets the active deadline to `nowMs() + originalDurationMs` and sets `remainingMs` to the original duration immediately.

- [ ] **Step 1: Write failing timer tests with a fake monitor and virtual clock**

Create a `FakeMotionResetMonitor` that records whether it is started, retains the callback, counts stops, and exposes `reportMovement()`. Use `runTest`, `backgroundScope`, and `testScheduler.currentTime` for the injected clock:

```kotlin
@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    @Test
    fun enabledMovementResetsToOriginalDuration() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = true) {}
        advanceTimeBy(25_000L)
        runCurrent()
        assertTrue(timer.remainingMs.value < 60_000L)

        monitor.reportMovement()

        assertEquals(60_000L, timer.remainingMs.value)
        assertEquals(1, monitor.startCalls)
    }

    @Test
    fun disabledMovementDoesNotStartMonitorOrResetTimer() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = false) {}
        advanceTimeBy(25_000L)
        runCurrent()
        val beforeMovement = timer.remainingMs.value

        monitor.reportMovement()

        assertEquals(0, monitor.startCalls)
        assertTrue(timer.remainingMs.value <= beforeMovement)
    }

    @Test
    fun cancelStopsMonitorAndClearsRemainingTime() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = true) {}
        timer.cancel()

        assertEquals(1, monitor.stopCalls)
        assertEquals(0L, timer.remainingMs.value)
    }

    @Test
    fun expiryStopsMonitorAndInvokesCompletionOnce() = runTest {
        val monitor = FakeMotionResetMonitor()
        var completions = 0
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(2_000L, resetOnMovement = true) { completions += 1 }
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(1, completions)
        assertEquals(1, monitor.stopCalls)
        assertEquals(0L, timer.remainingMs.value)
    }
}
```

The fake monitor belongs in the test file. Its `reportMovement()` must invoke the last callback only when one was installed.

- [ ] **Step 2: Run the timer tests and confirm the missing behavior**

Run:

```bash
./gradlew :playback:testDebugUnitTest --tests com.omnitome.playback.SleepTimerTest
```

Expected: compilation fails because the constructor and `start` signature do not yet accept the monitor/reset behavior, or the new assertions fail against the current implementation.

- [ ] **Step 3: Implement timer state with an injectable monotonic clock**

Change the constructor and start signature to:

```kotlin
class SleepTimer(
    private val scope: CoroutineScope,
    private val motionResetMonitor: MotionResetMonitor,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    fun start(durationMs: Long, resetOnMovement: Boolean = false, onFinished: () -> Unit)
}
```

Replace the fixed `startedAt` calculation with an active deadline and original-duration field. On start, cancel the previous timer, initialize the new deadline, publish the full duration, and register the monitor only when `resetOnMovement` is true. The monitor callback must verify that the same timer generation is still active before setting `deadlineMs = nowMs() + originalDurationMs` and `_remainingMs.value = originalDurationMs`.

The countdown loop should recalculate remaining time from the deadline using `nowMs()`, delay for at most one second, and on expiry mark the timer inactive, stop the monitor, set remaining time to zero, and invoke `onFinished` once. `cancel()` must invalidate the generation, cancel the coroutine, stop the monitor, and clear all timer state. Keep the existing public `remainingMs` and `isActive` behavior.

- [ ] **Step 4: Run the timer tests and verify they pass**

Run:

```bash
./gradlew :playback:testDebugUnitTest --tests com.omnitome.playback.SleepTimerTest
```

Expected: all timer tests pass with zero failures.

- [ ] **Step 5: Run all playback JVM tests**

Run:

```bash
./gradlew :playback:testDebugUnitTest
```

Expected: existing playback tests and the new timer/detector tests all pass.

- [ ] **Step 6: Commit the timer behavior**

```bash
git add playback/src/main/kotlin/com/omnitome/playback/SleepTimer.kt playback/src/test/kotlin/com/omnitome/playback/SleepTimerTest.kt
git commit -m "feat: reset sleep timer on movement"
```

## Task 4: Wire the setting into the app and Settings UI

**Files:**
- Create: `app/src/main/kotlin/com/omnitome/app/di/SleepTimerStartCoordinator.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/di/SleepTimerStartCoordinatorTest.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/player/PlayerScreen.kt`

**Interfaces:**
- `SleepTimerStartCoordinator.start(durationMs: Long)` owns the asynchronous preference read and invokes its injected start callback only if the request remains current.
- `SleepTimerStartCoordinator.cancel()` cancels/invalidate any pending preference read.
- `AppContainer` constructs `SleepTimer(applicationScope, AccelerometerMotionResetMonitor(appContext))`.
- `AppContainer.startSleepTimer(durationMs)` passes the current persisted preference value to `SleepTimer.start`.
- `AppContainer.cancelSleepTimer()` cancels pending timer activation and the active `SleepTimer`.
- Settings UI reads `SettingsViewModel.resetSleepTimerOnMovement` and calls `setResetSleepTimerOnMovement(Boolean)`.

- [ ] **Step 1: Write the failing pending-start cancellation test**

Create an app JVM test with a deferred preference read. The real coordinator must not invoke the start callback after cancellation, even if the preference becomes available later:

```kotlin
@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerStartCoordinatorTest {
    @Test
    fun cancelBeforePreferenceReadCompletesPreventsTimerStart() = runTest {
        val preference = CompletableDeferred<Boolean>()
        var starts = 0
        val coordinator = SleepTimerStartCoordinator(
            scope = backgroundScope,
            readResetOnMovement = { preference.await() },
            startTimer = { _, _ -> starts += 1 },
        )

        coordinator.start(60_000L)
        runCurrent()
        coordinator.cancel()
        preference.complete(true)
        advanceUntilIdle()

        assertEquals(0, starts)
    }
}
```

- [ ] **Step 2: Run the new test and confirm it fails for the missing coordinator**

Run:

```bash
./gradlew :app:testDebugUnitTest --tests com.omnitome.app.di.SleepTimerStartCoordinatorTest
```

Expected: compilation fails because `SleepTimerStartCoordinator` does not exist yet.

- [ ] **Step 3: Implement `SleepTimerStartCoordinator`**

Create the small app-layer boundary:

```kotlin
internal class SleepTimerStartCoordinator(
    private val scope: CoroutineScope,
    private val readResetOnMovement: suspend () -> Boolean,
    private val startTimer: (durationMs: Long, resetOnMovement: Boolean) -> Unit,
) {
    private var pendingStart: Job? = null
    private var generation = 0L

    fun start(durationMs: Long) {
        val requestGeneration = ++generation
        pendingStart?.cancel()
        pendingStart = scope.launch {
            val resetOnMovement = readResetOnMovement()
            if (generation != requestGeneration) return@launch
            startTimer(durationMs, resetOnMovement)
        }
    }

    fun cancel() {
        generation += 1L
        pendingStart?.cancel()
        pendingStart = null
    }
}
```

Cancel any prior pending request before starting a replacement. A canceled preference read must not reach `startTimer`.

- [ ] **Step 4: Run the coordinator test and verify it passes**

Run:

```bash
./gradlew :app:testDebugUnitTest --tests com.omnitome.app.di.SleepTimerStartCoordinatorTest
```

Expected: the cancellation regression test passes with zero failures.

- [ ] **Step 5: Add the production monitor to `AppContainer`**

Import `AccelerometerMotionResetMonitor`, construct it with `appContext`, and pass it to the `SleepTimer` constructor. The cancellation routing in the next step must continue to call `SleepTimer.cancel()` after invalidating any pending start, so the sensor is also stopped.

- [ ] **Step 6: Own pending starts and route cancellation through `AppContainer`**

Construct `SleepTimerStartCoordinator` after `sleepTimer`:

```kotlin
private val sleepTimerStarts = SleepTimerStartCoordinator(
    scope = applicationScope,
    readResetOnMovement = { preferencesStore.resetSleepTimerOnMovement.first() },
    startTimer = { durationMs, resetOnMovement ->
        sleepTimer.start(durationMs, resetOnMovement = resetOnMovement) { playbackController.pause() }
    },
)
```

Delegate `startSleepTimer` and add an app-owned cancellation method:

```kotlin
fun startSleepTimer(durationMs: Long) {
    sleepTimerStarts.start(durationMs)
}

fun cancelSleepTimer() {
    sleepTimerStarts.cancel()
    sleepTimer.cancel()
}
```

Replace the existing AppContainer cleanup calls and the remote coordinator's `onPlaybackStopped` callback with `cancelSleepTimer`, so playback stop, remote teardown, book deletion, and library clearing also invalidate a pending start. Do not read the setting from the Activity or Player screen. The timer begins only after the persisted preference read completes.

- [ ] **Step 7: Route the Player cancel action through `AppContainer`**

In `PlayerScreen.kt`, change the TimerDialog callback from `container.sleepTimer::cancel` to `container::cancelSleepTimer`. Keep the existing direct timer state flow for displaying the remaining time.

- [ ] **Step 8: Add the switch row to Settings Playback**

Collect the new ViewModel state beside speed, skip interval, and theme:

```kotlin
val resetSleepTimerOnMovement by vm.resetSleepTimerOnMovement.collectAsStateWithLifecycle()
```

After the existing Skip interval setting, add a full-width Material 3 switch row with:

```kotlin
Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("Reset sleep timer on movement", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Restart the timer when the phone moves",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Switch(
        checked = resetSleepTimerOnMovement,
        onCheckedChange = vm::setResetSleepTimerOnMovement,
    )
}
```

Import `Switch` and `Column` if they are not already imported. Keep the row inside the existing scrollable Playback section and preserve the current section divider placement.

- [ ] **Step 9: Build the app and run app JVM tests**

Run:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Expected: app tests pass and the debug APK assembles successfully.

- [ ] **Step 10: Commit the app wiring, cancellation boundary, and UI**

```bash
git add app/src/main/kotlin/com/omnitome/app/di/SleepTimerStartCoordinator.kt app/src/test/kotlin/com/omnitome/app/di/SleepTimerStartCoordinatorTest.kt app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt app/src/main/kotlin/com/omnitome/app/ui/settings/SettingsScreen.kt app/src/main/kotlin/com/omnitome/app/ui/player/PlayerScreen.kt
git commit -m "feat: add sleep timer movement setting"
```

## Task 5: Full verification and acceptance review

**Files:**
- No new files.

- [ ] **Step 1: Run the complete JVM test suite**

Run:

```bash
./gradlew test
```

Expected: every JVM test task completes with zero failures.

- [ ] **Step 2: Run the debug build again from the final source state**

Run:

```bash
./gradlew :app:assembleDebug
```

Expected: exit code `0` and a newly assembled debug APK.

- [ ] **Step 3: Run the preference instrumentation test when a device is available**

Run:

```bash
./gradlew :data:local:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.PreferencesStoreTest
```

Expected: the preference test passes with zero failures. If no device is available, record that instrumentation remains an environment-gated check; do not claim it passed based on compilation alone.

- [ ] **Step 4: Inspect the final diff and status**

Run:

```bash
git diff HEAD~4 --check
git status --short --branch
```

Expected: `git diff --check` reports no whitespace errors; the only new untracked entries remain the pre-existing repository files, and all feature changes are represented by the implementation commits.

- [ ] **Step 5: Verify the acceptance checklist before reporting completion**

Confirm from the final diff and fresh command output that:

- Settings exposes a persisted switch defaulting to off.
- New timers receive the persisted preference.
- Movement resets to the original duration, not an additive duration.
- Monitoring starts only for enabled active timers and stops on cancel/expiry/cleanup.
- Threshold and cooldown behavior are covered by tests.
- Missing sensor behavior is a no-op.
- No runtime permission or production dependency was added.
- Full JVM tests and the debug build have fresh passing evidence.

# Sleep Timer Movement Reset Settings Design

**Date:** 2026-09-12  
**Status:** Approved for implementation planning

## Goal

Add the first feature preference for the app's growing settings surface: an option that resets an active sleep timer when the phone is moved. A movement reset returns the timer to the full duration originally selected by the user.

## Scope

This change includes:

- A persisted boolean preference named `resetSleepTimerOnMovement`.
- A Playback setting switch, off by default.
- Accelerometer-based movement monitoring owned by the playback timer.
- Resetting an active timer to its original duration after qualifying movement.
- JVM-testable timer and movement-detection behavior.

This change does not include a general settings framework, timer duration presets, a new sleep-timer UI, background sensor monitoring without an active timer, or runtime sensor permissions.

## Existing project context

- `data/local/PreferencesStore.kt` already stores DataStore preferences for default playback speed, skip interval, and theme.
- `app/ui/settings/SettingsScreen.kt` already has a scrollable Playback section with preference controls.
- `app/ui/settings/SettingsViewModel.kt` is the settings-layer adapter for `PreferencesStore`.
- `app/di/AppContainer.kt` owns the application-scoped `SleepTimer` and starts it for the player.
- `playback/SleepTimer.kt` counts down against elapsed realtime, emits remaining milliseconds, and pauses playback on completion.
- The playback module is an Android library, so it can use `SensorManager` without adding a new dependency.

## Chosen approach

Motion monitoring will live beside `SleepTimer` in the `playback` module. `SleepTimer` will receive a small `MotionResetMonitor` abstraction, while production code will provide an Android `SensorManager` implementation. This keeps timer lifecycle and sensor lifecycle together, avoids Activity-lifecycle coupling, and lets timer tests trigger movement through a fake monitor.

The preference will live in the existing `PreferencesStore`. `AppContainer.startSleepTimer()` will read the preference when a timer starts and pass that choice to the timer. Changing the setting will affect subsequently started timers; it will not change the behavior of a timer that is already running.

## Runtime behavior

1. The user enables “Reset timer on movement” in Settings.
2. The setting is persisted in DataStore.
3. The user starts a sleep timer with a selected duration.
4. `AppContainer` reads the persisted setting and starts `SleepTimer` with the duration and reset choice.
5. If reset-on-movement is enabled, `SleepTimer` starts the motion monitor.
6. A qualifying movement resets the deadline to the current monotonic time plus the original duration and immediately publishes the full duration through `remainingMs`.
7. The timer's existing completion callback still pauses playback when the deadline expires.
8. Cancel, expiry, playback stop, remote-account teardown, or app-owned cleanup stops monitoring and clears timer state.

Movement monitoring is never active when a sleep timer is inactive. It does not require a runtime permission. If the device has no accelerometer, the production monitor does nothing and the ordinary countdown remains functional.

## Components and interfaces

### `PreferencesStore`

Add:

```kotlin
val resetSleepTimerOnMovement: Flow<Boolean>
suspend fun setResetSleepTimerOnMovement(enabled: Boolean)
```

The DataStore default is `false`.

### `MotionResetMonitor`

Add to the playback module:

```kotlin
interface MotionResetMonitor {
    fun start(onMovement: () -> Unit)
    fun stop()
}
```

`AccelerometerMotionResetMonitor` implements this interface with `SensorManager`. Repeated `start` calls replace the prior registration, and repeated `stop` calls are harmless.

### `SleepTimer`

Inject a `MotionResetMonitor` and a monotonic clock function so timer behavior can be tested without waiting on wall-clock time. The timer start operation receives `resetOnMovement: Boolean`, remembers the original duration, and starts monitoring only for an enabled timer. The monitor callback resets the current deadline only while that timer is active.

## Movement algorithm

`AccelerometerMotionResetMonitor` will register the default accelerometer at `SensorManager.SENSOR_DELAY_NORMAL`.

For each sample it will:

- Maintain a low-pass gravity vector.
- Subtract gravity from the sample to obtain linear acceleration.
- Calculate the linear-acceleration magnitude.
- Report movement when the magnitude is at least `2.5 m/s²`.
- Suppress further movement reports for `1 second` after a report.

The gravity filter and threshold/cooldown decision will be kept in a small deterministic helper so it can be unit tested independently of `SensorManager`.

## Settings UI

Add a switch row to the existing Settings Playback section:

- Label: `Reset sleep timer on movement`
- Supporting text: `Restart the timer when the phone moves`
- Initial state: the persisted `resetSleepTimerOnMovement` value
- Interaction: update the ViewModel, which persists through `PreferencesStore`

The row will follow the existing settings screen's spacing, scrolling, and Material 3 styling. No navigation changes are needed.

## Error handling and lifecycle

- Missing accelerometer: no-op monitor, no crash, normal timer behavior.
- Sensor registration failure: leave the timer running without movement resets.
- Timer cancellation: unregister the listener before clearing the active timer state.
- Timer expiry: unregister the listener before invoking the completion callback.
- Duplicate movement samples: ignored during the one-second cooldown.
- Invalid or non-positive timer durations: retain the existing timer contract and do not expand this feature's scope with new duration validation.

## Testing

Add tests that verify:

- An enabled timer resets to its original duration after a fake monitor reports movement.
- A disabled timer does not start monitoring and does not reset after movement.
- Cancel and expiry stop the monitor.
- The timer invokes its completion callback once after the reset deadline expires.
- The movement helper removes gravity sufficiently for stationary orientation changes not to count as movement.
- Acceleration at or above the threshold is detected.
- Movement reports inside the cooldown window are suppressed.
- The preference defaults to `false` and persists an updated value.

Run the existing relevant JVM test tasks and the app debug build after implementation. Existing playback and settings behavior must remain passing.

## Acceptance criteria

- Settings exposes and persists the movement-reset switch.
- A newly started timer honors the persisted switch.
- Qualifying phone movement resets an active timer to its originally selected full duration.
- Monitoring is limited to the active timer and is cleaned up on all timer termination paths.
- Movement detection is debounced and gravity-filtered.
- Devices without an accelerometer continue to use the sleep timer normally.
- No new runtime permission or external library is required.
- Relevant tests and the debug build pass.

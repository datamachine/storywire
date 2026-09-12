# Task 1 Report: Persist and expose the movement-reset preference

## Implementation details

- Added `RESET_SLEEP_TIMER_ON_MOVEMENT` as a boolean Preferences DataStore key with the exact name `reset_sleep_timer_on_movement`.
- Added `PreferencesStore.resetSleepTimerOnMovement`, defaulting only to `false`, and `setResetSleepTimerOnMovement(enabled: Boolean)`.
- Added matching `SettingsViewModel.resetSleepTimerOnMovement` state flow with `WhileSubscribed(5_000)` and `false` initial value, plus its setter action.
- Added the requested Android persistence test. Its setup deletes only `filesDir/datastore/settings.preferences_pb`.

## TDD evidence

RED command:

```text
./gradlew :data:local:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.PreferencesStoreTest
```

Before implementation, the command failed at `:data:local:compileDebugAndroidTestKotlin` with unresolved references to `resetSleepTimerOnMovement` and `setResetSleepTimerOnMovement` in `PreferencesStoreTest.kt`.

GREEN command (after implementation):

```text
./gradlew :data:local:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.PreferencesStoreTest
```

Output included `Starting 1 tests on Pixel 9 Pro XL - 16`, `Finished 1 tests on Pixel 9 Pro XL - 16`, and `BUILD SUCCESSFUL`.

## Test results

```text
./gradlew :app:testDebugUnitTest :data:local:testDebugUnitTest
BUILD SUCCESSFUL in 2s
```

The targeted Android instrumentation test and both affected JVM test tasks completed successfully with zero reported failures.

## Self-review

- Confirmed the existing preference keys and defaults remain unchanged.
- Confirmed the new key is inside the existing `Keys` object and the fallback is exactly `false`.
- Confirmed ViewModel flow and setter follow the existing settings patterns and brief values.
- `git diff --check` completed successfully.
- Confirmed only the three implementation/test files were staged; pre-existing `.superpowers/brainstorm/` and `review-*.diff` files were not modified or staged.

## Concerns

No blocking concerns. The Android instrumentation environment was available and the requested test passed on the configured Pixel 9 Pro XL API 36 device.

## Commits

- `2f0b2a8 feat: persist sleep timer movement preference`
- Report commit added after implementation verification.

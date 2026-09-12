# Task 6B report: playback/service Undo wiring

## Status

Implemented the service-owned immediate Undo path. Compose feedback UI remains out of scope.

## Changes

- `RecordingNavigationDispatcher` now owns one `UndoPolicy` and records only completed eligible
  navigation events. It supplies the pre-navigation `isPlaying` state, uses monotonic elapsed time,
  groups consecutive skips through the existing policy, and never records recovery seeks as new
  Undo targets.
- Added serialized `undo(operationId)` recovery through the existing prepare/dispatch/callback
  boundary. The recovery event is linked to the original event, and the captured play/pause intent
  is restored only after successful recovery. Failed destination resolution leaves an unconsumed
  target available; successful recovery consumes it once.
- Targets are invalidated on load/book replacement, stop/teardown, history clear, failed ordinary
  seeks, and failed external-event recording. Natural transitions and buffering remain excluded.
- Added `PlaybackController.undo()` and service `UNDO` command handling. Empty, expired, or stale
  targets return `ERROR_NOT_SUPPORTED`; recovery/storage failures return `ERROR_IO`.
- Added focused deterministic dispatcher tests for recovery ordering/linkage, transport-state
  restoration, consume-once/no-chain behavior, failed destination retention, and fake-player seams.

## Verification

- `./gradlew :playback:testDebugUnitTest --console=plain` — PASS (54 tests)
- `./gradlew :playback:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugKotlin --console=plain` — PASS
- `git diff --check` — PASS

## Concerns / follow-up

- No device or Media3 instrumentation run was performed; service result mapping and real callback
  timing still need the existing integration/device gates.
- The UI accessibility-adjusted timeout remains a later Compose/UI task; the service wiring uses
  the policy’s deterministic eight-second default.

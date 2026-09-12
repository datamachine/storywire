# Task 4E report

Status: complete.

## Scope

Implemented the trusted-controller Media3 playlist mutation policy while preserving service-owned
`LOAD_BOOK`, recording seek interception, transport controls, and custom recording commands.

## Changes

- Added `PlaybackCommandPolicy`, which removes both Media3 `COMMAND_CHANGE_MEDIA_ITEMS` and
  `COMMAND_SET_MEDIA_ITEM` from negotiated player commands. The latter covers single-item playlist
  replacement and is required alongside the list mutation command on Media3 1.11.0.
- Updated `PlaybackService.SessionCallback.onConnect` to apply that policy for trusted app,
  trusted external, and untrusted controllers. App-only custom recording session commands remain
  unchanged; untrusted controllers still receive Media3's read-only defaults.
- Added the deprecated `onPlayerCommandRequest` guard as a stale-controller defense. A forbidden
  playlist command receives `ERROR_PERMISSION_DENIED` before any player operation runs.
- Hardened `RecordingPlayer` itself: it hides the forbidden commands and rejects every playlist
  mutation entry point with `UnsupportedOperationException`. Service-owned playlist replacement
  continues through the private dispatch used by `LOAD_BOOK` and remote recovery, so this does not
  interfere with transactional loading or teardown.
- Added deterministic JVM tests covering the negotiated command set and a trusted-controller-like
  mutation attempt. The latter verifies rejection, unchanged playlist state, and no recording
  identity installation through an injected dispatch seam.

## Verification

- `./gradlew :playback:testDebugUnitTest :app:compileDebugKotlin --console=plain` — passed (48
  tests, 0 failures).
- `git diff --check` — passed.

## Commit

Pending focused commit from the Task 4E agent.

## Concerns

- MediaSession's `onPlayerCommandRequest` callback is deprecated in Media3 1.11.0, but it remains
  the pinned synchronous fallback for stale command requests; the negotiated command set is the
  primary gate.

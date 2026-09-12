# Task 4C report: serialized load and remote recovery transitions

## Status

Implemented and verified. PlaybackService now uses a service-level coroutine mutex for load,
remote recovery, stop, and remote-session close transitions. Remote loads resolve and validate the
new session and build all MediaItems before touching the current recording/session. The new
RecordingPlayer replacement seam samples the outgoing position and prepares the next record without
publishing it. It installs the playlist first, then commits the outgoing flush and next recording
identity under one player operation lock, preserving the old identity/playlist when the player
rejects replacement. Record attachment is split into prepare/commit operations so a failed player
playlist installation cannot publish a new coordinator identity.

Remote recovery opens and validates its replacement session before closing the active session. It
captures current part/offset, speed, and play intent under the transition lock, rejects stale
recovery work after a concurrent replacement, and pauses while retaining the current identity and
playlist if recovery fails. Newly opened sessions are closed on failed replacement to avoid leaks.

## Focused tests

- `replacementFlushesOutgoingPositionBeforeInstallingNewIdentity` verifies that the freshly sampled
  outgoing position is persisted before playlist/identity replacement.
- `concurrentReplacementsLeaveOneCompleteFinalIdentity` verifies that concurrent replacement calls
  serialize through the RecordingPlayer operation boundary and cannot leave a mixed identity.
- `failedPlaylistReplacementPreservesOutgoingIdentityAndRecording` verifies that a player failure
  does not publish the prepared record or replace the outgoing identity/playlist.
- Existing teardown, seek-correlation, recording-degradation, and recovery persistence tests remain
  green.

## Verification

Ran:

```text
./gradlew :playback:testDebugUnitTest :app:compileDebugKotlin --console=plain
git diff --check
```

Both completed successfully. A focused red/green run of the new replacement test and the complete
`RecordingPlayerTest` class also completed successfully.

## Concerns / limits

PlaybackService itself is an Android MediaSessionService and the module has no JVM test harness for
constructing it with fake ExoPlayer/dependencies. The direct resolver-failure and recovery/load
interleaving paths therefore rely on the service mutex and identity guards and were covered by
compile/full-module verification rather than a device test. No controller policy, UI, or archive
code was changed.

# Task 6A implementation report

## Status

Complete. Implemented the pure immediate-Undo grouping policy and deterministic unit tests. No Compose, MediaSession, player, history repository, or persisted schema wiring was changed.

## Implementation

- Added `playback/src/main/kotlin/com/omnitome/playback/UndoPolicy.kt`.
- Added `playback/src/test/kotlin/com/omnitome/playback/UndoPolicyTest.kt`.
- `UndoPolicy` accepts only `HistoryEvent` values with `EventKind.SEEK` and eligible causes (`scrub`, `skip`, `chapter`, `part`, `bookmark`, or `external_` prefix).
- Same-cause, same-book events refresh the elapsed deadline and latest event ID while retaining the initial origin, group ID, and pre-navigation transport state.
- A different cause, book, or expired target starts a new group. Group IDs use the first event ID, keeping the policy deterministic and avoiding a random/time dependency.
- Expiry is based exclusively on caller-supplied monotonic elapsed time and is exact at the deadline (`now >= expiresAt`). `consume` is one-shot and `invalidate` clears the target.
- Since `HistoryEvent` has no transport-state field and its persisted schema must remain unchanged, the policy provides a five-argument `onSeek` adapter overload accepting `wasPlaying`; the four-argument API defaults it to `false`. The adapter contract is documented in KDoc.

## Tests

Covered: live refreshed grouped skip target at 8999ms, first-origin/group retention with latest event identity, exact 9000ms expiry, non-skip replacement, book switch, consume-once, invalidation, ineligible causes/non-SEEK events, zero and negative timeout, and transport-state retention.

Commands passed:

```text
./gradlew :playback:testDebugUnitTest --console=plain
git diff --check
```

## Concerns / follow-up

- The `target(nowElapsedMs)` API intentionally returns only `SavedPosition`, as specified; callers needing group metadata must use `consume()`.
- `consume()` has no elapsed-time parameter by contract, so callers should call `target(nowElapsedMs)` when they need lazy deadline expiry before consuming.

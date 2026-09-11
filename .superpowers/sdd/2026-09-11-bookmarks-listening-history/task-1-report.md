# Task 1 implementation report

## Delivered

- Added immutable personal-record models under `core/model/.../records`:
  `SavedPosition`, `LayoutPart`, `MediaLayout`, `Bookmark`, `HistoryEvent`,
  `HistorySession`, and `RecordBook`.
- Added `EventKind` and `OperationStatus` enums.
- Added the conservative `PositionResolver` contract and implementation.
  Resolution requires a matching layout revision and stable part ID, rejects
  negative offsets and offsets beyond known durations, and allows coordinates
  in parts whose duration is still unknown.
- Added the `RecordsRepository` interface with the exact persistence contract
  required by Task 2, including generation-aware event writes and bookmark
  flows. `HistorySession.sessionOrdinal` defaults to `0L` for newly-created
  sessions.
- Added `MediaLayout.fromParts(...)` and `MediaLayout.revisionFor(...)`. The
  canonical SHA-256 revision encodes ordered stable part IDs and known versus
  unknown durations, so reordering parts or changing a known duration changes
  identity without incorporating URLs.
- Added focused resolver tests covering same-layout resolution, missing parts,
  unknown whole-book/preceding durations, invalid offsets, changed duration,
  reordered parts, incompatible editions, matched unknown duration, and
  canonical revision changes.
- Added the coroutines core dependency to `core:model` because the shared
  repository contract exposes `kotlinx.coroutines.flow.Flow`.

## Verification

The required red test run was performed before implementation and failed during
test compilation because the new record types did not exist. After
implementation:

`./gradlew :core:model:testDebugUnitTest --console=plain` — passed.

`git diff --check` — passed.

The records package has no references to Android transport, player, Room/DAO,
URI, network, or credential APIs.

## Notes

Position resolution deliberately does not infer identity from titles,
durations, or part order when the layout revision changes. Explicit relinking
can be added by Task 9. Negative layout durations are treated as an invalid
known duration and resolve as an exceeded position.

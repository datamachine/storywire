# Task 9B1 report: approved relinking and position resolution core

## Status

Implemented the pure `core/model` relinking slice. No Room, archive merge,
Compose, navigation, or Android production code was changed.

## Changes

- Extended `PositionResolver.resolve` with optional approved part mapping and
  target revision arguments. Same-revision resolution remains unchanged;
  changed revisions require the approved target revision and an explicit
  source-to-target part mapping. Target indexes and known target durations are
  validated before returning a resolved coordinate.
- Added `RecordLinkValidation.validate`, returning a `Result<ValidatedRecordLink>`
  for complete one-to-one mappings. It rejects blank or duplicate layout IDs,
  blank IDs, unknown source/target IDs, duplicate target selections, and empty
  or partial mappings without throwing for ordinary invalid input.
- Added JVM coverage for changed-revision mapping, revision mismatch, unknown
  target and target-duration rejection, same-revision compatibility, and all
  requested mapping validation failures.

## Files

- `core/model/src/main/kotlin/com/omnitome/model/records/PositionResolver.kt`
- `core/model/src/main/kotlin/com/omnitome/model/records/RecordLinkValidation.kt`
- `core/model/src/test/kotlin/com/omnitome/model/records/PositionResolverTest.kt`
- `core/model/src/test/kotlin/com/omnitome/model/records/RecordLinkValidationTest.kt`

## Verification

- `./gradlew :core:model:testDebugUnitTest :core:model:compileDebugKotlin --console=plain` — passed; 50 JVM tests completed with no failures.
- `git diff --check` — passed.

## Concerns

- The existing unrelated `data/local` Android-test edit was present in the
  worktree and was left untouched.

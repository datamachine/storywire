# Task 8A report: personal-record archive format

## Status

Implemented the v1 archive models, pure validator, streaming Android JSON codec, and focused JVM/instrumented tests. The implementation is scoped to archive data/validation/codec concerns; it does not add document-picker UI, Room staging, archive merging, relinking, or live-record mutation.

## Format and models

- Root JSON object is `format: "omnitome-records"`, `version: 1`, with `books`, `layouts`, `bookmarks`, `sessions`, and `events` arrays.
- `ArchiveDocument` and related models preserve personal book identity, optional catalog link, title/author snapshots, legacy recovery, immutable layout/part snapshots, bookmark edit fields, saved-position coordinates, session flags/ordinals, and event status/reason/linkage.
- Pending and interrupted operations remain representable; notes and titles are retained as inert strings.
- Writer output is deterministic and emits millisecond/sequence/ordinal values as JSON decimal integers. No resource URI, credential, filesystem, or playback fields are modeled.

## Validation and streaming behavior

- `ArchiveValidator.MAX_BYTES` is 100 MiB and `MAX_RECORDS` is 1,000,000; `supportsVersion(1)` is true and version 2 is unsupported.
- The streaming record budget is consumed before decoding each book/layout/part/bookmark/session/event item. A bounded test budget is available to exercise the same pre-materialization path without constructing a JSON payload larger than the byte cap.
- Duplicate object keys, duplicate IDs, duplicate per-book session ordinals, duplicate per-session event sequences, unknown/resource-like fields, invalid enums, missing references, negative coordinates, offsets beyond known part duration, and malformed required fields are rejected.
- All archive millisecond fields, including nullable session end times, reject negative values.
- `ArchiveCodec` uses Android `JsonReader`/`JsonWriter`, strict UTF-8 decoding, a counted input stream, output byte bound, strict trailing-content detection, lexical integer parsing, and coroutine cancellation checks at record boundaries.
- Input limits are enforced as the stream is consumed and before the decoded document is returned, with no live-record mutation or database dependency.

## Tests and verification

- `./gradlew :data:local:testDebugUnitTest --console=plain`: passed, 26 tests, zero failures/errors.
- `./gradlew :data:local:compileDebugAndroidTestKotlin --console=plain`: passed.
- `git diff --check`: passed after staging.
- Instrumented codec runtime tests cover the sanitized resource fixture, strict malformed input, byte cap, and each top-level record-array budget path. They were not executable in this environment because `adb devices` reported no connected/emulated device.

## Concerns / follow-up

- Task 8B should map Room entities to these archive models and perform snapshot/staging/merge policy outside the codec.
- Android runtime execution of `ArchiveCodecTest` remains a device/emulator gate; codec tests intentionally live under `androidTest` because `android.util.JsonReader`/`JsonWriter` are not executable in the ordinary JVM stub runtime.

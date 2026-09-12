# Task 8B report: export consistent archives and stage validated imports

## Status

Implemented the data-local Task 8B slice. The change is limited to archive snapshot export,
codec/Room mapping, and validated private staging. It does not merge imports, relink records,
resolve conflicts, modify resume progress, or add document-picker UI.

## Implementation

- Added `RecordsArchive` with the required `export`, `stage`, `commit`, and `discard` APIs.
- Added Room DAO snapshot queries for books, layouts, bookmarks, sessions, and events. The
  queries are read in a single `RoomDatabase.withTransaction` block; codec output starts only
  after the transaction is released.
- Added resource-free entity-to-archive mapping. The mapper carries exact layout revisions,
  part durations, positions, timestamps, statuses, session ordinals, event linkage, and notes,
  while never selecting catalog resource locations, headers, artwork, credentials, tokens, or
  grants.
- Added `ArchiveStagingStore` and the default opaque-ID `InMemoryArchiveStagingStore`. `stage`
  parses and validates the complete Task 8A v1 document before private storage. Duplicate IDs
  are rejected without replacement; staging is bounded to four documents and a conservative
  100 MiB total retained-size estimate; cancellation after private-store creation removes the
  stage in a non-cancellable cleanup section, including suspending stores.
- Private retention is explicitly bounded: four concurrent stages and a conservative 100 MiB
  aggregate retained-size budget. The budget includes fixed per-record/list/JSON overhead and
  worst-case escaped character width, so many short-string records cannot evade the cap. Task
  8A's codec independently bounds each input/output to 100 MiB and decoded records to one
  million before any stage is created.
- `commit` atomically consumes the default private stage, revalidates it, returns a validated
  `ArchiveReport`, and deliberately performs no live-record writes. Task 9 owns merge behavior.
- Output and input failures/cancellation propagate through the existing bounded `ArchiveCodec`;
  parser cancellation is rethrown unchanged, and provider output is never reported as
  successful after a write exception.

## Tests and verification

The exact requested command completed successfully:

```text
./gradlew :data:local:testDebugUnitTest :data:local:compileDebugAndroidTestKotlin --console=plain
BUILD SUCCESSFUL
```

Additional verification:

- `:data:local:testDebugUnitTest` — successful, including private-stage ID/report lifecycle tests.
- `:data:local:compileDebugAndroidTestKotlin` — successful.
- `git diff --check` — successful.
- Android instrumentation coverage added for all/one-book export filtering, portable-field
  exclusion, malformed staging with no mutation, no-op validated commit with no mutation,
  output failure propagation, snapshot consistency while a concurrent write occurs after the
  snapshot, discard lifecycle, and cancellation cleanup.
- Added regression coverage for parser cancellation identity and private staging count/byte
  limits, including cumulative bytes across individually allowed stages; the cancellation store
  test uses a suspending cleanup operation.

## Concerns / follow-up

- No Android emulator/device was attached (`adb devices` returned no devices), so the new
  instrumentation tests were compiled but not executed here.
- The default staging implementation is process-local private memory, bounded to four documents
  and 100 MiB by conservative accounting. Durable Room/file staging and startup abandoned-stage
  sweeping can be introduced if the Task 9 workflow requires process-death survival.
- `ArchiveReport` currently reports validated personal books as `added`; actual unchanged,
  conflict, unmatched, merge, and relink classification remains Task 9 behavior.

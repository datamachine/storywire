# Task 6C2 report: State-authoritative cross-book navigation events

## Status

Implemented and verified. The focused change is committed as `fix: publish state-authoritative cross-book navigation events`.

## Scope

- Updated only playback controller/service command publication, recording-player load results,
  command payloads, and focused playback tests.
- No Compose layout or persistence schema changes.
- Existing Task 4A–4E serialization, Task 6A/B Undo semantics, and Task 6C/6C1 feedback state
  remain unchanged.

## Behavior

- `RecordingPlayer` now returns the authoritative post-install destination snapshot and the
  pre-navigation playing state when replacing a book.
- Successful service `LOAD_BOOK` responses carry stable catalog-book ID, record-book ID, part and
  whole-book coordinates, and the pre-navigation transport intent.
- `PlaybackController.play` publishes an eligible navigation event from that response payload,
  after the service command has completed, without requiring replicated `MediaController` state
  to already report an active playlist. Initial restore still passes no navigation cause and
  therefore remains excluded from Undo feedback.
- Failed/rejected loads never enter the success path, so they emit no event and do not mutate the
  existing feedback target.
- App and external-bridge deliveries share an event-ID publisher gate, preventing duplicate
  feedback for one operation.
- External navigation payloads now preserve record-book identity as well as catalog identity.

## Tests

Added deterministic coverage for:

- service destination winning over idle/unreplicated controller state;
- failed-load destination omission producing no event;
- app and external bridge delivery of one operation publishing once;
- replacement returning the installed destination and pre-navigation playing state.

Verification:

- `./gradlew :playback:testDebugUnitTest --tests com.omnitome.playback.PlaybackCommandPolicyTest --console=plain` — passed.
- `./gradlew :playback:testDebugUnitTest --console=plain` — passed (67 tests).
- `./gradlew :playback:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugKotlin --console=plain` — passed.
- `git diff --check` — passed.
- TDD red run initially failed because the new destination/event helpers were absent; the green
  runs passed after the implementation.

## Concerns

- JVM unit tests do not provide Android `Bundle` method implementations in this project, so the
  response test exercises the typed destination-to-event boundary directly; production codec
  wiring is compiled and covered through the full playback/app build.
- The response payload is an in-memory command contract only; no persistence schema was changed.

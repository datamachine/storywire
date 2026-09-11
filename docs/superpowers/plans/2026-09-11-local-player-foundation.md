# Local player foundation implementation plan

> For agentic workers: use superpowers:subagent-driven-development to implement and review each task.

**Goal:** Deliver a more trustworthy and visually coherent local audiobook player before remote-source integration.

**Architecture:** Retain the four Android modules and service-owned ExoPlayer. Harden controller/application coordination and catalog persistence, then build the listening UI around explicit resume actions and shared visual tokens. Defer a full service-side coordinator and remote-source design until local behavior has device evidence.

**Tech stack:** Kotlin, Jetpack Compose Material 3, Media3, Room, DataStore; existing pinned dependencies.

## Global constraints

- Android only; retain current SDK targets and dependency versions.
- No Audiobookshelf integration or credentials in this implementation.
- Preserve existing user files. Git was initialized on 2026-09-11 at the user's request; track subsequent progress with commits. The original implementation ran without Git metadata.
- Use apply_patch for edits. Keep implementation ownership separate and coordinate builds.
- Preserve playback, chapter navigation, import, theme selection, and removal confirmation.
- Warm paper/forest palette, consistent surfaces, readable hierarchy, accessible labeled controls, and layouts that accommodate large text.
- Regression tests for changed timing/persistence behavior; compile/layout inspection for presentation changes. Do not claim physical-device validation without running it.

## Design decisions

The library foregrounds the most recent unfinished book in a resume card with an explicit play button. Other books use a consistent grid; the active book need not repeat in that grid. Card bodies open details. Search is compact and library filtering has a visible empty-result state. Details use one primary Play/Resume action; restart and removal are secondary overflow actions. The player avoids repeated titles, adapts cover size, labels book/chapter context, seeks on drag completion, and presents buffering/errors. Missing covers use deterministic typographic artwork with fallback on load failure. Mini-player shares surfaces and progress styling.

Alternatives considered: cosmetic palette-only changes would leave hierarchy issues; a wholesale navigation/player architecture rewrite would expand risk before device testing. Choose targeted behavioral repairs and a coordinated screen redesign.

## Task 1: Playback and catalog reliability

**Ownership:** core/model, data/local, playback, app/di/AppContainer.kt, app ViewModels, app navigation startup; avoid UI screen/theme files.

- [ ] Add regression tests for unknown-duration seek safety and any extracted progress/restore policy.
- [ ] Preserve initial unknown-duration parts; preserve part index/offset for resume with a backward-compatible Room migration and exported schemas if schema changes.
- [ ] Guard restoration so recreating UI never resets an active controller. Serialize startup and avoid concurrent connection/polling jobs.
- [ ] Coordinate removal/clear with playback stop and timer cancellation. Make checkpoint writes safe if a book was deleted, and avoid uncaught persistence failures.
- [ ] Save book/parts/chapters transactionally. Surface persisted-permission failures and preserve coroutine cancellation. Prevent repeated import of identical local resources where practical.
- [ ] Apply default speed when loading a book; expose skip preferences to UI. Use a monotonic sleep clock.
- [ ] Expose import-in-progress state and actionable playback error/retry support for Task 2.
- [ ] Validate with focused JVM tests and module compilation; report exact APIs added.

**Acceptance:** playing book cannot outlive its removal in controller state; no progress FK insertion after removal; UI recreation preserves session; unknown first part is not skipped; imported aggregate is atomic; settings affect playback. Device lifecycle behavior remains a validation gate.

## Task 2: Coherent listening UI

**Ownership:** app/ui screen/component/theme files, MainActivity.kt. Consume Task 1 APIs; coordinate any ViewModel edits.

- [ ] Define complete light/dark surface, outline, progress and typography roles in Theme.kt, using existing fonts/dependencies.
- [ ] Replace initial-only covers with deterministic typographic fallback and image-error fallback; keep thumbnails legible.
- [ ] Remove duplicate scaffold insets/header whitespace. Add compact library toolbar, purposeful resume card, consistent detail-opening card actions, explicit resume action, and search empty state.
- [ ] Simplify details to a primary Play/Resume action; put restart/removal in overflow, retaining confirmations. Label fallback entries as parts where discernible.
- [ ] Adapt player artwork/layout to screen size, keep transport reachable, add chapter/book timing labels, use preference-based skip controls and commit scrub only on release.
- [ ] Show buffering, retry/error states and import progress. Harmonize mini-player; postpone startup notification prompt to a meaningful playback moment or remove eager request if unnecessary.
- [ ] Add realistic Compose previews for long titles, absent artwork and populated library where feasible.
- [ ] Compile and inspect screenshots on an available emulator. Record limitations if none can run.

**Acceptance:** coordinated warm palette without default lavender tracks; explicit listening actions; no fixed non-scrollable player overflow; real and missing covers work; player reflects preferences and errors.

## Task 3: Verification and delivery documentation

**Ownership:** tools/e2e, README.md, CI configuration, this plan and review reports.

- [ ] Strengthen harness elapsed-time assertion to compare increasing values and verify resume within a tolerance of saved position. Fail subprocess errors, select an explicit device, and require explicit consent flag before clearing app data.
- [ ] Update harness selectors for revised UI and make adb resolution portable.
- [ ] Add CI build/unit-test workflow using pinned project toolchain; reconcile README daemon JDK requirements and actual test coverage.
- [ ] Run assembleDebug, testDebugUnitTest and lintDebug. Review all task changes independently and resolve important findings.
- [ ] Record delivered work and remaining device test matrix: screen off, headset, background return, process death, permission loss, real M4B chapters, large text, small screen, dark mode.

## Subsequent milestones (planned, not implemented in this pass)

1. Device reliability gate: execute the above matrix and real-media fixtures; service-authoritative book identity/checkpointing and system resumption if needed by findings.
2. Remote source contract: stable source IDs, credential resolution outside catalog, expiring URLs, unavailable-media recovery, local-vs-server progress authority.
3. Narrow Audiobookshelf vertical slice: authenticate, select library, map book, stream, seek, resume. No additional servers until this passes.

Milestones 2–3 now have a [design specification](../specs/2026-09-11-audiobookshelf-design.md) and [implementation plan](2026-09-11-audiobookshelf.md). These documents are complete; remote implementation has not started. The remaining device reliability matrix stays a release gate.

## Progress

- Baseline: debug build and 37 JVM tests passed during assessment; no connected device; no Git checkout.
- Plan reviewed for scope and ownership. User authorized implementation from prior findings.

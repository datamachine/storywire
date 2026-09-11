# Listening foundation design

## Intent

An audiobook player should make the current book, listening position, and next action obvious. This iteration develops the quiet reading-companion direction accepted through the project review and implementation request. The local experience must remain useful with imperfect metadata and missing covers.

## Visual system

Use warm paper backgrounds, coordinated neutral containers, forest accents, and a restrained amber secondary color. Define light/dark surface and outline roles rather than inheriting unrelated default tints. Use an editorial title treatment with familiar sans-serif controls. Maintain consistent margins, spacing and rounded corners; do not make every section a card.

Artwork placeholders are designed book covers: deterministic subdued colors, legible title typography, and modest book-like details. Large and thumbnail presentations should share identity. Image loading failures show the same fallback.

## Library

One compact header, with add and settings controls. The most recent unfinished book gets an explicit Resume action and useful chapter/time context. Tapping cover/title opens details; playback requires an explicit action. Avoid repeating that book in the unfiltered grid when it is featured. Search results include all matching books, with a useful no-results message. Import has visible progress and duplicate taps are disabled.

## Book details

Show title, author and duration once in the main content. Use one primary Play or Resume button. Restart is available when meaningful in overflow with confirmation; removal remains confirmed and explains that original audio files remain. Display real chapters as Chapters and file-based navigation as Parts. Part navigation must not rely on fictional durations.

## Player

Use an unobtrusive navigation label rather than repeating the title. Scale artwork to available space and allow scrolling when text grows or height shrinks. Clearly label whole-book timing and current chapter/part. Keep play/pause visually dominant, flanked by accessible skip buttons reflecting the saved preference. Seek scrubbing previews locally and commits on release. Speed, chapter and sleep actions remain accessible. Buffering and playback errors have visible states and an explicit retry action.

Mini-player uses the same surfaces and thin progress track, with useful listening context and a clearly labeled play/pause action. It does not reintroduce duplicate system insets.

## Reliability contract

UI reconnection preserves active playback. Removal stops the affected book before deleting records. Progress retains part coordinates, with migration from old whole-book-only records. Unknown durations must never cause initial parts to be skipped. Aggregate imports are atomic, permission failures are surfaced, coroutine cancellation is preserved, and preferences are applied. Retry and import state are supplied by the application/controller layer rather than recreated in Compose.

## Validation

Use real regression tests for changed policies, full app compilation, static lint, emulator user journeys, and screenshot inspection. Exercise missing artwork, long titles, multiple books, dark mode and large fonts. Store evidence separately from historic screenshots. Keep physical headset/screen-off behavior and real M4B chapter extraction as explicit release gates until measured.

## Scope boundary

This iteration does not introduce remote servers, accounts, cloud sync, downloaded media, a new dependency injection framework, or a complete playback-service architecture rewrite. Those remain subsequent milestones in the implementation plan.

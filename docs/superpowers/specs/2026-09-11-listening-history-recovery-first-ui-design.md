# Listening history: recovery-first UI

## Goal

Make listening history useful for recovering playback after an interruption, while preserving the
complete durable event record for users who need to audit it. The default screen should answer one
question quickly: “Where can I safely continue?”

## User experience

The history screen opens with the book title and a prominent latest-recovery card. The card shows the
latest valid checkpoint (part and position), when it was saved, whether playback was paused or
interrupted, and one primary `Resume from here` action. Restore remains paused after navigation, as
defined by the existing history contract.

Below the card, recent sessions are compact rows. Each row shows local date/time, listening duration,
the last known position, and a small status label such as Listening session, Interrupted, or Navigation
only. Tapping a row expands one timeline; expansion is not required to recover the latest position.

The expanded timeline keeps meaningful events visible: explicit seeks, bookmarks, failed or interrupted
operations, and the final checkpoint. Consecutive pause/resume churn with no meaningful position change
is rendered as one interruption burst with an event count, time span, and last position. A `Show raw
events` action reveals the complete ordered sequence, including every start, pause, resume, seek, stop,
and checkpoint. Grouping is presentation-only and never mutates or removes persisted history.

Retained or unavailable records use the same layout for inspection, but recovery and playback actions
are disabled with a plain explanation. Clear history stays secondary and confirms that bookmarks and
the current resume position are preserved.

## Grouping policy

Grouping is computed from the ordered events already loaded for a session. A burst consists of adjacent
pause/resume activity without an explicit seek, bookmark, terminal event, or meaningful position
change. The group retains the first and last timestamps, count, and final usable position. Any event
that changes recovery meaning starts a new visible timeline item. Raw events remain addressable by
stable event ID and sequence when the user expands the raw view.

The first implementation should keep the policy conservative: it may leave borderline events separate,
but must not hide an explicit user action or a potentially safer recovery coordinate. No new persistence
columns or recording semantics are introduced.

## Components and data flow

`HistoryViewModel` continues to own pagination, stale-response isolation, restore, and bookmark writes.
A pure UI projection maps loaded `HistoryEvent` values into visible timeline items and interruption
bursts. `HistoryScreen` renders the recovery card, compact session rows, grouped timeline, and raw-event
disclosure. Existing `PositionResolver`/restore validation remains authoritative; the UI never clamps or
invents a position.

The projection must use stable session/event IDs, tolerate partial event pages, and recompute summaries
when another page is loaded. It must not perform blocking work on the UI thread. Existing navigation,
record-linking, and archive flows are unchanged.

## Accessibility and layout

The recovery card has a clear heading and one discoverable primary action. Session expansion and raw-event
disclosure expose stateful content descriptions. Unavailable destinations are announced as unavailable,
not as inert unlabeled controls. Lists consume scaffold and navigation-bar insets, remain scrollable
above Android Back/Home/Overview controls, and preserve readable spacing at large font scales.

## Verification

Before UI changes, add pure projection tests for: empty history; one normal session; a pause/resume burst;
multiple bursts separated by a seek; preservation of explicit failed/interrupted events; stable ordering;
partial pagination; retained/unavailable recovery eligibility; and latest-checkpoint selection. Run the
tests red before implementation, then green with the existing app JVM suite. On the connected Pixel,
verify the compact default screen, expand/raw disclosure, recovery action state, large text, dark theme,
and bottom navigation-bar clearance with screenshots. No device library reset or Audiobooks-folder
mutation is required.

## Non-goals

This slice does not change recording cadence, event persistence, recovery semantics, archive formats,
bookmark behavior, or the playback service. It does not automatically merge or delete history events.

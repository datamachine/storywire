# Listening history: recovery-first UI

Status: refined design for review; implementation is a separate task.

## Goal

Help users find a previous place in a book for two equally important reasons: undoing an accidental
jump or lost position, and finding an earlier listening point, including before falling asleep.
Preserve the complete durable event record for inspection. The default screen should answer
“Where was I before?”

Normal continuation belongs to the player's Play action. History must not feature restoring the latest
saved position as its main task: this commonly duplicates resume while adding extra steps. Latest
positions provide session context; every restore is an explicit choice of a historical coordinate.

## User experience

The history screen opens with the book title, a compact `Before the last jump` shortcut when available,
and `Recent sessions`. Sessions are the main browsing surface and are not hidden behind the shortcut.
Use one screen rather than separate recovery/browsing tabs: both tasks use the same sessions, saved
positions, and restore interaction. A large jump-recovery card would overemphasize one task; an event
log alone would make recent mistakes unnecessarily hard to reverse.

The shortcut shows the origin of the newest SEEK or RECOVERY event, part/position, and recorded
date/time. Its action is `Review position`, opening a position preview rather than moving playback.
For an uncompleted operation use `Before the last jump attempt`. RECOVERY uses `Before the last
restore` or `Before the last restore attempt` so the user can distinguish it from ordinary navigation.
The shortcut has no expiry and always displays its date; it does not claim the jump was accidental.
Omit it if no navigation exists. Do not silently substitute an older navigation when its origin is
unresolved; keep that origin inspectable with its explanation. Earlier jumps remain in sessions.

Selecting any historical coordinate opens the same position preview with part/chapter context,
audio position, event date/time labeled `Recorded`, event status, `Restore here`, and `Save bookmark`.
The timestamp records the event, not necessarily operation completion time. For navigation, explicitly
label `Before jump` and `After jump`; a recorded requested target is not an available restore endpoint.
Supporting text says `Opens player paused`. Open the player only after successful restoration. Disable
repeat submissions; failure keeps the preview open with explanation and retry. Dismissing it does not
move playback. This is historical recovery, not a transient Undo operation or automatic playback.

Labels describe recorded evidence, never inferred current transport state: `Paused`, `Stopped`,
`Completed`, `Last saved during playback`, or the navigation operation status. Interrupted sessions
add `Interrupted — last saved position`. Pending operations say `Outcome not recorded`. Never use a
session's crash-recovery closure time as the exact time playback stopped.

Recent sessions are compact rows showing local start date/time, starting and last recorded positions,
and Listening session, Interrupted, or Navigation only. Interrupted navigation-only sessions show both
facts. Summary positions load independently of expansion; the last position is context, not a featured
restore button. Only one session is expanded at a time; all start collapsed.
Do not show listening duration: elapsed session time includes pauses, and audio-position differences
include navigation. Listening-time estimation is outside this slice.

An expanded session opens at its newest events, with `Find a recorded time` and `Load older events`.
Keep seeks, recovery operations, failed/interrupted/pending operations, and lifecycle boundaries
visible. Consecutive periodic checkpoints become expandable `Saved positions` ranges; pause/resume
activity at exactly the same coordinate may form a separate group. Individual saved points show both
recorded clock time and audio position so users can distinguish when they listened from where they were.

Bookmarks remain in their existing list: there is no bookmark HistoryEvent kind, so bookmark creation
is not a timeline event or grouping boundary. Saving a selected history position as a bookmark remains
available and must not move playback.

`Show raw events` / `Show grouped events` toggles presentation of the loaded events for that session.
Raw mode exposes stable event ID, sequence, kind, status, recorded timestamp, and endpoint details.
Both modes use newest-first sequence order and offer `Load older events`, with loading and retry states.
Raw disclosure never fetches all history automatically. Only an exhausted cursor on a view loaded
from the newest event permits `All events loaded`.

Retained or unavailable records use the same layout for inspection, but recovery and playback actions
are disabled with a plain explanation. Clear history stays secondary and confirms that bookmarks and
the current resume position are preserved.

## Finding an earlier listening point

`Find a recorded time` accepts a local date and time, defaulting to the session's latest event time.
Show the timezone and resolve ambiguous daylight-saving times explicitly; reject nonexistent local
times rather than silently shifting them. This is an optional locator, not a prerequisite for browsing.

Find the candidate-bearing event in that session with the greatest recorded timestamp at or before
the chosen instant; break equal-timestamp ties by highest sequence. Show `Saved at [actual date/time]`
and its audio coordinate before any action. Explain that this is a recorded point at or before the
requested time, not proof of when the user fell asleep. If none exists, show `No saved position at or
before this time` and let the user change the time or continue browsing. Loading/failure have retry.

The located event anchors a 50-event descending page starting with that event. Mark the view
`Browsing from [recorded time]`, retain `Load older events`, and offer `Back to newest`. Newer events
are outside this view, not absent from history; at its end say `No older events`, not `All events loaded`.
Expose the located point even if it belongs to a collapsed group. Locating never restores automatically.

Timestamps are used only for this explicit time lookup. Clock changes can make them ambiguous;
describe the result as a timestamp match and keep surrounding events in sequence order. Users can
inspect raw records and choose a different position. A selected unresolved result is shown with its
reason, not replaced with another point. No listening-duration or sleep-time inference is introduced.

## Grouping policy

Grouping walks loaded events in descending sequence within a session. A burst is a maximal adjacent
run of at least two completed PAUSE/RESUME events with exactly matching candidate coordinates: record ID,
layout revision, part ID, offset, and nullable whole-book offset. Require matching reason values and
no relatedEventId. Any other kind, status, reason, relationship, or coordinate change ends the group.
There is no fuzzy position threshold. Checkpoints and every SEEK/RECOVERY are boundaries.

Label a group `Pause/resume activity`, with count, first and last recorded timestamps, shared reason
when present, and shared position. Do not infer whether a generic pause was deliberate or automatic.
Show timestamp endpoints rather than a calculated duration, which could be negative after clock
changes. Expanding the group reveals every constituent event and its explicit position actions.

Use session ID for session keys, event ID for event keys, and a group prefix plus its first event ID
for group keys (the first encountered, newest member). Extending a group across an older page retains
its key. A trailing group on a partial page says `May continue`; its count covers loaded events only.
Preserve raw selection by event ID/endpoint.

Consecutive completed CHECKPOINT events may form a `Saved positions` group with at most 30 members
and at most five minutes between oldest/newest timestamps. Require the same record, layout revision,
part, and reason, no relatedEventId, and nondecreasing timestamps and audio offsets in ascending
sequence order. A violation or any non-checkpoint event closes the group. These limits bound a
disclosure, not a claim of five minutes of listening. A singleton remains an individual checkpoint.

Show each group's recorded-time range, audio-position endpoints, and saved-point count. Expand to
show every checkpoint, newest first, each opening the common position preview. Apply the same stable
key and partial-page rules as pause/resume groups, with a distinct group prefix. Do not choose one
representative checkpoint and discard the rest. Grouping never changes persisted events or prevents
restoring/bookmarking an individual coordinate. Raw mode bypasses both group types.

## Recovery selection

Order by local sessionOrdinal descending, then event sequence descending. Timestamps label the
timeline; the explicit time locator uses its separate timestamp-matching rule. Imported sessions
follow existing local ordinal ordering, not inferred cross-device time.

| Event | Candidate coordinate |
| --- | --- |
| Completed SEEK/RECOVERY with actual destination | actual |
| SEEK/RECOVERY without a completed actual destination | origin, labeled before the attempt |
| Completed START/RESUME/PAUSE/STOP/COMPLETE/CHECKPOINT | actual if present, otherwise origin |
| Non-completed lifecycle/checkpoint event | none; still inspectable |

The first candidate in this order supplies a session's last-position context, not merely its latest
CHECKPOINT.
Never select requested as a reached destination. Carry event/session ID, sequence, endpoint, status,
and timestamp with the coordinate. Reject coordinates belonging to another record.

Resolve against the current record layout using existing validation. Media availability and retained
status separately gate restore; the service validates again at activation. Never clamp or silently
substitute current resume progress. If a selected coordinate is unresolved, show its reason and let
the user select another point through browsing. There is no automatic fallback to an older coordinate.
Retained/unavailable records still permit inspection but not restore. Preserve the existing bookmark
validation contract, which does not require playable media.

For a starting-position summary, use the origin of the session's first event in sequence order;
do not derive it from the oldest event in a partially loaded page. For navigation expose origin
independently, and actual only when completed. Non-completed operations remain visibly uncompleted.

Empty history says `No listening history yet` without a restore action; a session without a candidate
says `No saved position`. Do not fabricate history from legacy metadata or mutable resume progress.
Loading, read failure with retry, and empty results are distinct states.

## Components and data flow

The existing repository only provides session pages and forward event pages. Add bounded read
capabilities over existing persisted data, without changing the write contract:

- Recent navigation: newest SEEK/RECOVERY with its session, ordered by sessionOrdinal then sequence
  descending, independent of expanded sessions. No latest-position recovery card or overview is needed.
- Session summaries: for each 50-session page, return its first event and newest candidate-bearing
  event, with explicit absence. Read the page and its summaries consistently. Use batched/indexed reads,
  never each session's full event stream.
- Descending session events: 50-event pages with an exclusive before-sequence cursor; null starts at
  newest. Retain existing forward APIs for other callers. Include all kinds/statuses in this read.
- Time locator: one candidate-bearing event at or before the supplied timestamp, ordered by timestamp
  descending then sequence descending, scoped to one session. Read the located event and its anchored
  page consistently. The first anchored page includes that event; subsequent cursors are exclusive.

Database predicates must match the selection table. These reads must not collect all events in UI
memory. Verify query plans and bounded results using large histories; an additive index may be proposed
in the implementation plan if necessary. No new persistence columns or recording semantics are needed.

`HistoryViewModel` owns independent navigation-shortcut/session loading and error state, time lookup,
disclosure, pagination, restore, and bookmark writes. Use separate pure projections for candidate presentation and
timeline grouping. Run database reads and projections off the main thread; publish immutable UI state.

Initial entry loads recent navigation and the first summary page independently. Expanded events use
the new descending pagination. A partial page never replaces full-session summaries or the navigation
shortcut. A shortcut read failure has its own retry and must not hide sessions; a timeline read failure
must not remove a usable shortcut. Pagination reports continuation without unbounded materialization.

The screen is an inspection snapshot with explicit Refresh, refreshed again on return from the player.
Do not silently replace a restore target as live playback advances. Refresh and successful restore
invalidate navigation, summaries, locator, and event reads together. Refresh replaces loaded events,
because pending events can finalize under the same ID.

Each session's newest/located view has a separate request identity. Starting another time lookup or
returning to newest invalidates its previous page requests and resets its cursor/group expansion state;
never append an old response to the new view. Refresh dismisses position previews so their endpoints
cannot outlive replaced event data. Clear and restore are mutually exclusive while either is pending.

Scope responses and loading cleanup to record, generation, and request identity. An old request must
not overwrite state or clear a replacement's loading marker. Clear invalidates in-flight reads and
captured selections before dispatch; disable restore/new reads while clearing. On success remove all
navigation/locator/disclosure state and reload, allowing a legitimate new active-playback history boundary.
On failure reload and display the error. No stale shortcut or selected point may survive a successful
clear. Record-linking and archive flows remain unchanged.

## Accessibility and layout

The shortcut and recent sessions have clear headings and distinguish review from restore. Session
expansion and raw-event disclosure expose stateful content descriptions. Unavailable destinations are announced as unavailable,
not as inert unlabeled controls. Put recovery content and sessions in one scrolling surface, consuming
scaffold and navigation-bar insets once. Actions remain reachable above Android Back/Home/Overview.
Wrap essential coordinates and action labels at large font scales. Preserve focus on the initiating
disclosure as pages arrive; announce errors and loading without forcing focus changes.

## Verification

During implementation add focused failing tests before behavior changes, then run relevant model,
repository, and app suites. Pure projections alone cannot verify the new loading contract.

- Selection: seek after checkpoint; pending/failed origin; requested never restored; unresolved selection
  without substitution; empty/retained/unavailable; unknown duration; clock reversal; imports.
- Reads: shortcut without expansion; navigation beyond 50 events and beyond the first session page;
  empty sessions; partial events cannot replace summaries; descending cursor boundaries; predicate
  parity; time match between checkpoints, before/after recorded range, duplicate/reversed timestamps,
  timezone ambiguity; anchored-page inclusion; bounded materialization/query plans with large history.
- State: independent retries; same-ID event finalization; stale refresh/clear responses; replacement
  loading markers; clear failure/fresh playback boundary; duplicate restore; failed restore stays put;
  success opens paused; competing time lookups and Back to newest cannot mix pages; clear/restore exclusion.
- Grouping: exact equality; one-millisecond/part/layout/reason differences; checkpoint, seek, recovery,
  failure and terminal boundaries; raw preservation; cross-page stable keys/counts; bookmarking a
  historical position without moving playback; checkpoint ranges retain every position, enforce limits,
  break on discontinuities, and expose the time-located event.
- Device: connected Pixel shortcut before expansion, earlier-place browsing with no recent jumps,
  time lookup within a multi-hour session, pre-jump preview, raw/group/session
  toggles, retry, unavailable explanations, clear confirmation, large text, dark theme, TalkBack
  state/focus, and bottom-bar clearance. Capture screenshots for layout; separately verify restore
  and accessibility behavior. No device library reset or Audiobooks-folder mutation is required.

## Non-goals

This slice does not change recording cadence, event persistence, recovery semantics, archive formats,
bookmark behavior, or the playback service. It does not automatically merge or delete history events.
It adds no listening statistics, bookmark-event synthesis, automatic playback, or legacy recovery UI.

## Acceptance scenarios

1. After an accidental jump, open History, review the shortcut's origin, and restore explicitly. The
   player opens paused at that origin; both sides remain recorded. Failed attempts never show a
   requested target as reached, and a later restore is labeled as a restore in the shortcut.
2. After falling asleep during a long session, open that session, locate an approximate recorded time,
   inspect nearby older saved positions, and restore a chosen point. This does not require loading
   every intervening event or infer the time sleep began.
3. Without knowing a time, browse session positions and expandable checkpoint ranges newest first,
   loading older events as needed. Every checkpoint remains selectable and raw records remain intact.
4. Normal continuation still uses Play. History does not promote an equivalent latest-position restore,
   and unavailable media or invalid coordinates never cause a silent alternative restore.

# Context Rewind Design

**Date:** 2026-09-13
**Status:** Behavior approved; written specification ready for review

## Goal

Help listeners recover context by automatically replaying a small amount of audio when they resume a book after a break. This adjusts the playback position, not listening-history timestamps or the start of a past session.

## Chosen approach

Use a rewind amount that increases with the duration of the break. A fixed amount cannot accommodate both short and long breaks as well; asking on every resume would interrupt listening. The feature is automatic, reversible, and controlled by one persisted setting.

| Time since playback stopped | Rewind amount |
|---|---:|
| Less than 5 minutes | None |
| At least 5 minutes, less than 1 hour | 10 seconds |
| At least 1 hour, less than 24 hours | 30 seconds |
| At least 24 hours | 60 seconds |

Rewind amounts measure audiobook content time, independent of playback speed. Exact thresholds belong to the later interval: a break of exactly one hour rewinds 30 seconds.

## Settings and feedback

Add a **Context rewind** switch under **Settings → Playback**. It defaults to enabled for new and existing installations and persists across app restarts.

Helper text: “Replay a little audio when you return after a break.” Display the timing schedule as supporting text in the setting's explanatory content so users can understand the behavior. Custom timing controls are outside this version's scope.

Read the effective setting when handling a resume. Changing it never seeks immediately. When disabled, an ordinary resume starts at the saved position without a context adjustment; an explicitly selected position is still honored.

After a successful adjustment, show “Rewound 30 seconds to recover context” with **Undo**, substituting the actual amount rewound. Use existing player feedback and the existing eight-second undo window. Undo returns to the position captured immediately before the adjustment and continues playback. A subsequent explicit navigation invalidates or replaces that undo target according to existing navigation rules. Background resume must work without displaying a dialog or opening the app; feedback is available in the player while its normal feedback window remains active.

## Resume behavior

1. Resolve the book and the position that normal resume would use.
2. Read the preference, the book's break state, and any explicit position-selection intent.
3. If eligible, calculate the adjustment and resolve its destination before starting audible playback.
4. Perform one recorded seek, preserve its origin for Undo, and start playback.
5. Consume eligibility for this resume so repeated commands and player callbacks cannot apply the rewind again.

All normal resume entry points must share this behavior: full player, mini-player, book details, notification, and headset controls. It also applies when reopening the app or returning to a different book that has saved progress. Loading a book into a paused player does not itself rewind it.

An explicit position selection takes precedence. Scrubbing, skip controls, chapter selection, bookmarks, history recovery, and restarting a book suppress adjustment for the associated start or next resume. Preserve that intent with the selected position across a process restart if playback has not started yet. Once playback actually resumes, future breaks become eligible again. An internal seek that restores saved progress is not an explicit selection.

Pause, stop, switching away from a playing book, and sleep-timer expiry establish a break. Repeated pause or stop commands while already inactive do not move its start forward. Buffering, loading, and transient audio-focus suppression while play intent remains active do not create breaks or trigger rewinds. A pause that clears play intent, including a headset disconnect, follows the ordinary break rule.

Completed books and first-time playback do not receive an automatic rewind. A restart or explicit recovery action follows its own selected destination.

## Time and persistence

Persist dedicated per-book context-resume state alongside local playback persistence. Include the last confirmed playback activity time, the known break-start time when available, and whether an explicit selection is pending. Keep these separate from `PlaybackProgress.updatedAtMs`, because saving a seek or other progress change does not prove audio was playing.

Persist a break transition with the associated position. During active playback, refresh the last confirmed activity time through the existing checkpoint cadence. On an unclean process exit, use that checkpoint as an approximation of when listening stopped; precision is bounded by the last successfully persisted checkpoint. A clean stop uses its recorded break timestamp. Existing books with no dedicated timing state resume without adjustment until a new playback lifecycle establishes it.

Use monotonic elapsed time for a break tracked in the same running service. After process restart or reboot, use persisted wall-clock timestamps. A missing timestamp or negative wall-clock interval skips the adjustment. A forward clock change can select a longer interval, but the rewind remains capped at 60 seconds. Do not infer break duration from history session length.

## Position resolution and failures

Resolve the target using whole-book position and existing part mapping. Rewind across chapter and file boundaries where durations permit it, clamping at book position zero. If earlier part durations are unknown, rewind only within the current part and clamp at its start. Feedback reports the actual adjustment; a zero-distance adjustment produces no seek or feedback.

Use the existing navigation serialization and book identity checks so stale operations cannot seek a newly selected book. An automatic seek must complete before play is released. Record its automatic context-rewind cause through the existing history system, preserving origin and actual destination. Failed or canceled operations do not produce success feedback or an undo target.

If adjustment cannot be resolved or safely completed, resume normally from the captured original position when possible. If the underlying media cannot load or the original position cannot be restored, use the existing playback error presentation. A failure must not cause repeated automatic rewind attempts within the same resume request.

## Architecture

- Extend the existing pure `PlaybackPolicy.rewindForPause` policy with the approved thresholds. Its current rule is unused and caps rewind at 10 seconds.
- Add `contextRewindEnabled` and its setter to `PreferencesStore`, with a default of `true`; expose it through the existing settings ViewModel and Playback section.
- Add per-book context-resume persistence through the local repository and database, including a migration that leaves historical timing unknown rather than fabricating a break.
- Introduce a small service-owned resume coordinator that reads eligibility, computes the target, and consumes each resume attempt. Inject time and persistence boundaries for deterministic tests.
- Route both initial book starts with saved progress and transport resume commands through this coordinator. UI components send intent; they do not calculate rewind amounts or timestamps.
- Reuse recorded navigation, feedback, and undo infrastructure. Ensure Undo restores playing intent even though the automatic seek occurs before playback starts.

Keep playback source-independent so local files, remote streams, and downloaded books use the same policy. Preserve unrelated in-progress player and settings work when implementing this design.

## Validation

- Policy tests cover immediately before, exactly at, and immediately after every threshold, plus missing or invalid timing and each playback speed.
- Resume tests cover enabled and disabled settings, one adjustment per resume, repeated commands, initial saved-progress loads, switching books, and all transport entry points.
- Lifecycle tests cover clean pauses, sleep-timer expiry, buffering, transient focus suppression, process recreation, reboot fallback, clock changes, and checkpoint recovery after an unclean exit.
- Navigation tests cover explicit selections and their persistence, Undo continuing playback, subsequent navigation invalidating Undo, book-switch races, completed books, and failed seeks.
- Position tests cover the beginning of a book, chapter and part boundaries, unknown earlier durations, and accurate feedback for a shortened rewind.
- Persistence tests cover the preference default, toggling across restart, database migration, and legacy progress without timing data.
- Device verification covers app, notification, and headset resume; background playback; app restart; and the absence of an audible jump from starting playback before the adjustment.

## Scope limits

This version does not return to the start of a listening session, detect when a listener fell asleep, provide custom rewind schedules, alter existing history timestamps, or synchronize context-resume state to a server.

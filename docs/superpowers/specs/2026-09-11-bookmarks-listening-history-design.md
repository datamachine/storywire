# Bookmarks and listening history for 1.0

Status: agreed interaction and reliability design, consolidated for written review. This document specifies future behavior; it does not report implemented functionality.

## Outcome and scope

Make intentionally saved places effortless to capture, and accidental or lost progress recoverable. Support local and Audiobookshelf books through the same source-independent position model.

Version 1.0 includes single-position bookmarks, optional titles and notes, automatic listening history, immediate Undo for navigation, historical position restoration, and user-controlled export/import. Records remain on this device until exported. Automatic synchronization, server bookmark/progress integration, passage/range bookmarks, and listening statistics are outside this feature.

The accepted approach combines immediate Undo with durable history. History alone takes too many steps for a fresh mistake; confirmation before large jumps interrupts intentional navigation and requires an arbitrary threshold.

## Bookmarks

The player exposes a labeled, accessible bookmark action. One tap captures the service's current book and position and saves immediately, without pausing or opening a dialog. Confirm “Bookmark saved” only after persistence succeeds; offer Edit in the player's feedback area. Editing title and note is optional and occurs after capture, never changing the captured position merely because playback continued.

Default display uses chapter or part context and timestamp; missing chapter or total-duration metadata does not prevent capture. Book details and the player provide access to the book's bookmark list, ordered by audio position where comparable, otherwise by part order and offset. Users can edit title/note and delete a bookmark with Undo. Restore the same bookmark identity when undoing deletion. Disable duplicate submissions while a save is pending; a later deliberate tap may create another bookmark.

Selecting a bookmark offers an explicit jump action rather than navigating on incidental row contact. A bookmark jump preserves playing/paused state and participates in immediate Undo and history. History positions can also be saved as bookmarks without moving playback.

Saving failures show an actionable Retry. Retry uses the original captured position and operation ID so a late successful write cannot produce a duplicate.

## Listening history

Expose a labeled History entry from book details and the player. Group the per-book timeline into sessions, newest first. Session summaries show date/time, starting position, and last known position; expansion shows starts/resumes, pauses, stops, completion, and seeks. Seek rows show both origin and destination, including chapter/part context when available. Recovery checkpoints are available within a session without flooding its default event list.

A session begins when a book actually starts playing. Pauses and resumes stay in the same session while that book remains loaded. Explicit stop, replacement by another book, completion, or service termination ends it. After an interrupted process, the next actual playback starts a new session. Merely loading/restoring a paused book does not create a listening start. Navigation while paused is still recorded and can appear as a navigation-only group when no session exists; it must not invent listening activity.

Record playback observed by the service, including notification/headset commands, interruptions, sleep timer, errors, and end of book. Record a reason when reliably known; otherwise use a generic pause/stop/seek label. Buffering alone is not a user pause or new listening session. Natural transitions between consecutive audio parts are not seeks.

Scrubbing records one committed seek on release, not every preview. Every executed skip remains an individual historical event. A seek records origin, requested destination, and the resulting destination if the player adjusts it. Failed or interrupted commands must not be presented as completed jumps.

Keep a durable recovery checkpoint at least every ten seconds while playback advances, plus checkpoints at meaningful transitions. The ten-second interval is a target under normal operating and storage conditions, not a guarantee during process suspension or storage failure. On restart, an unclosed session shows “Interrupted—last saved position” with its checkpoint timestamp. Never infer an exact stop time or position after a crash.

History remains until explicitly cleared. Offer export and confirmed per-book clearing; clearing history does not delete bookmarks or change resume progress. Start a fresh history boundary if the book is currently playing so pending writes cannot resurrect cleared events.

## Immediate Undo

Use a small feedback bar just above the player's secondary controls. Reserve its layout space so appearing feedback never shifts controls. Show a destination message such as “Jumped to 2:14:30” and a clearly labeled Undo button. Only the button is actionable; the message and surrounding surface are inert. Keep the button physically separate from the scrubber and skip controls, with an accessible touch target.

Show the bar for approximately eight seconds, extended according to Android accessibility timeout preferences. It disappears without requiring dismissal. Screen readers can discover the message and action without forced focus changes. Large text and small screens must retain readable feedback and separation from transport controls.

Offer Undo for scrubs, skip buttons, chapter/part navigation, and bookmark jumps initiated through the player. External seeks still enter history; when the player is visible, they may use the same feedback if accurately attributed. Do not pop up UI over other apps.

Consecutive skip taps while the skip Undo is visible form one temporary Undo group. Refresh its timeout and destination after each tap; its origin remains the position immediately before the first tap. Another kind of navigation starts a new Undo group. History still records every executed jump. Undo returns to the captured origin, not an origin extrapolated by elapsed playback.

Immediate Undo preserves the playing/paused state at activation. Record it as a recovery seek linked to the original jump/group. It consumes the current Undo action rather than offering an endless chain of Undo bars. Persistent History can recover either side later. Book switches, stops, clearing the relevant history, and process recreation invalidate transient Undo targets.

Bookmark success uses the same area with an Edit action. Active navigation Undo takes priority: bookmark confirmation must not displace it or unexpectedly replace its button under a finger. Announce successful bookmark saving accessibly and show its ordinary confirmation only if it is still timely once the Undo expires. Bookmark editing remains available in the list. All delayed actions stay bound to their original book and record.

## Historical recovery

Selecting a historical position shows its context and offers Restore here. For seek events, both origin and destination are selectable. Restoration records the current position and destination as another recovery event and leaves playback paused. It does not erase, rewrite, or truncate earlier history.

Persist the restored resume state together with the completed recovery event. Restoring to an earlier point recalculates completion status using the app's completion policy. A recording or media-resolution failure is visible; do not announce a successful restore when the player has not reached the destination. Unavailable books can still expose history and bookmarks for inspection/export, but restoration requires playable media.

## Durable position and identity

Represent a saved position with a stable personal-record book ID, stable part ID, offset within that part in milliseconds, and whole-book offset when known. Include the media-layout revision and enough part context to explain the position. Whole-book time is nullable when preceding durations are unknown. Retain chapter/title snapshots for historical readability; they are display metadata rather than authoritative coordinates.

Resolve against the same stable part when that part remains compatible. Use whole-book fallback only when the complete relevant timeline is known and compatibility is established. A removed/replaced part, changed edition, or incompatible duration must produce an unresolved-position explanation and explicit user choice; never silently clamp or jump into unrelated audio. Position resolution is shared by bookmarks, history, Undo, and resume.

Personal-record identity must outlive a catalog row. Keep records when metadata is refreshed, media is temporarily unavailable, a local book is removed, or an account is disconnected. Retain only the metadata needed to recognize and export those records; discard credentials and playable resource details with the connection as usual. Show retained unmatched books in the records management view, where they can be linked or explicitly deleted. Removal/disconnect copy explains that personal records remain on the device.

This is a deliberate extension to the earlier Audiobookshelf design's account-cache deletion policy: cached catalog/progress/artwork may still be cleared on disconnect, but the new bookmark/history archive survives. It never appears as another account's playable book automatically. Account changes must not silently rebind personal records. Explicit deletion of personal records is a separate confirmed operation.

## Persistence and playback ownership

The current implementation has one mutable PlaybackProgress record and application-level ten-second/pause checkpointing in AppContainer. Add a service-owned recording coordinator so historical capture follows the actual player even without a connected UI. Retire competing progress writers as part of that integration; a single ordered writer owns resume/history updates.

Use small boundaries within the existing modules:

- `:core:model`: saved positions, bookmark/history records, position-resolution policy, and repository contracts.
- `:data:local`: additive Room migrations, transactional personal-record persistence, queries, and import/export merging. Personal records must not cascade-delete with catalog books.
- `:playback`: observed playback capture, serialized navigation/recovery operations, checkpoint scheduling, and service command results.
- `:app`: bookmark/history screens, transient feedback state, export/import document selection, and manual dependency assembly.

Give events, sessions, bookmarks, and recovery operations stable unique IDs. Include session sequence numbers and wall-clock timestamps; order within a session by sequence so clock changes cannot reverse its events. Checkpoints have their own positions and sequence context. Page history reads and index by personal book/session; unlimited retention must not load every event into memory.

For navigation, durably capture intent and origin before dispatch, then atomically finalize both sides of the event and resume progress after observing the resulting position. A player command and a database transaction cannot be globally atomic: unfinished intents after process death remain interrupted operations, with the last durable origin/checkpoint available. Serialize commands and correlate callbacks to prevent duplicate records, crossed book identities, or stale progress overwrites. Ordinary starts/stops use observed positions and transactional updates where possible.

If durable recording fails, surface degraded recovery protection and retry boundedly. Do not falsely confirm saves. Explicit recovery waits for successful origin persistence before moving; ordinary transport remains usable if storage is unavailable, with a visible warning that new recovery points cannot be guaranteed. Shutdown flushing is best effort, never the sole durability mechanism.

An additive migration preserves existing catalog/resume data. It may expose the old resume position as a labeled pre-history recovery point, but must not fabricate prior sessions or playback events.

## Export and import

Export a single versioned JSON document through Android's document picker. Offer all personal records or one book's records. Include book/part identity descriptors, bookmarks, sessions, events, checkpoints, sequence information, and schema version. Exclude audio, artwork, credentials, access tokens, authenticated URLs, and local access grants. Export reflects a consistent database snapshot and reports success only when writing finishes. Explain that the file contains readable listening history and notes and must be kept by the user to survive reinstall.

Import validates format/version, coordinate bounds, identities, references, and resource limits before committing any records. Reject unsupported versions and malformed files with an explanation and no partial import. Parse away from the UI thread; bound input to 100 MiB and one million records for 1.0, reporting an explicit limit error. Large archives remain exportable per book.

Merge immutable history by stable event/session IDs and bookmarks by stable bookmark IDs. Reimporting the same file creates no duplicates. Conflicting immutable content under the same ID rejects the import. For an existing bookmark with different editable content, retain the local value and report the conflict for explicit keep-local/use-imported resolution; do not trust timestamps alone to choose a winner. Import reports added, unchanged, conflicting, and unmatched counts. Import does not move playback or overwrite current resume progress.

Match automatically only with compatible stable identity and media layout. Titles/authors and approximate durations are suggestions, never enough for automatic matching. Cross-install local IDs, connection IDs, and document grants cannot be assumed portable. Retain unmatched records and offer explicit linking to a library book; validate part mappings before enabling restoration. Imported metadata is not permission to contact a server or open an arbitrary resource.

Export/import is an archive merge, not synchronization. Deletions are not propagated: importing an older file can restore records previously cleared on this device. State that in import confirmation. Exporting after edits includes the current bookmark values.

## Acceptance criteria

1. A bookmark tap saves the position at capture while playback continues. Optional editing never shifts it; failures and retries cannot duplicate a successful save.
2. Scrubbing produces one event with both endpoints. Repeated skips create individual events and one temporary Undo origin. Natural part transitions and buffering create no false seeks or listening starts.
3. Undo is discoverable, does not move controls, cannot be activated by tapping its message or repeating skip taps, respects accessibility timeouts, and preserves current transport state.
4. Historical Restore here records both endpoints, updates resume consistently, and pauses. Either side remains recoverable afterward.
5. Screen-off playback, notification/headset commands, sleep timer, audio interruptions, book replacement, completion, and service recreation produce correctly ordered records without depending on an Activity.
6. Forced process termination during playback or a seek retains durable recovery points and labels uncertainty honestly. Failed storage cannot produce a false successful bookmark/recovery acknowledgement.
7. Multipart books with unknown durations, refreshed remote metadata, removed parts, and changed editions resolve correctly or visibly require user action. No saved position silently selects unrelated audio.
8. Catalog removal and account disconnect preserve inspectable/exportable personal records while removing connection credentials/resources. Clearing history preserves bookmarks and resume and cannot be undone by stale queued writes.
9. Export/import round-trips positions, notes, and event relationships; repeated imports are idempotent. Test conflicts, malformed/oversized files, unsupported versions, unmatched books, cancellation, write failures, and imported content with resource-like strings.
10. Room migration preserves existing progress and personal records survive catalog replacement/deletion. Large history queries are paginated. Clock changes do not reorder a session.

Verification during implementation includes focused state-machine/position/merge tests, Room migration and transaction tests, and Android interaction checks. Inspect small screens, large fonts, dark mode, and screen-reader behavior. Real headset, screen-off, interrupted-process, and remote-media checks remain explicit device gates; compilation alone does not establish those behaviors.

## Review notes

The core interactions, retention, recovery, and local export/import scope were approved in conversation. Written review should also check the concrete defaults supplied here: session boundaries, retention after removal/disconnect, feedback priority, import conflict handling, and input limits. This work stops at design/specification; implementation planning and code changes are separate work.

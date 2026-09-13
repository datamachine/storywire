# Audiobookshelf downloads for offline playback

Status: proposed design; no implementation changes.

## Product contract

A user can download a complete audiobook from the configured Audiobookshelf account,
then play, seek, change speed, use chapters, bookmark, and resume after restart without
network access or a valid server token. Downloading does not create a second book:
catalog identity, part identity, progress, bookmarks, and listening history remain shared
between streaming and offline playback.

V1 supports explicit whole-book downloads of original supported audio files, a persistent
queue, pause/resume/cancel/retry, progress notifications, an Offline library filter, and
storage management. No automatic downloads, transcoding, export to shared storage,
partial-book offline playback, automatic eviction, or server progress synchronization.

## Alternatives and decision

1. **Managed complete files (recommended).** Explicit ownership, exact storage accounting,
   reliable whole-book availability, and straightforward deletion. Requires a transfer queue
   and crash-safe file lifecycle.
2. **Media3 download/cache infrastructure.** Useful media infrastructure, but still needs
   account-aware refresh, stable cache keys, version validation, and whole-book completeness.
   Adds complexity to the existing direct-file playback boundary.
3. **Cache while streaming.** Convenient but cannot promise a complete offline book.
   Treat as a separate possible optimization, not the download feature.

## User experience

Book details exposes Download with size when known. From the remote browser, Download
first imports the selected metadata and enqueues it; repeated taps are idempotent.
The existing Add action continues to import metadata only.

States: Queued, Waiting for Wi-Fi, Downloading, Paused, Needs sign-in, Failed,
Verifying, Downloaded, and Removing. Show bytes, total size when known, and completed
parts. Unknown totals use indeterminate progress rather than fabricated percentages.

A Downloads screen lists active and completed books, total used space, and free storage.
Actions are Pause, Resume, Retry, Cancel download, and Remove download as appropriate.
Cancel removes partial bytes. Pause retains them. Remove download preserves the book,
progress, and records; it reverts future playback to streaming.

Downloads default to unmetered networks, labelled Wi-Fi only, with an explicit per-job
allow-metered override. Never silently override that choice. One book and one file
transfer at a time initially; enqueue order is FIFO.

Play prefers a verified complete download. Incomplete downloads do not count as offline:
the user can stream separately if online. A locally detected missing/corrupt file invalidates
availability and shows Repair download / Stream when connected, without silently using
mobile data. A newly completed download takes effect on the next playback load.

## Identity, persistence, and storage

Keep PlaybackResource.Source and Book.sourceRef as the catalog representation. Download
availability is an additional local realization of that identity, not a conversion to an
unrelated SAF import.

Add Room download tables in the next migration (currently schema 5):

- DownloadBook: book/account identity, manifest generation, desired state, transfer state,
  network policy, sanitized error category, creation/update timestamps.
- DownloadPart: generation, stable audio-file/part ID, order, expected length, source validator,
  relative generated path, durable byte count, completion state, local SHA-256.

Persist an immutable manifest snapshot containing ordered parts, durations, chapters, and
source revision evidence. Metadata refresh must not silently replace the part layout for
a downloaded generation. Explicit replacement builds a new generation and activates its
catalog/layout and download pointer together, using existing saved-position reconciliation.

Use app-private no-backup storage, outside cacheDir. Generated account/book/generation keys
form paths; never use server filenames as filesystem paths. Audio is excluded from backup
and records archives. Tokens and passwords never enter manifests, job arguments, URLs,
Room, or progress logs. Locally computed hashes detect later corruption but do not prove
authenticity against the server.

Check remaining required space plus a 256 MiB reserve before starting each part. Unknown
sizes require incremental free-space checks. Handle ENOSPC regardless of estimates; pause
with a storage error and retain recoverable progress. Never evict existing downloads.

## Transfer boundary

Separate DownloadCoordinator (commands/state), DownloadRepository (Room), DownloadFileStore
(files/publication), AudioDownloadTransport (authenticated streaming HTTP), and
DownloadScheduler (Android execution). Application wiring connects them; workers do not
depend on ViewModels or PlaybackService. Do not hold the account coordinator mutex for
the duration of a large file transfer.

Use a streaming transport, not AudiobookshelfClient's bounded 8 MiB response-body reader.
Fetch fresh metadata and validate account download permission before transferring.
Verify Audiobookshelf's supported download/file routes and permission enforcement against
the supported release during implementation; existing playback-range success alone does
not establish permission to download. Do not bypass a disabled download permission.
Prefer validated direct file requests without opening listening sessions; any required
negotiation session must be closed without progress sync.

Reuse endpoint policy and token coordination. Acquire credentials at request time.
A 401 gets at most one refresh/retry; a 403 is terminal until user intervention.
Connectivity/5xx failures use bounded exponential retries, then a visible Retry state.
Cancellation closes the active response/call promptly.

Resume only when source identity is validated. Use Range and If-Range with a strong ETag
or a suitable Last-Modified validator. Require 206 with matching Content-Range start,
total, and manifest identity before appending. A 200 response restarts the part, never
appends. A changed validator/size invalidates that partial part. Without reliable validators,
restart interrupted parts. Handle 416 by revalidating rather than assuming completion.
Use identity encoding so byte offsets correspond to saved bytes.

Stream into .part files. Flush and sync bytes before advancing durable checkpoints.
On recovery reconcile actual length and committed offset. Verify expected length and
hash, then atomically rename within the same filesystem. Publish Downloaded in Room
only after every required audio part exists and validates.

Filesystem and Room writes are not a single transaction: startup reconciliation must
handle renamed-but-unpublished files, incomplete records, orphan generations, and missing
published files. Generation tokens prevent canceled/replaced jobs from publishing late.
Never combine parts from incompatible source revisions.

## Android execution

For API 34+, use user-initiated data transfer jobs scheduled from the visible user action,
with the required permission, notification, and network constraint. For API 24–33 use
WorkManager's foreground execution fallback. Both adapters use the same durable queue
and transfer engine; Room is the source of truth, not in-memory scheduler state.

Respect OS stop and notification cancellation. Reconcile on app start and job entry;
resume only when scheduling rules permit. After force-stop, require app reopening.
Do not promise uninterrupted execution after reboot or OS termination. Display resumable
state if user action is needed to restart a job.

Android references:
- https://developer.android.com/develop/background-work/background-tasks/uidt
- https://developer.android.com/develop/background-work/background-tasks/data-transfer-options

## Playback and removal

Replace PlaybackService.loadBook's sourceRef-only branch with local-first preparation:
SAF local resource → existing local path; complete download → local playlist; otherwise
remote streaming → existing session resolver.

Downloaded playback must resolve through a local dependency that exists without an
active account session. Preserve catalog/part IDs in MediaItem extras. No server session,
token refresh, or cover fetch is permitted on the complete-download playback path.
Retain locally available metadata and artwork; absent artwork uses the normal placeholder
and does not block offline readiness.

Acquire a generation lease before playlist preparation and hold it for the playlist's
lifetime. Removing a download in use asks to stop playback; after checkpoint/stop and
lease release, mark Removing and delete the exact generation. It must not unlink files
that ExoPlayer might open on a later part transition.

Proposed account policy: explicit Disconnect/account replacement removes that account's
downloads, matching current account-scoped catalog cleanup. Show the book count and size
in confirmation before retirement. Cancel and fence transfers, stop/checkpoint affected
playback, detach resolution, clear credentials, and remove scoped files/catalog entries.
Existing retained records follow current policy. Ordinary network loss or expired tokens
does not remove downloads or block offline playback. Keeping downloads after explicit
disconnect is a separate product choice requiring retained account/catalog identity.

## Acceptance tests and implementation order

1. Schema migration, manifest/file state machine, source revision validation, space checks,
   and crash reconciliation; preserve all existing catalog and record data.
2. Streaming authenticated downloader and scheduler adapters; test 200/206/416, changing
   source files, unknown length, 401/403, redirects, interruption, disk full, duplicate taps,
   cancellation, account switch, and late completion.
3. Local-first service preparation with generation leases; assert zero network calls for
   downloaded playback, including with expired credentials and unavailable server.
4. Details/downloads UI, notifications, offline filter, and explicit cleanup confirmation.
5. Native acceptance with controlled single-M4B and multipart fixtures: download, airplane
   mode, play, chapter/cross-part seek, background controls, bookmark/history, force-stop,
   restart/resume, removal during playback, and interrupted-download recovery.

Cover both API 34+ scheduling and the older fallback. Existing local imports and remote
streaming must continue working. Use a small controlled server fixture for repeated full
downloads, not an arbitrary multi-gigabyte title from the user's library.

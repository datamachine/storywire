# Plex and multiple remote libraries

Status: design draft for user review. No implementation changes.

## Outcome and agreed requirements

One Omnitome installation can retain many remote server connections, each with
multiple enabled libraries. Audiobookshelf and Plex connections coexist, including
multiple servers of either provider. There is no global active server.

The remote browser defaults to **All libraries**, combining the cached indexes of
all enabled libraries, with server and library filters. Each result identifies its
server and library. Copies on different servers remain separate entries.

The user confirmed that their Plex audiobooks are albums in music libraries, with
the book's files represented as tracks. This is the supported Plex organization
for the first release.

The following details are proposed defaults for review: browser-based Plex sign-in,
direct playback and complete-book downloads, local listening progress, and the
connection lifecycle behavior below. This document supersedes the single-account,
single-selected-library constraints in the previous remote index design.

## Approach and scope

Use a connection registry with provider adapters and a combined local index query.
This reuses the existing source identities, catalog, player, and offline manifests.
Separate browsing per library would require less UI work but would prevent searching
everything together. Automatically merging editions across servers would require
new rules for identity, progress, and media fallback; it is excluded.

Included: multiple accounts/servers/libraries, Plex connection setup, album browsing,
metadata and artwork import, direct playback, complete-book downloads, independent
index refresh, and migration of existing Audiobookshelf data.

Excluded: transcoding, server progress synchronization, automatic duplicate merging,
automatic alternate-source playback, Plex Home managed-user switching, Plex Relay,
periodic background indexing, configuration import/export, and multi-device config
synchronization. “One config” means persisted app configuration on this device.

## Configuration and identity

Persist a versioned configuration containing a collection of connections and the
last browse filter. Default the filter to All libraries after migration.

Each connection contains:

- `connectionId`: immutable app-generated ID.
- `provider`: explicit `AUDIOBOOKSHELF` or `PLEX` discriminator.
- `displayName`: editable server label.
- `address`: validated server endpoint, including an optional path prefix.
- `userId` and optional display username: provider account identity.
- `serverIdentity`: provider server identifier when available; Plex requires its
  machine identifier to distinguish a server from its network address.
- `credentialRef`: reference to encrypted provider-specific credentials.
- `enabledLibraryIds`: a set; an empty set enables no remote browsing.
- `cleartextAcknowledged`: preserves the existing explicit HTTP policy.

Persist discovered library names separately from their enabled state so filters and
source labels work offline. Preserve a display-label snapshot for retained imported
books after a connection is removed. Names and addresses never form book identity.

Reuse `SourceAccount(connectionId, userId)`, `SourceBookRef(account, libraryId,
itemId)`, and `SourcePartRef`. All requests and queries carry the full account and
library coordinates. IDs from two servers may be identical without colliding.

Reauthentication of the same server and user preserves connection identity. Editing
an endpoint must verify the same server/account before activation. A different
account or server is added as a new connection; it cannot silently inherit books.
For providers without a verifiable server identity, ambiguous endpoint changes must
use a new connection. Prevent duplicate additions of a known provider/server/user
combination and direct the user to the existing connection.

## Credentials and connection setup

Replace the singleton token file API with encrypted credential records keyed by
credential reference. Keep Audiobookshelf's refresh-token behavior in its adapter;
Plex credentials have their own schema and must not be forced into `TokenPair`.
Credentials stay in Keystore-backed no-backup storage, outside the configuration,
Room, media URLs, MediaSession extras, and logs.

Audiobookshelf setup retains endpoint, username/password, and HTTP acknowledgement,
then offers library checkboxes and a display name. Adding it leaves other saved
connections intact. No libraries are enabled until selected.

Proposed Plex setup:

1. Authorize through Plex in the system browser, without collecting the Plex
   password inside Omnitome. Use a stable app-installation client identifier.
2. Discover accessible servers and let the user select one or more. Each selected
   server becomes a separate connection; owned and shared servers are eligible
   when the authenticated user has access.
3. Validate a direct endpoint and server identity, then offer only music libraries
   for explicit selection. Allow a manually supplied reachable endpoint for a
   selected server, subject to the same validation.
4. Save each connection only after authentication and server validation succeed.
   A failed or cancelled addition leaves existing connections untouched.

Plex account authorization may yield access to several servers, but each connection
uses its own credential record for server requests. Removing one connection deletes
its local record without globally revoking authorization needed by other servers.
Account authorization retained for discovery is separately referenced and is removed
locally once no connection needs it. Explicit account-wide sign-out is out of scope.

Plex's exact current browser authorization/discovery sequence is a protocol
validation gate, not an asserted implementation detail. Verify it before committing
to endpoint-level code; an inability to support this flow requires revising this
section, not silently substituting manual token entry.

## Runtime boundaries

Replace `RemoteConnectionCoordinator.active` with a registry keyed by connection ID.
Each entry owns its provider adapter, authentication state, and lifecycle generation.
Network calls use an immutable entry snapshot and do not hold a global mutex.
Per-connection lifecycle guards and provider token-refresh locks serialize only the
operations that need them.

Provider construction supplies four focused capabilities: `BookSource`, artwork
loading, playback resolution, and a generic `RemoteDownloadBackend`. Rename the
Audiobookshelf-specific backend wrapper; reuse `AudioDownloadTransport`.

`RemoteCatalogGateway` exposes connection collection state, connection-scoped library
discovery, and account/library-scoped page fetching. The index syncer must receive
the account explicitly in its fetch function rather than capturing active state.
Import and artwork continue using full `SourceBookRef` values.

Playback resolves the saved book account through the registry. Return a session
handle that retains both its owning resolver and authenticated data-source factory;
the service uses that factory for the session and closes it through the same owner.
The current global `dataSourceFactory()`/unqualified `closeSession(sessionId)` seam
must change so sessions from different servers cannot collide or select credentials
from whichever server the UI happens to show. Session handles and credentials remain
service-private; never publish them through MediaSession.

Download backend lookup accepts `SourceAccount` at enqueue and worker execution.
Queued jobs resolve their own source after process restart. Keep existing serialized
complete-book transfer scheduling initially; adding servers does not require parallel
downloads. A failed server job releases the transfer slot so other servers can run.

Verify complete offline manifests before requiring any remote connection, including
startup resume. Replace `restoreLastBook`'s global `isConnected` check with eligibility
for that book's source or a verified local manifest.

## Plex book mapping and media behavior

Proposed mapping to validate with sanitized server fixtures:

| Plex value | Omnitome value |
| --- | --- |
| Music library section ID | Library ID |
| Album rating key | Book item ID |
| Album title | Book title |
| Album artist | Author, if present |
| Album summary and artwork | Description and cached cover |
| Album genres/collections, when returned | Searchable tags |
| Track plus selected underlying media part identity | Stable book-part reference |
| Disc number, track number | Primary book-part ordering |

Do not infer series or narrator from titles. Unavailable fields remain empty.
Fetch album summaries in pages for indexing; fetch all tracks and full metadata on
import. Disc then track number defines order. For missing/equal numbers, use natural
title ordering followed by stable track/part IDs as deterministic tie-breakers.

Single-track M4B albums are valid books. Multiple discs remain one book. Use known
track durations for whole-book duration. Respect existing unknown-duration behavior
when durations are unavailable; never fabricate seek offsets. Expose track boundaries
as parts; embedded chapter extraction from Plex media is not promised in this slice.

For tracks with alternate media versions, choose one supported original version
deterministically and persist its identity. Never concatenate alternate versions.
Reject unsupported multi-part media within an individual track with a clear message
in the initial adapter. Multiple tracks per album remain supported. A changed media
identity invalidates an incomplete download generation rather than mixing bytes.

Direct original-file playback and downloads use validated server media routes with
request-scoped authentication. Unsupported codecs/containers or denied access produce
specific errors without starting a transcode or silently trying another server.
Downloads remain contingent on server/user permission and the validated protocol;
do not circumvent restrictions. Reuse the existing byte-range, validator, storage
reserve, verification, and atomic publication rules.

## Combined browsing and index refresh

Filters are All libraries, one server, or one library within a server. Persist full
filter coordinates, never a bare library ID. Reset an invalid filter to All libraries.
Search covers title, author, series, and tags across the filtered enabled libraries.
Connection/library labels are always visible on results. Imported state derives from
the catalog using full source identity.

Extend index queries to accept the enabled account/library set, join source labels,
and return a deterministic order: normalized title, connection ID, library ID, item ID.
Use database paging for result presentation; do not materialize every connected
library's index into the ViewModel. Discovery/index storage remains distinct from
the imported personal library.

Keep the existing per-library atomic replacement and 24-hour freshness policy. On
remote-browser entry, refresh missing/stale enabled libraries across connections.
Manual Refresh affects libraries in the current filter. Limit indexing to two
libraries concurrently app-wide; coalesce repeat refreshes for the same coordinates.
Browsing-filter changes do not cancel indexing or alter playback routing.

Before publishing, verify the connection generation and enabled membership still
match. Serialize that check and publication against removal/disable for that
connection. Removal cancels outstanding requests and prevents a late response from
recreating index rows or artwork. Failed/cancelled refreshes retain previous rows
and the last-success timestamp. Detect repeated pagination cursors/pages and enforce
a fetched-page count limit.

Show cached results immediately with per-library last-refresh/error status. Aggregate
status reports partial success, such as “4 of 5 libraries refreshed,” with a route
to the failed library. A never-indexed failed library must be distinguishable from a
successfully indexed empty library. One inaccessible server cannot blank the catalog.

## Connection lifecycle and UI

Settings gains a Remote sources list with provider, label, enabled-library count,
and independent status. Actions: Add source, Rename, Manage libraries, Reconnect,
and Remove connection. Authentication expiry and network reachability are separate
states; neither deletes config or local data.

- Disable library: cancel its indexing, exclude it from browse/search, retain its
  cached index, imported books, progress, and downloads. Imported books can still
  stream while their connection is available. Re-enabling runs the stale check.
- Network/authentication failure: keep indexes and all imported state. Mark affected
  work for retry or sign-in; other connections continue functioning.
- Remove connection: cancel its network jobs and streaming session, remove its
  credentials/config/index, discard incomplete transfers, and retain verified offline
  books with their artwork and listening state. Remove remote-only catalog entries
  using the existing records-detachment behavior; keep history/bookmarks recoverable
  in the records system. Do not stop a verified local offline session. Explain these
  effects in the removal confirmation. No server deletion or global logout occurs.

Reconnecting a retained connection restores its existing identities. Re-adding a
previously removed connection gets a new ID; automatic merging with retained offline
copies is excluded from this release.

## Migration and persistence

Migrate the old singleton config into one `AUDIOBOOKSHELF` connection, preserving its
connection ID, user ID, endpoint, cleartext acknowledgement, and selected library as
the enabled set. If no library was selected, start with an empty enabled set.

Copy and verify the legacy encrypted credentials into their new record first, then
atomically publish the versioned configuration and migration marker. Only afterward
retire the old record. Migration is restartable and must not generate new identities
on retry. Missing/unreadable credentials retain the connection metadata and mark it
Needs sign-in rather than clearing the catalog. A committed config never falls back
to re-importing the old singleton.

Existing source book/part hashes, progress, records, indexes, and offline manifests
are preserved. Add persisted library labels and any indexes needed for combined
queries with an additive Room migration from the then-current schema. Selection is
owned by configuration; any Room projection is derived and must reconcile to that
configuration on startup. No destructive schema rebuild or table-wide account cleanup.

## Security and provider verification

Preserve platform TLS validation and acknowledged HTTP policy. Credentials are added
only after the destination matches the connection's validated origin/path policy.
Plex account discovery and server HTTP clients are separate; do not forward an account
token to arbitrary returned URLs. Prefer validated direct HTTPS endpoints; endpoint
changes require server-identity validation. Cross-origin redirects remain rejected.
Artwork obeys the same policy as streaming and downloads.

Plex publishes music and authentication information in its
[Media Server API documentation](https://developer.plex.tv/pms/). The official
[API announcement](https://www.plex.tv/en-gb/blog/plex-pro-week-25-api-unlocked/)
also calls out authentication changes. Exact authorization, discovery, media-version
selection, download permission, and range-response behavior still require a focused
protocol check with a real test server; documentation search is not live validation.

Before adapter implementation is considered complete, capture sanitized fixtures and
verify browser authorization/cancellation, multiple server discovery, library and
album pagination, track ordering, authenticated covers, direct playback, seeking,
permitted original-file downloads, and rejected access. If a proposed capability
cannot be verified, revise its design and acceptance scope explicitly.

## Acceptance and validation

- Upgrade an existing Audiobookshelf installation without changing book IDs,
  resume state, bookmarks/history, downloaded files, or library membership.
- Configure two Audiobookshelf servers and two Plex servers, with two libraries each;
  restore them after process death, including a connection needing sign-in.
- Use identical library/item/part IDs across servers and prove catalog, artwork,
  credentials, search, imports, playback, and downloads remain isolated.
- Search the combined index offline; verify server/library filters, deterministic
  paging, persistent imported markers, and failed versus empty library states.
- Refresh with a mid-page failure, repeated pagination, concurrent removal, disable,
  and reauthentication; preserve good indexes and reject stale publications.
- Play from server A while browsing B and removing C; only C's work changes. Close
  sessions through their original resolver even if two providers issue the same ID.
- Queue downloads from multiple servers, restart, expire one server's credentials,
  and verify other jobs progress. Test range resume, changed files, and full-book
  verification with the existing offline acceptance rules.
- Remove a connection while a verified download from it plays; preserve playback,
  files, artwork, and listening state. Exercise reconnect and re-add semantics.
- Cover Plex single-track, multi-track, multi-disc, missing numbering/duration,
  duplicate numbering, alternate media versions, unsupported layouts/codecs, and
  permission-denied fixtures.
- Verify credential migration interruption, per-record clearing, secret redaction,
  server identity mismatch, and redirect/origin rejection.

Use unit tests for adapters, routing, refresh/lifecycle coordination, and migration
decisions; Room/Keystore instrumentation for durable migration and isolation; and
an explicitly selected device plus test servers for end-to-end playback/downloads.
Build, unit tests, and lint remain required. Report live protocol and device results
separately from local test results. Never commit credentials or audiobook content.

## Delivery sequence

1. Validate the proposed Plex authorization and media protocol with sanitized fixtures.
2. Introduce collection configuration, credential migration, registry routing, and
   generic download/session boundaries; prove multiple Audiobookshelf connections.
3. Add enabled-library management and combined indexed browsing.
4. Implement Plex through the same boundaries and verify the mixed-provider journey.

These are stages of this feature, not authorization to begin implementation. Write
the implementation plan after the user reviews this design.

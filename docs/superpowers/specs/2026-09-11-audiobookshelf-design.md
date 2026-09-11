# Audiobookshelf connection and streaming design

Status: planning complete; implementation has not started. User direction: use best practices, support user-supplied network access, and complete the spec and plan only for now.

## Outcome and scope

A user connects one Audiobookshelf account, selects an audiobook library, browses its books, and plays a book with chapters, authenticated artwork, seeking, speed, and persistent local resume. Existing local imports remain available. Audiobookshelf is the first remote provider.

The initial release supports one configured server/account at a time, paginated browsing, direct-play audio, and local progress for remote books. It does not download audio, transcode, synchronize listening progress to the server, administer libraries, support podcasts, or add other providers. The connection screen must explain that listening progress is currently saved on this device only. A playback session may still be created/closed on the server to obtain playable tracks; this is separate from progress synchronization.

## Design choice

Use a focused Audiobookshelf adapter behind small source and playback-resolution interfaces. Putting server calls directly into the local importer would mix credentials and catalog persistence. Building a universal multi-server framework would add untested abstractions. The chosen boundary allows a second provider later while implementing only the operations needed now.

Keep ExoPlayer service ownership and the existing four modules. Add `:data:remote` for connection/authentication, Audiobookshelf DTOs, API calls, and resource resolution. Shared source references and interfaces belong in `:core:model`. The app assembles dependencies; playback must not depend on app UI or a concrete Audiobookshelf client.

## Server addresses and transport

Accept a server base URL, including an optional reverse-proxy path prefix. Examples include `https://audiobooks.example.com/`, `http://192.168.1.20:13378/`, and a Tailscale DNS name. Preserve explicit ports and path prefixes; normalize scheme/host and trailing slash. Reject user-info credentials, query strings, fragments, invalid ports, and schemes other than HTTP/HTTPS. Treat a missing scheme as HTTPS; never silently downgrade after a TLS failure.

Use platform certificate and hostname validation. A private CA must be trusted through a documented Android trust configuration; do not add a trust-all client or an ignore-certificate button. Initial support uses system-trusted certificates. Explicit HTTP is available after a per-connection acknowledgement that credentials and audio travel unencrypted at the application transport layer. A VPN may encrypt the underlying link, but the app does not infer that from hostnames or IP ranges.

Android cleartext policy must permit explicit HTTP connections; application request policy limits them to the configured endpoint and acknowledged scheme. Apply the same policy to API, artwork, refresh, and audio requests. Do not enable arbitrary WebView browsing.

Resolve relative API paths under the configured prefix. Authenticated requests and server-returned media URLs must stay within the configured origin and prefix; reject cross-origin URLs, path traversal, and HTTPS-to-HTTP redirects. Disable automatic authenticated redirects and follow only validated same-origin/prefix redirects with a bounded hop count. A changed address requires reconnection and credential validation. Do not probe alternate IPs or copy credentials to a new origin.

Cloudflare Tunnel is a transport option and needs no provider-specific app setting. Tailscale/VPN connectivity is managed by the device. Cloudflare Access, proxy Basic Auth, browser challenges, and OIDC-only servers are separate authentication systems and are outside this slice. Detect HTML/challenge responses and show an actionable unsupported-login message; do not report them as incorrect Audiobookshelf passwords. Tunnel operators must provide an endpoint usable by native clients. Do not embed Cloudflare service secrets in the app.

## Authentication and secret lifecycle

Use the Audiobookshelf mobile JWT flow, with local username/password login. Password exists only for the login request and is cleared from UI state afterward. Request access and refresh tokens, ignore legacy permanent `user.token`, and never ask ordinary users to create an administrator API key. Servers without the modern token flow receive a compatibility error.

Store the token pair as one atomically replaced encrypted record using Android Keystore AES-GCM and a private file in the no-backup directory. Store nonsecret connection preferences separately. Exclude authentication state from backup/device transfer; key invalidation or missing/corrupt ciphertext returns the user to login without losing local books.

Serialize refresh per connection. Refresh shortly before expiry where possible; after a 401, refresh once and retry an eligible request once. Concurrent requests share the refreshed pair. Never automatically retry login or replay a session-creation POST whose outcome is unknown. Persist rotated tokens before releasing refresh waiters. Invalid refresh credentials require login; network errors retain the encrypted pair for retry. Disconnect clears local tokens even if server logout fails.

Do not expose passwords/tokens in Room, MediaItem metadata/extras, URLs, logs, exception messages, analytics, test fixtures, or generated object string representations. Log sanitized operation/status categories only. Tokens must be isolated by connection and account; changing account clears its remote metadata/progress/artwork after stopping that account's playback.

## Source identity and catalog

Use a generated connection ID plus server user ID and library item ID for stable, unambiguous book identity. Part identity uses the server's stable audio-file identifier, not a signed URL or playlist position. Chapter IDs are namespaced to their book. Preserve server track order and convert seconds to milliseconds with checked, finite, nonnegative conversion.

Persist source references and ordinary metadata, never authenticated stream URLs or headers. Add an additive Room migration for nullable source identity fields; local records retain their IDs, resources, and progress. A refresh transaction replaces the selected book's metadata/parts/chapters while preserving progress by stable part identity. If a part disappears, use whole-book offset only when current durations are known; otherwise prompt to restart or choose a part.

Browsing is paginated and cancellable; do not import an entire server on connection. Persist a selected remote book before playing so current checkpoint logic has a catalog row. Disconnect removes only the remote account's cached records and covers. Existing global Clear library remains a local catalog operation and must never delete remote server media.

## Playback and artwork

Before loading a remote book, fetch expanded metadata and obtain a direct-play session/track list using the verified server API. Reject unsupported/transcode-only responses with an explicit message. Use session track offsets/durations to validate that the playlist covers the expected book timeline; do not assume arbitrary HLS segments are book parts.

MediaItems carry opaque source references. A service-side resolver maps them to request-scoped URLs and credentials immediately before opening bytes. Wire a service-accessible dependency provider from the Application; its contract lives in playback and does not require an Activity or ViewModel. Preserve ordinary local content URI handling. A global HTTP default Authorization header is forbidden because it can contaminate unrelated requests.

Validate every media URL/redirect before attaching credentials. On authorization expiry, allow one coordinated credential refresh; on expired playback resources, rebuild resolution from the source reference and recover the saved part/offset with a bounded retry. Preserve pause state and speed; unavailable network/media surfaces Retry without an infinite playback loop. A removed item remains visibly unavailable until removed locally or successfully refreshed.

Keep session ownership in the playback service. Close a remote session best-effort on replacement, disconnect, explicit stop, or service teardown. Do not submit progress-sync updates in this release. Persist book/part progress locally on the existing checkpoint schedule and pause transitions. Process recreation restores a paused book; an active service session must not be reset by Activity recreation.

Fetch authenticated covers through the same scoped client and cache them privately. Provide a token-free local FileProvider URI or artwork bytes for media notifications. Verify external SystemUI access rather than assuming `content://` alone grants permission. Evict account-specific cached artwork on disconnect.

## User experience and failures

Settings exposes Connect to Audiobookshelf, connection status, selected library, and Disconnect. The connection screen has server URL, username, password, busy state, and inline errors. A source selector separates Local from the selected server library. Server browsing supports loading, empty, retry, pagination, and permission-denied states; search is limited to loaded results and labeled accordingly until server search is implemented.

Reuse book details and player. Disable duplicate connection/play requests and cancel stale browse work on account/library changes. Distinguish bad credentials, expired login, unreachable server, TLS failure, rate limiting, inaccessible library, missing media, unsupported response/version, and proxy login requirements. Never display raw server bodies. Respect Retry-After for 429/503; automatic retries are bounded and limited to safe operations.

## Compatibility evidence and acceptance

Implementation must pin a server release/source revision and sanitized request/response fixtures before coding the adapter. Support is declared only for the tested release and compatible modern JWT/direct-play responses; no blanket claim for all Audiobookshelf versions. Primary references checked on 2026-09-11:

- [Audiobookshelf authentication source](https://github.com/advplyr/audiobookshelf/blob/master/server/Auth.js): `/login` with `x-return-tokens: true`, access/refresh token response, and `/auth/refresh` with `x-refresh-token` establish the mobile flow. Master is mutable; pin it during implementation.
- [API-key guidance](https://audiobookshelf.org/docs/documentation/server-management/api-keys/): third-party apps should use JWT rather than automation API keys.
- [Generated OpenAPI](https://github.com/advplyr/audiobookshelf/blob/master/docs/openapi.json) and the matching server/client source establish catalog/playback endpoints. The [legacy API reference](https://api.audiobookshelf.org/) labels itself unmaintained; do not treat it as authoritative for current auth.

Acceptance requires URL/credential isolation tests; refresh concurrency/rotation tests; real Room migration tests; mock-server direct-play/range/expiry tests; local playback regressions; and an Android browse-to-resume journey. Exercise path-prefix hosting, HTTPS reverse proxy, explicitly acknowledged HTTP, offline return, cancellation, disconnect during playback, and process restart. Physical headset, VPN routing, Cloudflare infrastructure, and API 37 runtime evidence are reported separately where hardware/services are unavailable. Never use live user credentials in committed fixtures.

## Delivery boundary

The existing local emulator journey passed 22/22 after installing the current APK. Earlier physical-device and M4B findings come from the reviewed OpenCode session and are historical evidence, not newly repeated tests. Full local release/device gates remain open. This design does not authorize editing DNS, tunnels, server configuration, or creating user accounts. Planning is complete with the paired implementation plan; all implementation tasks remain unchecked.

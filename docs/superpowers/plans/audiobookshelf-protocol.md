# Audiobookshelf Protocol Boundary

This document records the Audiobookshelf server contract used by Omnitome's
remote data layer. It is intentionally narrower than the complete server API:
Omnitome supports one configured server/account, library browsing, cover
loading, and direct-play audiobook playback. Progress synchronization and
downloads are outside this boundary.

## Authority and pin

Live validation against 2.36.0 corrected three assumptions in the original review:
authenticated routes are under `/api`, libraries are wrapped in a `libraries`
object property, and direct play is numeric `playMethod: 0`.
All library/item/session paths below are relative to `/api`; authentication
paths remain relative to the configured installation root.

The route and response-shape review was performed against the official
Audiobookshelf server repository at commit:

`e8ed9870343f2fa54771020f1c130e46ac9e319f`

Relevant source reviewed:

- `server/Auth.js`
- `server/routers/ApiRouter.js`
- `server/controllers/LibraryController.js`
- `server/controllers/LibraryItemController.js`
- `server/managers/PlaybackSessionManager.js`
- `server/entities/PlaybackSession.js`

The generated OpenAPI document is incomplete for playback and authentication,
so the pinned server source is authoritative for those routes. If the server
contract changes, update this pin and the sanitized fixtures together.

## Endpoint policy

The user enters a base URL. Omnitome accepts HTTPS URLs, hostnames without a
scheme (which default to HTTPS), explicit ports, IPv4, IPv6, and an optional
path prefix. HTTP is supported only after an explicit cleartext acknowledgement
in connection settings. Credentials are never sent before that acknowledgement.

The client uses the platform TLS stack and rejects user-info, fragments, and
query strings in the configured base URL. It does not install a trust-all
certificate manager. Every request and server-returned media URL must remain on
the configured scheme, origin, and path prefix. Cross-origin and unsafe-prefix
redirects are rejected rather than followed. Redirect handling is bounded.

Cloudflare Tunnel, direct LAN access, Tailscale, and similar transports are
equivalent to the client: they provide a URL, optional path prefix, and normal
HTTP(S) reachability. Cloudflare Access/OIDC browser challenges are not
implemented by this protocol layer; an HTML challenge response is reported as
an authentication/endpoint error instead of being parsed as JSON.

## Authentication

| Operation | Method and path | Request details | Required response fields |
| --- | --- | --- | --- |
| Login | `POST /login` | JSON `{ "username": ..., "password": ... }`; header `x-return-tokens: true` | `user`, `user.accessToken`, `user.refreshToken` |
| Refresh | `POST /auth/refresh` | header `x-refresh-token: <refresh token>` | refreshed token payload containing `user.accessToken` and, when rotated, `user.refreshToken` |
| Logout | `POST /logout` | header `x-refresh-token: <refresh token>` | success status; local credentials are cleared regardless of response |
| Current user | `GET /api/me` | bearer access token | user object |

Bearer access tokens are sent in the `Authorization` header. A 401 response
causes one serialized refresh attempt using the refresh token, followed by one
retry of the original request. Concurrent callers share that refresh attempt;
the client never refreshes in parallel or loops indefinitely.

Tokens are stored only in the Android Keystore-backed encrypted token store.
They are not placed in Room rows, URLs, logs, screenshots, crash messages, or
`PlaybackResource` values. Logout clears the local token pair even when the
server is unreachable.

## Library and item browsing

| Operation | Method and path | Query/response contract |
| --- | --- | --- |
| List libraries | `GET /libraries` | response is `{"libraries":[...]}`; select a book library |
| Library detail | `GET /libraries/{libraryId}` | library object |
| Page library items | `GET /libraries/{libraryId}/items` | query `include`, `limit`, `page`, `sort`, `desc`, `filter`; response contains `results`, `total`, `limit`, and `page` |
| Search library | `GET /libraries/{libraryId}/search` | server search response; mapped to the same safe item model |
| Item detail | `GET /items/{itemId}` | library item object |
| Cover | `GET /items/{itemId}/cover` | authenticated image bytes; cache key is server/account/item identity, never a tokenized URL |

The data layer maps only fields needed by the app and tolerates unknown server
fields. Missing optional metadata is represented as null/empty values rather
than causing the entire page to fail.

## Direct-play session and media

To obtain server-authorized track metadata, the client starts a playback
session:

`POST /items/{itemId}/play`

The response includes a session `id`, `libraryItemId`, `duration`,
`playMethod`, `chapters`, `audioTracks`, and the `libraryItem`. Omnitome accepts
only a direct-play response. The selected track must have a supported audio
format and a duration/URI consistent with the returned session metadata. A
transcode or otherwise unsupported play method is surfaced as an explicit
unsupported-playback error; the client does not silently download or transcode
content.

The session's track entry identifies the media file and its server-relative
file route. The client resolves that route against the configured base URL and
uses the authenticated HTTP data source for playback. It does not persist the
access token in a `MediaItem`, `PlaybackResource`, Room row, or URI query
parameter. Session cleanup uses:

- `POST /session/{sessionId}/sync` only when future progress sync is enabled;
- `POST /session/{sessionId}/close` when playback ends or is abandoned.

The initial implementation intentionally does not sync progress. It does close
sessions when it has a server session to close, with best-effort cleanup that
does not mask the original playback error.

## Sanitized fixture provenance

Fixtures added with the remote implementation must be synthetic and contain no
real hostname, username, password, token, library title, cover, or media
content. Each fixture should include a comment or companion test name pointing
to the endpoint above and the pinned server commit. Test assertions must verify
that secrets are not copied into domain models, request URLs, logs, or persisted
playback resources.

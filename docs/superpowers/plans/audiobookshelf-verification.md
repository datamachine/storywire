# Audiobookshelf integration design and verification

## Design

The configured URL denotes the installation root, including an optional reverse-proxy
prefix. Login, refresh, and logout use that root. AudiobookshelfClient adds exactly one
`api` segment to authenticated RemoteRequests; source, artwork, and session callers
continue to express paths relative to the API. Server-returned media routes already
include `/api` and use the existing origin/prefix validation.

Libraries use the `{"libraries":[...]}` envelope. Only book libraries are offered.
Compact browse metadata uses `authorName`; expanded item metadata uses `authors`.
Direct playback is numeric `playMethod: 0`; other methods remain unsupported.

These choices correct assumptions in the earlier synthetic fixtures and protocol notes.
The remote module declares INTERNET permission. The application permits cleartext
transport to support user-configured LAN endpoints; the client still rejects HTTP
until the explicit acknowledgement is provided. TLS validation remains unchanged.
The existing scope remains one account, direct streaming, private cached artwork,
and local listening progress. Server progress sync, downloads, and transcoding are
outside this integration.

## Live verification

Audiobookshelf 2.36.0, direct HTTP LAN, test account (credentials supplied via environment).
The opt-in AudiobookshelfLiveTest executes production Kotlin client, coordinator, source,
mapper, and playback resolver. It checks login, current user, libraries, two catalog pages,
expanded metadata, session negotiation, a 1024-byte authenticated range request (206),
session close, refresh, authenticated request with refreshed credentials, and logout.
The test passed without skips or failures.

Run with ABS_TEST_URL, ABS_TEST_USERNAME, ABS_TEST_PASSWORD, and
ABS_TEST_ALLOW_HTTP=true for explicitly acknowledged HTTP:

```sh
./gradlew :data:remote:testDebugUnitTest --tests '*AudiobookshelfLiveTest' --rerun-tasks
```

Without ABS_TEST_URL the live test skips; ordinary tests require no server.
The live account must contain a playable audiobook. The test opens and closes a playback
session and logs out its own token pair. It never submits listening-progress sync.
Credentials and response tokens are neither fixtures nor log output.

## Limitations

Cloudflare/Tailscale routing, Android 17, physical headset behavior, network interruption,
and token expiry during an active native stream remain unverified.

## Android and repository validation

On the existing omnitome_test AVD (Android 16 / API 36), using adb UI automation:

- Installed the debug APK without clearing existing app data.
- Connected to the LAN server with the test account and HTTP acknowledgement.
- Browsed the library with author names and imported one M4B audiobook.
- Verified expanded metadata, chapters, and native playback with advancing position.
- Sought forward 30 seconds and paused at approximately 46 seconds.
- Force-stopped and relaunched the app: it displayed 46 seconds of persisted progress.
- Resumed streaming from that position, returned to the launcher, and verified background
  PLAYING state. A media pause key changed MediaSession state to PAUSED.
- Left playback paused. The emulator retains the test connection and imported book;
  the pre-existing local book was preserved.

Existing Android instrumentation passed: 3 remote Keystore tests and 10 playback tests.
The full JVM test task, debug APK build, and lint passed. The opt-in live test skips
in ordinary runs and was separately executed successfully with the environment configured.

Native testing found and corrected missing INTERNET permission and cleartext permission,
in addition to the protocol mismatches. JVM tests alone did not detect these manifest gaps.

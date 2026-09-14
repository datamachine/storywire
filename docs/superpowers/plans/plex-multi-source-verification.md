# Plex and multi-source verification

Verification record for the multi-source design. Local checks are intentionally separated from
protocol and device checks: a green JVM/build result does not prove connectivity to a particular
Plex or Audiobookshelf deployment.

## Local validation

Environment: Linux workspace, Android SDK configured through `ANDROID_HOME`, no credentials or
audio fixtures stored in the repository.

- `ANDROID_HOME=/home/vcastellano/Android/Sdk ./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain` — **PASS** (14 September 2026).
- `python3 -m unittest discover -s tools/e2e -p 'test_*.py'` — **PASS**, 7 tests (14 September
  2026); parser/harness unit tests require no server or device.
- Focused lifecycle tests cover account-scoped cleanup ordering, preservation of verified offline
  books, missing-credential restore eligibility, and late-response invalidation.
- Existing provider tests cover sanitized Plex authentication, server discovery, album/track
  mapping, direct playback, range downloads, and permission/error handling.

## Live protocol checks

Status: unavailable in this environment. No Plex or Audiobookshelf credentials were provided.

The following remain required on explicitly selected disposable test servers:

- two Audiobookshelf sources and two Plex sources, including identical item IDs;
- Plex browser authorization, server discovery, library selection, album/track ordering, and
  direct playback;
- authenticated cover/media requests, byte-range resume, expired credentials, and permission
  errors for each provider;
- source-specific cleanup without global logout or provider-side deletion.

## Selected-device journey

Status: unavailable in this environment; no Android device or emulator was connected. Run only
with an explicitly selected disposable device and do not commit credentials, screenshots that
contain secrets, or audio.

The acceptance journey should verify combined offline search, server/library filter changes,
playback while browsing another server, process death and restore, queued downloads restarting per
account, one expired source leaving the others usable, and removal of one connection while a
verified offline book from that connection is playing.

## Known limitations

This record does not claim live Plex compatibility or Android-device acceptance. Tunnel/Tailscale
routing, screen-off/background behavior, Android 17 runtime behavior, real M4B chapter fixtures,
and large-library performance remain separate validation gates.

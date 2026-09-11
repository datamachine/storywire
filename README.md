# Omnitome

A native Android audiobook player. Phase 0A is a **local-file playback prototype** that proves
out the reusable playback core before any remote-source integration.

## Purpose

Omnitome is an audiobook-focused player — not a music player or a generic media browser. The
eventual product will support Audiobookshelf, Plex, Jellyfin, Emby, and local files. Today it
targets **Android only**, and **Audiobookshelf is the first remote source** to be added (Phase 0B).

## Phase 0A

The current phase validates the highest-risk, most reusable part of the product first:

- audiobook-first UI (cover-forward, restrained, progress-prominent)
- local playback via the Storage Access Framework
- multi-part books played as one continuous whole
- whole-book position and seeking across file boundaries
- background playback via a Media3 `MediaSessionService`
- persistent resume state
- playback speed, skip, sleep timer, chapters

Phase 0A is deliberately **not** a full library manager, and it is **not** an Audiobookshelf client yet.

## Requirements

| Component | Version |
|-----------|---------|
| Gradle daemon JDK | 25 (project sources target Java 17 bytecode) |
| Android SDK | `compileSdk = 37` (Android 17), `targetSdk = 37`, `minSdk = 24` |
| Gradle | 9.5.0 (wrapper included) |
| Android Gradle Plugin | 9.3.0 |
| Kotlin | 2.4.10 |
| Compose BOM | 2026.08.00 |
| Media3 | 1.11.0 |
| Room | 2.8.4 (KSP 2.3.11) |

Android Studio (any recent release) is sufficient; the Gradle wrapper and `local.properties`
(`sdk.dir=…`) drive the build.

## Build

```bash
# Debug APK → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# JVM unit tests (playback math/policy, catalog mapping/persistence, and ViewModels)
./gradlew testDebugUnitTest

# Android lint
./gradlew lintDebug

# Install to a connected device or emulator
./gradlew installDebug
```

The Android SDK location is resolved from `ANDROID_HOME`/`ANDROID_SDK_ROOT` or `local.properties`.

## Test Data

Add books through the in-app actions (**+ → Add Book / Add Book Folder**) using the system
document picker; the app persists read permission via the Storage Access Framework. To stage files
on a device/emulator first:

```bash
adb push book.m4b /sdcard/Download/
adb push book-folder /sdcard/Download/book-folder/
```

Representative shapes to validate against:

- **A** — one large `.m4b` with embedded chapters
- **B** — one large `.mp3`
- **C** — a folder of numbered files (`01.mp3`, `02.mp3`, …)
- **D** — an imperfect real-world book with incomplete metadata

Do **not** commit copyrighted audiobook files to this repository.

## End-to-end testing

A repeatable adb-driven harness exercises the full user journey on a booted AVD, from a clean
install through import, playback, seeking, speed, and resume. It intentionally requires both an
exact device serial and explicit consent before clearing app data:

```bash
# Boot the AVD (or launch it from Android Studio Device Manager)
~/Android/Sdk/emulator/emulator -avd omnitome_test

# Run the harness (generates test audio with ffmpeg, drives the UI, screenshots + pass/fail)
python3 tools/e2e/run_e2e.py --serial emulator-5554 --reset-app-data
```

Coverage: empty-library state → SAF folder import (multi-part book) → book details (whole-book
duration, parts) → play → position advance + part transition → cross-boundary seek (±30 s) →
playback speed → mini-player → resume across restart. Each run writes to a new timestamped directory
under `tools/e2e/screenshots/foundation/`, preserving the historical screenshots at the parent
level. Use `--screenshot-dir` to choose another new output directory. Requires `ffmpeg` and a built,
installed APK. `adb` may be on `PATH`, under `ANDROID_HOME`/`ANDROID_SDK_ROOT`, or supplied with
`--adb`. Pass `--skip-generate` if `FoundationBook` is already staged at `/sdcard/Download/`.

The harness drives text and content-description semantics from `uiautomator dump`, so it can cross
into the system document picker. Its parser/comparison unit tests run with:

```bash
python3 -m unittest discover -s tools/e2e -p 'test_*.py'
```

## Architecture

Four modules, with a strict separation of *where media comes from*, *what a book is*, and *how it
plays*:

```text
:core:model    domain models (Book, BookPart, Chapter, PlaybackProgress,
               PlaybackResource, BookMath) — no playback or storage logic
:data:local    SAF interaction, Room catalog, metadata + chapter extraction,
               part ordering, book assembly → LocalLibraryRepository
:playback      Media3 ExoPlayer + MediaSessionService, whole-book progress math
               application, speed/skip/sleep-timer policy, PlaybackController
:app           Compose UI, navigation, ViewModels, manual DI (AppContainer)
```

Data flow:

```text
local files (content:// URIs)
        ↓   metadata extraction + part ordering
  Book → BookPart → PlaybackResource.Local
        ↓
  MediaItems (Book → MediaItem list)
        ↓
  ExoPlayer inside MediaSessionService
        ↓
  MediaController (PlaybackController) → PlaybackState flow → Compose
```

**Source boundary.** The playback layer consumes the domain `PlaybackResource` (sealed: `Local` /
`Remote`), never filesystem paths. A Phase 0B Audiobookshelf book supplies `PlaybackResource.Remote`
URIs instead of `content://` URIs; whole-book playback, seeking, progress, MediaSession, and
lifecycle remain unchanged. Authenticated Audiobookshelf headers are already modeled on
`PlaybackResource.Remote` and
will be injected at the `MediaSource.Factory` level in the service — a localized change, not a
player redesign.

**Player ownership.** `PlaybackService` owns the `ExoPlayer` + `MediaSession`. Compose observes
`PlaybackController` (a `MediaController` wrapper exposing a whole-book `PlaybackState` flow) and
never touches ExoPlayer directly.

## Known Limitations

- **Device reliability matrix remains open.** The adb harness exists for repeatable emulator/device
  checks, but this foundation update has not yet re-run it against the redesigned UI. Screen-off,
  headset controls, background return, process death, permission loss, real M4B chapters, large
  text, small screens, dark mode, and Android 17 (API 37) runtime behavior remain validation gates.
- **M4B chapters.** Media3 exposes embedded QuickTime chapters through the
  `androidx.media3.extractor.metadata.Chapter` interface (not `ChapterFrame`, which is ID3-only).
  The default `MetadataRetriever` media source sets `Mp4Extractor.FLAG_OMIT_TRACK_SAMPLE_TABLE`,
  which disables chapter reading; `ChapterExtractor` supplies a custom `MediaSourceFactory`
  without that flag. If a specific file's chapter track is unsupported, the app falls back to
  parts (multi-file) or no chapters (single file). Not yet validated against a real M4B fixture.
- **Series/description metadata** are not populated in Phase 0A (no reliable local source).
- **Toolchain note.** AGP 9.3.0 bundles Kotlin 2.2.10, but the latest AndroidX libraries
  (Compose BOM 2026.08.00, core-ktx 1.19.0) carry Kotlin 2.4 metadata. The build therefore
  overrides the Kotlin compiler to 2.4.10 via a root `buildscript` classpath. KSP is pinned to
  2.3.11 (the newest available line — there is no KSP 2.4.x yet).
- **No automatic scanning, no metadata scraping, no online covers** — by design for Phase 0A.

## Next Phase

> **Phase 0B** will add Audiobookshelf as the first remote audiobook source, mapping Audiobookshelf
> library items into the existing `Book`/`BookPart` model and feeding authenticated remote resources
> (`PlaybackResource.Remote`) into the same playback engine.

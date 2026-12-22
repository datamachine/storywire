# Omnitome

A native Android audiobook player. The local playback foundation is complete, with Audiobookshelf
and Plex supported as remote sources.

## Purpose

Omnitome is an audiobook-focused player — not a music player or a generic media browser. The
eventual product may support Audiobookshelf, Plex, Jellyfin, Emby, and local files. It targets
**Android only** today and allows many Audiobookshelf and Plex servers, accounts, and libraries in
one configuration.

## Local playback foundation

The current phase validates the highest-risk, most reusable part of the product first:

- audiobook-first UI (cover-forward, restrained, progress-prominent)
- local playback via the Storage Access Framework
- multi-part books played as one continuous whole
- whole-book position and seeking across file boundaries
- background playback via a Media3 `MediaSessionService`
- persistent resume state
- playback speed, skip, sleep timer, chapters

Local files remain first-class: remote disconnects never delete local imports or call a server
deletion API.

## Remote sources

The Remote sources screen stores each server as an independent connection. A connection owns its
provider credentials, discovered libraries, artwork cache, playback resolver, and download
backend, so identical library or item IDs on different servers remain distinct. Enable any number
of libraries and browse/search their combined cached index, or filter to one server or library.
Authentication and reachability failures retain cached details and downloads for retry.

From an empty library, tap **Connect Plex**, sign in, and select a server. If the
browser stays open, close the tab to return to Omnitome. A new server with one
library named Audiobooks has that library selected automatically. Otherwise tap the
library names you want before choosing **Open library**.

Use the bottom tabs to move between **Home**, **Library**, **Listen Later**, **Downloads**
and **History**. Tap a book to open details, then play, download, queue or favorite it.
Listen Later and Favorites stay on the device. History groups activity by book and
opens its listening sessions. The mini-player keeps the current book available.

Home shows up to 12 covers per shelf. **Next in Series** recommends the next available
numbered book after a completed one within the same source library. **Recently Added**
and **Recently Released** use server dates. **See all** opens the full list. More From
Your Authors uses listening history. Rediscover rotates unplayed picks daily.

In **Library**, tap the view menu to browse titles, authors, series, genres, narrators,
collections, duration or release year. Search a directory or jump using **A–Z**.
Sort and filter preferences persist per view. Filter by playback status, download,
favorite or queue membership. Books without genre tags appear in **Uncategorized**.

Plex sync reads track lengths and album details in batches. Narrators use the
audiobook agent's Style tags. Collections include album tags and smart collections
based on a single album mood rule. Other smart rules are unsupported. Missing
narrator or collection metadata leaves a book accessible through Titles.

After upgrading, refresh an existing Plex library once to populate series metadata.
Omnitome reads numbered series from Plex sort titles and display titles such as
`Northern Lights, Book 10 - First Snow`. Dated issues such as `2023b - Night, March`
are grouped by publication. Books without a recognized series stay in Titles and
remain searchable by title and author. These groupings do not change the server.

Audiobookshelf supports library selection, paginated browsing, on-demand book details,
authenticated cover caching, direct-play session negotiation, local resume progress, background
playback, and complete-book offline downloads. Plex uses browser authorization and server
selection; its album/track hierarchy is mapped into audiobook books and ordered parts, with
multi-disc tracks retained in their source order. Both providers use the same source-agnostic
playback and offline-download pipeline.

Downloads default to unmetered networks, resume from durable checkpoints, verify each part before
publishing it, and play from app-private storage before attempting a remote session. Removing a
connection cancels only its jobs and sessions, deletes its credentials/configuration/index,
artwork, and incomplete transfers, and removes its remote-only catalog entries. Verified offline
books, their files, cover art, progress, and records remain on the device. No provider deletion or
global logout is performed. Reconnecting retains the connection identity; adding a removed server
creates a new identity and does not automatically merge old offline copies.

Listening progress is currently local to Omnitome; server progress synchronization, transcoding,
automatic discovery, and automatic downloads are not supported.

The connection form accepts any reachable endpoint that follows the configured URL policy:

- Cloudflare Tunnel: enter its HTTPS hostname, such as `https://abs.example.com`.
- Direct LAN access: enter an HTTPS LAN hostname/IP, or explicitly acknowledge the risk before
  using an `http://` address.
- Tailscale or another private overlay: enter the HTTPS or acknowledged HTTP address reachable
  from the Android device, such as a `*.ts.net` hostname.

The app does not configure Cloudflare, Tailscale, DNS, certificates, or firewall rules. The chosen
endpoint must already be reachable from the device. HTTPS uses the platform trust store; the app
does not install a trust-all certificate manager. Credentials are kept in Android Keystore-backed
storage, never placed in Room rows, media URLs, or MediaSession extras. Redirects and server-returned
media routes must remain on the configured scheme, origin, and optional path prefix.
Plex browser authorization may discover several servers; each selected server is saved as its own
connection.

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

Five modules, with a strict separation of *where media comes from*, *what a book is*, and *how it
plays*:

```text
:core:model    domain models (Book, BookPart, Chapter, PlaybackProgress,
               PlaybackResource, BookMath) — no playback or storage logic
:data:local    SAF interaction, Room catalog, metadata + chapter extraction,
               part ordering, book assembly, offline manifests/files → LocalLibraryRepository
:data:remote   provider URL/auth policy, Keystore credentials, Audiobookshelf + Plex mapping,
               authenticated covers, direct-play sessions and media resolution
:playback      Media3 ExoPlayer + MediaSessionService, whole-book progress math
               application, speed/skip/sleep-timer policy, PlaybackController
:app           Compose UI, navigation, ViewModels, manual DI (AppContainer)
```

Data flow:

```text
local files (content:// URIs) ──────┐
                                    ├─→ Book → BookPart
Audiobookshelf/Plex source references ─┘    ↓
                                  PlaybackResource.Local/Source
        ↓
  Offline manifest (optional) → local MediaItems
        ↓
  MediaItems (Book → MediaItem list)
        ↓
  ExoPlayer inside MediaSessionService
        ↓
  MediaController (PlaybackController) → PlaybackState flow → Compose
```

**Source boundary.** The playback layer consumes the domain `PlaybackResource` (sealed: `Local` /
`Source`), never filesystem paths or token-bearing URLs. Audiobookshelf and Plex source references
are resolved inside the service-owned resolver into request-scoped authenticated media data
sources; the domain model, whole-book seeking, progress, MediaSession, and lifecycle stay
source-agnostic.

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
- **No automatic scanning or metadata scraping.** Local imports are user-selected, and remote
  catalog metadata is indexed during sync. Playback details load when you select a title.
- **Offline downloads are intentionally conservative.** V1 downloads every source-backed part of
  a book, keeps files in no-backup app-private storage, requires a 256 MB free-space reserve, and
  does not evict, transcode, export, or synchronize download progress with Audiobookshelf.
- **Live multi-source protocol/device verification remains open.** The local acceptance suite and
  parser tests are recorded in [multi-source verification notes](docs/superpowers/plans/plex-multi-source-verification.md);
  live Plex/Audiobookshelf servers and a selected disposable device were unavailable in this
  environment.
- **Audiobookshelf 2.36.0 LAN protocol verified.** The opt-in Kotlin live test covers login,
  refresh, browsing, metadata, direct-play negotiation, authenticated byte ranges, session close,
  and logout. See [verification notes](docs/superpowers/plans/audiobookshelf-verification.md)
  for configuration and device results. Cloudflare Tunnel, Tailscale, and Android 17 remain
  separate validation targets.

## Validation

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain
python3 -m unittest discover -s tools/e2e -p 'test_*.py'
```

The Android migration/Keystore tests and remote end-to-end journey require an explicitly selected
disposable device. Do not treat a successful build as validation of a particular Tunnel, LAN, or
Tailscale route.

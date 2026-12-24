<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/feature-dark.png">
  <img src="docs/brand/feature-light.png" alt="Storywire — Stories connected in sound." width="760">
</picture>

# <picture><source media="(prefers-color-scheme: dark)" srcset="docs/brand/icon-dark.png"><img src="docs/brand/icon-light.png" width="36" height="36" align="absmiddle" alt=""></picture> Storywire

Storywire is a local-first Android audiobook player for local files, Plex, and
Audiobookshelf. Listen seamlessly across file boundaries, recover forgotten
places with instant Undo and audio previews, keep spoiler-safe story notes, and
download whole books for verified offline playback.

[storywire.app](https://storywire.app) · [Features](#features) · [Getting started](docs/listening.md) · [Documentation](docs/README.md) · [Architecture](docs/architecture.md) · [Testing](docs/testing.md) · [Contributing](CONTRIBUTING.md) · [Releases](docs/releases.md)

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/home-dark.webp">
    <img src="docs/screenshots/home-light.webp" width="32%" alt="Home with A Tale of Two Cities ready to resume and more books to rediscover">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/library-dark.webp">
    <img src="docs/screenshots/library-light.webp" width="32%" alt="Library with searchable cover grid, sorting and filters">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/player-dark.webp">
    <img src="docs/screenshots/player-light.webp" width="32%" alt="Playing The Night Shadows from A Tale of Two Cities with skip, bookmark and speed controls">
  </picture>
</p>

## Start listening

Storywire runs on Android 7.0 (API 24) or newer. No Storywire account is
required. Choose a source on **Home**, open a book, and tap **Play**—or tap
**+** on Home to add more sources later.

| Source | How to add books |
| --- | --- |
| **Local files** | Choose an audio file or folder in the Android document picker (MP3, M4A, M4B, AAC, OGG, OPUS, FLAC, WAV). Keep original files in place and number tracks in playback order. |
| **Plex** | Authorize in your browser, pick a server, and enable the music libraries that hold your audiobooks. Albums become books and tracks become parts. |
| **Audiobookshelf** | Enter your server URL, sign in, and choose the libraries you want to browse. |

Storywire direct-plays original audio from your servers and keeps progress,
bookmarks, and personal lists on your device. It does not transcode audio.
Optional opt-in Audiobookshelf progress sync sends and pulls listening
positions directly with your own server per connection; it is off by default,
asks before moving a conflicting position, and works offline without a
Storywire cloud service. See the [listening guide](docs/listening.md) for setup
and troubleshooting.

## Features

**Highlights**
- **Seamless offline handoff** — Download a book while streaming and playback switches to the verified local files at the exact position without interruption.
- **Never lose your place** — Instant in-player **Undo**, automatic context rewind, one-tap recovery to your previous position, and 12-second inline audio previews in Listening history.
- **Spoiler-safe story notebook** — Keep character, place, and plot notes that hide future entries after a rewind and pull in notes from earlier finished books in the same series.
- **Travel-ready offline verification** — SHA-256 integrity checks confirm every part, chapter list, and cover before you travel, with one-tap repair if a file is damaged.
- **Tailored listening profiles** — Per-book or global speech clarity, volume leveling, silence shortening, mono downmix, and gain control.
- **Private and portable** — Credentials stay encrypted in Android Keystore, never in playback URLs or backups; full ZIP backups and portable record exports keep your data yours.

Jump to: [Library & discovery](#library-and-discovery) · [Playback & audio](#playback-and-audio) · [Place recovery & notes](#place-recovery-bookmarks-and-notes) · [Bedtime & sleep timers](#bedtime-and-sleep-timers) · [Offline & queue](#offline-listening-and-queue) · [Devices, insights & backups](#devices-insights-and-backups)

### Library and discovery

- **Unified multi-source catalog.** Browse local files, Plex, and Audiobookshelf together, or filter to a single server or library. Multiple servers and accounts stay cleanly isolated.
- **Fast search and browsing.** Search across titles, authors, series, narrators, genres, tags, shelves, collections, and release years. Browse by 17 library views with **A–Z** jumps, remembered sort/filter choices, and direct author/series links from book details.
- **Smart discovery shelves.** Home surfaces **Continue Listening**, **Next in Series**, **Recently Added**, **Recently Released**, **More From Your Authors**, and a daily **Rediscover Your Library** shelf.
- **Personal organization.** Add custom shelves, tags, star ratings, and private reviews; hide or abandon books without losing their records; fix series names and decimal numbering (e.g. `2.5`) with missing-volume gap detection.
- **Smart shelves & edition groups.** Build multi-rule smart shelves (progress, duration, time left, narrator, offline status, recency, inactivity) and group alternate editions across servers to compare narrators and lengths while keeping separate progress.

### Playback and audio

- **Continuous multi-file playback.** Play and seek seamlessly across folders or multi-track albums. Reads embedded M4B/ID3 chapter markers during import and playback, falling back to parts when chapters aren't present. Browse other books without interrupting playback and return via the mini-player.
- **Fine-grained speed & finish times.** Adjust speed from **0.25× to 4× in 0.05× steps** per book (with 8 quick defaults from 0.75×–2× in Settings). Synchronized chapter and whole-book timers reflect playback speed, with optional live **finish-time estimates**.
- **Custom skips & context rewind.** Set skip-back and skip-forward intervals independently (10, 15, 30, or 60s) globally or per book. Optional context rewind replays 10–60 seconds after longer breaks or audio-focus interruptions.
- **Listening profiles.** Choose a device default or per-book override and customize speech clarity, volume leveling, mono downmix, long-silence shortening, and gain (−12 to +6 dB).

| Preset | What it does |
| --- | --- |
| **Original** | Bit-exact audio with no processing. |
| **Bedtime** | Reduces gain and evens out loud and quiet passages. |
| **Driving** | Boosts speech clarity and evens out volume. |
| **Study** | Boosts speech clarity and shortens long stretches of near-silence. |
| **One earbud** | Mixes stereo channels to mono for both ears. |

### Place recovery, bookmarks and notes

- **In-player Undo.** A transient **Undo** bar appears after scrubs, skips, chapter jumps, context rewinds, sleep recoveries, or external headset seeks.
- **Listening history with inline preview.** **Saved positions** offers a one-tap **Previous position** card plus earlier stops with inline **12-second audio previews** (without altering your place) and **Go** (opens paused). **Sessions** inspects full timelines with grouped pause/resume and auto-saved runs.
- **Bookmarks.** Capture a position in one tap from the player, widget, or Android Auto; add titles and notes, edit anytime, or undo accidental deletions.
- **Story notebook.** Anchor notes to the exact timestamp you opened the notebook. Future notes stay hidden after a rewind until you choose to reveal them, and notes from earlier finished volumes in the same series and library appear automatically.
- **Saved records.** Bookmarks and listening history survive book removal or server disconnection and can be inspected, exported, or explicitly relinked by mapping parts.

### Bedtime and sleep timers

- **Scheduled bedtime mode.** Configure local hours (including overnight) for an extra-dim player screen, slower bedtime speed, and lower player-only volume without changing Android system volume—globally or per book.
- **Timed or chapter-end stops.** Stop after 5, 10, 15, 30, or 60 minutes, or at the end of the current chapter/part or the next two boundaries, with a 30-second gentle volume fade.
- **Shake & headset extensions.** Shake to restart or add 5, 10, or 15 minutes with configurable sensitivity, vibration, per-book shake overrides, and optional 30-second post-expiry shake-to-resume (only for timer-caused pauses). Optionally extend by 5 minutes using a headset Next button.
- **After your timer.** Jump back to timer start, timer end, or 5/10 minutes before the timer ended, alongside elapsed listening time—preserved across app restarts.

### Offline listening and queue

- **Resumable whole-book downloads.** Downloads wait for unmetered Wi-Fi by default, resume cleanly across interruptions, verify every part with SHA-256, and take priority over streaming automatically.
- **Mid-stream download handoff.** If a download finishes while you are streaming that book, playback transitions to the verified local files without restarting or dropping audio.
- **Travel readiness check.** Verify every offline copy in one tap to see total verified listening time, storage used, chapter availability, offline covers, and missing or damaged parts, with one-tap **Repair**.
- **Listen Later queue & automation.** Keep a reorderable queue and favorites list, with optional autoplay (automatically suppressed by sleep timers), **Download ahead** (up to 10 queued books), **Next in series at 80%**, a configurable offline storage budget, and optional 7-day cleanup of finished auto-downloads (with **Keep offline copy** pinning).

### Devices, insights and backups

- **Android Auto.** Browse Continue Listening, Downloads, Listen Later, Favorites, Recently Added, Authors, and Series, and save bookmarks on supported head units.
- **Headsets, Bluetooth & home widget.** Map headset next/previous to time skips or parts; optionally auto-resume on Android 13+ when the same Bluetooth output reconnects within 5 minutes; control playback, bookmarks, and a configurable sleep timer from a resizable home screen widget.
- **Listening insights.** Track listening time vs. audio covered (at playback speed), daily minute goals, top authors and narrators, and unique vs. repeat completions across today, this week, this month, and this year.
- **Appearance.** Light, Dark, or Android System theme.
- **Backups & portable records.** Create manual or scheduled weekly ZIP backups (progress, lists, organization, notes, bookmarks, history, goals, profiles, and settings—never audio files or credentials) with conflict preview and opt-in position/settings replacement, or export/import records-only JSON archives.

See the [listening guide](docs/listening.md) for setup details and step-by-step workflows.

## Build from source

Storywire builds with JDK 25 and Android SDK platform 37 (`platforms;android-37.0`).
Set `ANDROID_HOME` or add `sdk.dir` to an untracked `local.properties`, then
use the checked-in Gradle wrapper:

```sh
./gradlew assembleDebug
./gradlew installDebug
```

The second command requires a connected device or emulator. The debug APK is
written to `app/build/outputs/apk/debug/app-debug.apk`. The repository builds
one app with no billing libraries.

## Test a build

- **Quick smoke test:** Follow the [15-minute check](docs/testing.md#quick-check).
- **Automated checks & emulator E2E:** See the [testing guide](docs/testing.md).
- **Plex & Android Auto:** See the [Plex listening checks](docs/plex-listening-checks.md).
- **Release preparation:** Follow the [release checklist](docs/releases.md).

## Project and license

See [Contributing](CONTRIBUTING.md) for the local workflow and review
expectations, and [Architecture](docs/architecture.md) for module boundaries
and design invariants.

Storywire is licensed under the [Apache License, Version 2.0](LICENSE).
Third-party dependencies retain their own licenses. See
[Security reporting](SECURITY.md) before sharing a security issue or diagnostic
output.

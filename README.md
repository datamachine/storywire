<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/feature-dark.png">
  <img src="docs/brand/feature-light.png" alt="Storywire — Stories connected in sound." width="760">
</picture>

# <picture><source media="(prefers-color-scheme: dark)" srcset="docs/brand/icon-dark.png"><img src="docs/brand/icon-light.png" width="36" height="36" align="absmiddle" alt=""></picture> Storywire

Storywire is an Android audiobook player for local files, Plex and Audiobookshelf.
Listen across file boundaries, save your place and download whole books for offline playback.

[storywire.app](https://storywire.app) · [Features](#features) · [Getting started](docs/listening.md) · [Documentation](docs/README.md) · [Contributing](CONTRIBUTING.md) · [Architecture](docs/architecture.md) · [Testing and evaluation](docs/testing.md) · [Releases](docs/releases.md)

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

Storywire runs on Android 7.0 (API 24) or newer. Choose a source on **Home**,
open a book and tap **Play**. Use **+** on Home to add more sources.

| Source | How to add books |
| --- | --- |
| Local files | Choose an audio file or folder in the Android document picker. Keep the originals in place and number tracks in playback order. No account is required. |
| Plex | Authorize in your browser, select a server and enable the music libraries that hold your audiobooks. Each album becomes a book and its tracks become parts. |
| Audiobookshelf | Enter your server URL, sign in and select the libraries you want to browse. |

Storywire streams directly from your servers and keeps progress and personal
lists on your device. It doesn't transcode audio or sync progress back to servers.
See the [listening guide](docs/listening.md) for setup and troubleshooting.

## Features

Storywire brings local audiobooks, Plex and Audiobookshelf together in one Android player. Organize books across sources, prepare your listening queue for offline travel, recover forgotten positions and keep story notes without revealing what happens next. No Storywire account is required, and your listening records stay on your device.

- [Find books](#find-books) · [Organize](#organize-your-library) · [Playback](#playback-and-sound) · [Bookmarks](#bookmarks-story-notes-and-history) · [Bedtime](#bedtime-and-sleep-timers)
- [Queue](#listen-later-and-automatic-downloads) · [Offline](#offline-listening) · [Devices and appearance](#devices-and-appearance) · [Insights](#listening-insights) · [Backups](#backups-and-saved-records)

### Find books

- **Browse across sources.** Combine local books and enabled libraries, or narrow to one source or library.
- **Manage sources.** Rename, reconnect or remove sources in **Settings → Manage remote sources**. Removing one clears credentials, index and partial transfers but keeps verified downloads, progress and server files; re-adding starts a new connection.
- **Search and browse.** Search Home by title, author or series; in Library, browse by author, series, genre, narrator, collection, duration or release year; search or jump with **A–Z**.
- **Sort and filter.** Sort by name, author, length, release date or last played; filter by listening status, downloads, favorites or queue membership. Library remembers your choices.
- **Pick up a series.** **Continue Listening** shows books in progress. After a numbered volume, **Next in Series** finds the next installment in that library; starting a later volume suppresses it.
- **Discover something else.** Browse **Recently Added** separately from **Recently Released**, revisit authors in **More From Your Authors**, or try **Rediscover Your Library**, a daily pick of unplayed non-queued books.

### Organize your library

- **Personal shelves and tags.** Open **Organize** to add shelves, tags, ratings or reviews. Hide or abandon books to remove them from lists and recommendations; dedicated views restore them.
- **Smart shelves.** Combine rules for progress, duration, time left, narrator, downloads, recency and inactivity; all must match.
- **Series corrections.** Edit series names and numbers, including fractions like 2.5. Summaries show completion, known time left and numbering gaps.
- **Edition groups.** Group copies across sources and compare narrators, durations and progress in **Library → Editions**. Each copy keeps its own positions, bookmarks and notes.

### Playback and sound

- **Multi-file playback.** Listen and seek across files; jump to embedded chapters or navigate by part. Browse another book without interrupting playback; return via the mini-player.
- **Speed and time estimates.** Use eight speeds from 0.75× to 2× as a device default or per book. Time and finish estimates follow the selected speed.
- **Skip and resume.** Set skip-back and skip-forward intervals (10, 15, 30 or 60 seconds) globally or per book. Context rewind replays more audio after longer breaks or interruptions.
- **Listening profiles.** Choose a device default or per-book override; adjust gain from −12 to +6 dB and tune each preset. Presets are manual, separate from the bedtime schedule.

| Preset | What it does |
| --- | --- |
| Original | Leaves audio unchanged. |
| Bedtime | Reduces gain and evens loud and quiet passages. |
| Driving | Emphasizes speech and evens volume. |
| Study | Emphasizes speech and shortens near-silence. |
| One earbud | Mixes both channels into both ears. |

### Bookmarks, story notes and history

- **Bookmarks.** Save a position in one tap with a title and note; jump back later, edit or undo deletions.
- **Story notebook.** Record characters, places and topics where you opened the notebook. Jump to entries or see notes from earlier volumes in the same series and library; after a rewind, later notes stay hidden until revealed.
- **Recover a lost place.** Go back to the position before your last position change, or browse saved positions and sessions. Preview up to 12 seconds before moving playback.

### Bedtime and sleep timers

- **Scheduled bedtime settings.** Set hours, brightness, speed and volume, with per-book overrides. The schedule can span midnight and leaves phone volume alone; it does not pause playback—start a sleep timer separately.
- **Timed or chapter stops.** Timed stops (5, 10, 15, 30 or 60 minutes) or chapter ends (current or one of the next two). Part boundaries work without chapters; audio fades over 30 seconds.
- **Gestures and headset controls.** Shake to restart or add 5, 10 or 15 minutes; adjust sensitivity and vibration, or add five minutes with a supported headset's Next button. If the timer paused playback, a shake within 30 seconds can resume and extend it; manual pauses stay paused.
- **Find my place.** Return to the timer's start or end, or rewind five or ten minutes when part lengths are known. They survive restarts; the choices open as **After your timer**.

### Listen Later and automatic downloads

- **Queue and favorites.** Reorder the queue and keep favorites; autoplay advances to the next unfinished book unless a sleep timer is active.
- **Download ahead.** Prepare up to ten queued entries or request the next unstarted series volume at 80%. Automatic transfers need an unmetered connection and a configurable limit (default 2,048 MiB) counting all downloads.
- **Automatic cleanup.** Optionally remove completed automatic downloads seven days after activation, download and last listen. **Keep offline copy** protects a book; manual downloads and imports stay.

### Offline listening

- **Whole-book downloads.** Track transfers, resume interrupted downloads and see completed and temporary storage use. Transfers wait for unmetered connections by default.
- **Switch from streaming.** Verified downloads take priority; if one finishes during streaming, playback switches to local audio at the current position without interruption. A cached cover alone isn't offline audio.
- **Check travel readiness.** Review check results, playable time at normal speed, storage, missing or damaged parts, chapters and covers. **Repair** refetches a damaged book while connected.

### Devices and appearance

- **Android Auto.** Browse Continue Listening, Downloads, Listen Later, Favorites, Recently Added, Authors and Series; save bookmarks where supported. Playback and downloads stay on the phone.
- **Headsets and Bluetooth.** Headset Next and Previous can skip by time or change parts. On Android 13+, opt into automatic resume when the same identifiable Bluetooth output reconnects within five minutes for the same book.
- **Home screen widget.** Play, pause, skip, bookmark or toggle a configurable sleep timer (default 15 minutes). Resize vertically for artwork, progress and remaining time at the selected speed.
- **Appearance.** Choose a light or dark theme, or follow the Android system setting.

### Listening insights

- **Listening time and goals.** Set a daily goal in minutes and compare listening time with audio covered (duration played at selected speed) for today, week, month or year. Replays count again; seek jumps don't.
- **Listening history.** See top authors and narrators, completion dates, and unique versus repeat finishes.

### Backups and saved records

- **Manual and weekly backups.** Save a ZIP or schedule weekly backups to a private device folder. Backups include positions, lists, organization, notes, bookmarks, history, goals and preferences, excluding audio, credentials, connections and active timers. See the [listening guide](docs/listening.md#protect-listening-records) for the full inventory.
- **Move to another phone.** Reconnect servers, reimport files, review matches and conflicts, then restore. Existing positions and preferences stay unless replaced; lists and notes merge; queue automation stays local.
- **Portable records.** Export or import bookmarks and listening history as records-only JSON without replacing progress or preferences. In **Saved records**, review unmatched records or relink them by mapping parts without changing progress.

## Test a build

Start with the [15-minute check](docs/testing.md#quick-check) or follow the
[automated testing guide](docs/testing.md). For a release, use the
[hands-on test plan](docs/evaluation.md) and a private copy of the
[results sheet](docs/evaluation.csv).

## Build from source

Use JDK 25 and Android SDK platform 37. Set `ANDROID_HOME` or put `sdk.dir` in
an untracked `local.properties`. Use the checked-in Gradle wrapper.

```sh
./gradlew assembleDebug
./gradlew installDebug
```

The second command needs a connected device or emulator. The debug APK is at
`app/build/outputs/apk/debug/app-debug.apk`. See [testing](docs/testing.md)
for the full emulator workflow and [release preparation](docs/releases.md) for
signing and distribution. The repository currently builds one app without billing.

## Project and license

See [Contributing](CONTRIBUTING.md) for the local workflow and review expectations.

Storywire is licensed under the [Apache License, Version 2.0](LICENSE).
Third-party dependencies retain their own licenses. See [security reporting](SECURITY.md)
before sharing a security issue or diagnostic output.

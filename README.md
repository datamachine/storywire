<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/feature-dark.png">
  <img src="docs/brand/feature-light.png" alt="Storywire — Stories connected in sound." width="760">
</picture>

# <picture><source media="(prefers-color-scheme: dark)" srcset="docs/brand/icon-dark.png"><img src="docs/brand/icon-light.png" width="36" height="36" align="absmiddle" alt=""></picture> Storywire

Storywire is an Android audiobook player for local files, Plex and Audiobookshelf.
Listen across file boundaries, save your place and download whole books for offline playback.

[storywire.app](https://storywire.app) · [Features](#features) · [Getting started](docs/listening.md) · [Contributing](CONTRIBUTING.md) · [Architecture](docs/architecture.md) · [Testing and evaluation](docs/testing.md) · [Releases](docs/releases.md)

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

[Find books](#find-books) · [Organize](#organize-your-library) · [Playback](#playback-and-sound) · [Bookmarks and notes](#bookmarks-story-notes-and-history) · [Bedtime](#bedtime-and-sleep-timers) · [Queue](#listen-later-and-automatic-downloads) · [Offline](#offline-listening) · [Devices](#android-auto-headsets-and-widget) · [Insights](#listening-insights) · [Backups](#backups-and-saved-records)

### Find books

- **Browse across sources.** See local books and enabled libraries together, or narrow the view to one server or library. Source labels distinguish similar titles. Rename, reconnect or remove servers in Settings.
- **Search and browse.** Search Home by title, author or series. In Library, browse covers or explore directories by author, series, genre, narrator, collection, duration or release year. Search within a directory or jump to a letter with **A–Z**.
- **Sort and filter.** Sort titles by name, author, length, release date or last played. Filter by listening status, downloads, favorites or queue membership. Library remembers your view, sort and filters.
- **Pick up a series.** Home offers **Continue Listening** for books in progress. After you finish a numbered volume, **Next in Series** looks for the next available installment in the same source library.
- **Discover something else.** Browse recent additions separately from new releases, revisit authors you've listened to or try **Rediscover Your Library**, a daily selection of unplayed books outside your queue.

### Organize your library

- **Personal shelves and tags.** Open **Organize** on a book to assign multiple shelves and tags, rate it or write a private review. Hide books or mark them abandoned to remove them from regular lists and recommendations. Both have dedicated views where you can bring them back.
- **Smart shelves.** Combine rules for progress, duration, time left, narrator, download status, recent additions and inactivity. For example, make a shelf of downloaded books with under two hours left.
- **Series corrections.** Edit series names and numbers, including fractional entries such as 2.5. Series summaries show completion, known listening time left and possible gaps in the numbering.
- **Alternate editions.** Group copies across servers and compare narrators, durations, sources and progress in **Library → Editions**. Each edition keeps its own position, bookmarks and notes.

### Playback and sound

- **Multi-file playback.** Listen and seek across file boundaries. Jump to embedded chapters when available or navigate by part. Browse another book's details without interrupting playback and use the mini-player to return.
- **Speed and time estimates.** Choose from eight speeds between 0.75× and 2×. Set a device default or override it for one book. Remaining time and estimated finish time reflect the selected speed.
- **Skip and resume.** Set separate skip-back and skip-forward intervals globally or per book. Enable context rewind to hear a little of the previous passage after a break or an eligible interruption.
- **Listening profiles.** Choose a device default or customize individual books. Adjust gain from −12 to +6 dB and fine-tune the effects in each preset.

| Preset | What it does |
| --- | --- |
| Original | Leaves the audio unchanged. |
| Bedtime | Reduces gain and evens out loud and quiet passages. |
| Driving | Emphasizes speech and evens out volume. |
| Study | Emphasizes speech and shortens long stretches of near-silence. |
| One earbud | Mixes both channels so you hear the full recording in either ear. |

### Bookmarks, story notes and history

- **Bookmarks.** Save a position in one tap, add a title and note, and jump back later. You can edit the text or undo an accidental deletion.
- **Story notebook.** Record characters, places and topics at the position where you opened the notebook. Jump back to an entry or consult notes from earlier completed volumes in the same series and library. After a rewind, later notes stay hidden until you choose to reveal them.
- **Recover a lost place.** Return to the position before your last jump or browse listening sessions and saved positions by day. Pause and preview up to 12 seconds of audio before deciding whether to move your saved position.

### Bedtime and sleep timers

- **Scheduled bedtime settings.** Set hours, player brightness, speed and playback volume, with overrides for individual books. The schedule can span midnight and leaves the phone's volume alone.
- **Timed or chapter stops.** Set a timer for 5, 10, 15, 30 or 60 minutes, or stop at the end of the current chapter or either of the next two. Known part boundaries work when chapters are missing. Audio fades over the final 30 seconds.
- **Sleep timer gestures and headset controls.** Shake to restart the countdown or add 5, 10 or 15 minutes. Adjust sensitivity and vibration feedback, or use a supported headset's Next button to add five minutes. Optionally shake within 30 seconds of expiry to resume and extend.
- **Find my place.** After falling asleep, return to the timer's start or end, or rewind five or ten minutes from the end when part lengths are known. These positions survive an app restart.

### Listen Later and automatic downloads

- **Queue and favorites.** Reorder your listening queue and keep favorites separately. Optional autoplay advances to the next unfinished book unless a sleep timer is active.
- **Download ahead.** Prepare up to ten upcoming queue entries or request the next unstarted volume when you reach 80% of a series book. Automatic transfers use an unmetered connection and respect a configurable storage limit.
- **Automatic cleanup.** Optionally remove finished automatic downloads from connected sources after a seven-day grace period. Protect individual books with **Keep offline copy**. Cleanup leaves manual downloads and local imports alone.

### Offline listening

- **Whole-book downloads.** Track transfers, resume interrupted downloads and see how much space completed audio and temporary files use. Downloads wait for an unmetered connection by default.
- **Switch from streaming.** Verified downloads take priority. If a download finishes while you're streaming that book, playback switches to local audio at your current position. You can browse the saved catalog offline, but a cached cover alone doesn't mean the audio is available.
- **Check travel readiness.** Verify downloads before leaving, review total playable hours and storage, and inspect missing or damaged parts, chapter lists and cover availability. Use **Repair** while connected to fetch a damaged book again.
- **Remove a server.** Storywire keeps verified downloads and their progress while removing the connection's credentials, index and incomplete transfers. Original server files stay intact.

### Android Auto, headsets and widget

- **Android Auto.** Browse Continue Listening, Downloads, Listen Later, Favorites, Recently Added, Authors and Series. Save bookmarks on hosts that show custom actions.
- **Headsets and Bluetooth.** Assign Next and Previous to time skips or part changes. On Android 13 or newer, opt into automatic resume when the same identifiable Bluetooth output reconnects within five minutes and the same book is still ready.
- **Home screen widget.** Play, pause, skip, bookmark or toggle a configurable sleep timer. Resize the widget vertically to show artwork, progress and remaining listening time.
- **Appearance.** Choose a light or dark theme, or follow the Android system setting.

### Listening insights

- **Listening time and goals.** Set a daily goal in minutes. Compare estimated time spent listening with the amount of audio covered today, this week, this month or this year. Replayed passages count again and seek jumps are excluded.
- **Reading history.** See top authors and narrators, review completion dates and distinguish unique books finished from repeat finishes.

### Backups and saved records

- **Manual and weekly backups.** Save a ZIP on demand or schedule weekly backups to a private device folder. Backups include positions, lists, personal organization, notes, bookmarks, history, goals and listening preferences. Audio, credentials, connections and active timers are excluded.
- **Move to another phone.** Reconnect servers and reimport files, then review matches and conflicts before restoring. Choose whether to replace existing positions or preferences. See the [restore guide](docs/listening.md#protect-listening-records) for matching rules.
- **Portable records.** Export or import just bookmarks and listening history as JSON. In **Saved records**, review unmatched records or relink them to a catalog book by mapping its parts without changing playback progress.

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

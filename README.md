<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/feature-dark.png">
  <img src="docs/brand/feature-light.png" alt="Storywire — Stories connected in sound." width="760">
</picture>

# <picture><source media="(prefers-color-scheme: dark)" srcset="docs/brand/icon-dark.png"><img src="docs/brand/icon-light.png" width="36" height="36" align="absmiddle" alt=""></picture> Storywire

Storywire is an Android audiobook player for local files, Plex and Audiobookshelf.
Listen across file boundaries, save your place and download whole books for offline playback.

[storywire.app](https://storywire.app) · [Getting started](docs/listening.md) · [Contributing](CONTRIBUTING.md) · [Architecture](docs/architecture.md) · [Testing and evaluation](docs/testing.md) · [Releases](docs/releases.md)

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

Use Android 7.0 (API 24) or newer. On Home, connect Plex, sign in to
Audiobookshelf or select an audio file or folder with the Android document picker.
A local book needs no server account.

- **Home** offers Continue Listening, Next in Series and recent additions and releases.
- **Library** combines enabled libraries and local books. Browse by title, author, series, genre, narrator, collection, duration or release year.
- **Listen Later** holds your queue and favorites. Queue settings offer autoplay and automatic downloads.
- **Downloads** shows transfers and books available offline.
- **History** shows activity by book, earlier positions and listening insights.

Tap a title and choose **Organize** for personal shelves, tags, ratings and series corrections. Create smart shelves in **Library**. Opening a book leaves the current one playing until
you choose Play. Progress and saved lists are local to the device. Use **Settings → Backup and
restore** to transfer them. Server progress sync and transcoding are unsupported.

Open **Now Playing options** to customize the listening profile or save
position-linked story notes. Group alternate editions in **Organize** to
compare them in Library.

Browse books through Android Auto or add the resizable Storywire home screen
widget. Verified downloads always take priority. Finishing a download while
streaming switches the active book to its local files.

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

Storywire has used AI assistance, including OpenAI Codex, for design, implementation,
tests and documentation. [How we work](CONTRIBUTING.md) describes the review
expectations. A checkout, the Android toolchain and ordinary Git workflows are
sufficient to contribute.

Storywire is licensed under the [Apache License, Version 2.0](LICENSE).
Third-party dependencies retain their own licenses. See [security reporting](SECURITY.md)
before sharing a security issue or diagnostic output.

# Working on Storywire

Storywire is a native Android audiobook player for local files, Plex and
Audiobookshelf. Progress and personal records live on the device. A listener
can browse one book while another plays and keep listening after a server
goes offline.

## Find the owner of a change

Start with the [listening guide](docs/listening.md) for expected behavior and
the [architecture guide](docs/architecture.md) for the path from a library
entry to playback. Check nearby tests before changing a shared contract.

| Area | Start here |
| --- | --- |
| UI and navigation | `app/` — `StorywireApp`, the feature screen and its view model. Resources live in `app/src/main/res/`. |
| Library and Home | `app/` — `ListeningCatalog` combines sources, `LibraryBrowse.kt` filters and sorts, and `HomeRecommendations.kt` selects shelves. |
| Shared contracts | `core/model/` — book, part, chapter, position, record and source identity types. |
| Local data | `data/local/` — Android file access, metadata, Room, preferences, record archives and offline storage. |
| Remote sources | `data/remote/` — provider clients, credentials and media transport. `app/` owns connection lifecycle and library refresh. |
| Downloads | `app/` — `DownloadCoordinator` schedules work. Trace storage through `OfflineDownloadRepository` and network reads through the provider transport. |
| Playback | `AppContainer.playBook` in `app/` coordinates starts. In `playback/`, `PlaybackService` owns ExoPlayer and the Media3 session. Compose observes `PlaybackController`. |
| Device testing | `tools/e2e/` — Python harness and helper tests. Android instrumentation tests live in module `src/androidTest/` trees. |

## Preserve behavior across boundaries

Use the cases relevant to the change as regression tests.

- **Browsing and switching books.** Opening details must leave the active
  book playing. If a switch fails, preserve the previous position. Record a
  start only after the player accepts the book.
- **Seeking and resume.** Keep whole-book time consistent with the part
  index and offset. Test both directions across a file boundary, then check
  the saved position after reopening. Include a book without embedded chapters.
- **Remote identity.** Scope items by connection, user, library and item ID.
  Test identical item IDs on different servers. Keep credentials out of
  persisted book metadata, playback URLs and diagnostics.
- **Refresh and removal.** Keep the last complete index if a refresh fails.
  Recheck the connection before publishing asynchronous results. Remove a
  source during an in-flight request and verify that late results cannot
  restore it. Preserve local imports, verified downloads, their progress
  and other connections.
- **Offline playback.** Prefer verified audio. A cached catalog entry or
  partial transfer is insufficient. When a download finishes during playback,
  verify the download generation, ordered parts and current session owner
  before switching. Test a book change during verification.
- **Stored data.** For a Room version change, add a migration, commit the
  exported schema in [data/local/schemas](data/local/schemas) and test an
  upgrade with existing data. Keep previous schemas. For archive changes,
  test older exports and unmatched records.

## Implement and document

- Follow [.editorconfig](.editorconfig) and surrounding Kotlin. Use four spaces,
  PascalCase types, lowerCamelCase functions and properties, named arguments
  for ambiguous values and trailing commas in multiline calls.
- Match package paths under `src/main/kotlin/app/storywire/`. Keep state
  transitions with their owner, move data transformations out of Compose
  rendering and propagate coroutine cancellation.
- Mirror production packages under `src/test/kotlin/` for JVM tests. Use
  JUnit 4, name classes and files `<Subject>Test` and describe observable
  behavior in test names. Reproduce bugs with a failing test when practical.
- Document shipped behavior in the relevant guide. Keep design drafts,
  prompts, transcripts, generated reports and private test data out of commits.

## Verify the change

Run the Gradle wrapper from the repository root with JDK 25 and Android SDK
platform 37 (CI installs `platforms;android-37.0`). Set `ANDROID_HOME` or
configure `sdk.dir` in `local.properties`. Use `gradlew.bat` on Windows.

Start with the smallest check that exercises the change. For example, run
one test class, then the affected module's JVM suite.

```sh
./gradlew :playback:testDebugUnitTest --tests '*NarrationMixerTest'
./gradlew :playback:testDebugUnitTest
```

The [CI workflow](.github/workflows/android.yml) runs these checks in order.
The distribution check reads the release artifacts from the Gradle step.

```sh
python3 -m unittest discover -s tools/e2e -p 'test_*.py'
./gradlew --no-daemon assembleDebug testDebugUnitTest lintDebug :app:assembleRelease :app:bundleRelease
python3 tools/check_distribution.py
python3 tools/check_release_serializers.py
```

For documentation changes, check links, verify commands against their source
and run `git diff --check`. For UI, storage, authentication or playback changes,
include relevant [device checks](docs/testing.md#quick-check). Use
`./gradlew installDebug` to install on a connected test device.

**The [full emulator workflow](docs/testing.md#full-emulator-workflow) clears
Storywire data on the selected target.** Confirm the serial with
`adb devices -l` and use a disposable installation with test accounts and
media. The Python helper tests above run separately from the device workflow.
See [instrumentation setup](docs/testing.md#android-instrumentation) for fixture
requirements. Some app tests return early without a fixture.

## Hand off the change

Review the diff and keep unrelated edits out of the commit. Use a lowercase
prefix and imperative subject, such as `fix: preserve position after a failed switch`,
`feat:` for features or `docs:` for documentation.

Follow [Contributing](CONTRIBUTING.md) for pull requests. Describe the
user-visible result, link relevant issues and list checks run and untested
paths. Include sanitized screenshots for UI changes and the device, Android
version and source type for playback fixes.

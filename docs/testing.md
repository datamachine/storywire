# Storywire testing guide

Use the [quick check](#quick-check) for a 15-minute smoke test on a phone, the
automated commands below for source builds, and the
[physical device & release checks](#physical-device-and-release-checks) before
shipping a release. See the [listening guide](listening.md) for feature
behavior and the [release checklist](releases.md) for packaging and signing.

## Choose a run

| Goal | Run |
| --- | --- |
| Try a build in about 15 minutes | [Quick check](#quick-check) with two local books |
| Verify a code change | [Build and automated checks](#build-and-automated-checks), affected module tests, and a targeted manual check |
| Exercise storage, Media3 and UI end-to-end | [Android instrumentation](#android-instrumentation) and the [full emulator workflow](#full-emulator-workflow) |
| Qualify a release | Automated checks, [physical device & release checks](#physical-device-and-release-checks), and [Plex listening checks](plex-listening-checks.md) |

**Protect your library.** Use a disposable installation, test accounts and media
you may copy. Keep real listening data, credentials and production downloads
out of the test environment. A ZIP backup excludes audio; keep original files
and an untouched copy of any backup separately. Run fresh-restore and in-place
upgrade tests on separate disposable installations.

## Quick check

Use a book with at least three numbered tracks and another with a different
title. Disable context rewind, queue automation and audio effects. Start at 1×.

1. Import the folder on Home. Confirm title, duration, track order and the first audible words.
2. Play across the first boundary. Skip back and forward across it. Check the track label and whole-book time against what you hear.
3. Save a bookmark. Change to 1.5×, lock the screen and pause from the media controls. Note title, part, position and speed.
4. Close and reopen the app. Resume in the same part within five seconds of the paused position. Revisit the bookmark and check the phrase.
5. Inspect the second book while the first plays. Switch deliberately, then return. Verify separate positions, speeds and bookmarks.
6. On a book with more than six minutes left, start a five-minute timer. Check the fade, pause and **Find my place** (**After your timer**). Tap **Close** once before reopening it to select a recovery point.
7. If testing a server, verify a downloaded book, turn off all networking, reopen the app and play another part. A cached cover alone proves nothing about audio availability.

Stop and preserve evidence for wrong-book playback, data loss, unexpected
audio after a stop, or a failed offline start.

## Record the environment

Run shell examples from the repository root in Bash. Use JDK 25, the Gradle
wrapper, Android SDK platform 37 and platform-tools. Set `ANDROID_HOME` or
configure `sdk.dir` in `local.properties`. Put `adb` on PATH. CI installs
`platforms;android-37.0`. See the [workflow](../.github/workflows/android.yml).

```sh
java -version
./gradlew --version
git rev-parse HEAD
git status --short
adb devices -l
```

Use the actual serial below. Check that the device is unlocked, authorized and
listed as `device`. Record the device model and OS, then use a short alias in
shared evidence. The serial can identify the device.

```sh
serial=emulator-5554
adb -s "$serial" shell getprop ro.product.model
adb -s "$serial" shell getprop ro.build.version.release
adb -s "$serial" shell getprop ro.build.version.sdk
```

## Build and automated checks

These commands mirror CI. Run with the live server environment unset for
a synthetic test run. The helper tests check Python logic without driving a device.

```sh
python3 -m unittest discover -s tools/e2e -p 'test_*.py'
./gradlew --no-daemon assembleDebug testDebugUnitTest lintDebug :app:assembleRelease :app:bundleRelease
python3 tools/check_distribution.py
```

Expect successful commands and three license confirmations. Review lint
warnings and skipped tests even on a green build. The license check compares
the debug APK, unsigned release APK and release bundle with the repository
license. It does not verify signing. To isolate one regression, run
`./gradlew :app:testDebugUnitTest --tests '*PersonalLibraryTest'` or
`./gradlew :playback:testDebugUnitTest --tests '*NarrationMixerTest'`.

| Evidence | Location under the relevant module |
| --- | --- |
| JVM report and raw test outcomes | `build/reports/tests/testDebugUnitTest/index.html` and `build/test-results/testDebugUnitTest/` |
| Android Lint | `build/reports/lint-results-debug.html` |
| Connected test reports | `build/reports/androidTests/connected/` and `build/outputs/androidTest-results/connected/` |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` from repository root |

Record the APK digest with `sha256sum app/build/outputs/apk/debug/app-debug.apk`
or `shasum -a 256` on macOS. This distinguishes local builds from the same commit.
Copy reports to a private run directory before rerunning tasks.

## Android instrumentation

**Use only a disposable emulator.** Gradle connected tests can target every
connected device and may uninstall test packages and the app. The shell
variable above scopes the individual adb commands only. Disconnect other
targets. Run the module checks before preparing an app fixture.

```sh
./gradlew :data:local:connectedDebugAndroidTest :data:remote:connectedDebugAndroidTest :playback:connectedDebugAndroidTest
```

These exercise Room migrations, persistence, records, credential storage,
Media3 and audio processing. A generic app run uses
`./gradlew :app:connectedDebugAndroidTest`. Some app tests return early
without a fixture title, even when the runner reports success. For the full
app run, first complete the emulator workflow below or manually import a
uniquely named local folder with several playable parts. Keep the app installed.

## Full emulator workflow

The [Python harness](../tools/e2e/run_e2e.py) needs Python 3, adb, ffmpeg
with MP3 encoding, and an unlocked English system file picker. Prefer a
recent API 33+ emulator because the script grants the notification permission.
Leave the device alone during the run. Check the serial again.

**The next Python command clears all Storywire data on the selected target.**
It also writes three 20-second MP3s to `/sdcard/Download/FoundationBook/`.
Use an empty disposable emulator with no other files in that folder. Set
volume low for the generated tones.

```sh
adb devices -l
adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
python3 tools/e2e/run_e2e.py --serial "$serial" --reset-app-data
```

Look for a zero exit code, all checks passing and eight captures under
`tools/e2e/screenshots/foundation/<timestamp>/`. Inspect the images for
clipped controls and incorrect labels. The script covers import, elapsed
time, part changes, 30-second skips, speed, mini-player and force-stop
recovery within five seconds. It cannot judge audio quality. Use a fresh
`--screenshot-dir` for a rerun. `--skip-generate` requires audio already
staged on the target and still clears app data.

### App tests with a real fixture

Use the exact displayed title. Replace `FoundationBook` if using your own
test folder. The suite exercises history jumps (`HistoryJumpTest`), previews,
bedtime routines and chapter stops (`ListeningRoutineTest`), queue autoplay
(`QueuePlaybackTest`), backups and Android Auto (`ListeningIntegrationTest`),
and download verification (`DownloadVerificationTest`), then restores test data.
Keep test accounts disconnected for this step.

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$serial" shell am instrument -w -e fixtureTitle FoundationBook \
  app.storywire.player.test/androidx.test.runner.AndroidJUnitRunner
```

Read the final instrumentation output. Require `OK` with a positive test
count and no failure or crash. Check the full output even if adb exits
successfully. A Gradle alternative for an already populated disposable
device is `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.fixtureTitle=BookC`
when the unique title is BookC.

## Physical device and release checks

Emulators and CI cannot establish hardware, audio or upgrade behavior. Before
a release, exercise the areas below on at least one physical phone (plus a
minimum-API target when testing storage or permission changes):

- **Audio quality:** Compare **Original**, **Bedtime**, **Driving**, **Study** and **One earbud** on real speech and stereo audio. Check for clipping, pumping, dropped syllables or sudden volume jumps across part boundaries and timer fades.
- **Motion & bedtime:** With the screen off, test **Shake to extend** (sensitivity, vibration, 30-second shake-to-resume grace window and bedside stillness for false triggers), **Scheduled bedtime** (dimming, speed and player-only volume without changing system volume) and **Chapter/part-end** sleep stops.
- **Interruptions & Bluetooth:** Test audio-focus interruptions, wired headset unplug, **Skip by time** headset buttons, **Extend with headset** during a timer and Android 13+ **Resume on Bluetooth** reconnect within five minutes.
- **Providers & offline:** Run the [Plex walkthrough](plex-listening-checks.md) and equivalent Audiobookshelf checks—streaming, mid-stream download handoff, airplane-mode restart, **Check travel readiness** and account removal preserving verified downloads.
- **History & recovery:** Test the in-player **Undo** bar, 12-second inline **Preview** while playing (confirming saved position stays unchanged), **Go** (opening paused) and **Clear history…** (confirming bookmarks and current position survive).
- **Backup & upgrade:** Create a full ZIP backup, inspect it locally to confirm credentials and audio are absent, and restore on a fresh install. Install the candidate over the previous signed build and verify progress, records and downloads survive offline.
- **Accessibility & layouts:** Spot-check TalkBack, 200% font scale, light/dark themes, landscape/tablet layouts and the resizable home widget.

### Optional live Audiobookshelf test

The opt-in live test logs in, browses the first library, opens a playable item,
probes byte ranges, refreshes credentials and logs out. Use a dedicated test
account with a playable first item. Supply `ABS_TEST_URL`, `ABS_TEST_USERNAME`
and `ABS_TEST_PASSWORD` through a private environment. Prefer HTTPS;
`ABS_TEST_ALLOW_HTTP=true` is only for isolated test networks. Avoid putting
secrets in shell history, screenshots or reports.

```sh
./gradlew :data:remote:testDebugUnitTest --tests '*AudiobookshelfLiveTest' --rerun-tasks
unset ABS_TEST_URL ABS_TEST_USERNAME ABS_TEST_PASSWORD ABS_TEST_ALLOW_HTTP
```

An absent URL skips this test. Confirm execution in the XML report.

## Diagnose a failure

| Symptom | Next check |
| --- | --- |
| Build or license check fails | Check the Gradle JVM, SDK path and platform, then the first failing task. Build all three artifacts before checking the license. |
| Device missing or unauthorized | Unlock it, approve debugging on the test device and confirm the exact serial. Wait for boot to finish. |
| Picker or label timeout | Preserve the last screenshot and console output. Check language, picker location, font size, notification prompt and actual labels. Repeat manually to distinguish a harness issue from a product failure. |
| Fixture missing or duplicate | Check the title in Home, part count and file grant. Reimport on the disposable device if a connected run removed the app. |
| Position differs | Record whole-book and part time, speed, timer state, elapsed pause, context rewind, chosen start action and whether playback had actually paused. |
| Stream or download fails | Record provider, direct-play support, account scope, available space, metering, transfer state and verification outcome. Test a known-good local file first. |
| Shake or Bluetooth fails | Check hardware, grace window, route identity, screen state, Android version and whether the user paused manually. Repeat on a physical phone. |

For a paused restart, use `adb -s "$serial" shell am force-stop app.storywire.player`
and reopen from the launcher. This differs from backgrounding, swiping away
Recents or an unexpected process death. Record the exact method. For a
private screenshot on a test device, use the following commands.

```sh
mkdir -p artifacts/qa
adb -s "$serial" exec-out screencap -p > artifacts/qa/failure.png
```

Record a narrow log window only when needed. Keep raw logs, backup files,
usernames, addresses, server identifiers, media titles and private notes out
of public issues. Review [security reporting](../SECURITY.md) before sharing.
After the run, cancel timers and scheduled jobs, remove test credentials,
restore network and sound settings, and discard the disposable test data
once evidence is saved.

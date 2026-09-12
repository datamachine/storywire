# Playback local URI factory fix report

Status: implemented in the playback module.

## Changes

- Moved the dynamic remote base `DataSource.Factory` into its own internal playback type.
- A missing remote resolver now produces a lazy unconfigured data source instead of throwing while
  `DefaultDataSource.Factory` is being constructed.
- The unconfigured data source preserves the existing `IOException("Remote playback is not
  configured")` when an unsupported or remote URI is actually opened.
- `DefaultDataSource` remains responsible for `content://` and other local schemes; the
  instrumentation test uses a provider-backed `content://` URI and verifies the configured remote
  data source is not opened for it.
- Added deterministic remote factory selection and resolver-factory error propagation coverage.

## Verification

- `./gradlew :playback:testDebugUnitTest :playback:compileDebugAndroidTestKotlin` — passed.
- `./gradlew :playback:connectedDebugAndroidTest` — passed, 9/9 tests on Pixel 9 Pro XL/API 36.
- `git diff --check` — passed.
- `./gradlew :app:assembleDebug` — passed.
- `/home/vcastellano/Android/Sdk/platform-tools/adb -s 46231FDAS002WK install -r app/build/outputs/apk/debug/app-debug.apk` — passed.
- `/home/vcastellano/Android/Sdk/platform-tools/adb -s 46231FDAS002WK shell 'find /storage/emulated/0/Audiobooks -maxdepth 1 -type f -printf "%f\\n"'` — reported only the pre-existing `stress_test_results.png`; the folder was not modified.

The requested smoke harness was run against the freshly installed APK:

```text
python3 tools/e2e/run_e2e.py --serial 46231FDAS002WK \
  --adb /home/vcastellano/Android/Sdk/platform-tools/adb \
  --reset-app-data \
  --screenshot-dir tools/e2e/screenshots/foundation/playback-local-uri-20260911
```

It passed the clean-state import path through book details (14 of 19 completed checks passed),
but did not establish live playback: first-part display, elapsed-time advance, automatic part
transition, and cross-part seek landing checks failed. The run then hung in `uiautomator dump`
while waiting for the post-restart resume section and was interrupted. Screenshots are retained in
`tools/e2e/screenshots/foundation/playback-local-uri-20260911/`. This harness result is a remaining
device/runtime limitation, not a passing claim for live playback; the focused provider-backed
instrumentation does verify local URI selection/opening on the same device.

No app or data source files were changed by this task.

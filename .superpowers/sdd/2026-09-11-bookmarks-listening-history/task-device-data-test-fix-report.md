# Device data-test signature fix report

## Scope

Changed only `data/local/src/androidTest/kotlin/com/omnitome/data/local/records/RecordsArchiveRoomTest.kt`.
The two tests that ended with `assertThrows` now explicitly end their
`runBlocking` bodies with `Unit`, so JUnit sees void-returning test methods.
No production code or unrelated tests were modified.

## Verification

- `/home/vcastellano/Android/Sdk/platform-tools/adb -s 46231FDAS002WK shell getprop ro.build.version.sdk`
  - Passed: `36`.
- `./gradlew :data:local:compileDebugAndroidTestKotlin --console=plain`
  - Passed: `BUILD SUCCESSFUL`.
- `ANDROID_SERIAL=46231FDAS002WK ./gradlew :data:local:connectedDebugAndroidTest --console=plain -Pandroid.testInstrumentationRunnerArguments.class=com.omnitome.data.local.records.RecordsArchiveRoomTest`
  - Passed: `Starting 6 tests ... Finished 6 tests`; `BUILD SUCCESSFUL` on Pixel 9 Pro XL/API 36.
- `./gradlew :data:local:testDebugUnitTest --console=plain`
  - Passed: `BUILD SUCCESSFUL`.
- `git diff --check b53eee7..HEAD`
  - Passed with no output after the focused commit.

The unfiltered `:data:local:connectedDebugAndroidTest` task also compiled and ran,
but remains red for unrelated pre-existing failures: five migration tests lack
Room schema assets (`2.json`/`3.json`), and `ArchiveCodecTest` has four other
non-void methods. The focused `RecordsArchiveRoomTest` run is green.

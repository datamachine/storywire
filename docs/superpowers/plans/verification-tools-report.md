# Verification tooling report

Date: 2026-09-11

## Delivered in this tooling slice

- `tools/e2e/run_e2e.py` now requires `--serial` and routes every device command through
  `adb -s <serial>`. It resolves adb from `--adb`, `PATH`, `ANDROID_HOME`, or
  `ANDROID_SDK_ROOT`.
- Subprocess non-zero exits and timeouts are fatal instead of being reduced to empty output.
- The destructive clean-state step is gated by `--reset-app-data`; without the flag the script
  exits before invoking `pm clear`.
- Playback advancement compares two parsed elapsed values separated by four seconds. Resume is
  checked against the paused saved position with a configurable tolerance (five seconds by
  default), rather than accepting any non-zero clock.
- Selectors consider both visible text and accessibility content descriptions and accept focused
  aliases for old/new labels. The fixture uses a new `FoundationBook` name and three 20-second
  parts to avoid colliding with historical device data and the earlier short fixture.
- New screenshots go to a timestamped directory under `tools/e2e/screenshots/foundation/` (or a
  caller-provided new `--screenshot-dir`). The eight historical PNGs directly under
  `tools/e2e/screenshots/` are unchanged.
- Python unit tests cover minute/hour clock parsing, malformed clocks, minimum elapsed deltas,
  resume tolerance/non-zero safety, and filtering adb output to ready devices.
- `.github/workflows/android.yml` runs the Python helper tests and Gradle
  `assembleDebug testDebugUnitTest lintDebug` with Temurin 25 and the installed SDK package ID
  `platforms;android-37.0`.
- `README.md` now distinguishes the JDK 25 Gradle daemon from Java 17 bytecode targets, documents
  the safety flags/portable adb lookup and screenshot policy, and lists the remaining device
  reliability matrix without claiming this redesign has passed it.

## Evidence run in this slice

```text
$ python3 -m unittest discover -s tools/e2e -p 'test_*.py'
.....
Ran 5 tests in 0.000s
OK

$ python3 -m py_compile tools/e2e/run_e2e.py tools/e2e/test_run_e2e.py
exit 0

$ python3 tools/e2e/run_e2e.py --help
exit 0; help shows required --serial plus --reset-app-data and --screenshot-dir
```

A static filesystem check also confirmed all eight historical top-level screenshot PNGs remain and
no `foundation/` output directory was created by these checks.
Local `sdkmanager --list_installed` reports `platforms;android-37.0`; CI itself was not executed
locally.

## Intentionally outstanding

- No Gradle command was run in this slice because another worker owns the coordinated build.
- The adb harness was not run and the temporary `emulator-5554` was not contacted. Integrated UI
  selector validation, elapsed/resume evidence, and screenshots remain for the root verification
  pass after the migration baseline is complete and destructive reset is explicitly authorized.
- The complete device matrix remains open: screen off, headset controls, background return,
  process death, persisted-permission loss, real M4B chapters, large text, small screen, dark mode,
  and physical-device/API 37 behavior.
- This report covers tooling/documentation only and does not mark Task 3 or the overall foundation
  implementation complete.

# Repository Guidelines

## Project Structure

Storywire is a native Android audiobook player. Keep changes in the module that owns the behavior.

- `app/` contains the UI, dependency wiring, and download coordination. Android resources live in `app/src/main/res/`.
- `core/model/` defines shared audiobook models.
- `data/local/` handles local persistence. `data/remote/` integrates Audiobookshelf and Plex.
- `playback/` handles Media3 playback and seeking across book parts.
- `tools/e2e/` contains the Python device harness and its helper tests.

## Build and Run

Use JDK 25 for Gradle and Android SDK 37. Set `ANDROID_HOME` or specify `sdk.dir` in `local.properties`. Run the Gradle wrapper from the repository root.

- `./gradlew assembleDebug` builds the debug APK.
- `./gradlew installDebug` installs it on a connected device or emulator. Launch Storywire from the app drawer.
- `./gradlew testDebugUnitTest` runs JVM unit tests across modules.
- `./gradlew lintDebug` runs Android Lint.

## Kotlin Style

Use four spaces per indentation level, PascalCase for classes, and lowerCamelCase for functions and properties. Match surrounding Kotlin code by using named arguments for ambiguous values and trailing commas in multiline calls. Keep package paths under `src/main/kotlin/app/storywire/` aligned with package declarations.

## Testing Guidelines

Mirror production packages under each module’s `src/test/kotlin/`. Use JUnit 4, name files and classes `<Subject>Test`, and describe expected behavior in test methods such as `savedResumePositionMovesBackAfterAnEligibleBreak`.

For remote source changes, test identical item IDs on different servers. Verify that removing one connection preserves local imports, verified offline books, and other connections.

Run `python3 -m unittest discover -s tools/e2e -p 'test_*.py'` for the harness helper tests. See the README for the full emulator workflow. CI checks the helper tests, debug build, JVM tests, and lint. It sets no minimum coverage percentage.

## Commits and Pull Requests

Follow recent history with a lowercase prefix and a short imperative summary, such as `fix: retain playback session owner across reconnect`. Use `feat:` for features and `docs:` for documentation.

In pull requests, describe the user-visible change, link relevant issues, and list checks run. Include screenshots for UI changes and device details for playback fixes.

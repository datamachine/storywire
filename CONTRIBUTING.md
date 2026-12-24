# Contributing to Storywire

A useful contribution can be a reproducible bug report, a correction to a guide,
a regression test or a focused code change. For a larger change, discuss the
user problem and likely trade-offs in an issue before investing in a redesign.

## Local workflow

1. Fork or clone the repository and branch from `main`.
2. Install JDK 25, Android SDK platform 37 and platform-tools. Set `ANDROID_HOME` or configure `sdk.dir` in `local.properties`. Use `gradlew.bat` on Windows.
3. Run `./gradlew assembleDebug`. Test a local book first. Remote accounts are optional.
4. Find the owner of the behavior in the [architecture guide](docs/architecture.md). Add a failing regression test when practical and make the smallest coherent change.
5. Run the [verification commands](docs/testing.md). Include device checks for changes affecting Android storage, authentication, playback or UI.

## Code and review

- Match the surrounding Kotlin style and [.editorconfig](.editorconfig). Use four spaces, PascalCase types and lowerCamelCase functions and properties. Prefer descriptive names and named arguments for adjacent flags.
- Keep data transformations separate from Compose rendering. Give each state change one owner. Propagate coroutine cancellation and test failures as well as success.
- Put tests in the corresponding package under `src/test` or `src/androidTest`. Use JUnit 4 and name test classes `<Subject>Test`. Use synthetic data and generated audio.
- Include a migration, exported schema and preservation test for Room changes. Keep earlier schemas so upgrades from older installations remain testable.
- Keep credentials, private server details, listening archives, generated reports, personal screenshots and copyrighted audiobooks out of commits.

Use focused commits with an imperative subject, for example `fix: preserve position after a failed switch`.
In a pull request, explain what someone can do differently, link relevant issues,
describe the checks you ran and identify untested paths. Include sanitized screenshots
for UI work and device, Android version and source type for playback changes.

## Documentation

Document the behavior that ships with the code. Update the
[listening guide](docs/listening.md) when controls or workflows change and the
[architecture guide](docs/architecture.md) when responsibilities move between
modules. Keep design drafts, prompts, transcripts and task reports out of commits.

## AI assistance

If you use AI tools, mention substantial assistance in your pull request and
describe how you verified the result. You should be able to explain the change,
account for its provenance and maintain it after review. Never send secrets or
personal media to a tool.

## Licensing and security

Submit only work you have the right to contribute under [Apache-2.0](LICENSE).
Identify new dependencies and any notices they require. Follow the
[security reporting guide](SECURITY.md) for sensitive findings.

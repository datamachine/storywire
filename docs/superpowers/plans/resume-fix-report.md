# Resume-state fix

## Scope

Added `PlaybackProgress.hasStarted`, which recognizes progress from whole-book
position, a later selected part, or a positive in-part position. App startup
restore now uses this value so a saved later-part selection at offset zero is
not discarded.

## Verification

`core:model` regression coverage is in `PlaybackProgressTest`. Library and
details resume/restart eligibility now use the same predicate. The focused
Focused verification completed successfully:

- `./gradlew lintDebug --console=plain`
- `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain`

The Media3 chapter extractor uses the targeted `androidx.annotation.OptIn`
marker required by lint; no project-wide suppression was added.

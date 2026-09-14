# Task 3 Report: Provider-Neutral Adapter Contracts

## Delivered

- Added `RemoteSourceAdapter`, which binds provider identity, `SourceAccount`, source browsing/import, token-free cover loading, playback resolution, and downloading into one provider capability contract.
- Added `RemoteDownloadBackend` plus provider-neutral `AudioDownloadRequest` and `AudioDownloadResponse` contracts. The request retains the non-negative byte offset guard and carries the same range validator fields.
- Added `AudiobookshelfSourceAdapter`, which exposes Audiobookshelf through the new adapter contract and rejects foreign-account book and cover references before delegating to a network-capable dependency.
- Replaced the Audiobookshelf-only download wrapper with `AudiobookshelfDownloadTransport : RemoteDownloadBackend`. It validates refresh requests against its bound account, delegates metadata refresh to the bound source, and preserves its existing authenticated stream, `Range`, `If-Range`, response metadata, and `206 Content-Range` validation behavior.
- Updated the current singleton download consumer seam to accept `RemoteDownloadBackend`, call `refreshBook`, and stream directly through the generic contract. This changes only the type boundary; multi-account backend lookup remains deferred to the planned registry/routing task.

## Tests

- Added an Audiobookshelf adapter capability test that confirms provider/account/capability binding and that foreign covers are rejected before the cover loader runs.
- Added a fake `RemoteSourceAdapter` contract test that confirms a foreign `SourceBookRef` is rejected before a simulated network operation.
- Preserved existing Audiobookshelf source, playback, and range-stream tests.

## Verification

All commands used `ANDROID_HOME=/home/vcastellano/Android/Sdk`.

1. `./gradlew :data:remote:testDebugUnitTest --tests '*AudiobookshelfSourceTest' --tests '*AudiobookshelfDownloadTransportTest' --tests '*AudiobookshelfPlaybackResolverTest' --console=plain` passed.
2. `./gradlew :data:remote:test --console=plain` passed.
3. `./gradlew :app:testDebugUnitTest --tests '*DownloadCoordinatorTest' --console=plain` passed.
4. `git diff --check` passed.

## Constraint noted

The brief's exact focused command cannot run in this Android module because `:data:remote:test` is an aggregate task that accepts only `--rerun`; Gradle rejects its `--tests` option before compiling. The equivalent variant task above accepts `--tests` and ran the requested suites. The unfiltered aggregate `:data:remote:test` was also run successfully.

# Release checklist

Storywire uses one application ID, `app.storywire.player`, and one version across
GitHub, Google Play and F-Droid. The [release workflow](../.github/workflows/release.yml)
creates a public tag and a draft GitHub Release. The first F-Droid submission and Play uploads are manual.

## Set up signing once

Choose the app signing identity before shipping. For compatible GitHub and Play
updates, supply the GitHub app signing key when enrolling in
[Play App Signing](https://developer.android.com/studio/publish/app-signing).
Use a separate upload key for Play bundles. Keep secure offline backups.

Create a GitHub Actions environment named `release`, restrict deployments to
`main` and configure trusted reviewers. Add these environment secrets for
each signing identity. Use the Play column only if building Play uploads.

| Value | GitHub APK | Play upload |
| --- | --- | --- |
| Base64 keystore | `APK_KEYSTORE_BASE64` | `PLAY_KEYSTORE_BASE64` |
| Key alias | `APK_KEY_ALIAS` | `PLAY_KEY_ALIAS` |
| Store password | `APK_STORE_PASSWORD` | `PLAY_STORE_PASSWORD` |
| Key password | `APK_KEY_PASSWORD` | `PLAY_KEY_PASSWORD` |

For example, from a trusted machine with GitHub CLI authenticated, upload
an existing keystore without printing it to the terminal.

```sh
base64 < /secure/storywire.jks | gh secret set APK_KEYSTORE_BASE64 --env release
```

## Run a release

1. Complete the candidate checks below. Commit a plain-text summary of up to 500 characters in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. See the [first release](../fastlane/metadata/android/en-US/changelogs/1.txt). Use a stable `major.minor.patch` name and increase both version fields for every subsequent release across all channels.
2. On the reviewed `main` commit, choose **Actions → Prepare release → Run workflow**. Select the Play option to also produce a signed bundle. Workflow artifacts in this public repository can be downloaded by signed-in readers.
3. Compare the two unsigned APK hashes in the build log and review the commit before approving the protected signing job. After verification and signing, the workflow tags the tested commit (for example, `v0.1.0`). Review the GitHub draft, edit the generated commit list, check the certificate fingerprint against your backup and test the attached APK before publishing. If draft creation fails after tagging, verify the tag commit and use the workflow's `github-v…` artifact to finish the release on that existing tag.
4. For Play, download and unzip the `play-upload-v…` artifact and upload its AAB to Play Console. Use the same changelog for the store listing.
5. For Play, release builds request native symbol tables through the Android Gradle Plugin. Verify the generated AAB includes symbols in Play Console. If it does not, upload a matching native symbols archive from the build output.
6. For the first F-Droid release, follow the [submission steps](#submit-to-f-droid) below. Play enrollment can wait.

## Submit to F-Droid

The build job compares the normal APK with a second build from a fresh source
archive with the Gradle build cache disabled. Release builds omit embedded Git
metadata so both inputs produce the same APK. The signing job preserves ZIP
alignment so [F-Droid can copy the signature](https://f-droid.org/docs/Reproducible_Builds/).
It checks the signing certificate against the public SHA-256 fingerprint in
[the recipe generator](../tools/fdroid_recipe.py). Stop and investigate a mismatch
before changing this fingerprint.

1. Publish the reviewed GitHub draft. Check that the APK is downloadable without authentication. F-Droid needs the signed APK and its matching public source commit.
2. Download the `github-v…` workflow artifact. Copy `app.storywire.player.yml` into `metadata/` in a fork of [fdroiddata](https://gitlab.com/fdroid/fdroiddata). This file identifies the exact commit, the signed APK URL, the expected signer and the version tag pattern.
3. Run these checks from the fdroiddata checkout with fdroidserver installed.

```sh
fdroid lint app.storywire.player
fdroid build --test app.storywire.player
```

4. Follow [F-Droid's submission guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/) to open a merge request. Describe optional Plex access and explain that local playback works without an account. Confirm the F-Droid builder reproduces the published APK. Local comparison alone cannot verify the server toolchain.
5. Once accepted, keep publishing stable tags and the matching APKs at the same URLs. Monitor F-Droid's update checks. A public tag can be detected while the GitHub release is still a draft.

Keep the [English listing](../fastlane/metadata/android/en-US/) and screenshots
current in the tagged source. Only use sanitized example libraries.

## Store artwork

Use the 512 × 512 [light icon](brand/icon-light.png) or [dark icon](brand/icon-dark.png)
and the matching 1024 × 500 [light feature graphic](brand/feature-light.png)
or [dark feature graphic](brand/feature-dark.png). The Android launcher uses the
[vector mark](../app/src/main/res/drawable/storywire_mark.xml) with adaptive
and monochrome layers.

## Prepare a candidate

1. Review the changes since the last release. Record user-visible fixes, known issues, migration behavior and any changes to permissions or network access.
2. Set a higher `versionCode` and the release `versionName` in [app/build.gradle.kts](../app/build.gradle.kts). Review dependency and wrapper changes.
3. Run [verification](testing.md), including an upgrade from the previous build with saved progress and downloads. Check the minimum supported Android version and a recent version.
4. Review redistribution rights and required notices for dependencies, artwork, fonts and examples. Storywire's [Apache-2.0 license](../LICENSE) is packaged in the app assets. Review third-party notices separately. Release builds enable R8 minification and resource shrinking; verify backup import/export and remote library loading after changing serialization models or [ProGuard rules](../app/proguard-rules.pro).
5. Build from the reviewed commit with a clean working tree. Record the commit, toolchain, test results and artifact hashes.

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease
python3 tools/check_distribution.py
python3 tools/check_release_serializers.py
```

| Artifact | Default output |
| --- | --- |
| Unsigned APK | `app/build/outputs/apk/release/app-release-unsigned.apk` |
| App bundle | `app/build/outputs/bundle/release/app-release.aab` |

## Distribute deliberately

Keep keys and passwords outside the repository. Decide on signing identities
before the first public release. Document whether switching channels requires a
reinstall and warn users to export records first. Test upgrades using the actual
signing identity. Tag the reviewed commit and publish only after verification.

- **GitHub Releases** — sign and verify the APK. Publish its SHA-256 checksum, signing certificate fingerprint, source tag, release notes and upgrade instructions.
- **F-Droid** — provide build instructions for the tagged source and review the [inclusion policy](https://f-droid.org/docs/Inclusion_Policy/). Keep the build independent of proprietary billing libraries. Verify the build dependencies and disclose the optional Plex integration during submission.
- **Google Play** — use an upload-signed bundle. Review the listing, privacy disclosures, data safety answers and [payments policy](https://support.google.com/googleplay/android-developer/answer/9858738) before submission.

## Optional supporter purchases

If a supporter badge is introduced, keep playback, offline listening and the
library available to everyone. Isolate any Play Billing implementation and its
dependencies in a Play-only build. Keep a build from public source available
without a Play account, billing SDK or private keys. Test both dependency graphs
in CI before shipping. Review [Google's payments guidance](https://support.google.com/googleplay/android-developer/answer/10281818)
before choosing a payment flow. A digital reward changes the rules for tips.

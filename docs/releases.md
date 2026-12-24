# Release checklist

The repository builds one Android application, `app.storywire.player`. Play, GitHub
and F-Droid are intended distribution channels. This guide describes preparation.
There is no automated store publishing, release signing or payment integration.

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

# Releases

Create a Git tag to build a signed APK and publish it through GitHub Releases.

## One-time setup

Add these repository **Actions secrets** in GitHub:

| Secret | Contents |
| --- | --- |
| `MOCKGPS_SIGNING_KEYSTORE_BASE64` | Base64-encoded release keystore |
| `MOCKGPS_SIGNING_KEY_ALIAS` | Existing signing key alias |
| `MOCKGPS_SIGNING_KEY_PASSWORD` | Signing key password |
| `MOCKGPS_SIGNING_STORE_PASSWORD` | Keystore password |

Keep the original keystore and passwords in a secure offline backup. Reuse the same signing certificate for in-place APK updates. Do not commit signing material or put secret values in workflow inputs, issues, or command arguments. Allow GitHub Actions to create releases; the workflow requests `contents: write` only for the release job. Restrict who can push version tags.

## Check the build without publishing

Run `node scripts/test-tasker-dispatch.cjs` and `scripts/check-release.sh` with the [Android build prerequisites](DEVELOPMENT.md) installed. The second command runs JVM tests, debug lint and the minified release build together. Kotlin runs inside Gradle with four workers and a shared heap limit of 4 GiB. The unsigned APK is written to `app/build/outputs/apk/release/app-release-unsigned.apk`.

On GitHub, **Emulator checks** with **full_validation** runs the same command with the additional `:app:lintRelease` task. Neither path needs signing credentials. A version tag runs the checks again on a fresh runner without restoring a shared Gradle cache.

## Publish

1. Update `versionCode` and `versionName` in `app/build.gradle.kts`. Each update requires a greater version code.
2. Run the local checks, inspect the UI, and test any changed automation behavior on a physical device.
3. Commit and merge to the default branch.
4. Tag the reviewed commit with `v<versionName>` and push only that tag.

The release workflow checks that the tag matches the app version, runs the Tasker checks, JVM tests and lint, builds one unsigned release APK, aligns and signs it, verifies its signature and alignment, and publishes the APK and `SHA256SUMS` with generated release notes. It verifies the detached v4 signature (`.apk.idsig`) used for incremental installs and includes both files in `SHA256SUMS`. Download both before checking the sums. A hyphen in the version marks a prerelease. GitHub provides the tagged source archives alongside those assets.

The workflow fails when signing secrets are missing or the release already exists. It never generates a replacement signing key or silently falls back to debug signing. If a run fails, diagnose it before deleting an existing tag or release; published versions should remain immutable.

## Local signing

Build `:app:assembleRelease`, set the four signing environment variables securely, then run:

```sh
scripts/sign-release.sh app/build/outputs/apk/release/app-release-unsigned.apk /absolute/new/output/directory
```

The script uses the Build Tools version in [gradle.properties](../gradle.properties) and writes the signed assets to a new output directory. It creates a private temporary keystore and removes it on exit. It never prints passwords or the encoded keystore. Run `sha256sum --check SHA256SUMS` in the output directory. Compare the SHA-256 certificate digest from `apksigner verify --print-certs` with the previous trusted release before distribution.

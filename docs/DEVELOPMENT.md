# Development

## Build your first debug APK

Clone the project. Run subsequent build commands from its root directory.

```sh
git clone https://github.com/abhi-k9/MockGPS.git
cd MockGPS
```

Install a JDK 21 that includes `javac`. The Gradle wrapper downloads the pinned Gradle distribution on first use. Choose one setup path.

- **Android Studio (all platforms).** Open the cloned directory. Set the Gradle JDK to JDK 21. In **SDK Manager**, enable **Show Package Details** and install Platform-Tools plus the SDK platform, Build Tools and side-by-side NDK versions pinned under `mockgps.*` in [gradle.properties](../gradle.properties). Sync the project, select the `app` run configuration, and choose the `debug` build variant.
- **Linux x86_64 command line.** Set the paths below for your machine. The bootstrap uses Bash, curl, unzip, and sha256sum. It accepts the Android SDK licenses during installation, so review Google’s terms first.

```sh
export JAVA_HOME=/absolute/path/to/jdk-21
export ANDROID_HOME=/absolute/path/to/android-sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
scripts/setup-android-sdk.sh "$ANDROID_HOME"
./gradlew :app:assembleDebug
```

A successful debug build writes `app/build/outputs/apk/debug/app-debug.apk`. On Windows use `gradlew.bat` for the Gradle commands in this guide.

Run the SDK bootstrap when setting up a machine or changing tool versions. It checks installed packages locally and downloads only missing components. Use SDK Manager to request updates to already installed packages.

## Run it on an emulator

1. In Android Studio’s **Device Manager**, create and start an Android 17 (API 37) virtual device. On Linux x86_64, `scripts/setup-android-sdk.sh "$ANDROID_HOME" --with-emulator 37` installs the emulator and the Android 17 base image. Omitting the number after `--with-emulator` keeps the Android 16 Google APIs image for regression checks.
2. Select the emulator and click **Run**. From a terminal with one emulator connected, use `./gradlew :app:installDebug`, then open **MockGPS** from the app launcher.
3. Grant precise location access and select **MockGPS** under **Developer options → Select mock location app** on the emulator.
4. Tap a point on the map or enter coordinates. Tap **Allow simulation**, then **Start simulation**. The status changes to **Simulating location** after both providers accept the first fix. Tap **Stop simulation** and check that **Keep stopped** is selected.

The installed application ID is `dev.abhik.mockgps`. The Kotlin package and generated resource namespace are `dev.burixon.mockgps`. Use the application ID for Android package commands and the Kotlin package to find a class.

## Find the code for a change

| If you’re changing | Start here | Check your change with |
| --- | --- | --- |
| When simulation can start or stop | [Policy.kt](../app/src/main/java/dev/burixon/mockgps/core/Policy.kt) computes the next state. [ControlCenter.kt](../app/src/main/java/dev/burixon/mockgps/ControlCenter.kt) commits it and acts on it. | [PolicyTest.kt](../app/src/test/java/dev/burixon/mockgps/core/PolicyTest.kt) |
| What Android receives for each fix | [MockLocationService.kt](../app/src/main/java/dev/burixon/mockgps/MockLocationService.kt) schedules updates. [ProviderEngine.kt](../app/src/main/java/dev/burixon/mockgps/engine/ProviderEngine.kt) publishes and cleans up. | [ProviderEngineTest.kt](../app/src/test/java/dev/burixon/mockgps/engine/ProviderEngineTest.kt) |
| Map controls, buttons, or status text | [MainActivity.kt](../app/src/main/java/dev/burixon/mockgps/MainActivity.kt) binds the [screen layout](../app/src/main/res/layout/activity_main.xml) to the current state. | The emulator walkthrough above |
| Commands from automation apps | [MockGpsReceiver.kt](../app/src/main/java/dev/burixon/mockgps/MockGpsReceiver.kt) reads the broadcast. The [automation reference](AUTOMATION.md) defines the wire format. | [CommandAuthTest.kt](../app/src/test/java/dev/burixon/mockgps/core/CommandAuthTest.kt) and the Tasker check below |

Coordinate and route-speed editors share `DecimalInput.kt`. It requests the appropriate numeric keyboard, preserves a pasted value for validation, and converts locale digits and decimal signs before the caller checks the allowed range. `PlaybackControlsInstrumentationTest` covers decimal commas, Arabic digits, ASCII input, and an unchanged coordinate’s precision.

For timers, routes, shortcuts, and widgets, see the [architecture guide](ARCHITECTURE.md).

## Useful commands

```sh
# Required local/CI checks: debug APK, unit tests, Android lint
scripts/check-android.sh

# Focused unit suite during development
./gradlew :app:testDebugUnitTest --tests '*PolicyTest*'

# Unsigned release APK
./gradlew :app:assembleRelease

# Tasker dispatcher checks (Node.js, also run in CI)
node scripts/test-tasker-dispatch.cjs

# Superset of check-android.sh, including release and instrumentation APKs
scripts/android-build.sh

# Optional device tests, using a running disposable emulator
./gradlew :app:connectedDebugAndroidTest
```

Run one build script per change. Both include JVM tests and debug lint. A normal PR runs the Android checks without a device.

For one combined GitHub check, select the branch in **Actions → Emulator checks → Run workflow** and enable **full_validation**. This adds Tasker checks, JVM tests, debug and release lint, the unsigned release build and a single run of Android storage, manifest and broadcast tests. It does not sign or publish anything. Leave the option off for focused renderer, control and provider checks.

Both options build one debug APK pair and share it within the run through the one-day `emulator-apks` artifact. Focused checks package only x86_64. Full validation packages all four debug architectures to cover the regular Android build too. Vulkan and OpenGL run in parallel on separate KVM runners. Each installs only platform tools, the emulator and the Android 17 image (`--emulator-only 37`).

`scripts/ci-emulator.sh` reduces the Pixel 2 resolution and density together, disables animations and waits for launcher focus before installing the APKs. Each map test asserts the actual renderer. Each group runs once. A failed job reports window focus, Android crashes and ANRs, and the emulator log. Check those diagnostics before attributing a focus failure to the app.

### When Android CI runs Gradle

Every Android run checks Bash syntax and the Tasker dispatcher. On PRs and pushes, `scripts/android-ci-inputs.sh` skips the SDK and Gradle in two cases.

- The entire change affects only Markdown in the root or `docs/`, the Tasker dispatcher and its tests, or the standalone emulator and signing scripts. This path publishes no build result.
- A successful same-repository Android PR check, manual Android check or full emulator run recorded identical tracked inputs. This includes fast-forward pushes of a tested branch. CI verifies the input fingerprint in the successful job's metadata. A focused emulator run cannot qualify.

When neither case can be confirmed, Android CI builds and tests normally. Manual Android checks and reruns always build. Only `main` saves Gradle dependencies and tooling for later Android runs. Changes to Gradle scripts, dependency pins or verification metadata invalidate the dependency cache. Rerun the job to bypass the cache. Gradle task-output and configuration caching stay off. Tagged releases always build and test independently.

Provider tests require a disposable emulator and refuse physical phones. Check OEM shortcuts, tiles and notifications separately on the target phone.

JVM results are in `app/build/test-results/testDebugUnitTest/` and lint reports are in `app/build/reports/`. A compiled instrumentation APK does not mean device tests ran. Preserve existing tests for policy, authentication, and provider cleanup when changing those boundaries. Timer coverage includes restoration with live readiness updates, stale actions, manual approval, interrupted recovery and duplicate active requests. `RoutePlanTest` covers interpolation, changing course, repeated waypoints, the date line and GPX extension handling. `PlaybackControlsInstrumentationTest` covers timer input across activity recreation and recovery from damaged route data.

## Check Android 17 compatibility

MockGPS targets API 37. The compile SDK can use a newer minor revision than the Android 17 emulator image (`android-37.0`). Android 10 (API 29) remains the minimum. To check both ends of that range on Linux, use `--with-emulator 37` and `--with-emulator 29` in the SDK setup script. Both use Android base images. Use an unlocked, disposable emulator because the provider tests change mock location access and app settings.

Check acceleration before booting. On Linux, KVM provides CPU acceleration. SwiftShader handles graphics separately and works without a physical GPU.

```sh
"$ANDROID_HOME/emulator/emulator" -accel-check
adb devices
# Replace the serial with the disposable emulator listed above.
scripts/check-emulator.sh emulator-5554

# After scripts/android-build.sh, install its APKs without calling Gradle again.
scripts/check-emulator.sh emulator-5554 --prebuilt

# After an install, repeat only one group without building or transferring APKs.
scripts/check-emulator.sh emulator-5554 --installed map
```

Choose one invocation. By default the script builds a debug APK for the emulator's CPU architecture and installs both APKs. The default groups are `map`, `controls` and `providers`. Name a group to run it alone, or select `boundaries` for the separate storage, manifest and IPC suite. Omit `--prebuilt` and `--installed` after changing the app or tests. These flags trust the existing files or installed packages. A normal debug or release build still packages all four architectures.

The Bash script requires `adb` and GNU `timeout`. It runs each group in its own process so a native crash cannot hide other results. A timeout, crash or empty test run fails the check. The defaults are 180 seconds per install and 300 seconds per group. Set `MOCKGPS_INSTALL_TIMEOUT` and `MOCKGPS_TEST_TIMEOUT` in seconds for a slower host.

The map test renders a solid color with the native MapLibre renderer and checks coordinate projection across the date line. It uses a local style so a tile outage cannot decide the result. Check online tiles separately. The other tests cover widget layout, localized editors, route recovery, authenticated broadcasts and cleanup of both mock providers.

Inspect the renderer with `adb -s emulator-5554 logcat -d -s MapRenderingTest:I MockGPS:W`. Expect Vulkan on a compatible device. OpenGL fallback produces a warning and the same reason in diagnostics. A device may list Vulkan in `pm list features` while `adb shell cmd gpu vkjson` reports an empty devices array.

On the Android 17 base image with emulator 37.3.10, enable direct graphics memory and shared slots. Without them the emulator can abort in `vulkan.ranchu` during allocation or in `TaskSnapshotPersister` after an activity closes. Run the suite once with each renderer. Stop the emulator between runs and replace `-feature Vulkan` with `-feature -Vulkan` for the fallback check.

```sh
"$ANDROID_HOME/emulator/emulator" -avd check37 -no-snapshot -gpu swiftshader \
  -feature GLDirectMem -feature HasSharedSlotsHostMemoryAllocator -feature Vulkan
```

If a Linux host lacks KVM and Android 17 times out during boot, the following software-only configuration slows the guest clock. Replace `check37` with your disposable AVD name. Keep the QEMU options last. Boot and installation can take several minutes. Use an accelerated host for timing or performance checks.

```sh
ANDROID_I_WANT_MY_TCG=yes "$ANDROID_HOME/emulator/emulator" -avd check37 \
  -accel off -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader \
  -feature GLDirectMem -feature HasSharedSlotsHostMemoryAllocator -feature -Vulkan \
  -cores 2 -memory 3072 -skin 540x960 -camera-back none -camera-front none \
  -qemu -icount shift=1,sleep=on
```

## Verify the session controls

Use a disposable emulator with MockGPS selected as the mock location app. Exercise the following cases after changing settings or countdown code.

- Start simulation and save the existing request delay, maximum duration and fixed coordinates. The current session should continue. Changing the maximum duration should select **Keep stopped**.
- On Android 10 (API 29), start a manual session, apply a temporary stop and let it expire with the map open. The map must survive provider removal and simulation should resume. The `temporaryStopRestoresManualSessionButUsesNewPauseEvidence` test also checks that a new pause blocks resumption.
- Set a one-minute session limit, then start a five-minute temporary simulation. The session limit should count down on the main screen and in the notification. The timer screen shows both deadlines. Confirm that the session ends at the limit and the timer disappears.
- Choose a saved location, open the coordinate editor and check that both labels remain visible with values entered. Increase the font size and verify that you can still reach **Stop simulation** without scrolling past the source list.
- Import a GPX file, enable playback, then choose the same starting point as a fixed location. The main action should return to **Start simulation** after you tap **Allow simulation**.

## Dependencies

Application and Android Gradle Plugin versions live in [libs.versions.toml](../gradle/libs.versions.toml). [build-tool-security.properties](../gradle/build-tool-security.properties) pins patched versions on the plugin and isolated `androidLintTool` classpaths, including a Kotlin plugin patched for GHSA-r937-wjx7-w2jp. Inspect both graphs when upgrading. Local Kotlin compilation is incremental. Gradle build and configuration caches remain off.

For an intentional update, resolve all variants and lint from a clean `GRADLE_USER_HOME`. A warm cache can hide parent POMs and BOM metadata. Compare added SHA-256 values against independent downloads from Google Maven or Maven Central. Keep verified AAPT2 binaries for Linux, macOS and Windows. Review [verification-metadata.xml](../gradle/verification-metadata.xml) and repeat a clean build with strict verification before merging. Never accept an unfamiliar checksum just to unblock a build.

## Stabilization checklist

Use `git ls-files` to include new files and exclude reconstructed outputs. Review the diff against the last tested commit, including deletions and renames.

- [ ] Trace consent, replay ordering, recovery, provider ownership and timed overrides through policy, Android adapters and tests.
- [ ] Check map lifetimes, both native renderers, coordinate entry, route import, ongoing notifications, widgets and tiles.
- [ ] Compare exported components, permissions, backup exclusions and private data handling with [SECURITY.md](../SECURITY.md).
- [ ] Verify the SDK pins, dependency graph, wrapper, Gradle checksums and workflow action revisions. Exercise scripts from a clean checkout.
- [ ] Compare Tasker, API examples and documented labels with the receiver and resources. Check links, release instructions, licenses and attribution.
- [ ] Run the local checks and record device results separately. Use the combined workflow when Android 17 device coverage is needed.

Keep generated APKs, local SDK paths, keystores, and configured automation exports out of Git. Debug APKs use a development key; release signing is documented in [RELEASING.md](RELEASING.md).

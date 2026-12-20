#!/usr/bin/env bash
# Run independent instrumentation groups on one disposable emulator.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."

usage() {
  echo 'Usage: scripts/check-emulator.sh emulator-5554 [--prebuilt|--installed] [map|controls|providers|boundaries]' >&2
  exit 2
}
serial=${1:-}
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || usage
shift
mode=build
suite=all
for arg in "$@"; do
  case "$arg" in
    --prebuilt|--installed) [[ "$mode" == build ]] || usage; mode=${arg#--} ;;
    map|controls|providers|boundaries) [[ "$suite" == all ]] || usage; suite=$arg ;;
    *) usage ;;
  esac
done
renderer_args=()
case "${MOCKGPS_EXPECT_RENDERER:-}" in
  VULKAN|OPENGL) renderer_args=(-e expectedRenderer "$MOCKGPS_EXPECT_RENDERER") ;;
  '') ;;
  *) echo 'Expected renderer must be VULKAN or OPENGL.' >&2; exit 2 ;;
esac
for tool in adb timeout; do
  command -v "$tool" >/dev/null || { echo "Missing command: $tool" >&2; exit 2; }
done
device=(adb -s "$serial")
# A single shell round trip matters on software emulators. Validate the device even
# when reusing installed APKs because the provider tests change system settings.
properties=$(timeout 30 "${device[@]}" shell 'getprop ro.hardware; getprop sys.boot_completed; getprop ro.product.cpu.abi; getprop ro.build.version.sdk' | tr -d '\r')
mapfile -t values <<< "$properties"
case "${values[0]:-}" in
  ranchu|goldfish) ;;
  *) echo "Cannot confirm $serial is an Android emulator. Check adb devices." >&2; exit 2 ;;
esac
if [[ "${values[1]:-}" != 1 ]]; then
  echo "Wait for $serial to finish booting and unlock it before running the checks." >&2
  exit 2
fi
abi=${values[2]:?Missing emulator ABI}
echo "Testing $serial (API ${values[3]:?Missing API level}, $abi), suite $suite, APK mode $mode"

if [[ "$mode" == build ]]; then
  ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest "-Pmockgps.emulatorAbi=$abi" \
    --dependency-verification=strict --max-workers=2 --console=plain
fi
if [[ "$mode" != installed ]]; then
  app=app/build/outputs/apk/debug/app-debug.apk
  tests=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  if [[ ! -s "$app" || ! -s "$tests" ]]; then
    echo 'Missing debug APKs. Run without --prebuilt to build them.' >&2
    exit 1
  fi
  for apk in "$app" "$tests"; do
    timeout "${MOCKGPS_INSTALL_TIMEOUT:-180}" "${device[@]}" install -r -t "$apk"
  done
fi

# A native renderer crash ends an instrumentation process. Start each group separately
# so a failure still leaves results for the other groups. adb can return 0 after a crash.
log=$(mktemp)
trap 'rm -f -- "$log"' EXIT
failed=0
run_group() {
  local group=$1 classes=$2
  shift 2
  [[ "$suite" == all || "$suite" == "$group" ]] || return 0
  echo "Running $group on $serial"
  if ! timeout "${MOCKGPS_TEST_TIMEOUT:-300}" "${device[@]}" shell am instrument -w -r \
      "$@" -e class "$classes" dev.abhik.mockgps.test/androidx.test.runner.AndroidJUnitRunner | tee "$log" ||
      ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$log" ||
      ! grep -q '^INSTRUMENTATION_CODE: -1' "$log"; then
    echo "$group failed, timed out or returned no test results." >&2
    failed=1
  fi
}

pkg=dev.burixon.mockgps
provider_tests=$pkg.ReadinessSafetyInstrumentationTest
run_group map "$pkg.MapRenderingInstrumentationTest" "${renderer_args[@]}"
run_group controls "$pkg.PlaybackControlsInstrumentationTest"
run_group providers \
  "$provider_tests#authenticatedBlockedBroadcastStopsRealManualServiceAndRejectsLateCallbacks,$provider_tests#temporaryStopRestoresManualSessionButUsesNewPauseEvidence"
if [[ "$suite" == boundaries ]]; then
  run_group boundaries "$pkg.BoundaryInstrumentationTest"
fi
exit "$failed"

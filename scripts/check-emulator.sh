#!/usr/bin/env bash
# Install debug APKs and run the focused Android compatibility suite on one disposable AVD.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."

serial=${1:-}
if [[ $# != 1 || ! "$serial" =~ ^emulator-[0-9]+$ ]]; then
  echo 'Usage: scripts/check-emulator.sh emulator-5554 (use a disposable emulator)' >&2
  exit 2
fi
for tool in adb timeout; do
  command -v "$tool" >/dev/null || { echo "Missing command: $tool" >&2; exit 2; }
done
device=(adb -s "$serial")
property() {
  timeout 30 "${device[@]}" shell getprop "$1" | tr -d '\r'
}
case "$(property ro.hardware)" in
  ranchu|goldfish) ;;
  *) echo "Cannot confirm $serial is an Android emulator. Check adb devices." >&2; exit 2 ;;
esac
if [[ "$(property sys.boot_completed)" != 1 ]]; then
  echo "Wait for $serial to finish booting and unlock it before running the checks." >&2
  exit 2
fi
echo "Testing $serial on Android $(property ro.build.version.release) (API $(property ro.build.version.sdk))"

./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  --dependency-verification=strict --max-workers=2 --console=plain
install_timeout=${MOCKGPS_INSTALL_TIMEOUT:-180}
timeout "$install_timeout" "${device[@]}" install -r -t app/build/outputs/apk/debug/app-debug.apk
timeout "$install_timeout" "${device[@]}" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# A native renderer crash ends an instrumentation process. Start each group separately
# so a failure still leaves results for the other groups. adb can return 0 after a crash.
log=$(mktemp)
trap 'rm -f -- "$log"' EXIT
failed=0
run_group() {
  local group=$1 classes=$2
  echo "Running $group"
  if ! timeout "${MOCKGPS_TEST_TIMEOUT:-300}" "${device[@]}" shell am instrument -w -r \
      -e class "$classes" dev.abhik.mockgps.test/androidx.test.runner.AndroidJUnitRunner | tee "$log" ||
      ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$log" ||
      ! grep -q '^INSTRUMENTATION_CODE: -1' "$log"; then
    echo "$group failed, timed out or returned no test results." >&2
    failed=1
  fi
}

pkg=dev.burixon.mockgps
provider_tests=$pkg.ReadinessSafetyInstrumentationTest
run_group 'Map rendering' "$pkg.MapRenderingInstrumentationTest"
run_group 'Widget and playback controls' "$pkg.PlaybackControlsInstrumentationTest"
run_group 'Automation and provider cleanup' \
  "$provider_tests#authenticatedBlockedBroadcastStopsRealManualServiceAndRejectsLateCallbacks,$provider_tests#temporaryStopRestoresManualSessionButUsesNewPauseEvidence"
exit "$failed"

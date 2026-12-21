#!/usr/bin/env bash
# One disposable Android 17 device per GitHub runner. Never attach to a developer's AVD.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."
case "${MOCKGPS_EXPECT_RENDERER:-}" in
  VULKAN) feature=Vulkan ;;
  OPENGL) feature=-Vulkan ;;
  *) echo 'Set MOCKGPS_EXPECT_RENDERER to VULKAN or OPENGL.' >&2; exit 2 ;;
esac

name=$MOCKGPS_EXPECT_RENDERER
avd="${ANDROID_AVD_HOME:?}/$name.avd"
log="${RUNNER_TEMP:?}/emulator.log"
serial=emulator-5554
device=(adb -s "$serial")
adb start-server
sudo setfacl -m "u:$(id -un):rw" /dev/kvm
avdmanager create avd -n "$name" --path "$avd" \
  -k 'system-images;android-37.0;default;x86_64' -d pixel_2 <<< no

# Halve both dimensions and density. SwiftShader draws a quarter of the pixels
# while Android sees the same phone layout in dp.
sed -i -E 's/^hw\.lcd\.width *=.*/hw.lcd.width=540/;
           s/^hw\.lcd\.height *=.*/hw.lcd.height=960/;
           s/^hw\.lcd\.density *=.*/hw.lcd.density=210/' "$avd/config.ini"

# Android 17 needs shared graphics memory for Vulkan and task thumbnails.
emulator -avd "$name" -port 5554 -accel on -no-window -no-audio \
  -no-snapshot -no-boot-anim -gpu swiftshader -cores 2 -memory 3072 \
  -camera-back none -camera-front none \
  -feature GLDirectMem -feature HasSharedSlotsHostMemoryAllocator \
  -feature "$feature" > "$log" 2>&1 &
pid=$!

cleanup() {
  local status=$1
  set +e
  if ((status != 0)); then
    timeout 10 "${device[@]}" shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'
    timeout 10 "${device[@]}" logcat -d -b events -s am_anr am_crash | tail -20
    timeout 10 "${device[@]}" logcat -d -s AndroidRuntime:E TestRunner:E | tail -40
    tail -40 "$log"
  fi
  timeout 10 "${device[@]}" logcat -d -s MapRenderingTest:I MockGPS:W | tail -12
  timeout 10 "${device[@]}" emu kill || kill "$pid" 2>/dev/null
  exit "$status"
}
trap 'cleanup "$?"' EXIT

shell() { timeout 10 "${device[@]}" shell "$@"; }
deadline=$((SECONDS + 150))
wait_for_device() {
  if ! kill -0 "$pid" 2>/dev/null || ((SECONDS >= deadline)); then
    echo "Emulator exited or timed out waiting for $1." >&2
    exit 1
  fi
  sleep 1
}

until [[ $(shell getprop sys.boot_completed 2>/dev/null) == 1* ]]; do
  wait_for_device boot
done
shell 'svc power stayon true && settings put global window_animation_scale 0 &&
  settings put global transition_animation_scale 0 && settings put global animator_duration_scale 0 &&
  input keyevent KEYCODE_WAKEUP && wm dismiss-keyguard && input keyevent KEYCODE_HOME'

# Boot completion can precede unlock and launcher startup. Require real window
# focus so a keyguard, System UI error dialog or temporary FallbackHome cannot pass.
while true; do
  launcher=$(shell 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME' | tail -1) || launcher=''
  focus=$(shell 'dumpsys window | grep mCurrentFocus') || focus=''
  if [[ "$launcher" == */* && "$launcher" != *FallbackHome* && "$focus" == *" ${launcher%%/*}/"* ]]; then
    break
  fi
  wait_for_device 'launcher focus'
done
echo "Launcher focused after ${SECONDS}s. $focus"
shell 'wm size && wm density'

failed=0
scripts/check-emulator.sh "$serial" --prebuilt || failed=1
# Storage and IPC checks are renderer-independent. Reuse the installed APKs.
if [[ "${FULL_VALIDATION:-false}" == true && "$name" == VULKAN ]]; then
  scripts/check-emulator.sh "$serial" --installed boundaries || failed=1
fi
((failed == 0))

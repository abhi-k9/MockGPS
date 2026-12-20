#!/usr/bin/env bash
# Read only version numbers from gradle.properties. Never evaluate it as shell input.
android_version() {
  local settings version
  settings="$(dirname -- "${BASH_SOURCE[0]}")/../gradle.properties"
  version=$(sed -n "s/^mockgps[.]$1=//p" "$settings")
  if [[ ! "$version" =~ ^[0-9]+([.][0-9]+)+$ ]]; then
    echo "Expected one numeric mockgps.$1 version in gradle.properties" >&2
    return 1
  fi
  printf '%s\n' "$version"
}
sdk_platform=$(android_version platform)
sdk_build_tools=$(android_version buildTools)
sdk_ndk=$(android_version ndk)

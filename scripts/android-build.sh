#!/usr/bin/env bash
# Reproducible developer/CI validation. Install Java21 and SDK packages first.
set -euo pipefail

project_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$project_root"

if [[ -z "${JAVA_HOME:-}" || ! -x "$JAVA_HOME/bin/javac" ]]; then
  echo 'Set JAVA_HOME to a Java 21 JDK (a JRE is insufficient).' >&2
  exit 2
fi
java_version=$("$JAVA_HOME/bin/javac" -version 2>&1)
if [[ ! "$java_version" =~ javac\ 21([.[:space:]]|$) ]]; then
  echo 'This Gradle daemon requires Java 21. Set JAVA_HOME to a Java 21 JDK.' >&2
  exit 2
fi
source scripts/android-sdk-versions.sh
sdk_platform=$(android_version platform)
sdk_build_tools=$(android_version buildTools)
android_sdk_path=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$android_sdk_path" || ! -f "$android_sdk_path/platforms/android-$sdk_platform/android.jar" || ! -d "$android_sdk_path/build-tools/$sdk_build_tools" ]]; then
  echo "Set ANDROID_HOME to an Android SDK containing platforms;android-$sdk_platform and build-tools;$sdk_build_tools." >&2
  exit 2
fi
export ANDROID_HOME="$android_sdk_path"
export PATH="$JAVA_HOME/bin:$PATH"
# Add the distribution and instrumentation APKs to the same Gradle invocation as CI.
exec scripts/check-android.sh :app:assembleRelease :app:assembleDebugAndroidTest "$@"

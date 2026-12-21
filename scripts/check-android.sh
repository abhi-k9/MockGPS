#!/usr/bin/env bash
# The Android CI job uses these same tasks. No connected device is needed.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug \
  --dependency-verification=strict --max-workers="${MOCKGPS_GRADLE_WORKERS:-2}" --console=plain "$@"

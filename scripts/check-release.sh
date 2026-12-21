#!/usr/bin/env bash
# Keep the unsigned build identical for tags and full emulator validation.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."

# On the four-core runner Kotlin shares the Gradle heap with lint and R8.
# Use a single invocation so the variants share configuration and dependencies.
exec ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease \
  --dependency-verification=strict --max-workers=4 --console=plain \
  -Pkotlin.compiler.execution.strategy=in-process \
  '-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8' "$@"

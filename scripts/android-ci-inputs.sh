#!/usr/bin/env bash
# Decide whether the checked-out merge tree needs Gradle. The workflow still
# checks shell syntax and runs the Tasker tests independently on every run.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."
inputs=(
  .
  ':(exclude,glob)docs/**/*.md' ':(exclude,top,glob)*.md'
  ':(exclude)tasker/dispatch.js' ':(exclude)scripts/test-tasker-dispatch.cjs'
  ':(exclude)scripts/ci-emulator.sh' ':(exclude)scripts/check-emulator.sh'
  ':(exclude)scripts/sign-release.sh'
)

# Compare the entire change, including every commit in a push. A shallow
# checkout may lack the old tip. Never substitute HEAD^ for a missing push base.
base=''
candidates=()
if [[ "${GITHUB_RUN_ATTEMPT:-1}" == 1 ]]; then
  second_parent=$(git rev-parse --verify --quiet HEAD^2 || true)
  case "$GITHUB_EVENT_NAME" in
    pull_request)
      if [[ -n "$second_parent" ]]; then
        base=$(git rev-parse --verify --quiet HEAD^1 || true)
      fi
      candidates=("${EVENT_BEFORE:-}" "$second_parent") ;;
    push)
      base=${EVENT_BEFORE:-}
      candidates=("$second_parent" "$(git rev-parse HEAD)") ;;
  esac
fi
if [[ "$base" =~ ^[0-9a-f]{40}$ ]] && git cat-file -e "$base^{commit}" 2>/dev/null &&
    git diff --quiet --no-ext-diff "$base" HEAD -- "${inputs[@]}"; then
  echo 'No Android inputs changed. Skipping Gradle.'
  echo 'skip=unchanged' >> "$GITHUB_OUTPUT"
  # This run has no evidence of a successful build. Do not publish a digest.
  exit 0
fi

# Hash tracked paths, modes and blob IDs. Manual runs and reruns always
# build, but can supply evidence for a later fast-forward or PR merge.
digest=$(git ls-files --stage -z -- "${inputs[@]}" | git hash-object --stdin)
echo "digest=$digest" >> "$GITHUB_OUTPUT"

# Look for a marker in a successful build job, never a skipped step or an
# artifact. Missing metadata or an unavailable API falls back to a fresh build.
has_verified_inputs() {
  timeout 10 gh api "$api/runs/$1/jobs" --jq '
    .jobs[] | select(.conclusion == "success" and (.name == "check" or .name == "JVM, lint, release and Tasker"))
    | .steps[] | select(.conclusion == "success") | .name' \
    | grep -Fx "Verified Android inputs $digest"
}

# Check the latest success per workflow. A newer focused emulator run must
# not hide a regular Android check. PR merge trees can differ for the same SHA.
for prior in "${candidates[@]}"; do
  [[ "$prior" =~ ^[0-9a-f]{40}$ ]] || continue
  api="repos/$GITHUB_REPOSITORY/actions"
  runs=$(timeout 10 gh api "$api/runs?head_sha=$prior&status=success" --jq '
    .workflow_runs | map(select(
      .head_repository.full_name == .repository.full_name and
      ((.path == ".github/workflows/android.yml" and (.event == "pull_request" or .event == "workflow_dispatch")) or
       (.path == ".github/workflows/emulator.yml" and .event == "workflow_dispatch"))
    )) | unique_by(.path) | .[].id') || continue
  while read -r run; do
    if [[ "$run" =~ ^[0-9]+$ ]] && has_verified_inputs "$run"; then
      echo "Identical inputs passed in Android run $run. Skipping Gradle."
      echo 'skip=verified' >> "$GITHUB_OUTPUT"
      exit 0
    fi
  done <<< "$runs"
done

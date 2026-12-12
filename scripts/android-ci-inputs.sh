#!/usr/bin/env bash
# Called immediately after checkout. Compare the actual PR merge tree, not a branch
# name or commit message. Include tracked paths, modes and blob IDs except prose.
set -euo pipefail
cd "$(dirname -- "${BASH_SOURCE[0]}")/.."
digest=$(git ls-files --stage -z -- . ':(exclude,glob)docs/**/*.md' ':(exclude,top,glob)*.md' | git hash-object --stdin)
echo "digest=$digest" >> "$GITHUB_OUTPUT"

# Only consider the preceding PR revision or the second parent of a real merge.
# Direct pushes, manual checks and first PR builds always run the full suite.
[[ "${GITHUB_RUN_ATTEMPT:-1}" == 1 ]] || exit 0
case "$GITHUB_EVENT_NAME" in
  pull_request) prior=${PR_BEFORE:-} ;;
  push) prior=$(git rev-parse --verify --quiet HEAD^2) || exit 0 ;;
  *) exit 0 ;;
esac
[[ "$prior" =~ ^[0-9a-f]{40}$ ]] || exit 0

# Read only GitHub's successful job metadata. Never restore code, APKs or caches
# from a PR. If metadata is missing, stale or inaccessible, rebuild normally.
api="repos/$GITHUB_REPOSITORY/actions"
run=$(gh api "$api/workflows/android.yml/runs?event=pull_request&head_sha=$prior&status=success" \
  --jq '.workflow_runs | map(select(.head_repository.full_name == .repository.full_name)) | first | .id // empty') || exit 0
[[ "$run" =~ ^[0-9]+$ ]] || exit 0
if gh api "$api/runs/$run/jobs" \
    --jq '.jobs[] | select(.conclusion == "success") | .steps[] | select(.conclusion == "success") | .name' \
    | grep -Fx "Verified Android inputs $digest"; then
  echo "Identical inputs passed in PR run $run. Skipping Gradle."
  echo "reused=true" >> "$GITHUB_OUTPUT"
fi

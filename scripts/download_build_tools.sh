#!/usr/bin/env bash
# Builds everything a release uploads, without uploading it, so that Gradle has every build tool before the upload starts.
# Retries only when a Maven server answers 429 Too Many Requests.
set -euo pipefail

log="$(mktemp)"
trap 'rm -f "${log}"' EXIT

for wait_seconds in ${RETRY_WAITS:-60 120 240} none; do
  if ./gradlew --no-daemon publishAllPublicationsToLocalRepository 2>&1 | tee "${log}"; then
    exit 0
  fi
  if ! grep -q "status code 429" "${log}"; then
    echo "::error::The build failed, and not because of Maven's download limit. Nothing was uploaded."
    exit 1
  fi
  if [ "${wait_seconds}" != none ]; then
    echo "::warning::Maven refused a download with 429 Too Many Requests. Trying again in ${wait_seconds} seconds."
    sleep "${wait_seconds}"
  fi
done
echo "::error::Maven still refuses downloads with 429 Too Many Requests. Nothing was uploaded: rerun this job later."
exit 1

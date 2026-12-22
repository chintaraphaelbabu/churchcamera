#!/usr/bin/env bash
set -euo pipefail

tracked_files="$(git ls-files)"
for forbidden in \
  'graphify-out/' \
  'android-webcam-bridge/app/release/' \
  'local.properties' \
  '.p12' \
  '.pem' \
  '.key'; do
  if grep -Fqi "$forbidden" <<<"$tracked_files"; then
    echo "forbidden tracked artifact pattern: $forbidden" >&2
    exit 1
  fi
done

if git grep -n -E 'C:\\\\Users\\\\|/home/[A-Za-z0-9_.-]+/' -- ':!graphify-out/**' >/dev/null; then
  echo "machine-specific filesystem path found in tracked source" >&2
  exit 1
fi

echo "repository hygiene checks passed"

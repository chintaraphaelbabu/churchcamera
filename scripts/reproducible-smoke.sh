#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"

command -v node >/dev/null || { echo "node is required" >&2; exit 1; }
command -v npm >/dev/null || { echo "npm is required" >&2; exit 1; }
command -v java >/dev/null || { echo "java is required" >&2; exit 1; }

node --version
npm --version
java -version

(
  cd obs-relay
  npm ci
  npm run lint
  npm test
  npm audit --omit=dev --audit-level=high
)

(
  cd android-webcam-bridge
  chmod +x gradlew
  ./gradlew ktlintTestSourceSetCheck lintDebug testDebugUnitTest assembleDebug --no-daemon
)

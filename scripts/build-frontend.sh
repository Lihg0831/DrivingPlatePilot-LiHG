#!/usr/bin/env bash
# Reproducible frontend install, test, and build script (SPEC-02B FR-2B-08 / AC-2B-08).
# Installs locked dependencies, runs unit tests, builds Vite dist, and copies it to artifacts/frontend-dist/.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
FRONTEND_DIR="${REPO_ROOT}/vue"
ARTIFACTS_DIR="${REPO_ROOT}/artifacts"
TARGET_DIST="${ARTIFACTS_DIR}/frontend-dist"

echo "[build-frontend] Installing dependencies (npm ci)..."
(
  cd "${FRONTEND_DIR}"
  npm ci
)

echo "[build-frontend] Running frontend tests (npm run test)..."
(
  cd "${FRONTEND_DIR}"
  npm run test
)

echo "[build-frontend] Building production bundle (npm run build)..."
(
  cd "${FRONTEND_DIR}"
  npm run build
)

if [[ ! -f "${FRONTEND_DIR}/dist/index.html" ]]; then
  echo "ERROR: frontend build output missing vue/dist/index.html." >&2
  exit 1
fi

rm -rf "${TARGET_DIST}"
mkdir -p "${TARGET_DIST}"
cp -R "${FRONTEND_DIR}/dist/." "${TARGET_DIST}/"

echo "[build-frontend] Artifact ready: artifacts/frontend-dist/"

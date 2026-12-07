#!/usr/bin/env bash
# End-to-end reproducible build script (SPEC-02B FR-2B-08 / AC-2B-08).
# Runs backend build followed by frontend build; stops immediately on any failure.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "[build-all] Starting full build (backend -> frontend)..."
"${SCRIPT_DIR}/build-backend.sh"
"${SCRIPT_DIR}/build-frontend.sh"
echo "[build-all] Build succeeded. Artifacts:"
echo "  - artifacts/backend.jar"
echo "  - artifacts/frontend-dist/"

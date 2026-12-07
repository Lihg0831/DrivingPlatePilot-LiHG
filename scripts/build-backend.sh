#!/usr/bin/env bash
# Reproducible backend test and package script (SPEC-02B FR-2B-08 / AC-2B-08).
# Runs Maven unit/integration tests, packages the Spring Boot jar, and copies it to artifacts/backend.jar.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
BACKEND_DIR="${REPO_ROOT}/springboot"
ARTIFACTS_DIR="${REPO_ROOT}/artifacts"

echo "[build-backend] Running backend tests (mvn -B test)..."
(
  cd "${BACKEND_DIR}"
  mvn -B test
)

echo "[build-backend] Packaging backend jar (mvn -B package -DskipTests)..."
(
  cd "${BACKEND_DIR}"
  mvn -B package -DskipTests
)

jar_candidates=()
for candidate in "${BACKEND_DIR}/target/"*.jar; do
  [[ -f "${candidate}" ]] || continue
  case "${candidate}" in
    *.original|*-sources.jar|*-javadoc.jar) continue ;;
  esac
  jar_candidates+=("${candidate}")
done

if [[ ${#jar_candidates[@]} -ne 1 ]]; then
  echo "ERROR: expected exactly 1 runnable backend jar in springboot/target, found ${#jar_candidates[@]}." >&2
  exit 1
fi

mkdir -p "${ARTIFACTS_DIR}"
cp "${jar_candidates[0]}" "${ARTIFACTS_DIR}/backend.jar"

echo "[build-backend] Artifact ready: artifacts/backend.jar"

#!/usr/bin/env bash
# Pre-startup environment variable validation script (SPEC-02B FR-2B-03 / §7.3).
# Verifies required variables are present and non-empty WITHOUT printing any values.
#
# Usage:
#   ./scripts/check-env.sh [--mode deploy|local] [--env-file <path>]
#   ./scripts/check-env.sh <env-file>

set -euo pipefail

MODE="deploy"
ENV_FILE=""

usage() {
  cat <<'EOF' >&2
Usage: scripts/check-env.sh [--mode deploy|local] [--env-file <path>]

Options:
  --mode deploy|local   Validation profile (default: deploy)
  --env-file <path>     Optional .env file to check in addition to process environment
  -h, --help            Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --mode)
      if [[ $# -lt 2 ]]; then
        echo "ERROR: --mode requires a value (deploy or local)." >&2
        exit 2
      fi
      MODE="$2"
      shift 2
      ;;
    --env-file)
      if [[ $# -lt 2 ]]; then
        echo "ERROR: --env-file requires a file path." >&2
        exit 2
      fi
      ENV_FILE="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    -*)
      echo "ERROR: unknown option: $1" >&2
      usage
      exit 2
      ;;
    *)
      if [[ -z "$ENV_FILE" ]]; then
        ENV_FILE="$1"
        shift
      else
        echo "ERROR: unexpected argument: $1" >&2
        usage
        exit 2
      fi
      ;;
  esac
done

if [[ "$MODE" != "deploy" && "$MODE" != "local" ]]; then
  echo "ERROR: invalid --mode '$MODE' (expected 'deploy' or 'local')." >&2
  exit 2
fi

if [[ -n "$ENV_FILE" && ! -f "$ENV_FILE" ]]; then
  echo "ERROR: env file not found: $ENV_FILE" >&2
  exit 1
fi

# Reads a variable value from process env (precedence) or ENV_FILE without ever printing it.
get_var_value() {
  local name="$1"
  local val="${!name:-}"
  if [[ -n "${val//[[:space:]]/}" ]]; then
    printf '%s' "$val"
    return 0
  fi

  if [[ -n "$ENV_FILE" ]]; then
    local line key raw found=""
    while IFS= read -r line || [[ -n "$line" ]]; do
      line="${line%$'\r'}"
      [[ -z "${line//[[:space:]]/}" ]] && continue
      [[ "$line" =~ ^[[:space:]]*# ]] && continue
      [[ "$line" != *=* ]] && continue

      key="${line%%=*}"
      key="${key#export }"
      key="${key//[[:space:]]/}"
      if [[ "$key" == "$name" ]]; then
        raw="${line#*=}"
        raw="${raw#"${raw%%[![:space:]]*}"}"
        raw="${raw%"${raw##*[![:space:]]}"}"
        if [[ ${#raw} -ge 2 ]]; then
          if [[ ( "${raw:0:1}" == '"' && "${raw: -1}" == '"' ) || ( "${raw:0:1}" == "'" && "${raw: -1}" == "'" ) ]]; then
            raw="${raw:1:${#raw}-2}"
          fi
        fi
        found="$raw"
      fi
    done < "$ENV_FILE"
    printf '%s' "$found"
  fi
}

is_present() {
  local name="$1"
  local val
  val="$(get_var_value "$name")"
  [[ -n "${val//[[:space:]]/}" ]]
}

if [[ "$MODE" == "deploy" ]]; then
  REQUIRED_VARS=(
    MYSQL_DATABASE
    MYSQL_APP_USER
    MYSQL_ROOT_PASSWORD
    MYSQL_APP_PASSWORD
    REDIS_PASSWORD
    JWT_SECRET
    DASHSCOPE_API_KEY
  )
else
  REQUIRED_VARS=(
    SPRING_DATASOURCE_URL
    SPRING_DATASOURCE_USERNAME
    SPRING_DATASOURCE_PASSWORD
    JWT_SECRET
    DASHSCOPE_API_KEY
  )
fi

model_config_flag="$(get_var_value "AI_AGENT_MODEL_CONFIG_ENABLED" | tr '[:upper:]' '[:lower:]')"
if [[ "$model_config_flag" == "true" ]]; then
  REQUIRED_VARS+=(AI_AGENT_CONFIG_MASTER_KEY)
fi

MISSING_VARS=()
for var in "${REQUIRED_VARS[@]}"; do
  if ! is_present "$var"; then
    MISSING_VARS+=("$var")
  fi
done

if [[ ${#MISSING_VARS[@]} -gt 0 ]]; then
  echo "ERROR: missing required environment variables (mode=${MODE}):" >&2
  for var in "${MISSING_VARS[@]}"; do
    echo "  - ${var}" >&2
  done
  echo "Please configure these variables before starting the service (values are intentionally not printed)." >&2
  exit 1
fi

echo "OK: all ${#REQUIRED_VARS[@]} required environment variables are set (mode=${MODE})."

#!/usr/bin/env bash
# 驾考一点通 — MySQL 加密备份隔离恢复演练脚本（OPT-05）
# 校验 SHA-256 -> 解密解压 -> 导入临时隔离库 -> 输出全表行数与 Flyway 版本核验报告。

set -euo pipefail

MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-root}"
MYSQL_PASSWORD="${MYSQL_PASSWORD:-}"
BACKUP_ENCRYPTION_KEY="${BACKUP_ENCRYPTION_KEY:-}"
KEEP_DB="false"
DRILL_DB=""
BACKUP_FILE=""

usage() {
  cat <<'EOF' >&2
Usage: scripts/ops/mysql-restore-drill.sh <backup-file.sql.gz.enc> [--drill-db <name>] [--keep-db]

Required environment variables:
  BACKUP_ENCRYPTION_KEY   Passphrase used when encrypting the backup (never logged)

Options:
  --drill-db <name>       Override temporary isolated database name
  --keep-db               Keep temporary database after report (default: auto-drop)
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --keep-db)
      KEEP_DB="true"
      shift
      ;;
    --drill-db)
      if [[ $# -lt 2 ]]; then
        echo "ERROR: --drill-db requires a database name." >&2
        exit 2
      fi
      DRILL_DB="$2"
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
      if [[ -z "$BACKUP_FILE" ]]; then
        BACKUP_FILE="$1"
        shift
      else
        echo "ERROR: unexpected argument: $1" >&2
        usage
        exit 2
      fi
      ;;
  esac
done

if [[ -z "$BACKUP_FILE" || ! -f "$BACKUP_FILE" ]]; then
  echo "ERROR: encrypted backup file not found: ${BACKUP_FILE:-<empty>}" >&2
  exit 1
fi

SHA_FILE="${BACKUP_FILE}.sha256"
if [[ ! -f "$SHA_FILE" ]]; then
  echo "ERROR: checksum file not found: ${SHA_FILE}" >&2
  exit 1
fi

if [[ -z "${BACKUP_ENCRYPTION_KEY//[[:space:]]/}" ]]; then
  echo "ERROR: BACKUP_ENCRYPTION_KEY must be set and non-empty." >&2
  exit 1
fi

for cmd in mysql gunzip openssl; do
  if ! command -v "$cmd" >/dev/null 2>&1; then
    echo "ERROR: required command not found: $cmd" >&2
    exit 1
  fi
done

verify_sha256_file() {
  local dir base
  dir="$(dirname "$BACKUP_FILE")"
  base="$(basename "$BACKUP_FILE")"
  if command -v sha256sum >/dev/null 2>&1; then
    (cd "$dir" && sha256sum -c "${base}.sha256" >/dev/null)
  elif command -v shasum >/dev/null 2>&1; then
    (cd "$dir" && shasum -a 256 -c "${base}.sha256" >/dev/null)
  else
    echo "ERROR: sha256sum or shasum is required." >&2
    exit 1
  fi
}

verify_sha256_file
echo "OK: SHA-256 checksum verified for ${BACKUP_FILE}"

if [[ -z "$DRILL_DB" ]]; then
  DRILL_DB="ydt_restore_drill_$(date +%Y%m%d%H%M%S)"
fi

if [[ ! "$DRILL_DB" =~ ^[a-zA-Z0-9_]+$ ]]; then
  echo "ERROR: invalid drill database name: $DRILL_DB" >&2
  exit 1
fi

export MYSQL_PWD="${MYSQL_PASSWORD}"
export BACKUP_ENCRYPTION_KEY

cleanup_drill_db() {
  if [[ "$KEEP_DB" != "true" ]]; then
    mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" -e "DROP DATABASE IF EXISTS \`${DRILL_DB}\`;" >/dev/null 2>&1 || true
  fi
}
trap cleanup_drill_db EXIT

mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" \
  -e "DROP DATABASE IF EXISTS \`${DRILL_DB}\`; CREATE DATABASE \`${DRILL_DB}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

openssl enc -d -aes-256-cbc -pbkdf2 -pass env:BACKUP_ENCRYPTION_KEY -in "$BACKUP_FILE" \
  | gunzip -c \
  | mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" "${DRILL_DB}"

echo "=== Restore Drill Verification Report (${DRILL_DB}) ==="
echo "--- 1. Table Row Counts ---"
mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" -N -B "${DRILL_DB}" -e "
  SELECT table_name FROM information_schema.tables
  WHERE table_schema = '${DRILL_DB}' AND table_type = 'BASE TABLE'
  ORDER BY table_name;
" | while IFS= read -r tbl; do
  tbl="${tbl%$'\r'}"
  [[ -z "$tbl" ]] && continue
  cnt="$(mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" -N -B "${DRILL_DB}" -e "SELECT COUNT(*) FROM \`${tbl}\`;")"
  cnt="${cnt%$'\r'}"
  printf "  %-40s %s\n" "$tbl" "$cnt"
done

echo "--- 2. Flyway Schema History ---"
has_flyway="$(mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" -N -B -e "
  SELECT COUNT(*) FROM information_schema.tables
  WHERE table_schema = '${DRILL_DB}' AND table_name = 'flyway_schema_history';
")"
has_flyway="${has_flyway%$'\r'}"

if [[ "$has_flyway" -gt 0 ]]; then
  mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" -u"${MYSQL_USER}" -t "${DRILL_DB}" -e "
    SELECT COUNT(*) AS total_migrations,
           SUM(CASE WHEN success = 1 THEN 1 ELSE 0 END) AS succeeded,
           SUM(CASE WHEN success = 0 THEN 1 ELSE 0 END) AS failed,
           MAX(installed_rank) AS latest_rank
    FROM flyway_schema_history;
    SELECT version, description, type, checksum, success, installed_on
    FROM flyway_schema_history
    ORDER BY installed_rank DESC
    LIMIT 5;
  "
else
  echo "  WARN: flyway_schema_history table not present in restored dump."
fi

if [[ "$KEEP_DB" == "true" ]]; then
  echo "OK: Restore drill finished; isolated DB '${DRILL_DB}' retained (--keep-db)."
else
  echo "OK: Restore drill finished and isolated DB '${DRILL_DB}' cleaned up."
fi

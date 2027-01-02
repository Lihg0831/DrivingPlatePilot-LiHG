#!/usr/bin/env bash
# 驾考一点通 — MySQL 逻辑备份、AES-256 加密、SHA-256 校验与可选 S3/MinIO 上传脚本（OPT-05）
# 严禁打印任何数据库口令或加密密钥。

set -euo pipefail

MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-root}"
MYSQL_PASSWORD="${MYSQL_PASSWORD:-}"
MYSQL_DATABASE="${MYSQL_DATABASE:-jiakao_yidiantong}"
BACKUP_ENCRYPTION_KEY="${BACKUP_ENCRYPTION_KEY:-}"
BACKUP_LOCAL_DIR="${BACKUP_LOCAL_DIR:-./backups/mysql}"
S3_BUCKET="${S3_BUCKET:-}"
S3_ENDPOINT="${S3_ENDPOINT:-}"
S3_PREFIX="${S3_PREFIX:-mysql-backups}"
DAILY_RETENTION_DAYS="${DAILY_RETENTION_DAYS:-14}"
MONTHLY_RETENTION_DAYS="${MONTHLY_RETENTION_DAYS:-180}"
FORCE_MONTHLY="${FORCE_MONTHLY:-false}"

usage() {
  cat <<'EOF' >&2
Usage: scripts/ops/mysql-backup.sh [--monthly]

Required environment variables:
  BACKUP_ENCRYPTION_KEY   Passphrase for OpenSSL AES-256-CBC PBKDF2 encryption (never logged)

Optional environment variables:
  MYSQL_HOST              Default: 127.0.0.1
  MYSQL_PORT              Default: 3306
  MYSQL_USER              Default: root
  MYSQL_PASSWORD          Passed via MYSQL_PWD (never via CLI args)
  MYSQL_DATABASE          Default: jiakao_yidiantong
  BACKUP_LOCAL_DIR        Default: ./backups/mysql
  S3_BUCKET               Optional S3/MinIO bucket for offsite upload
  S3_ENDPOINT             Optional S3/MinIO endpoint URL
  S3_PREFIX               Default: mysql-backups
  DAILY_RETENTION_DAYS    Default: 14
  MONTHLY_RETENTION_DAYS  Default: 180
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --monthly)
      FORCE_MONTHLY="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "ERROR: unknown argument: $1" >&2
      usage
      exit 2
      ;;
  esac
done

if [[ -z "${BACKUP_ENCRYPTION_KEY//[[:space:]]/}" ]]; then
  echo "ERROR: BACKUP_ENCRYPTION_KEY must be set and non-empty." >&2
  exit 1
fi

for cmd in mysqldump gzip openssl; do
  if ! command -v "$cmd" >/dev/null 2>&1; then
    echo "ERROR: required command not found: $cmd" >&2
    exit 1
  fi
done

compute_sha256_file() {
  local target_file="$1"
  local dir base
  dir="$(dirname "$target_file")"
  base="$(basename "$target_file")"
  if command -v sha256sum >/dev/null 2>&1; then
    (cd "$dir" && sha256sum "$base" > "${base}.sha256")
  elif command -v shasum >/dev/null 2>&1; then
    (cd "$dir" && shasum -a 256 "$base" > "${base}.sha256")
  else
    echo "ERROR: sha256sum or shasum is required." >&2
    exit 1
  fi
}

upload_to_s3_if_configured() {
  local file_path="$1"
  local remote_subpath="$2"
  [[ -z "${S3_BUCKET//[[:space:]]/}" ]] && return 0

  if command -v aws >/dev/null 2>&1; then
    local aws_endpoint_args=()
    if [[ -n "${S3_ENDPOINT//[[:space:]]/}" ]]; then
      aws_endpoint_args=(--endpoint-url "$S3_ENDPOINT")
    fi
    local aws_args=("${aws_endpoint_args[@]}" s3 cp "$file_path" "s3://${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}")
    local aws_sha_args=("${aws_endpoint_args[@]}" s3 cp "${file_path}.sha256" "s3://${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}.sha256")
    aws "${aws_args[@]}" >/dev/null
    aws "${aws_sha_args[@]}" >/dev/null
    echo "Uploaded encrypted backup and checksum to s3://${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}"
  elif command -v mc >/dev/null 2>&1; then
    mc cp "$file_path" "${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}" >/dev/null
    mc cp "${file_path}.sha256" "${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}.sha256" >/dev/null
    echo "Uploaded encrypted backup and checksum via MinIO client to ${S3_BUCKET}/${S3_PREFIX}/${remote_subpath}"
  else
    echo "WARN: S3_BUCKET is set but neither 'aws' nor 'mc' CLI is installed; retained locally." >&2
  fi
}

DAILY_DIR="${BACKUP_LOCAL_DIR}/daily"
MONTHLY_DIR="${BACKUP_LOCAL_DIR}/monthly"
mkdir -p "$DAILY_DIR" "$MONTHLY_DIR"

TIMESTAMP="$(date +%Y%m%d-%H%M%S)"
DAY_OF_MONTH="$(date +%d)"
ARCHIVE_NAME="${MYSQL_DATABASE}-${TIMESTAMP}.sql.gz.enc"
DAILY_FILE="${DAILY_DIR}/${ARCHIVE_NAME}"
TMP_FILE="${DAILY_FILE}.tmp"

cleanup_tmp() {
  rm -f "$TMP_FILE"
}
trap cleanup_tmp EXIT

export MYSQL_PWD="${MYSQL_PASSWORD}"
export BACKUP_ENCRYPTION_KEY

mysqldump \
  -h"${MYSQL_HOST}" \
  -P"${MYSQL_PORT}" \
  -u"${MYSQL_USER}" \
  --single-transaction \
  --routines \
  --triggers \
  --set-gtid-purged=OFF \
  --default-character-set=utf8mb4 \
  "${MYSQL_DATABASE}" \
  | gzip -c \
  | openssl enc -aes-256-cbc -pbkdf2 -salt -pass env:BACKUP_ENCRYPTION_KEY -out "$TMP_FILE"

mv "$TMP_FILE" "$DAILY_FILE"
chmod 600 "$DAILY_FILE"
compute_sha256_file "$DAILY_FILE"
chmod 600 "${DAILY_FILE}.sha256"

upload_to_s3_if_configured "$DAILY_FILE" "daily/${ARCHIVE_NAME}"

MONTHLY_CREATED="false"
if [[ "$DAY_OF_MONTH" == "01" || "$FORCE_MONTHLY" == "true" ]]; then
  MONTHLY_FILE="${MONTHLY_DIR}/${ARCHIVE_NAME}"
  cp "$DAILY_FILE" "$MONTHLY_FILE"
  chmod 600 "$MONTHLY_FILE"
  compute_sha256_file "$MONTHLY_FILE"
  chmod 600 "${MONTHLY_FILE}.sha256"
  upload_to_s3_if_configured "$MONTHLY_FILE" "monthly/${ARCHIVE_NAME}"
  MONTHLY_CREATED="true"
fi

# 保留策略：近 14 天日备 + 近 6 个月（180 天）月备
find "$DAILY_DIR" -maxdepth 1 -type f \( -name "*.sql.gz.enc" -o -name "*.sql.gz.enc.sha256" \) -mtime +"${DAILY_RETENTION_DAYS}" -delete
find "$MONTHLY_DIR" -maxdepth 1 -type f \( -name "*.sql.gz.enc" -o -name "*.sql.gz.enc.sha256" \) -mtime +"${MONTHLY_RETENTION_DAYS}" -delete

FILE_BYTES="$(wc -c < "$DAILY_FILE" | tr -d '[:space:]')"
SHA_PREFIX="$(cut -c1-12 < "${DAILY_FILE}.sha256")"
echo "OK: MySQL backup completed -> ${DAILY_FILE} (${FILE_BYTES} bytes, sha256:${SHA_PREFIX}..., monthly=${MONTHLY_CREATED})"

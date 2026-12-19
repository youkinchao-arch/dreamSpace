#!/usr/bin/env bash
set -euo pipefail

# Create a permission-restricted (0600) PostgreSQL custom format archive.
# The script never writes to the source database. A manifest is published last,
# so a manifest always represents a complete archive and checksum sidecar.
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/.runtime/backups/postgres}"
DATABASE_NAME="${PGDATABASE:-${DATABASE_NAME:-dreamspace_dev}}"
DATABASE_HOST="${PGHOST:-${DATABASE_HOST:-127.0.0.1}}"
DATABASE_PORT="${PGPORT:-${DATABASE_PORT:-5432}}"
DATABASE_USER="${PGUSER:-${DATABASE_USERNAME:-wing}}"
BACKUP_MIN_FREE_BYTES="${BACKUP_MIN_FREE_BYTES:-104857600}"
BACKUP_MIN_FREE_PERCENT="${BACKUP_MIN_FREE_PERCENT:-5}"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
ARCHIVE_PATH="$BACKUP_DIR/${DATABASE_NAME}-${TIMESTAMP}.dump"
CHECKSUM_PATH="$ARCHIVE_PATH.sha256"
MANIFEST_PATH="$ARCHIVE_PATH.manifest"
TEMP_SUFFIX=".tmp.$$"
TEMP_ARCHIVE="${ARCHIVE_PATH}${TEMP_SUFFIX}"
TEMP_CHECKSUM="${CHECKSUM_PATH}${TEMP_SUFFIX}"
TEMP_MANIFEST="${MANIFEST_PATH}${TEMP_SUFFIX}"

cleanup() {
  rm -f "$TEMP_ARCHIVE" "$TEMP_CHECKSUM" "$TEMP_MANIFEST"
}
trap cleanup EXIT
umask 077

if [[ ! "$DATABASE_NAME" =~ ^[A-Za-z0-9_.-]+$ ]]; then
  echo '错误：DATABASE_NAME 只能包含字母、数字、点、下划线和短横线' >&2
  exit 2
fi
if ! [[ "$BACKUP_MIN_FREE_BYTES" =~ ^[0-9]+$ && "$BACKUP_MIN_FREE_PERCENT" =~ ^[0-9]+$ ]]; then
  echo '错误：BACKUP_MIN_FREE_BYTES/BACKUP_MIN_FREE_PERCENT 必须是非负整数' >&2
  exit 2
fi
mkdir -p "$BACKUP_DIR"
if [[ ! -d "$BACKUP_DIR" || ! -w "$BACKUP_DIR" ]]; then
  echo "错误：备份目录不可写：$BACKUP_DIR" >&2
  exit 1
fi

command -v pg_dump >/dev/null || { echo '错误：未找到 pg_dump' >&2; exit 1; }
command -v pg_restore >/dev/null || { echo '错误：未找到 pg_restore' >&2; exit 1; }
command -v shasum >/dev/null || { echo '错误：未找到 shasum' >&2; exit 1; }

if [[ -e "$ARCHIVE_PATH" || -e "$CHECKSUM_PATH" || -e "$MANIFEST_PATH" ]]; then
  echo "错误：备份目标已存在：$ARCHIVE_PATH" >&2
  exit 1
fi

# Refuse to start when the backup filesystem is close to full. df reports
# available 1K blocks on macOS and Linux with -Pk.
DF_LINE="$(df -Pk "$BACKUP_DIR" | tail -n 1)"
AVAILABLE_KB="$(awk '{print $4}' <<<"$DF_LINE")"
AVAILABLE_PERCENT="$(awk '{gsub(/%/, "", $5); print 100 - $5}' <<<"$DF_LINE")"
if ! [[ "$AVAILABLE_KB" =~ ^[0-9]+$ && "$AVAILABLE_PERCENT" =~ ^[0-9]+$ ]]; then
  echo "错误：无法读取备份目录磁盘空间：$BACKUP_DIR" >&2
  exit 1
fi
AVAILABLE_BYTES=$((AVAILABLE_KB * 1024))
if (( AVAILABLE_BYTES < BACKUP_MIN_FREE_BYTES || AVAILABLE_PERCENT < BACKUP_MIN_FREE_PERCENT )); then
  echo "错误：备份目录可用空间不足（可用=${AVAILABLE_BYTES}字节/${AVAILABLE_PERCENT}%）" >&2
  exit 1
fi

pg_dump \
  --host="$DATABASE_HOST" \
  --port="$DATABASE_PORT" \
  --username="$DATABASE_USER" \
  --dbname="$DATABASE_NAME" \
  --format=custom \
  --no-owner \
  --no-privileges \
  --file="$TEMP_ARCHIVE"

# Validate the archive catalog before exposing it as a completed backup.
pg_restore --list "$TEMP_ARCHIVE" >/dev/null
ARCHIVE_SHA256="$(shasum -a 256 "$TEMP_ARCHIVE" | awk '{print $1}')"
ARCHIVE_SIZE_BYTES="$(wc -c < "$TEMP_ARCHIVE" | tr -d '[:space:]')"
PG_DUMP_VERSION="$(pg_dump --version | tr '\n' ' ' | sed 's/[[:space:]]*$//')"

# The checksum keeps the historical shasum -c format for compatibility.
printf '%s  %s\n' "$ARCHIVE_SHA256" "$(basename "$ARCHIVE_PATH")" > "$TEMP_CHECKSUM"
cat > "$TEMP_MANIFEST" <<MANIFEST
format_version=1
archive_file=$(basename "$ARCHIVE_PATH")
created_at_utc=$TIMESTAMP
database_name=$DATABASE_NAME
database_host=$DATABASE_HOST
database_port=$DATABASE_PORT
database_user=$DATABASE_USER
archive_size_bytes=$ARCHIVE_SIZE_BYTES
sha256=$ARCHIVE_SHA256
pg_dump_version=$PG_DUMP_VERSION
MANIFEST

# Publish the archive and sidecars only after all validation has succeeded.
mv "$TEMP_ARCHIVE" "$ARCHIVE_PATH"
mv "$TEMP_CHECKSUM" "$CHECKSUM_PATH"
mv "$TEMP_MANIFEST" "$MANIFEST_PATH"
chmod 600 "$ARCHIVE_PATH" "$CHECKSUM_PATH" "$MANIFEST_PATH"

printf '备份完成：%s\n' "$ARCHIVE_PATH"
printf '校验文件：%s\n' "$CHECKSUM_PATH"
printf '备份清单：%s\n' "$MANIFEST_PATH"
printf '归档大小：%s 字节\n' "$ARCHIVE_SIZE_BYTES"
printf 'SHA-256：%s\n' "$ARCHIVE_SHA256"

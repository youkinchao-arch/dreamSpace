#!/usr/bin/env bash
set -euo pipefail

# Restore a supplied archive into a newly created temporary database, compare
# bounded business counts, then remove the temporary database automatically.
ARCHIVE_PATH="${1:-}"
if [[ -z "$ARCHIVE_PATH" || ! -f "$ARCHIVE_PATH" ]]; then
  echo "用法：$0 /path/to/backup.dump" >&2
  exit 2
fi

DATABASE_HOST="${PGHOST:-${DATABASE_HOST:-127.0.0.1}}"
DATABASE_PORT="${PGPORT:-${DATABASE_PORT:-5432}}"
DATABASE_USER="${PGUSER:-${DATABASE_USERNAME:-wing}}"
SOURCE_DATABASE="${PGDATABASE:-${DATABASE_NAME:-dreamspace_dev}}"
TEMP_DATABASE="${RESTORE_TEST_DATABASE:-dreamspace_restore_$(date -u +%Y%m%d%H%M%S)_$$}"

command -v shasum >/dev/null || { echo '错误：未找到 shasum' >&2; exit 1; }
command -v createdb >/dev/null || { echo '错误：未找到 createdb' >&2; exit 1; }
command -v dropdb >/dev/null || { echo '错误：未找到 dropdb' >&2; exit 1; }
command -v pg_restore >/dev/null || { echo '错误：未找到 pg_restore' >&2; exit 1; }
command -v psql >/dev/null || { echo '错误：未找到 psql' >&2; exit 1; }

if [[ "$TEMP_DATABASE" == "$SOURCE_DATABASE" || ! "$TEMP_DATABASE" =~ ^[A-Za-z0-9_]+$ ]]; then
  echo '错误：恢复目标数据库名不安全或等于源库' >&2
  exit 1
fi

if [[ -f "$ARCHIVE_PATH.sha256" ]]; then
  (cd "$(dirname "$ARCHIVE_PATH")" && shasum -a 256 -c "$(basename "$ARCHIVE_PATH").sha256")
fi

MANIFEST_PATH="$ARCHIVE_PATH.manifest"
if [[ -f "$MANIFEST_PATH" ]]; then
  manifest_value() { sed -n "s/^$1=//p" "$MANIFEST_PATH" | head -n 1; }
  actual_sha256="$(shasum -a 256 "$ARCHIVE_PATH" | awk '{print $1}')"
  actual_size_bytes="$(wc -c < "$ARCHIVE_PATH" | tr -d '[:space:]')"
  if [[ "$(manifest_value archive_file)" != "$(basename "$ARCHIVE_PATH")" ||
        "$(manifest_value sha256)" != "$actual_sha256" ||
        "$(manifest_value archive_size_bytes)" != "$actual_size_bytes" ]]; then
    echo "错误：备份清单与归档不一致：$MANIFEST_PATH" >&2
    exit 1
  fi
  echo "备份清单校验通过：$(basename "$MANIFEST_PATH")"
fi

verified_archive_sha256="$(shasum -a 256 "$ARCHIVE_PATH" | awk '{print $1}')"

createdb --host="$DATABASE_HOST" --port="$DATABASE_PORT" --username="$DATABASE_USER" "$TEMP_DATABASE"
evidence_tmp=''
cleanup() {
  [[ -z "$evidence_tmp" ]] || rm -f "$evidence_tmp"
  dropdb --host="$DATABASE_HOST" --port="$DATABASE_PORT" --username="$DATABASE_USER" --if-exists "$TEMP_DATABASE" >/dev/null 2>&1 || true
}
trap cleanup EXIT

pg_restore \
  --host="$DATABASE_HOST" \
  --port="$DATABASE_PORT" \
  --username="$DATABASE_USER" \
  --dbname="$TEMP_DATABASE" \
  --no-owner \
  --no-privileges \
  --exit-on-error \
  "$ARCHIVE_PATH"

source_counts="$(psql --host="$DATABASE_HOST" --port="$DATABASE_PORT" --username="$DATABASE_USER" --dbname="$SOURCE_DATABASE" -Atc \
  "select (select count(*) from generation_tasks)||','||(select count(*) from credit_transactions)||','||(select count(*) from outbox_events)||','||(select count(*) from inbox_events);")"
restored_counts="$(psql --host="$DATABASE_HOST" --port="$DATABASE_PORT" --username="$DATABASE_USER" --dbname="$TEMP_DATABASE" -Atc \
  "select (select count(*) from generation_tasks)||','||(select count(*) from credit_transactions)||','||(select count(*) from outbox_events)||','||(select count(*) from inbox_events);")"

if [[ "$source_counts" != "$restored_counts" ]]; then
  printf '错误：当前源库与归档恢复库核心计数不一致（源库=%s，恢复库=%s）；旧归档可能早于新增业务，不能仅据此断定归档损坏。\n' "$source_counts" "$restored_counts" >&2
  exit 1
fi

# Persist a bounded, non-secret evidence record only after the temporary restore
# and core-count comparison succeed. This is evidence for the read-only admin
# diagnostics; it does not claim production recovery has been validated.
if [[ ! "$source_counts" =~ ^[0-9]+,[0-9]+,[0-9]+,[0-9]+$ ]]; then
  echo '错误：核心计数格式无效，未登记演练证据' >&2
  exit 1
fi
IFS=',' read -r source_generation_tasks source_credit_transactions source_outbox_events source_inbox_events <<< "$source_counts"
IFS=',' read -r restored_generation_tasks restored_credit_transactions restored_outbox_events restored_inbox_events <<< "$restored_counts"
archive_file="$(basename "$ARCHIVE_PATH")"
archive_sha256="$(shasum -a 256 "$ARCHIVE_PATH" | awk '{print $1}')"
if [[ "$archive_sha256" != "$verified_archive_sha256" ]]; then
  echo '错误：演练期间归档发生变化，未登记演练证据' >&2
  exit 1
fi
evidence_path="$(dirname "$ARCHIVE_PATH")/recovery-drill.properties"
umask 077
evidence_tmp="$(mktemp "$(dirname "$ARCHIVE_PATH")/.recovery-drill.XXXXXX")"
cat > "$evidence_tmp" <<EOF
schema_version=1
status=passed
scope=temporary_database
verified_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)
archive_file=$archive_file
archive_sha256=$archive_sha256
source_generation_tasks=$source_generation_tasks
restored_generation_tasks=$restored_generation_tasks
source_credit_transactions=$source_credit_transactions
restored_credit_transactions=$restored_credit_transactions
source_outbox_events=$source_outbox_events
restored_outbox_events=$restored_outbox_events
source_inbox_events=$source_inbox_events
restored_inbox_events=$restored_inbox_events
EOF
chmod 600 "$evidence_tmp"
mv -f "$evidence_tmp" "$evidence_path"

printf '恢复校验通过：源库与临时恢复库核心计数一致（generation_tasks, credit_transactions, outbox_events, inbox_events）\n'
printf '恢复演练证据已登记：%s（仅绑定本次归档，不代表生产恢复验收）\n' "$evidence_path"
printf '临时数据库将在脚本结束时删除：%s\n' "$TEMP_DATABASE"

#!/usr/bin/env bash
set -euo pipefail

# Read-only backup inventory. It never changes the database or backup files.
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/.runtime/backups/postgres}"
DATABASE_NAME="${PGDATABASE:-${DATABASE_NAME:-dreamspace_dev}}"

if [[ ! "$DATABASE_NAME" =~ ^[A-Za-z0-9_.-]+$ ]]; then
  echo '错误：DATABASE_NAME 只能包含字母、数字、点、下划线和短横线' >&2
  exit 2
fi
if [[ ! -d "$BACKUP_DIR" ]]; then
  echo "备份目录不存在：$BACKUP_DIR" >&2
  exit 1
fi
command -v shasum >/dev/null || { echo '错误：未找到 shasum' >&2; exit 1; }

latest=''
complete_count=0
invalid_count=0
total_bytes=0
printf '备份目录：%s\n' "$BACKUP_DIR"
printf '数据库：%s\n' "$DATABASE_NAME"
printf '%-46s %-14s %-10s %s\n' '归档' '状态' '大小(字节)' '清单'

for archive in "$BACKUP_DIR"/${DATABASE_NAME}-*.dump; do
  [[ -f "$archive" ]] || continue
  base="$(basename "$archive")"
  checksum="$archive.sha256"
  manifest="$archive.manifest"
  size="$(wc -c < "$archive" | tr -d '[:space:]')"
  total_bytes=$((total_bytes + size))
  state='完整'
  if [[ ! -f "$checksum" ]]; then
    state='缺少校验'
  elif ! (cd "$BACKUP_DIR" && shasum -a 256 -c "$(basename "$checksum")" >/dev/null 2>&1); then
    state='校验失败'
  elif ! command -v pg_restore >/dev/null || ! pg_restore --list "$archive" >/dev/null 2>&1; then
    state='归档损坏'
  elif [[ -f "$manifest" ]] && {
    manifest_archive="$(sed -n 's/^archive_file=//p' "$manifest" | head -n 1)"
    manifest_sha256="$(sed -n 's/^sha256=//p' "$manifest" | head -n 1)"
    manifest_size_bytes="$(sed -n 's/^archive_size_bytes=//p' "$manifest" | head -n 1)"
    actual_sha256="$(shasum -a 256 "$archive" | awk '{print $1}')"
    [[ "$manifest_archive" != "$base" || "$manifest_sha256" != "$actual_sha256" || "$manifest_size_bytes" != "$size" ]]
  }; then
    state='清单不一致'
  else
    complete_count=$((complete_count + 1))
    latest="$base"
  fi
  if [[ "$state" != '完整' ]]; then invalid_count=$((invalid_count + 1)); fi
  manifest_state='旧清单'
  [[ -f "$manifest" ]] && manifest_state='V1清单'
  printf '%-46s %-14s %-10s %s\n' "$base" "$state" "$size" "$manifest_state"
done

if (( complete_count == 0 )); then
  echo '最近一次成功备份：无'
else
  echo "最近一次成功备份：$latest"
fi
echo "完整备份数量：$complete_count"
echo "异常备份数量：$invalid_count"
echo "归档总大小：$total_bytes 字节"

if (( complete_count == 0 || invalid_count > 0 )); then
  exit 1
fi

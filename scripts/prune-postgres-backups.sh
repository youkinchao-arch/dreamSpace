#!/usr/bin/env bash
set -euo pipefail

# Safe retention cleanup. Dry-run is the default; deletion requires --apply.
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/.runtime/backups/postgres}"
DATABASE_NAME="${PGDATABASE:-${DATABASE_NAME:-dreamspace_dev}}"
RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
MIN_KEEP="${BACKUP_MIN_KEEP:-2}"
MODE='dry-run'

usage() {
  echo "用法：$0 [--dry-run|--apply] [--days N] [--keep N]"
}
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) MODE='dry-run'; shift ;;
    --apply) MODE='apply'; shift ;;
    --days) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; RETENTION_DAYS="$2"; shift 2 ;;
    --keep) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; MIN_KEEP="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "未知参数：$1" >&2; usage >&2; exit 2 ;;
  esac
done

if [[ ! "$DATABASE_NAME" =~ ^[A-Za-z0-9_.-]+$ || ! "$RETENTION_DAYS" =~ ^[0-9]+$ || ! "$MIN_KEEP" =~ ^[0-9]+$ ]]; then
  echo '错误：DATABASE_NAME、保留天数和最少保留数量必须是安全的非负值' >&2
  exit 2
fi
if (( MIN_KEEP < 1 )); then
  echo '错误：最少保留数量必须至少为 1' >&2
  exit 2
fi
if [[ ! -d "$BACKUP_DIR" ]]; then
  echo "备份目录不存在：$BACKUP_DIR" >&2
  exit 1
fi

# The file pattern is deliberately narrow: only this database's timestamped
# custom archives can ever be selected. Sidecars are removed only with owner archive.
mapfile_compat() {
  local archive
  for archive in "$BACKUP_DIR"/${DATABASE_NAME}-*.dump; do
    [[ -f "$archive" ]] || continue
    [[ -f "$archive.sha256" ]] || continue
    printf '%s\t%s\n' "$(stat_mtime "$archive")" "$archive"
  done
}
stat_mtime() {
  if stat -f '%m' "$1" >/dev/null 2>&1; then stat -f '%m' "$1"; else stat -c '%Y' "$1"; fi
}

now="$(date +%s)"
cutoff=$((now - RETENTION_DAYS * 86400))
mapfile_compat | sort -nr > "$BACKUP_DIR/.prune-index.tmp.$$"
cleanup() { rm -f "$BACKUP_DIR/.prune-index.tmp.$$"; }
trap cleanup EXIT

index=0
candidate_count=0
while IFS=$'\t' read -r mtime archive; do
  [[ -n "$archive" ]] || continue
  index=$((index + 1))
  base="$(basename "$archive")"
  if (( index <= MIN_KEEP )); then
    echo "保留（最近第${index}份）：${base}"
    continue
  fi
  if (( mtime >= cutoff )); then
    echo "保留（未超过${RETENTION_DAYS}天）：${base}"
    continue
  fi
  candidate_count=$((candidate_count + 1))
  if [[ "$MODE" == 'apply' ]]; then
    rm -f -- "$archive" "$archive.sha256" "$archive.manifest"
    echo "已清理：${base}（超过${RETENTION_DAYS}天）"
  else
    echo "待清理（dry-run）：${base}（超过${RETENTION_DAYS}天）"
  fi
done < "$BACKUP_DIR/.prune-index.tmp.$$"

if [[ "$MODE" == 'dry-run' ]]; then
  echo "清理模式：dry-run；候选数量：${candidate_count}。需要实际删除时显式传 --apply。"
else
  echo "清理模式：apply；已清理数量：${candidate_count}。"
fi

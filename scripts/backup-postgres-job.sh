#!/usr/bin/env bash
set -euo pipefail

# Scheduler entrypoint for PostgreSQL backup maintenance.
# It is safe by default: retention cleanup runs in dry-run mode unless the
# deployment explicitly sets BACKUP_PRUNE_MODE=apply.
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="${BACKUP_JOB_ROOT:-$(cd "$SCRIPT_DIR/.." && pwd)}"
LOCK_DIR="${BACKUP_JOB_LOCK_DIR:-$ROOT_DIR/.runtime/backups/.job.lock}"
LOG_DIR="${BACKUP_JOB_LOG_DIR:-$ROOT_DIR/.runtime/backups/job-logs}"
PRUNE_MODE="${BACKUP_PRUNE_MODE:-dry-run}"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
LOG_PATH="$LOG_DIR/postgres-backup-$TIMESTAMP.log"

if [[ "$PRUNE_MODE" != 'dry-run' && "$PRUNE_MODE" != 'apply' ]]; then
  echo '错误：BACKUP_PRUNE_MODE 只能是 dry-run 或 apply' >&2
  exit 2
fi
mkdir -p "$LOG_DIR"
umask 077

if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  echo "已有备份作业在运行，拒绝并发执行：$LOCK_DIR" >&2
  exit 3
fi
cleanup() {
  rmdir "$LOCK_DIR" 2>/dev/null || true
}
trap cleanup EXIT

# Keep scheduler output in a private log while still exposing it to the caller.
exec > >(tee -a "$LOG_PATH") 2>&1
printf '备份作业开始：%s\n' "$TIMESTAMP"
printf '清理模式：%s\n' "$PRUNE_MODE"
printf '日志：%s\n' "$LOG_PATH"

# A failed backup or status check stops the job before any cleanup is attempted.
bash "$ROOT_DIR/scripts/backup-postgres.sh"
bash "$ROOT_DIR/scripts/backup-postgres-status.sh"
if [[ "$PRUNE_MODE" == 'apply' ]]; then
  bash "$ROOT_DIR/scripts/prune-postgres-backups.sh" --apply
else
  bash "$ROOT_DIR/scripts/prune-postgres-backups.sh" --dry-run
fi
printf '备份作业完成：%s\n' "$(date -u +%Y%m%dT%H%M%SZ)"

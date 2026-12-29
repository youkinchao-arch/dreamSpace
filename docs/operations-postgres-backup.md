# PostgreSQL 备份运维说明

`backup-postgres.sh` 只读源数据库，归档默认写入项目根目录的 `.runtime/backups/postgres`，不提交到仓库。**恢复演练会在指定实例建库和删库，只在隔离实例执行。** 安装器的 `--backup-confirmed` 仅表示操作者确认，不执行备份或恢复。

## 前置准备

生产运行时显式配置 `PGHOST`、`PGPORT`、`PGDATABASE`、`PGUSER`、`BACKUP_DIR` 和权限受限的 `PGPASSFILE`。不要依赖原工作站的默认数据库。客户端需要与数据库兼容的 pg_dump、pg_restore、psql、createdb、dropdb 和 shasum。演练用账号应能在隔离实例创建临时数据库。先确认恢复目标，避免将自动演练指向生产主机。

## 日常操作

生成备份：

```bash
./scripts/backup-postgres.sh
```

脚本会先检查备份目录可写和可用空间，使用 PostgreSQL custom format 生成归档，执行 `pg_restore --list` 验证归档目录，然后依次生成：

- `*.dump`：custom format 归档；
- `*.dump.sha256`：SHA-256 校验文件；
- `*.dump.manifest`：数据库、时间、大小、校验值和 `pg_dump` 版本清单。

只有归档和校验都完成后才发布清单。默认要求备份文件系统至少有 100 MiB 和 5% 可用空间，可通过 `BACKUP_MIN_FREE_BYTES`、`BACKUP_MIN_FREE_PERCENT` 调整。脚本不会记录数据库密码。

查看备份状态（只读）：

```bash
./scripts/backup-postgres-status.sh
```

状态检查会校验每个归档的 sidecar 和 PostgreSQL 归档目录，并输出最近一次完整备份、异常数量和总大小。历史上没有 manifest 的完整归档会标记为“旧清单”，仍可被校验和恢复。

## 在隔离实例演练恢复

`verify-postgres-backup.sh` 通过**同一个 `PGHOST` 和 `PGPORT`** 查询比对库、创建临时库、恢复并清理临时库。脚本不会自动切换到另一台恢复服务器。请勿沿用生产连接变量。

先将归档、`.sha256` 和 `.manifest` 一并复制到受保护的演练目录。显式指定隔离实例和可建库的演练账号，将 `PGDATABASE` 设为隔离实例中与归档同一时间点的参考库。没有可比的参考库时，应先按恢复方案在隔离环境还原并核对业务基线。先用下列只读命令确认目标，再单独执行演练。

```bash
psql -X -h "${PGHOST:?}" -p "${PGPORT:?}" -U "${PGUSER:?}" -d "${PGDATABASE:?}" \
  -c 'SELECT current_database(), current_user, inet_server_addr(), inet_server_port()'
```

```bash
./scripts/verify-postgres-backup.sh /path/to/backup.dump
```

脚本按随附校验文件和清单验证归档，执行 `pg_restore --exit-on-error`，比较生成任务、点数流水、Outbox 和 Inbox 的行数。通过后在归档目录写入 `recovery-drill.properties`，退出时尝试删除临时库。计数差异也可能来自比对时间点不同。发布前还需核验安装账本、对象存储、共享密钥及配置备份，见[运行和故障恢复](operations/runbook.md#灾难恢复演练)。

## 保留与清理

预览过期备份清理：

```bash
./scripts/prune-postgres-backups.sh --dry-run
```

实际清理必须显式确认：

```bash
./scripts/prune-postgres-backups.sh --apply
```

默认保留 14 天，并至少保留最近 2 份完整归档。可用 `BACKUP_RETENTION_DAYS`、`BACKUP_MIN_KEEP` 或命令行 `--days`、`--keep` 调整。清理脚本只匹配当前 `DATABASE_NAME` 的时间戳 `.dump` 文件，并且要求存在校验文件；只会连同归档的 `.sha256` 和 `.manifest` 一起处理。默认 dry-run 不修改文件。

## 调度边界

当前只提供可审计的脚本，不在开发机内偷偷创建定时任务。生产环境需要由部署平台或操作系统调度器执行备份、状态检查和恢复抽检，并把输出接入现有告警渠道。异地存储、加密、保留周期和调度属于生产门禁，不能用本机演练替代。

## 生产启动前配置预检

上线前可运行以下只读预检：

```bash
SPRING_PROFILES_ACTIVE=prod ./scripts/check-production-config.sh
```

预检只检查环境变量是否存在、格式是否合理，以及是否仍使用开发默认值；不会连接 PostgreSQL、Redis、对象存储或上游模型，也不会写入任何文件或业务数据。生产环境必须由部署平台注入数据库、Redis、对象存储、管理员和用户引导账号配置，密钥值不应写入仓库或脚本参数。预检通过不等于连通性、密钥托管、备份恢复或真实上游验收通过；发布前仍需执行健康检查、备份策略和回滚演练。

## 计划任务入口

`scripts/backup-postgres-job.sh` 是交给 launchd、systemd timer 或容器调度器的串行入口。它按“备份 → 只读状态检查 → 保留清理”的顺序执行；任何备份或状态检查失败都会在清理前退出，并使用锁目录拒绝并发运行。

默认情况下 `BACKUP_PRUNE_MODE=dry-run`，不会删除归档。生产部署明确完成保留策略、告警和恢复演练后，才可把它设置为 `apply`。日志默认写入 `.runtime/backups/job-logs`，权限继承 `umask 077`；调度器应将退出码和日志接入外部告警。该入口不会自动创建系统级定时任务。

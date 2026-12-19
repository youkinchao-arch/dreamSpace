# PostgreSQL 数据库

要求 PostgreSQL 15+、UTF-8 和 pgcrypto。仅 [migrations](migrations) 是执行目录。按整数版本号升序执行 46 个文件，最高 V49。保留版本间隔及 V20 和 V23 的幂等重复列语句。[历史目录](legacy-migrations/README.md) 中的 SQL 不参加迁移。V15 含显式事务边界。

## 隔离测试库

以下步骤只用于新建、可丢弃、没有业务数据和业务表的专用测试库。先设置 `PGHOST`、`PGPORT`、`PGUSER` 和 `PGDATABASE`，密码使用受保护的 libpq 凭据文件。确认连接目标，再在仓库根目录用 Bash 执行。

```bash
set -euo pipefail
: "${PGHOST:?}" "${PGPORT:?}" "${PGUSER:?}" "${PGDATABASE:?}"
psql -X -v ON_ERROR_STOP=1 -c 'SELECT current_database(),current_user,version()'
test "$(psql -XAtc "SELECT count(*) FROM pg_tables WHERE schemaname='public'")" = 0
python3 scripts/create-migration-manifest.py
python3 -c 'import json;print("\n".join(m["path"] for m in json.load(open(".runtime/migration-manifest.json"))["migrations"]))' > .runtime/migrations.list
while IFS= read -r sql; do
  psql -X -q -v ON_ERROR_STOP=1 -f "$sql"
done < .runtime/migrations.list
psql -X -v ON_ERROR_STOP=1 -f database/tests/V1_constraints_test.sql
```

约束测试会创建临时测试数据，核验邮箱唯一、非负余额、任务幂等、实扣上限、单启用模型、主节点唯一和截止时间等约束，最后回滚。不可对生产库运行。

## 现有数据库

不要对已有数据库执行以上循环。先查原有部署记录、版本校验值与实际结构。没有可靠历史时暂停自动升级，安排隔离恢复与比对。旧 SQL 不能依靠文件是否存在判断是否已经应用。迁移失败时保留日志，在独立测试库重演。升级和备份见[运行手册](../docs/operations/runbook.md)。

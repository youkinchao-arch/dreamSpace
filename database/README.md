# PostgreSQL 数据库

要求 PostgreSQL 15+、UTF-8 和 pgcrypto。仅 [migrations](migrations) 是执行目录。按整数版本号升序执行 48 个文件，最高 V51。保留版本间隔及 V20 和 V23 的幂等重复列语句。[历史目录](legacy-migrations/README.md) 中的 SQL 不参加迁移。V15 含显式事务边界。

## 主机安装

新主机由[一键安装器](../docs/operations/deployment.md)自动建表，无需手工运行 SQL。版本化 SQL 之外，安装器另建两个运维表，均不包含业务密钥明文。

| 表 | 作用 |
| --- | --- |
| `dreamspace_schema_history` | 以整数版本为主键，保存文件名、完整 SHA-256 和执行时间。必须与交付清单的已执行前缀逐项一致 |
| `dreamspace_deployment` | 单行登记环境 UUID、管理主机 UUID、共享解密密钥指纹和安装时间，防止误连或重复初始化 |

同一连接上的事务级 advisory lock 串行化迁移。初次执行与登记在同一事务提交，V15 仅在内存去掉已知外层 BEGIN / COMMIT，校验仍使用原文件字节。其他节点只验证。升级需要保持历史 SQL 不变。没有该账本的现有数据库不能直接交给安装器接管。备份必须包含两个运维表，并另行加密保存主机身份文件和配置。

V50 新增任务核对表及调度索引。迁移不会更改任务或账务。升级前尚未结算的待核对任务由授权人员[逐笔核对](../docs/guide/admin.md#处理预占中的任务)。

V51 新增独立 AI 标签模型配置及非敏感审计、默认关闭的标签分析设置、系统标签和生成任务标签关联。它不写入图片生图 `model_endpoints`，不调用外部模型，也不修改既有任务、提示词或账务。标签分析开关在执行器接入前不可开启。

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

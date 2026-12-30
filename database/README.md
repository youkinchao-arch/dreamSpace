# PostgreSQL 数据库

要求 PostgreSQL 15+、UTF-8 和 pgcrypto。仅 [migrations](migrations) 是执行目录。按整数版本号升序执行 55 个文件，最高 V58。保留版本间隔及 V20 和 V23 的幂等重复列语句。[历史目录](legacy-migrations/README.md) 中的 SQL 不参加迁移。V15 含显式事务边界。

## 主机安装

新主机由[一键安装器](../docs/operations/deployment.md)自动建表，无需手工运行 SQL。版本化 SQL 之外，安装器另建两个运维表，均不包含业务密钥明文。

| 表 | 作用 |
| --- | --- |
| `dreamspace_schema_history` | 以整数版本为主键，保存文件名、完整 SHA-256 和执行时间。必须与交付清单的已执行前缀逐项一致 |
| `dreamspace_deployment` | 单行登记环境 UUID、管理主机 UUID、共享解密密钥指纹和安装时间，防止误连或重复初始化 |

同一连接上的事务级 advisory lock 串行化迁移。初次执行与登记在同一事务提交，V15 仅在内存去掉已知外层 BEGIN / COMMIT，校验仍使用原文件字节。其他节点只验证。升级需要保持历史 SQL 不变。没有该账本的现有数据库不能直接交给安装器接管。备份必须包含两个运维表，并另行加密保存主机身份文件和配置。

V50 新增任务核对表及调度索引。迁移不会更改任务或账务。升级前尚未结算的待核对任务由授权人员[逐笔核对](../docs/guide/admin.md#处理预占中的任务)。

V51 新增独立 AI 标签模型配置及非敏感审计、默认关闭的标签分析设置、系统标签和生成任务标签关联。它不写入图片生图 `model_endpoints`，不调用外部模型，也不修改既有任务、提示词或账务。V56 接入分析执行器。

V52 新增多模型表 `ai_tag_model_configs` 和审计表 `ai_tag_model_configs_audits`。旧表 `ai_tag_model_config` 保留，原配置复制为 `AI_TAG_DEFAULT`，同时最多启用一条。全新安装的默认配置停用。灵感分类、搜索与标签建议在 V52 上无需额外迁移。

[主机安装器](../deploy/runtime/Database.java)仅在执行未应用的原版 `V52__multi_ai_tag_models.sql` 时按文件名和 SHA-256 匹配，在内存中处理显示名。厂商名称去掉首尾空格后为空时用“AI 标签分析”，1～123 个字符时追加“ 标签分析”，124～128 个字符时只用去空格后的名称。`provider_name` 原值、其他配置和原文件校验值都保留。直接用 `psql -f` 不经过这一步，请按[主机升级流程](../docs/operations/deployment.md#升级回退和故障处理)操作。

[V53](migrations/V53__account_rewards.sql) 新增奖励设置、变更审计、邀请码和发奖凭证四张表。初始签到 20 点、邀请 50 点，仅对后续操作生效。扩展额度批次来源及流水类型，原批次、余额和订阅不变。修改约束会对额度批次与流水表加锁，须预留维护窗口，停写并排空在途任务。先做备份和隔离恢复验证，核对历史账本和点数，再由原管理机升级。

[V54](migrations/V54__wechat_login.sql) 新增微信登录配置、修改审计，以及按用户查询微信身份的部分索引。默认关闭，两个渠道都没有密钥。迁移不写入用户身份，不修改支付、奖励、生成任务或历史流水。运营启用后复用 `user_auth_identities` 存放用户关联。详见[微信登录](../docs/operations/deployment.md#微信登录)。

[V55](migrations/V55__optional_email_login_identities.sql) 允许 `users.email` 和 `password_hash` 成对为空，保留邮箱不区分大小写的唯一索引。新增 `user_identity_audits` 及索引，不改写老账号、身份、配置、作品或点数。变更需要锁定并检查用户表，请在停写窗口由原管理机执行，先用恢复库测量耗时。

提交 V55 后，最高只到 V54 的程序无法通过账本核验，也无法安全读取无邮箱账号。禁止删除表、修改历史 SQL、补假邮箱或回写账本来降级。参见[发布与回退](../docs/operations/runbook.md#发布与回退)。

[V56](migrations/V56__generation_tag_analysis.sql) 新增 `generation_tag_analyses`、待处理索引和隐私记录任务索引。使用 V34 任务事件触发器及已有开关、模型配置。每个任务至多一条分析记录，成功后保留 3～5 个文本标签。升级不补算、不改变开关、不请求分析服务。提交后必须使用兼容 V56 账本的程序，详见[升级核验和回退](../docs/operations/deployment.md#v56-标签分析)。

[V57](migrations/V57__tag_analysis_responses_protocol.sql) 同时更新 `ai_tag_model_configs` 和 `ai_tag_model_config` 的协议检查约束，允许 `openai_chat`、`openai_responses` 和 `custom`。原默认值、唯一启用索引、密钥、配置版本及历史任务不变。两张表需要短时排他锁。先停写并验证恢复，再由原管理机升级。安装器校验约束及账本，详见[部署和回退](../docs/operations/deployment.md#v57-标签模型协议)。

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

[V58](migrations/V58__artwork_analysis_title.sql) 为 `generation_tag_analyses` 新增无默认值的可空 `title varchar(15)`，有值时必须属于成功记录且去掉两端普通空格后不为空。迁移会锁表并校验约束，先停写、排空并验证恢复。旧记录的标题保持 NULL，不重投、不改发布快照。原管理机迁移后再更新其余节点。已提交 V58 的账本不能直接切回 V57，见[核验与恢复](../docs/operations/deployment.md#v58-作品标题)。

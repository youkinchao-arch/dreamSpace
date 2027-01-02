# PostgreSQL 数据库

要求 PostgreSQL 15+、UTF-8 和 pgcrypto。仅 [migrations](migrations) 是执行目录。按整数版本号升序执行 67 个文件，最高 V70。保留版本间隔及 V20 和 V23 的幂等重复列语句。[历史目录](legacy-migrations/README.md) 中的 SQL 不参加迁移。V15 含显式事务边界。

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

约束测试会创建临时测试数据，核验邮箱唯一、非负余额、任务幂等、实扣上限、多款图片模型并存、目录唯一、主节点唯一和截止时间等约束，最后回滚。不可对生产库运行。

## 现有数据库

[V59](migrations/V59__model_preset_drafts.sql) 在独立表中保存管理端预设、草稿、版本与审计、分档点数和加密凭据。按编号和版本写入 44 项预设，不创建草稿、可路由模型、价格或凭据。已有模型、主备、用户任务和账务不变。按[升级与恢复说明](../docs/operations/deployment.md#v59-模型预设与草稿)先在隔离库验证恢复，再由原管理机执行升级。提交后不能直接降到 V58。

不要对已有数据库执行以上循环。先查原有部署记录、版本校验值与实际结构。没有可靠历史时暂停自动升级，安排隔离恢复与比对。旧 SQL 不能依靠文件是否存在判断是否已经应用。迁移失败时保留日志，在独立测试库重演。升级和备份见[运行手册](../docs/operations/runbook.md)。

[V58](migrations/V58__artwork_analysis_title.sql) 为 `generation_tag_analyses` 新增无默认值的可空 `title varchar(15)`，有值时必须属于成功记录且去掉两端普通空格后不为空。迁移会锁表并校验约束，先停写、排空并验证恢复。旧记录的标题保持 NULL，不重投、不改发布快照。原管理机迁移后再更新其余节点。已提交 V58 的账本不能直接切回 V57，见[核验与恢复](../docs/operations/deployment.md#v58-作品标题)。

## V60 图片模型发布

[V60](migrations/V60__published_image_models.sql) 为五张新表、版本与节点外键、任务锁价和管理员审计扩展结构。此前 V59 不变。原可用 GPT 升为唯一默认及旧请求绑定；空占位不公开。新预设不自动发布。V60 拒绝有在途任务或不可迁移的启用配置。不要单独重复执行此 DDL；由安装器在同一事务内更新迁移账本。升级、阻断条件、回退及验证见[部署手册](../docs/operations/deployment.md#v60-图片模型发布与选模)。

## V61 有序参考图

[V61](migrations/V61__ordered_image_references.sql) 增加任务参考数量、按任务和位置关联上传的表及新旧引用兼容视图，扩展发布型号和超时约束。历史单图不回填，已签价草稿、运行凭据和默认目录不变。存在排队、执行、审核或待核对任务时阻止迁移。先排空并隔离旧消费者和清理器，再由原管理节点按[升级与恢复步骤](../docs/operations/deployment.md#v61-有序参考图与模型扩展)执行。旧消费者不认识多图，提交后不要单独回滚程序。

## V62 图片质量与格式分档

[V62](migrations/V62__gpt_image_profiles.sql) 在排空非终态任务后替换发布版本协议约束，原版系统价与草稿独立价分开约束。无新增字段、表或配置，不变更历史、签价与默认。先按[部署手册](../docs/operations/deployment.md#v62-图片质量与格式分档)停写、备份、隔离恢复，原管理机先升级。提交后同版修复，禁止直接降级。

## V63 至 V67 逐张执行、视频与预设管理

- [V63](migrations/V63__ordered_image_units.sql) 增加逐张执行单元、尝试关联和数量校验；[V64](migrations/V64__private_video_jobs.sql) 增加独立的视频版本、节点、任务、事件、能力心跳和受控媒体资产。
- [V65](migrations/V65__managed_model_presets.sql) 引入预设版本指针和变更审计；[V66](migrations/V66__model_ids_and_archives.sql) 支持中文型号并归档图片配置；[V67](migrations/V67__relay_media_contracts.sql) 保存历史草稿绑定并扩展图片、视频协议。
- 以上迁移拒绝在途任务。先按[跨版升级步骤](../docs/operations/deployment.md#v69-创作与模型迁移)停写、排空、备份和演练恢复，不可为了通过检查而重置订单或冻结点数。

## V68 图片原图重取

[V68](migrations/V68__image_result_receipts.sql) 新增 `generation_image_receipts`。每个任务最多一份在途回执，使用任务和尝试序号外键关联 `task_attempts`。密文绑定原请求、图片位置及校验参数；不记录提示词或节点密钥。首次正常入库即删除回执；等待重取时用版本和租约避免并发操作，完成或到期清空密文，保留计数与脱敏结果。历史任务不补回执，不凭旧 HTTP 200 认定图片可恢复。V68 当时共 65 项迁移。按[部署与恢复说明](../docs/operations/deployment.md#v68-图片原图重取)完成备份、验证和逐机更新，不要在已有库单独重跑 SQL。

## V69 创作与模型迁移

[V69](migrations/V69__media_and_model_management.sql) 是第 66 项迁移。原任务隐私不改写，移除视频强制私密，保留时长、媒体类型与金额约束。增加视频归档和 `models.transfer`，只向超级管理员角色初始化分配。检查凭证只记录文件摘要和站点版本，导入导出审计不保存密码和凭据。升级前停写、备份、演练恢复；升级后管理服务先启动，将 `catalog_upgrade_v69` 中符合条件的预置目录以新版本发布，保留原绑定、节点、价格和历史记录。按[升级顺序](../docs/operations/deployment.md#v69-创作与模型迁移)检查待处理为零，再启用新版消费者。

## V70 视频参考素材与注册协议

[V70](migrations/V70__video_reference_materials.sql) 是第 67 项迁移，从 V69 升级只追加这一项。`video_material_uploads` 记录私有上传的归属、类型和有效期，`video_task_materials` 按顺序关联任务与上传文件或加密外链。`video_worker_capabilities.supports_materials` 默认为 `false`，新版 Worker 在心跳中声明支持。新账号的三份协议沿用 `agreement_acceptances`，不补写既有账号。迁移不改写历史任务、价格或账务。

按[部署与恢复步骤](../docs/operations/deployment.md#v70-视频参考素材与注册协议)停写、排空、备份并验证恢复。由原管理机先升级，核对账本为 67 项、最高版本为 70，确认所有视频 Worker 同版并支持素材后再恢复流量。迁移提交后不能单独切回 V69 程序。

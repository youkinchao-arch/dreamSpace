# 运行和故障恢复

[部署前提](deployment.md) · [备份脚本](../operations-postgres-backup.md) · [管理员指南](../guide/admin.md)

## 当班检查

先在各主机的克隆目录执行 `sudo ./install.sh status`。它检查应用制品与版本记录、迁移账本、systemd 运行状态、页面和匿名权限、Worker 心跳。日常状态命令不写对象存储。对象端到端回读在安装和应用配置时执行。修改连接信息见[配置文件位置](deployment.md#修改连接信息)。

在运行对应进程的主机本地检查。只对该主机承担的角色执行，以下示例用于五组件同机的开发或验收环境。

```bash
for port in 8081 8082 8083; do
  curl -fsS --max-time 5 "http://127.0.0.1:$port/actuator/health"
  curl -fsS --max-time 5 "http://127.0.0.1:$port/actuator/info"
done
```

检查整体健康为 `UP`、服务标识与实际角色相符，确认用户和管理页面可以打开。匿名访问各自的 `/api/user/auth/me` 和 `/api/admin/auth/me` 应为 401。各入口拒绝对方的接口，公网无法访问健康与指标详情。再检查对象存储、监控采样时间、通知投递和备份恢复记录。最后用已授权账号走一遍登录、任务查询与退出。真实生成、邮件和付款需要单独的业务验收窗口。

## 先判断故障范围

| 症状 | 首先检查 | 安全处理 |
| --- | --- | --- |
| 登录失败或跨节点掉线 | 账号状态、Redis 一致性、认证、过期时间及主机时钟 | 摘除异常节点，确认新旧节点指向同一业务环境，不要清空 Redis |
| 入口 502 或请求超时 | 本机服务状态、监听地址、代理日志和上游连接数 | 停止向故障节点分流，保留状态码、时间和请求标识 |
| 上传失败或返回 413 | 逐层核对代理请求体上限、文件格式、像素和剩余空间 | 仅对 `/api/user/generation/video-materials` 放宽到 100,000,000 字节，其他路径保持 50 MiB。参考图片仍限 10 MB，视频限 100 MB MP4。见[上传与代理要求](deployment.md#v70-视频参考素材与注册协议) |
| 视频参考素材只能填链接，或没有素材入口 | 核对各用户 API 的 `USER_PUBLIC_URL`、所选模型和视频 Worker 的能力心跳 | 上传需渠道可达的 HTTPS 域名根地址。按 [V70 验证](deployment.md#v70-视频参考素材与注册协议)核对所有就绪视频节点的版本及 `supports_materials`，不要手改心跳或记录限时访问令牌 |
| 队列持续积压 | 未发布 Outbox、消费组、待确认消息、Worker 容量及模型状态 | 对比数据库中的任务状态和最近尝试，禁止清队列或批量 ACK |
| 任务停在运行中 | 检查领取时间、调用尝试、存储对象和平台限制 | 给自动恢复留出时间。已发出但结果不明的请求进入核对，禁止直接重发 |
| 点数仍在预占 | 在「内容与生成」核对任务详情、截止时间、尝试、资产和流水 | 先排除存储与账务异常，按[核对步骤](../guide/admin.md#处理预占中的任务)处理。不要直接改余额、删流水或重发生成请求 |
| 作品打不开 | 审核、归属、隐私、引用、清理标记、存储区域和权限 | 先区分正常权限拒绝与存储故障。不得把桶改成公开读取 |
| 支付返回但点数未到账 | 原始订单、网关事件、回调和发放流水 | 暂停重复下单和手工补点，记录唯一订单号交由授权人员核对 |
| 管理入口中断 | 管理机、网络策略、管理进程与共享依赖 | 在原机恢复或隔离原机后切换到受控备用主机，避免双活 |

用只读账号排查时只取必要字段，避免输出提示词、原始请求体或凭据。

```sql
SELECT status, count(*), min(created_at) AS oldest
FROM generation_tasks
WHERE status IN ('queued','running','reviewing','reconciliation_required')
GROUP BY status;
SELECT count(*) AS waiting, min(occurred_at) AS oldest
FROM outbox_events WHERE published_at IS NULL;
SELECT consumer_name, count(*) AS incomplete
FROM inbox_events WHERE processed_at IS NULL GROUP BY consumer_name;
```

以下查询适用于 V50 及以上。历史任务不会自动释放。逾期任务持续增长时，检查 Worker 心跳、对象存储权限、连接和处理日志。存储故障时先恢复读取，再查看系统复查结果。若账务异常，逐笔核对原预占、FIFO 分摊和冻结总额，保留差异证据。

```sql
SELECT CASE
         WHEN r.task_id IS NULL THEN 'legacy'
         WHEN r.issue IS NOT NULL THEN r.issue
         WHEN r.deadline_at <= now() THEN 'overdue'
         ELSE 'waiting'
       END AS kind,
       count(*) AS tasks, sum(t.reserved_points) AS on_hold,
       min(r.deadline_at) AS first_deadline
FROM generation_tasks t
LEFT JOIN generation_reconciliations r ON r.task_id = t.id
WHERE t.status = 'reconciliation_required'
GROUP BY 1;
```

及时告警的信号包括连续健康失败、未发布事件最老时间持续增长、待核对任务新增、对象写入错误、主备节点同时不可用、连接池耗尽及备份超过约定窗口。用实际压测设定阈值，指定响应人和升级联系人。

## 微信登录异常

1. 先确认影响渠道及范围，核对原邮箱登录。V55 起，关闭微信入口或更换应用可能使纯微信用户无法再次登录。可只读统计下方受影响账号，尽量在变更前提醒用户通过「编辑个人资料」添加备用邮箱。必要时在「系统设置 → 微信登录」关闭并保存。保留关联及有效会话，微信支付不受影响。不要清空 Redis、批量解绑或手工更改身份表。

```sql
-- V55 及以后，仅统计可能依赖微信登录的有效账号
SELECT count(*) FROM users u
 WHERE u.status = 'active' AND u.email IS NULL
   AND EXISTS (SELECT 1 FROM user_auth_identities i
                WHERE i.user_id = u.id AND i.provider IN ('wechat_open', 'wechat_union'));
```
2. 核对[域名及代理](deployment.md#微信登录)、微信平台授权域名、系统时间和入口版本。分别读取每个用户网关的 `GET /api/user/auth/wechat/options`，比较 `website` 与 `service`。若分流后授权反复失效，核对各用户节点的 `USER_PUBLIC_URL`、Redis 实例和库号是否一致。配置改变后，旧授权需要重新发起。确认浏览器接受站点 Cookie，并在原浏览器、原标签页完成授权。
3. 在 V54 或以上版本，可通过只读连接检查下列信息。不要查询或导出密钥、身份摘要和回调查询串。

```sql
SELECT enabled, revision, website_secret_encrypted IS NOT NULL AS website_configured,
       service_secret_encrypted IS NOT NULL AS service_configured, updated_at
FROM system_wechat_login_settings WHERE singleton;
SELECT revision, changed_by, before_enabled, after_enabled, website_changed, service_changed, created_at
FROM wechat_login_setting_audits ORDER BY revision DESC LIMIT 10;
```

4. 有密文只说明已保存。两端显示不一致时核对站点地址、应用类型和服务使用的加密密钥版本。请求服务商失败时核对出网、证书链和应用状态。重新配置只通过受控管理界面执行。记录时间、入口类型、请求 ID 和脱敏错误类别。
5. 首次使用其他渠道时若未识别已有账号，请核实两类应用的开放平台归属和 UnionID 是否可用。出现冲突时保持拒绝关联，联系账号负责人核实，不凭昵称或显示邮箱推定为同一人。
6. 如果在恢复备份或变更部署加密密钥后入口消失，先核对管理 API 和各用户 API 的加密配置是否一致。模型凭据重加密操作只处理 `provider_credentials`。微信登录的两组凭据单独存储，保留原 AppID 并留空密钥只会沿用原密文。按已批准的密钥变更方案核实两组凭据都可读取，确认各节点的渠道状态，再停用旧密钥。

7. V55 起，微信创建账号和绑定原账号均不发送验证码。绑定原账号时核对原邮箱、密码、`wechat_binding` 拼图和授权期限。遇到旧版发码接口 410 时，重新加载并重新授权。若用户在「编辑个人资料」中主动绑定备用邮箱时未收到邮件，核对 `email_link` 拼图、发信通道、限流和邮箱占用情况。该验证码只对当前账号和邮箱有效，与注册验证码不能混用。不要索取密码或验证码。
8. 使用邀请链接时，邮箱验证注册或微信授权创建新账号成功后才处理奖励。绑定原账号、绑定邮箱、取消和重复回调均不额外发放。分享返回若显示作品不可用，先检查公开单图接口和最新审核、上下架及文件状态，不应改为私有图片接口。

## 签到或邀请点数异常

按北京时间核对业务日、当时的配置版本和发放记录，再看当日的点数流水及生成预占。已签到时重复点击不会再入账。只有新用户通过邮箱或微信首次注册且带有效邀请码，邀请人才有奖励。有效邀请在暂停期间只记录归属。发码成功不代表注册成功。

在 V53 或更新版本的只读连接中，以下查询应返回 0。正额奖励必须能找到相同受益人、类型和金额的流水及奖励批次。

```sql
SELECT count(*) AS mismatches
FROM credit_rewards r
LEFT JOIN credit_transactions t ON t.id = r.transaction_id
  AND t.user_id = r.user_id AND t.type = r.kind AND t.points = r.points
LEFT JOIN credit_grants g ON g.id = r.grant_id AND g.source = 'reward'
  AND g.user_id = r.user_id AND g.source_transaction_id = t.id
  AND g.granted_points = r.points
WHERE r.points > 0 AND (t.id IS NULL OR g.id IS NULL);
```

如有差异，记录业务日、内部记录标识和配置修订号，先通过[奖励设置](../guide/admin.md#配置签到与邀请奖励)暂停受影响的发放，保留审计和账本。到「业务运营 → 对账」核对反向缺失的凭证和实际余额。不要手改余额、重复充值或删除流水。注册事务失败后，已核销的验证码需要重新获取。

## 标签分析异常

1. 发布 V58 后先查「系统设置 → 基础设置 → AI 标签自动分析」和「模型配置」的当前版本。启用模型与开启分析是两个独立操作。若切换协议后保存仍为灰色，核对管理台与管理 API 的发布提交、浏览器缓存、写权限及[密钥和请求路径要求](../guide/admin.md#配置标签分析)。选回原值且无其他修改时保存会禁用。保存不会请求上游，另需核对密钥加密配置与 Worker 出网条件。不要在日志中记录原文、模型密钥或服务商原始响应。
2. 如出现持续错误或非预期费用，先关闭并刷新核对。待处理及执行中的任务会失效，已发送的请求无法撤销。已完成的标题和标签、手选标签、图片和点数不变。重新开启只处理此后创建的任务。
3. 在只读连接按状态检查最近一天的分析记录。若有积压，核对 Worker 健康、V34 触发器和 V56 两个索引。超时、限流、临时连接或格式异常可按配置重试。鉴权、余额、地址或协议错误需先修正配置。不要直接更新任务表、批量重投或重跑付费生图。

```sql
SELECT enabled, version, updated_at FROM system_tag_analysis_settings WHERE id = 1;
SELECT protocol, status, version FROM ai_tag_model_configs WHERE status = 'active';
SELECT status, failure_code, count(*), max(attempts), min(due_at) FILTER
  (WHERE status IN ('pending', 'running')) AS earliest_due
FROM generation_tag_analyses WHERE updated_at >= now() - interval '1 day'
GROUP BY status, failure_code ORDER BY status, failure_code;
```

4. `CHAT_DISABLED` 或 `RESPONSES_DISABLED` 表示服务商停用了对应接口。按[模型配置说明](../guide/admin.md#配置标签分析)核对协议和请求路径。出现 `CLIENT_NOT_ALLOWED` 时，请服务商确认该渠道允许后端调用。单纯切换地址或协议无法解除客户端限制。`REFUSAL` 表示模型明确拒答。以上错误不会触发自动重试或改用另一协议。
5. 在开关开启前创建、曾设为私密、删除或无审核通过图片的任务不会分析。若公开提示词与原文不同，公开详情和搜索会隐藏 AI 标题及 AI 标签。核对前请刷新列表并重新打开详情。管理台已移除手动测试。旧客户端的测试接口仍需 `models.write` 权限，使用固定虚构示例，可能产生费用，须先取得外发及费用授权。管理节点能访问上游并不保证每个 Worker 都能访问。

6. 标签存在但标题为空时，先核对 [V58 列和约束](deployment.md#v58-作品标题)与 Worker 版本。历史记录不回填。新记录的标题缺失、超出 15 字或不合规时仍可保留有效标签，不会单独重试。已有标题优先，搜索不匹配被覆盖的 AI 标题。在有权限的只读连接用下列参数化查询核对任务，不打印实际标题或提示词。

```sql
SELECT status, attempts, failure_code, cardinality(tags) AS tag_count,
       char_length(title) AS title_length, updated_at
FROM generation_tag_analyses WHERE task_id = $1;
```

## 发布与回退

先阅读[发布说明](../../CHANGELOG.md)。在原克隆目录用 `./install.sh --help` 检查是否已有 `update`，没有时按[旧主机首次接入](deployment.md#旧主机首次接入)操作。用 `sudo ./install.sh status` 核对运行提交。源码已更新、构建失败或回退后，`git rev-parse HEAD` 可能与运行提交不同。

1. 记录目前提交、版本、制品 SHA-256、配置版本、迁移清单和各主机角色。核对变更兼容矩阵、可接受数据损失时间与恢复时间目标。
2. 先在隔离环境恢复最近一次备份，并核对对象和密钥可用性。备份不完整、历史迁移漂移、没有可用回退版本或存在未处理的高风险故障时停止。
3. 在维护窗口暂停写入、排空队列和在途任务，确认最后备份和恢复点。单机可用 `sudo ./install.sh update`。多节点用 `sudo ./install.sh update --commit 已批准的40位提交号`，先原管理机或一体机，再逐一更新已摘流的用户节点和排空的 Worker。原管理机遇到新增迁移时按[升级命令](deployment.md#选择升级命令)明确确认，`--backup-confirmed` 不会代做备份。所有角色按同一提交完成[发布验证](deployment.md#发布验证清单)后再恢复流量。
4. 遇到失败先保留日志、新旧版本、配置和账本。迁移事务失败时，本批次的表和账本变更一起回滚。核对旧版本服务与账本一致后再重试。若数据库已提交，先确认候选回退版本的迁移清单。只有上一版能通过当前账本、制品和依赖核验时，才可用 `sudo ./install.sh rollback` 切回配套程序和配置。随后复验健康、匿名鉴权、登录、队列与账务。
5. V70 安装账本应为 67 项，最高版本为 70。按[视频参考素材与注册协议](deployment.md#v70-视频参考素材与注册协议)核对两张素材表、视频 Worker 能力、代理和注册页，再核对[目录升级、媒体权限和模型迁移](deployment.md#v69-创作与模型迁移)、图片逐张进度、原图取回回执、视频受理号、原片及封面和预占。V63 至 V70 之间有结构变更，不允许跨版本直接切回旧程序。数据库迁移已提交但服务切换失败时，保持停写，修复启动故障后执行 `sudo ./install.sh`，由切换标记选择同一候选，不能跳过恢复直接回退。
6. 已提交 V62 后不能直接降至 V61。按[分档升级与恢复](deployment.md#v62-图片质量与格式分档)核对版本、型号、草稿来源、待核对任务与冻结点数，不得仅按上游型号恢复价格或切换渠道。已提交 V61 后不能直接降至 V60。先隔离旧消费者与清理器，按[多图升级与恢复](deployment.md#v61-有序参考图与模型扩展)核对引用数量、待核对单和账本。已提交 V60 后不能直接降至 V59。按[图片发布升级](deployment.md#v60-图片模型发布与选模)核对在售版本、默认、旧请求绑定和任务冻结。切换标记存在时先保持停写，修复启动故障后执行 `sudo ./install.sh`，让安装器验证原候选版后再启动，不能手工修改标记或重投订单。已提交 V59 后不能直接降至 V58。先停草稿写入，保留预设、版本、加密凭据和价格，核对[新表与账本](deployment.md#v59-模型预设与草稿)。原生图与标签模型独立，切勿将草稿复制到运行表。已提交 V58 的数据库要求程序支持 V58 账本，禁止直接降到 V57。已提交 V57 时也不能降到 V56。V56 同样不能直接降到 V55。仅分析异常可按[标签分析异常](#标签分析异常)先关开关。V55 已提交后同样不能降至 V54，旧程序无法正确处理无邮箱账号。停写后若已有新增业务数据，先核对身份、订单、作品和流水，禁止用旧备份直接覆盖。切换失败后的自动恢复也受账本约束，服务可能保持停止。此时保持停写，由负责人选择前向修复或一致性恢复。禁止修改账本、删除新表、直接覆盖生产库、只恢复 Redis 快照或重新投递所有消息。

同一提交再次执行 `update` 会检查账本、服务和入口，保留上次回退位置。需要重新构建当前检出版本或按日志提示补齐初始管理员权限时，先确认源码和目标一致，再使用 `sudo ./install.sh upgrade`。已回退的主机不要直接重跑 `update`，先核实原故障已修复并重新批准目标。

## 灾难恢复演练

- 将 PostgreSQL 数据、WAL 或托管恢复点、对象版本、Redis 持久化、应用配置及凭据加密密钥纳入恢复计划。异地备份加密并限制访问。仅有数据库归档无法恢复图片和解密能力。
- 在隔离网络恢复一致的数据库与对象版本。先禁用对外发送、真实支付、模型请求与 Worker 消费，然后核对表结构、凭据解密、点数汇总、订阅分摊、订单去重、资产抽样、Outbox 与 Inbox。
- 核对快照时间之后的已付款订单、处理中生成任务和上游请求。先对账，后恢复消费及外部流量。保留恢复证据、实际耗时、差异和审批记录。

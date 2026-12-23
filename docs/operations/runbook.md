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
| 上传失败或返回 413 | 请求体上限、文件格式、像素、剩余空间和入口限制 | 调整已批准的代理限制或使用合规文件，不绕过服务端校验 |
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

## 发布与回退

1. 记录目前提交、版本、制品 SHA-256、配置版本、迁移清单和各主机角色。核对变更兼容矩阵、可接受数据损失时间与恢复时间目标。
2. 先在隔离环境恢复最近一次备份，并核对对象和密钥可用性。备份不完整、历史迁移漂移、没有可用回退版本或存在未处理的高风险故障时停止。
3. 对兼容升级使用单个迁移执行者。先验证一个用户节点，再逐节点摘流、切换、验证、恢复流量。Worker 先停止新增领取并等待在途任务完成。管理面在维护窗口单独切换。破坏性变更另行安排停写和恢复演练。
4. 失败时先停止扩散，保留日志和新旧版本。数据库仍向后兼容时可切回上个已验证制品及配套配置，依次复验健康、匿名鉴权、登录、队列与账务。
5. 若数据库已不兼容，保持停写并由负责人选择前向修复或一致性恢复。禁止自动逆向执行历史 SQL、直接覆盖生产库、只恢复 Redis 快照或重新投递所有消息。

## 灾难恢复演练

- 将 PostgreSQL 数据、WAL 或托管恢复点、对象版本、Redis 持久化、应用配置及凭据加密密钥纳入恢复计划。异地备份加密并限制访问。仅有数据库归档无法恢复图片和解密能力。
- 在隔离网络恢复一致的数据库与对象版本。先禁用对外发送、真实支付、模型请求与 Worker 消费，然后核对表结构、凭据解密、点数汇总、订阅分摊、订单去重、资产抽样、Outbox 与 Inbox。
- 核对快照时间之后的已付款订单、处理中生成任务和上游请求。先对账，后恢复消费及外部流量。保留恢复证据、实际耗时、差异和审批记录。

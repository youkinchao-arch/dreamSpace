# 技术架构

[返回首页](../../README.md) · [功能架构](functional-architecture.md) · [数据关系](../data/er-diagram.md) · [部署手册](../operations/deployment.md)

## 组件和信任边界

用户端和管理端是两个独立的 Vue 3 应用。Vite 构建静态文件，生产入口负责同源分发和按前缀转发。三个 Spring Boot 服务各自运行在 Java 21 进程中。共享代码通过 Maven 模块引入，进程间的业务状态保存在公共依赖中。

```mermaid
flowchart TB
  U[创作者] --> L[用户入口 / HTTPS]
  L --> F[user-web 静态资源]
  L -->|/api/user/| A[user-api 实例池]
  O[运营人员] --> V[受控管理入口]
  V --> H[admin-web 单一站点]
  V -->|/api/admin/| M[admin-api 单实例]
  A --> P[(PostgreSQL)]
  M --> P
  A --> R[(Redis)]
  M --> R
  P -->|Outbox 待发送事件| Q[事件发布器]
  Q -->|XADD| R
  R -->|Streams 消费组| W[generation-worker]
  W --> P
  W --> S[(私有对象存储)]
  A --> S
  M --> S
  W --> T[主节点 / 可选备用节点]
```

图中的事件发布器是共享模块的定时任务，无需额外部署。管理面保持单实例，管理主机故障会中断管理操作。分离部署时，已有用户节点与 Worker 仍依赖共享数据库、队列、存储及有效配置。共享依赖和入口自身的高可用由部署方负责。

| 组件 | 主要职责 | 关键实现 |
| --- | --- | --- |
| 用户服务 | 用户会话、参数与所有权校验、限流、预占、作品和支付 | [user-api](../../services/user-api/src/main/java/com/dreamspace/user) |
| 管理服务 | 工号会话、角色权限、运营写入、审核及监控 | [admin-api](../../services/admin-api/src/main/java/com/dreamspace/admin) |
| 生成服务 | 领取、容量判断、调用尝试、结果持久化、恢复 | [GenerationTaskConsumer](../../services/generation-worker/src/main/java/com/dreamspace/worker/GenerationTaskConsumer.java) |
| 共享逻辑 | 请求标识、加密、队列、存储、结算及观测 | [shared-kernel](../../services/shared-kernel/src/main/java/com/dreamspace/shared) |
| 接口与前端共用组件 | 类型、接口基线、日期选择器 | [packages](../../packages/README.md) |

## 从提交到结算

```mermaid
sequenceDiagram
  actor U as 用户
  participant A as user-api
  participant D as PostgreSQL
  participant R as Redis Streams
  participant W as Worker
  participant G as 模型节点
  participant S as 对象存储
  U->>A: 提示词、画面参数及幂等标识
  A->>D: 校验归属与价格，预占、创建任务与 Outbox
  A-->>U: 返回任务标识
  D-->>R: 发布器投递待发送事件
  R->>W: 消费组分配事件
  W->>D: Inbox 去重，检查并发与领取令牌
  W->>G: 调用已启用节点
  alt 得到可用图片
    G-->>W: 图片及请求标识
    W->>S: 写入结果
    W->>D: 保存资产，进入审核流程
    D->>D: 审核结论触发实扣与释放
  else 明确失败且无可用备节点
    W->>D: 标记失败并释放
  else 上游结果不确定
    W->>D: 保留预占，记录待核对
  end
  W->>D: 完成可确认的 Inbox 事件
  W->>R: 提交后 ACK
  U->>A: 查看任务与可下载作品
```

**任务与消息分开管理。** 消费事件已确认时，任务仍可能处于待人工审核或待核对状态。容量不足时延后执行，未完成的消息保留重试机会。客户端提交超时应先查原任务，避免生成新的业务请求。

- **排队**。任务使用用户范围内的幂等约束。发布器用 `FOR UPDATE SKIP LOCKED` 读取未发送事件，Redis 接受后记录发布时间。出现写入后进程退出等情况，消息可能再次投递。
- **领取**。持久化 Inbox 用逻辑消费者和事件 ID 去重。任务行锁、领取令牌及用户、模型节点、平台并发限制共同保护执行。机器数量增加不意味着可超过平台限额。
- **上游**。当前生成路径校验 `openai_images` 协议与 `gpt-image-2`。最多一个启用模型，每个模型最多一个主节点和一个备用节点。明确的厂商失败和指定节点配置错误可尝试备用节点。请求已发出但响应未知、尝试记录失败等情况进入核对流程，不用重复调用猜测结果。
- **结果核对**。新 Worker 在转入待核对的事务内登记期限。收到明确的无图网页时立即核对，其他结果不明的请求有 15 分钟恢复窗口。独立调度按到期时间领取，使用数据库租约和跳锁，多节点可接手。找到完整图片时立即恢复。部分图片等到期限后按原审核策略处理。存储读取异常或账实不符时保留预占并重查。无图且账目一致时，在账户和任务锁内按原分摊释放。已结算任务不再接受迟到结果。未登记的旧任务须由有权限的管理人员确认。
- **保存**。图片对象与数据库事务分开提交。按任务和图片序号唯一标识结果。过期领取恢复会检查完整对象和上游尝试信息，能恢复时重建资产记录，证据不足时保留待核对状态。默认过期判断为 15 分钟。
- **审核与点数**。开启人工审核时保留预占至审核完成，关闭时按自动审核策略处理。按到账批次 FIFO 分摊。预占、扣减、释放与退款分别记录，单张失败不应导致整批按成功扣费。

## 横向扩展的条件

同一业务环境的用户节点必须共享数据库、Redis 会话和限流空间、私有桶及解密配置。入口按健康状态分流，无需把用户固定到单台 API。各环境使用独立依赖，防止误读会话和消息。

通过[安装器](../operations/deployment.md)部署时，Spring Boot 的 PropertiesLauncher 额外加载 [HostRuntime](../../deploy/runtime/HostRuntime.java)。现有业务 JAR 继续处理任务领取、上游请求、审核、扣点和 Inbox。管理机与执行节点使用相同的 PostgreSQL、Redis、私有桶和凭据解密密钥。每台主机独立生成 UUID。新节点只读核验安装账本，管理机负责迁移。

- **分配**。用户端 API 通过同一域名按健康状态分流。Worker 共享 `generation-workers` 消费组，各自使用 `generation-worker-节点UUID` 和独立轮询租约。消费组首次从 `0-0` 建立，启动前的积压也能读取。原工作站 `java -jar` 启动路径没有多节点组件，仅适合本地单实例。
- **恢复**。轮询会刷新 60 秒存活标识。分页检查消费组的待确认列表。其他消费者心跳已过期、消息空闲达到 60 秒时，以 XCLAIM 再次原子核对空闲时长并接手。旧固定消费名的遗留消息也在扫描范围。实际等待还受轮询、分页、可用线程及 PostgreSQL 领取状态影响。心跳正常的长任务不会仅因消息时间长而被接管。
- **幂等与边界**。消息按至少一次交付。每个实例都以相同的逻辑名 `generation-worker` 与事件 UUID 写 Inbox。事务提交后原处理器才会 ACK。Redis 接管不会重置任务状态或触发强制退款。已领取任务仍按原有 15 分钟过期检查处理。上游是否已执行无法确定时转核对，保留预占。无法保证外部提供方的全链路恰好一次。
- **运行观测**。`sudo ./install.sh status` 在 Worker 主机检查独立消费心跳。进程级采样与调度记录沿用原应用的实例标识，重启会产生新进程记录。管理页面和管理 API 均保持单节点。管理机身份随安装账本登记，不得将带身份的磁盘克隆后双活。

### 安装层与业务层

`install.sh` 负责系统和软件包检查。`deploy/` 从 Git 提交在独立账号下构建，保留完整性清单、安装配置版本和上一个成功版本。systemd 按角色向不同的服务进程注入受保护的环境文件。管理机的初始密码和签名密钥不会进入用户服务或 Worker 配置。非管理服务为兼容原生产校验使用与管理端无关的独立随机值。

Caddy 只提供站点静态文件、对应的同源 API 及简化的健康状态。Java 服务始终绑定本机回环地址。管理站点默认监听 `127.0.0.1:9080`，仅管理机可通过 [ADMIN_BIND 和 ADMIN_PORT](../operations/deployment.md#管理端远程访问) 调整入口。使用独立 HTTPS 管理域名时，`ADMIN_PUBLIC_URL` 指定向管理 API 转发的外部来源，用户站点仍使用自己的 `USER_PUBLIC_URL`。正式对外服务需要在可信入口完成 TLS 和访问控制。主机可执行安装与实际生产准入分别验证。

## 可观测性和数据保护

- 三个后端在本机提供 `/actuator/health`、`/actuator/info` 和指标。健康检查需包含 PostgreSQL 和 Redis。就绪探针、对象存储读写和业务准入分别验证。
- 使用请求标识、任务 ID、事件 ID、尝试序号和上游请求标识关联问题。监控采样、定时任务运行记录、生命周期事件、告警和通知投递分别持久化。
- 管理与用户会话使用独立 Redis 前缀。运营权限由服务端验证。访问私有图片先做归属、审核和可见性检查。凭据加密密钥独立于数据库保管。
- [运行手册](../operations/runbook.md)说明消息堆积、结果不确定和存储故障时的处理方式。

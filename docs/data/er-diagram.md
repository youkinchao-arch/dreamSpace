# 核心数据关系

[技术架构](../architecture/system-architecture.md) · [字段字典](data-dictionary.md) · [全部活动迁移](../../database/migrations)

图中列出主要数据关系。可选外键、唯一索引与状态约束以对应迁移为准。运行时读写必须检查当前用户和对象归属。

## 身份与运营

```mermaid
erDiagram
    USERS ||--o{ USER_AUTH_IDENTITIES : authenticates
    USERS ||--o{ USER_IDENTITY_AUDITS : records
    SYSTEM_WECHAT_LOGIN_SETTINGS ||..o{ WECHAT_LOGIN_SETTING_AUDITS : changes
    USERS ||--o{ AGREEMENT_ACCEPTANCES : accepts
    USERS ||--o{ USER_PROFILE_AUDITS : updates
    ADMIN_USERS ||--o{ ADMIN_USER_ROLES : assigned
    ROLES ||--o{ ADMIN_USER_ROLES : defines
    ROLES ||--o{ ROLE_PERMISSIONS : has
    PERMISSIONS ||--o{ ROLE_PERMISSIONS : grants
    OPERATIONS_ALERTS ||--o{ OPERATIONS_ALERT_DELIVERIES : delivers
```

微信登录设置和修订审计为逻辑关联，未新增外键。应用内身份与跨端身份复用用户身份表。无邮箱账号使用同一用户主键，新增身份写入独立审计。详见[微信身份与登录配置](data-dictionary.md#微信身份与登录配置)。

工号与用户分表。后台角色具有多个权限点。普通运营审计、价格变更、模型配置、凭据轮换和运行告警各自保留记录。

## 套餐、兑换、付款与点数

```mermaid
erDiagram
    PLANS ||--o{ PLAN_VERSIONS : versions
    PLAN_VERSIONS ||--o{ REDEMPTION_BATCHES : issues
    REDEMPTION_BATCHES ||--o{ REDEMPTION_CODES : contains
    REDEMPTION_CODES ||--o| REDEMPTION_RECORDS : redeems
    REDEMPTION_CODES o|--o{ REFUND_ORDERS : linked
    USERS ||--o{ SUBSCRIPTIONS : owns
    PLAN_VERSIONS ||--o{ SUBSCRIPTIONS : snapshots
    SUBSCRIPTIONS ||--o| REDEMPTION_RECORDS : created_by
    USERS ||--o| INVITATION_CODES : shares
    USERS ||--o{ CREDIT_REWARDS : receives
    USERS o|--o| CREDIT_REWARDS : invited_user
    CREDIT_REWARDS o|--o| CREDIT_TRANSACTIONS : credited
    CREDIT_REWARDS o|--o| CREDIT_GRANTS : awards
    USERS ||--o| CREDIT_ACCOUNTS : balance
    USERS ||--o{ CREDIT_GRANTS : receives
    USERS ||--o{ CREDIT_TRANSACTIONS : records
    CREDIT_TRANSACTIONS ||--o{ CREDIT_ALLOCATIONS : splits
    CREDIT_GRANTS ||--o{ CREDIT_ALLOCATIONS : funds
    USERS ||--o{ PAYMENT_ORDERS : pays
    PLAN_VERSIONS ||--o{ PAYMENT_ORDERS : prices
    PAYMENT_ORDERS ||--o{ PAYMENT_EVENTS : reports
    PAYMENT_ORDERS ||--o{ PAYMENT_REFUNDS : refunds
    PAYMENT_ORDERS ||--o{ PAYPAL_PAYMENT_OPERATIONS : tracks
```

签到与邀请按 `system_reward_settings` 的当期版本发放，设置变更保留在 `reward_setting_audits`。邀请奖励暂停时仍可记录受邀账号，只有正额奖励关联流水和批次。

点数账户是汇总。复核时需关联发放批次、流水和分摊。兑换码退款与直接支付退款使用不同业务记录，不能根据相同金额合并。

## 生成与发布

V61 起，一张私有参考图可被同一用户的多个任务复用。关系保留图号；旧单键通过 `generation_reference_bindings` 兼容。详见[清理条件](data-dictionary.md#v61-有序参考图与报价)。

```mermaid
erDiagram
    USERS ||--o{ GENERATION_SESSIONS : starts
    USERS ||--o{ GENERATION_REFERENCE_UPLOADS : uploads
    GENERATION_SESSIONS o|--o{ GENERATION_TASKS : contains
    USERS ||--o{ GENERATION_TASKS : submits
    GENERATION_TASKS ||--o{ GENERATION_TASK_REFERENCES : orders
    GENERATION_REFERENCE_UPLOADS ||--o{ GENERATION_TASK_REFERENCES : supplies
    GENERATION_TASKS ||--o{ TASK_ATTEMPTS : attempts
    GENERATION_TASKS ||--o{ GENERATION_IMAGE_UNITS : orders
    TASK_ATTEMPTS ||--o| GENERATION_IMAGE_RECEIPTS : retrieves
    GENERATION_TASKS ||--o| VIDEO_JOBS : tracks
    VIDEO_JOBS ||--o{ VIDEO_JOB_EVENTS : records
    USERS ||--o{ VIDEO_MATERIAL_UPLOADS : owns
    VIDEO_JOBS ||--o{ VIDEO_TASK_MATERIALS : reserves
    VIDEO_MATERIAL_UPLOADS o|--o{ VIDEO_TASK_MATERIALS : supplies
    MODEL_PRESETS ||--o{ MODEL_DRAFTS : supplies
    MODEL_DRAFTS ||--o{ MODEL_DRAFT_VERSIONS : versions
    MODEL_DRAFT_VERSIONS ||--o{ MODEL_DRAFT_PRICES : prices
    MODEL_DRAFT_VERSIONS o|--o{ IMAGE_PUBLICATION_VERSIONS : publishes
    MODEL_DRAFT_VERSIONS ||--o{ VIDEO_PUBLICATION_VERSIONS : publishes
    VIDEO_PUBLICATION_VERSIONS ||--o{ VIDEO_PUBLICATION_NODES : routes
    VIDEO_PUBLICATION_VERSIONS o|--o{ GENERATION_TASKS : fixes
    IMAGE_PUBLICATION_VERSIONS o|--o{ GENERATION_TASKS : fixes
    GENERATION_TASKS ||--o| GENERATION_RECONCILIATIONS : reconciles
    GENERATION_TASKS ||--o{ GENERATION_ASSETS : produces
    GENERATION_TASKS ||--o{ GENERATION_PRIVACY_AUDITS : changes
    GENERATION_TASKS o|--o{ CREDIT_TRANSACTIONS : charges
    GENERATION_ASSETS ||--o| INSPIRATION_ITEMS : publishes
    INSPIRATION_ITEMS ||--o{ INSPIRATION_FAVORITES : saves
    INSPIRATION_ITEMS ||--o{ INSPIRATION_LIKES : likes
    USERS ||--o{ AUTHOR_FOLLOWS : follows
    MODEL_PROVIDERS ||--o{ PROVIDER_CREDENTIALS : owns
    MODEL_PROVIDERS ||--o{ MODELS : supplies
    MODELS ||--o{ MODEL_ENDPOINTS : configures
    MODEL_ENDPOINTS ||--o{ TASK_ATTEMPTS : serves
```

事件发布和消费通过业务对象标识、事件 ID 及逻辑消费者关联。Outbox 到 Redis 再到 Inbox 是消息链路，跨存储没有外键。图片、视频及封面位于私有对象存储，数据库保存对象键、尺寸、时长、审核与清理信息。

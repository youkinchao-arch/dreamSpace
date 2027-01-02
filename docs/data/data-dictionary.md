# 数据字典

[核心数据关系](er-diagram.md) · [迁移执行说明](../../database/README.md) · [按表查看字段与外键](schema.md)

本说明按活动迁移 V1 至 V70 整理。版本号允许有间隔。当前结构和数据约束由[活动 SQL](../../database/migrations)定义，归档目录只用于历史核对。

| 领域 | 关键表 | 含义 |
| --- | --- | --- |
| 账号 | `users`、`user_auth_identities`、`user_identity_audits`、`agreement_acceptances`、`user_profile_audits` | 邮箱、口令哈希、账号状态与展示资料。资料更新时间独立于身份更新 |
| 微信登录 | `system_wechat_login_settings`、`wechat_login_setting_audits` | 独立的登录开关、两组应用配置、加密密钥与修订审计 |
| 授权 | `admin_users`、`roles`、`permissions`、`admin_user_roles`、`role_permissions` | 管理人员、角色、权限点与关联 |
| 套餐与兑换 | `plans`、`plan_versions`、`subscriptions`、`redemption_batches`、`redemption_codes`、`redemption_records` | 已发布版本、批次、分配与核销。以版本快照复核权益 |
| 点数 | `credit_accounts`、`credit_grants`、`credit_transactions`、`credit_allocations` | 可用与冻结汇总、FIFO 批次、业务动作和按批次分摊 |
| 签到与邀请 | `system_reward_settings`、`reward_setting_audits`、`invitation_codes`、`credit_rewards` | 当前奖励金额及修订号、变更前后快照、用户专属邀请码、按业务动作保存的发放或归属凭证 |
| 付款 | `payment_orders`、`payment_events`、`payment_refunds`、`paypal_payment_operations`、`refund_orders` | 直接支付使用最小货币单位，订单、通知、发放与退款分开记。保留原兑换退款流程 |
| 生成 | `generation_sessions`、`generation_tasks`、`generation_reference_uploads`、`generation_task_references`、`generation_task_tags`、`task_attempts`、`generation_reconciliations` | 归属、原始输入、参考图、结构化标签、价格、画面参数、预占、领取、上游尝试、核对期限与处置依据 |
| 视频素材 | `video_material_uploads`、`video_task_materials` | 用户私有文件元数据、顺序、类型、密文直链及授权摘要。与首帧或单图输入分开 |
| 制作与取回 | `generation_image_units`、`generation_image_receipts`、`video_jobs`、`video_job_events`、`video_worker_capabilities` | 图片逐张尝试和加密回执，视频原单查单、转存状态、节点能力与事件 |
| 结果 | `generation_assets`、`generation_review_policy`、`generation_privacy_audits` | 图片逐张及视频整段审核、对象键、视频封面与清理进度，私密切换留有审计 |
| 公开内容 | `inspiration_items`、`inspiration_favorites`、`inspiration_likes`、`author_follows`、`announcements` | 已发布快照、互动和平台公告 |
| 管理端草稿 | `model_presets`、`model_drafts`、`model_draft_versions`、`model_draft_prices`、`model_draft_credentials` | 预设按编号和版本引用。草稿头指向当前版本；价格按版本、规格保存，凭据仅保留每个节点当前密文。运行版只引用明确发布的草稿版本和对应价格，不读取草稿头作为线上配置 |
| 图片发布 | `image_catalog`、`image_publications`、`image_publication_versions`、`image_publication_nodes`、`image_publication_audits` | 默认及旧请求绑定、在售修订、不可变版本与节点、发布操作回执与审计 |
| 视频发布 | `video_catalog`、`video_publications`、`video_publication_versions`、`video_publication_nodes`、`video_publication_audits` | 独立默认项、发布修订、节点和操作记录。`archived_at` 非空时禁止启用 |
| 预设与归档 | `model_preset_heads`、`model_preset_audits`、`model_archives`、`model_draft_preset_history` | 预设当前版、操作审计、图片归档和草稿历史绑定 |
| 模型迁移 | `catalog_upgrade_v69`、`model_transfer_previews`、`model_transfer_audits` | 目录升级进度、按操作者和文件摘要绑定的短期预览、幂等回执与审计。工作簿、打开密码和明文凭据不入审计 |
| 模型 | `model_providers`、`models`、`model_endpoints`、`provider_credentials`、`ai_tag_model_configs`、`ai_tag_model_config` | 图片生成模型路由与隔离的标签分析模型配置。两种用途的数据不共用节点表。标签分析模型允许保存多条配置，但同时最多一个启用 |
| 标签 | `inspiration_tags`、`inspiration_tag_aliases`、`generation_task_tags`、`generation_tag_analyses` | 系统标签字典、搜索别名、手选标签关联及独立的 AI 分析结果 |
| 系统 | `image_pricing_config`、`video_pricing_config`、`system_mail_settings`、`system_email_templates`、`system_payment_settings`、`system_tag_analysis_settings` | 资费、邮件、支付及默认关闭的标签分析设置。存在配置记录不等于对应功能已开放 |
| 追溯 | `admin_operation_audits`、`model_configuration_audits`、`ai_tag_model_configuration_audits`、`ai_tag_model_configs_audits`、`system_tag_analysis_setting_audits`、`pricing_configuration_audits`、`credential_rotation_audits` | 管理动作、配置变更和密钥轮换记录。不记录标签模型密钥明文 |
| 消息 | `outbox_events`、`inbox_events` | 发布尝试、发布时间和消费者完成时间。通过逻辑消费者与事件 ID 唯一识别 |
| 运行 | `operations_instance_metric_samples`、`operations_job_runs`、`generation_task_lifecycle_events`、`operations_alerts`、`operations_alert_deliveries` | 实例采样、作业、任务事件及告警投递 |

## 作品标签

- V57 起，`ai_tag_model_configs.protocol` 和兼容表 `ai_tag_model_config.protocol` 允许 `openai_chat`、`openai_responses`、`custom`。前两种可执行分析，最后一种只保存配置。默认仍为 `openai_chat`。模型列表中的启用项决定自动分析协议。
- 删除停用模型时，在同一事务内先写 `ai_tag_model_configs_audits`，再删除配置。外键会将关联审计的 `model_id` 置空，保留 `model_code`、操作人和非敏感快照。历史作品的分析结果不受影响。
- `generation_task_tags` 仅记录用户手选的系统标签及顺序。自动分析既不写入这张表，也不改动系统标签、别名或生图提示词。
- `generation_tag_analyses.task_id` 是主键。每个任务的所有图片共用一行。状态由 `pending` 转为 `running`，成功后为 `succeeded`，仅此状态可保存 3～5 个有序标签。可重试错误按模型配置退避，最终失败为 `failed`。关停或任务失去分析资格时为 `skipped`。表中不复制原提示词、密钥或服务商响应。
- `settings_version` 区分开关版本，`claim_token` 标记当前执行权，`due_at` 记录下次可领取时间或租约截止时间。关闭不删除成功结果。公开快照与原始提示词不一致时，公开接口不返回原文推导出的标题或标签。
- V59 预设的 `definition` 限定参数、模式和素材范围；每组首项是默认值。`configuration` 不含密钥。`changed_by + request_id` 防止同一工号重放保存，同标识不同请求拒绝。`changes` 仅记脱敏差异。试算按张、段或秒，活动使用左闭右开时段，缺价不回退。计价维度为空时唯一规格为 `base`。草稿启停以独立发布目录为准。
- V58 增加 `generation_tag_analyses.title`，可空，无默认值，最多 15 个字符。成功但缺少有效标题时可只存标签。标题和标签同一次写入，旧数据不回填。每张图的 `inspiration_items.title` 仍可保留最多 200 个字符的原有标题，非空白时优先。对外仅在作品非私密且公开提示词与原文相同时回退到成功分析标题，未命名返回空字符串。本人创作按所有者权限读取。

## 微信身份与登录配置

- `system_wechat_login_settings` 只有一行。初始 `revision=1`，开关关闭。AppID 与加密密钥成对保存。开启至少需要一组有效配置。更换 AppID 时必须提供配套密钥。关闭保留配置。
- `wechat_login_setting_audits` 按修订号唯一，和设置在同一事务写入。记录工号、时间、开关前后值和两个渠道各自的变更标记。无实际修改时不增加版本，不写审计。审计不含密钥、密文或授权凭证。
- `user_auth_identities` 沿用既有用户外键和 `(provider, provider_subject)` 唯一约束。`wechat_open` 存放 AppID 和按应用区分的 OpenID 摘要，`wechat_union` 存放微信返回的 UnionID 摘要。两种标识都不能指向多个账号。没有 UnionID 时，不用不同应用的 OpenID 推断同一用户。`wechat_account_lookup` 仅索引这两类身份，便于按 `user_id` 核对关联。
- 微信登录凭据和支付配置分别管理。登录不会保存微信昵称、头像、授权码、访问令牌或刷新令牌。迁移不根据已有邮箱或资料生成微信关联。
- V55 中 `users.email` 和 `password_hash` 同空或同有。已有邮箱仍按 `lower(email)` 唯一，允许多个无邮箱账号。账号关联、作品和账本始终使用用户编号。普通邮箱注册和主动绑定备用邮箱的验证码只短期保留校验摘要，后者按用户和地址隔离。微信登录无需邮件。
- `user_identity_audits` 通过 `user_id` 关联用户，记录注册或关联动作、方式和时间。只在新增外部身份或主动绑定邮箱时写入，不回填历史，不存联系方式、第三方标识、验证码或会话令牌。`phone` 为后续验证器预留，目前没有短信登录入口。
- 微信新用户携带有效邀请码注册时沿用 `credit_rewards` 的唯一归属及发奖快照，身份写入失败则一并回滚。绑定已有账号或新增备用邮箱不发奖。

## 账务和生命周期

预占把可用点数转为冻结。只有成功且审核通过的结果实扣，明确失败或未通过的部分释放。`reconciliation_required` 表示上游副作用或持久化结果需要核对，不能只凭队列状态释放。查询流水时同时核对任务、支付或核销标识以及分摊明细。新任务接受公开模型 ID 与版本、模式和报价 ID，拒绝客户端指定路由或价格。

- `daily_checkin` 按用户和北京时间业务日唯一。配置为 0 时不写签到凭证。`invite_reward` 的受益人是邀请人，每位新用户最多归属一次，不允许自邀。暂停邀请奖励时仅保留零点归属，不生成流水或批次。
- `credit_rewards.settings_revision` 与点数保留发放快照。正数凭证一一关联奖励流水和 `source='reward'` 的额度批次，截止时间为 `2099-12-31 23:59:59+08`。奖励无需订阅，不计入现金收入或可退额度。旧账和已发点数不因配置更新而改变。

## 公开、隐私和删除

- 私人主页以用户归属校验。公开作者来自灵感资产的原生成用户。公开图片、视频和封面要求灵感已发布且审核通过、对应作品审核通过、源任务非隐私、对象尚未物理清理。公开参数只使用发布快照。
- `generation_tasks.is_private` 作用于整组结果。V69 起视频也可设置与解除隐私，升级保留原值。设为隐私时移除关联灵感，取消隐私不会重新发布。从源任务重新编辑或生成时由服务端校验归属和隐私继承。
- 主动删除会话或任务会保留历史记录和账务，并登记清理请求。任务已删除且资产不再有灵感引用时才可清理对象，下架仍算引用。删除灵感但源任务仍在时保留原图。
- `storage_deleted_at` 标记实际清理完成。检查尝试次数、最近错误和下次尝试时间，不能把请求清理当作删除成功。处理中的任务需先完成相关结算。原固定截止时间和主动删除规则并行生效。

## V60 发布、报价和任务

- `image_catalog` 只存一行。更新持有目录锁；`default_id` 用于新会话，`legacy_id` 只供无选模字段的旧客户端访问原款，两者独立。空站均为空。取消原图片单启用索引，不影响 AI 标签分析的唯一索引。
- `image_publications.id` 是公开 ID，绑定单个运行模型及可选草稿；`current_version` 是当前发布版，`sale_revision` 用于识别启停等变化。版本和节点按发布时刻固定，凭据引用指向运行密文，不指向草稿密钥。撤销凭据后不能继续用于新请求。
- `model_draft_versions.price_approved_by/price_scope_digest` 绑定定价权限确认的可售范围。旧版本为空时需重新保存并确认。发布操作及旧 GPT 编辑均保留请求唯一标识、摘要和回执，不写入密钥。业务审计与发布回执在同一事务内写入。
- `generation_tasks.image_publication_id/image_publication_version/image_model_name` 为受理时公开模型及版本，`image_pricing_snapshot` 记录来源、模式、价格版本、命中规格、单价、数量、总额和活动。原有单价与预占列交叉检查。新报价 ID 由唯一索引限制一次受理，旧历史的新增字段为空，不推断当前默认。`task_attempts` 的版本对受理任务和发布节点都有外键约束。

## V61 有序参考图与报价

- `generation_tasks.reference_count` 为空的旧任务按原单键读取；自 V63 起图片任务按协议最多 14 张，视频最多 1 张，恰好一张时兼写原键。新单的 `generation_task_references` 以任务和从 1 开始的位置为主键，同任务内上传不可重复。两条组合外键约束所有者和数量。提交时按上传 ID 加锁、按用户顺序写入，执行时校验数量与连续性。
- `generation_reference_bindings` 合并新关系和旧单键。仍在保留期的任一引用都会阻止清理。任务已终态、已删除并请求清理才可释放其引用。上传行锁内复核状态后清理私有对象；临时上传默认 24 小时到期。
- GPT 2.6 的 `image_parameters.selectedAspectRatio` 与 `ratioSource` 用于恢复原选择与计算依据，实际画幅在 `aspect_ratio`，尺寸在 `image_parameters.size`。有序输入和最终尺寸绑定报价。参考张数用于选价格行，按输出张数预占，按通过审核的成功结果实扣。

## V62 图片规格

`image_publication_versions.adapter` 与型号、草稿来源共同受 `image_publication_profile_ck` 约束。旧 `gpt_image_2` 无草稿，系统定价；`gpt_image_2_standard`、`gpt_image_2_quality` 使用相同上游名但各自锁定草稿和售价。2.5 使用 `gpt_image_25` 或 `gpt_image_25_quality`，2.6 使用 `gpt_image_26` 或 `gpt_image_26_quality`。千问仍为 `qwen_image_3`。未新增关系。

任务的 `image_parameters` 保存实际像素、质量（如有）、格式、原画幅与来源；`image_pricing_snapshot` 保存命中规格、版本和价格。自动推算的画幅按自动档计价，提示词明确命中按命中档计价。单价乘以输出张数，参考图数只选价。

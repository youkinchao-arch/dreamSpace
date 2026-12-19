# 重复迁移归档

2026-11-24 将重复版本 `V19__task_attempt_upstream_request_id.sql` 移出活动迁移目录，保留原内容供历史核对。它与活动目录中的 `V21__task_attempt_upstream_request_id.sql` 字节一致，均只执行 `ADD COLUMN IF NOT EXISTS upstream_request_id text`。活动 V19 保持为原有资费及充值迁移，不重编号任何有效迁移。

本目录不是执行目录。已有库需按原清单、部署记录和实际字段核对已执行内容；本次整理不修改数据库迁移账本，不重跑历史 SQL。V20 与 V23 的图片数量字段语句也重复，但版本各自唯一，保持原名与内容以兼容已有记录。

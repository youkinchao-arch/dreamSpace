# 视频渠道接入样例

[管理员操作](admin.md#发布视频模型) · [部署与恢复](../operations/deployment.md#v64-私密视频) · [请求实现](../../services/generation-worker/src/main/java/com/dreamspace/worker/VideoGateway.java)

## V13 与 V14 文字和参考素材生视频

以下按中转站文档和本机模拟响应整理，示例不含真实地址和密钥。V13 对应 MiniMax H3（20、30 秒），V14 对应 Muse Video（4–30 整秒）。均支持纯文字，输出单段、720p、16:9 或 9:16。H3 可用独占一行的 `------` 分开两段提示。可选素材仅匹配下列精确绑定。使用原文字模式报价，不更改发布版本。添加素材时，在下方示例的 JSON 中追加对应数组（空数组省略）：

| 协议与型号 | 图片数组 | 视频数组 |
| --- | --- | --- |
| V13 · `MiniMax-H3-nsfw` | `images`，最多 9 张 | `videos`，最多 3 段 |
| V14 · `Muse Video 2.0` | `reference_images`，最多 20 张 | `reference_videos`，最多 2 段 |

数组元素是可直接访问的 HTTPS 链接。每类从 1 编号，保持各自的顺序；提示词可写 `@图片1`、`@视频1`。不发送首尾帧字段、站内对象键、账号或报价信息。上传文件只提供 30 分钟内的授权地址，转存后不再有效。直链只检查 URL 和域名，不下载外部文件验证内容。兼容范围依据渠道资料和隔离模拟请求，未做真实计费视频联调。

- 基础地址不含 `/v1`。提交、查单、下载均对原节点使用 `Authorization: Bearer <密钥>`。提交 `POST /v1/videos`，JSON 示例：`{"model":"Muse Video 2.0","prompt":"山间的云缓慢飘动","duration":5,"resolution":"720p","aspect_ratio":"16:9"}`。返回 2xx 和合法顶层 `id` 代表已受理。渠道不提供提交幂等，未确认受理时不自动重发。明确拒绝需 HTTP 400、401、403、404 或 422、有 `error` 对象且无 `id`。
- 每约 8 秒查 `GET /v1/videos/{id}`，须 200 且 `id` 对应。状态 `queued`、`in_progress` 继续；限流或回执不明退避至最多 45 秒。最多 180 次或 2 小时，先到转核对。`failed`、`cancelled`、`canceled` 确认失败；`completed` 从同一节点 `GET /v1/videos/{id}/content`。忽略回执中的外链，不跟随重定向。
- 下载需 HTTP 200 和 `video/mp4`；本站为转存设置 2 小时恢复窗口，不代表上游保留期限。交付分辨率限 1280×720 或 720×1280；下文说明 H3 特例和审核规则。详见[管理操作](admin.md#发布视频模型)。

下列 V11/V12 使用本站 V64 适配器要求的**兼容网关协议**，根据隔离模拟请求及回执脱敏整理，不是厂商原生接口的验证结果。域名、任务号、有效期、凭据和图片内容均为示意。请渠道逐项核实，尤其是鉴权、图片数据、结果来源和有效期。若渠道返回异域 CDN、需要凭据下载、缺有效期或只支持公网图片链接，不能直接填入上线。预览启用不会向渠道试发订单。

在「模型配置 → 视频模型」填 HTTPS 基础地址，如 `https://video.example.invalid`。有业务前缀时保留前缀，不含下面的协议路径、查询串、锚点或账户信息。主、备须支持同一型号与规格。POST 为 JSON；以下两种协议查询时沿用各自的 Authorization。结果为单一 JSON 对象，最多 65,536 字节，不能有重复键或尾随内容。accepted 任务号为 1–160 位英文字母、数字、下划线或短横线，同一渠道不可复用。查询须 HTTP 200，任务号须原样返回。

## V11 · 单首帧

协议 `vidu_video`。PNG 或 JPEG 原图以 data URI 传入，按图决定方向，不另传画幅。时长为整数 5 或 10，清晰度小写 `720p` 或 `1080p`。

```http
POST /ent/v2/img2video
Authorization: Token <密钥>
Content-Type: application/json

{"model":"viduq4-preview","images":["data:image/png;base64,<图片>"],"prompt":"山峦上方的云缓慢飘过","duration":5,"resolution":"720p","audio":false}
```

受理（2xx）：`{"task_id":"job_11","state":"created"}`。查询 `GET /ent/v2/tasks/job_11/creations`。等待状态为 `created`、`queueing`、`processing`，失败为 `failed`、`canceled`。成功必须恰好一段：

```json
{"task_id":"job_11","state":"success","creations":[{"url":"https://video.example.invalid/clip/11.mp4?sig=example","expires_at":"2030-01-10T12:00:00Z"}]}
```

## V12 · 文字或单图

协议 `bailian_video`，同一配置按模式选型号。两种 POST 均需异步请求头。清晰度大写 `720P` 或 `1080P`；文字可选 `16:9` 或 `9:16`，单图按原图方向且不传 ratio。

```http
POST /api/v1/services/aigc/video-generation/video-synthesis
Authorization: Bearer <密钥>
X-DashScope-Async: enable
Content-Type: application/json

{"model":"happyhorse-1.0-t2v","input":{"prompt":"镜头缓慢推向海岸"},"parameters":{"duration":10,"resolution":"1080P","ratio":"9:16"}}
```

单图时替换上述请求体：

```json
{"model":"happyhorse-1.0-i2v","input":{"prompt":"海浪拍打岩石","img_url":"data:image/jpeg;base64,<图片>"},"parameters":{"duration":5,"resolution":"720P"}}
```

受理（2xx）：`{"output":{"task_id":"job_12","task_status":"PENDING"}}`。查询 `GET /api/v1/tasks/job_12`。等待为 `PENDING`、`RUNNING`，失败为 `FAILED`、`CANCELED`。成功示例：

```json
{"output":{"task_id":"job_12","task_status":"SUCCEEDED","video_url":"https://video.example.invalid/clip/12.mp4?sig=example","expires_at":"2030-01-10T12:00:00Z"}}
```

## 拒绝、查单和转存

- V11、V12 的明确拒绝均在顶层返回 `{"accepted":false,"code":"bad_request"}`，HTTP 400、401、403、404、422 或 429，且不能含任务号字段。仅 HTTP 429 且 `{"accepted":false,"code":"capacity","retryable":true}` 才允许从主节点切到同款备用一次。无明确回执、超时、重复号等转人工核对，不自动重发。
- V11、V12 已受理订单只向原节点查询。首次约 2 秒，其后退避至 45 秒，最多 180 次或 2 小时，先到为准。有效成功结果需有未来的 UTC 时间戳和与基础地址协议、主机、端口写法一致的绝对地址（最多 8192 字符，无用户信息及锚点）。保留足够下载时间，剩余不足 120 秒会告警。下载以 GET 直接返回 HTTP 200、`Content-Type: video/mp4`，不跟随重定向，不转发密钥。请求超时 60 秒，读取响应体限 90 秒。
- MP4 非空、最多 100,000,000 字节，单 H.264 视频轨（8 位 4:2:0、方形像素、无旋转），可选单 AAC 音轨。横屏 1280×720 或 1920×1080，竖屏宽高对调。时长误差最多 0.5 秒；容器、视频轨与完整解码均校验。本站抽取 JPEG 封面，不修复损坏文件。地址过期、内容异常、转存不完整时不交付；自动转存最多尝试 4 次，必要时提前转核对。
- 仅 MiniMax H3 的 20 / 30 秒 720p 订单额外接受 QuickTime（`qt  `）封装和与画幅相符的 1344×768 / 768×1344。先完整验证源文件；只差封装则无损转封装，特殊尺寸按比例缩至 1260×720 或 720×1260，居中各补 10 像素，保留原 AAC 音轨（如有）。输出再次验证，包括解码、帧数和时长。标准 MP4 不转换，其他协议不适用这些特例。
- 私有转存、成片与封面回读均通过后，按「风控审核」的图片和视频共用开关处理。关闭则自动通过并结算，开启则人工通过后结算。核对按[管理指南](admin.md#视频审核与核对)操作，工单只记平台任务号和脱敏凭证编号，不粘贴渠道密钥、图片、签名链接或提示词。

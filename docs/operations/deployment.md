# Linux 主机一键安装

[首页](../../README.md) · [管理员首次设置](../guide/admin.md) · [运行和恢复](runbook.md)

## 第一次安装

先备好 **PostgreSQL 15+ 专用空库、独立 Redis 及 S3 兼容私有桶**。在 Linux 主机上，用可执行 sudo 的账号粘贴下面这一行。若已是 root，去掉 `sudo`。

```bash
git clone --depth 1 --branch main https://github.com/youkinchao-arch/dreamSpace.git && cd dreamSpace && sudo ./install.sh
```

**主机没有 Git 时**，只需把 [install.sh](https://raw.githubusercontent.com/youkinchao-arch/dreamSpace/main/install.sh) 下载到主机上的空目录，执行 `sudo bash install.sh`。脚本自动安装 Git 并下载 main 到当前目录下的 `dreamSpace`。主机已有 curl 时也可以直接在空目录执行下面这一行。两种首装方式任选一种，安装后进入 `dreamSpace` 目录运行维护命令。

```bash
curl -fsSL https://raw.githubusercontent.com/youkinchao-arch/dreamSpace/main/install.sh -o install.sh && sudo bash install.sh
```

**在哪里填写？就在执行这条命令的终端。** 首次安装会依次询问下表中的信息。密码和密钥输入时不会显示字符，输入完成后按回车。只需要设置一次管理员初始密码，内部密钥、队列和节点标识由程序生成。

| 终端提示 | 填写示例与说明 | 安装后对应的配置键 |
| --- | --- | --- |
| 1/3 PostgreSQL | `db.example.com:5432/dreamspace`，最后一段是已创建的数据库名。再分别填写数据库用户名和密码 | `DATABASE_URL`、`DATABASE_USERNAME`、`DATABASE_PASSWORD` |
| 2/3 Redis | 填 `cache.example.com:6379` 后单独输入密码。也可直接粘贴完整连接串，如 `rediss://cache.example.com:6380/0`。完整串需要自带认证，保留字符用百分号编码 | `REDIS_URL` |
| 3/3 对象存储 | 例如 `https://s3.example.com`，只填服务端点。另填桶名、Access Key、Secret Key、Region 和寻址方式 | `OBJECT_STORAGE_ENDPOINT`、`OBJECT_STORAGE_BUCKET`、`OBJECT_STORAGE_ACCESS_KEY`、`OBJECT_STORAGE_SECRET_KEY`、`OBJECT_STORAGE_REGION`、`OBJECT_STORAGE_PATH_STYLE` |
| 管理员初始密码 | 工号默认 `admin`。现场设置并再次输入，至少 12 个字符且最多 72 个 UTF-8 字节 | `ADMIN_EMPLOYEE_NO`、`ADMIN_PASSWORD` |

连接参数保存在**目标主机的 `/etc/dreamspace/settings.env`**。首次安装无需编辑仓库里的任何文件，也不用去管理台填写这三项连接信息。代码仓库中的 [`.env.example`](../../.env.example) 只有示例，脚本不会自动加载它。请勿把真实配置、密钥、数据库备份或业务图片提交到 GitHub。

**管理端首个工号**默认为 `admin`，交互安装只需设置初始密码。用文件安装时可通过 `ADMIN_EMPLOYEE_NO` 指定其他工号。管理机核对身份后，在迁移事务中为 `SUPER_ADMIN` 补齐操作日志权限 `admin.auth`。只有 `admin_users` 为空时才创建首个超级管理员，数据库保存 BCrypt 密码哈希。已有账号以数据库为准，修改 `ADMIN_PASSWORD` 不能重置密码。

新账号在显示“已就绪”前会通过本机网关完成登录、查询会话、读取操作日志、退出和退出后失效检查。自检更新该账号的最近登录时间，退出审计的请求编号以 `install-check-` 开头。自检不会连接外层反向代理，使用管理域名时还要从浏览器核对外部入口。

安装器自动下载并校验构建工具，以独立账号构建，检查依赖、生成密钥、执行数据库迁移、启动 systemd 服务、验证页面和接口。看到“造梦空间已就绪”后即可访问。首次下载耗时取决于主机网络。若已克隆过仓库，进入 `dreamSpace` 后只运行 `sudo ./install.sh` 即可，不需要重新克隆。

### 打开两个页面

- **用户端**默认访问 `http://主机地址/`。首次验证请使用内网，或在自己电脑执行 `ssh -N -L 8080:127.0.0.1:80 登录用户@主机地址`，再打开 `http://127.0.0.1:8080/`。
- **管理端**默认仅本机访问。如需直接用服务器 IP 或管理域名登录，见[管理端远程访问](#管理端远程访问)。保留默认配置时，在自己电脑执行下方命令，保持终端打开，再用浏览器访问 `http://127.0.0.1:9080/`。使用 `admin` 和刚设置的密码登录。

```bash
ssh -N -L 9080:127.0.0.1:9080 登录用户@主机地址
```

管理端与用户端账号独立。新库没有用户作品，灵感页可能为空。可先在“用户管理”中创建普通用户。邮件注册、真实图片生成和收款分别需要在“系统设置”与“模型配置”中配置相应服务，参见[管理员指南](../guide/admin.md)。安装不会发送邮件、创建支付订单或调用付费模型。

## 管理端远程访问

**已有主机**在管理机的 `dreamSpace` 目录操作。先确认防火墙和云安全组只允许管理网或可信代理访问 9080。把下面的 `10.0.0.15` 换成**管理机网卡上的内网 IPv4**，可用 `ip -4 addr` 查看。管理员电脑的地址用于安全组来源限制。云厂商映射的公网 IP 通常不在本机网卡上。

```bash
sudo ./install.sh apply --admin-bind 10.0.0.15
```

在能连到该内网的电脑打开 `http://10.0.0.15:9080/` 验证页面。HTTP 传输明文，正式登录用 HTTPS 或 SSH 隧道。若旧脚本的 `./install.sh --help` 没有 `--admin-bind`，先在跟踪 main 的干净仓库执行 `git pull --ff-only origin main` 更新安装脚本。此操作无需重编译或重新初始化数据库。请先核对配置文件中其他待应用改动，`apply` 会一起应用，并短暂重启该机服务，建议在低峰期执行。

**首次安装**可直接执行 `sudo ./install.sh --admin-bind 10.0.0.15`，仍只需填写三项依赖和管理员初始密码。省略参数时，新装和未设置该字段的旧主机都保持本机访问。管理入口只在 `all` 或 `admin` 角色启用。用户节点与 Worker 不接收管理入口配置。

**设置保存在管理机的 `/etc/dreamspace/settings.env`**。命令行参数优先于文件里的 `ADMIN_BIND`。也可用 `sudoedit /etc/dreamspace/settings.env` 修改下列字段，再执行 `sudo ./install.sh apply`。旧文件缺少的字段可以新增，已有字段直接改值，不能重复。

| 字段 | 填写方式 |
| --- | --- |
| `ADMIN_BIND` | 默认 `127.0.0.1`。推荐指定管理机内网 IPv4。`0.0.0.0` 监听所有 IPv4 网卡，包括可能对公网可达的网卡，须提前限制来源。浏览器使用实际地址 |
| `ADMIN_PORT` | 默认 `9080`。若有冲突，可改用其他空闲端口，并同步调整安全组、代理或 SSH 转发目标 |
| `ADMIN_PUBLIC_URL` | 默认留空。HTTPS 代理改写 Host 时，填写浏览器使用的完整入口，如 `https://admin.example.com` 或 `https://admin.example.com:8443`，不含路径、参数和凭据 |

**使用 HTTPS 管理域名**时，可信代理和管理端同机可保留 `127.0.0.1`，异机则绑定管理机内网地址，并限制仅代理可连接。参见[HTTPS 反向代理与隧道](#https-反向代理与隧道)。不要向公网开放明文管理端口或内部 8082。

**核验与收回访问**。运行 `sudo ./install.sh status` 查看当前监听地址。在管理网验证页面、登录和退出，检查非授权网络无法访问。若要恢复本机监听，执行 `sudo ./install.sh apply --admin-bind 127.0.0.1`。如另有 HTTPS 代理，需同时关闭代理的对外路由、清空 `ADMIN_PUBLIC_URL` 后应用，并收回相关安全组规则。切换失败时安装器会尝试恢复上一份可用配置，详见[升级、回退和故障处理](#升级回退和故障处理)。

## 修改连接信息

在目标 Linux 主机执行。`sudoedit` 打开的是含敏感信息的文件，请在可信终端操作。保存后从仓库根目录运行后两条命令。

```bash
sudoedit /etc/dreamspace/settings.env
sudo ./install.sh apply
sudo ./install.sh status
```

- 修改数据库连接用完整的 `jdbc:postgresql://db.example.com:5432/dreamspace?sslmode=verify-full`。用户名和密码分别填写，避免明文进入 URL。使用受信任的证书链，私有 CA 需为检查进程与运行服务提供可读的 CA 证书文件。
- Redis 文件值写完整 `redis://` 或 `rediss://` URL。带认证时格式为 `协议://用户名:经百分号编码的密码@主机:端口/库号`。仅有密码时用户名留空、冒号保留。TLS 使用 `rediss://`。多机部署时不要填各机各自的 localhost。
- 存储后端默认 `s3-compatible`，区域按桶所在区域填写，默认 `us-east-1`。`true` 表示 `端点/桶名/对象键`，`false` 表示以桶名为子域名。不要把桶名再加到 Endpoint。需授予本桶对象上传、检查、读取和删除权限。安装和 apply 以随机名称在 `dreamspace-install/` 写入短测试内容，回读后只清理本次测试对象。启用版本保留时按存储策略管理探测对象的历史版本。
- 配置文件用 UTF-8，每行 `KEY=value`，值直接填写，不加引号，不写 `export`，不用 `source` 执行。不能有换行、首尾空白、控制字符、`${` 或 `#{` 占位符。只支持模板列出的配置键。
- `apply` 复用内部密钥和原程序，先验证再重启，单机有短暂中断。先备份再改，修改连接不会自动迁移数据库、缓存、桶数据或历史密文。改动共享配置要在所有节点协调执行。首装尚未完成时直接修改文件，再运行 `sudo ./install.sh`。

### 可选的文件安装

批量交付可从模板准备一份文件放在仓库以外。此方式与首次交互填写二选一。

```bash
sudo install -m 600 .env.example /root/dreamspace.env
sudoedit /root/dreamspace.env
sudo ./install.sh --config /root/dreamspace.env
```

每台机器首次只导入一次。后续只编辑 `/etc/dreamspace/settings.env`。保管好导入文件及其备份。不要把密码放在命令参数或 shell 历史里。

## 主机和依赖要求

| 项目 | 条件 |
| --- | --- |
| 操作系统 | Ubuntu 22.04 / 24.04、Debian 12 / 13、Rocky Linux 9、AlmaLinux 9，x86_64，systemd 启动的物理机或云主机 |
| 资源 | 同机试运行建议从 4 核、8 GiB 内存、20 GiB 可用磁盘开始。根据图片峰值、编译、日志、保留版本和压测结果扩容，建议值不代表容量保证 |
| 基础命令 | Bash 和 root 或 sudo。单独运行安装脚本时由脚本补齐 Git 和其他构建依赖 |
| 数据库 | 专用 PostgreSQL 15+ UTF8 数据库，默认 schema 为 public。账号能在该库建表、索引、函数、触发器和 pgcrypto 扩展。托管数据库可由 DBA 预装 pgcrypto。限制账号与可访问来源，勿用全局超级用户 |
| Redis | 独立 Redis 6.2+ 单写入口，可使用托管服务的主地址。需支持 Streams、消费组、XPENDING、XCLAIM、Lua、会话与 TTL。启用持久化、容量告警和不淘汰队列的策略。不要使用分片 Cluster 地址或只读副本 |
| 存储 | S3 兼容私有桶和受限密钥，服务支持 SigV4。主机时间同步，TLS 证书有效。不要公开桶 |
| 构建网络 | 可访问发行版软件源、GitHub 及其下载域名、Corretto、Maven Central、Node.js 和 npm registry。Maven 下载失败时自动换到 Google 公共镜像重试一次。工具 URL 与摘要见 [build.py](../../deploy/build.py)，不需要 GitHub Release 产物或容器运行时 |

推荐先安装到新建的专用主机。首次准备系统工具需系统包管理器可用。使用 [Linux 安装工作流](../../.github/workflows/host.yml) 可以在独立环境重做验证。实际云网络、托管数据库权限、桶策略、证书、流量承载及恢复时间需在自己的环境验收。

### 网络入口

| 监听地址 | 用途和访问范围 |
| --- | --- |
| `0.0.0.0:80` | 默认用户站点和 `/api/user/`。安装前限制云安全组来源。可用 `USER_BIND` 和 `USER_PORT` 指定本机 IPv4 和端口 |
| `127.0.0.1:9080` | 管理站点和 `/api/admin/` 的默认入口。仅管理机可用，参见[管理端远程访问](#管理端远程访问) |
| `127.0.0.1:8081/8082/8083` | 用户 API、管理 API、Worker 内部端口，不对外开放 |
| 统一 HTTPS 域名 | 生产流量在可信负载均衡或反向代理终止 TLS。将用户站点的 `USER_PUBLIC_URL` 设为同一个 `https://实际域名`，只允许入口访问后端。保留 Host，限制上传 50 MiB 以内，仅按健康状态分流，禁止自动重试写请求 |

各入口同源转发，各自拒绝另一端 API 和 `/actuator/*`。负载均衡对用户入口使用 `GET /healthz`，健康时返回 200 和 `ok`。HTTPS 域名用于转发头及用户支付返回地址。使用前核对渠道配置、可信来源和回调地址。安装器不会自动开放防火墙、配置域名、签发证书或接管其他网站。8081 至 8083 只需在相应角色主机的本地可用。

### 可选的城市天气

**一键安装无需额外填写天气参数或申请密钥。** 城市索引已包含在源码里。要让站点能查询天气，请让每个 `user-api` 节点能解析 `api.met.no` 并通过 HTTPS 访问其 443 端口。无需为此开放入站端口。内网无法出站时，登录、创作、付款与安装健康检查仍可使用，天气会提示暂不可用或标示上次预报。

- 在用户站点点「选择城市」，手选城市并检查温度、预报时段和更新时间。天气接口使用 `/api/user/weather/城市编号`，和其他用户接口一起转发。返回 404 时确认用户前端和 API 的版本一致。503 时检查 DNS、出站 HTTPS、系统时间及 Redis，稍后重试，避免高频轮询。
- 「使用当前位置」依赖浏览器安全上下文和用户授权。生产入口使用 HTTPS 并允许本站使用定位权限。局域网明文 HTTP 或禁用定位时可手选城市。
- 部署运营方应阅读并遵守 [MET Norway 服务条款](https://docs.api.met.no/doc/TermsOfService.html) 与[许可说明](https://docs.api.met.no/doc/License.html)。应用标识指向本项目公开仓库。独立分发修改版时维护可联系的项目标识并保留署名。天气提供方不保证持续可用。

### HTTPS 反向代理与隧道

让外层代理处理证书并限制可访问的域名。管理域名的整个根路径转发到管理站点（默认 HTTP 9080），用户域名转发到用户站点（默认 HTTP 80）。每个站点的首页、静态资源和 API 走同一个入口。保留浏览器发送的 `Origin`、`Referer` 和 `Authorization`，禁用 API 缓存。无需改 Java 白名单或手改生成的网关文件。

| 外层代理的行为 | 需要的设置 |
| --- | --- |
| 保留浏览器访问的 Host，包括非标准端口 | 登录可免填公开地址。未配置时，内置网关仅在 HTTPS 来源的主机和端口与 Host 完全一致时恢复 HTTPS 协议 |
| 把 Host 改为内网地址或去掉非标准端口 | 在对应站点的主机上设置下方的公开地址，填浏览器实际使用的 HTTPS 域名和端口 |
| 用户端启用支付或部署多个用户节点 | 在所有用户节点填写相同的 `USER_PUBLIC_URL`。它还决定支付成功和取消后的返回地址 |

用 `sudoedit /etc/dreamspace/settings.env` 修改对应行。下例为一体机，分开部署时只在管理机设置 `ADMIN_PUBLIC_URL`。域名和端口换成自己的，默认 443 可省略。请勿填路径、通配符或多个地址。

```dotenv
ADMIN_PUBLIC_URL=https://admin.example.com:8443
USER_PUBLIC_URL=https://gallery.example.com
```

保存后执行 `sudo ./install.sh apply` 和 `sudo ./install.sh status`。已指定入口时，只匹配该站点配置的 HTTPS 来源，同时保留内网 HTTP 同源直连。修改域名时同步更新此处。旧版本请先按[升级步骤](#升级回退和故障处理)更新程序，升级前保持已生效的配置不变。

同机 Nginx 可在管理域名的 HTTPS 虚拟主机内使用以下配置。只接收预期域名的流量，管理网以外的来源应在入口处限制。非标准端口用 `$http_host` 一并传递。

```nginx
location / {
    proxy_pass http://127.0.0.1:9080;
    proxy_set_header Host $http_host;
}
```

从实际域名验证时，把下面示例的两个地址一起替换。匿名请求应返回 **401**，表示已通过同源检查并到达会话校验。用户端使用用户域名和 `/api/user/auth/me`。再从浏览器登录、刷新并退出，确认会话查询返回 200，退出返回 204。

```bash
curl -sS -o /dev/null -w '%{http_code}\n' -H 'Origin: https://admin.example.com:8443' https://admin.example.com:8443/api/admin/auth/me
```

### 管理端登录排查

**先看浏览器中失败的请求。** 在开发者工具的“网络”面板核对请求路径、状态码和响应类型。不要复制密码、Authorization 请求头或会话令牌。匿名打开 `/api/admin/auth/me` 应得到 HTTP 401 的 JSON 错误，这可以用来确认代理把请求送到了管理 API。

| 现象 | 处理方法 |
| --- | --- |
| 内网或 SSH 正常，域名能打开首页，接口返回 404、HTML 或跳转 | 把整个管理域名的根路径代理至管理站点，完整保留 `/assets/` 和 `/api/admin/`，不要去掉前缀或套一层 `/admin/` |
| HTTPS 登录返回 403 和 `Invalid CORS request`，或提示请求来源不一致 | 先看[代理与隧道配置](#https-反向代理与隧道)，核对浏览器来源、代理发往站点的 Host 及公开地址。不要删除 Origin、关闭跨域检查或修改账号权限 |
| `POST /api/admin/auth/login` 返回 401 | 检查数据库工号、当前密码和启用状态。已有账号不能用初始配置密码兜底 |
| 登录返回 403 的 JSON | 账号没有有效权限，请由已有超级管理员检查角色。只有配置工号且旧库为空时，按下文先升级原管理机 |
| 登录成功后刷新或退出返回 403，或超管读取日志返回 403 | 执行管理机升级，再退出并重新登录。新版仅对操作日志要求 `admin.auth`，普通工号的本人会话和退出仍需有效登录 |
| 登录后查询会话返回 401 | 核对代理保留 Authorization、Redis 正常、会话未过期。退出后查询原会话返回 401 属于正常结果 |
| 登录返回 503 | 核对数据库连接与表权限。生产服务查库失败会停止登录，不使用配置密码签发会话 |

使用同机外层 Caddy 时，在受控入口中配置管理域名，保留既有证书和来源限制。

```caddyfile
https://admin.example.com {
    reverse_proxy 127.0.0.1:9080
}
```

代理在另一台主机时，改用管理机内网地址，并只允许可信代理访问。具备操作日志权限的工号可在登录后打开“操作日志”验证权限。

## 多节点

默认一台主机即包含全部组件。流量或队列增加时再加节点，数据库、Redis、桶和业务凭据加密密钥必须共用。**同一业务环境只初始化一台管理机**。

| 角色 | 安装方式 | 启动内容 |
| --- | --- | --- |
| `all` | 默认首装 | 单套管理端、用户站点、两套 API 和 Worker |
| `admin` | 希望完全分离时首台改为 `sudo ./install.sh --role admin` | 仅管理站点和 admin-api，也是唯一迁移执行者 |
| `server` | 加入现有环境，默认加入角色 | 用户站点、user-api 和 generation-worker |
| `user` | 单独扩容用户流量 | 用户站点和 user-api |
| `worker` | 单独扩容生成能力 | 仅 generation-worker，不开网页端口 |

**第一步，在已安装的管理机仓库导出一次。**

```bash
sudo ./install.sh export --output /root/dreamspace.join
git rev-parse HEAD
```

记录正在运行的提交，可用 `sudo ./install.sh status` 核对。通过加密通道把导出文件送到目标主机的 `/root/dreamspace.join`，由 root 持有且权限 `0600`。该文件含共享依赖凭据和业务解密密钥，禁止上传至仓库、公开链接或聊天。它不含管理员密码、管理签名密钥和原机节点标识。若使用普通 SSH 账号，先在仅该用户可访问的位置接收，再以 `sudo install -m 600` 放到目标位置，按安全流程处理传输副本。

**第二步，在新主机克隆同一提交，选择需要的角色。** 下方按同时扩容用户和 Worker 演示。单独扩容把 `server` 改成 `user` 或 `worker`。

```bash
git clone --branch main https://github.com/youkinchao-arch/dreamSpace.git
cd dreamSpace
git checkout --detach 管理机正在运行的完整提交号
sudo ./install.sh --role server --join /root/dreamspace.join
sudo ./install.sh status
```

新节点自动生成独立身份，只校验已有数据库版本。不要把首机的 `identity.env` 或整个已安装系统盘克隆成多个在线节点。导出后若更改过连接地址，重新导出一份新文件。管理机迁移需要先隔离原机、恢复原身份及配置，避免两个管理端同时工作。

**第三步，确认分流。** 用户入口加到负载均衡，检查每台 `/healthz`。验证在 A 登录的测试用户能在 B 查询会话、B 退出后 A 失效。Worker 通过共享消费组自动协作，无需注册到 HTTP 入口。观察各自的消费心跳、待确认消息、数据库任务、审核和账务。扩机器不改变模型主备、平台并发、预占和结算规则。

### 配置和版本放在哪里

| 主机路径 | 用途 |
| --- | --- |
| `/etc/dreamspace/settings.env` | 日常编辑的连接信息、管理机的初始工号密码、可选网站设置。root 0600 |
| `/etc/dreamspace/identity.env` | 仅系统管理人员保管的节点身份、环境 ID、共享解密密钥及管理机签名配置。不可随意重建，遗失可能导致历史密文无法读取 |
| `/etc/dreamspace/versions/`、`state.conf` | 各版本的受保护配置、systemd 服务文件、当前和上一版指针。不要直接编辑。备份时与身份配置一起加密保管 |
| `/opt/dreamspace/releases/` | 只读的程序、静态页面、SQL、主机组件和文件校验清单。运行时独立于克隆目录 |
| `/opt/dreamspace/tools/`、`/var/cache/dreamspace/` | 独立版本的工具及低权限构建缓存 |
| `/var/log/dreamspace-installer/`、systemd journal | 构建日志和服务日志。分享故障信息前先脱敏 |

## 升级、回退和故障处理

[值班手册](runbook.md)包含备份、停写、故障分析及恢复。只在排空流量与在途任务、核验备份可恢复并确认版本兼容后升级。以下适用于跟踪 main 的首机，固定提交的从机需另行检出目标提交。

先运行 `git status --short`。如果曾手改 `deploy/gateway.py` 等文件，请先另存并核对差异，再使用干净的 main 工作区升级。不要强制覆盖现场改动。升级和修改配置分开执行。

```bash
git fetch origin main
git merge --ff-only FETCH_HEAD
sudo ./install.sh upgrade
sudo ./install.sh status
```

- 同一台机器重复执行 `sudo ./install.sh` 会复用已有密钥、启动并检查原版本。更新 Git 后需显式升级，避免误换运行版本。
- **首次启用 4:5 比例**时，多节点环境先暂停新任务并排空队列，所有处理生图的 Worker 和用户 API 更新到同一版本后再恢复流量。旧 Worker 无法处理新比例。回退前用新版 Worker 处理完已排队和执行中的 4:5 任务，保留历史任务和点数流水。此次比例更新不需要数据库迁移。
- `upgrade` 会按当前提交构建应用并生成网关配置。`apply` 只把配置应用到已安装的产物。就绪检查会比对该机网关实际返回的首页与发布目录的 `index.html`，并携带来源检查会话接口。若本机检查通过但公网仍显示旧页面，核对负载均衡中的其他节点、代理和浏览器缓存，再通过真实域名复验登录。
- 从 V49 或更早版本升级时，由原管理机先应用 V50，再更新服务节点。迁移只添加核对记录表和索引，历史任务与点数保持原样。旧 Worker 产生的待核对记录需在[管理端逐笔核对](../guide/admin.md#处理预占中的任务)。新 Worker 负责新任务的自动核对。回退前检查未完成核对，保留新表及已结算结果。
- V51 增加 AI 标签模型配置、系统标签和任务标签元数据。V52 将标签分析模型扩展为多条独立配置，并以部分唯一索引保证同时最多一个启用。现有安装器按清单自动发现 SQL，升级前仍须完成数据库备份并通过隔离迁移测试。V51/V52 都不修改 `model_endpoints`，不调用外部 AI，不生成任务、不改变点数流水。迁移创建的分析开关默认关闭，当前版本不支持开启。回退应用时保留 V51/V52 表和标签数据，禁止手工逆向删除。
- 灵感首页使用 V10 的分类和 V51 的标签关系，在 V52 基线上无需新迁移。用户端静态文件和用户 API JAR 须取自同一次构建。多节点升级时逐个摘流更新，全部用户服务节点就绪后再开放新版页面，避免新页面访问旧接口。
- Linux 安装器在 `all`、`server` 和 `user` 节点的版本清单中记录 `inspiration-discovery`。启动时经当前用户站点的实际网关检查 `GET /api/user/inspirations/feed?category=recommended&limit=1` 和 `GET /api/user/inspirations/tags?category=recommended&limit=1`。两者都应返回 200，前者包含 `items`，后者是数组。空库允许空列表。若检查失败，核对网关、用户 API 版本和标签表。仅管理和仅 Worker 节点不执行这两项检查。
- 回退时保持用户页面和用户 API 版本一致。旧版清单缺少该能力标记时按原流程检查，保留原数组接口 `GET /api/user/inspirations`。本机开发环境另用 `scripts/verify-services.sh` 验证 5173 代理和后端健康。
- V52 会把旧单条 `ai_tag_model_config` 中的配置迁移为 `AI_TAG_DEFAULT`，并保留旧表供回退读取。管理端标签模型的新增、编辑、启用切换和删除均记录非敏感审计。发布后请在 5174 的“模型配置”页核对列表和当前启用项，再在系统设置确认分析开关仍为关闭。
- **旧版管理机修复登录**也用上面的 `upgrade`。即使没有新增迁移，原管理机仍会补齐 `admin.auth` 及其与 `SUPER_ADMIN` 的关联。现场手工补过的权限名称和关联保留。若管理员表为空，先核对 `/etc/dreamspace/settings.env` 中的初始工号和密码。若已有任意账号，升级不会新增工号、重置密码、解禁或改派角色，也不会用初始密码试登。升级前请确认已有可用的数据库超级管理员，尤其是曾经依赖配置工号登录的环境。
- `status`、`apply`、回退、已安装主机重跑默认命令和加入的服务节点都不会补建管理员。若首次创建失败，数据库事务回滚。若事务已提交而服务检查中断，保留账号和 `/etc/dreamspace/initial-admin.pending` 中的临时标识，修复后重试原安装或升级命令。仅当新账号仍匹配时继续登录自检。成功后自动清除标识。
- 初始化在 PostgreSQL 事务锁内执行，按整数版本和文件 SHA-256 核对全部迁移。历史 SQL 有漂移、无账本的存量库、环境或密钥不匹配、第二管理机、降级会被拒绝。首次探测仅接入准备好的依赖，已有系统迁移请先从备份恢复到独立环境评估。
- 新增 SQL 时，只有管理机可在完成备份与兼容性评审后执行 `sudo ./install.sh upgrade --backup-confirmed`。数据库提交与进程切换是两个阶段。先升级管理机，再逐一升级摘流的用户节点和排空的 Worker。
- 应用启动或检查失败时，程序会尝试恢复上一个通过检查的版本与配置。中断后重跑 `sudo ./install.sh` 可继续恢复。主动回退使用 `sudo ./install.sh rollback`。没有可用上一版或数据库与旧程序的迁移账本不同会停止，避免自动逆向 SQL。此时保持停写，按恢复方案决定修复或一致性恢复。
- 安装器不会自动删除旧版本、历史配置和备份。留意磁盘空间及敏感文件保留期限，清理前核对当前版本、回退版本和审计要求。

| 现象 | 先检查什么 |
| --- | --- |
| 端口被占用 | 用 `sudo ss -lntp` 核对监听进程。保留已有网站，修改 settings.env 的 `USER_PORT` 或 `ADMIN_PORT` |
| 下载或构建失败 | 查看终端打印的日志路径，检查 HTTPS 出网、DNS、磁盘、内存与代理，恢复后重跑。不得关闭校验或使用未知镜像 |
| Redis、数据库或存储未通过 | 核对 settings.env、网络白名单、证书、密码编码、桶区域及寻址方式。SQLSTATE 可辅助 DBA 排查，勿通过删表或清 Redis 解决 |
| 站点无法访问 | 用 `sudo ./install.sh status` 核对监听地址和端口。管理机绑定内网地址时按实际值检查，例如 `curl -fsS http://10.0.0.15:9080/healthz`。默认回环需用 SSH 隧道。再检查路由、防火墙和安全组 |
| 管理域名能打开页面但登录失败 | 核对 `ADMIN_PUBLIC_URL` 与浏览器的协议、域名和端口是否一致，检查代理是否连同 `/api/admin/` 一起转发至管理站点。不要直接连接 8082 |
| 服务未就绪 | 执行 `sudo journalctl -u dreamspace-user-api -n 100 --no-pager`。其他服务名为 `dreamspace-admin-api`、`dreamspace-generation-worker`、`dreamspace-gateway` |
| 管理台发布预检仍提示开发配置或未发现 Flyway 账本 | 该页面按原开发目录及 Flyway / Liquibase 口径检查。主机部署的实际启动入口为 systemd，迁移由安装账本与 `sudo ./install.sh status` 核验，单独复核回退与备份 |

[回到首页](../../README.md) · [技术架构](../architecture/system-architecture.md) · [功能架构](../architecture/functional-architecture.md)

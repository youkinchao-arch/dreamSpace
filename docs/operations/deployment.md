# Linux 主机一键安装与升级

[首页](../../README.md) · [管理员首次设置](../guide/admin.md) · [运行和恢复](runbook.md)

**本次发布：** [梦貘 AI 首页与品牌更新](#梦貘-ai-首页与品牌更新)，数据库沿用 [V70 视频参考素材与注册协议](#v70-视频参考素材与注册协议)，共 67 项迁移。从 V69 升级新增 1 项，从 V58 升级新增 12 项，无需逐版本检出。先核对 [V60 旧 GPT 迁移条件](#v60-图片模型发布与选模)及在途任务。视频需在 Worker 单独准备媒体工具。

## 选择操作

| 主机现状 | 操作 | 成功后核对 |
| --- | --- | --- |
| 新主机，有 PostgreSQL 专用空库、Redis、私有桶 | 按[第一次安装](#第一次安装)在终端执行一行命令，按提示填写连接信息和管理员初始密码 | 默认角色为 `all`。核对用户首页、管理入口和初始工号 |
| 已安装，要发布代码 | 完成[升级前核对](#升级前核对)后运行 [`sudo ./install.sh update`](#选择升级命令)。[旧安装器需先更新一次](#旧主机首次接入) | 运行提交与批准的目标一致，所有节点使用同一版本，账本与目标清单匹配 |
| 只修改了连接、域名或端口 | [应用配置](#修改连接信息)，在原仓库执行 `sudo ./install.sh apply` | 程序版本不变，检查新地址、依赖和权限 |
| 只想检查当前服务 | 在原仓库执行 `sudo ./install.sh status` | 记录运行角色、提交、迁移数量和最高版本 |

首装和升级都由安装器完成构建、数据库核对、服务切换和健康检查。无需手工拷贝页面、替换 JAR 或逐个执行 SQL。每次发布前先看[本版变更](../../CHANGELOG.md)，发布后按[验证清单](#发布验证清单)核对业务入口。程序切换时单机会短暂中断。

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

安装器自动下载并校验构建工具，以独立账号构建，检查依赖、生成密钥、执行数据库迁移、启动 systemd 服务、验证页面和接口。看到“梦貘 AI 已就绪”后即可访问。首次下载耗时取决于主机网络。若已克隆过仓库，进入 `dreamSpace` 后只运行 `sudo ./install.sh` 即可，不需要重新克隆。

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
| 统一 HTTPS 域名 | 生产流量在可信负载均衡或反向代理终止 TLS。将用户站点的 `USER_PUBLIC_URL` 设为同一个 `https://实际域名`，只允许入口访问后端。保留 Host，仅按健康状态分流，禁止自动重试写请求。请求体上限默认 50 MiB，仅[视频参考素材上传](#v70-视频参考素材与注册协议)路径放宽到 100,000,000 字节 |

各入口同源转发，各自拒绝另一端 API 和 `/actuator/*`。负载均衡对用户入口使用 `GET /healthz`，健康时返回 200 和 `ok`。HTTPS 域名用于转发头及用户支付返回地址。使用前核对渠道配置、可信来源和回调地址。安装器不会自动开放防火墙、配置域名、签发证书或接管其他网站。8081 至 8083 只需在相应角色主机的本地可用。

### 可选的城市天气

**一键安装无需额外填写天气参数或申请密钥。** 城市索引已包含在源码里。要让站点能查询天气，请让每个 `user-api` 节点能解析 `api.met.no` 并通过 HTTPS 访问其 443 端口。无需为此开放入站端口。内网无法出站时，登录、创作、付款与安装健康检查仍可使用，天气会提示暂不可用或标示上次预报。

- 在用户站点点「选择城市」，手选城市并检查温度、预报时段和更新时间。天气接口使用 `/api/user/weather/城市编号`，和其他用户接口一起转发。返回 404 时确认用户前端和 API 的版本一致。503 时检查 DNS、出站 HTTPS、系统时间及 Redis，稍后重试，避免高频轮询。
- 「使用当前位置」依赖浏览器安全上下文和用户授权。生产入口使用 HTTPS 并允许本站使用定位权限。局域网明文 HTTP 或禁用定位时可手选城市。
- 部署运营方应阅读并遵守 [MET Norway 服务条款](https://docs.api.met.no/doc/TermsOfService.html) 与[许可说明](https://docs.api.met.no/doc/License.html)。应用标识指向 www.mengmoai.com。独立分发修改版时维护可联系的项目标识并保留署名。天气提供方不保证持续可用。

### HTTPS 反向代理与隧道

让外层代理处理证书并限制可访问的域名。管理域名的整个根路径转发到管理站点（默认 HTTP 9080），用户域名转发到用户站点（默认 HTTP 80）。每个站点的首页、静态资源和 API 走同一个入口。保留浏览器发送的 `Origin`、`Referer` 和 `Authorization`，禁用 API 缓存。无需改 Java 白名单或手改生成的网关文件。

| 外层代理的行为 | 需要的设置 |
| --- | --- |
| 保留浏览器访问的 Host，包括非标准端口 | 仅使用账号密码登录时可免填公开地址。未配置时，内置网关仅在 HTTPS 来源的主机和端口与 Host 完全一致时恢复 HTTPS 协议 |
| 把 Host 改为内网地址或去掉非标准端口 | 在对应站点的主机上设置下方的公开地址，填浏览器实际使用的 HTTPS 域名和端口 |
| 用户端启用微信登录 | 在管理机与全部用户 API 节点填写相同的 `USER_PUBLIC_URL`。它决定登录回调地址和允许发起授权的来源 |
| 用户端启用支付或部署多个用户节点 | 在所有用户节点填写相同的 `USER_PUBLIC_URL`。它还决定支付成功和取消后的返回地址 |
| 用户从设备上传视频参考素材 | 在所有用户 API 节点填写渠道可访问的同一 HTTPS 域名根地址（443 端口）。按 [V70 上传与代理要求](#v70-视频参考素材与注册协议)配置上传上限、限时访问和日志。仅使用公网直链时无需为此配置域名 |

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

### 微信登录

[V54](../../database/migrations/V54__wechat_login.sql) 新增登录设置、审计两张表，以及 `user_auth_identities` 上的微信身份部分索引 `wechat_account_lookup`。建索引时需要扫描身份表，请在升级窗口暂停写入，身份记录较多时先用备份演练并估算耗时。微信登录默认关闭。原账户、支付配置、邮箱登录和奖励不需要微信凭据。未开通微信应用时保持关闭，照常安装或升级。

1. **应用与域名**　电脑扫码需已开通微信登录的网站应用，微信内需已认证并开通网页授权的服务号。请分别核对[网站应用说明](https://developers.weixin.qq.com/doc/oplatform/Website_App/WeChat_Login/Wechat_Login.html)与[服务号网页授权说明](https://developers.weixin.qq.com/doc/service/guide/h5/auth.html)。若需要跨端识别，先核实两个应用归属同一微信开放平台账号。
2. **站点**　在原管理机及每台提供用户 API 的主机，按[HTTPS 配置](#https-反向代理与隧道)将 `USER_PUBLIC_URL` 设置成同一个可信 HTTPS 根地址。重新应用配置，确认后台回调地址为 `https://用户域名/api/user/auth/wechat/callback`，在两个应用分别登记对应的授权域名。回调与用户网关按浏览器使用的小写域名比对来源，省略默认端口 443，保留其他端口。切换域名还会改变支付返回地址，先核对在途支付。
3. **代理**　用户页面和用户 API 使用相同域名、协议和端口。保留浏览器的 Origin、Cookie 和回调查询参数，允许返回 Set-Cookie 和 303 重定向。安装器网关对回调单独设置 `Referrer-Policy: no-referrer`。外层代理须保留该响应头和 `Cache-Control: no-store`。不要缓存、重试或改写认证请求。在网关、负载均衡、观测平台中关闭该路径的查询串、Cookie、请求体及响应体记录。授权码不应出现在日志。全部用户节点使用相同 Redis 和部署密钥。用户 API 需能通过 HTTPS 访问 `api.weixin.qq.com`，浏览器需能访问 `open.weixin.qq.com`。出站代理和请求跟踪也要关闭换码地址的查询串和响应体记录。
4. **后台**　按[管理员指南](../guide/admin.md#配置微信登录)填写对应的 AppID 和 AppSecret。不要把应用密钥写入代码、命令行、部署模板或安装日志。微信登录独立于微信支付和 SMTP。普通邮箱注册、用户在资料中主动绑定备用邮箱仍需邮件服务。两种邮件的验证码不通用。
5. **核验**　含 `wechat-login` 标记的发行版在用户网关执行 `GET /api/user/auth/wechat/options`。首次应用应返回 HTTP 200 且 `website` 和 `service` 均为 `false`。配置后逐台核对实际启用的渠道，所有节点的返回值应一致。此检查不创建授权状态，不请求微信。管理端匿名读取 `GET /api/admin/system-settings/wechat-login` 应返回 401。旧版本使用原清单检查。
6. **真实联调**　仅在测试账号、应用和域名均已获准时开启。用电脑扫码和微信内浏览器分别验证确认、拒绝、超时、首次关联、再次登录与退出。普通手机应显示在微信打开的指引。停用隔离环境发信服务后，确认微信可独立建号、登录，老账号凭原邮箱、密码和拼图绑定，绑定时不新建账号也不发奖。仅在隔离站核对邀请入账、分享回跳和作品下架。若登录异常，按[运行手册](runbook.md#微信登录异常)核对受影响的用户再决定是否关停。安装检查和隔离模拟不能证明真实授权已通过。

自定义代理若按路径放行，需覆盖 `/api/user/auth/wechat/` 下的 `options`、`start`、`callback`、`complete`、`bind`、`register`、`cancel`，以及拼图、注册发码和下方两个资料接口。V54 的 `binding-codes` 已停用，保留原路由以向旧页面返回 410。缓存的旧注册和绑定表单会被拒绝，需重新加载页面并发起授权。

### 梦貘 AI 首页与品牌更新

本次与 V70 使用相同的 67 项迁移。**从 V70 升级新增 0 项**，没有新增端口、依赖、环境变量或手工 SQL。前端构建仅复制正式图标及用户端清单中的静态灵感素材，不发布本机旧原型。站点名称、标题、图标及邮件默认署名更新，不改仓库地址、主机目录、服务标识、本机凭据、原浏览器会话键或历史同意记录。

1. **首装**：在 Linux 备好独立空 PostgreSQL 库、Redis 和私有对象存储，按[第一次安装](#第一次安装)执行 `sudo ./install.sh`。多机按[原有顺序](#多节点)从管理机开始。域名展示不自动配置 DNS、证书或第三方回调。对外开放前按[HTTPS 反向代理与隧道](#https-反向代理与隧道)核对实际站点根地址、`USER_PUBLIC_URL`、微信及支付回调、运营主体与联系渠道。使用自定义邮件模板时另核对手写内容。
2. **升级**：按[升级前核对](#升级前核对)记录当前提交、角色和账本。先摘流、停写、排空任务并备份数据库、Redis、私有对象、密钥、配置及应用制品，在隔离环境验证恢复。原管理机或一体机先执行 `sudo ./install.sh update`；确认账本后，其他节点按[选择升级命令](#选择升级命令)固定到相同提交。用户站与两套 API、管理站须同版。更早版本先满足下方各版本迁移条件。
3. **核验**：各机执行 `sudo ./install.sh status`，确认提交一致、最高 V70、重复执行无新增迁移。按[发布验证清单](#发布验证清单)检查健康和权限。清理代理缓存的首页与图标，核对语言及外观单列菜单、手机图标和滚轮切换。匿名和已登录状态分别打开 `/`、`/#home`，均应显示动态首页。游客看到登录、注册，已登录用户看到可进入个人主页的头像。「入梦创作」对游客先要求登录，已登录时直接进入生成页。「搜索灵感」和 `/#inspiration` 应可匿名浏览、搜索已发布作品。核对灵感和生成页浅色站标透明、深色站标保留底色，检查两端标签页图标、管理台、导出文件及邮件预览。注册三份协议的版本统一为 `2027-01-02`，旧页须刷新重读；已有账号无需补签。
4. **失败与回退**：保持停写，先按[失败与回退](#失败与回退)检查候选状态、配置和账本。仅从 V70 同库升级可在确认兼容后成套恢复原前端、API 和服务配置，刷新前端缓存并复核会话、协议与健康；无须删表或清除浏览器数据。新版本可导入旧版模型工作簿；回退前保留旧导出文件，旧版本不识别新版文件头。若跨越数据库迁移，须遵循对应版本的成套恢复步骤。所有节点核验一致再恢复流量。

### V70 视频参考素材与注册协议

[第 67 项迁移](../../database/migrations/V70__video_reference_materials.sql) 新增 `video_material_uploads`、`video_task_materials` 和 `video_worker_capabilities.supports_materials`。不修改旧任务、报价、发布版本和已有协议记录。注册使用既有 `agreement_acceptances`，新建账号在同一事务内写入三条版本记录。无新增必填环境变量、依赖、端口或公开存储桶。

1. **Linux 新装**：按[第一次安装](#第一次安装)准备独立的空 PostgreSQL 库、Redis、私有对象存储和密钥，视频节点备好 [FFmpeg 与 ffprobe](#v64-私密视频)。运行 `sudo ./install.sh`，然后 `sudo ./install.sh status`。用管理端配置或迁移模型和价格。注册页目前使用服务名称和站点运营方联系渠道，正式开放注册前须补齐真实主体、联系方式并核对数据处理和条款；更新正文版本时同步更新前后端三份版本标识及契约。
2. **旧站升级**：所有机器先运行 `sudo ./install.sh status`。按[升级前核对](#升级前核对)摘流、停写并排空，记录在途任务、预占、模型、价格和审核开关。备份数据库、Redis、私有对象、配置、密钥环及原制品，先隔离恢复并比对。保留安装器要求的运行状态和空闲消费者，原管理机或一体机先执行 `sudo ./install.sh update`，按[确认流程](#选择升级命令)核准迁移。核对迁移和 V69 目录状态后，其他节点以同一提交升级；先确保所有 Worker 均支持素材，再放开用户流量。含旧 Worker 时不开放素材，禁止旧消费者接收新单。跨版升级仍需满足下方各版本条件。
3. **上传与代理**：直接填公网 HTTPS 链接不要求本站有公网入口。设备上传沿用 `USER_PUBLIC_URL`，需是渠道可访问的 HTTPS 域名根地址（默认 443，不能有路径、凭据或参数），使用受信证书。未设置或 HTTP、本机、IP 地址仅可填外链。所有用户 API、Worker 共用私有对象存储和原凭据加密密钥；轮换时保留解密在途数据所需的旧密钥。每台用户 API 提供足够临时空间（最多并发 4 个上传，每个不超过 100 MB）。内置 Caddy 仅对 `POST /api/user/generation/video-materials` 所在路径放宽至 100,000,000 字节，其余路径限制不变。外层代理同步配置请求体上限、上传超时，透传 Content-Length 及 Range。允许限时路径 `/api/user/generation/video-materials/access/{token}` 的 GET/HEAD 与部分响应；关闭该路径的访问日志、缓存和重写跳转，报价、创建接口不记录请求正文或授权值。不要公开源桶。
4. **域名核验**：对直链只检查格式与公网 DNS，不代为下载。仅系统全部回答 198.18.0.0/15 时，对明确提交的公开素材域名通过 Google 与 Cloudflare HTTPS DNS 交叉核验，只发送域名。图片下载的相同兜底仅限内置的两个精确中转图床。混合、私网、核验不一致和超时均拒绝；若代理使用合成地址且 DNS 出口不可达，请为服务提供可信的公网解析。正常公网解析无需额外配置。外链格式及文件内容仍依赖渠道支持。
5. **验证**：各机 `sudo ./install.sh status` 应显示已核对 67 个迁移、最高 V70。重跑新增 0 项。下列查询应为 67 / 70，两张表非空表名，且所有提供视频的活跃节点都支持素材。没有视频节点时不应显示素材入口。用普通用户打开注册页验证三标签、未读阻止和主动勾选，旧页须刷新；核对选择模型、添加和移除参考、过期和报价即可，不必提交计费任务。外网上传另需从渠道侧验证限时访问可达。对比升级前订单、点数和价格，核对 [V69 的目录升级](#v69-创作与模型迁移)和[发布验证清单](#发布验证清单)。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT to_regclass('public.video_material_uploads'), to_regclass('public.video_task_materials');
SELECT count(*), bool_and(supports_materials) FROM video_worker_capabilities
 WHERE ready AND checked_at > now() - interval '90 seconds';
```

**恢复与回退**：发生问题先停写、保留现场并检查原订单及预占。事务失败确认仍在原版本、两张新表未创建后修正重试。数据库已提交但服务未切换时保留标记，在原候选版本修复并按[失败与回退](#失败与回退)恢复；不要仅回滚 JAR、删表或改账本。确需跨版回退，先确认新增订单、授权、账务和素材处置方案，再用同一恢复点的备份整体恢复，避免旧 Worker 误发和重复计费。已过期的授权不能通过重启续期。

### V69 创作与模型迁移

> 本节为 V69 当时的账本和跨版前提。本版最终状态以 [V70](#v70-视频参考素材与注册协议) 为准。

[第 66 项迁移](../../database/migrations/V69__media_and_model_management.sql) 保留已有作品的隐私值和原订单，放开新视频按图片规则设置隐私与发布。新增视频归档、模型迁移权限、检查凭证、操作审计和目录升级队列。管理 API 通过 Maven 打包 Apache POI（`poi-ooxml` 6.0.1）；无新增环境变量、端口、外部服务或客户端 Excel 运行时。导入加密工作簿不超过 4 MiB，反向代理需允许管理站迁移路径 6 MiB JSON 请求，保留鉴权、禁用缓存和请求正文日志。

1. **Linux 首装**：满足[主机和依赖要求](#主机和依赖要求)，准备独立 PostgreSQL 空库、Redis、私有对象存储、密钥及[媒体工具](#v64-私密视频)。执行 `sudo ./install.sh`，再运行 `sudo ./install.sh status`。新库有 44 个内置预设，I35–I39 作为兼容模板，不附赠站点节点和密钥。按[管理员操作指南](../guide/admin.md#模型删除和整站迁移)配置或迁移，初始迁移权限仅授予超级管理员。
2. **旧站升级**：逐机 `sudo ./install.sh status` 记录源版本，按[升级前核对](#升级前核对)摘流、停写并排空，核对在途、冻结、审核开关、模型版本和默认、节点、单价与活动。`update` 在接管前检查服务为运行中；暂停新任务来源，保持旧 Worker 空闲，由安装器切换。若服务已停，参见 [V60 的停服处理](#v60-图片模型发布与选模)。成套备份数据库、Redis、私有对象（含封面）、配置、密钥和制品，先在隔离环境验证恢复。原管理机或一体机先运行 `sudo ./install.sh update`，确认目录升级完成，再按同一提交更新其他节点。全部就绪前不放流，避免混跑旧消费者和新规格。
3. **发布核验**：管理 API 启动时用单独事务升级匹配的原始导入配置。只处理具备价格签核、仍启用、预设独占且草稿与线上一致的指定型号；保留旧发布、节点和旧价，新增档按原模式计价与活动补齐。其他草稿按需人工复核。检查以下查询，三项依次为 66 / 69、待处理 0、未授权归档 0。同版重复执行不重建版本。逐机检查[发布验证清单](#发布验证清单)、心跳、前端资源、视频 Range、广场封面时长与预览声音开关、用户目录和阶梯报价，历史隐私、订单和冻结对照备份。升级前已登录的超级管理员须退出后重新登录，再在「模型配置」右上角确认「导入」「导出」。刷新页面不会更新本次登录的授权；无需导出真实密钥或付费制作。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT count(*) FROM catalog_upgrade_v69 WHERE completed_at IS NULL;
SELECT count(*) FROM video_publications WHERE archived_at IS NOT NULL AND enabled;
```

**从其他站点带入配置**：Git 不会带入另一台机器的模型、凭据和单价。已安装 V58 的站点会保留可迁移的原 GPT；需要复制其他配置时，在源站用超级管理员加密导出，在目标站「模型配置 → 导入」先检查预览。逐项核对默认冲突、未发布修改、启用状态、节点与价格，不覆盖目标站的不同配置。已有可用目录无需重复导入。详见[模型迁移](../guide/admin.md#模型删除和整站迁移)。

**无付费检查**：安装器的 `status` 在 V69 显示「已核对 66 个迁移，最高 V69，本次新增 0 个」。带 Worker 的节点另看消费心跳和媒体能力提示；未配置媒体工具的图片站也可以就绪。视频站需处理媒体未就绪提示，并按 [H3 要求](#h3-转存和共用审核开关)单独核实转码能力。用已登录的用户核对启用的模型、选项和预计点数即可，不必提交任务。

**失败与回退**：先停写，保存迁移账本、目录升级状态和服务日志。迁移未提交时核对事务已回滚及旧制品版本，再同版重试。迁移已提交时不要接入旧版程序；管理 API 启动时目录升级失败会整批回滚。若提示「数据库已升级，服务切换未完成」，保留切换标记，在排除故障并核对原配置后执行 `sudo ./install.sh`，按原候选版本重试，成功后复查 `status`。整站回退先核对升级后新订单、预占、公开状态和新配置，按[失败与回退](#失败与回退)从已验证的成套备份恢复。工作簿只迁移配置，不能替代站点备份。

> 后续章节记录各版本当时的账本与增量。

### H3 转存和共用审核开关

这是 V68 应用补丁，需同步两端页面、两套 API 和 Worker。沿用现有 `generation_review_policy`，无新增环境变量、端口、服务或迁移。升级前确认「风控审核」当前值：**关闭时，新完成校验并保存的视频和图片会自动通过并结算，包含原单恢复；开启则保留预占等待人工审核。** 不改开关，不追溯已进入审核队列的作品。

1. **首装**：按[第一次安装](#第一次安装)备好 PostgreSQL 空库、Redis、私有对象存储、密钥以及 [V64 媒体工具](#v64-私密视频)，执行 `sudo ./install.sh`。启用 H3 前，在每台可领取视频的 Worker 上，以服务账号和服务实际使用的 FFmpeg 核对 `ffmpeg -hide_banner -encoders` 中有 `libx264`，`-filters` 有 `scale`、`pad`、`setsar`，`-muxers` 有 `mp4`。必要时安装可信且具备这些能力的构建。预留原片、转换文件和封面的私有临时空间。通用视频心跳不代替这项检查。新 H3 单提交前专门检查工具，缺失时不提交渠道并释放预占；不影响其他视频协议。
2. **旧站**：逐机 `sudo ./install.sh status`，记录提交、账本、审核开关、队列、冻结及未决原单。按[升级前核对](#升级前核对)停写排空，隔离旧消费者，备份数据库、Redis、私有对象（含封面）、密钥、配置和制品并验证隔离恢复。不要强制结单。原管理机或一体机先 `sudo ./install.sh update`；其余节点逐台 `sudo ./install.sh update --commit 已批准的40位提交号`。同版复跑只核对账本；早于 V68 的站点还须满足下方跨版排空与迁移前提。不混跑不同审核策略的 Worker。
3. **验证**：逐机核对 status、同一提交、65 项迁移最高 V68、进程、视频心跳和[发布验证清单](#发布验证清单)。在隔离环境分别验证开关开、关，确认错误方向或损坏视频不会交付、转换不裁画面，原片及封面回读成功后最多实扣一次。无需生产付费出图或制作。待核对时先核验原渠道与存储，已有回执或结果有效时重试转存，已过期且原受理号可查时继续查单。见[视频审核与核对](../guide/admin.md#视频审核与核对)。
4. **失败和回退**：暂停受影响模型新单，保留事件、受理号、回执和预占，排查工具、空间、存储及账务，不重新提交制作。保持停写并核查新增订单和结算；同 V68 且清单一致时按[失败与回退](#失败与回退)恢复已验证的整套网页、API、Worker 和配置，旧 Worker 仍会要求视频人工审核且不能兼容上述特殊原片。跨版按下方 V68 要求前向修复或核对增量后成套恢复，不能直接倒退账本或重扣已结算订单。

### Z-Image 参考图与提示词限制

这是 V68 应用补丁，涉及用户网页、用户 API 和生成 Worker。无需新配置、凭据、依赖、服务、端口或数据库迁移。仅对 I33 的实际型号 `完全无限制-Z-Image` 生效，既有发布版本无需重发。新装不自带站点渠道。

1. **Linux 首装**：按[第一次安装](#第一次安装)准备空 PostgreSQL 库、Redis、私有存储、密钥和媒体工具，执行 `sudo ./install.sh`。在管理端按[图片发布说明](../guide/admin.md#发布图片模型)核验规格、权限与价格；模型地址填基础地址，无需附加 `/v1`。
2. **旧站升级**：逐机 `sudo ./install.sh status` 记录版本和角色，按[升级前核对](#升级前核对)摘流停写、排空并停止旧消费者，确认预占及待核对状态，禁止靠重发排空。成套备份数据库、Redis、私有对象、密钥、配置与制品，在隔离环境完成恢复验证。原管理机或一体机先执行 `sudo ./install.sh update`，再在其余节点逐台执行 `sudo ./install.sh update --commit 已批准的40位提交号`。原 V68 同版重跑仅核验账本；更早版本按下方 V68 跨版要求执行。不要混跑不同版本的消费者。
3. **无付费核验**：各机 `sudo ./install.sh status` 提交一致，65 项迁移最高 V68。按[发布验证清单](#发布验证清单)检查健康、鉴权和预占；刷新浏览器静态资源。已配置该型号时，在授权账号的图片目录与选项检查 `maxPromptLength=800`；其他在售图片仍为 8000。切换到此模型确认原文保留，801 个字符停止报价，缩短到 800 后恢复。不必提交真实任务。编辑请求每次仅含 `model`、`prompt`、一个 `image` 文件。管理端「内容与生成 → 查看详情」只显示明确拒绝的安全分类和认可字段；不记录上游原始错误正文，旧任务不会补写原因。
4. **失败恢复**：保持停写并保留日志、账本、原始回执及预占信息，先确认失败阶段。若前后同为 V68 且清单一致，按[失败与回退](#失败与回退)验证并恢复上一版网页、各服务制品与配置，复核队列、对象、预占及审核。跨版迁移已提交时，按下方 V68 规则前向修复，或对账后从已验证备份成套恢复。未知结果不重发。

### 生图等待连接保活

本补丁更新生成 Worker。已发布的图片模型访问 `https://sapi.nyro.lol`（443）并通过 TLS 协商为 HTTP/2 时，Worker 每 5 秒检查仍未完成的请求，在原连接上发送 PING，已有未应答 PING 时不叠加。保活帧不携带 API 密钥、提示词或图片，不调用新的 HTTP 接口。HTTP/1.1 仍可接收结果，但没有该保活能力。保留节点配置的总超时、证书和主机名校验。无需修改系统代理、DNS、证书、JVM 参数或网络端口。

1. **首装与升级**：沿用下方 [V68 前提、备份与迁移顺序](#v68-图片原图重取)。无新增依赖、配置、服务或数据库迁移。Linux 新机配置 PostgreSQL 空库、Redis、私有对象存储和视频工具后 `sudo ./install.sh`。旧站逐机 `sudo ./install.sh status`，停写、排空、停止旧消费者，成套备份数据库、Redis、私有对象、密钥、配置及制品并隔离恢复验证；原管理机或一体机先 `sudo ./install.sh update`，再逐台 `sudo ./install.sh update --commit 已批准的40位提交号`。同版 V68 只核验账本；更早版本按跨版要求升级。不要用重发生成或强制结单的方式排空。
2. **核验**：各机 `sudo ./install.sh status` 提交一致、65 项迁移最高 V68，确认 Worker 在新进程中运行，按[发布验证清单](#发布验证清单)核对健康、权限、队列与账务。常规安装检查无需发付费任务。查看已获授权的图片请求日志 `Image gateway`，`protocol=h2` 且等待较长时 `ping_acks` 可大于零；短请求为零正常。保活只说明连接可用，交付以已保存的图片和审核状态为准。不要启用包含请求正文或鉴权头的传输调试日志。
3. **中断处理**：管理端「内容与生成 → 查看详情」查看原因。`image_transport:await_headers` 表示未收到最终响应，`image_transport:read_body` 表示正文中断；即使看到 HTTP 200 也不代表已有图片。结果不明不自动重发或切备；逐张任务没有匹配回执且未保存原图时仍需核对。只有取得可用链接才按下方 V68 流程重取，升级不能补回旧请求丢失的正文。
4. **失败恢复**：停写并保留日志、在途状态与账本。若升级前后均为同一 V68 清单，按[失败与回退](#失败与回退)核验上一版制品与配置后恢复整套同版服务，再检查队列、预占与已存资产，不能同时运行两个版本的消费者。若本次包含跨版迁移，按下方 V68 规则前向修复或从已演练备份成套恢复，不回退到不识别新表的程序。

### V68 图片原图重取

[第 65 项迁移](../../database/migrations/V68__image_result_receipts.sql) 新增 `generation_image_receipts`，按任务与尝试序号绑定上游图片回执。不会重写图片、视频、预占、历史核对或在售模型。无新增配置项、依赖、端口或服务。沿用部署的凭据加密密钥和旧密钥环。轮换时须保留解密旧回执所需的密钥，直到所有在途回执已清理且备份恢复方案可用。

1. **Linux 首装**：按[第一次安装](#第一次安装)准备 PostgreSQL、Redis、私有对象存储、部署密钥及[视频工具](#v64-私密视频)，执行 `sudo ./install.sh`。新库无订单、回执或在售模型。按[中转模型说明](#v67-中转图片与视频)配置厂商和资源。
2. **旧站升级**：逐机执行 `sudo ./install.sh status`，记录角色、提交、账本、模型版本和默认项、任务与预占。按[升级前核对](#升级前核对)摘流停写，排空任务、审核、核对、标签、outbox 和清理，停止旧消费者，核对冻结及未交付记录；不要为了升级强制结单。成套备份数据库、Redis、私有对象、部署密钥、配置和制品，先验证隔离恢复。V67 只增一张空表；更早版本须满足各跨版迁移的排空要求。原管理机或一体机先执行 `sudo ./install.sh update`，共享库就绪后其余节点逐台执行 `sudo ./install.sh update --commit 已批准的40位提交号`。全程不混跑不同版本的消费者。
3. **Worker 出站**：原图仅使用公网 HTTPS 和标准端口，跳转逐次校验，不携带模型凭据。正常公网解析沿用系统 DNS。仅当 `api.image2pro.top` 的全部本地结果都在 `198.18.0.0/15`，才通过 HTTPS 向 `dns.google` 和 `cloudflare-dns.com` 查询该域名的 A 记录；仅连接两者共同确认的公网地址，仍按原域名验证证书。仅查询域名，不发送链接路径、签名、提示词或密钥。不修改主机 DNS、代理或证书。任一家不可用或无交集时停止本次下载，按重取规则处理。
4. **核验**：逐机 `sudo ./install.sh status` 就绪且提交一致，按[发布验证清单](#发布验证清单)核对服务、权限、账务、私有存储及媒体心跳。以下查询在首装或刚升级未放流时应依次得到 `65 / 68`、`3`、`0 / 0`，同版重跑不重复迁移。放流后核对结束状态不应保留密文。不要导出链接或密文做检查。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT count(*) FROM pg_constraint
 WHERE conrelid='generation_image_receipts'::regclass AND convalidated
   AND conname IN ('image_receipt_attempt_fk','image_receipt_state_ck','image_receipt_failure_ck');
SELECT count(*), count(*) FILTER (WHERE state IN ('downloaded','expired') AND encrypted_result IS NOT NULL)
 FROM generation_image_receipts;
```

**运行核对**：管理端「内容与生成 → 查看详情」只展示原因、时间与次数等信息。新订单收到有效链接后先暂存加密回执，首次成功落库即删除；取图失败后沿用 15 分钟核对窗口，通常在 15 秒后开始，后续间隔 1、3 分钟，最多自动 3 次。管理员另有 2 次[手动重取](../guide/admin.md#处理预占中的任务)。重取只做 GET，无新模型调用。完成或到期清空密文。已交付图片走原审核和 FIFO 结算；有明确匹配回执、存储与账务均核对通过时才自动结清对应的未交付分项。不猜测历史链接，不用旧 HTTP 状态替代回执。

**失败与回退**：保持停写，保留日志、账本、回执状态和切换标记。迁移事务未提交时确认原库、原制品和原服务一致，排除阻断后重试。提交后只用同一 V68 候选版修复或恢复切换，禁止降回 V67、删除回执表或修改迁移账本。确需整站恢复时先核对新增订单、在途回执、存储和预占，按[失败与回退](#失败与回退)成套恢复已验证的备份。恢复旧备份不能恢复已过期的上游签名，不要重新发起生成。

### V67 中转图片与视频

> 本节记录 V67 增量和当时账本，当前版本以 [V70 核验](#v70-视频参考素材与注册协议)为准。

[第 64 项迁移](../../database/migrations/V67__relay_media_contracts.sql) 为图片 I33/I34、视频 V13/V14 增加兼容绑定。新增未发布草稿变更预设版本时的历史映射、逐张执行校验和视频订单规格保护。历史订单、已发布版本、定价和原凭据不变。没有新增依赖、部署参数、服务或端口。**站点的模型、密钥和价格不随安装或升级分发**。升级本身不发布模型，不自动重绑旧草稿。

1. **Linux 首装**：按[第一次安装](#第一次安装)准备 PostgreSQL、Redis、私有存储和独立密钥，执行 `sudo ./install.sh`。沿用 [V64 媒体工具要求](#v64-私密视频)；至少一台 Worker 就绪才可发布视频和接单。新库 44 个内置预设，新增的 4 个是「新增预设 → 兼容模板」选项，不生成在售条目。按[管理操作](../guide/admin.md#维护预设库)填写实际型号，创建草稿、校验价格、预览后再按站点授权启用。
2. **旧站升级**：逐机 `sudo ./install.sh status`，记录角色、提交、账本、模型版本与默认项、待处理任务、积分及订单基线。按[升级前核对](#升级前核对)摘流停写，排空制作、查单、保存、审核、待核对、标签、outbox 和清理，核对冻结为零并停止旧消费者。备份数据库、Redis、私有对象、配置、密钥和制品，先做隔离恢复核验。V66 增一项，更早版本须同时核对跨版前提。由原管理机或一体机先运行 `sudo ./install.sh update`；共享库迁移完成后，其余节点逐台执行 `sudo ./install.sh update --commit 已批准的40位提交号`。切换期间不混跑新旧消费者。
3. **核对**：各机 `sudo ./install.sh status` 就绪且提交一致，同版重跑不增加迁移。下面前两条结果为 `64 / 67`、`2`；后两条对照升级前快照（新库均为空）。沿用 [V66 的归档保护检查](#v66-中文型号与旧模型归档)。在预设编辑器确认上面四个模板，按[视频接入说明](../guide/video-gateways.md#v13-与-v14-文字生视频)核对协议。模型未配置时保持空目录；有在售款时核对两端分类、默认项、权限、报价和视频工作节点，无需提交生成任务。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT count(*) FROM pg_trigger WHERE tgenabled='O' AND (tgrelid,tgname) IN
 (('model_drafts'::regclass,'draft_preset_history_guard'),('generation_tasks'::regclass,'video_task_contract_guard'));
SELECT id,current_version,enabled FROM image_publications ORDER BY id;
SELECT id,current_version,enabled FROM video_publications ORDER BY id;
```

**失败与回退**：保持摘流停写，保存日志、账本及切换标记。若未提交，核对事务整体回滚后排除阻断并重试。提交后只用兼容 V67 的同一候选提交恢复，不能把 V66 程序接回新库。个别渠道异常应先停止其新单，保留查单与审核；上游受理不明不得重发。确需整站回退时，先核对升级后新增订单、预占、外部任务与私有对象，按[失败与回退](#失败与回退)成套恢复已验证的备份，禁止改写账本、删迁移或清空历史记录。


### V66 中文型号与旧模型归档

> 本节记录 V66 增量与当时账本。当前版本最终以 [V70 核验](#v70-视频参考素材与注册协议)为准。

第 63 项 [V66](../../database/migrations/V66__model_ids_and_archives.sql) 扩展自建图片型号校验，新增 `model_archives` 记录操作人、原因和时间，保护已归档模型。保留内置型号白名单与预设绑定校验。不增加配置、依赖、端口或服务。正常升级不改变可售目录、价格、凭据及默认模型，不写入任何站点专用清单。单站另行更换目录前须独立备份，先停用旧发布、模型及节点，保留关联历史。

1. **Linux 首装**：按[第一次安装](#第一次安装)准备 PostgreSQL、Redis、私有存储、密钥和站点设置，执行 `sudo ./install.sh`。视频依赖沿用 [V64](#v64-私密视频)。新库 44 个内置模板，不预置渠道密钥或可售模型。
2. **旧站升级**：各机执行 `sudo ./install.sh status`，记录提交、配置和发布、归档、订单、账务基线。按[升级前核对](#升级前核对)摘流停写，排空生成、审核、查单、待核对、转存、标签、outbox 与清理，确认预占为零，停旧消费者。备份数据库、私有对象、Redis、配置、密钥和制品并在隔离环境验证恢复。V65 增一项，更早版本同时核对下列跨版要求。原管理机或一体机先 `sudo ./install.sh update`，其他节点依次执行 `sudo ./install.sh update --commit 已批准的40位提交号`，不可混跑。
3. **复核**：各机 `sudo ./install.sh status` 应就绪且提交相同。同版重跑只核验，不改目录。下列查询依次应为 `63 / 66`、`2`、`0`，并核对 [V65](#v65-可管理模型预设) 的模板和绑定检查。在[管理端](../guide/admin.md#维护预设库)检查中文和空格型号、试算状态、历史与报价；用户端应只列出可用模型。按[发布验证清单](#发布验证清单)核对鉴权、服务、媒体心跳和业务基线后恢复流量。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT count(*) FROM pg_trigger WHERE tgenabled='O' AND (tgrelid,tgname) IN
 (('model_archives'::regclass,'model_archive_guard'),('models'::regclass,'model_archived_write_guard'));
SELECT count(*) FROM model_archives x JOIN models m ON x.model_id=m.id
 WHERE m.status<>'disabled' OR EXISTS (SELECT FROM model_endpoints WHERE model_id=m.id AND enabled)
 OR EXISTS (SELECT FROM image_publications WHERE model_id=m.id AND enabled);
```

**失败与回退**：保持停写和停消费，保留日志、账本及切换标记。未提交先核对回滚，排除阻断后重试；已提交按[失败与回退](#失败与回退)用同一兼容候选版恢复，不能直接降回 V65、手改账本或删除归档表。必须回退整站时先核清增量订单、对象和资金，再用隔离恢复验证过的同批备份成套恢复并匹配原程序。不要重发受理不明的任务。

### V65 可管理模型预设

> 本节为 V65 的历史增量和跨版前提。当前版本最终以 [V70 核验](#v70-视频参考素材与注册协议)为准。

第 62 项 [V65](../../database/migrations/V65__managed_model_presets.sql) 给预设增加兼容模板绑定，新增版本指针和归档状态表 `model_preset_heads`、变更记录表 `model_preset_audits`，为图片发布版本增加 `custom_template` 和绑定校验。44 个内置 V1 原样保留，新建预设和新版本可增加行数。原有草稿、密钥、签价、已发布版本、默认款、订单和账务不改。没有新增环境变量、依赖、服务或端口。

**地址变化。** 上线前核对所有图片主备渠道，包含原 GPT 和在售的图片预设。填根地址或代理前缀，Worker 发送时自动补 `/v1`；已有版本（如 `/v1`、`/v1beta`）不重复拼接。旧根地址直接按新规则生效，无需改密钥或重发版。请先确认网关支持预览路径，不要填完整操作地址。视频、标签接口路径不变。使用路径白名单的站点要放行管理 API `/api/admin/models/presets` 的 GET、POST 和子路径 `/templates`、`/archived` 的 GET，保留登录和权限校验。

1. **新装。** 按[第一次安装](#第一次安装)准备 PostgreSQL、Redis、私有对象存储、部署密钥和站点配置，执行 `sudo ./install.sh`。启用视频另按 [V64 私密视频](#v64-私密视频)准备媒体工具。新建预设、保存草稿或升级不自动发布新款。
2. **旧站。** 各机先 `sudo ./install.sh status`，记录提交、节点、清单、模型发布与账务快照。摘流停写，排空制作、查单、转存、审核、待核对、标签、outbox 和清理，确认预占为零并隔离旧消费者。非终态生成任务会阻止迁移。按[升级前核对](#升级前核对)备份数据库、私有对象、密钥、配置、Redis 与制品，在隔离环境实际恢复并比对对象、订单与账务。V64 增一项，V63 增 V64、V65；更早版本见下方各节。原管理机或一体机先 `sudo ./install.sh update`，其余机器依次 `sudo ./install.sh update --commit 已批准的40位提交号`，全部同一提交，禁止旧 Worker 与新版混跑。
3. **复核。** 各机查 `sudo ./install.sh status`，重复同一更新不应重复迁移。下方查询依次应为 `62 / 65`、`44`、`0`、`1`。首次迁入 V65 应有 44 个可用条目，之后按管理员新增、归档和版本记录比对，不能按预设表总行数判断。按[发布验证清单](#发布验证清单)核对鉴权、媒体心跳、旧稿、报价与在售目录。在[预设库](../guide/admin.md#维护预设库)核对新增、复制、新增版本和已删除入口，在生成页核对直接切换、提示及新报价；不必发布或提交订单。全部节点通过后恢复流量。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT count(*) FROM model_presets WHERE version=1 AND binding IS NULL;
SELECT count(*) FROM model_presets p LEFT JOIN model_preset_heads h USING (code)
 WHERE h.code IS NULL OR h.current_version < p.version;
SELECT count(*) FROM pg_trigger WHERE tgrelid='image_publication_versions'::regclass
 AND tgname='image_preset_binding_guard' AND tgenabled='O';
```

**失败与回退。** 保持停写、暂停消费和清理，保存日志、切换标记与账本。事务未提交先核对回滚，解除阻断后重试。提交后只用兼容 V65 的候选版恢复，按[失败与回退](#失败与回退)重试同一提交。不要删除新表、改账本、降级程序或重发受理不明的单。必须整站恢复时，先核清升级后的版本、订单、对象与资金增量，再用隔离验证过的同批备份恢复全部组件和对应旧版。

### V64 私密视频

> 本节保留视频能力前提和 V64 跨版增量。当前版本最终以 [V70 核验](#v70-视频参考素材与注册协议)为准。

第 61 项 [V64](../../database/migrations/V64__private_video_jobs.sql) 增加独立的发布目录、版本、加密节点、变更审计、Worker 心跳、视频作业和事件。任务与资产按媒体区分，新增视频参数、时长、封面及编码信息；旧记录按图片读取，不重算历史价和账务。视频作业由原 Worker 领取，不需独立服务、队列部署或公网端口。只做图片时没有新增必配项。

**首装。** 按[第一次安装](#第一次安装)在 Linux x86_64 systemd 主机准备专用空库、Redis 和私有对象存储，执行 `sudo ./install.sh`，再 `sudo ./install.sh status`。重复执行同版核对已有身份、账本和配置。空站 32 个图片、12 个视频预设，两个目录均无默认、无可售项，不带厂商密钥和价格。按[指南](../guide/admin.md#发布视频模型)核对 21 个图片、2 个视频预设可配置启用。发布预览不访问外部网关。

**启用视频的前提。** 至少一台运行 generation-worker 的主机安装可信来源的 ffmpeg 和 ffprobe。需支持 MOV 解封装、H.264 与 AAC 解码、MJPEG 编码、缩放及完整解码检查。工具默认从服务 PATH 查找。若使用自定义路径，只在带 Worker 的主机按[修改连接信息](#修改连接信息)设置，例如：

```ini
DS_FFMPEG=/usr/bin/ffmpeg
DS_FFPROBE=/usr/bin/ffprobe
```

使用绝对路径，未设置时移除对应行。路径不随加入文件共享。配置后运行 `sudo ./install.sh apply` 和 `sudo ./install.sh status`，首次启动若尚未上报，约 30 秒后复查。工具用 Worker 服务身份执行；要能遍历目录和执行文件，Java 临时目录需可写、可用空间至少 300,000,000 字节，并为并发及清理预留余量。每段最多 100 MB，另有 JPEG 封面。私有桶需支持分段读取；反向代理应保留 Authorization、Range、Content-Range、206/416 和禁止共享缓存的响应头。出站须能直达[兼容网关](../guide/video-gateways.md)和同源结果，无重定向。

心跳以本机 DS_NODE_ID 标识，约每 30 秒检查，90 秒无有效心跳视为不可用。`status` 分开提示本机视频能力，图片健康不能代表视频可用。全部节点不可用时暂停视频发布与新单，检查 Worker 告警、工具、权限和空间。无能力节点不接新制作或转存，仍可查单；及时恢复以免结果地址失效。

**旧站升级。** 每机先 `sudo ./install.sh status`，记录角色、清单、提交、已发布版本和未决号，摘流停写。先让原程序排空制作、查单、转存、审核、待核对、标签、outbox 与清理，核对冻结为零，隔离旧消费者和清理进程。V64 遇到非终态任务会中止。按[升级前核对](#升级前核对)成套备份数据库、私有对象（含封面）、配置、密钥、Redis 和制品，在隔离环境恢复并比对对象与账务。V63 增一项，V62 顺序增 V63、V64；更早版另对照下文跨版条件。原管理机或一体机先 `sudo ./install.sh update`，其余节点依次 `sudo ./install.sh update --commit 已批准的40位提交号`。所有机器同一提交、核对通过后再开流量。

**复核与恢复。** 逐机查 status，账本 61 / 64，重复执行不增项。首次跨入 V64 时视频目录一行、默认空，视频发布和作业均为零，历史任务、资产按图片分组，原图片默认、草稿签价及账务与升级前一致。同版更新有视频订单的站点以升级前快照为准。另按[发布验证清单](#发布验证清单)检查两个入口与鉴权、制品版本和媒体能力。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT default_id,revision FROM video_catalog;
SELECT count(*) FROM video_publications WHERE enabled;
SELECT ready,count(*) FROM video_worker_capabilities
 WHERE checked_at > now()-interval '90 seconds' GROUP BY ready;
SELECT media_type,status,count(*) FROM generation_tasks GROUP BY 1,2;
SELECT media_type,review_status,count(*) FROM generation_assets GROUP BY 1,2;
SELECT stage,count(*) FROM video_jobs GROUP BY 1;
SELECT sum(frozen_points) FROM credit_accounts;
```

故障先停视频新单，保留原单查单、转存、审核、核对和播放；不要重发受理不明的单。升级中断时停写和清理，核账本。事务未提交可回滚后重试；提交后保留切换标记，按[失败与回退](#失败与回退)修复并重试原候选版，禁止旧版混跑。必须全站恢复时先核清增量订单、对象、受理号与资金，再成套恢复已验证备份。

### V63 逐张制作与核对

> 本节为 V63 的历史增量和跨版前提。本版最终以 [V70 核验](#v70-视频参考素材与注册协议)为准。

第 60 项 [V63](../../database/migrations/V63__ordered_image_units.sql) 增加 `generation_image_units`、任务逐张标志、尝试序号关联、按款引用上限、同步协议和核对类型；原稿、旧订单、凭据和价目均保留。无新增必填配置、端口、服务或运行依赖。

1. 首装按[主机要求](#主机和依赖要求)准备空库与私有存储，执行 `sudo ./install.sh` 和 `sudo ./install.sh status`。应有 32 个图片、12 个视频预设，无默认、在售或执行记录。I11–I16 和 I30–I32 按[合同](../guide/admin.md#发布图片模型)配置；核实网关允许 20 MB 请求、14 MB 原图合计和单候选 PNG/JPEG 回执。每次出站只申请一张。
2. 升级前每机查状态，入口停写、排空生成、审核、待核对与清理，确认无冻结和待消费 outbox，隔离旧消费者。按[升级前核对](#升级前核对)成套备份数据库、对象、配置、密钥、Redis 和制品，隔离恢复验证。V62 增 1 项，V61 增 2 项，更早版本先核对下文跨版条件。原管理机或一体机先 `sudo ./install.sh update`，其他机 `sudo ./install.sh update --commit 已批准的40位提交号`，均固定同一提交。
3. 各机复核状态、版本与账本 60 / 63，重复执行不增项。以下查询应有新表、启用的触发器和原历史分组，首次升级没有按张任务。核对 21 款可配置、原上架和 I01 草稿签价、旧图顺序和账务、新旧接口权限、健康后再开放流量。
4. 先停问题款新单。按任务号和份序检查尝试、回执、对象摘要；已有对象只恢复记录，受理不明保留冻结等核对，不能整单重发。故障先停写、消费和清理；事务提交前回滚并查账本，提交后只用兼容 V63 的版本，切换标记保留，按[失败与回退](#失败与回退)修复并重试原候选版。必须恢复时先核清增量对象、订单和资金，成套恢复验证过的备份。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT to_regclass('generation_image_units'),tgenabled FROM pg_trigger WHERE tgname='generation_image_profile_guard';
SELECT per_image,status,count(*) FROM generation_tasks GROUP BY per_image,status;
SELECT state,count(*) FROM generation_image_units GROUP BY state;
```

### V62 图片质量与格式分档

> 本节记录 V62 增量及跨版前提。后续还要执行 [V70 核验](#v70-视频参考素材与注册协议)。

[第 59 项迁移](../../database/migrations/V62__gpt_image_profiles.sql) 在发布版本表中以 `image_publication_profile_ck` 替换 `image_publication_family_ck`，限定执行协议、上游型号和草稿来源的组合。旧 GPT 系统价与同型号预设的独立价格互不继承。保留 V1–V61、历史价格与任务、默认与旧请求绑定；不改地址、密钥、已售版本或原稿。无新增表、字段、配置项、依赖、端口或服务。

**Linux 首装。** 按[第一次安装](#第一次安装)准备 x86_64 主机、systemd、专用 PostgreSQL 空库、Redis、私有对象与主机身份。执行 `sudo ./install.sh`，然后 `sudo ./install.sh status`。同版重跑不重复初始化。应为 59 项、最高 62，32 个图片和 12 个视频预设，0 在售，无默认或旧绑定，不含真实密钥、价格。按[上架指南](../guide/admin.md#发布图片模型)选择兼容渠道。I01–I10、I25/I26 可发布，另外 20 个图片及 12 个视频预设只可试算。启用流程仅校验本站配置。

**升级与恢复。**

1. 每机先 `sudo ./install.sh status`，记录角色、提交、清单。V61 增 1 项；V60 顺序增 V61、V62，先满足[多图前提](#v61-有序参考图与模型扩展)；更早版本还须满足各跨版前提。入口摘流，停止两端写入，按[排空查询](#v60-图片模型发布与选模)清零排队、执行、待切备、审核和待核对任务，核对冻结、outbox、分析与清理作业。V62 遇到非终态会中止。隔离旧消费及清理进程；托管服务需运行时务必先排空且无新增消息。
2. 按[升级前核对](#升级前核对)把数据库、私有对象、Redis、配置、加密密钥和制品成套备份并隔离恢复验证。保留历史单图、多图顺序、任务与账务、在售与草稿版本、默认、价格签核和原管理机身份基线。原管理机或一体机先执行 `sudo ./install.sh update`；多机均锁定批准提交，逐台 `sudo ./install.sh update --commit 已批准的40位提交号`。只由原管理机迁移，旧 Worker 不得领取新单。
3. 各机核对 `sudo ./install.sh status`、[发布验证清单](#发布验证清单)和下方只读 SQL：应为 59 / 62、仅新约束且已验证、历史分组与原目录一致。复核 V61 引用关系、冻结及流水、管理员权限、匿名模型接口 401。管理端确认 12 个可发布预设，旧稿如有差异应提示调整，核对已启用模型的价格和参数。全部节点同版且健康再开放流量。无需生成付费任务。
4. 单款异常先指定健康默认并停该款新单，已受理按锁定版本处理。全局异常停写、消费和清理。事务未提交先核账本再重试；已提交禁止降回 V61。切换标记存在时保留日志、制品和标记，修好启动原因后执行 `sudo ./install.sh` 复核原候选版；尚无标记则按原提交重试升级。优先同版修复，需恢复备份时先核清新增任务、对象、冻结与流水，按[失败与回退](#失败与回退)整套恢复。禁止改写账本或重投未决单。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT conname,convalidated FROM pg_constraint WHERE conrelid='image_publication_versions'::regclass
  AND conname IN ('image_publication_family_ck','image_publication_profile_ck');
SELECT adapter,count(*) FROM image_publication_versions GROUP BY adapter ORDER BY adapter;
SELECT revision,default_id,legacy_id FROM image_catalog;
```

**容量和渠道。** I01–I08 参考图合计最多 40 MB、I09/I10 最多 10 MB，按并发预算解码和输出内存。新 8 项采用同步 Images 协议，超时 1–300 秒；需按请求格式和像素返回单帧静态图。错格式、错尺寸、损坏、超量或受理不明转待核对，不自动切备用或重复发送。

### V61 有序参考图与模型扩展

> 下文记录 V61 的增量和跨版前提。当前版本还要执行 [V70 核验](#v70-视频参考素材与注册协议)。

[本次迁移](../../database/migrations/V61__ordered_image_references.sql) 是第 58 项，新增有序引用表、兼容视图和可空参考数，扩展型号、超时和归属约束。V1–V60 不变。无新增必填配置、依赖、服务或端口。已保存的地址、密钥、价格签核、超时、单图上限、默认模型和旧请求绑定都不自动改。草稿不会自动发布。

**首装。** 按[第一次安装](#第一次安装)准备 Linux x86_64、systemd、专用 PostgreSQL 空库、Redis、私有对象存储与主机身份。执行 `sudo ./install.sh`，完成初始化，再执行 `sudo ./install.sh status`。重复执行同版核验已有安装，不重新初始化。新库应有 32 个图片、12 个视频预设，零个可售模型，目录无默认和旧绑定。按[管理指南](../guide/admin.md#发布图片模型)配置，不预置渠道密钥或标准价。

**旧版升级。**

1. 每台先 `sudo ./install.sh status`，记录角色、提交和迁移数。V60 新增 1 项，V59 先满足下节 V60 前提再追加 2 项。入口摘流，停止后台和用户写入，按[下节 SQL](#v60-图片模型发布与选模)检查并排空在途、待切备、审核和待核对单，同时核对冻结、未投递事件、分析与清理作业。保存目录、价格、草稿版本、任务和原单图引用基线。V61 遇到非终态会中止。停用其他旧消费、清理进程；安装器需要原托管服务运行时，确保已排空、无作业和新消息，保持闭流直到旧实例全部切换。
2. 按[升级前核对](#升级前核对)成套备份数据库、对象、Redis、主机配置、加密密钥及原制品；先在隔离环境验证恢复、历史单图、原资费和账本。原管理机或一体机执行 `sudo ./install.sh update`，按提示确认。多机统一 `sudo ./install.sh update --commit 已批准的40位提交号`，管理机先执行，其他同版节点逐台核验后切换。不要让旧 Worker 或旧清理器处理新单。
3. 各机核对 `sudo ./install.sh status` 和[发布验证清单](#发布验证清单)。下方第一项期望 58 / 61，第二、三项对比基线，最后一项应为 0。另核对原 GPT、价格签核、单图可读、私密素材、流水及管理权限。匿名读模型与预设应为 401。管理端登录可见 I01、I03、I25、I26 支持发布，其余仅试算；已启用模型的参数和试算价与用户端一致，无需真实生成。全节点健康且版本一致后再放流量。

```sql
SELECT count(*),max(version) FROM dreamspace_schema_history;
SELECT revision,default_id,legacy_id FROM image_catalog;
SELECT count(*),count(*) FILTER (WHERE reference_object_key IS NOT NULL)
  FROM generation_tasks WHERE reference_count IS NULL;
SELECT count(*) FROM generation_tasks t WHERE t.reference_count IS NOT NULL
  AND t.reference_count<>(SELECT count(*) FROM generation_task_references b WHERE b.task_id=t.id);
```

**容量和出站。** 浏览器最多两路、逐文件上传，不增加单请求上限。新 GPT 2.6 每单参考最多 40 MB，千问 30 MB，另需预算验证解码、输出图及并发任务内存。按实际 Worker 堆和并发压测，优先收紧已开放上限。GPT 2.6 节点最长 300 秒；百炼图片节点最长 600 秒。核对出站代理、渠道与临时结果下载地址；启用仅校验本站配置。执行时按令牌每分钟续约，35 分钟停止续约，保留 15 分钟失联恢复；不要按常规网页响应时长判定未接单。

**失败与回退。** 单款异常先改健康默认并停接新单，已受理的继续按原发布版处置。迁移未提交时检查事务回滚与旧账本，消除阻断后重试。已提交不能直接退回只识别单图的程序。出现服务切换未完成时保持停写，保留标记、日志和制品，修复启动原因后在故障机执行 `sudo ./install.sh`，安装器复核同一候选版和账本；若尚未写入切换标记，按原批准提交重试升级。优先前向恢复；必须整套恢复时先核对新增任务、流水和对象，按[失败与回退](#失败与回退)恢复一致备份。禁止改写账本、清空新关系、复活撤销凭据或盲目重投。

### V60 图片模型发布与选模

> 本节为 V60 的历史增量和跨版前提。本版最终核验以 [V70](#v70-视频参考素材与注册协议) 为准。

**前提。** 保持本手册的物理机、数据库、Redis、私有存储、备份及身份要求。[V60 迁移](../../database/migrations/V60__published_image_models.sql) 是第 57 项，增加发布目录、版本、节点和审计 5 张表，扩展任务、尝试、草稿和旧模型审计。无新增必填环境变量、主机服务或端口。Worker 的 Apache HttpClient 5 随 JAR 打包。沿用原加密配置；运行凭据与草稿凭据独立，勿重建密钥。真实渠道需另外核实账号、上游协议、主备能力及出站网络。仅 I25 需要访问对应图片生成和临时结果下载地址，下载受公开地址、超时、文件大小、内容和跳转检查约束。

**Linux 新装。** 准备专用空库、独立 Redis 和私有桶，在 x86_64 systemd 主机按[首装](#第一次安装)执行 `sudo ./install.sh`，再 `sudo ./install.sh status`。同版复跑只核对已有记录。空站预设 32 图、12 视频，不建演示价格、可售模型或渠道密钥。旧的空占位不对用户开放。按[发布图片模型](../guide/admin.md#发布图片模型)配置；上线前另行验证渠道。

**旧版升级。**

1. 全部节点先 `sudo ./install.sh status`，记录提交、角色和迁移数。V59 只新增 1 项；更早版本按顺序追加。先在入口摘流，关闭新提交和后台写入，排空队列、待切备、执行、审核与待核对单，停止新消费来源，核对未投递事件、冻结与私有对象。安装器的 `update` 要求原服务仍处于运行状态：保持旧消费者空闲、无可领取任务，由安装器执行进程切换。若现场已停服务，在隔离写入且确认无积压后按原版本恢复检查，或采用下文已检出目标源码的 `upgrade` 路径。**禁止旧 Worker 接收新单，禁止混版本对外服务。**
2. 旧 GPT 必须有可用厂商、主节点、有效凭据、合法地址和匹配协议；备节点启用时同样检查。无启用项或仅有原始空占位可升级。有在途单或非法的启用配置会中止事务，不会自动修补、关停或猜测在途模型。先处理原因再重试。停写前后核对：

   ```sql
   SELECT status,count(*) FROM generation_tasks
     WHERE status IN ('queued','running','reviewing','reconciliation_required') GROUP BY status;
   SELECT count(*) FROM generation_tasks WHERE pending_failover_endpoint_id IS NOT NULL
     AND status IN ('queued','running');
   SELECT sum(available_points),sum(frozen_points) FROM credit_accounts;
   SELECT count(*) FROM credit_transactions;
   SELECT count(*) FROM generation_assets;
   ```
3. 备份 PostgreSQL、对象、Redis、各节点 `/etc/dreamspace`、原程序与密钥；按[升级前核对](#升级前核对)在隔离环境恢复、核对旧数据并演练升级和回退，禁止将演练节点接入现场。原管理机或一体机先 `sudo ./install.sh update`，按提示确认。无人值守仅在已完成备份与恢复验证后加 `--backup-confirmed`。多节点在全部机器使用 `sudo ./install.sh update --commit <40位批准提交号>`（替换整个占位符），先原管理机，再其余摘流节点。非管理机只核验账本，不加确认参数。
4. 各机复核 `status`、[发布清单](#发布验证清单)、服务身份与前端版本。以下查询仅在升级后执行：

   ```sql
   SELECT count(*),max(version) FROM dreamspace_schema_history;
   SELECT media,count(*) FROM model_presets WHERE version=1 GROUP BY media;
   SELECT revision,default_id,legacy_id FROM image_catalog;
   SELECT p.enabled,v.display_name,p.current_version,count(n.endpoint_id) AS nodes
     FROM image_publications p JOIN image_publication_versions v
       ON (v.publication_id,v.version)=(p.id,p.current_version)
     LEFT JOIN image_publication_nodes n ON (n.publication_id,n.version)=(p.id,p.current_version)
     GROUP BY p.id,v.display_name;
   SELECT count(*) FROM model_drafts;
   SELECT count(*) FROM model_draft_prices;
   ```

   预期 57 / 60、图片 32、视频 12、目录恰好一行。旧可用 GPT 生成 V1、默认与旧绑定同指原款；其他配置及 V59 草稿不自动发布。任务、资产、套餐、点数与旧价表保持原值。用户登录后检查模型列表、参数与报价；验收不必点击生成。管理端检查在售版本、权限与草稿试算，确认无意外新模型。所有 Worker 和入口一致后再恢复流量。

**故障恢复。** 未提交时检查旧账本，排除问题后重试原提交。提交后，旧清单无法验证 V60。若出现「数据库已升级，服务切换未完成」，保持停写，核查日志、配置和候选制品，修复启动原因后在该机执行 `sudo ./install.sh`。安装器根据切换标记校验同一候选版本、配置及账本，重试启动和健康检查，不重放迁移或启动旧 Worker。核验失败保持停写，保留标记，不能强制改写。若提交后尚未产生切换标记，按原目标与相同配置重试已批准的升级。优先同结构前向修复；若必须整套恢复，先核对期间流水和对象，执行[备份恢复](#失败与回退)，不得删表、修改历史或手工重投。仅单款异常时优先停用该款，把默认切回健康模型。

### V59 模型预设与草稿

> 下列内容为 V59 当期增量。当前版本还要完成 [V70 核验](#v70-视频参考素材与注册协议)，不能停在 V59。

[本次迁移](../../database/migrations/V59__model_preset_drafts.sql)仅新增 5 张表：预设、草稿、历史版本、分档价格和加密凭据。写入 32 项图片、12 项视频预设，含 25 种视频模式。没有预填节点、凭据和本站价格。草稿与线上模型分开保存；预览只在管理 API 计算。不会给用户开放新入口，或改变原来的图片模型路由、标签分析、资费、预占和结算。

1. **首装**　按[第一次安装](#第一次安装)检查 Linux 物理机、数据库权限、Redis、对象存储及端口，运行 `sudo ./install.sh`。无新增依赖、环境变量或手工 SQL。沿用已有的凭据加密配置；备份和轮换时要包含草稿凭据。加密服务未就绪时带密钥的保存将失败。
2. **升级准备**　各机运行 `sudo ./install.sh status`，记录角色、原提交、账本、运行中模型与资费。停写并排空任务，备份数据库、对象、配置与密钥，在隔离环境验证恢复、版本兼容性、升级和恢复步骤。禁止让验证副本发起外部调用。V58 已有 55 项，本次新增 1 项；更早版本还要执行中间迁移。
3. **升级顺序**　原管理机或一体机先执行 `sudo ./install.sh update`，按[选择升级命令](#选择升级命令)核对提交并确认备份。核验共享账本后，其余节点依次执行 `sudo ./install.sh update --commit 已批准的40位提交号`，不在服务节点运行迁移。更新管理页面与 API 的同一版本，再开放流量。同提交重跑只核验；预设按编号和版本去重，不覆盖已保存草稿。
4. **核验**　各机再执行 `sudo ./install.sh status`，检查提交一致、服务就绪。只读查询依次应为 `56 / 59`、`32 / 12 / 25`、首次迁移为 `0`（再次升级与升级前一致）。安装器也会校验结构与预设。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT count(*) FILTER (WHERE media='image'), count(*) FILTER (WHERE media='video'),
       sum(jsonb_array_length(definition->'modes')) FILTER (WHERE media='video')
  FROM model_presets WHERE version=1;
SELECT count(*) FROM model_drafts;
```

5. **页面与权限**　匿名读取 `/api/admin/models/presets`、`/api/admin/models/drafts?media=image` 应为 401。按[草稿指南](../guide/admin.md#模型预设与草稿)核对 I25 与 V11 的参数及缺价提示；无需保存、生成、启停或更换密钥。核对旧图片模型、标签模型与用户端原价，确认无新增用户任务或点数流水。
6. **失败恢复**　事务失败时核对原账本、旧服务和未提交的新表，排除原因后重试同一提交。已提交 V59 后若切换或健康检查失败，保持停写，保留版本、日志、草稿与审计。只允许切换到能通过 V59 账本校验的制品。优先前向修复，必要时按[失败与回退](#失败与回退)一致恢复并核对新增业务数据。不得直接切回 V58、删除新表或回写账本。

### V58 作品标题

> 以下为 V58 当时的增量及账本基线。本版安装或升级完成后以 [V70 核验](#v70-视频参考素材与注册协议)为准。

[本版迁移](../../database/migrations/V58__artwork_analysis_title.sql)为 `generation_tag_analyses` 增加可空的 `title varchar(15)` 和检查约束。V57 升级只增加这一项。无新增环境变量、第三方依赖、接口路径或手工 SQL 步骤。保留原模型、协议、密钥和分析开关。标题和标签由两种协议的同一次分析返回，旧图不回填。

1. **新主机**　按[第一次安装](#第一次安装)准备空库、Redis 和对象存储，运行 `sudo ./install.sh`。自动分析默认关闭。安装和验证均无需对外调用模型。
2. **旧主机**　按[升级前核对](#升级前核对)暂停写入，排空生图、审核和分析队列。记录当前提交、账本、开关、启用模型与成功分析数量。备份数据库、对象、主机配置、密钥和原制品，在隔离环境恢复并评审兼容性。新约束需锁表校验，请预留维护窗口。不要将含真实配置的恢复库连接到运行中的 Worker。
3. **一键升级**　原管理机或一体机运行 `sudo ./install.sh update`，核对提交后按提示确认迁移。多节点固定同一提交。完成备份及恢复核验后，原管理机可执行 `sudo ./install.sh update --commit 已批准的40位提交号 --backup-confirmed`，然后其余节点逐台执行 `sudo ./install.sh update --commit 已批准的40位提交号`。旧安装器或自管仓库见[选择升级命令](#选择升级命令)。两端页面、用户和管理 API、Worker 均须更新。已运行目标提交时重复 `update` 只核验。
4. **核验**　所有节点运行 `sudo ./install.sh status`，确认相同提交、55 项迁移、最高 V58 和服务就绪。安装器在提交或切换前检查字段和约束。可在只读连接执行下列查询，依次应为 `55 / 58`、`15 / YES / NULL`、一条已验证的非空标题仅限成功状态的约束。最后一行核对历史记录数量。刚完成迁移且未有新分析时，有标题的记录数为 0。同版本升级不清空已有标题。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT character_maximum_length, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = 'public' AND table_name = 'generation_tag_analyses' AND column_name = 'title';
SELECT convalidated, pg_get_constraintdef(oid)
FROM pg_constraint WHERE conrelid = 'public.generation_tag_analyses'::regclass
  AND conname = 'generation_tag_analyses_title_check';
SELECT count(*), count(*) FILTER (WHERE status = 'succeeded'), count(title)
FROM generation_tag_analyses;
```

5. **页面验证**　按[发布验证清单](#发布验证清单)核对旧图及历史标签、开关和模型。标题为空时详情不保留空行。仅在隔离环境或获得授权后用新作品验证，在「我的创作」详情查看不超过 15 字的中文标题及标签。发布后按标题片段搜索，核对原图、作者页和「灵感管理」。已有标题优先。先发布后分析时刷新列表即可。公开提示词与原文不同的作品不展示或检索 AI 标题和 AI 标签。手选标签及已有标题保留。所有节点通过后再开放流量。
6. **失败恢复**　事务失败时核对原账本、原列和上一版本服务，排除原因后重试同一提交。若已提交 V58，禁止直接降到 V57 或删除标题列、改写账本。仅分析异常时可先关闭「AI 标签自动分析」，保留已成功的结果。切换或健康检查失败时保持停写，按[失败与回退](#失败与回退)使用兼容 V58 的制品前向修复，或按已演练方案一致恢复并核对新增业务数据。

### 灵感综合搜索

- Linux 首装按[第一次安装](#第一次安装)执行 `sudo ./install.sh`。V57 的搜索改动本身无新增配置、依赖或迁移。本版另需完成 V58 到 [V70](#v70-视频参考素材与注册协议) 的后续迁移。已有公开 AI 标签随用户 API 和用户页面更新生效，搜索不调用模型，不补跑分析。
- 旧主机按[升级前核对](#升级前核对)停写、排空、备份并在隔离环境验证恢复。原管理机或一体机运行 `sudo ./install.sh update`，其余节点用 `sudo ./install.sh update --commit 已批准的40位提交号` 对齐版本。跨迁移版本需由原管理机评审兼容性后确认。全部节点验证完成后恢复流量。重复执行同版本只核验。
- [发布验证](#发布验证清单)中用已公开且提示词未改过的作品，选一个未在提示词中出现的 AI 标签，分别搜索原词、部分文字和带 `#` 的词，核对建议和原图。点详情标签应返回「推荐」，点搜索建议应保留当前分类。旧客户端仍可按系统标签编号筛选。自建客户端收到 `source=ai` 时以 `name` 作为 `q`，不能假设每项都有 `id`。新库返回空列表属正常现象。
- 若验证失败，保持停写，按[失败与回退](#失败与回退)成套恢复与当前账本兼容的上一版页面和服务，保留数据及配置。无需删除分析结果或重建词库。

### V57 标签模型协议

**V57 兼容性说明**　V57 的后续修复支持切换协议后保存并移除了管理台「测试分析」入口。本节记录从 V56 跨版升级时应检查的两处协议约束。V57 原有 54 项迁移，升级当前版本还需核对 [V58 作品标题](#v58-作品标题)。无需安装中间版本。

**首装或从 V56 及更早版本升级**　[原 V57 迁移](../../database/migrations/V57__tag_analysis_responses_protocol.sql) 仅放宽 `ai_tag_model_configs` 和 `ai_tag_model_config` 的协议检查约束。新装运行 `sudo ./install.sh`，自动分析默认关闭。升级保留现有协议、启用项、密钥、重试设置、分析开关和历史结果。无新增环境变量。部署检查不调用模型，不补算旧作品。

1. **升级前**　按[升级前核对](#升级前核对)停写、排空生成及分析任务，记录当前开关和启用模型的协议及版本。备份数据库、对象、主机配置、密钥和现有制品。在隔离环境验证恢复，确认旧版 53 项迁移及账本一致。从更早版本升级时按对应版本核对。两张配置表变更约束需要短时排他锁，避免并发编辑。
2. **升级顺序**　完成恢复验证和兼容性评审后，在原管理机或一体机运行 `sudo ./install.sh update`，按提示确认新增迁移。多节点在原管理机使用 `sudo ./install.sh update --commit 已批准的40位提交号 --backup-confirmed`，其他节点随后用 `sudo ./install.sh update --commit 已批准的40位提交号`。同提交重复执行只核验。旧安装器和已检出源码的升级方式见[选择升级命令](#选择升级命令)。所有节点到达同一版本后再恢复流量或切换协议。
3. **验证**　安装器会在提交或切换前核对两张表的约束。各机运行 `sudo ./install.sh status`，按[发布验证清单](#发布验证清单)核对当前 67 项迁移，最高 V70。下方第一条查询应返回两行，均已验证且允许 `openai_chat`、`openai_responses` 和 `custom`。后两条核对原设置。新装应无启用项，开关为关闭。

```sql
SELECT conrelid::regclass, convalidated, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE (conrelid, conname) IN (
  ('public.ai_tag_model_configs'::regclass, 'ai_tag_model_configs_protocol_check'),
  ('public.ai_tag_model_config'::regclass, 'ai_tag_model_config_protocol_check'));
SELECT protocol, version FROM ai_tag_model_configs WHERE status = 'active';
SELECT enabled, version FROM system_tag_analysis_settings WHERE id = 1;
```

4. **管理端验证**　刷新管理页，确认「模型配置 → AI 标签分析模型」操作列只有「编辑配置」「删除」。对已有密钥且使用通用基础地址的记录，具备写权限的管理员可在编辑框切换 Chat Completions 和 Responses API，确认请求路径、保存按钮和空白密钥框，再选回原协议并取消。首次设置、变更厂商编码、地址或切入切出自定义协议仍需填写密钥。仅在隔离环境用临时配置验证实际保存、版本更新和列表刷新。完整地址须与所选协议匹配，详见[管理员指南](../guide/admin.md#配置标签分析)。
5. **删除修复**　同版管理 API 修复了删除已停用标签模型时的审计写入顺序，沿用 V52 外键和原权限，无额外配置或迁移。发布核验无需删除现有配置。仅在隔离环境以临时停用模型验证删除和审计保留。遇到删除错误先刷新列表，确认事务结果后再操作。
6. **失败恢复**　若迁移未提交，核对旧账本和原约束后再重试。提交 V57 后不可直接切回 V56 程序。仅分析异常可关闭总开关，或启用已验证的另一条配置。涉及部署失败时保持停写并按[失败与回退](#失败与回退)处理。不要改写旧 SQL、手动删除约束或覆盖账本。

### V56 标签分析

首装在已准备好的 Linux 主机运行 `sudo ./install.sh`。已部署主机按[选择升级命令](#选择升级命令)使用 `sudo ./install.sh update`。未提供 `update` 的旧版先按[旧主机首次接入](#旧主机首次接入)更新安装器。已有发布系统检出目标源码时保留 `sudo ./install.sh upgrade` 入口。

1. **迁移与顺序**　[V56](../../database/migrations/V56__generation_tag_analysis.sql) 新建分析表、待处理索引和隐私记录任务索引，保留原有模型、开关和历史作品。旧版先停写、排空任务，备份数据库、对象、配置、密钥和当前制品，在隔离库恢复并评估隐私表建索引的锁定时间。经恢复验证和兼容性评审后，由原管理机或一体机确认新增迁移。固定版本的非交互命令为 `sudo ./install.sh update --commit 已批准的40位提交号 --backup-confirmed`。其他节点随后逐台执行 `sudo ./install.sh update --commit 已批准的40位提交号`。保持维护状态直到所有节点完成核验。同提交重复执行只核验。
2. **配置与网络**　无新增环境变量，管理 API 和 Worker 沿用同一套凭据加密配置。新装自动分析默认关闭。启用时允许 Worker 访问获准的模型 HTTPS 地址。管理代理应转发 `/api/admin/system-settings/tag-analysis` 的 GET、PUT 和 `/api/admin/models/ai-tag-analysis/{id}` 的 PUT。保留旧客户端的 `POST /api/admin/models/ai-tag-analysis/{id}/test` 和 `models.write` 权限校验。仅使用该兼容接口时，管理 API 才需要访问获准的模型地址，代理超时需覆盖模型超时。不得记录请求密钥与响应正文。
3. **部署核验**　安装器在迁移提交或节点切换前检查分析表字段、两项索引、系统设置和 V34 任务事件触发器。迁移与部署检查不调用模型，不发起生图，不补算旧任务。下方只读查询应分别返回两个索引名称和 `1`。新装或刚完成迁移且尚未运行分析时最后一行应为 `0`，已有 V56 数据时核对实际数量。

```sql
SELECT to_regclass('public.generation_tag_analyses_due_idx'),
       to_regclass('public.generation_privacy_audits_task_idx');
SELECT count(*) FROM pg_trigger WHERE tgrelid = 'public.generation_tasks'::regclass
  AND tgname = 'generation_task_lifecycle_event_trigger' AND tgenabled IN ('O', 'A');
SELECT count(*) FROM generation_tag_analyses;
```

4. **可选启用**　开关可用代表配置条件满足。先确认隐私告知、数据外发和费用授权，检查各节点配置及 Worker 出网许可。在获准的测试环境按[管理员指南](../guide/admin.md#配置标签分析)验证新任务审核结算后由 Worker 自动分析，确认返回 3～5 个词后再在正式环境启用。
5. **恢复**　分析异常先关闭总开关，保留成功标签及既有账务。未提交的迁移失败时核对旧表和账本后重试。V56 已提交后禁止直接切回最高 V55 的程序，按[失败与回退](#失败与回退)处理。

### V55 账号升级

[V55](../../database/migrations/V55__optional_email_login_identities.sql) 放开用户邮箱和密码摘要的非空限制，同时检查两者必须同时为空或同时有值。另建身份变更审计表与索引。无需新增环境变量或短信配置。原有账号、凭据、开关及奖励账本不回填。

1. 用原管理机和备份恢复库核对历史清单。预留用户表加锁和扫描时间。在维护窗口暂停新请求、排空在途任务并停写，保留数据库、对象存储、配置、密钥及原制品的一致备份。核实可恢复后按[选择升级命令](#选择升级命令)操作。
2. 先升级原管理机或一体机，再升级其他节点。保持维护状态直至管理端、用户端、API、Worker 均就绪。避免新旧客户端和 API 混用，切换后核对静态资源缓存。已启用微信的站点升级后保留设置。
3. 带 `optional-email` 标记的用户节点通过网关向 `/api/user/auth/profile/email` 和 `/api/user/auth/profile/email/verification-codes` 分别发送无凭据、空对象的 JSON POST。两者均应返回 401 和 `errors.sessionExpired`，不会发码、绑定或创建订单。旧版发行清单不执行此项。若出现 404，核对节点版本与代理放行路径。
4. 在恢复库或测试站核对原邮箱账号和已有微信身份、余额、邀请记录与作品归属。纯微信账号进入编辑资料后可选绑定邮箱。Creem、Waffo 和 Waffo Pancake 需要邮箱，未绑定时只能提示用户先绑定或换渠道。验证时不发起真实付款。关闭微信入口或更换应用前，先确认受影响用户有可用的备用登录方式。

### 签到与邀请奖励

V53 增加奖励设置、修改审计、邀请码与发放凭证，更新额度批次和流水约束。新装和首次应用 V53 默认每日签到 20 点、邀请人 50 点，不给历史用户补发。升级前要预留约束检查的锁表时间，先停写、排空在途任务、完成备份和隔离恢复，再按[选择升级命令](#选择升级命令)操作。旧版用户 API 无法分摊奖励批次，请勿混用新旧节点。

- 在「系统设置 → 基础设置」用有相应权限的工号核对[奖励点数](../guide/admin.md#配置签到与邀请奖励)。如暂不开放，恢复流量前将对应值设为 0 并保存。不需要新增环境密钥，注册仍需要可用的邮件服务。用户站点应使用可外部访问的 HTTPS 根地址。
- 含 `account-rewards` 标记的用户站点会在网关检查匿名 `GET /api/user/rewards` 返回 HTTP 401 和 `errors.sessionExpired`。检查不创建邀请码、不签到、不发奖。代理需转发同源 GET 和 POST、Authorization，不缓存奖励、会话或设置接口。
- 在隔离环境使用两个测试账号，核对一天内重复签到只记一笔、邀请链接预填和清空、有效邀请只给邀请人入账，以及暂停后无新增点数。通过「点数流水」和「业务运营 → 对账」核对。操作会留下真实账务记录，请勿用生产用户试领。
- 异常时可先把受影响的奖励点数设为 0。保留现有批次和历史流水，再按[奖励排查步骤](runbook.md#签到或邀请点数异常)核对。配置暂停不会阻止旧批次继续用于生成。

### 公开作品分享

- 分享功能本身无需新增迁移、密钥或外部服务。成套更新所有用户节点的用户 API 和静态页。通过对外的 HTTPS 用户域名打开页面再复制链接。只在本机可访问的域名无法给外部访客使用。反向代理应保留用户站点根路径及 `/api/user/inspirations/`，不要缓存单图元数据或图片。
- 含 `public-inspiration-detail` 标记的发行版，通过用户网关请求 `GET /api/user/inspirations/bad-id`，预期 HTTP 400 且正文为空。这个检查能在空库区分新接口和旧网关的通用错误页，不需要创建作品。
- 有公开作品时用浏览器复制详情链接，在独立未登录窗口打开。核对当前公开内容，点「做同款」可先写文字，登录后回创作框核对参数。点「用作参考图」需先登录，返回原图后再选择。可使用已有的下架测试链接核对不可用提示。空站在首次公开后补做这一步。
- 仅当数据库清单一致且旧制品通过核验时才成套回退。安装器沿用旧版检查。旧版不支持直接打开这类作品链接。

### 用户端滑动验证

用户端静态文件和 `user-api` 必须同版。升级时先摘流，完成所有用户节点切换并验证后再恢复流量。已打开旧页面的用户应先保存草稿再刷新。已登录会话继续有效。此功能无需新增数据库迁移、第三方验证码密钥或外部图片服务。

- 全部用户节点共用 Redis，需允许 Lua、读写、计数和过期操作。反向代理应允许同源 JSON POST，不缓存 `/api/user/auth/*`，不记录请求体。自定义 CSP 的 `img-src` 需允许 `data:` 显示本地 PNG 拼图。
- 含 `user-slider` 标记的发行版通过用户网关获取一张临时拼图，并对登录和发码发送空 JSON 对象。两处都应返回 HTTP 400 和 `errors.sliderInvalid`。检查不会登录用户或发信。旧版本回退时按旧清单检查。回退到没有滑块的旧版本会同时取消此保护。
- 在实际域名用测试账号登录，并用受控邮箱测试发码。检查取消时没有邮件，完成拼图后才进入倒计时。题目两分钟过期，失败后换题。收到 429 时按 `Retry-After` 等待。反代可能共用来源配额，检查后端收到的来源及入口流量。503 时区分出题服务与邮件服务，分别核对 Redis 和 SMTP。不要清空共享缓存。
- 登录或发码始终提示拼图无效时，先检查网页缓存、各节点版本、Redis 库号及代理是否完整转发请求体。管理员登录不使用用户滑块。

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
sudo ./install.sh status
sudo ./install.sh export --output /root/dreamspace.join
```

记录 `status` 显示的运行提交。旧安装器只显示前 12 位时，先用 `git rev-parse HEAD` 核对前缀一致，再记录完整提交号。若两者不同，先核查升级或回退记录。通过加密通道把导出文件送到目标主机的 `/root/dreamspace.join`，由 root 持有且权限 `0600`。该文件含共享依赖凭据和业务解密密钥，禁止上传至仓库、公开链接或聊天。它不含管理员密码、管理签名密钥和原机节点标识。若使用普通 SSH 账号，先在仅该用户可访问的位置接收，再以 `sudo install -m 600` 放到目标位置，按安全流程处理传输副本。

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

**已有主机请在原克隆目录升级。** 新主机使用[第一次安装](#第一次安装)。重复运行 `sudo ./install.sh` 会复用已装版本，更新 Git 后仍需显式执行升级。`apply` 只切换已安装版本的配置。版本和配置分开变更。

### 升级前核对

1. 在各节点执行 `sudo ./install.sh status`，记下角色、运行提交和迁移数。用 `git status --short --branch` 检查分支与本地修改。先保存并核对改动，勿强制覆盖。若有未完成的切换或账本异常，先看[失败与回退](#失败与回退)。
2. 按[值班手册](runbook.md#发布与回退)安排停写，排空流量、队列和在途任务。备份数据库、对象及 `/etc/dreamspace` 等配置，在隔离环境验证可恢复性和目标版本兼容性。可参考 [PostgreSQL 备份](../operations-postgres-backup.md#日常操作)和[隔离恢复步骤](../operations-postgres-backup.md#在隔离实例演练恢复)。`--backup-confirmed` 只表示已完成确认，**不会执行备份**。
3. 确认目标提交通过所需检查。单机跟随官方 `main` 时，升级会部署执行时获取的分支最新提交。固定发布或分批升级时，记录同一个已批准的 40 位提交号。使用 `./install.sh --help` 查看是否列出 `update`，没有时按[旧主机首次接入](#旧主机首次接入)操作。
4. 保持当前服务已启动，未应用的配置先单独处理。原克隆的 `origin` 应为 `https://github.com/youkinchao-arch/dreamSpace.git`，允许省略末尾的 `.git`。升级期间不要并行修改仓库、配置或服务。浅克隆首次升级会补齐历史，预留下载时间、构建和版本保留空间。

### 选择升级命令

**一体机跟随官方 main**。完成上述准备后，在原 `dreamSpace` 目录执行一行。

```bash
sudo ./install.sh update
```

脚本先检查主机身份、配置、服务文件、运行状态和工作区，获取并显示运行提交、源码提交、目标提交和迁移数量。只允许沿官方 `main` 的第一父提交历史前进。存在未提交改动、未跟踪文件、历史分叉、目标早于本机版本或旧 SQL 路径和摘要变化时会停止。不会强制重置或自动暂存本地文件。

**固定版本或多节点**。把 `已批准的40位提交号` 换成该次发布的完整 Git 提交号。先在原管理机（`admin`）或一体机（`all`）执行，检查成功后在每个服务节点执行同一条命令。用 `git checkout --detach` 加入的主机必须指定提交，升级后仍保持分离状态。

```bash
sudo ./install.sh update --commit 已批准的40位提交号
```

**原管理机有新增迁移**时，脚本会在构建前停下来。确认已停写、备份、在隔离环境成功恢复并评审兼容性后，输入屏幕上目标提交的前 12 位。直接回车或输入不符会取消。无交互终端时默认停止。已完成上述确认的负责人可用下一条命令固定版本并明确确认。不要把确认选项设为发布默认值。

```bash
sudo ./install.sh update --commit 已批准的40位提交号 --backup-confirmed
```

| 主机和迁移清单 | 安装器行为 |
| --- | --- |
| 原管理机或一体机从 V50 至 V69 升至 V70 | 原清单必须是目标清单的完整前缀。确认后在同一事务内按序补至 67 项；V54 增 16 项、V58 增 12 项、V62 增 8 项、V68 增 2 项、V69 增 1 项。核对原管理机身份、历史顺序和摘要 |
| 原管理机或一体机已到 V70，目标提交不同、清单相同 | 构建新程序，核验账本，保留已有账号与配置，不重复迁移 |
| 已安装的 `server`、`user`、`worker` | 使用目标版本检查共享数据库，账本未就绪时拒绝切换。服务节点不执行迁移，也不使用确认选项 |
| 已运行目标提交 | 只检查当前账本、服务和入口。不重新构建、重启或覆盖上一次回退位置 |

目标提交与运行版本不同时，安装器使用目标提交的部署逻辑构建本机角色所需制品，验证依赖和迁移清单，按角色处理账本，切换服务并核验就绪状态。单机切换期间会短暂中断。每台升级后用 `sudo ./install.sh status` 核对运行提交、角色和迁移数。所有用户节点和 Worker 完成[发布验证](#发布验证清单)后再开放流量。新节点走[加入流程](#多节点)。

**已由发布系统检出源码**或使用自管仓库时，仍可运行 `sudo ./install.sh upgrade`。它从已检出提交构建，不拉取 Git，同一版本也会重新构建和切换。原管理机新增迁移且已完成备份、恢复和兼容性验证时，使用 `sudo ./install.sh upgrade --backup-confirmed`。两种入口都沿用原配置、节点身份及账本。

### 旧主机首次接入

只有旧脚本的帮助中没有 `update` 时才需要这一步。先完成[升级前核对](#升级前核对)，使用原克隆所有者账号执行 Git 操作。只更新 `install.sh` 会缺少配套文件，请把整套源码一起更新。以下命令面向最初用本手册完整 HTTPS 地址克隆的仓库。

**单机、干净的 main 分支**可以执行下面一行，先快进到官方最新提交，再用新入口升级到该提交。任一步失败即停止后续操作。无输出时核对分支、工作区及 `origin` 地址，切勿强制覆盖。

```bash
test "$(git branch --show-current)" = main && changes=$(git status --porcelain --untracked-files=normal) && test -z "$changes" && test "$(git remote get-url --all origin)" = https://github.com/youkinchao-arch/dreamSpace.git && git fetch --no-tags origin main && target=$(git rev-parse FETCH_HEAD) && git -c merge.autoStash=false merge --ff-only --no-overwrite-ignore "$target" && test "$(git rev-parse HEAD)" = "$target" && sudo ./install.sh update --commit "$target"
```

**固定版本或分离 HEAD**的旧主机，在各机把第一处占位值替换为同一份包含新安装器的 40 位提交号，再整段执行。仍须先管理机，后服务节点。

```bash
(
  set -euo pipefail
  target=已批准的40位提交号
  [[ "$target" =~ ^[0-9a-f]{40}$ ]]
  branch=$(git branch --show-current)
  [[ "$branch" == main || -z "$branch" ]]
  changes=$(git status --porcelain --untracked-files=normal)
  test -z "$changes"
  test "$(git remote get-url --all origin)" = https://github.com/youkinchao-arch/dreamSpace.git
  git fetch --no-tags origin main
  git rev-list --first-parent FETCH_HEAD | grep -Fx -- "$target" >/dev/null
  git merge-base --is-ancestor HEAD "$target"
  if [[ "$branch" == main ]]; then
    git -c merge.autoStash=false merge --ff-only --no-overwrite-ignore "$target"
  else
    git checkout --detach --no-overwrite-ignore "$target"
  fi
  test "$(git rev-parse HEAD)" = "$target"
  sudo ./install.sh update --commit "$target"
)
```

此后使用[一键升级命令](#选择升级命令)即可。首次接入时若因未确认迁移而停止，源码已经更新，原服务仍在运行。完成验证后直接执行固定提交的升级命令。

### 旧版本兼容性

- 从 **V49 或更早版本**升级时，同样先评审全部待执行的迁移，由原管理机确认备份后一次按序执行。V50 新增核对表和索引，旧 Worker 留下的待核对任务需在[管理端逐笔核对](../guide/admin.md#处理预占中的任务)。新 Worker 负责新任务的自动核对。
- **首次启用 4:5 比例**时，旧 Worker 无法处理新比例。回退前用新版 Worker 处理完排队和执行中的 4:5 任务，保留历史任务和点数流水。比例更新本身无需迁移。
- **标签模型**从 V51 的单条配置迁至 V52 的 `AI_TAG_DEFAULT`，旧表保留。厂商名去掉首尾空格后有 124～128 个字符时，安装器只省略显示名的“ 标签分析”后缀，完整保留厂商字段。详见[数据库说明](../../database/README.md)。迁移不会修改图片生成模型、调用外部 AI、创建任务或改变点数流水。
- **管理工号与权限**　原管理机升级时补齐 `admin.auth` 及其与 `SUPER_ADMIN` 的关联，保留现场权限名称和已有授权。若 `admin_users` 为空，先核对 `/etc/dreamspace/settings.env` 中的初始工号与密码。若已有账号，升级前确认至少一名超级管理员可用。升级不会新增工号、重置密码、解禁、改派角色或用初始密码试登已有账号。

### 发布验证清单

首装和升级均可在不生图、不付款的情况下完成以下核验。

1. **主机和数据库**　各机 `sudo ./install.sh status` 应显示已就绪、已核对 67 个迁移、最高 V70。可由 DBA 用只读连接执行下列查询。新库前四行期望依次为 `67 / 70`、`false`、`0`、`5`。旧库保留原开关，启用模型数为 0 或 1，均需与升级前核对。最后两行分别是奖励、微信登录的设置。微信登录首次应用 V54 时为 `false / 1`，已配置过的部署应与升级前一致。首次应用 V53 默认为 `20 / 50 / 1`，有过调整则核对现场点数和版本。五个基础标签不包含“推荐”。

```sql
SELECT count(*), max(version) FROM dreamspace_schema_history;
SELECT enabled FROM system_tag_analysis_settings WHERE id = 1;
SELECT count(*) FROM ai_tag_model_configs WHERE status = 'active';
SELECT count(*) FROM inspiration_tags WHERE status = 'active'
  AND slug IN ('design', 'portrait', 'anime', 'photography', 'illustration');
SELECT checkin_points, invite_points, revision FROM system_reward_settings WHERE singleton;
SELECT enabled, revision FROM system_wechat_login_settings WHERE singleton;
```

2. **用户入口**　在 `all`、`server` 或 `user` 节点按实际监听地址检查。下例使用 Linux 默认端口 80。健康检查应返回 `ok`，两个接口均应返回 HTTP 200，分页结果含 `items`，标签建议为数组。新库允许空列表。历史作品未自动补标签，当前范围没有带标签的公开作品时，建议也会为空。

```bash
curl -fsS http://127.0.0.1/healthz
curl -fsS 'http://127.0.0.1/api/user/inspirations/feed?category=recommended&limit=1'
curl -fsS 'http://127.0.0.1/api/user/inspirations/tags?category=recommended&limit=1'
```

3. **灵感首页**　打开用户站点，检查“推荐、设计、人像、动漫、摄影、插画”位于搜索框左侧，同排显示。窄屏可横滑分类。按[灵感综合搜索](#灵感综合搜索)切换分类并搜索，核对结果或空态。当前“推荐”沿用通用排序。登录后还可在新草稿中[用 `#` 选择系统标签](../guide/user.md#第一次创作)，无需提交生成。
4. **管理端**　默认在管理机 `127.0.0.1:9080`，可通过 [SSH 隧道](#打开两个页面)访问。按 [V70 核验](#v70-视频参考素材与注册协议)检查参考素材和注册协议，按 [V69 核验](#v69-创作与模型迁移)检查模型导入导出权限、视频与隐私，按 [V68 核验](#v68-图片原图重取)检查图片回执与任务详情，按 [V67 核验](#v67-中转图片与视频)检查预设库、在售模型与草稿，在「模型配置 → AI 标签分析」核对列表和启用项，再到「系统设置 → 基础设置」查看 AI 分析开关，按 [V58 作品标题](#v58-作品标题)、[V57 标签模型协议](#v57-标签模型协议)和 [V56 标签分析](#v56-标签分析)验证。匿名访问设置、模型列表和兼容测试接口应返回 401。常规发布检查无需保存配置、调用模型或更改开关。`5173` 和 `5174` 仅用于本机开发。
5. **版本一致性**　含 `inspiration-discovery` 标记的用户节点通过网关检查上述两个灵感接口。仅管理和仅 Worker 节点不做这两项检查。若本机已就绪但域名仍显示旧页面，核对负载均衡中其他节点、代理和浏览器缓存，再通过实际域名验证登录与退出。
6. **用户认证**　按[用户端滑动验证](#用户端滑动验证)完成登录和发码检查。
7. **公开分享**　按[公开作品分享](#公开作品分享)检查单图接口和访客回跳。
8. **签到和邀请**　按[签到与邀请奖励](#签到与邀请奖励)核对匿名请求、后台点数和登录后的个人主页。升级后核对历史批次、余额和流水是否与停写备份一致。
9. **微信登录**　按[微信登录](#微信登录)核对两个渠道、回调域名、实际启用状态和匿名访问权限。不要在普通发布检查中发起微信授权。
10. **账号结构**　按[V55 账号升级](#v55-账号升级)检查资料接口。下列只读查询应返回 `2`、`1`、`user_identity_audits` 和 `0`。

```sql
SELECT count(*) FROM information_schema.columns
 WHERE table_schema = 'public' AND table_name = 'users'
   AND column_name IN ('email', 'password_hash') AND is_nullable = 'YES';
SELECT count(*) FROM pg_constraint WHERE conrelid = 'public.users'::regclass
 AND conname = 'users_email_credentials_ck' AND convalidated;
SELECT to_regclass('public.user_identity_audits');
SELECT count(*) FROM users WHERE (email IS NULL) <> (password_hash IS NULL);
```

### 失败与回退

- **下载、校验或构建停止**　先看终端信息和构建日志。用 `sudo ./install.sh status` 核实服务，`git rev-parse HEAD` 只表示源码位置。拉取失败不会部署缓存里的旧目标。若源码已快进到目标但运行版本尚未改变，修复问题后用原目标的 `update --commit` 命令重试，新增迁移仍需重新确认。不要用强制重置处理本地改动。
- **已回退**　回退只切换程序和配置，保留源码位置。确认原故障已修复后再执行升级。目标与实际运行提交相同时，`update` 不会覆盖原回退记录。
- **迁移事务未提交**　检查失败日志、旧版服务和账本。本批新增表和账本记录会一起回滚。若旧版安装器在 V52 报 `SQLSTATE 22001`，确认仍为 V51、原配置完整，且已完成备份恢复验证后，用含本修复的提交重试原管理机升级。无需手改厂商名。历史 SQL 漂移、无账本的存量库、环境或密钥不匹配、第二管理机都会被拒绝。
- **已提交且旧版清单一致**　程序切换失败时安装器会尝试恢复。若因切换中断而提示恢复，执行 `sudo ./install.sh`。主动切回已验证的上一版可用 `sudo ./install.sh rollback`，前提是旧版能通过当前数据库、制品和依赖核验。保持用户端与用户 API 版本一致，沿用目标版本的检查项和原有 `GET /api/user/inspirations` 接口。
- **已提交且旧版清单不同**　数据库提交先于服务切换。提交 V70 后按[视频参考素材与注册协议恢复](#v70-视频参考素材与注册协议)处理，不得降回 V69。提交 V69 后按[创作与模型迁移恢复](#v69-创作与模型迁移)处理，不得降回 V68。提交 V68 后按[图片重取恢复](#v68-图片原图重取)操作，禁止降回 V67。提交 V67 后按[中转协议恢复](#v67-中转图片与视频)操作，禁止降回 V66。提交 V66 后按[型号与归档恢复](#v66-中文型号与旧模型归档)操作，禁止降回 V65。提交 V65 后按[预设升级与恢复](#v65-可管理模型预设)操作，禁止降回 V64。提交 V64 后按[私密视频恢复](#v64-私密视频)处理，禁止退回 V63 或混跑旧消费者。提交 V63 后按[逐张制作与核对](#v63-逐张制作与核对)操作，不能直接降到 V62。提交 V62 后按[分档升级与恢复](#v62-图片质量与格式分档)操作，不能直接降到 V61。提交 V61 后先按[多图恢复](#v61-有序参考图与模型扩展)排除故障。提交 V60 后按[同一候选版恢复](#v60-图片模型发布与选模)操作。提交 V59 后，最高只识别 V58 的程序无法通过账本验证。提交 V58 后，最高只识别 V57 的程序无法通过账本验证。提交 V57 后，最高只识别 V56 的程序无法通过账本验证。V56 也不能直接降至 V55。V55 对 V54 也有此限制，V54 还无法处理无邮箱账号。手动回退和自动恢复都可能受阻。保持停写，保存日志、版本、配置及账本，按[恢复方案](runbook.md#发布与回退)前向修复或一致性恢复。不要删除分析表或身份、伪造邮箱、修改账本或强行切回旧程序。
- **首次管理员自检中断**　保留账号和 `/etc/dreamspace/initial-admin.pending` 中的临时标识。核对账本与切换状态后重试原安装或升级命令。仅当新账号仍匹配时才继续登录自检，成功后清除标识。`status`、`apply`、回退、已安装主机重跑默认命令和服务节点都不会补建管理员。

安装器不会自动删除旧版本、历史配置和备份。注意磁盘余量和敏感文件保留期限，清理前核对当前版本、回退版本和审计要求。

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

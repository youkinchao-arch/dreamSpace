# 梦貘 AI · MengMo AI

梦貘 AI 是一个图片、视频创作与运营系统。用户可以浏览灵感、选模型、上传参考图、生成图片或制作视频、查看作品和点数流水，还可以[签到或邀请好友](docs/guide/user.md#签到与邀请好友)获得创作点数。运营人员在独立管理端处理用户、套餐、审核、图片与视频模型发布、参数定价、同款主备和运行监控。

## Linux 一键安装

**已安装的主机请看[一键升级](#已安装主机如何升级)**。只改配置或检查服务时，按[主机现状](docs/operations/deployment.md#选择操作)选择操作。

[微信登录](docs/guide/user.md#微信登录)可以在没有邮件服务时使用。首次授权可创建账号，已有作品和余额的用户请选「绑定原账号」。邮箱是可选的备用登录方式。微信登录默认关闭，开启前请核对[应用与域名配置](docs/operations/deployment.md#微信登录)。

准备好 **PostgreSQL 15+ 专用空库、独立 Redis 和私有 S3 兼容存储桶**。在 x86_64 Linux 主机执行下面这一行。已登录 root 时去掉 `sudo`。

```bash
git clone --depth 1 --branch main https://github.com/youkinchao-arch/dreamSpace.git && cd dreamSpace && sudo ./install.sh
```

主机没有 Git 也可以装。把 [install.sh](https://raw.githubusercontent.com/youkinchao-arch/dreamSpace/main/install.sh) 单独下载到主机空目录，在那里执行 `sudo bash install.sh`，脚本会自动安装 Git 并拉取 main。

**配置就在运行脚本的终端里填。** 按提示输入数据库地址与账号密码、Redis 连接信息、存储端点和桶的访问配置，再为管理工号 `admin` 设置初始密码。脚本会自动准备工具、构建、生成内部密钥、验证依赖、初始化空库并注册开机启动。无需自行安装 Java、Node.js 或 Docker。

- 用户端默认在 `http://主机地址/`。先通过可信网络验证，上公网前接入 HTTPS。
- 管理端默认仅本机访问。在自己的电脑执行 `ssh -N -L 9080:127.0.0.1:9080 登录用户@主机地址`，再打开 `http://127.0.0.1:9080/`。
- **需要从管理网直接访问时**，先将安全组的 9080 端口限制到管理网。在管理机执行 `sudo ./install.sh apply --admin-bind 10.0.0.15`，把示例地址换成管理机自己的内网 IPv4。首装时可直接用 `sudo ./install.sh --admin-bind 10.0.0.15`。[远程访问与 HTTPS 设置](docs/operations/deployment.md#管理端远程访问)
- 安装后的连接信息在主机 `/etc/dreamspace/settings.env`。修改后回到仓库执行 `sudo ./install.sh apply`。检查状态用 `sudo ./install.sh status`。

[部署手册含字段示例和故障处理](docs/operations/deployment.md) · [增加用户节点或 Worker](docs/operations/deployment.md#多节点) · [查看主机安装验证](.github/workflows/host.yml)

## 已安装主机如何升级

先完成[升级前核对](docs/operations/deployment.md#升级前核对)。在原主机的 `dreamSpace` 目录，使用干净的官方 `main` 克隆执行下面一行。如果 `./install.sh --help` 还没有 `update`，先按[旧主机首次接入](docs/operations/deployment.md#旧主机首次接入)更新安装器。

```bash
sudo ./install.sh update
```

脚本获取官方 `main`，显示运行版本、目标提交和迁移数，自动构建、切换并检查服务。已运行目标提交时只核验，不重启。多节点用 `sudo ./install.sh update --commit 已批准的40位提交号` 固定同一版本，先原管理机，再逐台更新其他节点。原有 `upgrade` 仍可部署已检出的源码。

本版共 67 项迁移，最高 [V70](docs/operations/deployment.md#v70-视频参考素材与注册协议)。从 V69 升级追加 1 项，从 V58 追加 12 项，按顺序一次执行。V69 及更早版本由原管理机在停写、备份、隔离恢复验证和兼容性评审后[明确确认新增迁移](docs/operations/deployment.md#选择升级命令)。安装器不会代做备份。升级后按[发布验证清单](docs/operations/deployment.md#发布验证清单)核对再恢复流量。[AI 标签自动分析](docs/guide/admin.md#配置标签分析)可选 Chat Completions 或 Responses API，在一次分析中为新作品生成短标题和标签。新装默认关闭，升级保留原配置。安装检查不会主动调用模型。

公开仓库保留权利，使用与再分发须遵守[许可声明](LICENSE)。

## 从这里开始

| 你要做的事 | 操作入口 |
| --- | --- |
| 了解功能和权限 | [功能架构](docs/architecture/functional-architecture.md) · [用户指南](docs/guide/user.md) · [管理员指南](docs/guide/admin.md) |
| 配置可选的微信登录 | [用户操作](docs/guide/user.md#微信登录) · [后台配置](docs/guide/admin.md#配置微信登录) · [域名与部署核验](docs/operations/deployment.md#微信登录) |
| 了解系统如何运行 | [技术架构](docs/architecture/system-architecture.md) · [实体关系](docs/data/er-diagram.md) · [数据字典](docs/data/data-dictionary.md) |
| 准备部署和维护 | [主机部署](docs/operations/deployment.md) · [配置模板](.env.example) · [运行与恢复](docs/operations/runbook.md) · [PostgreSQL 备份](docs/operations-postgres-backup.md) |
| 构建与验证 | [开发与测试](CONTRIBUTING.md) · [数据库](database/README.md) · [脚本](scripts/README.md) · [CI](.github/workflows/ci.yml) |
| 核对变更或报告问题 | [变更记录](CHANGELOG.md) · [安全说明](SECURITY.md) |

## 一次提交如何成为一张作品

1. 用户确认提示词、画面参数和预计点数。系统校验权限与余额，预占点数，并持久化任务和待发送事件。
2. 事件进入 Redis Streams，Worker 从数据库领取任务，调用后台配置的主节点或符合条件的备用节点，把结果写入私有对象存储。
3. 图片按张、视频按段或时长报价。两者共用审核开关，只有成功且通过审核的作品实扣点数，确定失败或未通过的部分释放。上游结果不明时保留预占，等待核对。
4. 用户在历史记录中查看或下载结果。设为隐私后，关联灵感从公开列表移除。解除隐私不会自动重新发布。

## 部署角色

| 组件 | 部署目标 | 边界 |
| --- | --- | --- |
| [user-web](apps/user-web/README.md) 与 [user-api](services/user-api/README.md) | 用户入口可横向扩展 | 浏览器通过同源 `/api/user/` 访问 API |
| [generation-worker](services/generation-worker/README.md) | 独立扩展多个处理节点 | 消费同一队列，不向浏览器开放 |
| [admin-web](apps/admin-web/README.md) 与 [admin-api](services/admin-api/README.md) | 一套管理入口和一个管理 API | 限制在受控网络，独立工号与角色权限 |
| PostgreSQL、Redis、S3 兼容对象存储 | 所有节点共享同一个业务环境 | 分别保存业务事实、会话与消息、图片和视频对象 |

目标主机是运行 systemd 的 Ubuntu 22.04 / 24.04、Debian 12 / 13、Rocky Linux 9 或 AlmaLinux 9，架构为 x86_64。安装器使用主机原生服务。应用节点数量和模型上游的主备节点是两个独立配置。

## 开发者手动构建（安装用户可跳过）

准备 Git、JDK 21、Maven 3.9、Node.js 24、pnpm 10.15.0 和 Python 3.9 以上版本。以下命令只构建代码。

```bash
git clone https://github.com/youkinchao-arch/dreamSpace.git
cd dreamSpace
python3 scripts/check-source.py
pnpm install --frozen-lockfile --ignore-scripts
pnpm check:contracts
pnpm check:web
pnpm build:web
mvn -B verify
```

构建生成两个 `apps/*/dist/` 静态目录和三个可运行的 `services/*/target/*.jar`。本地历史入口 `scripts/start.sh` 依赖原工作站的运行目录，新克隆不具备该环境。

**开通业务前**需在后台单独配置实际使用的模型服务、邮件及支付渠道。初装有 32 个图片和 12 个视频预设，无厂商密钥或默认可售模型。实际可用范围见[图片](docs/guide/admin.md#发布图片模型)和[视频](docs/guide/admin.md#发布视频模型)上架说明。视频 Worker 需另备 [FFmpeg、ffprobe](docs/operations/deployment.md#v64-私密视频)，H3 另需 libx264。Git 只提供程序和预设；要复用另一站的模型、主备凭据和价格，请用超级管理员[加密导出、预览和导入](docs/guide/admin.md#模型删除和整站迁移)。链动小铺的真实接口仍暂停接入。

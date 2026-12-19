# 脚本索引

## 源码和部署边界

- `check-source.py` 检查 Git 索引内的文件、素材哈希和文档链接。只传 `--candidates` 会输出以 NUL 分隔的候选路径，不能代替内容检查。
- [构建与测试](../CONTRIBUTING.md) 适用于新克隆。Linux 新主机从仓库根目录运行 [`sudo ./install.sh`](../install.sh)，在终端填写连接信息，后续编辑 `/etc/dreamspace/settings.env`。详见[主机部署](../docs/operations/deployment.md)。
- 以下本地启动器依赖原工作站的 macOS 运行目录。该目录包含本机运行状态，不在 Git 中。新主机勿以此初始化服务。

## 原工作站启动与开发环境检查

- `start.sh`：调用 `.runtime/local-services.mjs start`，启动已有 PostgreSQL、Redis、三个后端和两个前端，并执行健康检查。
- `verify-services.sh`：只读检查 `5173/5174` 页面、`8081/8082/8083` 健康接口、API 代理和匿名鉴权。

停止或单独检查运行中的服务：

```bash
node .runtime/local-services.mjs stop
node .runtime/local-services.mjs check
```

这些入口使用原有端口：用户端 `5173`、管理端 `5174`、后端 `8081-8083`。启动不会安装依赖、初始化数据库或执行迁移。LaunchAgent 服务日志位于 `~/Library/Logs/dreamSpace-again/`；此前 `.runtime/logs/` 中的历史日志保留不动。

本机启动器将构建好的 JAR 按 SHA-256 复制到 `.runtime/artifacts/<服务>/<哈希>.jar` 后运行，避免再次构建覆盖运行中文件。`stop` 等待应用端口释放后返回，超时会报告未退出服务，不强杀其他进程；PostgreSQL 和 Redis 继续运行。产物副本保留用于追溯，不自动清理。

## PostgreSQL 备份运维

- `backup-postgres.sh`：创建 custom format 备份及 SHA-256/manifest。
- `backup-postgres-status.sh`：只读检查备份归档、校验文件和 manifest。
- `verify-postgres-backup.sh`：恢复到临时数据库并核对核心计数，完成后删除临时库。
- `prune-postgres-backups.sh`：默认 dry-run；只有显式 `--apply` 才清理过期归档。
- `backup-postgres-job.sh`：按备份、状态检查、清理顺序运行，并拒绝并发作业。

详细边界见 [`docs/operations-postgres-backup.md`](../docs/operations-postgres-backup.md)。

## 发布证据与配置

- `check-production-config.sh`：为手工开发环境检查整组生产变量形状。Linux 分角色配置由 `sudo ./install.sh status` 和安装检查核验，不要合并或分发管理员密钥。
- `create-release-manifest.py`：为 JAR 和前端 `dist` 生成 SHA-256 发布清单。
- `create-migration-manifest.py`：为版本化 SQL 生成 SHA-256 迁移清单。

## 测试

`tests/` 中的 Python 测试只使用替身命令和临时目录，不连接业务数据库：

```bash
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
```

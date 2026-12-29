# 脚本索引

## 源码和部署边界

- `check-source.py` 检查 Git 索引内的文件、素材哈希和文档链接。只传 `--candidates` 会输出以 NUL 分隔的候选路径，不能代替内容检查。
- [构建与测试](../CONTRIBUTING.md) 适用于新克隆。Linux 新主机从仓库根目录运行 [`sudo ./install.sh`](../install.sh)，在终端填写连接信息，后续编辑 `/etc/dreamspace/settings.env`。详见[主机部署](../docs/operations/deployment.md)。
- 以下本地启动器依赖原工作站的 macOS 运行目录。该目录包含本机运行状态，不在 Git 中。新主机勿以此初始化服务。

## 更新城市索引

仅维护者更新数据时运行。正常安装和构建直接使用仓库中的 [cities.json](../apps/user-web/src/weather/cities.json)，无需在线下载索引。数据来自 [GeoNames](https://www.geonames.org/)，遵循 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。从[公开下载目录](https://download.geonames.org/export/dump/) 下载下列三个文件，保留原压缩格式。使用 Python 3.9 或更新版本从仓库根目录执行。

```bash
python3 scripts/build-city-index.py cities15000.zip admin1CodesASCII.txt alternatenames/CN.zip
pnpm --filter @dream-space/user-web test
```

2026-12-23 快照包含 34,305 条记录。脚本筛除显式重复项，按人口和编号排序，选择中文名称、补充常用译名和别名，保留地区与两位小数的坐标，按百分之一度存为整数。部分城市只有当地名称。上游会更新文件，更新后应重新验证中英文搜索、同名城市、附近城市、用户站点和用户 API 的一致性。

| 源文件 | 本次快照 SHA-256 |
| --- | --- |
| `cities15000.zip` | `bb108d4016cc176d669fc7daa87f3d6fff8a9efd62d4e659b9df08d2a7e1abec` |
| `admin1CodesASCII.txt` | `f8f097f17c62ce2d751a235be3cae5ca5d099c5794d8eab3afb0385f08f05813` |
| `alternatenames/CN.zip` | `99efc895db8d5b86d2c4adc8f99fecac569be9f9af9ab6e433cce142e7e9c969` |

[MET Norway](https://api.met.no/weatherapi/locationforecast/2.0/documentation) 提供运行时预报，遵循 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。预报取当前时段，转换为本地时间、整数气温、图标和中英文说明。城市与预报数据适用各自的许可。见[部署说明](../docs/operations/deployment.md#可选的城市天气)。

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
- `verify-postgres-backup.sh` 仅在[隔离实例](../docs/operations-postgres-backup.md#在隔离实例演练恢复)执行。它在同一主机和端口读取比对库、创建临时库、恢复并核对核心计数，退出时尝试删除临时库。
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

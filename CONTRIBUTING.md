# 构建、验证和提交

本说明面向已获授权的维护者。使用独立工作区，先核对[许可](LICENSE)和[安全边界](SECURITY.md)。

## 构建

使用 JDK 21、Maven 3.9、Node.js 24、pnpm 10.15.0、Python 3.9+。缺少 pnpm 时可用 `npm install --global --ignore-scripts pnpm@10.15.0`。从仓库根目录执行。

```bash
pnpm install --frozen-lockfile --ignore-scripts
pnpm check:contracts
pnpm check:web
pnpm build:web
pnpm --filter @dream-space/admin-web test:review
pnpm --filter @dream-space/user-web test
node --test packages/ui/*.test.mjs
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
mvn -B -ntp verify
python3 scripts/create-migration-manifest.py
python3 scripts/create-release-manifest.py
```

脚本清单写入 `.runtime/`。默认 Maven 只运行不依赖实际 PostgreSQL、Redis 或外部厂商的测试。部分模拟 HTTP 测试要求允许本机回环监听。

## 集成测试

仅在可销毁的隔离数据库中运行。测试会创建和清理临时 schema，使用新的 PostgreSQL 15+ 实例和专用账号。按[空库说明](database/README.md)准备库，确保可创建 pgcrypto。设置以下变量后，在同一终端再次运行 `mvn -B -ntp verify`。

```bash
export DS_TEST_DATABASE_URL=jdbc:postgresql://127.0.0.1:55493/ds_ci
export DS_TEST_DATABASE_USER=dsci
read -rsp '临时测试库密码 ' DS_TEST_DATABASE_PASSWORD
echo
export DS_TEST_DATABASE_PASSWORD
export DS_REDIS_SERVER="$(command -v redis-server)"
export DS_POSTGRES_TEST=true DS_REDIS_TEST=true
unset DREAMSPACE_LIVE_REPLAY
mvn -B -ntp verify
```

不要只打开测试开关。部分老测试在缺少连接参数时会回退到本机开发库。不要向 CI 注入业务配置、模型密钥、支付或邮件凭据。[CI 工作流](.github/workflows/ci.yml)展示了从空实例到构建清单的全过程。

运行本地开发页面时，先在隔离网络为三个 Java 应用配置相同的测试库和专用 Redis，设置私有测试配置与临时账号，按各模块 README 启动后端。两个终端分别执行 `pnpm --filter @dream-space/user-web dev` 和 `pnpm --filter @dream-space/admin-web dev`。访问 `http://127.0.0.1:5173/` 和 `http://127.0.0.1:5174/`。`bash scripts/verify-services.sh` 可检查开发端口和匿名鉴权。未配置 SMTP 时，新用户可通过管理端创建。不要将开发监听端口对外开放。

## 提交前

1. 对照实际 API、前端操作、数据库约束和可能的失败结果，描述变更范围、测试证据、受影响的权限、数据和回退方案。
2. 用 `git add -- <文件>` 逐项暂存。新路径需要在 `scripts/check-source.py` 的清单内显式声明。`--candidates` 仅列出合规路径候选，不检查内容。
3. 执行 `git diff --cached --stat`、`git diff --cached --check` 和 `python3 scripts/check-source.py`。逐项复核公开内容和素材授权。不要把配置实值、原型、构建目录、本地证据、数据库、日志、订单及用户内容加入版本库。
4. 迁移使用新的唯一版本号，禁止在已发布的迁移上改写历史。记录升级前提、兼容性和恢复路径。保留测试失败与跳过项的说明。

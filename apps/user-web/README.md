# user-web

Vue 3、Vite 和 vue-i18n 用户站点，包含灵感、个人主页、图片生成、历史、充值和账单。模型和节点选择留在管理服务中。

在仓库根目录执行 `pnpm --filter @dream-space/user-web dev`。开发站点监听 `127.0.0.1:5173`，通过 `/api` 转到本机 8081。`pnpm --filter @dream-space/user-web build` 输出静态站点到本目录 `dist/`。生产只代理用户 API 前缀。

[操作说明](../../docs/guide/user.md) · [构建与测试](../../CONTRIBUTING.md)

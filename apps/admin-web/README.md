# admin-web

Vue 3 和 Vite 管理站点。使用独立工号，提供运营、用户、套餐与兑换、审核、灵感、主备模型、系统配置和权限管理。菜单可见性由权限控制，服务端仍需校验每次请求。

在仓库根目录运行 `pnpm --filter @dream-space/admin-web dev`。开发站点监听 `127.0.0.1:5174`，通过 `/api` 转到本机 8082。执行 `pnpm --filter @dream-space/admin-web build` 生成 `dist/`。生产只在受控管理网络发布一套。

[管理员指南](../../docs/guide/admin.md) · [构建与测试](../../CONTRIBUTING.md)

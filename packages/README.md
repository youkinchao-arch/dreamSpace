# 共享包

- [api-contract](api-contract/src) 提供 TypeScript 类型、错误码与监控契约。[OpenAPI](api-contract/openapi.yaml) 是接口基线，实际路由、必填字段与权限分别核对两个服务的 Controller 和测试。
- [ui](ui) 提供共享日期选择器。测试使用 `node --test packages/ui/*.test.mjs`。
- Java 服务共享 [shared-kernel](../services/shared-kernel/README.md)，通过 Maven 构建。

从仓库根目录运行 `pnpm check:contracts` 和 `pnpm check:web`。

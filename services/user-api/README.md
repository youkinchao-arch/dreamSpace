# user-api

用户服务管理用户身份、公开及个人作品、任务与会话、点数、兑换和支付。默认监听 8081，外部只允许用户入口转发 `/api/user/`。多实例必须共享业务库、Redis 会话与限流、对象存储和密文解密配置。

按[构建与测试](../../CONTRIBUTING.md)准备隔离配置和数据服务。运行 `java -jar services/user-api/target/user-api-0.1.0-SNAPSHOT.jar`。检查本机 `/actuator/health` 和匿名访问 `/api/user/auth/me` 的 401。不得将开发默认值发布到公网。

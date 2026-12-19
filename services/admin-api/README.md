# admin-api

独立管理服务，默认监听 8082，部署一个实例。负责工号与角色、运营数据、套餐与兑换、模型主备、审核和系统设置。入口只允许受控管理网络访问 `/api/admin/`。

按[构建与测试](../../CONTRIBUTING.md)准备隔离配置。运行 `java -jar services/admin-api/target/admin-api-0.1.0-SNAPSHOT.jar`。检查本机 `/actuator/health` 和匿名访问 `/api/admin/auth/me` 的 401。初始工号使用部署配置，管理权限由服务端校验。

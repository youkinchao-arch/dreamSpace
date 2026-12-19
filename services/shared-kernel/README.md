# shared-kernel

Java 21 公共模块。包括请求 ID、统一错误、凭据加密、图片参数、对象存储、Redis Streams、Outbox / Inbox、额度结算、退款和运行记录。它由三个服务引用，无独立进程或监听端口。

在仓库根目录运行 `mvn -pl services/shared-kernel -am test`。若变更队列、账务或存储契约，按[集成测试说明](../../CONTRIBUTING.md)回归全部调用方。

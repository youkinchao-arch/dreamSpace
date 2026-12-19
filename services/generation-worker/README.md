# generation-worker

异步图片处理服务。使用同一业务环境的 PostgreSQL、Redis Streams、对象存储和解密密钥，按主备策略运行生成并记录结果。8083 用于内部健康和指标。不会向浏览器提供业务页面。

按[构建与测试](../../CONTRIBUTING.md)准备专用空库、队列、存储和未配置外部厂商的隔离环境。运行 `java -jar services/generation-worker/target/generation-worker-0.1.0-SNAPSHOT.jar`。启动会自动消费待处理消息，严禁测试实例连接真实业务队列。直接 `java -jar` 仅用于本地单 Worker。多机使用[部署手册](../../docs/operations/deployment.md#多节点)的 `--role worker --join`，由主机启动器加载独立消费名、心跳和离线接管支持。

[任务流程和故障边界](../../docs/architecture/system-architecture.md) · [值班手册](../../docs/operations/runbook.md)

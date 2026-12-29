# ADR-0066 · 运维就绪：启动配置校验、健康探针与优雅停机

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-29
- 相关：[security-and-config](../operations/security-and-config.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[ADR-0063](ADR-0063-multi-database-and-rc-migration-archive.md)

## 背景

rc.4 已有 `/actuator/health`、审计日志保留清理与部署 runbook，但面向 `0.0.1` 正式版仍缺运维就绪细节：

1. 未配置 `PLUGENTO_SECRET_KEY` 时服务仍能启动，直到首次加解密密钥才抛错，故障暴露过晚。
2. 健康检查只有聚合 `/actuator/health`，没有 liveness / readiness 探针；优雅停机参数未显式配置。
3. 升级 / 备份 / 恢复 / 回滚步骤散落在部署说明中，缺少可执行的 runbook 段落。

## 决策

### 1. 启动配置校验（fail-fast）

- 新增 `StartupConfigValidator`（`ApplicationRunner`）：`plugento.security.secret-key` 为空且 `plugento.security.allow-empty-secret-key=false`（默认）时启动失败并提示配置 `PLUGENTO_SECRET_KEY`。
- 本地 `dev` profile 在 `application-dev.yml` 显式设置 `plugento.security.allow-empty-secret-key=true`，并记录 WARN；`test` profile 已配置测试专用密钥。
- 密钥长度小于 16 字符时记录 WARN（不阻断启动）。
- 数据库不可达由 DataSource / Flyway 在启动阶段直接失败，不额外重复校验。

### 2. 健康与就绪探针

- `management.endpoint.health.probes.enabled=true`，暴露 `/actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness`；`show-details=never` 不泄露依赖细节。
- 探针位于 `/api/v1/**` 之外，无需登录；部署探针只需反代 `/actuator/health`（或按需放行 liveness/readiness 子路径）。

### 3. 优雅停机

- `server.shutdown=graceful`，`spring.lifecycle.timeout-per-shutdown-phase=${PLUGENTO_SHUTDOWN_TIMEOUT:30s}`：收到 SIGTERM 后停止接收新请求，等待在途 HTTP/SSE 请求至多该时长后关闭。
- SSE 长连接可能持续到超时后被断开，客户端按现有重连/回放逻辑处理；Run、会话、文档状态均持久化在数据库，重启后索引/同步 worker 按既有认领逻辑继续未完成任务。
- 后台守护线程（审计保留清理、Trace 清理、索引/同步 worker）随 JVM 退出停止，不阻塞停机。

### 4. 环境变量与 runbook

- 新增环境变量：`PLUGENTO_ALLOW_EMPTY_SECRET_KEY`（默认 `false`）、`PLUGENTO_SHUTDOWN_TIMEOUT`（默认 `30s`），同步 `application.yml`、`.env.example` 与 `security-and-config.md`。
- 在 `testing-and-delivery.md` 补充升级 / 备份 / 恢复 / 回滚 runbook：备份业务库与 Trace 库（`mysqldump --single-transaction`，凭据只来自服务器本机环境文件）、恢复、应用版本回滚前的表结构兼容检查、rc.N → rc.N+1 逐 RC 升级步骤。
- 说明默认值：审计日志保留 `PLUGENTO_AUDIT_LOG_RETENTION_DAYS=0`（不清理），生产建议按合规要求设置（如 180/365 天）；连接池、队列与限流参数见 `security-and-config.md`。

## 后果

- 正面：缺少主密钥在启动阶段即暴露；探针可直接对接容器/进程编排的 liveness/readiness；停机窗口内可排空在途请求；升级/备份/恢复/回滚有统一 runbook。
- 代价：本地开发若不配置 `PLUGENTO_SECRET_KEY` 必须使用 `dev` profile（或显式设置 `plugento.security.allow-empty-secret-key=true`）；优雅停机最坏会额外等待 `PLUGENTO_SHUTDOWN_TIMEOUT`。
- 约束：备份/恢复演练需在真实测试库执行并记录结果，本 ADR 只固化配置与步骤；跨 RC 升级仍遵循 ADR-0063 逐 RC 升级，不支持跳级。

## 备选方案与否决原因

- 在 `SecretBox` 构造器中直接抛错：会让测试/工具类在未使用加密时也无法启动；用 `ApplicationRunner` 只在应用启动阶段校验更可控。
- 关闭时强制中断所有 SSE：会丢失正在流式输出的响应；选择优雅停机 + 超时兜底。
- 新增自定义健康端点：Spring Boot Actuator 已内置 liveness/readiness 分组，无需重复实现。

## 参考

- [ADR-0063 多数据库与 RC 迁移归档](ADR-0063-multi-database-and-rc-migration-archive.md)
- [security-and-config.md](../operations/security-and-config.md)
- [testing-and-delivery.md](../operations/testing-and-delivery.md)

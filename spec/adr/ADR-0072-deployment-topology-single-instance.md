# ADR-0072 · 0.0.1 部署拓扑：单后端实例承诺与容量边界

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[overview](../architecture/overview.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[security-and-config](../operations/security-and-config.md)、[ADR-0038](ADR-0038-cluster-session-broadcast-and-lock.md)、[ADR-0066](ADR-0066-ops-readiness.md)

## 背景

主题 #112 要求为 0.0.1 正式版明确并发与部署形态。现状（rc.3 起）已有可选 `PLUGENTO_CLUSTER_REDIS_URL`：配置后 `ClusterEventBus` 经 Redis Pub/Sub 跨实例广播 `session.event`/事件更新，`ClusterLock` 提供分布式会话锁（ADR-0038）。但大量运行状态仍在进程内：

- `SessionEventHub`（会话级 SSE 订阅与在场）、`RunEventHub`（Run SSE）、`ChatService` 本地 `sessionLocks` 重入表；
- 工具披露集 `ToolDisclosureRegistry`、`ConfirmationGate` 待确认项；
- `WebhookRateLimiter` 固定窗口计数、渠道澄清待选项与确认过期扫描（`WeComConfirmationExpiryScanner` / `ImConfirmationExpiryScanner`）；
- `RealtimeMetricsAggregator` 实时指标（`/api/v1/admin/observability/overview` 按实例本地统计）；
- 各实例各自运行的定时线程：`ScheduledTaskScheduler`、工作流过期回收 `WorkflowService.staleReaper`、知识库同步/索引 worker、出站 Webhook 轮询 `OutboundWebhookDispatcher` 等（多实例会重复执行、可能重复投递）；
- PAT/限流/会话哈希等以数据库为准的状态可在多实例一致，但上述内存态会让多副本出现 SSE 断流/确认丢失/限流失真/重复任务。

二选一：A 补齐全部共享状态（Redis Pub/Sub、分布式锁、共享状态、定时任务抢占）并在多实例下验证；B 明确 0.0.1 只支持单后端实例并写入规格/部署文档 + 启动提示。0.0.1 是稳定收口版本，新增 Redis 状态面会引入故障模式与测试矩阵扩张，不适合在冻结期落地。

## 决策

1. **0.0.1 正式版为单后端实例部署承诺**：一个工作区只部署一个 `backend` 进程对外服务；nginx 只反代到单个 upstream（`/api`、`/v1/traces`、`/actuator/health` 都指向同一实例）。允许横向扩展的只有无状态前端静态资源与两个独立 Go 服务（`gateway/`、`mcp-gateway/` 自带 Redis 多实例方案，不在本条承诺内）。
2. **`PLUGENTO_CLUSTER_REDIS_URL` 定位为部分能力增强**：仅把 `session.event` 与事件更新广播、会话级分布式锁扩到 Redis，不构成完整多实例支持；0.0.1 不对多后端副本下的一致性做承诺（定时任务/知识库同步/出站 Webhook 轮询/确认超时扫描等仍会每个实例各跑一份）。
3. **启动提示**：`StartupConfigValidator` 在启动时打印部署拓扑提示（ADR-0072）——未配置 `PLUGENTO_CLUSTER_REDIS_URL` 打 `INFO`「单后端实例模式」；已配置打 `WARN` 说明仅会话事件广播与会话锁跨实例共享、其余进程内状态多实例不保证一致。提示不阻断启动，便于运维在日志中确认当前拓扑。
4. **容量边界（定性，待压测补齐定量 SLO）**：
   - 并发 Run 由虚拟线程承载，受 MySQL 连接池（业务连接池 + Trace 独立连接池）、模型供应商限流与 Token 配额约束；
   - SSE 长连接（Run SSE / 会话 SSE）为每连接一个虚拟线程 + 内存订阅表，容量受 JVM 内存与反向代理超时/连接数约束；
   - Trace 热路径为有界队列（默认 10000）+ Redis Streams，队列满按既有策略丢弃/降级；
   - 定时线程单实例内串行/独立 daemon 线程，互不阻塞但共享 JVM 资源；
   - 定量 SLO（并发用户数/吞吐/P95 延迟/错误率）与真多人压测报告在 #112 的 k6/Playwright 批次补入 `scripts/loadtest/slo-baseline.md` 与 [testing-and-delivery.md](../operations/testing-and-delivery.md)；本 ADR 先冻结拓扑口径。
5. **升级与运维**：单实例升级遵循逐 RC 升级 Runbook（ADR-0063/0066）：停服 → 备份 → 替换 → 启动，依赖优雅停机（默认 30s）排空在途 HTTP/SSE；回滚按 [testing-and-delivery.md](../operations/testing-and-delivery.md) §4.1。

## 后果

- 正面：0.0.1 的并发语义清晰（进程内状态单实例自洽），运维无需维护 Redis 集群的一致性约束；升级/回滚/排障路径简单；启动日志即可确认拓扑。
- 代价：后端无法通过加副本来水平扩容；大团队高并发需纵向扩容（CPU/内存/DB）或等待后续版本补齐共享状态（规划为 1.x 方向）。
- 约束：若运维仍配置 `PLUGENTO_CLUSTER_REDIS_URL` 并部署多副本，属超范围使用，SSE、限流、确认等待项、定时任务与出站投递可能出现不一致或重复，需自行承担风险并在变更记录中注明。

## 备选方案与否决原因

- **A 补全多实例共享状态**：需把 SSE Hub、确认等待项、限流计数、渠道澄清、实时指标、定时任务调度全部迁到 Redis/数据库抢占，并补齐多实例集成测试与压测；工作量与风险不适合 0.0.1 冻结期。
- **不写拓扑承诺**：运维可能默认多副本安全，导致 SSE 断流/重复定时任务等隐蔽故障；明确承诺后可把多实例作为 1.x 新能力规划。

## 参考

- [ADR-0038 集群会话广播与分布式锁](ADR-0038-cluster-session-broadcast-and-lock.md)
- [ADR-0066 运维就绪](ADR-0066-ops-readiness.md)
- [overview.md](../architecture/overview.md)
- [testing-and-delivery.md](../operations/testing-and-delivery.md)

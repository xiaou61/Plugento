# ADR-0098 · 容量与多实例收口

- 状态：Accepted
- 日期：2026-12-31
- 相关：[架构总览](../architecture/overview.md)、[API 约定](../api/api.md)、[前端 UX](../frontend/ux.md)、[安全与配置](../operations/security-and-config.md)、[测试与交付](../operations/testing-and-delivery.md)、[ADR-0038](ADR-0038-cluster-session-broadcast-and-lock.md)、[ADR-0072](ADR-0072-deployment-topology-single-instance.md)、[ADR-0091](ADR-0091-unified-background-job-center.md)、[ADR-0094](ADR-0094-performance-observability-and-slo-gate.md)

## 背景

经过 0.0.2-rc.1 的运行异常巡检、任务中心、成本/性能观测与执行链路加速之后，容量侧仍缺三块收口：单工作区无并发/排队上限，突发流量可能同时压垮模型上游、连接池与线程；多实例下定时任务/后台任务轮询虽有数据库原子 claim，但所有实例每轮都会全量扫描；压测仅有单档 smoke 脚本，缺少统一的多用户阶梯 ramp / soak 脚本与「拐点报告」汇总工具，隔离环境真多人压测仍待执行。

## 决策

1. **单工作区并发/排队上限与背压降级**：
   - `PlatformSettingsService` 新增分组 `capacity`（容量与背压）：
     - `capacity.backpressureEnabled`（bool，默认 `false`，环境变量默认值 `PLUGENTO_CAPACITY_BACKPRESSURE_ENABLED`）；
     - `capacity.maxActiveRunsPerWorkspace`（int 1~500，默认 20）：工作区状态为 `PENDING / RUNNING / WAITING_CONFIRMATION` 的 Run 总数上限；
     - `capacity.maxQueuedRunsPerWorkspace`（int 0~1000，默认 100，0=不限）：工作区 `QUEUED` Run 总数上限。
   - `RunMapper.countCapacityByWorkspace(workspaceId)` 单次聚合查询返回 active/pending/running/waiting/queued 计数（多实例共享业务库，计数天然一致）。
   - `CapacityService`（实现 `CapacityApi`）：
     - `assertCanStartRun(workspaceId, queued)`：开关关闭时无操作；开关开启时，新启动 Run（`queued=false`）在活跃数 `>= maxActive` 时抛 `QuotaExceededException`（HTTP 429，「工作区并发运行数已达上限（N），请等待已有任务完成或稍后重试」）；同会话排队（`queued=true`）在 `maxQueued>0 && queued>=maxQueued` 时抛 429「工作区排队任务已达上限（N）…」；进程内 `AtomicLong` 记录 rejectedActive / rejectedQueued。
     - `status(workspaceId)` 返回 `WorkspaceCapacityView`（开关、上限、active/pending/running/waiting/queued、saturated、queueSaturated、clusterLockEnabled、拒绝计数、generatedAt）。
   - `ChatService.startRun` 在会话锁内决定 `startNow` 后、插入 Run 前调用 `capacityService.assertCanStartRun(workspaceId, !startNow)`；`regenerateLast` 在确认无排队 Run 后调用 `assertCanStartRun(workspaceId, false)`。已在运行的 Run 不受影响；同会话 `QUEUED` Run 在上一 Run 终态后照常继续（不重复计入准入，避免会话内死锁）。
   - 接口 `GET /api/v1/admin/capacity/status`（ADMIN，`CapacityController`）返回当前工作区容量视图；管理端新增「运行治理 · 容量与背压」页（`CapacityPage`，10 秒自动刷新）：背压/饱和/分布式锁标签、活跃与排队进度卡、拒绝计数与说明；阈值与开关在「系统设置 · 容量与背压」分组调整（`PlatformSettingsService` groupTitle/groupDescription 同步）。
2. **多实例定时调度互斥**：
   - `ClusterLock` 新增非会话命名锁 `tryLock(name, ttlMs)`：Redis 可用时 `SET plugento:lock:<name> <token> NX PX ttl` 抢占，抢不到返回 `null`；未配置 Redis（单实例）返回空操作 Lease；Redis 异常记录 warn 后放行（由数据库原子 claim 兜底）。
   - `ScheduledTaskScheduler.tick` 与 `BackgroundJobScheduler.tick` 分别以 `scheduled-tasks:tick` / `background-jobs:tick`（30s TTL）抢占本轮扫描权，抢不到直接返回；具体任务仍依赖既有数据库原子 claim（`scheduled_tasks.claimRun`、`background_jobs.claim`），即使锁过期或 Redis 降级也不会重复执行。
   - 容量状态视图透出 `clusterLockEnabled`（是否配置 Redis），管理端与运维可确认当前部署形态。
3. **多用户压测与拐点报告工具链**：
   - 新增 k6 脚本 `scripts/loadtest/k6-capacity.js`：`ramping-vus` 执行器，预置 `ramp`（10/50/100/200 VU 阶梯）与 `soak`（`LOADTEST_SOAK_VUS` 默认 50 × `LOADTEST_SOAK_DURATION` 默认 30m）两种 profile，也支持 `LOADTEST_STAGES` 自定义；复用 `LOADTEST_USERS` 多用户池与 Run 轮询/清理流程，产出 `run_start_duration / run_terminal_duration / chat_flow_fail_rate / checks`；默认不启用 k6 中止阈值，由后置分析工具判定；`CAPACITY_STRICT_THRESHOLDS=true` 可启用内置 SLO 阈值。
   - 新增报告分析脚本 `scripts/loadtest/analyze-capacity.mjs`（及自测 `analyze-capacity.test.mjs`，`node --test`）：读取多个 k6 `--summary-export` JSON，按 VU 排序汇总 VUs/迭代数/吞吐/checks 通过率/流程失败率/run_start P50-P95-P99/run_terminal P95/HTTP 失败率；按阈值（`CAPACITY_*` 环境变量覆盖，默认对齐 SLO v1：checks≥0.99、失败率<0.01、start P95<2000ms、terminal P95<30000ms、HTTP 失败率<0.01）识别首个违规阶段为「拐点」，给出建议容量上界与 soak 稳定性摘要，输出 Markdown（`--out`）或 JSON（`--json`）；`--strict` 时存在拐点退出 1。
   - `scripts/loadtest/README.md` / `slo-baseline.md` / `report-template.md` 更新 ramp/soak 执行命令与拐点报告用法。**真多人隔离环境压测与具体拐点数字仍待运维执行后按模板补入，不在仓库预填**。
4. **边界与后续**：背压为工作区级软上限，并发请求瞬间可能短暂同时通过（计数为查询时快照）；排队中的 Run 在被唤醒时不重新检查活跃上限（会话内串行优先）；Redis 命名锁为单次扫描互斥且 TTL 30s，实例崩溃后最多 30s 由其他实例接管；进程内状态（RunEventHub 实时增量、工具确认等待项、渠道澄清待选项、实时限流计数器等）仍为单实例语义，完整多实例部署留后续（ADR-0072）。容量拒绝计数为进程内指标（重启清零），跨实例汇总需后续接指标系统。

## 后果（正面 / 代价 / 约束）

- 正面：突发流量可按工作区被 429 背压保护，错误信息明确可重试；管理端可视化当前容量与饱和状态；多实例轮询只有一个实例执行每轮扫描，减少空转和重复日志；压测从「单档 smoke」升级为可重复的 ramp/soak + 拐点报告流程；背压默认关闭，对既有部署零行为变化。
- 代价：无数据库迁移（复用 `runs` 表与 `workspace_settings`）；`CapacityService` 每次新 Run 准入多一次设置读取（`effectiveValues` 单查）与一次 runs 聚合查询（仅背压开启时）；调度器多一次 Redis `SET NX`（配置 Redis 时）；前端多一个懒加载页面 chunk。
- 约束：`capacity.maxActiveRunsPerWorkspace` 统计包含等待确认的 Run；排队上限 0 表示不限；背压开关关闭时 `saturated/queueSaturated` 恒为 false；容量页的拒绝计数仅本实例；k6 脚本目标必须是隔离环境，账号口令由执行环境变量提供（不入库）。

## 备选方案与否决原因

- **在网关/反向代理层限流**：只能按 IP/路由限流，无法感知工作区 Run 状态与会话内排队；业务层背压更精确且可给出中文 429 提示。
- **超限时入队而不是拒绝**：单工作区全局排队会让用户长时间无反馈且需要额外的公平调度器；本期只在会话内排队，超出并发上限直接 429 让客户端重试。
- **用 Redis 计数器维护活跃/排队数**：需要处理计数漂移、TTL 与恢复一致性；直接查业务库一次聚合查询简单可靠，多实例共享一致计数。
- **仅依赖数据库原子 claim 而不加调度锁**：多实例每轮都会全量扫描到期任务并产生大量无效 claim，且 `BackgroundJobScheduler` 每 tick 固定取前 20 条可能被同一实例重复刷到；Redis 命名锁低成本减少竞争，数据库 claim 继续兜底正确性。
- **在仓库预填压测数字**：违反真实压测报告要求与脱敏规则；只提供脚本、分析工具与待填模板，真实数字在隔离环境执行后由运维补入。

## 实现记录（0.0.2-rc.1）

- 容量：`CapacityApi`（kernel-api）、`CapacityService`（kernel.application）、`RunMapper.countCapacityByWorkspace`、`PlatformSettingsService` 新增 `capacity` 分组 3 项、`ChatService.startRun/regenerateLast` 准入调用、`CapacityController` `GET /api/v1/admin/capacity/status`；管理端 `features/capacity`（`CapacityPage.tsx`、`api.ts`、`types.ts`、`index.tsx`、`capacity.css`）与 `route-types.ts` / `navigation.tsx` / `SettingsPage.tsx` 分组图标。
- 多实例调度：`ClusterLock.tryLock(name, ttlMs)`、`BackgroundJobScheduler` 与 `ScheduledTaskScheduler` tick 命名锁；`ScheduledTaskSchedulerTest` 适配构造。
- 压测工具：`scripts/loadtest/k6-capacity.js`、`analyze-capacity.mjs`、`analyze-capacity.test.mjs`、README/slo-baseline/report-template 更新。
- 测试：`CapacityServiceTest`（关闭零行为/活跃与排队拒绝及计数/未饱和与字符串值解析）、`CapacityIntegrationTest`（开启背压后活跃 429、排队 429、状态接口饱和与拒绝计数、释放后归零）、`analyze-capacity.test.mjs`（5 项）；回归 `ArchitectureGuardTest`、`ModularityTest`。
- 文档：ADR-0098、`spec/api/api.md`、`spec/frontend/ux.md`、`spec/operations/security-and-config.md`、`spec/operations/testing-and-delivery.md`、`spec/product/overview.md`、`spec/architecture/semantic-graph.yaml` 节点 `domain.capacity-multi-instance`、`.env.example`、`scripts/loadtest/*`。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/CapacityService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/cluster/ClusterLock.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/CapacityController.java`
- `frontend/apps/admin/src/features/capacity/CapacityPage.tsx`
- `scripts/loadtest/k6-capacity.js`
- `scripts/loadtest/analyze-capacity.mjs`

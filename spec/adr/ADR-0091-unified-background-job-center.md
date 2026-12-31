# ADR-0091 · 统一后台任务中心与投递可靠性

- 状态：Accepted（0.0.2-rc.1 已实现）
- 日期：2026-12-31
- 相关：[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0070](ADR-0070-outbound-webhooks.md)、[ADR-0081](ADR-0081-proactive-push-scheduled-tasks.md)、[ADR-0049](ADR-0049-agent-evaluation-center.md)、[ADR-0084](ADR-0084-workflow-parallel-subflow-and-canvas.md)

## 背景

rc.5 之后，平台里的异步执行链路散落在多个模块与数据表：定时任务（`scheduled_tasks` 只有 `lastRunAt`/`lastError`，没有执行历史）、出站 Webhook 投递（`outbound_webhook_deliveries`，30s/60s/120s/240s 退避、最多 5 次）、推送投递（`push_deliveries`，同步重试）、评测运行（`eval_runs`）、工作流运行（`workflow_runs`，由工作流模块推进）。管理员遇到「昨天某个定时任务有没有触发」「哪条 Webhook 投递进了死信」「评测/推送失败后怎么重跑」时，只能分别去不同页面翻找；也没有统一的失败/死信清单与手动重试入口。

同时，后续主题（运行异常扫描、性能保留清理等）都需要一个可复用的通用后台任务底座：持久化执行历史、幂等入队、退避重试、死信与手动重跑。若每个模块自建调度与重试，会重复实现幂等、退避、观测与死信逻辑。

## 决策

1. **通用台账 `background_jobs`（业务库，kernel 自有表）**：字段 `id, workspace_id, job_type, name, idempotency_key, payload_json, status, attempts, max_attempts, last_error, next_retry_at, started_at, finished_at, created_at, updated_at`；唯一键 `(workspace_id, idempotency_key)` 保证同工作区幂等入队（MySQL/PostgreSQL 允许唯一键含多行 NULL，无幂等键的任务不冲突）；索引 `(workspace_id, status)` 与 `(status, next_retry_at)`。状态 `PENDING / RUNNING / SUCCEEDED / FAILED / DEAD`。
2. **处理器 SPI 与调度器**：`kernel-api` 新增 `BackgroundJobHandler{jobType, execute(Context)}`，模块/插件按 `jobType` 注册 Spring Bean；`BackgroundJobScheduler` 固定间隔（`plugento.background-jobs.poll-interval-ms`，默认 15000ms，≤0 关闭）调用 `BackgroundJobService.executeDue`：批量查看到期 `PENDING`（`next_retry_at IS NULL OR <= now`），`claim` 原子置 `RUNNING` 并把 `attempts + 1`；执行成功置 `SUCCEEDED`；抛异常时若 `attempts < maxAttempts` 按 30s × 2^(attempt-1)（上限 1 小时）设置 `next_retry_at` 保持 `PENDING`，耗尽后置 `DEAD`（记录 `finished_at` 与 `last_error`，保留给人工重试）。未注册处理器的类型按失败处理（最终进入死信，不静默丢弃）。
3. **统一聚合端口 `BackgroundJobApi`（kernel-api）**：`list(workspaceId, source, status, PageQuery)`、`summary(workspaceId)`、`get(workspaceId, key)`、`retry(workspaceId, actorId, key)`、`enqueue(workspaceId, JobInput)`。统一 `JobView` 以 `key = source:sourceId` 标识，状态归一化为 `PENDING / RUNNING / SUCCEEDED / FAILED / DEAD / CANCELLED / WAITING / SCHEDULED / DISABLED`；每个来源返回最近 200 条，在服务端合并按 `createdAt desc, sourceId desc` 排序后统一分页（不修改既有来源表结构与调度逻辑）。
4. **聚合来源与状态映射**：
   - `job`：`background_jobs` 通用台账；`FAILED` / `DEAD` 可重试（重置 `attempts=0`、`status=PENDING`、`next_retry_at=now`、清空错误/时间）。
   - `scheduled`：`scheduled_tasks` 定义；启用为 `SCHEDULED`、停用为 `DISABLED`，`nextRetryAt` 为 `nextRunAt`，`startedAt=lastRunAt`、`lastError` 透出；`retryable=enabled` 表示「立即执行」一次（`ScheduledTaskScheduler.fireNow` 复用 `claimRun` 与其他副本互斥并走同一触发/推送链路）。
   - `outbound`：`outbound_webhook_deliveries`；`PENDING` 保持，`SUCCESS→SUCCEEDED`，`FAILED` 且 `attempts >= 5 → DEAD` 否则 `FAILED`；`idempotencyKey=eventId`；原始 `FAILED` 可重试（重置为 `PENDING`、`attempts=0`、`nextAttemptAt=now`、清空错误/送达时间，由既有 `OutboundWebhookDispatcher` 下一轮重新签名投递）。
   - `push`：`push_deliveries`；`SUCCESS→SUCCEEDED`，`FAILED` 且 `attempts >= plugento.push.max-attempts → DEAD` 否则 `FAILED`；`FAILED` 可重试（调用 `PushDeliveryApi.retry` 新建投递并返回新 `push:<id>`）。
   - `eval`（仅 `features.eval` 开启且 `EvalApi` 存在时）：`eval_runs`；`COMPLETED→SUCCEEDED`，`FAILED→FAILED`；失败或完成的评测运行可重跑（`EvalApi.startRun` 新建一次评测运行并返回新 `eval:<id>`）。
   - `workflow`（仅 `features.workflow` 开启且 `WorkflowApi` 存在时）：`workflow_runs`；`COMPLETED→SUCCEEDED`、`WAITING_APPROVAL→WAITING`，其余保持原状态；失败/取消/完成可重跑（`WorkflowApi.startRun` 使用原输入新建运行并返回新 `workflow:<id>`）。
5. **管理端 API（`/api/v1/admin/jobs`）**：`GET` 分页列表（`source` / `status` / `page` / `size`）、`GET /summary` 汇总、`GET /{source}/{sourceId}` 详情、`POST /{source}/{sourceId}/retry` 手动重试/重跑（`@AuditAction(action="job.retry", description="重试后台任务", targetType="background-job")`，审计 targetId 为 `source:id`）。
6. **管理端页面**：运行治理分组新增「任务中心」页：6 个汇总卡（总数/待执行/执行中/失败待重试/死信/成功与已排程）、来源与状态筛选、刷新与 8 秒自动轮询、统一分页表（来源、任务、状态、尝试次数、幂等键、最近错误、下次重试/排程、更新时间、重试操作）；仅 `retryable=true` 的行展示重试/重跑/立即执行（Popconfirm 确认）。不改变原页面（定时任务 / Webhook / 推送 / 评测 / 工作流）的既有功能。
7. **边界**：不替换既有各模块调度器（定时任务、Webhook 投递、推送）与表结构；通用 `background_jobs` 台账服务于新系统任务与需要可靠重试的后台工作；聚合列表每来源上限 200 条（管理端运维视图，不是全量归档）；不存在跨来源分布式事务；手动重试的权限沿用管理端 ADMIN 校验并写审计。

## 后果（正面 / 代价 / 约束）

- 正面：一个页面统一查看所有后台/异步任务的状态、失败原因与重试入口；死信可定位、失败可一键重试/重跑；通用台账提供幂等键 + 退避重试 + 死信语义，后续主题可直接注册 `BackgroundJobHandler` 复用，不必各自造轮子；全部来源已有执行表，改动局限在聚合与重试桥接。
- 代价：新增 1 张表与双侧迁移、`BackgroundJobApi`/Service/Scheduler/Controller 与任务中心页面；聚合查询每次读取各来源最近 200 条，在工作量大时会有固定上限；`fireNow`/评测重跑/工作流重跑会新建执行记录（与原记录并存，通过来源与 id 区分）。
- 约束：`retry` 只能操作当前工作区的记录（跨工作区 404）；不重试处理中或已成功的出站投递；死信与失败状态只在任务中心展示，不自动告警；`background_jobs` 的处理器失败信息截断 1000 字符。

## 备选方案与否决原因

- **把定时任务/Webhook/推送全部改造成 `background_jobs` 统一调度**：需要重写各模块的到期扫描、claims、签名投递与推送逻辑，回归面大且会破坏已有测试与运行中的历史数据，违背稳定收口；改为聚合 + 桥接重试。
- **只在各页面分别加执行历史**：管理员仍要在多个页面间切换，无法统一看死信与失败；也不解决后续主题需要的通用任务底座。
- **新增独立的 `plugento-jobs` 可选模块**：与内核的定时任务/推送/审计强耦合，且收口期不开大模块；放入 kernel + kernel-api + web 即可。
- **数据库定时事件（MySQL Event / PG pg_cron）执行任务**：跨数据库方言差异大、缺乏应用层处理器与审计；进程内调度器 + 表台账更可控。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270103000000__background_jobs.sql`（MySQL / PostgreSQL）。
- 内核：`kernel-api` 新增 `job.BackgroundJobApi`、`job.BackgroundJobHandler`；`kernel` 新增 `BackgroundJobMapper`/`BackgroundJobRow`、`BackgroundJobService`（聚合 6 个来源 + 通用台账入队/执行/重试）、`BackgroundJobScheduler`；`ScheduledTaskScheduler` 新增 `fireNow`；`OutboundWebhookMapper` 增 `listRecentDeliveries`/`findDelivery`，`PushDeliveryMapper` 增 `listRecent`。
- 接口：`plugento-web` 新增 `BackgroundJobController`（`/api/v1/admin/jobs` 系列 + `job.retry` 审计）；配置 `plugento.background-jobs.poll-interval-ms`（环境变量 `PLUGENTO_BACKGROUND_JOBS_POLL_INTERVAL_MS`）。
- 管理端：`frontend/apps/admin/src/features/jobs`（`JobCenterPage` + 8 秒轮询 + 汇总卡 + 重试确认），路由 `jobs` 注册到「运行治理」分组。
- 测试：`BackgroundJobCenterIntegrationTest`（幂等入队、失败退避 1→2、死信、手动重试成功、`job.retry` 审计、推送投递聚合与重投、各来源/非法 source 400）。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/{BackgroundJobService,BackgroundJobScheduler,ScheduledTaskScheduler,OutboundWebhookDispatcher,PushDeliveryService}.java`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/job/`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/BackgroundJobController.java`
- `frontend/apps/admin/src/features/jobs/`

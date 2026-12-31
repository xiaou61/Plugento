# ADR-0094 · 性能可观测与 SLO 门禁：TTFT、分位数面板、耗时分解与发版门禁

- 状态：Accepted（0.0.2-rc.1 已实现）
- 日期：2026-12-31
- 相关：[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0058](ADR-0058-observability-module-and-realtime-dashboard.md)、[ADR-0078](ADR-0078-slo-v1-and-prerelease-e2e.md)、[ADR-0093](ADR-0093-cost-guard-pricing-and-budgets.md)

## 背景

rc.5 已有运行追踪、实时大盘（内存分钟桶 KPI）、SLO v1 文档与 k6 压测脚本，但缺少可产品化的性能视角：

1. **没有 TTFT（首 token 延迟）**：用户体感最直接的指标没有被采集，`usage_records` 只有总耗时 `latency_ms`；供应商缓存命中只落在模型路由网关日志里，内核直连路径没有。
2. **没有窗口分位数**：大盘是实时分钟桶与均值/P95 内存统计，重启清空、多实例各异，无法按模型/Agent 看窗口内 p50/p95/p99 与成功率。
3. **没有耗时分解**：无法回答「一次 Run 花在模型还是工具上」。
4. **SLO 只是文档**：SLO v1 的阈值没有嵌到管理端看板，也没有脚本把 k6 报告变成发版门禁。

同业内企业平台把「延迟/成本/质量」作为一等指标：网关和观测平台均提供按模型/Agent 的延迟分位数、缓存命中、成本与发布门禁。本期在 `plugento-observability` 可选模块内补齐性能可观测闭环，不新开模块、不改 Run 主流程、默认不影响既有行为。

## 决策

1. **TTFT 采集与落库**：`usage_records` 新增 `ttft_ms BIGINT NULL`（MySQL/PG 迁移）；`ModelGatewayImpl.stream` 从调用开始计时，在首个非空文本增量或工具调用 chunk 到达时记录耗时（ms），随 usage 记录写入；`UsageRecordView`/用量接口与「用量统计」页新增 `ttftMs` 字段与列。cached token 沿用 ADR-0093 的 `usage_records.cached_tokens`。
2. **性能聚合服务 `PerformanceService`（observability.performance）**：
   - **数据来源**：业务库 `runs`（按 `started_at >= since`，窗口内最多 2000 条）与 `usage_records`（按 `created_at >= since`，最多 2000 条）；不依赖进程内分钟桶，重启/多实例一致。
   - **指标**：最近秩分位数 nearest-rank `p50/p95/p99` 与均值；Run 样本数/成功率/失败率与端到端耗时分位数；TTFT 分位数与单次平均 Prompt/Completion/Cached tokens；按模型（请求数、耗时分位数、平均 TTFT/Prompt/Completion/Cached）与按 Agent（Run 数、成功率、耗时分位数、平均 TTFT/Prompt/Cached）分组，Agent 名称经 `AgentProfileApi` 获取；LLM/工具耗时分解从 Trace 库 `trace_spans`（`type ∈ LLM_CALL,TOOL_CALL`，`created_at >= since`）聚合每 Run 平均耗时与占比，`TraceJdbc` 不可用时返回 `traceAvailable=false` 与 0。
   - **SLO 判定**：`PerformanceSloProperties`（`plugento.observability.slo.*`）提供 4 个阈值：`run-p95-duration-ms` 默认 30000、`run-failure-rate-percent` 默认 1.0、`run-p95-ttft-ms` 默认 5000、`model-p95-latency-ms` 默认 20000；返回每项 `{key,label,target,actual,unit,breached}`（样本为 0 时 `breached=false`）及 `sloBreached`。
   - 窗口 `window` 1~1440 分钟，默认 60；样本上限 2000 条保证查询可控（面板为运营窗口视图，非全量归档）。
3. **接口与功能开关**：`ObservabilityApi` 增加 `performance(workspaceId, windowMinutes)` 与 `PerformanceOverviewView`（`runs/models/agents/breakdown/slos/sloBreached`）；`GET /api/v1/admin/observability/performance?window=60`（沿用 `features.observability`，关闭时 404）。
4. **管理端**：运行治理新增「性能与 SLO」页（`features/performance`，路由 `performance`，`capability=observability`）：窗口选择（15 分钟/1 小时/6 小时/24 小时）与刷新、5 秒自动轮询；汇总卡（Run 样本/成功率、Run 耗时 P50/P95/P99、TTFT P95/P50、平均 Prompt/Cached/Completion、LLM/工具耗时分解）；SLO 判定卡片（超阈值红底 Tag）；按模型、按 Agent 分位数表。用量统计页新增 TTFT (ms) 列。
5. **SLO 发版门禁脚本**：新增 `scripts/loadtest/check-slo.mjs`，读取 `k6 --summary-export` JSON，按 SLO v1 阈值校验（`checks rate ≥ 0.99`、`chat_flow_fail_rate < 0.01`、`run_start_duration p95 < 2000ms`、存在时 `run_terminal_duration p95 < 30000ms`，可用 `SLO_*` 环境变量覆盖），全部通过退出 0、任一违规或缺少核心指标退出 1；更新 `scripts/loadtest/README.md` 与 `slo-baseline.md` 的「发版门禁」用法。
6. **边界与后续**：不采集每轮模型输入、不做检索阶段单独耗时分解（检索耗时随 LLM 调用反映在 TTFT/模型耗时中，后台检索任务未单独计入）、不做按 REST 接口的服务端分位数持久化（接口 SLO 由 k6 门禁脚本侧验证）；SLO 超阈值只展示/门禁，不自动通知（后续可接统一任务/通知）；Trace 库与业务库可独立部署时耗时分解依赖 Trace 库可用。

## 后果（正面 / 代价 / 约束）

- 正面：首次具备 TTFT 与窗口 p50/p95/p99 性能面板（Run/模型/Agent），可定位慢模型/慢 Agent；LLM/工具耗时分解直观；SLO 阈值内嵌看板并进入发版门禁脚本；样本来自持久化表，重启/多实例一致；默认零侵入（仅新增列与只读查询）。
- 代价：`usage_records` 增加 1 列（双侧迁移）；`ModelGatewayImpl` 增加首 chunk 计时；`PerformanceService` 每次请求最多读 2000 条 runs/usage + Trace 聚合查询；管理端新增 1 个页面与路由；SLO 门禁需手工在压测后执行脚本（未自动接入 CI 真压测）。
- 约束：窗口样本上限 2000（超限为最近样本）；TTFT 为流式首个非空文本/工具 chunk 到达耗时，供应商把 usage 放在末尾 chunk 时 TTFT 仍在首个内容 chunk 记录；分位数采用 nearest-rank；`features.observability=false` 时接口 404；SLO 阈值变更需同步 `application.yml`、`spec/operations/security-and-config.md` 与 `scripts/loadtest/slo-baseline.md`。

## 备选方案与否决原因

- **继续用进程内分钟桶扩展分位数**：重启清空、多实例按实例本地统计且仅分钟级保留，不能支撑按模型/Agent 的窗口分位数与 SLO 判定；改为读持久化 `runs/usage_records` 采样。
- **新增 ClickHouse/Prometheus 依赖**：内网部署成本高、当前数据量采样 2000 条即可；沿用业务库 + Trace 库现有存储。
- **在 `trace_spans` 里算所有分位数**：健康 span 受 0.2 采样与 7 天保留影响，且 usage_records 已有完整模型调用耗时与 TTFT；分位数以 usage/runs 为准，Trace 只用于 LLM/工具耗时分解。
- **把 SLO 门禁写进 CI 定时跑真压测**：CI 环境没有隔离目标与模型桩规模，真压测需隔离环境执行；先提供脚本门禁与文档，报告人工/发版流程执行。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270106000000__performance_ttft.sql`（MySQL / PostgreSQL）：`usage_records.ttft_ms`。
- 内核：`ModelGatewayImpl` 记录首 token 延迟；`UsageRecordMapper`/`Row`、`UsageAdminApi`/`UsageAdminService` 透出 `ttftMs`；`ObservabilityApi` 新增性能视图 records 与 `performance` 方法。
- 可观测模块：`observability.performance` 新增 `PerformanceMapper`/`PerfRunRow`/`PerfUsageRow`、`PerformanceSloProperties`、`PerformanceService`（分位数/模型/Agent/分解/SLO），`ObservabilityService` 委托实现，`@MapperScan` 增 performance 包；`ObservabilityController` 新增 `GET /api/v1/admin/observability/performance`；`application.yml` 新增 `plugento.observability.slo.*` 4 项。
- 管理端：`frontend/apps/admin/src/features/performance`（`PerformancePage`）与新路由；`UsagePage` 新增 TTFT 列。
- 脚本与文档：`scripts/loadtest/check-slo.mjs` 与 README/slo-baseline 门禁说明；ADR-0094、api/data-model/ux/security-config/testing/product 与语义图 `domain.performance-observability` 节点同步。
- 测试：`PerformanceStatsTest`（分位数边界/乱序/舍入 3 项）、`PerformanceObservabilityIntegrationTest`（TTFT≥20ms 落库、性能面板 Run/模型/Agent/分解/SLO、关闭模块 404）。

## 参考

- `backend/plugento-observability/src/main/java/io/github/xiaou61/plugento/observability/performance/`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ModelGatewayImpl.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/ObservabilityController.java`
- `frontend/apps/admin/src/features/performance/`
- `scripts/loadtest/check-slo.mjs`、`scripts/loadtest/slo-baseline.md`

# ADR-0089 · Agent 运行异常巡检（规则版）与评测回归联动

- 状态：Accepted（0.0.2-rc.1 已实现：规则版 P0 + 异常→评测用例 / 大盘 byAgent P1）
- 日期：2026-12-30
- 相关：[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)（§12）、[api/api.md](../api/api.md)、[architecture/data-model.md](../architecture/data-model.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0005](ADR-0005-agent-run-tracing-mvp.md)、[ADR-0058](ADR-0058-observability-module-and-realtime-dashboard.md)、[ADR-0049](ADR-0049-agent-evaluation-center.md)

## 背景

现有运行追踪只回答「一次 Run 跑没跑成」：Run 状态机、span 成功/失败、耗时与 Token 总量。阿里云云原生《告别逐条排查，从海量 Trace 中自动识别 Agent 共性问题》（2026-12-30）指出一类被状态指标掩盖的盲区——调用全部成功、Run 状态 `COMPLETED`，结果仍然可能是错的：工具写入失败后助手答复「已保存」（误报成功）、用户消息里的工单号没传给工具却正常返回无关记录（漏参静默失败）、同类请求单次 Token 明显变高（成本漂移）。这类问题不报错、不进失败率，用户不点踩就发现不了。

文章的做法（LLM 初筛信号 → 深诊断 → 聚类归因 → 「行为模式」台账 → 回归样本 + 主题内占比验收）建立在每天大量 Trace 与外部模型诊断之上。Plugento 当前多为内网低流量部署；且诊断所需的「用户消息 → 工具实参 → 回执 → 最终答复」完整链路不在 `trace_*`（健康 span 按 0.2 采样丢弃、摘要截断、保留 7/30/90 天），而在业务库 `session_events`（`USER_MESSAGE` / `TOOL_CALL` / `TOOL_RESULT` / `ASSISTANT_MESSAGE`，NATIVE 与外部底座都由 `HarnessEventSinkAdapter` 写入）。同时 `plugento-observability` 已有运行详情与监控大盘、`plugento-eval` 已有评测集 / 用例 / 真实 Run 回归执行，可以承接「发现异常 → 沉淀回归 → 跟踪修复」。故将该能力纳入 `0.0.2-rc.1` 并已完成实现。

## 决策

1. **版本与范围**：作为 `0.0.2-rc.1` 的首个规划功能；规则版异常巡检挂在已拍板的 `plugento-observability`（沿用 `features.observability`，关闭时停扫、接口 404）。**不新建 Maven 模块、不引入 LLM、不改 trace 采样与 `trace_*` schema、不改内核埋点**。不做 LLM 初筛 / 深度诊断 / 语义聚类 / 行为模式台账 / 告警推送 / 自动修复。
2. **业务库新增模块自有表 `run_anomalies`**（与 `eval_*` 同库同 DataSource）：`id, workspace_id, run_id, rule, severity, summary, evidence_json, detected_at, updated_at`；唯一键 `(run_id, rule)` 重扫幂等（保留首次 `detected_at`，同 Run 不再命中的旧行删除）；证据仅存截断片段（单字段 ≤500 字、总 ≤4000）；保留 90 天，清理随扫描调度，会话删除后残留按 `run_id` 不存在删除。列与索引见 [data-model](../architecture/data-model.md) §1.4 注。
3. **只读端口 `RunInspectApi`（`kernel-api`，`kernel` 实现）**：`listFinished`（按完成时间窗口 + 游标分页取 `COMPLETED` 的 Run）、`userMessageOfRun`（`messages` 优先，重新生成回退会话上一条用户消息）、`eventsOfRun`（`session_events`）、`promptTokenBaseline`（同 workspace + `agent_profile_id` 近 7 天 `COMPLETED` 的 `prompt_tokens` 样本）、`usageOfRun`。observability 仍只依赖 `common` / `kernel-api` / `account`，满足 `ModularityTest` 与 `ArchitectureGuardTest`。
4. **规则 v1**（纯函数 `RunAnomalyRules`，只评估 `COMPLETED` 的 Run，payload 缺失按不命中）：
   - `FALSE_SUCCESS`：存在 `TOOL_RESULT(error=true)`（工具失败、确认被拒、未知/未授权工具）且之后无成功 `TOOL_RESULT`，最终 `ASSISTANT_MESSAGE` 非空且不含失败声明词 → 含成功话术为 `HIGH`（误报成功），否则 `WARN`（未上报失败）；后续有成功调用或如实告知失败不命中。
   - `MISSING_ENTITY_ARG`（`WARN`）：Run 有工具调用，用户消息中提取的标识性编号（`#\d+`、`(工单|订单|编号|单号|ID|id)` 前缀编号、独立 `\d{6,}`）未出现在任何 `TOOL_CALL.argumentsJson` 中。
   - `COST_DRIFT`（`INFO`）：`prompt_tokens` 超过同 workspace + 同 `agent_profile_id` 近 7 天 `COMPLETED` Run 基线（样本 ≥20，封顶 1000 条）的 P95 × 2 且绝对差 > 2000；只做提示，列表徽标只看 `HIGH` / `WARN`。
   - 暂不做：「全文每轮重复进上下文」「prompt 前缀时间戳使缓存失效」类规则（依赖每轮模型输入，当前不落表）；跨 Run 聚类（LLM / 语义检索，P2 再评估）。
5. **扫描**：`RunAnomalyScheduler` 定时（`plugento.observability.anomaly-scan-interval` 默认 5 分钟；单轮上限 `plugento.observability.anomaly-scan-batch` 默认 200；窗口 = 上一轮水位 − 2 分钟到当前，超出上限留到下一轮）＋ 手动回填 `POST /api/v1/admin/observability/anomalies/scan`（ADMIN，审计 `observability.anomaly.scan`）。每轮按工作区检查 `features.observability`，关闭则跳过；多实例不加锁，靠唯一键幂等（量大再上 `ClusterLock`）。
6. **接口扩展（additive）**：新增 `GET /api/v1/admin/observability/anomalies`（分页，`windowHours` / `rule` / `severity` / `runIds`）与 `POST /api/v1/admin/observability/anomalies/scan`；`GET /api/v1/admin/runs/{runId}/trace` 的 `RunTraceView` 增加 `anomalies`；P1 的 `overview` 增加 `byAgent` 分组（完成 Run 数、成功率、单次 prompt Token 均值、平均耗时、异常命中数与占比）。不改 `RunAdminApi.list`。
7. **管理端 UI**：运行详情抽屉新增第 4 个 Tab「异常」（严重度 + 规则中文名 + 摘要 + 证据片段，链接跳到「步骤」）；运行列表状态列旁异常徽标（当页 `runIds` 批量取）与「仅看异常」开关（切到 anomalies 分页，不改运行列表接口）；`features.observability=false` 时不显示不请求。
8. **P1 评测回归联动**：异常卡片「生成评测用例」打开评测中心「新建用例」表单并预填（`input` = 用户消息；`FALSE_SUCCESS` → `REGEX` `失败|未能|未成功|无法|拒绝|权限不足|错误|抱歉`；`MISSING_ENTITY_ARG` → `REGEX` 编号；`COST_DRIFT` 不生成；评测集默认筛该 Run 的 Agent），走现有 `POST /api/v1/admin/eval/datasets/{id}/cases`，零后端改动。用例是「场景样本」（真实 Run 的故障条件未必在评测会话重现），保存前需人工确认。可选小增强：`eval_cases` 加 `source_run_id` / `source_rule` 溯源列；`match_mode` 增加 `NOT_CONTAINS`（列为 `VARCHAR(16)`，无需迁移）。

## 后果

- 正面：在 `COMPLETED` 的 Run 里标出误报成功 / 漏参 / 成本漂移，可解释、可下钻、可筛选；异常可沉淀为评测用例；大盘能按 Agent 看单次用量（避免全局总量互相抵消）与异常占比；数据取业务库 `session_events`，不受 trace 采样与 7 天摘要清理影响。
- 代价：新增 1 张业务库表与迁移、1 个 `kernel-api` 只读端口与实现、observability 规则/扫描器/接口、2 个新接口与运行页 UI；规则是启发式（话术词典、编号提取、Token 基线）存在误报，v1 只展示不告警，阈值需真实数据校准。
- 约束：不调模型、不告警/推送、不自动修复；`features.observability=false` 时零行为；证据只存截断片段、仅 ADMIN 可见；扫描为单实例调度 + 幂等兜底。

## 备选方案与否决原因

- 照搬文章做 LLM 初筛 + 语义聚类 + 行为模式台账：内网低流量部署收益不足，且需把 trace 内容发给外部模型（数据出域），本期否决，留 P2 评估。
- 直接读 `trace_spans` / `trace_events` 做规则：健康 span 0.2 采样丢弃、摘要 8000 截断且 7 天清空、没有最终答复与全量工具实参，支撑不了误报成功与漏参判断，否决；改为读业务库 `session_events`。
- 不落表、每次打开运行详情实时计算：省一张表，但无法筛选「仅看异常」、无法统计趋势与占比、无法给评测用例溯源，否决。
- 新开可选模块 `plugento-insight`：与 `plugento-observability` 职责重叠、增加装配与前端能力清单成本，且收口期不开大模块，否决。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270102000000__run_anomalies.sql`（MySQL / PostgreSQL 双侧）创建业务库 `run_anomalies` 表。
- 内核端口：`kernel-api` 新增 `inspect.RunInspectApi`，`kernel` 的 `RunInspectService` 复用 `RunMapper` / `MessageMapper` / `SessionEventMapper` / `UsageRecordMapper` 实现只读查询（`listFinishedForInspect`、`findLatestUserMessageBySession`、`listByRun`、`promptTokensByAgentSince`）。
- 可观测模块：`observability.anomaly` 包新增 `RunAnomalyRules`（纯函数，三条规则）、`RunAnomalyScanner`、`RunAnomalyStore`（幂等 upsert + 保留首次 `detected_at`）、`RunAnomalyScheduler`（`plugento.observability.anomaly-scan-interval` 默认 PT5M、`anomaly-scan-batch` 默认 200）、`RunAnomalyMapper`；`ObservabilityService` 增加 `anomalies` / `anomaliesForRun` / `scanAnomalies`，`RunTraceView` 增加 `anomalies`，`OverviewView` 增加 `byAgent`。
- 接口与管理端：`GET /api/v1/admin/observability/anomalies`、`POST /api/v1/admin/observability/anomalies/scan`（审计 `observability.anomaly.scan`）；运行记录页异常徽标 /「仅看异常」/「扫描异常」、运行详情「异常」Tab、异常卡片「生成评测用例」（复用评测中心接口）；监控大盘新增按 Agent 分组表。
- 自动化测试：`RunAnomalyRulesTest`（7 项纯函数用例）、`RunAnomalyIntegrationTest`（扫描命中、幂等重扫、Trace 视图、byAgent、模块关闭 404）。

## 参考

- 阿里云云原生：《告别逐条排查，从海量 Trace 中自动识别 Agent 共性问题》（蔡健，2026-12-30）
- 专题讨论稿：`.agent/topics/agent-run-anomaly-insight.md`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`（`session_events` 写入）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`（工具结果 `error` 语义）
- `backend/plugento-observability/`、`backend/plugento-eval/`、`frontend/apps/admin/src/features/{runs,observability,eval}/`

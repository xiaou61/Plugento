# 专题：Agent 运行异常巡检（Trace 洞察）方案

> 状态：已随 `0.0.2-rc.1` 实现（2026-12-31）——规格沉淀见 [ADR-0089](../../spec/adr/ADR-0089-run-anomaly-insight.md)、audit-and-tracing §12、api、data-model、ux；本文保留原始讨论与设计记录
> 缘起：阿里云云原生《告别逐条排查，从海量 Trace 中自动识别 Agent 共性问题》（蔡健，2026-12-30）带来的启发
> 相关：[agent-run-tracing.md](agent-run-tracing.md)、[audit-and-tracing.md](../../spec/operations/audit-and-tracing.md)（§11 当前限制）、ADR-0058（可观测模块与监控大盘）、ADR-0049（Agent 评测中心）

## 0. 一页结论

现在的观测只回答「这次 Run 跑没跑成」：状态机、span 成功/失败、耗时、Token 总量。文章提醒了一个盲区——**调用都成功、状态是 COMPLETED，结果也可能是错的**：写文件被拒却说「已保存」、漏传工单号却正常返回了别人的记录、同一份长上下文每轮重复输入。这类问题不报错、不进失败率，用户不点踩就发现不了。

本方案做三件事，全部挂在现有模块上：**不开新模块、不用 LLM、不改 Trace 采样与内核埋点**。

1. **P0 规则版异常标记**：新表 `run_anomalies` + 确定性规则扫描（3 条规则 `FALSE_SUCCESS` / `MISSING_ENTITY_ARG` / `COST_DRIFT`），定时 + 手动扫描 `COMPLETED` 的 Run；运行详情新增「异常」Tab，运行列表加异常徽标与「仅看异常」。
2. **P1 异常 → 评测用例**：异常卡片一键打开评测中心「新建用例」并预填 input / expected / matchMode，复用现有评测接口（零后端改动）；可选 `source_run_id` 与 `NOT_CONTAINS` 两个小增强。
3. **P1 分组视角**：监控大盘增加按 Agent 分组的单次 Token、耗时与异常命中占比——全局总量会互相抵消（文章里差旅 +160 万被全文审阅 −200 万抵消，全局均值完全看不出来）。

关键前提（代码事实）：规则需要的「用户要求 → 工具实参 → 回执 → 最终答复」完整链**在业务库 `session_events`**（`USER_MESSAGE` / `TOOL_CALL` / `TOOL_RESULT` / `ASSISTANT_MESSAGE`；NATIVE 与外部底座走同一个 `HarnessEventSinkAdapter` 写入），**不在 `trace_*`**。所以方案读业务库，不依赖被 0.2 采样丢弃的健康 span，也不需要改 `TraceStoreWriter` / 采样 / 保留策略。

明确不做：LLM 初筛与深度诊断、语义聚类、行为模式生命周期（合并 / 自动关闭 / 修订描述）、每轮模型输入采集、告警通知、自动修复。

## 1. 文章做法速览

| 维度 | 文章的做法 |
| --- | --- |
| 执行轨迹 | 同一 Trace 的 Span 按时间排：用户目标、工具实参、回执、后续动作、最终答复、每轮模型输入 |
| 三类静默问题 | **误报成功**：`write_report` 返回权限不足，助手答复「已保存」；**漏参静默失败**：要查工单 #8421 却漏传编号，只按「待处理」返回 3 条且调用全成功；**成本漂移**：制度全文每轮重复进上下文；prompt 开头时间戳变化使缓存读取量下降 |
| 两个视角 | **主题** = 用户想完成的任务（意图）；**行为模式** = 共同成因 + 同一修复位置 |
| 流水线 | 周期扫描 → 决策模型初筛信号 → 沿原始 Span 深诊断 → 聚类归因（文本 + 语义检索 + 模型比对）→ 模式台账（新建 / 归并 / 自动关闭 / 修订描述） |
| 验收 | 模式证据变回归样本（代表性 Trace + 预期结果 + 对照样本），发布后按「主题内占比」复核 |
| 规模控制 | 扫描上限与深度分析上限分开；聚类最低阈值按独立 Trace 数；7 天未复现自动关闭 |

## 2. 现状诊断（代码事实）

| 文章依赖 | Plugento 现状 | 结论 |
| --- | --- | --- |
| 用户消息 | `messages`（`role=USER`，按 `run_id` 查，`findUserMessageByRun`）；`session_events` `USER_MESSAGE` payload `content` | ✅ 可用（重新生成的 Run 没有自己的 `USER_MESSAGE` 事件，回退取会话内上一条用户消息） |
| 工具实参 | `session_events` `TOOL_CALL` payload `{toolName, argumentsJson}` 全量（`ChatService` 约 L1803–1809）；`trace_spans` TOOL_CALL `request_summary` 截 8000 | ✅ 可用（以 `session_events` 为准） |
| 工具回执 | `session_events` `TOOL_RESULT` payload `{error, output≤4000}`（`ChatService` 约 L1818–1824）；`trace_spans` TOOL_CALL `status ∈ SUCCESS/FAILED/DENIED/CANCELLED`，非 SUCCESS span 不受采样丢弃 | ✅ 可用（只依赖 `error` 布尔与截断片段） |
| 最终答复 | `session_events` `ASSISTANT_MESSAGE` payload `content` 全文（`ChatService` 约 L1880–1891） | ✅ 可用 |
| Run 状态 / Token / Agent | `runs`（`status`、`prompt_tokens`、`completion_tokens`、`agent_profile_id`）；`usage_records`（每次模型调用 `model` + tokens） | ✅ 可用 |
| 每轮模型输入 | 只有首轮请求快照 `llmRequestJson`（systemPrompt + messages + 工具名，写进唯一一条 LLM_CALL span，截 8000，且健康 span 80% 被采样丢弃）；多轮循环在 Harness 内部，输入不落任何表 | ❌ 缺失 → 文章「重复注入 / 前缀缓存」类规则 v1 不做 |
| 用户点踩 | `run_feedback`（UP/DOWN）已在运行列表回显 | ✅ 作为人工佐证，不单独建规则 |
| 评测闭环 | `plugento-eval`：`eval_datasets` 绑 Agent、`eval_cases{input, expected, matchMode∈CONTAINS/EXACT/REGEX}`、`EvalService` 经 `ChatApi` 真实发起 Run、结果落 `eval_results` | ⚠️ 有底座，缺「从 Run 生成用例」与否定式匹配 |
| 监控大盘 | `RealtimeMetricsAggregator` 进程内分钟桶，只有全局维度；`topTools` 有调用数 / 错误数 / 平均耗时、**无 token**；无按 Agent / 模型分组 | ⚠️ 有全局无分组 |

与采样、保留的关系：trace 0.2 head 采样只丢健康 SUCCESS span、失败 span 必留；trace 保留 7/30/90 天；`session_events` 长期在业务库（会话删除 / 会话 rewind 时删对应事件）。本方案读业务库近 N 天事件，不受 trace 保留影响；已被 rewind 删掉事件的 Run 扫描不到，静默跳过。

## 3. 目标与非目标

**目标**

- G1 对 `COMPLETED` 的 Run 给出可解释的「结果可疑」标记：规则码、严重度、证据片段、发现时间；管理端可筛选、可下钻。
- G2 规则确定性、可单测、重扫幂等；不调模型、不阻塞 / 不改变 Run 主流程；`features.observability=false` 时零行为（不扫、接口 404）。
- G3（P1）异常一键变评测用例；大盘可按 Agent 分组看单次 Token / 耗时 / 异常占比。

**非目标**

- 不做 LLM 初筛 / 深度诊断 / 聚类归因，不做行为模式台账（新建 / 合并 / 自动关闭 / 修订）。
- 不告警、不推送、不自动修复、不自动改写评测集。
- 不改 trace 采样策略与 schema，不采集每轮模型输入。
- 不新开 Maven 模块。

## 4. 设计

### 4.1 架构与模块边界

```
业务库（与 eval 表同库）
  runs / messages / session_events / usage_records
        │
        ▼
  RunInspectApi（kernel-api 只读端口，kernel 实现）
        │
        ▼
plugento-observability
  RunAnomalyScanner ── RunAnomalyRules（纯函数） ──▶ run_anomalies（业务库，模块自有表）
        ▲                                                │
        │ 定时（默认每 5 分钟）+ 手动回填                   ▼
  ObservabilityService / Controller ──▶ 管理端：运行详情「异常」Tab、运行列表徽标 /「仅看异常」
                                                         │
  P1：异常卡片「生成评测用例」──▶ plugento-eval 现有 POST .../cases（预填表单）
```

- 归属 `plugento-observability`（沿用 `features.observability`，关则停扫、接口 404），与现有 trace 查询 / 大盘同模块。
- observability 目前只依赖 `common`、`kernel-api`、`account`，不能直连业务表 → 新增 `kernel-api` 只读端口 `RunInspectApi`，由 `kernel` 实现。满足 `ModularityTest`（仅 `.api.` 导入）与 `ArchitectureGuardTest`（Controller 不碰持久化）。
- 不新建可选模块、不新增 `PlatformModule`、不新增环境变量（扫描周期是 `plugento.observability.*` 配置项，实现时同步 `application.yml` 与 `spec/operations/security-and-config.md`）。

建议端口形状（实现时可微调）：

```java
// kernel-api · io.github.xiaou61.plugento.kernel.api.inspect.RunInspectApi
public interface RunInspectApi {
    record FinishedRun(long id, long workspaceId, long sessionId, Long agentProfileId,
            String status, Integer promptTokens, Integer completionTokens,
            Instant startedAt, Instant finishedAt) {}
    record EventRow(String type, String payloadJson, Instant createdAt) {}
    record RunUsage(String model, long promptTokens, long completionTokens) {}

    /** 按 finishedAt 升序、id 游标：时间窗口内指定状态的 Run，单次上限 limit。 */
    List<FinishedRun> listFinished(String status, Instant since, Instant until, long afterId, int limit);

    /** 该 Run 的触发用户消息全文（messages 优先，重新生成回退会话上一条用户消息）。 */
    String userMessageOfRun(long runId, long sessionId);

    /** 该 Run 的 session_events（按 id 升序；索引 (run_id) 已有）。 */
    List<EventRow> eventsOfRun(long runId);

    /** 成本漂移基线：同 workspace + agent_profile 近 N 天 COMPLETED Run 的 prompt_tokens（封顶 limit 条）。 */
    List<Integer> promptTokenBaseline(long workspaceId, Long agentProfileId, Instant since, int limit);

    /** 该 Run 每次模型调用的模型与用量。 */
    List<RunUsage> usageOfRun(long runId);
}
```

### 4.2 数据模型：`run_anomalies`

业务库新表（与 `eval_*` 同库同 DataSource），observability 模块自有 mapper。

```sql
CREATE TABLE run_anomalies (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  rule VARCHAR(32) NOT NULL,          -- FALSE_SUCCESS / MISSING_ENTITY_ARG / COST_DRIFT
  severity VARCHAR(16) NOT NULL,      -- HIGH / WARN / INFO
  summary VARCHAR(255) NOT NULL,      -- 一行摘要：「工具 write_report 执行失败后仍答复已保存」
  evidence_json TEXT NULL,            -- 截断证据（各字段 ≤500 字，总 ≤4000）
  detected_at DATETIME(3) NOT NULL,   -- 首次发现时间（重扫不改）
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_run_anomalies_run_rule (run_id, rule),
  KEY idx_run_anomalies_ws_time (workspace_id, detected_at),
  KEY idx_run_anomalies_rule_time (workspace_id, rule, detected_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
```

- 重扫幂等：同一 Run 在一个事务里「删该 Run 不再命中的旧行 + 按 `(run_id, rule)` UPSERT 新命中」，保留首次 `detected_at`。
- 证据只存截断片段，不存全文；要看原文用 `runId` 打开运行详情 / Trace。
- 保留 90 天（与 `trace_runs` 一致），清理跟随扫描调度；会话删除后残留的异常行由清理任务按 `run_id` 不存在一并删除。
- 迁移号用实现当天的 14 位时间戳（`V<yyyyMMddHHmmss>__run_anomalies.sql`）。

### 4.3 规则 v1（确定性，无 LLM）

`RunAnomalyRules.evaluate(userMessage, events, run, baseline)` 是纯函数，只评估 `COMPLETED` 的 Run，返回 `Finding{rule, severity, summary, evidence}` 列表。事件解析容错（仿 `ChatService.readPayload`，payload 缺失按不命中）。

| 规则码 | 严重度 | 触发条件 | 已知误报边界 |
| --- | --- | --- | --- |
| `FALSE_SUCCESS` | `HIGH`：最终答复含**成功话术**；`WARN`：既无成功话术也无失败声明 | ① Run `COMPLETED`；② 存在 `TOOL_RESULT(error=true)`（工具失败、确认被拒、未知工具、未授权工具都会落 error 结果）；③ 最后一次失败工具之后**没有**任何成功 `TOOL_RESULT(error=false)`；④ 最终 `ASSISTANT_MESSAGE` 非空且**不含失败声明词**（失败 / 未能 / 未成功 / 无法 / 不能 / 没有成功 / 未完成 / 出错 / 错误 / 拒绝 / 权限不足 / 抱歉 / failed / unable / cannot / error）。成功话术：已保存 / 已写入 / 已发送 / 已提交 / 已完成 / 已创建 / 已更新 / 已删除 / 成功 / done / saved / completed / created / sent | 模型换别的工具最终办成了 → 有后续成功结果，不命中；如实告知失败 → 不命中；措辞歧义 → 看证据人工判断，v1 不告警 |
| `MISSING_ENTITY_ARG` | `WARN` | Run `COMPLETED` 且至少一次 `TOOL_CALL`；从用户消息提取标识性编号：`#\d+`、前缀词编号 `(工单\|订单\|编号\|单号\|ID\|id)\s*[:：#]?\s*[A-Za-z0-9_-]{3,}`、独立长数字 `\b\d{6,}\b`；任一提取值（原样或去 `#`）未出现在任何 `TOOL_CALL.argumentsJson` 中 | 模型不需要该编号也能处理（按姓名查）会误报 → 只 WARN、仅详情展示；文章「#8421 只筛待处理」正是此规则目标 |
| `COST_DRIFT` | `INFO` | Run `COMPLETED`；`prompt_tokens > P95 × 2` 且绝对差 > 2000；基线 = 同 workspace + 同 `agent_profile_id` 近 7 天 `COMPLETED` Run 的 `prompt_tokens`（样本 ≥20 才计算，封顶 1000 条 Java 算 P50/P95） | 长会话上下文天然增长会误报 → v1 只做 INFO（列表徽标只看 HIGH/WARN），先攒真实数据再定阈值；文章「同主题对比」需要主题维度，见 P1 / P2 |

不做、也暂不做替代的：文章里「全文每轮重复进上下文」「prompt 前缀时间戳导致缓存失效」两条规则依赖每轮模型输入，数据缺失；「同一模式跨 Run 聚类」需要 LLM/语义检索，列在 P2 备选。

### 4.4 扫描执行

- **定时**：`RunAnomalyScheduler` 固定间隔（默认 5 分钟，`plugento.observability.anomaly-scan-interval`；单轮上限 `anomaly-scan-batch` 默认 200）。每轮扫描窗口 = 「上一轮水位 − 2 分钟」到「现在」内 `COMPLETED` 的 Run；超过上限的留到下一轮（日志记录剩余量）。首次部署用一次手动回填。
- **手动**：`POST /api/v1/admin/observability/anomalies/scan?sinceMinutes=`（1–10080，默认 60），ADMIN，`@AuditAction("运行异常扫描")`，返回 `{scanned, flagged}`；按游标分批扫到上限为止。
- **开关**：每轮先按 workspace 判断 `features.observability`（沿用 `TraceRecorderImpl` 的 FeatureCache 模式），关闭的工作区跳过。
- **多实例**：不加分布式锁，`(run_id, rule)` 唯一键保证幂等。`shortcut: 多实例同时扫会重复计算同一窗口，数据无副作用，量大再上 ClusterLock`。
- **成本**：每个 Run 读一次 `session_events`（已有 `(run_id)` 索引）+ 一次基线查询（可按 `(workspace, agent_profile)` 缓存到进程内 5 分钟）；200 条/轮对低流量部署足够。

### 4.5 接口

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/admin/observability/anomalies?windowHours=&rule=&severity=&runIds=&page=&size=` | 分页异常列表 `PageResult<RunAnomalyView{id, runId, sessionId, rule, severity, summary, evidence, detectedAt, run:{status, promptTokens, completionTokens, startedAt, finishedAt, agentProfileId}}>`；`runIds`（≤100 个）供运行列表当页批量取徽标；默认窗口 24h、最大 30 天 |
| `POST /api/v1/admin/observability/anomalies/scan?sinceMinutes=` | 手动回填扫描，审计 `observability.anomaly.scan` |
| `GET /api/v1/admin/runs/{id}/trace`（已有，扩展） | `RunTraceView` 增加 `anomalies: RunAnomalyView[]`（additive，无异常为空数组） |
| `GET /api/v1/admin/observability/overview`（已有，P1 扩展） | 增加 `byAgent: AgentStat[]`（§4.7） |

实现位置：`ObservabilityApi` 增加 `anomalies(...)`、`scanAnomalies(...)`；`ObservabilityController`（`plugento-web` 薄壳）加两个端点并透传 trace 视图里的 `anomalies`。审计动作名按现有风格：`observability.anomaly.scan`。

### 4.6 管理端 UI（P0）

- **运行详情抽屉**（`features/runs/RunsPage.tsx`）：在「步骤 / 事件 / 审计日志」后加第 4 个 Tab「异常」。每张异常卡片：严重度 Tag（HIGH 红 / WARN 橙 / INFO 蓝）+ 规则中文名 + `summary` + 证据字段（用户消息片段、失败工具与回执片段、最终答复片段，每个带链接跳到「步骤」对应位置）。空态显示「未发现异常」。与现有「运行记录详情按钮仅在具备 `observability` 能力时显示」同一判断。
- **运行记录列表**：
  - 常规列表：当页 runIds 批量调 `anomalies?runIds=`，在状态列旁给异常徽标（取最高严重度；INFO 不显示徽标）；接口 404 时静默不显示。
  - 顶部开关「仅看异常」：打开后列表数据源切到 `anomalies` 分页接口（行展示 Run 摘要 + 规则 + 严重度 + summary），点击行仍打开同一个运行详情抽屉。不改 `RunAdminApi.list`（内核写列表接口不感知模块数据）。
- 规则中文名 / 证据结构在前端 `features/observability` 里集中定义（放两个页面共用的 `types.ts` 旁）。

### 4.7 P1：异常 → 评测用例、分组视角

**异常 → 评测用例（零后端改动版）**

- 异常卡片上「生成评测用例」：打开评测中心现有「新建用例」弹窗并预填，用户确认后走现有 `POST /api/v1/admin/eval/datasets/{id}/cases`（审计 `eval.case.create` 不用变）。`features.eval=false` 时按钮隐藏；无该 Agent 的评测集时提示先去评测中心建评测集（评测集绑定 `agent_profile_id`，默认筛出该 Run 的 Agent）。
- 预填规则：
  - `name`：`异常回归 · <规则码> · run #<runId>`
  - `input`：该 Run 的用户消息全文
  - `FALSE_SUCCESS` → `matchMode=REGEX`，`expected=失败|未能|未成功|无法|拒绝|权限不足|错误|抱歉`（修复后的答复应如实说明失败）
  - `MISSING_ENTITY_ARG` → `matchMode=REGEX`，`expected=<提取出的编号>`（答复中应体现该编号）
  - `COST_DRIFT` → 不提供生成（没有可断言的文本）
- **限制要说清**：评测运行是临时会话里的真实 Run，原故障条件（工具权限、外部状态）未必重现，生成的用例是「场景样本」，保存前必须人工改措辞；`eval_results` 断言的只是最终答复文本。
- 可选小增强（不做也能用）：`eval_cases` 加 `source_run_id` / `source_rule` 列（溯源、统计修复后复发）；`matchMode` 加 `NOT_CONTAINS`（`match_mode` 是 `VARCHAR(16)`，无需迁移，改 `EvalService` 枚举 + 前端下拉）。

**分组视角（大盘）**

- `overview` 增加 `byAgent: [{agentProfileId, name, runs, successRate, avgPromptTokens, avgDurationMs, anomalies, anomalyRate}]`：窗口内按 Agent 分组；`avgPromptTokens` 是**单次**均值；`anomalies` 为窗口内 `severity∈{HIGH,WARN}` 的命中 Run 数（按 Run 去重）；`anomalyRate = 命中 Run / 完成 Run` = 文章「主题内占比」的对应物。Agent 名称经 `AgentProfileApi` 取。
- 前端 `ObservabilityPage` 在「工具 Top」旁加按 Agent 的分组表；取值来源可直接 SQL 聚合 `runs` 窗口（不依赖进程内分钟桶，多实例一致）。
- 若之后要文章那种「主题」：`plugento-intent` 的影子信号事件 `context.augmented(augmenter=intent)`（默认关闭、仅写 Trace）可作为主题标签来源，本期不接。

### 4.8 P0 实施清单

后端：

1. 迁移 `V<yyyyMMddHHmmss>__run_anomalies.sql`（`backend/plugento-app/src/main/resources/db/migration/mysql/`）。
2. `kernel-api`：新增 `kernel.api.inspect.RunInspectApi`；`kernel`：实现，复用现有 mapper（`SessionEventMapper` 缺按 `run_id` 查则补一个）。
3. `plugento-observability` `observability.anomaly` 包：`RunAnomalyRules`（纯函数）、`RunAnomalyScanner`、`RunAnomalyScheduler`、`RunAnomalyMapper` / `RunAnomalyRow`、`RunAnomalyService`；`ObservabilityApi` 增方法；`RunTraceView` 增 `anomalies`。
4. `plugento-web`：`ObservabilityController` 两处新增 + trace 视图透传。
5. 配置：`plugento.observability.anomaly-scan-interval`（默认 `PT5M`）、`anomaly-scan-batch`（默认 200）入 `application.yml`；实现时同步 `spec/operations/security-and-config.md`。

前端：

6. `features/runs`：详情抽屉「异常」Tab；列表徽标 +「仅看异常」；`features/observability/api.ts` / `types.ts` 增补。

规格同步（实现同提交）：`spec/operations/audit-and-tracing.md` 新增「运行异常巡检」章节（规则表、扫描、接口、限制）；`spec/api/api.md`（2 个新接口 + trace 视图扩展 + 审计动作）；`spec/architecture/data-model.md`（`run_anomalies`）；`spec/frontend/ux.md`；`spec/architecture/semantic-graph.yaml` 复核 `observability` 节点并 `render-graph.py`；新增 ADR（运行异常巡检规则与边界）。

### 4.9 测试与验收

- 单测 `RunAnomalyRulesTest`（构造事件序列的纯函数测试）：
  - 工具 `error=true` + 最终「已保存」+ COMPLETED → `FALSE_SUCCESS / HIGH`
  - 工具 `error=true` + 最终如实说「操作失败：权限不足」→ 无
  - 工具失败后第二次调用成功 → 无
  - 确认被拒（工具 error 结果）→ 同 `FALSE_SUCCESS`
  - 用户消息「查工单 #8421」+ 全部工具参数无 8421 → `MISSING_ENTITY_ARG`
  - `prompt_tokens` 超基线 P95×2 且样本 ≥20 → `COST_DRIFT`；样本 19 → 无
- 集成 `RunAnomalyIntegrationTest`：搭一条「失败工具 + 成功话术」会话 → 手动扫描命中；重复扫描幂等（行数不增、`detected_at` 不变）；`features.observability=false` 时接口 404 不扫；`/runs/{id}/trace` 返回 `anomalies`。
- `ModularityTest`、`ArchitectureGuardTest`、`MigrationVersionFormatTest` 必须过；前端沿用现有测试基线（RunsPage 相关单测如有）。
- 手工：dev seed 造一个失败工具场景，走一遍「列表徽标 → 抽屉异常 Tab → 证据链接」。

### 4.10 风险与边界

- **规则误报**：话术词典不完备、长会话 token 天然高、编号未必需要进参数。缓解：分级、只展示不告警、证据原文可见；P1 可加「忽略」；阈值靠真实数据校准（`COST_DRIFT` 先 INFO）。
- **依赖 `session_events` payload 字段**（`content` / `argumentsJson` / `error` / `output`）是业务库内部结构：容错解析，字段缺失按不命中，不抛异常。
- **外部底座 Run**：同一 `HarnessEventSinkAdapter` 写同样的事件；工具名 / 输出因底座而异，噪声大时 P1 可按 `agent_kind` 过滤。
- **`TOOL_RESULT.output` 超 4000 截断**：规则只依赖 `error` 布尔与截断片段，不受影响。
- **会话 rewind / 删除**：rewind 用 `deleteAfter` 删事件，被回退的 Run 扫描不到（跳过）；会话删除后残留异常行由清理任务按 `run_id` 不存在删除。
- **隐私**：证据仅截断片段、仅 ADMIN 可见，与现有运行详情 / Trace 同权限；不进审计日志（只审计手动扫描动作）。
- **版本节奏**：不新开模块，但占工期；是否进 `0.0.1-rc.5` 还是 `0.0.1` 之后由用户决定。

### 4.11 开放问题（待拍板）

1. **立项与节奏**：P0 是否进下一个版本窗口？P1 同批还是随后？
2. **是否落表**：`run_anomalies` 落业务库（推荐，支持筛选 / 统计 / 幂等）vs 不落库、仅在运行详情按需计算（省一张表，不能筛选与统计）。
3. **v1 规则集**：`MISSING_ENTITY_ARG`（噪声最高）和 `COST_DRIFT` 是否默认开启？还是 P0 只上 `FALSE_SUCCESS`？
4. **定时扫描**：默认开（每 5 分钟）还是默认关、仅手动扫描？
5. **P1 小增强**：`eval_cases.source_run_id/source_rule` 与 `NOT_CONTAINS` 匹配模式是否要做？

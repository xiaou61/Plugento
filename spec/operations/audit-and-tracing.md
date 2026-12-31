# 07 · 审计与运行追踪

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31

审计与追踪是两条**相互独立**的管线：审计回答“谁在什么时候做了什么、结果如何、改了什么”（合规与操作追溯，同步强一致、长期保留）；追踪回答“一次 Agent 运行内部每一步花了多久、模型与工具做了什么、为什么失败”（诊断与性能，异步高吞吐、分级保留并兼容 OTLP）。

---

## 第一部分：管理员操作审计

### 1. 写入链路

```
HTTP 请求
  │
  ├─ AuditRequestCachingFilter：仅对 JSON 请求体缓存（ContentCachingRequestWrapper，64KB 上限）
  │
  ├─ AuthFilter：解析 Principal（未登录/无权限在此直接返回，不进入拦截器）
  │
  ├─ Controller @AuditAction("xxx")   ── 手动认证事件在 AuthController 直接写 AuditLogService
  │       │
  │       ├─ Service 层：AuditChanges.set(before, after) 记录业务字段前后差异（ThreadLocal）
  │       ├─ 可选：request.setAttribute("plugento.audit.targetId", runId)
  │       │
  │       ▼
  └─ AuditLogInterceptor.afterCompletion：组装 audit_logs 并写入（失败只 warn，不影响业务）
         ├─ 操作者：id / username / displayName / role
         ├─ 动作动作清单 + 中文 description（审计动作映射）
         ├─ HTTP 方法、路径、状态码、成功与否、错误信息、IP、UA
         ├─ requestJson：请求体经 WebAuditSupport 脱敏（password/token/secret/apiKey/privateKey 等 → ******）
         ├─ changesJson：AuditChanges 的 before/after，同样脱敏与截断
         └─ 清理 AuditChanges ThreadLocal，防止线程复用串味
```

- 全局认证事件（登录/登录失败/刷新/刷新失败/退出）写 `workspace_id=0`；管理端审计查询可见全局事件 + 当前工作区事件。
- 审计动作清单随功能增长（含认证、业务与管理端，完整清单见 [api/api.md §7](../api/api.md#7-审计动作清单)）；0.0.2-rc.2 新增 Agent 身份与按次授权相关动作 `agent-identity.ensure/rotate/revoke/auto-provision`、`agent-identity.policy.create/update/delete`、`agent-auth.decision/proposal.created/approved/denied/expired/cancelled/token.issued/token.consumed` 与 `oauth.token.exchange`（ADR-0104，详见 §13）；rc.3 新增 `session.member.add`（添加会话成员）、`session.member.update`（修改会话成员角色）、`session.member.remove`（移除会话成员）、`session.member.leave`（退出会话）、`session.owner.transfer`（转移会话所有者，changes 记 `ownerUserId` 前后值），`targetType="session"`、`changes_json` 记录 `{userId, role}` 前后值；`CHAT_MESSAGE` 人类聊天为纯展示写入不记审计；`run.confirm` / `run.cancel` / `run.start` / `run.regenerate` 的 `actor` 为实际操作登录人。
- 知识检索与记忆注入通过 Trace 事件 `context.augmented`（augmenter=knowledge/memory，含命中数、chunkIds、memories 数与 hasSummary；rc.3 起 `ContextRequest.userId` 为 Run 发起人，个人记忆按发起人隔离）记录；意图与澄清 v2（[ADR-0044](../adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，v2-A 已落地，默认关闭，未定版本）：`intent.clarify=true` 时主模型通过内置只读工具 `ask_user_question` 发起澄清，走现有工具调用事件/Trace（工具名 `ask_user_question` + 参数；不新增 SSE 事件或 Run 状态，软澄清）；`intent.fastPath=true` 时 `intent` 增强器（`plugento-intent`）在规则或可选 Embedding 快路命中时写 Trace 事件 `context.augmented`（augmenter=`intent`，attributes：`fastPath=true`、`fastPathSource=rule|embedding`，规则命中附 `fastPathRules`；仅命中时写）；仅 `intent.shadow=true` 时同增强器才调用默认模型写影子信号 `context.augmented`（augmenter=`intent`，attributes：`shadow=true`、`ok`、`intent`、`confidence`、`ambiguous`、`missing`、`clarifyQuestion`、`clarifyHint`、`recognizer`、`latencyMs`；失败附 `reason`；不存原始 query/证据、不落库；不注入 prompt；与 fastPath 同时开启时属性合并）；多 Agent 工作流编排（ADR-0045）的每个 agent 步骤落成普通 Run（`session_id`/`child_run_id` 记录在 `workflow_run_steps`，Trace 与审计沿用子 Run），审批/取消写 `workflow.run.*` 审计；上下文预算分配通过 Trace 事件 `context.budget`（contextWindow、inputBudgetTokens、fixedTokens、historyTokens、historyMessagesKept/Dropped；**rc.3 新增** `toolsSchemaTokens`（当前下发工具 schema 估算 token）、`toolsTotalAvailable`（当前 Agent 可用工具总数）、`toolsPinnedCount`（初始常驻 + 已按需展开工具数）、`toolsDisclosureMode`（`full`/`progressive`））记录，用于观察工具 schema token 占比与渐进披露效果；`memory_save` 工具调用写 `memory.create` 审计，`knowledge_search` 只读不写审计、引用写入 `run_knowledge_citations`。完整清单见 [api/api.md](../api/api.md#7-审计动作清单)。
- `run.start` / `run.regenerate` 通过请求属性 `plugento.audit.targetId` 回填 `runId`，使运行记录与操作日志可以互链。
- 0.0.2-rc.2 审计动作（ADR-0101）：`mcp-app.tool.call`（MCP App 界面发起工具调用，记录 widgetId/sessionId/工具全名/状态，不记录参数原文）、`mcp-app.context.update`（更新界面模型上下文，记录 widgetId 与大小）、`mcp-app.resource.refresh` / `mcp-app.resource.update`（管理端刷新/启停 UI 资源，`AuditChanges` 记录 before/after）、`ag-ui.run`（AG-UI 兼容端点发起 Run，targetId=runId）。
- rc.3 审计动作：`session.share-link.create` / `session.share-link.revoke`（公开分享链接，targetId=sessionId）、`acl.grant` / `acl.revoke`（通用 ACL）、`knowledge.evaluate` / `knowledge.source.create` / `knowledge.source.delete` / `knowledge.source.sync`（知识库 Phase 3）；聊天消息发送/编辑/撤回与通知已读是纯展示写入，不写审计；`html_widget` 产物仅记 Run 步骤（`html_widgets` 版本落业务库），`GET /api/v1/widgets/{id}/render` 仅返回 strict CSP 的静态 HTML。
- 0.0.2-rc.2 治理中心（ADR-0105）审计动作：`governance.agent.update`（更新治理档案，`AuditChanges` 记 owner/risk/autonomy/reviewCycle/评审字段前后值）、`governance.agent.review`（记录治理评审）、`governance.change.create` / `governance.change.apply` / `governance.change.reject`（变更评审提交/应用/驳回，targetType=`agent-governance-change`，targetId=评审单 ID，提交与应用写 before/after）；双人确认的每次 `POST /api/v1/runs/{runId}/confirm` 仍记既有 `run.confirm` 审计，`confirmation.required` 载荷追加 `stage/requiredApprovals/firstApproverUserId`，`confirmation.decided` 载荷追加 `approvalsRequired`，工具 Span attributes 追加 `dualConfirmation/autonomyLevel/(firstApproverUserId)`。
- 登录失败时记录尝试的用户名（如有）、IP、UA 与失败原因；密码绝不出现在 `requestJson`/`changesJson`。

### 2. 查询与展示

- 合规导出（ADR-0071）：`GET /api/v1/admin/audit-logs/export`（仅 ADMIN）按时间（`[from, to)`，ISO-8601 或 `yyyy-MM-dd`）、操作者（`actor`）、资源（`targetType`/`targetId`）、动作、成功状态与关键字筛选，`format=xlsx`（默认，POI 生成、字符串单元格不成公式）或 `csv`（UTF-8 BOM、字段转义、`= + - @` 开头单元格前置单引号防公式注入）、`json`，`limit` 默认 1000、上限 5000；只导出审计表已脱敏内容，导出行为记 `audit.export` 审计。
- 接口：`GET /api/v1/admin/audit-logs?page=&size=&keyword=&action=&success=`；`keyword` 模糊匹配操作人、描述、动作、路径、targetId；分页见 [api/api.md](../api/api.md)。
- 管理端「操作日志」页：统一 `PagedTable`（每页 10/20/50 + 总数 + 跳页），筛选区含动作下拉（中文标签）、关键字、成功/失败；列：时间、操作人（姓名/账号/角色）、动作（中文）、描述、目标（targetType/targetId）、方法与路径、状态码/成功徽标、IP、操作「查看」。
- **详情抽屉**：基础信息 `Descriptions` + 请求参数（脱敏 JSON 格式化）+ 变更前后对比（before/after）+ 错误信息 + User-Agent；若 targetType=run 且 targetId 存在，可点击“查看运行追踪”打开运行详情抽屉的对应 Tab；运行详情里的审计 Tab 也可反跳审计详情。

### 3. 脱敏与截断（`WebAuditSupport`）

- 敏感键（大小写不敏感、含嵌套 JSON 递归）：`password`、`passwordHash`、`token`、`accessToken`、`refreshToken`、`secret`、`apiKey`、`privateKey`、`authorization`、`cookie` 等 → `******`。
- 扩展配置类 secret 字段只保留“已配置/空”语义，不回传真实值到审计。
- 单字符串截断 400 字符、整个 JSON 截断 4000 字符，避免审计表膨胀和存放大对象。

---


**A2A 互操作（ADR-0099）**：`/api/v1/a2a/message:send|message:stream`、`/api/v1/a2a/tasks/{id}:cancel|:subscribe` 由 `A2aServerController` 标注 `@AuditAction`（`a2a.message.send` / `a2a.message.stream` / `a2a.task.cancel` / `a2a.task.subscribe`，targetType=`a2a_task`，targetId=taskId）；管理端远程 Agent 登记/修改/删除/刷新记 `a2a.remote.create/update/delete/refresh`，`authToken` 由 `WebAuditSupport` 脱敏。Agent 任务经 `ChatApi.startRun` 产出普通 Run（Trace/成本/配额沿用），工作流任务经 `WorkflowApi.startRun`。

## 第二部分：Agent 运行追踪（Run Tracing）

### 4. 设计目标与原则

1. **热路径只入队**：`TraceRecorder` 在 LLM/工具循环中只做轻量组装与入队，队列满时计数丢弃，绝不阻塞模型/工具主流程。
2. **业务状态与轨迹分析拆分**：`runs`/`usage_records`/`audit_logs` 留在业务 MySQL 同步强一致；轨迹写独立 `trace_*` 表（MVP 同实例独立 Hikari 连接池 `TraceJdbc`，可通过 `PLUGENTO_TRACE_DB_URL` 切到独立库/Schema）。
3. **队列用 Redis Streams**：多实例共享、Consumer Group、`XAUTOCLAIM` 接管 pending（Worker 启动时及每 `PLUGENTO_TRACE_PENDING_RECLAIM_INTERVAL_MS` 周期，默认 30s，接管的消息返回并重放；用 `ClaimedMessages.getId()` 的 next-start 游标续扫，避免大 PEL 重复扫头部）、`XACK` + 近似 `XTRIM`；未配置 Redis 时自动退回有界内存队列（本地/测试）。
4. **批量落库**：Worker 批量消费（默认 200 条 / 200ms），`TraceStoreWriter` 批量 `INSERT IGNORE`（span/event 幂等）与 UPSERT `trace_runs`；同一批写入连续失败达到 `plugento.trace.max-write-retries`（默认 3）后记录错误并 `XACK` 丢弃该毒丸批次，避免阻塞后续 Trace 消费。
5. **标准兼容**：内部模型字段对齐 OpenTelemetry `trace_id/span_id/parent_span_id` 与 GenAI 语义约定，对外提供 OTLP 接收端点。
6. **分级保留 + 采样**：原始明细 7 天 / 步骤摘要 30 天 / Run 汇总 90 天；健康成功 span 采样，摘要、关键事件、非成功 span 始终保留。
7. **模块归属（rc.4，ADR-0058）**：采集端口与埋点留在内核（`kernel-api`/`kernel`），实现、队列、存储、OTLP 接入、查询与实时指标全部在可选模块 `plugento-observability`（`features.observability` 默认开启，关闭后管理端接口 404 且停止采集新 Trace）。

### 5. 架构图与业务流程图

![Agent 运行追踪技术架构](../architecture/diagrams/agent-run-tracing-architecture.svg)

![Agent 运行追踪业务流程](../architecture/diagrams/agent-run-tracing-business-flow.svg)

### 6. 组件一览

| 组件 | 位置 | 职责 |
| --- | --- | --- |
| `TraceRecorder`（API）+ `TraceIds` | `plugento-kernel-api` `kernel.api.trace` | 槽位无关接口：`recordSpan`、`recordEvent`、`recordRun`、`nextSeq`、`newSpanId` |
| `NoopTraceRecorder` / `TraceFallbackConfiguration` | `plugento-kernel` `kernel.trace` | 可观测模块未装配时的兜底：保留 seq/spanId 语义，不落任何追踪数据 |
| `TraceRecorderImpl` | `plugento-observability` `observability.trace` | 开关检查（5 秒缓存）、实时指标累计、采样决策、组装消息、入队；维护入队/丢弃/采样丢弃计数 |
| `TraceTransport` / `RedisStreamTraceTransport` / `MemoryTraceTransport` | `plugento-observability` `observability.trace` | 生产 XADD/消费组；无 Redis 时有界内存队列 |
| `TraceTransportConfiguration` | `plugento-observability` `observability.trace` | 根据 `PLUGENTO_TRACE_REDIS_URL` 选择实现 |
| `TraceWorker` | `plugento-observability` `observability.trace` | 虚拟线程后台消费，批量交给 Writer；维护已写入/失败批次数 |
| `TraceStoreWriter` | `plugento-observability` `observability.trace` | 批量 `INSERT IGNORE` span/event，UPSERT `trace_runs`；单批默认 200（分片原则 ≤1000） |
| `TraceJdbc` / `TraceProperties` | `plugento-observability` `observability.trace` | 独立 Hikari 连接池与配置 |
| `TraceQueryService` | `plugento-observability` `observability.trace` | 管理端读：Run trace 聚合、步骤（优先 span，回退 `run_steps`） |
| `TraceRetentionService` / `TraceRetentionScheduler` | `plugento-observability` `observability.trace` | 7/30/90 分级清理，默认每 30 分钟 |
| `RealtimeMetricsAggregator` | `plugento-observability` `observability.metrics` | 入队前（采样前）按工作区分钟桶累计 Run/LLM/工具指标，供实时监控大盘读取 |
| `ObservabilityService`（实现 `ObservabilityApi`） | `plugento-observability` `observability.application` | Run trace 查询（含旧 `run_steps` 回退）与 `overview` 窗口聚合 |
| `ObservabilityController` | `plugento-web` | 管理端薄壳：`/api/v1/admin/runs/{id}/trace`、`/steps` 与 `/api/v1/admin/observability/overview`，`features.observability` 关闭时 404 |
| `TraceOtlpIngestor` + HTTP 控制器 + gRPC `TraceService` | `plugento-observability` `observability.otlp` | OTLP JSON/Protobuf/gRPC 接收、鉴权、映射到 `TraceRecorder` |
| `ChatService` / `ToolGatewayImpl` | `kernel.application` | 热路径埋点：LLM_CALL / TOOL_CALL span；run.started / confirmation.required / confirmation.decided / run.finished 事件；仅依赖 `TraceRecorder` 端口 |

### 7. 数据模型、状态与保留

表结构与索引见 [architecture/data-model.md](../architecture/data-model.md#14-运行追踪plugento-observability-tracejdbc3-张)。

- `trace_runs`：每次 Run 一行摘要（状态、模型、tokens、耗时、错误、trace_id、起止时间）。
- `trace_spans`：LLM_CALL、TOOL_CALL 及 OTLP_SPAN；`seq` 内存递增用于排序，确认 stepId 使用 seq；`request_summary/response_summary/attributes_json` 存截断摘要。
- `trace_events`：`run.started`、`confirmation.required`、`confirmation.decided`、`run.finished`、`error` 等；对外 OTLP 上报按其 event/span 映射。
- 幂等键：span `span_id` 唯一、event `event_id` 唯一，写入 `INSERT IGNORE` 可安全重放。

| 数据 | 7 天后 | 30 天后 | 90 天后 |
| --- | --- | --- | --- |
| `trace_events` | 删除 | — | — |
| `trace_spans` 摘要列 | 置空（保留行） | 删除行 | — |
| `trace_runs` | — | — | 删除 |

### 8. 采样（Head 采样，已启用）

- 配置：`PLUGENTO_TRACE_SAMPLING_ENABLED`（默认 `true`）、`PLUGENTO_TRACE_SAMPLING_RATE`（默认 `0.2`）。
- 策略：按 `trace_id` 哈希做确定性 Head 采样，同一条 trace 的判定稳定；**始终保留**：`trace_runs` 摘要、`run.*`/`confirmation.*`/`error` 等关键事件、任何非 `SUCCESS` span（失败/拒绝/取消/UNSET 均保留）；健康且 `SUCCESS` 的 span 只有命中采样才写入，未命中丢弃。
- 计数：`TraceRecorderImpl.sampledOutCount()` 可观测被丢弃数量（后续接指标系统）。
- 管理端暂无采样率可视化配置，需通过环境变量调整（压测后调优）。

### 9. OTLP 接入

- 传输：OTLP/HTTP `POST /v1/traces`（`application/json` 与 `application/x-protobuf`）+ OTLP/gRPC `TraceService.export`（`PLUGENTO_TRACE_OTLP_GRPC_PORT`，默认 4317，`0` 关闭）。
- 鉴权：`PLUGENTO_TRACE_OTLP_API_KEY` 非空时要求 `Authorization: Bearer <key>` 或 `x-api-key: <key>`；不匹配返回 401 / `UNAUTHENTICATED`。生产环境**必须**配置该 key。
- 映射：span 的 traceId/spanId/parentSpanId/name/status/时间/属性 → `TraceRecorder.Span(type=OTLP_SPAN)`；支持 `gen_ai.tool.name`、`gen_ai.request.model`、`gen_ai.usage.input_tokens|prompt_tokens`、`gen_ai.usage.output_tokens|completion_tokens`；`plugento.workspace_id`（缺省 `PLUGENTO_TRACE_OTLP_WORKSPACE_ID`，默认 1）、`plugento.run_id`、`plugento.session_id` 用于归属关联。
- 生产部署已通过反向代理暴露 `/v1/traces`（HTTP）；gRPC 4317 需在防火墙/云安全组放行后才能公网直连（当前仅本机/内网验证）。
- 采样同样作用于 OTLP span（SUCCESS 健康 span 可被采样，FAILED 始终保留）。

### 10. 查询 API 与管理端 UI

- `GET /api/v1/admin/runs/{runId}/trace` → `RunTraceView{traceId, run, steps, events, auditLogs}`：
  - `steps` = `trace_spans` 按 `seq` 排序（无 Trace 数据时回退读取旧 `run_steps`）；
  - `events` = `trace_events` 时间线；
  - `auditLogs` = `audit_logs` 中 `target_type='run'` 且 `target_id=runId` 的 `run.start/run.confirm/run.cancel`。
- 管理端「运行记录」详情为 820px 抽屉，三个 Tabs：
  1. **步骤**：相对起点的横向瀑布图（按总耗时占比绘制）+ `Timeline` 时间线（类型、状态、耗时、模型/工具名、参数与响应摘要 JSON）；
  2. **事件**：`trace_events` 时间线（类型、名称、状态、payload 摘要）；
  3. **审计日志**：关联操作日志列表，可打开审计详情；审计详情抽屉中也可“查看运行追踪”互链。

### 10.1 实时监控大盘与模块拆分（rc.4，ADR-0058）

- **可选模块**：`plugento-observability`（仅依赖 `common`、`kernel-api`、`account`）；`PlatformModule` 能力 `observability`、`featureKey=features.observability`（默认开启）；管理端「监控大盘」页（运行治理分组，`capability=observability`）。`features.observability=false` 时能力清单移除、菜单隐藏、`/api/v1/admin/observability/**` 与 `/api/v1/admin/runs/{id}/trace|steps` 返回 404，`TraceRecorderImpl` 停止入队与新指标累计（已有数据保留）。
- **实时指标**：`RealtimeMetricsAggregator` 在 `TraceRecorderImpl` 入队前（采样之前）按工作区 + 分钟桶累计：Run 完成/失败/取消、耗时样本、Token、LLM/工具调用与错误、按工具统计；保留 65 分钟，每分钟每类最多 400 个耗时样本估算 P95。
- **概览接口**：`GET /api/v1/admin/observability/overview?window=5|15|60` → `OverviewView{windowMinutes, generatedAt, summary, series, topTools, recentRuns, pipeline}`：
  - `summary`：totalRuns/completedRuns/failedRuns/cancelledRuns/successRate、activeRuns（RUNNING + WAITING_CONFIRMATION）、waitingConfirmation、avgDurationMs/p95DurationMs、prompt/completionTokens、llmCalls/llmErrors/toolCalls/toolErrors、p95LlmMs/p95ToolMs；
  - `series`：按分钟补齐的 `{minute, completed, failed, cancelled, llmCalls, llmErrors, toolCalls, toolErrors, promptTokens, completionTokens, avgDurationMs}`；
  - `topTools`：调用次数 Top 8（调用数、错误数、平均耗时）；`recentRuns`：最近 8 条 Run（`RunAdminApi.list`）；
  - `pipeline`：traceEnabled、transport（`redis-stream`/`memory`）、samplingEnabled/samplingRate、enqueued/dropped/sampledOut、written/failedBatches、storeAvailable。
- **管理端页面**：深蓝大屏样式，KPI 6 卡（活跃 Run、成功率、平均耗时、Token、LLM 调用、工具调用）+ 3 张 ECharts 折线图（运行趋势、Token 趋势、调用与错误趋势）+ 工具 Top CSS 条形排行 + 最近运行表（点击跳 `/runs?runId=` 打开追踪抽屉）+ 追踪管线状态面板；窗口 5/15/60 分钟，每 3 秒轮询（页面不可见时暂停）。运行记录详情按钮仅在具备 `observability` 能力时显示。
- **限制**：指标为进程内内存分钟桶，重启后重新累计，多实例部署时仅统计本实例流量；暂无告警规则与通知（后续 P2）；暂无 SSE 推送。

### 11. 已验证项与当前限制

已由自动化测试与生产自测验证：
- `TraceIntegrationTest`（4 项）：OTLP JSON 入库、Protobuf 入库、采样（成功 span 丢弃/失败 span 保留）、保留清理；`TraceGrpcIntegrationTest`：gRPC 鉴权与入库；`ChatFlowIntegrationTest` 验证真实 Run 追踪异步落库与实时监控大盘 `overview` 接口；模块单测 `RealtimeMetricsAggregatorTest`、`TraceRecorderFeatureGateTest`、`TraceWorkerReclaimTest`、`TraceWorkerPoisonBatchTest`。
- 生产 smoke（不含地址与密钥）：外部 `/v1/traces` JSON 上报采样行为、错误 key 401、Stream 消费组运行、管理端运行详情 Tabs 与瀑布图渲染、gRPC 端口监听。

当前限制（后续专题）：
- 采样率未接入管理端设置页（仍由 `PLUGENTO_TRACE_SAMPLING_RATE` 控制）；监控大盘已展示入队/丢弃/采样丢弃/写入失败等管线计数。
- Trace UI 为步骤序列 + 瀑布图，未做多层 span 树（`parent_span_id` 已入库）。
- Redis 不可用时入队失败计入丢弃计数。
- 压测脚本、基线与 SLO 尚未落地（计划：平台压测隔离模型波动 + 端到端压测，覆盖 50/200/500/1000 活跃 Run 与持续运行）。
- 原始大字段仅摘要/截断，尚无对象存储引用（`object_key` 预留）。
- 实时指标为进程内内存态：重启清空、多实例按实例本地统计；告警规则与通知渠道（`AlertNotifier` 槽位）尚未实现。

### 12. 运行异常巡检（Rule-based Run Anomaly Insight，0.0.2-rc.1，ADR-0089）

现在的运行追踪只回答「这次 Run 跑没跑成」；异常巡检在 `COMPLETED` 的 Run 里标出**调用都成功但结果可疑**的情况。它读取业务库 `runs` / `messages` / `session_events` / `usage_records`（NATIVE 与外部底座都由同一 `HarnessEventSinkAdapter` 写 `session_events`），不依赖被采样的健康 span，也不改 `trace_*` schema/采样/保留策略。实现位于可选模块 `plugento-observability` 的 `observability.anomaly` 包，沿用 `features.observability` 开关（关闭时零扫描、接口 404）。

- **表 `run_anomalies`**（业务库，与 `eval_*` 同 DataSource）：`id, workspace_id, run_id, rule, severity, summary, evidence_json, detected_at, updated_at`；唯一键 `(run_id, rule)`；索引 `(workspace_id, detected_at)`、`(workspace_id, rule, detected_at)`。重扫幂等：同一 Run 不再命中的旧行删除、命中行更新保留首次 `detected_at`；证据仅存截断片段（单字段 ≤500 字、总 ≤4000）；保留 90 天，清理随定时扫描执行并按 `run_id` 不存在删除孤儿。
- **只读端口 `RunInspectApi`**（`kernel-api` 的 `inspect` 包，`kernel` 的 `RunInspectService` 实现）：`listFinished(workspaceId|null, status, since, until, afterId, limit)`（按 `finished_at` 窗口 + id 游标）、`userMessageOfRun`（`messages` 优先，重新生成回退会话最近一条用户消息）、`eventsOfRun`（`session_events` 按 id 升序）、`promptTokenBaseline`（同 workspace + 同 Agent 近 7 天 `COMPLETED` Run 的 `prompt_tokens`，封顶 1000 条）、`usageOfRun`。observability 仍只依赖 `common` / `kernel-api` / `account`（另直接引入 MyBatis starter 并 `@MapperScan("...observability.anomaly")`）。
- **规则 v1（纯函数 `RunAnomalyRules`，只评估 `COMPLETED` 的 Run，payload 缺失/非法按不命中）**：

| 规则码 | 严重度 | 触发条件 | 说明 |
| --- | --- | --- | --- |
| `FALSE_SUCCESS` | `HIGH`：最终答复含成功话术；`WARN`：既无成功话术也无失败声明 | 存在 `TOOL_RESULT(error=true)` 且其后没有任何成功 `TOOL_RESULT(error=false)`；最终 `ASSISTANT_MESSAGE` 非空且不含失败声明词（失败/未能/未成功/无法/不能/没有成功/未完成/出错/错误/拒绝/权限不足/抱歉/failed/unable/cannot/error）；含成功话术（已保存/已写入/已发送/已提交/已完成/已创建/已更新/已删除/成功/done/saved/completed/created/sent）为 HIGH，否则 WARN | 证据含 userMessage / failedTool / failedToolCallId / failedOutput / finalAnswer / successWord（各截断 500 字） |
| `MISSING_ENTITY_ARG` | `WARN` | Run 至少一次 `TOOL_CALL`；用户消息提取的标识性编号（`#\d+`、`(工单\|订单\|编号\|单号\|ID\|id)` 前缀编号、独立 `\d{6,}`）任一未出现在任何 `TOOL_CALL.argumentsJson` 中 | 证据含 identifiers / missing / toolCalls；不告警，只在详情与列表中展示 |
| `COST_DRIFT` | `INFO` | `prompt_tokens > P95 × 2` 且绝对差 > 2000；基线样本 ≥20（同 workspace + 同 Agent 近 7 天，封顶 1000 条，Java 计算 P50/P95） | 列表徽标只看 HIGH/WARN；先攒数据再调阈值 |

  暂不做「全文每轮重复进上下文」「prompt 前缀时间戳导致缓存失效」（依赖每轮模型输入，当前不落表）与跨 Run 聚类（LLM/语义检索留后续）。
- **扫描**：`RunAnomalyScheduler` 虚拟线程定时（`plugento.observability.anomaly-scan-interval`，默认 `PT5M`；单轮上限 `anomaly-scan-batch` 默认 200；窗口 = 上一轮水位 − 2 分钟到当前，超出上限留到下一轮，并执行 90 天/孤儿清理）；手动 `POST /api/v1/admin/observability/anomalies/scan?sinceMinutes=`（1~10080，默认 60，单次最多 2000 条）。每轮按工作区检查 `features.observability`，关闭跳过；多实例不加锁，靠 `(run_id, rule)` 唯一键幂等（遇到并发重复插入捕获后改为更新）。
- **接口与 UI**：新增 `GET /api/v1/admin/observability/anomalies` 与 `POST .../anomalies/scan`（审计 `observability.anomaly.scan`）；`RunTraceView` 增加 `anomalies`；`OverviewView` 增加 `byAgent`（单次 Prompt Token 均值 / 平均耗时 / 异常数与占比，异常为窗口内 HIGH/WARN 去重 Run 数）。管理端运行记录页：列表状态列旁异常徽标（当页 runIds 批量取）、「仅看异常」开关（切到 anomalies 分页）与「扫描异常」按钮；运行详情抽屉第 4 个 Tab「异常」展示严重度、规则中文名、摘要与证据 JSON；异常卡片「生成评测用例」（`features.eval` 开启且规则非 `COST_DRIFT` 时显示）打开预填表单（`FALSE_SUCCESS` → `REGEX 失败\|未能\|未成功\|无法\|拒绝\|权限不足\|错误\|抱歉`；`MISSING_ENTITY_ARG` → `REGEX <缺失编号>`），走现有 `POST /api/v1/admin/eval/datasets/{id}/cases`。监控大盘新增「按 Agent 分组」表。
- **测试**：`RunAnomalyRulesTest`（模块单测 7 项：三条规则命中/不命中、payload 容错、样本阈值）；`RunAnomalyIntegrationTest`（失败工具+成功话术 → 手动扫描命中、`runIds` 查询、重扫幂等保留 `detected_at`、trace 带 anomalies、overview 含 byAgent、模块关闭 404）。
- **限制**：规则是启发式，存在误报（话术词典不完备、编号未必需要进参数、长会话 Token 天然增长）；v1 只展示不告警；`TOOL_RESULT.output` 超过 4000 截断；会话 rewind/删除后事件缺失的 Run 扫描不到，残留异常行由孤儿清理删除；证据仅截断片段、仅 ADMIN 可见，不进审计日志（只审计手动扫描动作）。

### 13. Agent 身份与按次授权审计与 Trace（0.0.2-rc.2，ADR-0104）

- **审计动作**：管理端工作负载身份 `agent-identity.ensure` / `agent-identity.rotate` / `agent-identity.revoke`（经 `@AuditAction`，`AuditChanges` 只记 `kid/status/subject`，绝不含私钥）；按次授权策略 `agent-identity.policy.create/update/delete`（targetType=`agent-auth-policy`）；出站签名按需生成身份写 `agent-identity.auto-provision`（system）；按次授权提案 `agent-auth.proposal.created`（targetType=`agent-auth-proposal`，changes 含脱敏 `argumentsSummary`、`argumentsHash`、`delegationJson`、`runId`）、`agent-auth.approved/denied`（确认人 actorId、`argumentsHash`）、`agent-auth.expired/cancelled`、`agent-auth.token.issued`（仅 `tokenPrefix` 与 `expiresAt`）、`agent-auth.token.consumed`（仅 `tokenPrefix`）；工作台决策接口写 `agent-auth.decision`；Token Exchange 手动写 `oauth.token.exchange`（subject/actor/audience/scopes，**不含任何令牌明文**）。一次性授权令牌明文不进入审计、Trace、日志或接口响应。
- **Trace 事件**（`trace_events`，Run 维度）：按次授权分支在 `ToolGatewayImpl.invoke` 记录 `authorization.required`（WAITING，含 stepId/proposalId/toolName/argumentsHash/expiresAt/delegation）、`authorization.decided`（状态 APPROVED/DENIED/EXPIRED/CANCELLED）、`authorization.token.issued`（ISSUED/FAILED，仅 tokenPrefix）与 `authorization.token.consumed`（CONSUMED/REJECTED）；工具 span（`type=TOOL_CALL`）`attributes_json` 附加 `perCallAuthorization=true, proposalId, authorizationTokenPrefix, delegationHumanUserId, delegationSessionId, delegationAgentProfileId, delegationTool, delegationJson, approved, authorizationDecidedBy`，`needsConfirmation=true`。普通确认流程的 `confirmation.required/confirmation.decided` 事件与字段保持兼容；工作台 `confirmation.required` 载荷对按次授权附加 `authorizationRequired/proposalId/operationSummary/argumentsSummary/argumentsHash/expiresAt/delegationJson`（`argumentsJson` 为脱敏摘要）。
- **委托链视图**：`GET /api/v1/runs/{runId}/delegation`（Run 可见成员）与 `GET /api/v1/admin/agent-identities/delegations?runId=`（ADMIN）返回 `DelegationChainView`（人 → 会话 → Agent + 当前身份 kid/状态 + 该 Run 的按次授权工具提案列表）；管理端「Agent 身份 → 按次授权记录」展示同一链路的文本形式。

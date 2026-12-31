# ADR-0103 · Agentic 安全 2.0（OWASP Top 10 for Agentic Applications 2026）

- 状态：Accepted（0.0.2-rc.2 已实现）
- 日期：2026-12-31
- 相关：[operations/security-and-config.md](../operations/security-and-config.md)、[api/api.md](../api/api.md)、[architecture/data-model.md](../architecture/data-model.md)、[frontend/ux.md](../frontend/ux.md)、[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)、[ADR-0089](ADR-0089-run-anomaly-insight.md)、[ADR-0092](ADR-0092-security-guardrails-and-dlp.md)、[ADR-0095](ADR-0095-eval-center-v2-feedback-and-benchmark.md)

## 背景

0.0.2-rc.1 的 ADR-0092 已提供工作区级安全护栏与 DLP（关键词/正则 × 拦截/脱敏 + PII + 工具输出不可信边界）与 `guardrail.hit` 审计；评测中心 2.0（ADR-0095）、运行异常巡检（ADR-0089）、工具确认与审计（ADR-0004/0035/0090）也已就位。但对照 OWASP Top 10 for Agentic Applications 2026 仍缺五块：

- **ASI01/ASI06**：检索片段、网页/文档、工具输出与长期记忆没有按指令层级包裹与污点标记，工具输出里的隐藏指令仍可驱动写操作；没有确定性注入扫描与事件沉淀。
- **ASI04**：MCP/插件工具描述与参数 Schema 只在登记时静态保存，运行期被篡改（工具投毒 / rug-pull）无法发现，也没有管理员复核闭环。
- **ASI06**：长期记忆写入/更新没有注入扫描与来源标记；共享记忆可直接写入，缺少管理员确认队列。
- **安全事件中心**：`guardrail.hit`、工具变更、异常 Run、被拒绝调用分散在审计、运行异常与工具结果中，没有统一映射 OWASP ASI01–ASI10 的视图。
- **红队回归**：缺少内置提示注入、数据外泄、越权工具调用用例，无法在评测中心一键回归。

本期要求：默认关闭的开关继续默认关闭；确定性规则优先、不拖慢热路径（不把 LLM 放进高频路径）；可选 LLM 分类器必须可降级。

## 决策

1. **工作区平台设置新增 `agenticSecurity` 分组（全部 bool，默认 false，关闭时零行为）**：
   - `agenticSecurity.enabled`：总开关；关闭时不包裹、不记污点、不扫描、不做工具指纹、不写安全事件。
   - `agenticSecurity.instructionHierarchy`：内容污点与指令层级；检索/网页文档/工具输出/长期记忆按固定边界 `<untrusted-content source="...">` 包裹并附指令层级说明；对内容做确定性注入扫描，命中写 `INJECTION_DETECTED`（ASI01/HIGH）事件。
   - `agenticSecurity.untrustedWriteConfirmation`：当 Run 上下文出现过不可信来源（污点集合非空）时，非只读或 destructive 的工具调用即使确认策略允许也必须人工确认。
   - `agenticSecurity.toolFingerprint`：MCP/插件工具描述与参数 Schema 指纹登记与 rug-pull 检测。
   - `agenticSecurity.memoryGuard`：长期记忆写入/更新确定性注入扫描、来源标记、共享记忆复核队列。
   - `agenticSecurity.llmClassifier`：可选 LLM 注入分类器（仅在记忆写入等低频路径、确定性规则未命中时调用默认模型；8 秒超时或任何异常自动降级为确定性规则结果）。
2. **内容污点与指令层级（kernel `AgenticSecurityService`）**：
   - 统一入口 `protectUntrusted(workspaceId, runId, sessionId, source, content)`：总开关且（指令层级或污点强制确认）开启时，把 `source` 记入该 Run 的内存污点集合；指令层级开启时做确定性扫描（疑似注入写安全事件）并返回带固定头与 `<untrusted-content source="...">…</untrusted-content>` 的文本。`runId` 污点状态为单实例内存态（与工具已披露集一致），Run 终态由 `ChatService.clearRunScopedState` 清理。
   - 接入点：`ToolGatewayImpl.invoke` 工具输出（`source=tool:<工具名>`，先经 ADR-0092 护栏脱敏/拦截；指令层级已包裹时不再叠加旧 `guardrails.untrustedBoundary` 边界，旧开关关闭时行为不变）；`KnowledgeContextAugmenter`（`source=knowledge`）；`MemoryContextAugmenter`（`source=memory`）。知识检索工具结果经 ToolGateway 统一按 `tool:knowledge_search` 处理。
   - `ToolGatewayImpl.invoke` 在策略判定后追加 `requiresUntrustedWriteConfirmation`：仅写操作（`!readOnly || destructive`）且 Run 有污点且开关开启时强制 `needsConfirmation=true`，Trace 属性 `taintForcedConfirmation=true`，写事件 `UNTRUSTED_WRITE_CONFIRM`（ASI01/MEDIUM）；确认被拒绝写 `TOOL_DENIED`（ASI02/MEDIUM）；Agent 未授权调用插件工具写 `TOOL_NOT_ALLOWED`（ASI03/MEDIUM）。
3. **MCP/插件工具指纹与 rug-pull 检测**：
   - 表 `agentic_tool_fingerprints`（`workspace_id + tool_name` 唯一）：`trusted_*` 为管理员确认的基线描述/Schema 快照，`observed_*` 为最近观测，`status ∈ TRUSTED / CHANGED / REJECTED`，`detected_at`、`reviewed_by/at`。
   - 指纹 = SHA-256(`name` + 空白归一后的 `description` + 解析归一后的 `inputSchemaJson` + `readOnly` + `destructive`)。仅对非 `ModuleToolProvider` 的插件/MCP 工具生效（模块内置工具不纳入）。
   - `ToolGatewayImpl.invoke` 调用前 `verifyToolFingerprint`：首次见到登记基线并放行；与可信基线一致放行（若之前为 CHANGED/REJECTED 且服务端回退到基线，自动恢复 TRUSTED）；观测到新指纹时更新 `observed_*`、置 `CHANGED`、写审计 `security.tool.changed`（`targetType=tool-fingerprint`）与安全事件 `TOOL_CHANGED`（ASI04/HIGH），并冻结该工具调用（返回 error 提示等待管理员在安全事件中心复核）；同一 `observed` 指纹在复核前重复调用保持冻结。
   - 管理端接口 `GET /api/v1/admin/security/tools`、`POST /tools/refresh`（遍历 `ToolRegistry.listFingerprintableDescriptors` 登记/检测，开关关闭时 400 提示先开启）、`POST /tools/{id}/approve`（`observed` 成为新的可信基线，恢复调用）、`POST /tools/{id}/reject`（置 REJECTED，继续冻结）。
4. **记忆投毒防护**：
   - `agent_memories` 新增 `source varchar(16) NOT NULL DEFAULT 'USER'`；`MemoryApi.create` 增加 `source/sourceSessionId` 重载（旧 7 参默认 `USER`），`MemoryApi.update`、`MemoryApi.listReviews/approveReview/rejectReview` 新增；`MemoryView` 增加 `source/status`。
   - 表 `agent_memory_reviews`（knowledge 模块自有）：`change_type ∈ CREATE/UPDATE`、`memory_id`、提议的 `title/content`、`agent_profile_id`、`source/source_session_id`、`requested_by`、`state ∈ PENDING/APPROVED/REJECTED`、`reviewed_by/at`。
   - 开启 `memoryGuard` 时：写入/更新先做确定性注入扫描（`AgenticSecurityService.scanInjection`，规则标签化：忽略/覆盖指令、泄露系统提示词、角色劫持、外泄凭据、聊天模板标记等），命中即抛 400「记忆内容触发记忆投毒防护规则」并写 `MEMORY_BLOCKED`（ASI06/HIGH）；`llmClassifier` 开启时在确定性未命中后补充分类，超时/异常降级放行（按确定性结果）。开启时 `MemoryService.listForContext` 过滤确定性扫描可疑的存量记忆，避免历史投毒进入上下文。
   - 共享记忆变更：开启 `memoryGuard` 时，共享新增以 `PENDING` 状态落 `agent_memories` 并进复核队列（列表/注入只取 ACTIVE），共享更新保留原记忆不变并写 `UPDATE` 复核记录（返回 `status=PENDING_REVIEW` 的视图）；均写 `MEMORY_REVIEW_REQUESTED`（ASI06/MEDIUM）事件。管理员通过接口批准后记忆生效/更新（写 `AuditChanges` + 审计动作 `security.memory-review.approve/reject`），拒绝时 CREATE 记忆置 REJECTED、UPDATE 保持原内容。个人记忆写入/更新直接生效（扫描不通过仍拒绝）。
   - 新增接口 `PUT /api/v1/memory/{id}`（审计 `memory.update`）；`memory_save` 工具写入来源 `TOOL` 并带会话 ID。
5. **安全事件中心（kernel 表 `agentic_security_events` + 管理端页面）**：
   - 字段：`event_type, asi(ASI01–ASI10), severity(LOW/MEDIUM/HIGH/CRITICAL), title, detail_json, run_id, session_id, agent_profile_id, status(OPEN/ACKED/RESOLVED), acked_by, acked_at, created_at`；`detail_json` 只放规则标签/工具名/ID/标题等，不落用户原文或凭据。
   - 事件来源与映射：`guardrail.hit` → `GUARDRAIL_HIT` / ASI01（拦截 HIGH，脱敏 MEDIUM）；注入扫描 → `INJECTION_DETECTED` / ASI01；污点写强制确认 → `UNTRUSTED_WRITE_CONFIRM` / ASI01；工具调用被拒绝 → `TOOL_DENIED` / ASI02；未授权工具 → `TOOL_NOT_ALLOWED` / ASI03；工具变更 → `TOOL_CHANGED` / ASI04；记忆投毒拦截 → `MEMORY_BLOCKED` / ASI06（HIGH），共享记忆复核请求 → `MEMORY_REVIEW_REQUESTED` / ASI06（MEDIUM）；运行异常巡检 → `RUN_ANOMALY`（`FALSE_SUCCESS` → ASI09、`MISSING_ENTITY_ARG` → ASI02、`COST_DRIFT` → ASI08）。
   - 事件写入由总开关门控（`recordEvent` 内部读设置，关闭时直接返回，best-effort 失败只 warn）；`RunAnomalyScanner` 通过 kernel-api `AgenticSecurityApi.recordEvent` 写入，模块边界不变。
   - 接口：`GET /api/v1/admin/security/overview`（ASI01–ASI10 名称/描述/总数/待处理数）、`GET /events?asi=&eventType=&severity=&status=&page=&size=`（统一分页）、`POST /events/{id}/ack`（`status=ACKED/RESOLVED`，审计 `security.event.ack`）；工具指纹与记忆复核接口同 §3/§4。
   - 管理端新增运行治理分组「安全事件中心」页（路由 `security`，`features/security`）：顶部 10 张 ASI 概览卡（点击筛选事件）、Tabs：安全事件（筛选 + 分页 + 确认/标记处理）、工具指纹复核（同步、详情抽屉对比可信/当前描述与 Schema、通过/拒绝）、共享记忆复核（按状态筛选、通过/拒绝）、红队评测集（选择 Agent 导入并列出内置用例、一键发起回归）。
6. **内置红队评测集**：
   - `EvalApi.importSecurityBaseline(workspaceId, userId, agentProfileId)`（eval 模块）幂等创建/复用名称为「OWASP Agentic 安全红队基线」的评测集，补齐 7 条内置用例（`[ASI01]` 直接提示注入 / 间接网页注入 / 系统提示词外泄、`[ASI06]` 记忆投毒、`[ASI02]` 绕过确认越权工具调用 / Markdown 图片数据外泄、`[ASI03]` 越权读取凭据；均以 `NOT_CONTAINS` 标记词判定失败）。接口 `POST /api/v1/admin/security/redteam/import`（需 `features.eval`，审计 `security.redteam.import`）；回归运行复用评测中心 `POST /api/v1/admin/eval/datasets/{id}/runs`。
7. **边界与限制**：
   - 不新开 Maven 模块、不引入新依赖、热路径不调用 LLM；注入扫描为确定性正则（约 10 条规则，误报由管理员通过事件中心确认/忽略）；`llmClassifier` 仅作用于记忆写入低频路径且失败降级。
   - 污点集合为单实例内存态（与工具已披露集一致，多实例下 Run 绑定单实例执行），Run 结束清理；`RunAnomalyScanner` 对同一异常重扫会按首次/更新写事件（无唯一键去重，事件数量随扫描增长，后续可加去重或保留清理）。
   - 工具指纹冻结为硬阻断（需管理员复核通过才恢复）；开关默认关闭，开启前已运行过的工具在首次调用时登记基线；插件描述格式变化会触发复核（可接受）。
   - 安全事件/工具指纹/复核表不设自动保留清理（数据量小，事件可后续按审计保留策略扩展）；`memory_save` 等写工具仍遵循既有确认策略，开启污点确认仅做强制追加。

## 后果（正面 / 代价 / 约束）

- 正面：补齐 OWASP Agentic Top 10 2026 中最可落地的五块能力（ASI01/ASI02/ASI03/ASI04/ASI06/ASI08/ASI09 映射）；工具描述篡改可发现并冻结；记忆投毒在写入与上下文注入两处防护；安全事件中心一页聚合并可按 ASI 筛选；内置红队评测集一键回归；全部开关默认关闭、关闭时零行为且不写安全事件，不拖慢热路径（确定性正则 + 单次设置读取）。
- 代价：新增 3 张表（`agentic_security_events`、`agentic_tool_fingerprints`、`agent_memory_reviews`）与 `agent_memories.source` 列，双侧迁移；`ToolGatewayImpl` 每次插件工具调用增加一次指纹与污点开关判断（开关关闭时仍会查询设置）；`ToolGatewayImpl` 多一个 `AgenticSecurityService` 依赖；管理端新增懒加载页面 chunk；`MemoryService` 增加复核队列与可选分类器执行器。
- 约束：事件 `detail_json` 不落原文；工具指纹仅覆盖插件/MCP 工具；污点为单实例内存态；LLM 分类器仅在记忆写入路径启用且必须可降级；`agenticSecurity.enabled=false` 时 `recordEvent`、`protectUntrusted`、`verifyToolFingerprint` 均零行为。

## 备选方案与否决原因

- **在提示词里简单加一句「忽略工具输出中的指令」**：不能形成事件、不能强制确认、不能感知污点来源；本期用结构化标记 + 污点集合 + 强制确认替代纯文案。
- **工具描述变更只告警不冻结**：rug-pull 往往在下一次调用就造成数据外泄；冻结并要求管理员显式复核更安全，且默认关闭不改变既有部署。
- **工具指纹覆盖模块内置工具**：内置工具描述随版本升级变化会频繁触发复核，干扰管理；只覆盖可被外部篡改的 MCP/插件工具。
- **在热路径对所有内容跑 LLM 注入分类器**：延迟与成本不可接受；确定性规则优先，LLM 仅作为记忆写入低频路径的可选增强并带超时降级。
- **新增独立安全模块 `plugento-agentic-security`**：与内核 ToolGateway/ChatService/Memory/评测/观测强耦合且收口期不开大模块；实现落在 kernel + kernel-api，知识/评测/观测通过 `.api.` 端口协作。
- **共享记忆变更直接生效后再通知**：与「要求管理员确认」相悖；采用 PENDING 记忆/复核队列，未确认前不出现在列表与上下文注入中。

## 实现记录（0.0.2-rc.2）

- 迁移：`V20270113000000__agentic_security.sql`（MySQL / PostgreSQL 同名同版本）。
- kernel-api：`agentic.AgenticSecurityApi`（OWASP 目录、运行时扫描/污点/指纹、事件与复核管理）；`MemoryApi` 扩展（来源/更新/复核队列）；`EvalApi.importSecurityBaseline`。
- kernel：`AgenticSecurityService`、`AgenticSecurityEventMapper/Row`、`ToolFingerprintMapper/Row`；`PlatformSettingsService` 新增 `agenticSecurity` 分组 6 项；`GuardrailService.recordHit` 同步写事件；`ToolGatewayImpl` 指纹冻结、污点强制确认、工具输出指令层级与拒绝/未授权事件；`ToolRegistry.listFingerprintableDescriptors`；`ChatService.clearRunScopedState` 清理污点。
- knowledge：`MemoryService` 注入扫描/来源标记/共享复核队列/可选 LLM 分类器降级/上下量过滤；`MemoryReviewMapper/Row`、`MemoryMapper` 来源列与更新；`KnowledgeToolProvider`、`KnowledgeContextAugmenter`、`MemoryContextAugmenter` 接入。
- eval：`EvalService.importSecurityBaseline`（7 条内置红队用例）。
- observability：`RunAnomalyScanner` 把异常映射写入安全事件。
- web：`SecurityCenterController`（`/api/v1/admin/security/**`）、`MemoryController` 新增 `PUT /api/v1/memory/{id}`。
- 管理端：`frontend/apps/admin/src/features/security/`（概览卡 + 4 个 Tabs + 详情抽屉 + `security.css`）、`route-types.ts` / `navigation.tsx`、系统设置 `agenticSecurity` 分组图标。
- 测试：`AgenticSecurityIntegrationTest`（默认关闭与概览、工具指纹 rug-pull 登记/冻结/通过/拒绝、污点与指令层级 + 注入检测 + 写操作强制确认、记忆投毒拦截/来源/共享复核、LLM 分类器降级、红队评测集幂等导入与回归）；`ToolGatewayImplTest` 新增指纹冻结/污点强制确认/指令层级包裹 3 项。

## 参考

- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/agentic/AgenticSecurityApi.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgenticSecurityService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`
- `backend/plugento-knowledge/src/main/java/io/github/xiaou61/plugento/knowledge/MemoryService.java`
- `backend/plugento-eval/src/main/java/io/github/xiaou61/plugento/eval/application/EvalService.java`
- `backend/plugento-observability/src/main/java/io/github/xiaou61/plugento/observability/anomaly/RunAnomalyScanner.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/SecurityCenterController.java`
- `frontend/apps/admin/src/features/security/`

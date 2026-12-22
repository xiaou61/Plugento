# ADR-0026 · 统一上下文预算与模块内置工具

- 状态：Accepted
- 日期：2026-12-22
- 相关：[architecture/overview.md](../architecture/overview.md)、[api/api.md](../api/api.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)

## 背景

知识与记忆接入后，系统提示词、知识/记忆注入、会话历史、工具结果会共同占用模型上下文窗口；仅按 `context_window` 裁剪一次初始历史（原 #85 方案）无法覆盖每步工具结果回填后的增长，也没有给知识/记忆注入设预算。同时 `knowledge_search`/`memory_save` 需要由可选模块贡献工具，而不把模块类型写进内核分支。

## 决策

1. **统一预算口径**：`ContextBudget` 以 `llm_profiles.context_window`（Agent 绑定 Profile 优先，否则默认 Profile，缺省 128000）为基准，输入预算取 80%，留 20% 给输出与工具；token 估算采用保守口径（CJK 1 字≈1 token，ASCII 4 字符≈1 token，`TokenEstimates`）。
2. **分层裁剪**：
   - `ContextAugmenter.ContextRequest` 携带 `contextWindow`，知识块上限 `min(3000, 25% window)`，长期记忆/纪要上限 `min(1000, 10% window)`，超出截断并按预算停止追加条目；
   - `ChatService` 拼完系统提示词/工具 schema 后调用 `ContextBudget.fitHistory`：system 与最新用户消息优先保留，最新消息超预算时截断，旧历史从最旧开始丢弃；结果写入 Trace 事件 `context.budget` 与 `llm_request_json.contextBudget`；
   - `HarnessRequest` 携带 `contextWindow`，`DefaultHarnessEngine` 每步模型调用前对完整消息列表（含工具结果）重新裁剪，保留 system、最新消息及其 assistant 工具调用对，并限制单个工具结果长度；外部运行底座不套用 Plugento 的 LLM 上下文窗口。
3. **模块工具提供者**：`kernel-api` 新增 `ModuleToolProvider`（`extensionId/trustLevel/available(workspaceId)/requiresPluginGrant()`），装配层统一注册进 `ToolRegistry`；`ToolRegistry` 按工作区可用性与 Agent pluginKeys 过滤，`ToolGatewayImpl` 同步校验。
4. **知识库模块工具**：`KnowledgeToolProvider` 提供 `knowledge_search`（只读，按 Agent 知识库绑定检索并落引用）与 `memory_save`（写个人记忆，走确认卡，写 `memory.create` 审计）；`available(workspaceId)` 跟随 `features.knowledge`，`requiresPluginGrant=false`（由知识库开关与 Agent 绑定控制），不写内核 if 分支。

## 后果

- 正面：所有上下文来源共享同一预算口径，历史与工具结果多轮增长可控；知识/记忆注入有独立上限并可观测；模块工具按工作区开关动态显隐。
- 代价：token 为字符级估算而非模型 tokenizer（保守估计）；每次 Run/工具步多一次列表计算；现有同步索引仍可能受大文档影响（后续可演进为队列）。
- 约束：新的上下文增强器必须尊重 `contextWindow` 预算；模块工具必须实现 `available`/授权声明；预算裁剪需保留最新用户消息与工具调用对，避免破坏模型协议。

## 备选方案与否决原因

- **只为历史做一次裁剪（#85 原方案）**：无法限制知识/记忆块，也无法覆盖工具结果回填后的增长，否决。
- **把知识工具硬编码进 ChatService/ToolGateway**：内核依赖可选模块能力，违反微内核边界，否决。
- **精确 tokenizer**：需要引入模型相关依赖与网络下载，首版采用保守估算，后续可替换。

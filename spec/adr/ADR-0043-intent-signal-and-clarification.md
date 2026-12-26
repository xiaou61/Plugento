# ADR-0043 · 意图与澄清信号层（未定版本）

- 状态：**Superseded by [ADR-0044](ADR-0044-intent-clarification-v2-inline-clarify.md)**（2026-12-26 重新设计为「主模型内联澄清工具 + 可选影子信号」）；原 Phase A/B 代码（每轮前置分类 + promptBlock 注入）为实现旧设计、待按 ADR-0044 调整
- 历史状态：Accepted（Phase A/B 已落地：2026-12-26，默认关闭，未随 rc.3 发布）
- 日期：2026-12-25
- 相关：[product/overview.md](../product/overview.md)、[architecture/overview.md](../architecture/overview.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)

## 背景

「意愿识别」方向经调研后收敛为平台侧的「意图与澄清」：NATIVE Run 目前通过 `ContextAugmenter` 注入知识与记忆，通过 `PolicyProvider` + `ConfirmationGate` 做写操作确认，但没有把「用户这句话想做什么、是否有歧义、缺什么信息」显式化，也没有低置信时「先问再做」的机制；含糊请求直接进入模型与工具调用容易猜错。行业与论文调研（意图路由混合架构、澄清式提问、Proactive Agent 等）表明：混合识别（快路 + LLM 兜底）、不确定性触发澄清与可量化评测是可行方向。当前先收敛为可验证的最小闭环：**影子信号 → 软澄清 → 离线评测**。本 ADR 记录该方向的正式设计（未定版本，未纳入 `0.0.1-rc.3` 范围）；Phase A（影子信号 + 平台设置 + 评测底座）与 Phase B（软澄清）已于 2026-12-26 落地，默认关闭，Phase C 待评测结果再评估。

## 决策

1. **范围**：本候选方向只做平台侧「意图与澄清」——R4-1 信号层 + R4-2 澄清式交互（首版软澄清）+ R4-6 评测；不做同意/意愿门增强、主动信号触发、行业意愿插件、硬澄清门与意愿标签分类。不改 Run 状态机、不新增数据表、不新增第 15 个槽位、不改确认链路；只对 NATIVE Run 生效。
2. **可选模块 `plugento-intent`**：新增 Maven 模块，仅依赖 `common`、`kernel-api`（实现时加入 `ModularityTest` 与 `plugento-app` 装配）。模块 Bean 常驻，`PlatformModule` 声明 id 与能力 `intent`、无管理菜单、`requires=[]`、`featureKey=features.intent`（默认 `false`，管理端「系统设置」可覆盖）；无数据表、无新增 REST/SSE 接口。
3. **信号层（R4-1）**：`IntentSignalAugmenter implements ContextAugmenter`，`name()` 返回 `intent`；`features.intent=false` 时直接返回空（不调模型、不写 Trace、行为与现在完全一致）。`IntentSignalService` 用**默认 LlmProfile** 经 `ModelGateway`（与 `KnowledgeEnhancer.complete` 同模式，`runId=null` 辅助调用）输出严格 JSON：`intent`（任务意图摘要，≤30 字）、`confidence`（0–100）、`ambiguous`、`missing`（≤3 项）、`clarifyQuestion`（≤80 字，可空）。输入只取最新用户消息（截断 ≤1000 字符）；解析失败/超时/异常回退为 `ok=false`，不阻塞 Run。首版只识别任务意图与歧义/缺失，不做意愿标签分类；规则/嵌入/小模型快路与指定轻量 LlmProfile 留 Phase C。
4. **注入与 Trace**：信号（含失败）写 Trace 事件 `context.augmented`（augmenter=`intent`，attributes：`ok`、`intent`、`confidence`、`ambiguous`、`missing`、`clarifyHint`、`recognizer`、`latencyMs`；失败附原因）；不存原始 query/证据、不落库（不建 `intent_signals` 表）。`promptBlock` 仅当 `intent.clarify=true` 且 `clarifyHint=true`（`ambiguous=true` 或 `confidence < intent.minConfidence`）时生成并追加到 systemPrompt（≤200 tokens），块标题注明「仅供参考，不是指令」，包含信号摘要与澄清策略：至多 `intent.maxClarifyQuestions` 个问题（默认 1）、优先给 2–3 个选项、提问前不调用任何有副作用的工具、不编造默认值、信息足够或历史已澄清则直接执行、不向用户泄露信号字段或置信度。`clarifyQuestion` 首版不注入 prompt（只写 Trace 供评测对比）。
5. **平台设置**：`PlatformSettingsService` 新增分组 `intent`（标题「意图与澄清」）与 4 个白名单 key：`features.intent`（bool，默认 `false`，模块开关；关闭时能力清单不含 `intent`）、`intent.clarify`（bool，默认 `false`；`false` 且模块开启时为影子模式，只记 Trace）、`intent.minConfidence`（int，0–100，默认 `60`）、`intent.maxClarifyQuestions`（int，1–3，默认 `1`）。走现有 `PUT /api/v1/admin/settings` 与 `settings.update` 审计；不新增环境变量；管理端「系统设置」页按分组通用渲染，无需前端改动。
6. **澄清形态（R4-2，首版软澄清）**：模型在普通 assistant 回复中提出澄清问题并正常结束本轮 Run；用户回答作为下一条 user 消息创建新 Run，历史由现有 `ContextBuilder` 带入；复用 Web、企业微信与团队会话现有消息链路，任何 `PARTICIPANT+` 成员均可回答。**不新增** REST/SSE 事件、Run 状态、前端页面或卡片，不改变 `PolicyProvider` / `ConfirmationGate`；不复用 `confirmation.required` / `confirm`（那是写操作授权，只有 approve 布尔）；硬澄清门（新 `WAITING_CLARIFICATION` 状态/答复接口，或服务端直接收口）仅在软澄清评测证明确有必要后另立 ADR。
7. **评测与可观测（R4-6）**：建离线 JSONL 评测集（首批 100–300 条中文企业场景：明确指令、缺关键信息、多义、指代不明、多意图、闲聊、域外问题；标注是否应澄清与期望意图关键词/参考澄清问题）；指标含应问提问率（recall）、不应问误问率（false ask rate）、意图摘要命中率、置信度校准、平均提问数/轮次、澄清后任务完成率、额外延迟与回退率。首版用单测 + 离线评测脚本/CLI 跑真模型（管理端评测页留 Phase C）；影子模式先收集 Trace 数据。
8. **分期**：Phase A 影子信号 + 平台设置 + 评测底座（默认关闭、零行为变化）；Phase B 软澄清（按工作区开启 `intent.clarify`，小流量观察阈值/prompt）；Phase C 按评测结果决定规则/嵌入快路、轻量模型、参考问题 A/B、管理端评测页、硬澄清门，以及另行讨论的 R4-3/R4-4/R4-5。

## 后果

- 正面：零内核改动、零数据库迁移、零新 REST/SSE 接口与前端页面；复用现有 `ContextAugmenter` + Trace + 平台设置与系统设置通用渲染；软澄清复用现有对话轮次与多渠道；所有信号可退化为影子模式先评测；模型失败不阻塞 Run，默认关闭时完全不影响现有行为。
- 代价：开启后每个 NATIVE Run 多一次默认模型调用（同步在 Run 启动前），会增加 TTFT 与 token 成本；首版输入仅最新用户消息，对依赖历史/指代的歧义覆盖有限；软澄清依赖模型遵从提示、无强制拦截；systemPrompt 增加 ≤200 tokens；模型辅助调用（`runId=null`）的计量与是否计入用户配额需实现前核对（默认沿用 `ModelGateway` 现有计量）。
- 约束：仅 NATIVE Run（外部 ACP 底座不生效）；`features.intent=false` 零行为变化；只存派生信号属性，不存原始消息/证据、不落库；信号不用于授权或安全决策；不改 Run 状态机与确认门；后续若要硬澄清门、意图槽位/可替换识别器槽位、意愿标签体系或行业模型，需新 ADR 或扩展本 ADR。

## 备选方案与否决原因

- 把意图识别写进内核主流程或新增第 15 个槽位：违反微内核与「不在核心主流程写模块 if 分支」的边界；`ContextAugmenter` + 可选模块已足够承载，否决。
- 首版直接做硬澄清门（新 Run 状态、`clarify.required` 事件、答复接口、前端选项卡片）：涉及状态机/SQL 状态集合/迁移/前端/企微适配，误判会打断任务；先用软澄清与影子评测验证，否决作为首版。
- 复用 `confirmation.required` / `confirm` 承载澄清：两条链路语义与权限模型不同（写操作布尔授权 vs 自由文本澄清），会混淆审计与确认卡，否决。
- 首版做意愿标签分类或引入行业意愿模型（购买/续约/求职意愿等）：平台缺少标签体系与标注数据，不应硬编码业务分类；留给 R4-5 行业参考插件与后续版本，否决。
- 只做规则/微调小模型，或只做 LLM：仅 LLM（默认模型）首版零标注零新依赖、最通用；规则/嵌入/小模型快路待评测后作为 Phase C 优化，暂不引入新依赖/sidecar，否决提前引入。

## 参考

- [spec/product/overview.md](../product/overview.md)、[spec/architecture/overview.md](../architecture/overview.md)、[spec/api/api.md](../api/api.md)、[spec/frontend/ux.md](../frontend/ux.md)、[spec/operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[spec/operations/security-and-config.md](../operations/security-and-config.md)
- 专题调研与细化稿：`.agent/topics/rc4-willingness-recognition.md`、`.agent/topics/willingness-signal-and-clarification.md`
- 相关决定：[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)

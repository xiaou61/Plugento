# ADR-0044 · 意图与澄清 v2：主模型内联澄清工具 + 分层轻量信号

- 状态：Accepted（v2-A 已落地 2026-12-26；v2-B/C 已落地 2026-12-27；目标版本 `0.0.1-rc.4`，默认关闭）
- 日期：2026-12-26
- 取代：[ADR-0043](ADR-0043-intent-signal-and-clarification.md) 的「前置分类器 + promptBlock 注入」设计（ADR-0043 的评测集、软澄清边界与零内核约束继续有效）
- 相关：[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)、调研笔记 `.agent/notes/2026-12-26-intent-clarification-industry-research.md`

## 背景

ADR-0043（v1）已落地 Phase A/B：`plugento-intent` 通过 `ContextAugmenter`（name=`intent`）在**每个 NATIVE Run 组装 system prompt 时同步多调一次默认模型**，输出自由文本 JSON（intent/confidence/ambiguous/missing/clarifyQuestion），再由 `clarifyHint` 决定是否追加 ≤200 tokens 的澄清 promptBlock；默认 `features.intent=false`，影子模式下只写 Trace。

对照业内主流做法，v1 有三个明显偏差（详见调研笔记）：

1. **澄清决策者错位**：主流让主模型在生成循环里自己决定是否澄清，并用显式通道表达——Claude Code / Agent SDK 的 `AskUserQuestion` 工具、LangGraph 的 `interrupt()`、OpenAI 的 structured outputs / function calling；v1 是前置小分类器先拍板，再写提示让主模型照着问，两个判断源容易脱节。
2. **同步额外调用**：v1 让每轮 Run 在 TTFT 前多一次默认模型调用（成本 × 额外一次、延迟增加）；业界独立分类/路由只在确有必要时用**便宜快路**（规则 → embedding / 小分类器 → LLM 兜底，Microsoft「分层推理」引 Fireworks 数据：路由到够用的最小模型可降本 60–80%），护栏类检查则并行跑（OpenAI Agents SDK guardrails）而不是阻塞。
3. **自由文本 JSON**：靠「取第一个 `{` 到最后一个 `}`」再修补字段；主流用 strict JSON schema / tool call 的参数契约来保证格式。

学术侧（ClarifyBench / SAGE-Agent、Ask Early Ask Late Ask Right）的共识是：该不该问、什么时候问要看「信息对工具参数的消歧价值」（EVPI），问早问晚都浪费；同时观察到 Agent 主动澄清的频率明显低于人类（漏问多于多问）。结论是需要**评测校准**，而不是「每轮强制分类」或「一律不问」。

## 决策

1. **主路径（v2-A）：把「要不要澄清」交给主模型，用内置工具表达**。
   - 新增平台内置只读工具 `ask_user_question`（NATIVE Run，仅在 `features.intent=true` 且 `intent.clarify=true` 时出现在工具目录；不参与写操作确认）。入参 JSON Schema 对齐 Claude Code `AskUserQuestion`：
     - `questions`：1..`intent.maxClarifyQuestions`（默认 1）条；每条 `{ header?（≤12 字短标题）, question, options?: [{label, description?}], multiSelect?: boolean }`；`options` 可省略（= 自由文本回答），给出时 2–4 项。
   - 同时向 system prompt 追加一小段澄清指引（≤100 tokens）：「只在歧义会影响结果或工具参数、且无法从上下文/工具查证时调用 `ask_user_question`；每轮最多调用一次；优先给 2–4 个可选项；得到回答前不调用有副作用的工具；能从历史或上下文确定的不问；不向用户暴露内部信号或置信度」。
   - 平台处理该工具调用：走现有工具调用链路与事件/Trace（`tool_call`），把问题渲染给用户（Web 为问题卡片 + 选项，其它渠道为文本 + 编号）；tool result 返回「问题已呈现给用户，请结束本轮等待回答」，Run 正常结束（**不新增 Run 状态、不新增 SSE 事件类型、不复用 `confirmation.required`/`confirm`**）；同一 Run 内第二次调用 `ask_user_question` 被平台拒绝（返回普通文本提示）。用户回答作为下一条 user 消息创建新 Run（Web 点选项 = 以选项文字填入/发送消息，也可自由文本），历史由现有 `ContextBuilder` 带入；任何 `PARTICIPANT+` 成员均可回答。
   - 工具可用的 NATIVE Run 才注入该指引与工具定义；`features.intent=false` 或 `intent.clarify=false` 时一切与现在完全一致。
2. **删除 v1 的前置分类注入路径**。`IntentSignalAugmenter` 不再在每条 Run 上调用默认模型，也不再生成/追加 `promptBlock`；`clarifyHint` 不再驱动任何注入。
3. **保留 LLM 信号作为可选影子评测通道**：新增 `intent.shadow`（bool，默认 `false`）。仅当 `features.intent=true` 且 `intent.shadow=true` 时，才做一次 v1 分类调用并只写 Trace `context.augmented`（augmenter=`intent`，attributes 含 `ok/intent/confidence/ambiguous/missing/clarifyQuestion/clarifyHint/recognizer/latencyMs`；标注 `shadow=true`）——**结果不注入 prompt、不影响任何行为**，只供离线评测/阈值校准对比。默认关闭时零额外模型调用。
4. **分层轻量信号（v2-C，后续可选）**：如评测显示需要提示主模型何时警觉，按「规则/特征快路（零成本）→ 可选 embedding 路由（复用平台 embedding 能力）→ 才考虑 LLM」的 cascade 产出**提示（hint）或 Trace**，只作为澄清指引的补充输入，不再直接决定问题内容。默认全部关闭；首版不引入新依赖或 sidecar。
5. **平台设置（`intent` 分组，管理端「系统设置」通用渲染）**：
   - `features.intent`（bool，默认 `false`）：可选模块开关。
   - `intent.clarify`（bool，默认 `false`）：是否提供 `ask_user_question` 工具与澄清指引（原语义「分类器注入开关」废止）。
   - `intent.maxClarifyQuestions`（int，1–3，默认 `1`）：单次调用最多问题数。
   - `intent.fastPath`（bool，默认 `false`，v2-C）：规则快路提示（零成本，需同时开启 `intent.clarify`）。
   - `intent.embeddingRoute`（bool，默认 `false`，v2-C）：规则未命中时用工作区默认 Embedding 服务比对「含糊/明确」原型语句质心给出提示（需同时开启 `intent.clarify`；未配置或失败静默跳过）。
   - `intent.shadow`（bool，默认 `false`）：LLM 影子信号（仅 Trace，供评测）。
   - `intent.minConfidence` **废弃**（v1 阈值随前置分类路径退场）；`intent.maxClarifyQuestions` 语义不变。仍走 `PUT /api/v1/admin/settings` 与 `settings.update` 审计，不新增环境变量、不新增数据表、不新增 REST/SSE 接口、不新增槽位。
6. **评测（R4-6，沿用并更新）**：保留 `scripts/intent-eval/dataset.zh-CN.jsonl`（120 条，七类）与 JSONL schema；评测脚本改为对**带 `ask_user_question` 工具的主模型**跑多轮/单轮：
   - 应问提问率 recall = `clarifyExpected=true` 中调用 `ask_user_question` 的比例；
   - 不应问误问率 falseAskRate = `clarifyExpected=false` 中调用比例；
   - 平均提问数/轮次、额外延迟（v2 期望为 0 次额外模型调用）、解析/参数校验失败率；
   - 澄清后任务完成率（Phase 2 可接用户模拟器；首版可用规则判定）。
   - `intent.shadow=true` 时继续产出 v1 信号的离线评测指标（关键词命中、置信度校准、阈值校准扫描 `calibration.suggestedThreshold`）作对照；管理端评测页留 Phase C。
7. **分期**：
   - v2-A：`ask_user_question` 工具 + 澄清指引 + 设置项 + Trace + 后端单测/集成测试（Web 以普通工具调用文本展示即可）。
   - v2-B（已落地 2026-12-27）：Web 澄清问题卡片（选项按钮、multiSelect、自由文本，经现有发消息接口创建新 Run）、企业微信文本 + 编号与编号回复映射；`scripts/intent-eval/eval.mjs --mode tool` 按新形态跑通。
   - v2-C（已落地 2026-12-27）：`intent.fastPath` 规则快路提示 + `intent.embeddingRoute` 复用工作区默认 Embedding 的歧义/明确原型比对提示（只作澄清指引补充输入，默认关闭）+ `--mode signal` 阈值校准扫描；LLM 前置分类未引入（若后续评测仍证明需要再按 cascade 考虑）。

## 后果

- 正面：默认零额外模型调用（TTFT/成本不增加）；「要不要问」与正式生成同一个判断源，口径一致；用工具 JSON Schema 替代自由文本 JSON 解析；每次澄清都是显式工具调用，天然可审计、可计数、可评测；对齐 Claude Code `AskUserQuestion` / LangGraph `interrupt` / OpenAI structured outputs 的主流形态；沿用软澄清边界（不新增 Run 状态机、不新增数据表与接口）。
- 代价：依赖主模型遵从指引——可能不问（漏问）或问太多（误问），要靠评测与指引文案校准；Web 问题卡片与各渠道渲染有前端/渠道工作量（v2-B）；工具调用的最终文本仍由模型生成，平台只保证参数契约。
- 约束：仅 NATIVE Run（外部 ACP 底座不生效）；`features.intent=false` 或 `intent.clarify=false` 时零行为变化；信号不用于授权或安全决策；不存原始消息/证据、不落库；`ask_user_question` 只是「问一句并结束本轮」，不是硬澄清门。

## 备选方案与否决原因

- **保留 v1 前置分类器作为默认**：每轮同步多一次默认模型调用、两套判断源脱节、自由文本 JSON 脆弱，且不符合主流，否决。
- **硬澄清门**（新 `WAITING_CLARIFICATION` 状态 / `clarify.required` 事件 / 答复接口 / 前端选项卡片）：涉及状态机、SQL 状态集合、迁移、渠道适配，误判会打断任务，仍否决；`ask_user_question` 工具 + 普通下一轮已足够。
- **复用 `confirmation.required` / `confirm`**：那是写操作授权（approve 布尔），与自由文本澄清语义/权限不同，否决。
- **只靠 prompt 让模型自然反问、不给工具**：可作为最简退化，但无法约束（问题数/选项）、无法统计与评测、前端也无法渲染选项，否决作为主路径（可作为 `intent.clarify=false` 时的自然行为）。
- **全量 embedding 路由/小模型分类作首版**：会引入新依赖与训练/标注成本，且澄清判断更适合主模型内联；路由能力留到 v2-C 按需引入，否决提前引入。

## 参考

- 调研笔记：[`.agent/notes/2026-12-26-intent-clarification-industry-research.md`](../../.agent/notes/2026-12-26-intent-clarification-industry-research.md)
- Claude Code Agent SDK — Handle approvals and user input（`AskUserQuestion`）：<https://code.claude.com/docs/en/agent-sdk/user-input>
- LangGraph — Interrupts：<https://docs.langchain.com/oss/javascript/langgraph/interrupts>
- OpenAI Agents SDK — Guardrails（并行执行）：<https://openai.github.io/openai-agents-js/guides/guardrails/>
- OpenAI Function Calling / Structured Outputs（strict JSON Schema）：<https://help.openai.com/en/articles/8555517-function-calling-in-the-openai-api>
- Microsoft — Tiered Inference Architecture for Agentic Workflows：<https://learn.microsoft.com/zh-cn/startups/build/ai/tiered-inference>
- SAGE-Agent / ClarifyBench（结构化不确定性 + EVPI）：<https://arxiv.org/abs/2511.08798>
- Ask Early, Ask Late, Ask Right（NeurIPS 2026）：<https://neurips.cc/virtual/2026/loc/sydney/poster/154769>
- 相关 ADR：[ADR-0043](ADR-0043-intent-signal-and-clarification.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)

# 意图与澄清：业内主流方案调研（2026-12-26）

> 目的：为重新设计 ADR-0043 的意图信号/澄清模块提供依据（联网检索，来源链接见各条）。
> 结论先行：主流做法不是「每轮先调一次大模型给这句话打分」，而是两条腿——
> ① **澄清由主模型在正式生成时自己决定并显式表达**（tool call / interrupt / structured output）；
> ② **需要独立分类/路由时用便宜快路**（规则 → embedding / 小分类器 → LLM 兜底），并用 strict structured outputs 约束格式。
> 额外模型调用要么省掉、要么并行跑（guardrail），不做同步前置阻塞。

## 1. 主模型内联澄清（in-band clarification）

- **Claude Code / Agent SDK：`AskUserQuestion` 工具**。官方文档写明 Claude 会在两种情况下请求用户输入：需要工具权限时，以及**有澄清问题**时（via `AskUserQuestion`）。问题结构：`questions[]`，每条含 `header`、`question`、`options[{label, description}]`、`multiSelect`；宿主用 `canUseTool` 回调把用户的选项编号/自由文本写回 `updated_input.answers`。来源：<https://code.claude.com/docs/en/agent-sdk/user-input>
- **LangGraph：`interrupt()`**。在图节点里调用 `interrupt` 暂停执行、用持久化层保存状态、等待外部输入后恢复——human-in-the-loop 的统一原语，澄清与审批共用。来源：<https://docs.langchain.com/oss/javascript/langgraph/interrupts>
- **OpenAI Agents SDK：guardrails**。输入护栏对初始输入运行，可**与智能体并行运行**（互不阻塞）或串行执行——即「先分类再说」的 classify-first 不是默认形态，护栏更多用于安全校验。来源：<https://openai.github.io/openai-agents-js/guides/guardrails/>
- **OpenAI Model Spec**（2025-12-18）：要求模型先用上下文补全信息缺口，必要时才请求澄清/更多细节（可立即或先给出候选方案后再问）。来源：<https://model-spec.openai.com/2025-12-18.html>（搜索摘要；直接抓取 404）

## 2. 便宜路由 / 分层分类（只在确有独立分类需求时）

- **embedding 语义路由**：`semantic-router`（aurelio-labs）用嵌入向量把输入匹配到预先定义的路由（route = 名称 + 若干示例语句）；综述类文章把它当作 prompt 路由的生产做法。来源：<https://www.zenodo.org/records/19411005/files/p005-tool-calling-router-en.pdf>、<https://pypi.org/project/query-classifier/0.2.0/>
- **vLLM Semantic Router**：以 mmBERT 类多语言嵌入 + 分类器系列做意图、越狱、PII 等路由面（2026-03 的 v0.2 发布说明）。来源：<https://vllm.com.cn/blog/2026-03-10-v0.2-vllm-sr-athena-release>
- **分层推理 / cascade**：微软《Tiered Inference Architecture for Agentic Workflows》——每个请求路由到能可靠处理它的最小模型；引用 Fireworks 的数据：相比全量走单一前沿模型，成本降低 60–80%、推理速度提升 10–40 倍；前提是流量足够多且能识别稳定类别，否则工程成本不划算。来源：<https://learn.microsoft.com/zh-cn/startups/build/ai/tiered-inference>
- **结构化输出**：OpenAI Structured Outputs / Function Calling 的 `strict: true` 会保证模型输出满足 JSON Schema（不满足则报错），不需要靠「提示它输出 JSON 再截第一个 `{` 到最后一个 `}`」。来源：<https://help.openai.com/en/articles/8555517-function-calling-in-the-openai-api>

## 3. 学术侧：该不该问、什么时候问、值不值得问

- **ClarifyBench + SAGE-Agent**（arXiv:2511.08798，2025-11 首版，2026-04 修订）：工具调用型 Agent 在指令含糊/不完整时容易错误调用工具；提出在**工具参数及其取值域**上定义「结构化不确定性」，用期望完美信息价值（EVPI）衡量每个候选澄清问题的消歧价值，并用 aspect-based 成本模型防止冗余发问；SAGE-Agent 在含糊任务上覆盖率 +7–39%。来源：<https://arxiv.org/abs/2511.08798>
- **Ask Early, Ask Late, Ask Right**（NeurIPS 2026 poster）：长程任务里不该只研究「要不要问」，还要研究「什么时候问」——同一个问题问早了是浪费、问晚了已经出错。来源：<https://neurips.cc/virtual/2026/loc/sydney/poster/154769>
- 一些观察性研究指出 LLM Agent 主动发起澄清的频率明显低于人类（有研究报告约三分之一），也就是说**漏问**比**多问**更常见——这既不支持「每轮强制分类」，也不支持「一律不问」，靠评测校准。
- 也有工作（SpeakRL 等）用 RLVR 让模型输出 `<clarify>` 特殊 token 来学「什么时候问」。来源：<https://aclanthology.org/2026.iwsds-1.pdf>

## 4. 对 Plugento v1 设计的对照结论

| 维度 | v1（ADR-0043 现实现） | 主流 | 结论 |
| --- | --- | --- | --- |
| 澄清决策者 | 前置分类器（默认模型）决定，注入提示让主模型问 | 主模型在 loop 里自己决定（AskUserQuestion / interrupt） | 改成主模型内联 |
| 额外模型调用 | 每个 NATIVE Run 同步多一次默认模型调用 | 无额外调用，或仅便宜快路 / 并行护栏 | 默认不做同步分类调用 |
| 输出格式 | 自由文本 JSON + 手工解析兜底 | strict JSON schema / tool call | 用工具参数 schema 表达 |
| 分层 | 无（全量触发） | 规则 → embedding/小模型 → LLM 兜底 | 需要信号时走快路 |
| 可观测/评测 | Trace `context.augmented` + JSONL 评测 | 一样强调评测与校准 | 保留，作为影子/eval |

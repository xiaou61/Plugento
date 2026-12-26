# 专题：后续候选方向 · 意愿识别（Willingness / Intent Recognition）

> 状态：方向构思 / 后续候选调研（2026-12-24；2026-12-25 设计落为 [ADR-0043](../../spec/adr/ADR-0043-intent-signal-and-clarification.md) 并同步 `spec/`，作为未定版本候选；当前开发版本保持 `0.0.1-rc.3`，代码未落地、未提交）；其余候选待拍板。
> 2026-12-24 方向选择：先深化「平台信号层 + 澄清式交互」（R4-1 + R4-2，含 R4-6 评测）；细化设计见 [willingness-signal-and-clarification.md](willingness-signal-and-clarification.md)，R4-3/R4-4/R4-5 暂不展开。
> 相关：[rc3-directions.md](rc3-directions.md)、[agent-runtime-sandbox.md](agent-runtime-sandbox.md)、[spec/product/overview.md](../../spec/product/overview.md)、[spec/architecture/overview.md](../../spec/architecture/overview.md)、[ADR-0034](../../spec/adr/ADR-0034-team-collaboration-sessions.md)、[ADR-0035](../../spec/adr/ADR-0035-progressive-tool-and-doc-disclosure.md)、[ADR-0036](../../spec/adr/ADR-0036-sandbox-backend-and-code-execution.md)

## 1. 一页结论

- **「意愿识别」不是单一 NLP 任务，而是四层能力的统称**：
  1. **语义意图识别**（intent detection / routing）：这句话要系统做什么，属于哪个技能/工具/业务流程；
  2. **意向/意愿判定**（willingness / intention / lead scoring）：用户对某件事愿不愿意、意愿多强；
  3. **澄清与主动预判**（clarification / proactive agents）：信息不足时该不该问、问什么、何时主动介入；
  4. **同意/授权门**（consent / confirmation）：Agent 执行前，谁同意、同意什么范围、多久有效、是否被诱导。
- **中文行业语境里**「意愿识别」更多指第 2 层——客户购买/续约意愿、求职者到岗意愿、学习意愿、流失预警等；**国际前沿（2025–2026）**主要集中在第 3、4 层——LLM Agent 的歧义澄清、不确定性路由、主动式 Agent、同意与防诱导。
- **对 Plugento 的建议**：不要把「意愿识别」做成塞进内核的超大分类器；拆为「平台信号层 + 澄清交互 + 同意门 + 行业参考插件 + 评测」候选，按后续版本窗口裁剪。建议首版主线为 **R4-1 意愿/意图信号层 + R4-2 澄清式交互**，用 **R4-5 一个行业参考插件**与 **R4-6 评测**把价值做实；**R4-3 同意门增强**与现有确认链路天然衔接，是否同批待拍板；**R4-4 主动触发**风险与合规最重，放后置。
- **技术路线共识**：混合架构——规则/嵌入路由/微调小模型走快速路径，LLM 做兜底与 OOS（域外）判断；单靠 LLM zero-shot 在窄域简单意图上不划算，单靠小模型做 OOS/新意图发现偏弱。
- **合规红线**：员工/候选人情绪或意愿打分、招聘筛选先看监管（欧盟 AI Act 把工作场所与教育场景的情绪识别列为禁止用途、招聘筛选列为高风险）；Plugento 默认只做工作区开关控制的派生信号，不存原始敏感文本画像，不用于人事决定。

## 2. 术语与范围（为什么说这个领域非常大）

| 层 | 关键词（中 / 英） | 回答的问题 | 典型场景 | 代表工作 |
| --- | --- | --- | --- | --- |
| L1 语义意图 | 意图识别 / 意图分类 / 路由；intent detection, intent classification, semantic routing | 这句话要系统做什么？属于哪个技能/工具/流程？ | 客服分流、技能选择、工具路由 | Rasa、SetFit、semantic-router、PaddleNLP、JointBERT、TEXTOIR、Intent Detection in the Age of LLMs |
| L2 意愿/意向 | 意愿识别 / 意向度 / 线索评分 / 流失预警；purchase intention, buying intent, lead scoring, churn propensity, willingness to pay | 用户愿不愿意？有多愿意？会续约/到岗/继续吗？ | 销售线索、续约提醒、招聘求职意愿、电商购买意向、流失预警 | SalesLLM / SaleIntent-BERT、购买意向与 WTP 系列论文 |
| L3 澄清/主动 | 澄清式提问 / 主动服务 / 不确定性路由；clarifying questions, ambiguity resolution, proactive agents | 信息够不够？该问还是该做？何时主动介入？ | Agent 执行前追问、主动提醒、计划修订 | ClarifyBench、Ask Less Ask Better、ProactiveAgent、Proactivity-Gym、IntentDelta |
| L4 同意/授权 | 意愿确认 / 确认门 / 同意审批；consent, confirmation, authorization, HITL | 谁同意？同意的范围/时效/凭证？是否被诱导？ | 写操作确认、多步授权、代理委托、防社工 | TAI3、Persuasion→Unauthorized Action、Stateful Guardrails、Plugento ConfirmationGate |

补充口径：

- **「意图」偏动作/任务，「意愿」偏倾向/承诺/授权**；产品里通常连在一起——先判意图，再判意愿与授权。
- **开放意图与 OOS**（open intent detection / discovery）横跨 L1：未知或新出现的意图怎么兜底，是「意愿识别」落地时最容易翻车的地方（见 §4.1）。
- **多模态意图**（语音、图像、表情、眼动等）是另一个很大的子领域，与客服/招聘质检相关；首版不建议纳入，先做文本 + 会话上下文。
- **「意愿」也用于 LLM 自身**（如 SPICE、willingness to re-engage），那是模型行为/体验指标，别和用户意愿识别混为一谈。
- 中文「意愿识别」没有单一标准学术关键词；搜索时应拆成「意图识别、意图澄清、购买意愿/意向预测、同意/授权、proactive agent、clarification」等分别检索。

### 2.1 为什么是现在

- **Agent 侧痛点显性化**：工具调用型 Agent 在指令含糊或信息缺失时容易「乱猜 + 错调工具」；2025–2026 年集中出现 ClarifyBench / CarryOnBench / Proactivity-Gym / IntentDelta 等基准与大批 clarification 论文。
- **企业侧有真实场景**：客服意图分流、销售线索与续约意愿、招聘求职意愿、流失预警；开源侧出现中英双语销售意愿数据与分类器（SalesLLM：10K 对话、SaleIntent-BERT、CustomerLM，EMNLP 2026）。
- **Plugento 能力到临界点**：已有确认卡/写操作人工确认、rc3 委托身份与团队会话、企业微信渠道确认、触发器、`ContextAugmenter`、Trace 体系；缺的是「动手前把用户到底想不想、清不清楚显式化」的一层。

## 3. 开源项目调研

> Star / license / 最近推送取自 GitHub API，**2026-12-24 快照**；未逐个运行或通读源码（见 §9）。

### 3.1 意图识别、路由与未知意图

| 项目 | Star | 许可 | 最近推送 | 做什么 / 可借鉴 | 注意 |
| --- | ---: | --- | --- | --- | --- |
| RasaHQ/rasa | 21,423 | Apache-2.0 | 2026-12-13 | NLU（意图+槽位）+ 对话管理；配置驱动的训练与 NLU 流水线，架构参考价值高 | Python 重栈，不适合直接嵌入 Java 内核；需作为独立服务 |
| PaddlePaddle/PaddleNLP | 13,014 | Apache-2.0 | 2026-05-23 | 中文 NLP 模型库；Taskflow / UIE 可做中文意图分类与槽位抽取 | Python；需评估模型许可/部署体积 |
| vllm-project/semantic-router | 6,887 | Apache-2.0 | 2026-12-24 | Go 的模型/算力决策层（模型路由器），不是意图分类器 | 若未来按「识别成本/档位」路由模型可参考 |
| aurelio-labs/semantic-router | 4,100 | MIT | 2026-12-23 | 向量路由 + 小决策模型；毫秒级、带可校准置信度（1.x 线） | Python；语义路由适合做 L1 快路，不负责复杂意愿判断 |
| huggingface/setfit | 2,889 | Apache-2.0 | 2026-11-17 | 基于 sentence-transformers 的 few-shot 文本分类；适合按工作区/租户少样本训练小模型 | 需标注样本；跨租户数据隔离要设计 |
| apache/opennlp | 1,611 | Apache-2.0 | 2026-12-24 | Java 传统 NLP 工具包（含 doccat 文档分类） | 可作为 Java 原生轻量基线，非 LLM 级效果 |
| monologg/JointBERT | 754 | Apache-2.0 | 2024-01-11 | 意图分类 + 槽位联合建模的经典实现（参考基线） | 多年未活跃，仅作 baseline |
| thuiar/TEXTOIR | 254 | MIT | 2026-11-20 | 文本开放意图识别平台：开放意图检测（OOS）+ 新意图发现；含 BANKING/OOS/CLINC150/StackOverflow 基准与多种算法（ACL 2021；EDB AAAI 2026） | 研究型 Python 工具包，工程化需封装 |
| clinc/oos-eval | 232 | 见仓库（NOASSERTION） | 2021-06-01 | CLINC150 意图分类 + OOS 评测数据集配套仓库，社区标准基准 | 数据集为主，非生产代码 |
| thuiar/MIntRec | 145 | MIT | 2025-05-02 | 多模态意图识别数据集（ACM MM 2022）；另有 MIntRec2.0、TCL-MAP（AAAI 2024） | 多模态方向留作远期，不在首版 |
| answerlink/IntelliQ | 682 | Apache-2.0 | 2025-07-17 | 中文 LLM 意图识别 + 参数抽取/词槽的多轮问答示例 | 项目级样例，非成熟框架 |
| taishan1994/pytorch_bert_intent_classification_and_slot_filling | 221 | 见仓库（无 license） | 2025-08-05 | 中文 BERT 意图识别 + 槽位填充分类代码 | 教程级代码，无许可需注意 |

平台参照：**Dify**（163,638 Star，2026-12-24）内置「问题分类器」工作流节点，说明意图路由已是 Agent 工作流平台的标配；Plugento 不必再造工作流编辑器，应把识别能力做成槽位/模块/上下文增强，与现有 Agent、技能和确认链路结合。

### 3.2 澄清、主动与偏好引导

| 项目 | Star | 许可 | 最近推送 | 可借鉴内容 |
| --- | ---: | --- | --- | --- |
| thunlp/ProactiveAgent | 706 | Apache-2.0 | 2026-05-12 | 主动式 Agent：任务预测 + 自动评估 + ProactiveBench（6,790 事件）；论文 ICLR 2025，模型/数据在 HuggingFace |
| Always-On-Intelligence/awesome-always-on-personal-intelligence | 346 | MIT | 2026-12-23 | Always-On Personal Intelligence 综述配套阅读列表（论文、基准、产品） |
| LowEntropyAI/awesome-proactive-ai | 80 | 见仓库 | 2026-12-10 | 主动式 AI 的论文/基准/产品清单 |
| ygan/ClarQ-LLM | 8 | MIT | 2024-09-11 | 面向任务型对话的「澄清与信息请求」基准（ClarQ-LLM） |
| LhyJason/elicitor | 2 | 见仓库 | 2026-12-13 | 按期望信息增益选择澄清问题的小型 LLM Agent 示例（对应 VoI 路线） |

**观察**：澄清/主动方向论文很多，但成熟开源实现明显少于论文——多数是 benchmark 或论文代码，没有企业级澄清框架；说明 Plugento 自研空间大，但也必须先自己定指标与评测集，否则容易做成「拍脑袋追问」。

### 3.3 护栏、同意与安全

| 项目 | Star | 许可 | 最近推送 | 定位与注意 |
| --- | ---: | --- | --- | --- |
| NVIDIA-NeMo/Guardrails | 7,759 | 见仓库（NOASSERTION） | 2026-12-22 | 可编程安全护栏（rails），适合输入/输出/动作校验；不做用户同意建模 |
| guardrails-ai/guardrails | 7,713 | Apache-2.0 | 2026-12-22 | 校验 LLM 输出/结构化结果；可用于校验识别出的意愿 JSON |
| meta-llama/PurpleLlama | 4,539 | 见仓库（NOASSERTION） | 2026-12-23 | Llama Guard 等安全分类工具集 |
| protectai/llm-guard | 3,232 | MIT | 2026-07-08（已归档） | 输入/输出安全扫描器；已归档，不建议新依赖 |

协议先例：MCP 的 **elicitation**（Server 向用户请求补充信息/确认）说明「Agent 向用户要信息/要确认」正在成为协议能力；Plugento 已有 `confirmation.required` 与确认卡，可扩展成结构化「意愿/确认」交互（细节待核实现行规范版本）。

### 3.4 行业意愿识别（销售 / 招聘 / 客服）

| 项目 / 素材 | Star | 许可 | 最近推送 | 可借鉴内容 |
| --- | ---: | --- | --- | --- |
| Bairong-Xdynamics/Benchmarking-LLM-Realistic-Selling-Skill | 20 | README 标 MIT（API 未识别） | 2026-09-07 | **SalesLLM**（EMNLP 2026 Main）：中英双语销售基准，30,074 配置 / 1,805 多轮场景；**CustomerLM**（SFT+DPO 用户模拟器）；**SaleIntent-BERT** 购买意愿分类器（ZH 93.51% / EN 92.94%）；10K 销售对话开源（HuggingFace `MultiSense/SaleIntent_bert` 等） |
| SR88888888/zhiwei-ecommerce-cs-agent（知微） | 20 | MIT | 2026-08-08 | 中文电商客服：规则优先 + LLM 兜底 + Function Calling/RAG + 100 条中文评测集与看板；可参考三层路由与评测形态（规模小，非独立验证） |
| Salesably/awesome-ai-agents-for-sales | 60 | 见仓库 | 2026-12-18 | B2B 销售 Agent 清单；多数是「线索发现 + 外联」流水线，不是可复用的意愿识别模型 |
| Ayuan1023/ecommerce-intent-survey | 3 | MIT | 2026-09-06 | 电商客服意图识别调研：对比规则/小模型/LLM/混合，引用数据称 ATIS 上 RoBERTa 95.9% 高于 Claude Haiku zero-shot 84.1%、CLINC150 两者持平、LLM OOS 召回 85.6% 远超 RoBERTa 58.1%——**社区调研，非同行评审，数字未独立复核**，只作选型线索 |

**结论**：真正可复用的公开「意愿」资产目前只有 SalesLLM 生态（中英双语、分类器 + 用户模拟器 + 数据）和零散中文样例；其他行业（续保、求职到岗）没有同等成熟的开源模型，需要自建或微调。

### 3.5 可考虑的数据集与基准

| 名称 | 规模 / 语言 | 用途 | 来源 |
| --- | --- | --- | --- |
| CLINC150 / OOS | 150 意图 + 显式 OOS，英文 | 意图分类 + OOS 标准基准 | `clinc/oos-eval` |
| BANKING77 / ATIS / SNIPS | 窄域意图基准，英文 | 小模型 vs LLM 对比 | TEXTOIR 汇总 |
| SMP / CCKS 中文意图数据 | 数千至万级，中文 | 中文意图分类评测 | 综述与公开评测集 |
| Bitext Customer Support | 26,872 条，27 意图，英文 | 电商客服意图训练 | 社区数据集 |
| JDDC | 约 57.8 万实例、289 意图，中文电商 | 中文电商客服多轮 | 京东（需申请） |
| ClarifyBench | 多轮动态工具调用消歧，英文 | 澄清/不确定性评测 | arXiv 2511.08798 |
| CarryOnBench | 398 条初始问题 → 5,970 段多轮对话 | 用户澄清意图后的有用性与安全恢复 | arXiv 2604.27093 |
| ProactiveBench | 6,790 个事件 | 主动任务预测 | `thunlp/ProactiveAgent` |
| SalesLLM 数据 | 10,000 条中英销售对话 + 1,805 场景 | 销售意愿与销售能力评测 | `MultiSense/SaleData` |
| MIntRec / MIntRec2.0 | 多模态意图（文本+音频+视频等） | 多模态意图识别（远期） | `thuiar/MIntRec` |

## 4. 论文调研（国内外前沿）

> 以 2024–2026 为主；arXiv ID 可在 <https://arxiv.org/abs/> 后直接访问。未读全文的按摘要与标题归纳（见 §9）。

### 4.1 意图识别与开放世界意图

- **综述与中文文献**：
  - Weld et al., *A survey of joint intent detection and slot-filling models in natural language understanding*（arXiv:2101.08091，2021）——意图分类/槽位填充联合模型经典综述。
  - 韦婷婷、葛晓月、宋世领、熊俊涛，《问句意图理解与识别技术研究进展》，《计算机应用与软件》2025, 42(9)（DOI: 10.3969/j.issn.1000-386x.2025.09.002）——中文综述，梳理规则模板 → 统计/机器学习 → 深度学习三代方法，总结中文数据集（SMP、CCKS、百度 BroadAI 等），指出**不规范问句、样本不均衡、多意图/短文本**是难点。
  - 刘娇、李艳玲、林民，《人机对话系统中意图识别方法综述》，《计算机工程与应用》2019, 55(12): 1-7, 43——较早的中文综述，被上述 2025 综述引用。
  - *Deep Learning Approaches for Multimodal Intent Recognition: A Survey*（arXiv:2507.22934，2025）；配套数据集 MIntRec（ACM MM 2022）、MIntRec2.0、TCL-MAP（AAAI 2024）。
- **LLM 与混合路由**：
  - Arora, Jain, Merugu, *Intent Detection in the Age of LLMs*（arXiv:2410.01627，EMNLP 2024 Industry）——对比 7 个 LLM 与 SetFit 少样本编码器，提出基于不确定性的**混合路由**：SetFit 处理高置信/低延迟请求，LLM 处理难例与 OOS；核心是质量-延迟-成本权衡。
  - *Efficient Out-of-Scope Detection in Dialogue Systems via Uncertainty-Driven LLM Routing*（arXiv:2507.01541，2025）——不确定性建模 + 微调 LLM 路由做 OOS。
  - *On-Device LLMs for Home Assistant: Dual Role in Intent Detection and Response Generation*（arXiv:2502.12923，2025）——端侧小模型做意图/槽位 + 回复生成，说明「识别器不一定都要走上云大模型」。
- **开放世界/新意图发现**：
  - *IntentGPT: Few-shot Intent Discovery with Large Language Models*（arXiv:2411.10670，2024）。
  - *LANID: LLM-assisted New Intent Discovery*（arXiv:2503.23740，2025）。
  - TEXTOIR（ACL 2021）+ 后续 EDB（AAAI 2026）、USNID（TKDE 2023）——开放意图检测与发现的开源工具链。
- **Agent 规划中的意图理解与产业落地**：
  - *RECAP: REwriting Conversations for Intent Understanding in Agentic Planning*（arXiv:2509.04472，2025）——把多轮/含糊对话改写为明确意图，供多 Agent 规划。
  - *RecGPT-Mobile: On-Device Large Language Models for User Intent Understanding in Taobao Feed Recommendation*（arXiv:2605.04726，2026）——淘宝信息流推荐场景的端侧意图理解（国内产业界）。

### 4.2 意愿 / 意向判定（购买、续约、支付意愿、谈判）

- **销售意愿（最贴近「意愿识别」公开资产）**：
  - *Sell More, Play Less: Benchmarking LLM Realistic Selling Skill*（arXiv:2604.07054，EMNLP 2026 Main；百融云创 Bairong-Xdynamics 开源）——SalesLLM 中英双语基准，30,074 配置 / 1,805 多轮场景；自动评估 = LLM 评审 + 微调 BERT 的**购买意愿分类器**（SaleIntent-BERT，ZH 93.51% / EN 92.94%）；CustomerLM 用户模拟器（8,000+ 真实销售对话 SFT+DPO）；10K 销售对话开源。
  - *LLMs Reproduce Human Purchase Intent via Semantic Similarity Elicitation of Likert Ratings*（arXiv:2510.08338，2025）——用 LLM 模拟消费者购买意愿，提出语义相似度诱导李克特评分。
  - *Simulated Customers Never Walk Away: Decision Fidelity of LLM User Simulators Measured Against Real Purchase Outcomes*（arXiv:2606.20708，2026）——警惕：LLM 用户模拟器可能系统性偏离真实购买结果，**合成意愿不能直接当真实意愿**。
- **购买意向预测与支付意愿**：
  - *CATS: Clustering-Aggregated and Time Series for Business Customer Purchase Intention Prediction*（arXiv:2505.13558，2025）——B2B 客户购买意向预测。
  - *Would a Large Language Model Pay Extra for a View? Inferring Willingness to Pay from Subjective Choices*（arXiv:2602.09802，2026）——用多项 Logit 从 LLM 选择偏好反推支付意愿（WTP），大模型可得到有意义的 WTP 但仍有系统偏差。
  - *Multi-Modality Transformer for E-Commerce: Inferring User Purchase Intention to Bridge the Query-Product Gap*（arXiv:2501.14826，2025）；*Can We Estimate Purchase Intention Based on Zero-shot Speech Emotion Recognition?*（arXiv:2410.09636，2024）——语音/多模态购买意向线索。
- **谈判与双边交易中的意愿**：
  - *Measuring Bargaining Abilities of LLMs: A Benchmark and A Buyer-Enhancement Method*（ACL 2024 Findings 213）；*Training Language Models for Bilateral Trade with Private Information*（Cowles 2026）；PNAS *Advancing AI negotiations*（2025/2026）——议价意愿/保留价推断。
- **意愿的边界与测量**：
  - *Stated Preference for Interaction and Continued Engagement (SPICE): Evaluating an LLM's Willingness to Re-engage in Conversation*（arXiv:2509.09043，2025）——LLM 自身「继续互动意愿」的测量，产品留资/交互体验可参考。
  - *Understanding people's willingness to participate in human-LLM...*（ScienceDirect，2026）——用户侧参与意愿研究（HCI），不是模型识别。

### 4.3 澄清、不确定性与主动服务（最前沿、最可落地的一块）

- **何时问、问什么、问几次**：
  - *Learning to Ask: When LLM Agents Meet Unclear Instruction*（EMNLP 2025，aclanthology 2025.emnlp-main.1104）——工具调用场景的澄清能力，提出 NoisyToolBench（含歧义查询、预期澄清问题）。
  - *Structured Uncertainty guided Clarification for LLM Agents*（arXiv:2511.08798；ACL 2026 Findings 2028）——在**工具参数域**上定义结构化不确定性（区分「规格不确定性」与「模型不确定性」），用 **EVPI（完美信息期望价值）** 选问题、按方面成本控制冗余；提出 ClarifyBench。
  - *Useless but Safe? Benchmarking Utility Recovery with User Intent Clarification in Multi-Turn Conversations*（arXiv:2604.27093，2026）——CarryOnBench：398 个看似有害但有良性意图的查询、5,970 段 4–12 轮对话，检验用户澄清后模型能否恢复有用性且保持安全（Ben-Util 指标）。
  - *Knowing but Not Showing: LLMs Recognize Ambiguity but Rarely Ask Clarifying Questions*（arXiv:2605.25284，2026）——模型识别得出歧义但很少主动问。
  - *Ask Less, Ask Better: Allocating User Attention in Proactive LLM Agents with Interruption Budgets*（arXiv:2610.24411，2026）——**打断预算** + 用户注意力成本；在 8 个 LLM、4 个客服域上，把问题限制在 1–3 个可将用户注意力成本降低 36–73%。
  - *Rational Clarification by Assistive Agents via Value-of-Information Reasoning*（arXiv:2609.37588，2026）；*Training AI Assistants to Clarify Underspecified User Intents*（arXiv:2610.04719，2026）——把「问还是猜」建模为价值-of-信息问题。
  - *Clarify the User or Verify the World? Uncertainty Routing for Proactive Agents*（arXiv:2609.32255，2026）——不确定性路由：问用户还是查环境。
  - *Ask Precisely, Assume Wisely: Interactive Evaluation of Ambiguity Resolution in Large Language Models*（arXiv:2611.18905，2026）——交互式评测「何时假设、何时澄清」。
- **主动式 Agent**：
  - *Proactive Agent: Shifting LLM Agents from Reactive Responses to Active Assistance*（arXiv:2410.12361，ICLR 2025；清华 + 面壁等）——ProactiveBench（6,790 事件）、任务预测与评估流程，开源 `thunlp/ProactiveAgent`。
  - *Foundations of Proactive Agents: Principles, Technical Layers, and Proactivity-Gym*（arXiv:2609.37267，2026）——3T 原则（Task Capability / Temporal Allocation / Trust）+ 五维度设计空间 + Proactivity-Gym 评测。
  - *Prospective Memory for Proactive LLM Agents*（arXiv:2611.05731，2026）——前瞻记忆：保留未来意图并在合适时机触发。
  - *Mining Sparse Intent Prototypes from Desktop Activity for Proactive Agent Intervention*（arXiv:2612.21785，2026）——从桌面行为挖稀疏意图原型，决定何时/如何介入。
- **演化意图与隐含意图**：
  - *IntentDelta: A Human-Constructed Benchmark for Evolving User Intent*（arXiv:2610.33806，2026；638 条轨迹/3,766 轮，WebShop 与 TravelPlanner）。
  - *Do You Even Know What I Want? Improving LLMs Ability to Detect Hidden User Intent*（arXiv:2611.29028，2026）。
  - *Prism: Towards Lowering User Cognitive Load in LLMs via Complex Intent Understanding*（arXiv:2601.08653，2026）。
  - *Speak, Plan, Switch: A Benchmark and Interactive Agent Harness for Acting on Evolving User Intent*（arXiv:2612.37610，2026）——具身/机器人方向，说明「意愿识别」外延还能到多模态交互。

### 4.4 意愿安全与同意（与 Plugento 确认链路直接相关）

- *TAI3: Testing Agent Integrity in Interpreting User Intent*（NeurIPS 2025）——检验 Agent 解释用户意图时的完整性/抗诱导。
- *From Persuasion to Unauthorized Action: Agent-Targeted Social Engineering in Organizational AI Systems*（arXiv:2612.21905，2026）——组织沟通中的说服性内容可诱导 Agent 做出未授权操作；「意愿信号」可被操纵。
- *Stateful Guardrails for Multi-Turn LLM Systems: A Conversational Risk Accumulation Framework*（arXiv:2607.19361，2026）——多轮「对话风险累积」：单轮合规、多轮叠加成风险，逐轮隔离的护栏会漏。
- *Towards Safer Large Vision Language Models via Agentic Unsafe Intent Clarification*（arXiv:2612.33002，2026）；*Adversarial Distilled Retrieval-Augmented Guarding Model for Online Malicious Intent Detection*（arXiv:2509.14622，2025）——恶意/不安全意图识别与澄清。

### 4.5 国内相关研究与产业信号

- **国内团队的国际论文/开源**：Proactive Agent（清华 + 面壁，ICLR 2025，ProactiveBench）；SalesLLM / SaleIntent-BERT / CustomerLM（百融云创，EMNLP 2026）；MIntRec 系列（thuiar，ACM MM 2022 / AAAI 2024）；淘宝 RecGPT-Mobile（2026）。
- **中文期刊**：韦婷婷等（计算机应用与软件 2025）；刘娇等（计算机工程与应用 2019）；《基于大语言模型的澄清式玉米知识图谱问答方法》（农业工程学报 2025，DOI: 10.11975/j.issn.1002-6819.202503135）——澄清式问答在垂直领域的国内应用。
- **产业信号（网页，非论文）**：
  - 百度智能云 2026-12-08 文章称企业 AI 面试的核心定位「不是能力筛选，而是求职意愿核查」——说明「意愿识别」在招聘场景有真实采购，但争议大。
  - 一知智能 Voice Agent 场景页：销售线索「识别真实购车需求」、续保「了解续保意愿」——外呼/客服侧意愿识别已是商业产品能力。
  - 中国青年报 2026-04-17 对 AI 面试的调查；eRoad 2026-08-13 提到欧盟 AI Act 将工作场所情绪识别列为禁止、招聘 AI 列为高风险——**HR 场景合规红线**。

## 5. 与 Plugento 的结合

### 5.1 现状锚点（代码/规格事实）

- **现在没有意图/意愿识别**：后端代码 `grep -i "intent|willingness|volition|意愿|意图识别"` 无命中；14 个能力槽位（`HARNESS/MCP_HOST/TOOL_PROVIDER/MODEL_PROVIDER/CONTEXT/CHANNEL/TRIGGER/EXECUTOR/FILE_STORAGE/POLICY/IDENTITY/EXTENSION_SOURCE/TELEMETRY/UI`）里没有意图/意愿槽位。
- **可复用链路**：
  - `ContextAugmenter` SPI：`ChatService` 对 NATIVE Run 收集增强器，传入 `ContextRequest`/`contextWindow`，结果拼 system prompt 并写 Trace `context.augmented`（知识/记忆注入即走这里）。
  - `PolicyProvider` + `ConfirmationGate` + `WAITING_CONFIRMATION` + `confirmation.required` SSE + `POST /runs/{id}/confirm`；严格策略 `builtin-policy-strict` 可让所有工具都确认。
  - 企业微信互动卡片确认：发起人校验、状态 CAS 幂等、超时自动拒绝与过期扫描（rc.2）。
  - `TriggerDispatchApi` 统一 Webhook / 定时 / 企微发起 Run；`TriggerProvider` / `scheduled_tasks`。
  - 可选模块机制：`PlatformModule` + `ModuleToolProvider` + `workspace_settings` 的 `features.*` 开关 + `GET /api/v1/capabilities` 过滤；内置 `knowledge_search`/`memory_save`/`python_run` 都走模块内置工具，无内核 if 分支。
  - Trace：`trace_runs/trace_spans/trace_events`、`context.budget`、采样与 OTLP。
  - rc3 地基：`runs.initiator_user_id`（委托身份）、`SessionAccess` 四档角色（Viewer/Participant/Editor/Owner）、`CHAT_MESSAGE` 与会话 SSE（`SessionEventHub` 内存态，单实例前提）、工具与文档渐进披露。
- **缺口**：没有把「用户意图/意愿/歧义」显式建模；确认卡只有确认/取消，没有范围/期限/凭证；没有意图/意愿评测与指标；多渠道（企微、Webhook、定时）的意愿信号未汇聚。

### 5.2 候选方向总表

| 编号 | 方向 | 定位 | 体量 | 风险 | 依赖 | 说明 |
| --- | --- | --- | --- | --- | --- | --- |
| R4-1 | 意愿/意图信号层（`plugento-intent` 暂名可选模块） | 平台主线候选 | M | 中 | `ContextAugmenter`、`workspace_settings`、Trace、模型路由网关、可选模块机制 | 可插拔识别器（规则 / 嵌入路由 / SetFit 小模型 / LLM）产出结构化信号：task intent、confidence、OOS、意愿标签、evidence；注入上下文并写 Trace；**不直接阻断主流程**，供 Harness / 澄清 / UI 使用 |
| R4-2 | 澄清式交互（Clarification Gate） | 平台主线候选 | M | 中 | `DefaultHarnessEngine`、`ConfirmationGate`/前端、`session_events`/SSE、Trace | 在工具调用/写操作/高代价步骤前做不确定性路由：低置信、关键槽位缺失、意图含糊时先问；配置阈值 + **打断预算** + 用户可关；复用会话事件和确认卡样式；Trace 记 `intent.uncertainty` 与澄清结果 |
| R4-3 | 同意/意愿门增强（Consent Gate） | 特色候选（贴合现有确认链路） | M–L | 中–高 | `PolicyProvider`、`ConfirmationGate`、企微卡片、审计、`SessionAccess`/initiator、Trace | 确认卡升级为「意愿包」：动作 + 参数 + 后果摘要 + 范围 + 期限；once/session/always；按发起人/角色判定（接 rc3）；同意/拒绝/超时落审计与证据；防诱导提示。思想可参考常见同意网关的「意愿包 → 签署决定 → 许可/认领 → 派发前复核」流程，**不搬任何内部/其他项目的代码与表结构** |
| R4-4 | 主动意愿信号与触发 | 后置候选 | M–L | 中–高（误触发/骚扰/隐私/多实例） | `ChannelAdapter`、`TriggerProvider`/`TriggerDispatchApi`、定时任务、`workspace_settings` | 渠道/会话中识别意愿信号（续约、投诉、购买意向）→ 信号记录 → 规则触发 Run 或通知；默认关闭、订阅制、需用户同意；跨实例一致性问题要单独设计 |
| R4-5 | 行业意愿参考插件 | 参考交付/样板 | S–M | 低–中（数据与合规） | 插件 SDK、技能市场、MCP 网关、可选模块 | 首个场景建议**客户续约/销售线索意愿**（或招聘求职意愿）：插件/Skill + MCP 工具 + 评测集 + 管理页；封装 SaleIntent-BERT 或自训小模型；不改内核 |
| R4-6 | 意愿识别评测与可观测 | 质量底座 | S–M | 低 | Trace、管理端、测试工具 | 评测集（100–300 条中文场景起步）+ 评测脚本 + 管理端评测页（仿知识库「召回测试」）+ Trace 指标：意图准确率、OOS 召回、澄清命中/打扰率、用户纠正率、同意/拒绝率 |

> 所有候选都遵守现有边界：不新增第 15 个槽位（先走可选模块 + `ContextAugmenter` + 平台设置）；不在内核主流程写 if 分支；不改现有 14 槽位契约。R4-1/R4-2/R4-6 的细化设计见 [willingness-signal-and-clarification.md](willingness-signal-and-clarification.md)。

### 5.3 建议组合（待拍板）

- **2026-12-24 已选方向**：方案 A 的平台部分——**R4-1 信号层 + R4-2 澄清式交互 + R4-6 评测**（首版建议影子信号 → 软澄清 → 离线评测；细化见 [willingness-signal-and-clarification.md](willingness-signal-and-clarification.md)）；R4-5 行业参考插件暂不展开，R4-3/R4-4 后置。
- **方案 A · 平台优先（建议）**：R4-1 信号层 + R4-2 澄清式交互 + R4-6 评测，R4-5 抽一个行业参考插件并行验证；R4-3 视时间同批或下一版；R4-4 后置。
  - 最小闭环：识别信号 → 低置信时澄清 → Trace/评测看效果；可先**影子模式**（只记录信号、不改变行为）再开澄清与路由。
- **方案 B · 业务优先**：R4-5 + R4-6 先做一个行业意愿插件（如「客户意愿雷达」：会话/记录 → 意愿评分与理由 → 提醒/草稿，不自动外呼），跑通场景后再平台化。
- **方案 C · 治理优先**：R4-3 同意门 + R4-2 澄清，主打「企业可控、可审计的 Agent 授权」，与现有写操作确认、rc3 委托身份最贴。
- **明确不选**：只做一个 150 类的通用意图分类器；自建工作流编辑器做意图路由（Dify/FastGPT 已有）；把意愿识别结果直接当执行授权。

### 5.4 若走方案 A：分期草案

- **Phase A（信号 + 评测）**：新增可选模块骨架（`features.intent` 默认关闭）+ `ContextAugmenter` 注入意图/意愿信号 + 管理端配置（类目、阈值、识别器、模型）+ Trace 字段 + R4-6 评测脚本/小评测集；不改 Run 状态机。
- **Phase B（澄清 + 同意）**：NATIVE Run 前置澄清（低置信/关键槽缺失，打断预算与用户开关）+ 复用/扩展确认卡；R4-3 意愿包字段与证据表、兼容现有 `confirmation.required`/`confirm` 接口；外部 ACP 底座与企微卡片适配后置核对。
- **Phase C（行业插件 + 主动）**：R4-5 参考插件（客户续约/销售线索，接 SaleIntent-BERT 或自训模型）+ R4-4 主动信号触发（默认关闭，需订阅/同意）。

## 6. 待拍板问题（建议为默认倾向，最终由人拍板）

| # | 问题 | 出处 | 建议默认 |
| --- | --- | --- | --- |
| 1 | 「意愿识别」指哪层：L1 意图路由 / L2 业务意愿 / L3 澄清主动 / L4 同意授权 / 分层都做 | §2 | 分层；当前候选主攻 L1+L3（平台侧），L2 用参考插件验证，L4 视确认链路是否同批 |
| 2 | 先做平台能力还是行业插件 | §5.3 | 平台信号层 + 一个行业参考插件并行；不做通用大分类器 |
| 3 | 识别器技术路线 | §3、§4.1 | 混合：规则/嵌入/SetFit 快路 + LLM 兜底；阈值/模型管理端可配；走模型路由网关计费限流 |
| 4 | 低置信/OOS 的行为 | §4.3 | 默认不阻断：按阈值触发澄清；只读/生成类可先问；写操作仍走确认；上线先影子模式 |
| 5 | 澄清第一版支持哪些运行底座 | §5.2 R4-2 | 只支持 NATIVE；外部 ACP 底座（`session/request_permission` 路径）后置核对 |
| 6 | 同意门是否单独建模 | §5.2 R4-3 | 扩展现有 `ConfirmationGate`（保留 `confirmation.required`/`confirm` 兼容），新增意愿包摘要/范围/过期/凭证字段与表；不动 rc3 权限模型 |
| 7 | 隐私与合规边界 | §4.5 | 只存派生 label/置信度/摘要，不存原始敏感文本画像；`features.intent` 默认关闭；HR/员工场景默认禁用或仅做岗位匹配，不做情绪/意愿打分 |
| 8 | 首个参考行业 | §3.4、§4.5 | 客户续约/销售线索意愿（有公开双语数据与分类器，贴合企业工作台）；招聘求职意愿放二期 |
| 9 | 评测首批指标与数据 | §5.2 R4-6 | 意图 top-1 / OOS 召回、澄清命中率与打扰率、用户纠正率、同意/拒绝率、TTFT/成本；先建 100–300 条中文场景集，人工抽检 |
| 10 | 是否新增槽位 | §5.2 | 不新增第 15 个槽位；先走可选模块 + `ContextAugmenter` + 管理端配置；若识别器需要可插拔替换，再按 ADR 评估槽位 |
| 11 | 与 rc.3 的关系 | [rc3-directions.md](rc3-directions.md) | 不抢 rc.3 范围；设计已落为 ADR-0043 并同步 `spec/`（版本未定、代码未落地、未提交） |
| 12 | 对外命名 | §2 | 用「意图与意愿识别」或「意愿信号」；避免单说「意愿」被误解为 HR 意愿/审批 |

> 选定「平台信号层 + 澄清式交互」后新增的实现层待拍板问题（信号范围、模型、影子模式、软/硬澄清、多人答复、外部底座、计量、评测入口、是否落库、命名）见 [willingness-signal-and-clarification.md](willingness-signal-and-clarification.md) §8。

## 7. 共性风险

- **误判与过度打扰**：错误意图路由会把正确请求带偏；澄清过多会烦。控制手段：可关闭、阈值、打断预算（1–3 问）、影子模式、先只读后写。
- **成本与延迟**：每次识别都调 LLM 会增加 TTFT；快路（规则/嵌入/小模型）+ 缓存 + 模型路由网关降级/限额；Trace 记录耗时与 token。
- **隐私与合规**：意愿/情绪属敏感推断；最小化、派生信号、可解释、可删除；HR 场景高风险；审计与 Trace 不落原文；遵守 EU AI Act 等外部规则。
- **被操纵的安全风险**：意愿/同意可被提示注入或社会工程诱导（arXiv:2612.21905、TAI3、arXiv:2607.19361）；确认内容必须服务端生成、范围明确，不能只信模型摘要；多步操作风险累积时重新确认。
- **模块边界**：不把识别逻辑写进 Kernel 主流程 if 分支；遵守 `ModularityTest`/`ArchitectureGuardTest`；识别器/模型通过可选模块与 SPI 接入。
- **多实例**：澄清/意愿状态若放 `SessionEventHub` 这类 JVM 内存态，要明确单实例前提；R4-4 信号与触发需跨实例一致（Redis 或数据库）。
- **评测缺失**：没有基线就上线会被「感觉准」误导；先离线评测 + 人工抽检；不把 LLM 合成客户当真实意愿（arXiv:2606.20708 警示）。
- **版本节奏**：何时把该候选纳入某个 rc.N、是否另起分支，待后续拍板；当前 `spec/` 已按候选方向先行记录（ADR-0043）。

## 8. 不照搬 / 明确不做

- 不把「意愿/情绪识别」默认用于员工、候选人评估或招聘筛选（合规红线）。
- 不做通用巨型意图分类器，不自建工作流编排器（Dify/FastGPT 领域）。
- 不把 LLM zero-shot 当唯一识别器（窄域简单意图性价比差、延迟高）。
- 不把意愿识别结果直接当执行授权（授权仍走 `PolicyProvider` + `ConfirmationGate`）。
- 不搬运其他/内部项目的同意网关实现或数据模型（只参考「意愿包/许可/复核」设计思想；不同仓库、不同数据）。
- 不为识别而把原始会话/附件全文汇聚进新库。

## 9. 未验证点

- Star / license / 最近推送取自 GitHub API（2026-12-24），会变化；未逐个运行或通读源码。
- 未核对 SaleIntent-BERT / CustomerLM 权重的许可与商用条款（HuggingFace 页面需再看）。
- 未用 CNKI 全文检索中文核心期刊；仅读取公开可访问的综述 PDF（计算机应用与软件 2025）与网页，中文期刊覆盖不完整。
- 社区调研 `ecommerce-intent-survey` 的量化对比（ATIS/CLINC150/OOS/延迟）未独立复核，仅作选型线索。
- 未确认 MCP elicitation 规范当前版本细节；未读 ADR-0034/0035/0036 全文，仅据 `spec/` 摘要与代码地图。
- 未逐一核对论文作者机构归属；文中「国内/国外」只按公开线索（中文期刊、清华/面壁、百融云创、淘宝等）标注，未做完整统计。
- 未在 Plugento 工作树跑构建/测试（本稿未改代码）；代码现状基于 `grep` 与 `spec/` 阅读。

## 10. 参考来源

**开源项目（GitHub）**

- https://github.com/RasaHQ/rasa
- https://github.com/PaddlePaddle/PaddleNLP
- https://github.com/aurelio-labs/semantic-router
- https://github.com/vllm-project/semantic-router
- https://github.com/huggingface/setfit
- https://github.com/apache/opennlp
- https://github.com/monologg/JointBERT
- https://github.com/thuiar/TEXTOIR
- https://github.com/thuiar/MIntRec
- https://github.com/clinc/oos-eval
- https://github.com/answerlink/IntelliQ
- https://github.com/thunlp/ProactiveAgent
- https://github.com/LowEntropyAI/awesome-proactive-ai
- https://github.com/Always-On-Intelligence/awesome-always-on-personal-intelligence
- https://github.com/ygan/ClarQ-LLM
- https://github.com/NVIDIA-NeMo/Guardrails
- https://github.com/guardrails-ai/guardrails
- https://github.com/protectai/llm-guard
- https://github.com/Bairong-Xdynamics/Benchmarking-LLM-Realistic-Selling-Skill
- https://github.com/SR88888888/zhiwei-ecommerce-cs-agent
- https://github.com/Salesably/awesome-ai-agents-for-sales
- https://github.com/Ayuan1023/ecommerce-intent-survey
- https://github.com/langgenius/dify

**论文 / 期刊 / 报告**

- arXiv:2101.08091（joint intent detection & slot filling survey）
- 韦婷婷等，《问句意图理解与识别技术研究进展》，计算机应用与软件 2025, 42(9)，DOI: 10.3969/j.issn.1000-386x.2025.09.002
- 刘娇等，《人机对话系统中意图识别方法综述》，计算机工程与应用 2019, 55(12)
- arXiv:2410.01627（Intent Detection in the Age of LLMs）
- arXiv:2507.01541（OOS detection via uncertainty-driven LLM routing）
- arXiv:2411.10670（IntentGPT）；arXiv:2503.23740（LANID）
- arXiv:2507.22934（multimodal intent recognition survey）
- arXiv:2509.04472（RECAP）；arXiv:2605.04726（RecGPT-Mobile）
- arXiv:2604.07054（SalesLLM / Sell More, Play Less）
- arXiv:2510.08338；arXiv:2606.20708；arXiv:2505.13558；arXiv:2602.09802
- arXiv:2501.14826；arXiv:2410.09636
- ACL 2024 Findings 213（Measuring Bargaining Abilities of LLMs）
- arXiv:2509.09043（SPICE）
- arXiv:2511.08798（Structured Uncertainty guided Clarification；ClarifyBench）
- EMNLP 2025 aclanthology 2025.emnlp-main.1104（Learning to Ask）
- arXiv:2604.27093（CarryOnBench）；arXiv:2605.25284；arXiv:2610.24411（Ask Less, Ask Better）
- arXiv:2609.37588；arXiv:2610.04719；arXiv:2609.32255；arXiv:2611.18905
- arXiv:2410.12361（Proactive Agent / ProactiveBench）
- arXiv:2609.37267（Foundations of Proactive Agents / Proactivity-Gym）
- arXiv:2611.05731；arXiv:2612.21785
- arXiv:2610.33806（IntentDelta）；arXiv:2611.29028；arXiv:2601.08653；arXiv:2612.37610
- arXiv:2612.21905；arXiv:2607.19361；arXiv:2612.33002；arXiv:2509.14622
- NeurIPS 2025 TAI3（https://proceedings.neurips.cc/paper_files/paper/2025）
- 《基于大语言模型的澄清式玉米知识图谱问答方法》，农业工程学报 2025，DOI: 10.11975/j.issn.1002-6819.202503135

**网页 / 行业信号（非论文）**

- 百度智能云，2026-12-08：https://cloud.baidu.com/article/12655394
- 一知智能 Voice Agent：https://www.yiwise.com/aicc
- eRoad，2026-08-13（AI 招聘与合规）：https://www.ersoft.com/industry-news/ersoft-industry-info-jrpz0gpvl/
- 中国青年报，2026-04-17（AI 面试调查）：https://zqb.cyol.com/pc/content/202604/17/content_424797.html

---

*本文为方向调研讨论稿；2026-12-25 把「平台信号层 + 澄清式交互」的设计落为 [ADR-0043](../../spec/adr/ADR-0043-intent-signal-and-clarification.md) 并同步 `spec/`（版本未定，当前开发版本保持 `0.0.1-rc.3`；代码未落地、未提交）。*

# 知识库：业内同类方案调研（2026-12-29）

> 目的：给 Plugento 知识库 v2 找下一批可吸收的优点与拓展点。对照基线是刚上线的 [knowledge-v2-design.md](../topics/knowledge-v2-design.md)（[ADR-0061](../../spec/adr/ADR-0061-knowledge-v2.md)）。
> 方法：读各项目官方 README、文档、release notes 与 Anthropic 博客（来源见各条与文末）；**未实测、未读源码**，star 数与功能口径以 2026-12-29 的页面为准。
> 结论先行：v2 的主干（宽召回 → 证据判断 → 可选多跳 → 父段组装、评测集/知识缺口/检索日志、定时同步、KB ACL + 令牌 + MCP）和今年主流开源是对齐的，不是短板。真正的差距在两处——
> ① **知识组织层**：我们只有 chunk；别人已有 Wiki / 目录 / 摘要 / 元数据过滤 / 可编辑分块。
> ② **企业接入层**：文档级权限、多模态、表格结构化查询、更完整的 MCP 工具面。
> 先吸收 P0 的几个低成本小改，Wiki 知识编译单独立项。

## 1. 同类项目一览

| 项目 | 形态 / 许可 | 最值得看的优点 |
| --- | --- | --- |
| [RAGFlow](https://github.com/infiniflow/ragflow) | 96.3k★，Apache-2.0；1.0 后 Go 重写，定位 agent-native 数据库 / context layer | **Knowledge Compilation**（Wiki、Graph、Tree、PageIndex、Mindmap、Timeline、Skills 知识产物）、**Agentic Retrieval**（拆 claims → 逐条找证据 → 判断证据充分性 → 不足再查）、模板化分块 + 可视化人工干预、metadata 过滤下推、父子分块、自动生成元数据、导入管线 DSL、MCP Server、Team/Me 共享、Memory |
| [WeKnora](https://github.com/Tencent/WeKnora) | 40.2k★，MIT（腾讯）；RAG / Agent / Wiki 三模式共用同一知识库 | 可维护的 **Wiki**（互链 Markdown 页 + 知识图谱，分块可编辑/对比/回滚）、重建期间旧内容保持可搜、多模态 embedding + 图片画廊 + 图搜图、解析 trace 时间线、跨会话长期记忆、per-workspace MCP 端点（token / KB 范围 / 限流 / 工具分组）、模型用量按 agent / KB / 定时任务归集 + 预算告警 + 降级模型、工具循环防失控 |
| [MaxKB](https://github.com/1Panel-dev/MaxKB) | 23.8k★，GPLv3；企业级智能体平台 | **Agent Portal + 标准化 MCP**：用终端用户 API Key 把知识 / Agent 能力接进 WorkBuddy、Qwen Office、豆包等办公智能体；零代码嵌入业务系统；门户批量操作与菜单权限 |
| [FastGPT](https://github.com/labring/FastGPT) | 工作流 + 知识库，自定义开源协议 | 多库混用、chunk 就地修改/删除、QA 拆分导入、API 知识库、双向 MCP、对话里引用可反馈修改删除 |
| [Dify](https://docs.dify.ai/en/cloud/use-dify/knowledge/knowledge-pipeline/knowledge-pipeline-orchestration) | 可视化 Knowledge Pipeline | 拖拉拽知识流水线（数据源 → Extractor / Chunker → KB 节点）；三种分块 **General / Parent-child / QA**；多模态 embedding（文档抽出的图片作为 chunk 附件参与索引与重排）；High Quality / Economical 双索引；Marketplace 数据源与解析器插件；元数据 |
| [NotebookLM](https://www.digitalocean.com/resources/articles/what-is-notebooklm) | 闭源（Google） | 选来源 → 问答 → 每条结论带可点回原文片段的引用；Studio 产出物（Audio/Video Overviews、Mind Map、Reports、Flashcards、Quiz、Infographic、Slide Deck、Data Table）；Deep / Fast Research 补网页来源 |
| [Onyx](https://onyx.app/)（原 Danswer） | 开源企业搜索 + 面向 agent 的 context 层 | **50+ 连接器 + 权限同步**，查询时按源系统 ACL 强制过滤（权限同步属其企业版特性）；同一问题多形态并行召回；`onyx.search` 一次多源、带 sources 过滤、permission-aware；混合索引（OpenSearch + Postgres）；公开 EnterpriseRAG-Bench |
| Anthropic [Contextual Retrieval](https://www.anthropic.com/research/contextual-retrieval)（方法，2024-09） | 非产品 | 每个 chunk 先让 LLM 写一句「它在全文里是什么」拼到 chunk 前，再 embedding、建 BM25：**检索失败率 -49%**，叠加 rerank **-67%**；配合 prompt caching 约 $1.02 / 百万文档 token |

许可提示：Apache-2.0（RAGFlow）、MIT（WeKnora）可直接借鉴思路并链接文档；GPLv3（MaxKB）、自定义协议（FastGPT）只借鉴思路，不复制代码；Plugento 保持 MIT。

## 2. 各家值得看的细节

### RAGFlow

- **Knowledge Compilation**（v0.27，[博客](https://ragflow.io/blog/ragflow-0.27-knowledge-compilation-and-agentic-retrieval)）：文档级 + 库级编译成 Knowledge Artifacts——Wiki（互链页，可编辑、版本管理、版本对比、导出 Markdown）、Graph（实体关系）、Tree（语义层级）、PageIndex（章节 / 要点 / 结论的层次索引）、Mindmap、Timeline、To Skills（把知识编成技能文件，含名称、描述、层级、概览、来源文档）。已取代旧的 GraphRAG 与 RAPTOR。
- **Agentic Retrieval**（同上 + [release notes](https://ragflow.io/docs/dev/release_notes)）：Medium 以上先把复杂问题拆成可验证的 claims，逐条找证据并判断材料是否足够，不足则生成新的检索问题；High / Ultra 先分析意图与信息需求（事实核查、对比、流程、探索、验证、总结），多轮检查证据充分性。v1.0-rc3 加了循环内的「证据充分性判断」decision model。
- 导入侧：模板化分块 + 可视化切块与人工干预；父子分块；解析时自动生成 metadata；`metadata_condition` 过滤检索，并已下推到元数据索引（v0.27.1 起）；分配给表格列内容 / 元数据 / 主键角色；可编排的 Ingestion Pipeline（Parser → Chunker → Compiler → Indexer）与多种 pipeline DSL 版本。
- 接入：MCP Server（含 `ragflow_list_datasets`、`ragflow_list_chats` 等）；Team/Me 共享；Memory（用户级记忆的存储、检索与管理 API）；Langfuse 追踪。

### WeKnora

- **Wiki 模式**（v0.5.0 GA，起自 v0.9）：Agent 自动生成结构化、互链的 Markdown wiki 页并带知识图谱；wiki 页有修订历史、可恢复未完成的构建计划（v0.9.3）。
- **分块可维护**（v0.7.2、v0.9.3）：分块可编辑、可 diff、可回滚；重新解析（in-place reparse）时保留旧内容可搜；可从已保存的分块重建索引。
- **多模态**（v0.8.3）：文本 + 图片共享向量空间的多模态 embedding（WeMM-Embedding、Qwen3-VL-Embedding），可选图片向量检索与图片感知重排；图片画廊（按来源、caption、OCR、属性筛选）；按图找相似图（v0.9.1）。
- **解析与数据源**：文档解析 trace 时间线（阶段进度、失败记录、可停）；同步源涵盖飞书 wiki / Drive、Confluence、GitLab、Notion、语雀、钉钉文档、Seafile、RSS、企业微信 Drive 等；XMind、WPS、EPUB 等格式。
- **MCP 与接入**（v0.8.2 起）：per-workspace `/mcp/<endpoint_id>` Streamable HTTP 端点，各自带 token、知识库范围、限流与工具分组；检索工具收口为 `search_knowledge` / `read_document` / `list_documents`；网页嵌入组件；IM 渠道问答（企业微信、飞书、Slack、Telegram 等）。
- **Agent 与运营**：跨会话长期记忆（profile / preference / fact / task / interest，抽取后由用户确认）；多 Agent 协作、定时自动化（带执行历史与审批通知）；「只读 / 确认后修改 / 自动写」三种执行权限；模型用量按模型 / agent / KB / 定时任务归集，支持告警、消费上限、降级对话模型（v0.9.3）；工具反复失败或证据重复时自动停止调用。

### MaxKB / FastGPT / Dify

- MaxKB：「知识库 + 工作流 + Agent 编排」一体；**Agent Portal** 用终端用户 API Key 把能力接进第三方办公智能体，并支持标准化 MCP；零代码嵌入到第三方业务系统。
- FastGPT：知识库单点搜索测试；chunk 记录修改与删除；手动输入 / 直接分段 / QA 拆分导入；API 知识库；双向 MCP；对话中引用可反馈并修改、删除；完整调用链路日志与应用评测。
- Dify：数据源（文件 / 在线文档 / 在线网盘 / 网页爬虫，Jina Reader、Firecrawl，其余走 Marketplace 插件）；Chunker 为 General / Parent-child（父块给上下文、子块做匹配）/ QA（CSV、Excel 问答对，按问题部分建索引）；多模态 embedding 时文档中的图片作为 chunk 附件，检索时随 chunk 返回并参与重排（每 chunk ≤10 张）；Economical 索引为关键词倒排（每块默认 10 个关键词）。

### NotebookLM

- 来源可包含 Google Drive、PDF / DOCX / CSV、音频 / 视频、图片（含 OCR）、网页搜索与 Deep Research；回答带可点击的原文片段引用。
- Studio 产出物覆盖 Audio/Video Overviews（含 Interactive 模式）、Mind Map、Reports、Flashcards、Quiz、Infographic、Slide Deck（可导出 PPTX）、Data Table；聊天结论可存为笔记；聊天历史已持久化。
- 局限（同一来源文章）：外部工具集成有限、不能选模型 / 自带 Key、生成物二次编辑能力弱。

### Onyx

- 50+ 同步连接器，索引时带上源系统的权限；查询时执行权限过滤（「Source permissions enforced at query time」）；支持单租户 / VPC / 纯内网部署。
- 一次查询把问题以多种形态并行发出（多路召回）；面向 agent 提供 `onyx.search`（带 `sources` 过滤，一次调用从多源拿 permission-aware 的 passages），主打「token-efficient context」。
- 对外发布 EnterpriseRAG-Bench（500 题）与 99 题 blind 对比结果；产品形态含桌面端、Slackbot、Chrome 扩展、MCP。

## 3. 对照 Plugento 知识库 v2

已有（与主流对齐，不重复造）：加权 RRF 宽召回（关键词 + 向量 + 改写/多轮变体）、EvidenceJudge（LLM 判断 / 外部 rerank）、深度模式扩展词多跳、父段 + 标题路径注入、每文档上限、评测集 / 运行历史 / 知识缺口 / 检索日志 / 调试台、连接器 SPI（http-json / confluence / feishu-docx / web）+ 定时同步 + 来源身份 + 归档、KB 级 ACL + 访问令牌 + 无状态 MCP（`knowledge_search` / `knowledge_fetch`）、工作台「问知识库」、引用 hash / stale / sourceUrl、多 Embedding Profile、OCR / ASR / pptx、重建期间旧分块仍可检。

空白（按 2026-12-29 的代码/契约核对）：

- **索引文本是裸 chunk**：`heading_path` 只用于锚点与注入，没写进 embedding / 全文索引文本。
- **标签存了但检索不按它过滤**：`SearchRequest` 只有 `query/topK/mode/debug`，`tags_json` 未参与召回。
- **分块只能看不能改**：没有 chunk 编辑、修订、回滚接口。
- **没有文档摘要 / 章节目录**；MCP 只有 `knowledge_search` 和 `knowledge_fetch(chunkId)`，没有「读整篇 / 按章节读」。
- **权限只到 KB 级**：没有文档级 ACL，也没有连接器权限同步。
- **图片只走 OCR**：无图片向量、无图搜图；xlsx 只走文本分块，没有表格结构化查询。
- **没有 Wiki / 知识编译产物**，也没有按 KB / 来源归集的用量与预算。

## 4. 可吸收清单（按性价比）

### P0 · 小改动，用现有评测集就能验证

1. **把上下文写进索引文本**（Contextual Retrieval 零成本版）：embedding / 全文文本 = `文档标题 > 章节路径 + chunk`；有条件再加 LLM 一句话定位。重建后生效，拿评测集对比 fast 模式 Recall / MRR 再决定默认开。
2. **标签/元数据过滤进检索**：`SearchRequest` 加 `tags`（或 `filters`），Recall 阶段过滤，调试台 / 问知识库 / MCP 透传；下一步再让判断模型从问题推断过滤条件（RAGFlow 做法）。
3. **分块在线编辑 + 修订回滚**：`PATCH .../chunks/{id}`，只重嵌该块、记 revision、可回滚；把「知识缺口 → 直接补一块」的运营闭环闭合（WeKnora、FastGPT 都验证过）。
4. **文档摘要 + 章节目录（PageIndex-lite）**：索引完成时顺带生成一篇摘要和章节大纲存文档行；整体性问答先走摘要 / 大纲，再配合工具「按章节读」。
5. **MCP 工具面 + 令牌粒度**：补 `list_knowledge_bases`、`read_document(documentId, section?)`；令牌按工具分组 + 速率限制（WeKnora 模式）。

### P1 · 中期立项

6. **知识编译产物，Wiki 先行**：每个 KB 生成可浏览、可编辑、可回滚的互链页面，每个论断带来源锚点；Graph / Tree / Timeline / Mindmap / Skills 往后放。这是从「知识库」到「知识平台」的分水岭，也是目前最大的空白。
7. **权限感知**：连接器同步文档级 ACL / principal 映射，检索按用户过滤（Onyx 路线）；接 Confluence、飞书这类多人可见源时几乎是上线前提。
8. **多模态与结构化**：图片 embedding（图搜图、图片随 chunk 返回，Dify / WeKnora）；xlsx 走结构化查询而不是纯文本块（WeKnora `query_table`）。
9. **Agentic 检索深化**：deep 模式从「扩展词多跳」升级为「拆 claims → 每条找证据 → 判断充分性 → 不足再查」（RAGFlow v0.27）。
10. **用量与预算**：按 KB / 定时任务归集 token，预算告警、降级模型（WeKnora v0.9.3）。

### 看着热闹、先不跟

- NotebookLM 的 Audio/Video Overviews 与全套 Studio 生成物：与「企业工作台」定位无关，[knowledge-v2-design.md](../topics/knowledge-v2-design.md) 已列非目标。
- 可视化 ingestion pipeline DSL / 拖拽编排（RAGFlow、Dify）：单 jar、微内核定位下过重；连接器多了以后做「按来源选解析器 / 分块策略」即可，不做画布。
- MaxKB 门户嵌入 / IM 渠道 / Team 共享：Plugento 已有渠道、工作台和 KB ACL，不重复造。
- 为 50k 块换独立检索引擎：现在还不需要，超了本来就有外部向量库适配器。

**如果只挑三件先做**：① 索引文本带上标题/章节 + ② 分块编辑与标签过滤 + ③ 文档摘要/目录配合 MCP `read_document`。都是小改，评测集能直接验证；Wiki 知识编译单独写专题再定。

## 5. 来源

- RAGFlow：<https://github.com/infiniflow/ragflow> · <https://ragflow.io/docs/dev/release_notes> · <https://ragflow.io/blog/ragflow-0.27-knowledge-compilation-and-agentic-retrieval>
- WeKnora：<https://github.com/Tencent/WeKnora>
- MaxKB：<https://github.com/1Panel-dev/MaxKB> · FastGPT：<https://github.com/labring/FastGPT>
- Dify Knowledge Pipeline：<https://docs.dify.ai/en/cloud/use-dify/knowledge/knowledge-pipeline/knowledge-pipeline-orchestration>
- NotebookLM：<https://www.digitalocean.com/resources/articles/what-is-notebooklm>（2026-02 更新）
- Onyx：<https://onyx.app/>
- Anthropic Contextual Retrieval：<https://www.anthropic.com/research/contextual-retrieval>

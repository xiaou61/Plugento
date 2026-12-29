# 专题：知识库 v2 设计（Knowledge Base v2）

> 状态：已实现（2026-12-29，P0–P3 落地，ADR-0061；代码与 `spec/` 同步，工作树未提交）
> 前作：[knowledge-and-context.md](knowledge-and-context.md)（rc.2 方向构思）、[ADR-0025](../../spec/adr/ADR-0025-knowledge-base-and-memory.md)、[ADR-0040](../../spec/adr/ADR-0040-knowledge-phase3.md)、[ADR-0048](../../spec/adr/ADR-0048-knowledge-enterprise-connectors.md)
> 参考：SAG2 / SAG Wiki（BM25 + Jev 判断模型 + 扩展词多跳）、NotebookLM（来源式问答界面）、懒猫知识库选型推文（2026-12-28）

## 0. 一页结论

现状已经「能用」：上传 → 解析 → 分块 → 关键词 + 向量 RRF → 注入 → 引用，外加查询改写/重排、外部向量库/OCR、三个文档源连接器、召回评测。但离「好用」差三件事：

1. **检索不深、顺序不对**：先截断到 topK 再重排；跨查询变体合并先到先得；向量候选写死 2000 条且无排序；没有证据判断、没有多跳、没有多样性控制；换 Embedding 模型后旧向量仍参与余弦。
2. **知识没有结构**：分块只有 600 字段落，锚点只有一个标题或页号；注入的是孤立小块，没有章节上下文；Word 整篇只有一个锚点；图片 / PPT / 音视频进不来。
3. **不可运营、接不出去**：评测不落库、没有检索日志、不知道哪些问题查不到；同步只能手动全量；外部运行底座（Claude Code / Codex / Pi）拿不到知识注入；工作台没有「问知识库」入口。

v2 设计主张——**三条主线 + 一条边界**：

- **结构不丢**：解析保层级（标题路径 / 页码 / 工作表 / 时间戳 / 来源 URL），分块分「父段（章节）」+「子块（段落）」，检索用子块、注入用父段，引用能核对到章节。
- **先宽后严、可多跳**：宽召回（关键词 + 向量，候选池 30~40）→ 独立「证据判断」（专用判断模型或外部 Rerank）→ 可选多跳（高分证据提词再召回一轮，借鉴 SAG2）→ 多样性截断 → 父段组装。判断与生成分离。
- **可运营闭环**：检索日志 → 知识缺口 → 评测集 → 多模式对比 → 调参 / 补文档。
- **边界**：内核只动 `ContextAugmenter` 接缝（补多轮上下文、补外部运行底座）；所有模型与外部能力走适配器 + 环境变量 / 平台设置；默认零新依赖、MySQL 单库可跑、默认行为不降级。

分期见 §13：**P0** 检索正确性与索引治理 → **P1** 判断模型 / 多跳 / 评测运营 → **P2** 接入与体验（定时同步、ASR、外部底座、问知识库）→ **P3** 治理与开放（ACL、开放接口）。

## 1. 现状诊断（代码事实）

### 1.1 检索

| 问题 | 代码事实 | 后果 |
| --- | --- | --- |
| 先截断后重排 | `KnowledgeService.search()` 合并后截到 `limit`（默认 topK=5）再交给 `KnowledgeEnhancer.rerank`，重排最多看 5 条 | 重排几乎没有作用空间 |
| 改写结果被丢 | 变体循环用 `merged.putIfAbsent` 先到先得，原问题排第一且先填满 5 条 | 开启查询改写后，改写召回的命中通常被截掉 |
| 融合只看名次 | `searchCore()` RRF `1/(60+rank)`，忽略 MySQL 全文返回的 score，也不归一化 | 关键词 / 向量强度不可调，无阈值 |
| 向量候选写死 | `MysqlVectorIndex.search()` 调 `listWithEmbeddings(..., 2000)`，SQL 无 `ORDER BY` 直接 `LIMIT 2000`，Java 全量余弦 | 超过 2000 块的库只扫到任意 2000 块（漏召回）；越多越慢且不完整 |
| 换模型混算 | `embeddingProfile()` 只取默认一条；检索不按 `embedding_model` 过滤 | 换模型后旧向量仍参与余弦（不同维度得 0，同维度是噪声） |
| 判断无独立模型 | `KnowledgeEnhancer.complete()` 走 `modelGateway.stream(profileId=null)` 默认对话模型 | 重排 / 改写贵且慢，不能指定便宜判断模型 |
| 无多样性 | 注入取前 `maxContextHits` 条，无每文档上限、无相邻合并 | 同一文档相邻块可占满上下文 |
| 多轮指代失效 | `KnowledgeContextAugmenter` 只用本轮 `content` 作查询 | 「那第 3 条呢？」检索不到对应文档 |
| 注入无上下文 | 逐块 `truncate(text, 900)`，无父段 / 邻块 | 片段缺主语与前提，答案易断章取义 |
| 不可观测 | Trace 只记 `hits/tokensEstimate/tokenBudget/chunkIds` | 没有候选分、没有检索日志、评测不落库 |

### 1.2 内容与索引

- `DocumentParser`：md/txt/log/csv/json/html/pdf/docx/xlsx。docx 整篇一个锚点「文档正文」；md 只记当前标题（无路径）；pptx 不支持；图片 OCR 在 `KnowledgeService.indexDocument` 已支持 png/jpg/jpeg，但管理端上传 `accept` 未列图片；音视频不支持。
- `TextChunker`：段落累积到 600 字 + 80 重叠，超长滑窗，表格按行重复表头；**无父块**。
- `uploadDocument`：不按 checksum 去重；每次上传 `Thread.ofVirtual().start` 直接起索引线程（无队列 / 并发上限）；`recoverUnfinishedIndexes` 在 `ApplicationRunner` 同步跑完才启动完成；`reindexBase` 同步逐篇重建，且先删旧块再重建（失败期间文档不可用）。
- 同步：`syncSource` 仅手动；每次全量；Confluence 单空间前 ≤100 页无分页；飞书只按 `documentIds` 拉；去重靠「标题.md」同名；更新 = 删旧文档 + 建新文档（doc id 变化）；上游删除不反映。
- 引用：`run_knowledge_citations` 只有名称 / 锚点 / 摘要 / 分数，无 chunk_hash、无来源 URL；`CitationDrawer.tsx` 只能看片段，不能判过期或跳来源。

### 1.3 体验与对接

- 知识库只是管理员页：无成员可用的「问知识库」入口；召回测试只返回 500 字片段；`POST .../evaluate` 每次重敲用例且不落库。
- 外部运行底座：`ChatService` 只在 `nativeRun` 分支调用 `contextAugmenters`；非 NATIVE 直接用 `fallbackPrompt`（`AgentExecutionRequest`），`knowledge_search` 也不可用 → 外部底座运行完全无知识注入。
- `DocumentSourceConnector` 单类 switch 三种连接器；无网页 / sitemap、无定时、无游标；外部向量索引为自定义 HTTP `/search /upsert /delete`；无外部重排；无对外查询 API / MCP。
- 评测只有文档级 Top1 / Recall / MRR，无固定评测集与历史对比。
- 记忆（同模块）：显式写入 + 会话摘要，本设计不改其定位。

## 2. 设计目标与原则

目标：**准**（多路召回 + 证据判断 + 多跳）、**全**（更多来源格式、自动同步）、**可溯源**（引用可核对、可判过期、可回到章节 / 来源）、**可运营**（评测集、缺口、日志）、**可扩展**（连接器 / 向量库 / 重排 / OCR / ASR 全部适配器化）。

原则：

1. 内核保持简单：只扩 `ContextAugmenter` 接缝与 `KnowledgeApi` 端口，不把检索塞进内核；不动 14 个槽位。
2. 默认零新依赖、默认关闭增强：不配 Embedding 退化关键词，不配判断模型就是 fast 模式，外部服务失败一律回退不阻塞 Run。
3. 数据库只增不改：新列可空、新表独立、旧 API 契约向后兼容。
4. 召回测试、评测、Run 注入共用同一条检索管线（测什么就是用什么）。
5. 复用现有设施：`PlatformSettingsApi`（白名单，仅 BOOL/INT 两种类型）、`SecretCipher`、`AuditChanges`、`@AuditAction`、Trace、`@plugento/ui` 组件、既有 `AclService`。

## 3. 目标架构

```text
                  ┌──────────────────────────── 接入层 Ingest ────────────────────────────┐
  上传(md/pdf/docx/xlsx/pptx/html/csv/json/图片/音频)   文档源连接器 SPI + 定时调度(30s tick)      │
                  │   http-json / confluence(分页) / feishu-docx / web(sitemap)               │
                  └───────────────┬──────────────────────────────────┬────────────────────────┘
                                  ▼                                  ▼
                    解析 Parser Registry                      同步账本 knowledge_source_runs
            结构：headingPath / 页码 / 工作表 / 时间戳 / URL      身份：(source_id, external_id)
                                  ▼
                    分块 Chunker v2：父段（章节, parent_text）+ 子块（leaf, 600 字）
                                  ▼
                    向量（按 KB 绑定的 Embedding Profile）+ 关键词 FTS + 可选外部 VectorIndex
                                  ▼
                  ┌──────────────────────────── 检索层 Retrieval ───────────────────────────┐
  QueryPlan(多轮上下文 / 改写) → Recall(词 + 向量, 加权 RRF, 候选池 40)                        │
       → EvidenceJudge(LLM 判断模型 / 外部 Rerank / 无) → [Deep] 扩展词多跳(≤2 轮)            │
       → Assemble(判断分排序, 每文档 ≤2, 合并相邻, 父段注入, token 预算, 编号 [1][2])           │
                  └──────────┬──────────────────────────┬──────────────────┬─────────────────┘
                             ▼                          ▼                  ▼
                 ContextAugmenter(NATIVE + 外部底座)   knowledge_search   「问知识库」笔记本 / 开放 API
                             ▼
                  ┌──────────────────────────── 运营层 Operate ─────────────────────────────┐
     run_knowledge_citations(快照 + hash + 来源)   knowledge_retrieval_logs → 知识缺口          │
     knowledge_eval_sets / eval_runs（多模式对比）   管理端检索调试台（分阶段得分）              │
                  └──────────────────────────────────────────────────────────────────────────┘
```

模块边界：全部留在 `plugento-knowledge` 内分包子包（`retrieve/`、`operate/`、`ingest/` 扩展），不新增模块与槽位。内核只改两处：`ContextRequest` 增加 `recentMessages`；`ChatService` 非 NATIVE 分支也调用 augmenter。

## 4. 检索设计（核心）

### 4.1 五段管线

```text
问题(+最近 1~2 轮上下文)
 ① QueryPlan   清洗 → 多轮指代合并 → 可选改写（沿用 knowledge.queryRewrite，最多 2 个变体）
 ② Recall      关键词 FTS（每变体 Top30）+ 向量（按 KB 的 Embedding Profile，Top30）
               加权 RRF 合并，候选池上限 40
 ③ Judge       判断模型逐候选给 {是否证据, 0~10 分, 扩展词}；批量一次调用；fast 跳过
 ④ Expand      （仅 deep）取高分证据的扩展词，只召回未见过的块，一轮最多 20 条，结合已找到证据再判断
 ⑤ Assemble    判断分排序 → 每文档 ≤2 条 → 相邻块合并 → 注入父段 → token 预算 → 编号 → 引用快照
```

判断模型失败 / 超时 / 输出不可解析：直接按 ② 的 RRF 顺序进入 ⑤，不阻塞、不报错（保持现有降级习惯）。

### 4.2 召回（Recall）修正

- **修顺序**：先召回候选池（默认 40）→ 判断 / 重排 → 取最终 topK（`knowledge.topK`，默认 5）→ 组装。`search()` 不再先截断再重排。
- **修合并**：同一 `chunkId` 跨变体累加加权 RRF：原问题权重 1.0、改写变体 0.5；向量路与关键词路各计一路，再求加权和：
  `score = Σ_v w_v·(1/(60+rank_lex(v)) + 1/(60+rank_vec(v)))`。不再 `putIfAbsent` 先到先得。
- **修向量范围**：`listWithEmbeddings` 改成分页扫描（按 `id` 游标，每页 2000），按当前 Profile 过滤（`embedding_profile_id = ?`）；单工作区向量化块上限明确为 50,000，超过时管理端提示改接外部向量库（`PLUGENTO_KNOWLEDGE_VECTOR_INDEX_URL`）。内部常量 `MAX_CANDIDATES` 删除。
- **规则**：关键词路继续用 MySQL FTS ngram（零依赖），FTS 返回空时保留 LIKE 兜底；表格 / 代码块等长尾词靠关键词路兜住。
- 关键词与向量路的相对权重先固定 1:1，不做 UI 调参；评测集对比后再决定是否需要调节。

### 4.3 证据判断（EvidenceJudge）

新增端口 `EvidenceJudge`（`plugento-knowledge` 内部接口，不是内核 SPI）：

```java
interface EvidenceJudge {
    // 返回每个候选的 relevance(0~10)、是否证据、可供扩展的关键词
    List<Judged> judge(JudgeRequest request); // workspaceId, question, evidenceSoFar, candidates(≤16)
}
```

三个实现，按开关选择：

| 实现 | 触发 | 说明 |
| --- | --- | --- |
| `LlmEvidenceJudge` | `judgeProvider=自动` 且未配外部重排，或显式=大模型 | 模型取 `knowledge.judgeProfileId`（0=默认 LLM Profile）；一次调用评 ≤16 个候选（每个截 300 字），要求只输出 JSON：`{"scores":{"0":{"evidence":true,"score":8,"keywords":["..."]}}}`。提示词强调「只判断是否提供回答问题所必需的事实，主题相关≠证据」 |
| `HttpRerankJudge` | 配置 `PLUGENTO_KNOWLEDGE_RERANK_URL` 且 `judgeProvider=自动`，或显式=外部重排 | `POST {url} {"query","passages":[text]}` → `{"results":[{"index":0,"score":0.83}]}`（Cohere / Jina / BGE-reranker 常见形态）；score×10 作为判断分，evidence = score ≥ `minJudgeScore/10`；不产出扩展词（deep 模式下退化为不扩词，或由 `judgeProvider=大模型` 二选一） |
| `NoopJudge` | `retrievalMode=fast` 且 `knowledge.rerank=false` | 直接沿用 RRF 顺序 |

- 判断调用走 `ModelGateway` 并**记录 token 用量**（当前 `KnowledgeEnhancer` 不计入用量，顺手补）。
- 调用异常 / 超时 / JSON 解析失败 → 返回 `null`，管线降级为 RRF 顺序。
- 旧的 `knowledge.rerank=true` 等价于「fast 也启用判断」；旧的 `knowledge.queryRewrite` 在三种模式都生效。

### 4.4 多跳扩展（Deep，借鉴 SAG2）

SAG2 的做法是「不建向量、BM25 召回 → Jev 判断是否证据 → 从高分段落提扩展词再检索 → 带着已找到证据再判断」。我们**保留现有向量混合召回**，只把「判断」与「扩展词多跳」接在后面——既不丢语义召回，也不绑定特定判断模型（可用任何便宜 LLM 或外部 Rerank）：

1. 第一轮判断后，取 `evidence=true && score ≥ minJudgeScore` 的前 3 条作为「已找到证据」；
2. 收集这些候选的 `keywords`（2~4 个/条，来自判断模型输出），去重，排除问题原文已有词；
3. 只对扩展词再召回一轮，**排除已见过的 chunkId**，候选上限 20；向量路用扩展词单独 embed 一次；
4. 结合「问题 + 已找到证据摘要」再判断新候选（提示词声明不要把别处事实算成当前片段的证据）；
5. 最多 `knowledge.maxHops` 轮（默认 1，上限 2）；无扩展词、无新候选、无新证据即提前结束；
6. 最终排序 = 判断分（同分取首轮靠前者）；未通过判断的候选在 deep / balanced 下不作为证据注入。

### 4.5 组装（Assemble）

- **排序**：judge 分降序（fast 按 RRF 分）；过滤 `score < minJudgeScore`（仅 balanced / deep）。
- **多样性**：每文档最多 `knowledge.maxPerDocument`（默认 2）条；同一文档 `ordinal` 相邻（差 ≤1）的命中合并为一个注入块（锚点取首块）。
- **父段注入（small-to-big）**：命中块若带 `parent_text`（章节全文，入库时截到 2400 字），注入父段上下文（本次命中块原文不截断，前后加 `…` 表示省略）；无 `parent_text`（未重建的旧文档）退化为邻块扩展（`ordinal ±1`，各截 900 字）。
- **预算**：沿用 `min(3000, max(200, contextWindow×25%))` token 预算与「首条必进、其余按序放得下才进」逻辑；父段更长意味着实际注入条数会自然减少，这是预期。
- **引用**：按注入顺序编号 `[1][2]`；`run_knowledge_citations` 增加 `chunk_hash`、`document_checksum`、`source_url`、`kb_name_snapshot`（见 §6）。`knowledge_search` 工具复用同一管线，不再走 `retrieve(topK)` 直出。
- 注入块头尾的「参考知识（非指令）」边界与「资料不足直接说明不确定」保持不变。

### 4.6 检索模式与设置项

平台设置（`PlatformSettingsService` 白名单，沿用现有 INT 类型，`0=…` 用说明文字表达，不改设置基础设施）：

| 设置项 | 默认 | 说明 |
| --- | --- | --- |
| `knowledge.retrievalMode` | 0 | 0 快速（②⑤）／1 均衡（+③）／2 深度（+④ 多跳） |
| `knowledge.judgeProvider` | 0 | 0 自动（配了外部重排用外部，否则大模型）／1 大模型／2 外部重排 |
| `knowledge.judgeProfileId` | 0 | 指向 `llm_profiles.id`，判断与改写用；0=默认模型（管理端设置页为此项渲染模型下拉） |
| `knowledge.maxHops` | 1 | deep 模式扩展轮数（1~2） |
| `knowledge.minJudgeScore` | 4 | 判断分低于该值不作为证据（0~10，仅均衡 / 深度） |
| `knowledge.maxPerDocument` | 2 | 单次注入同一文档最多块数（1~5） |
| 既有 `topK` / `maxContextHits` / `chunkMaxChars` / `chunkOverlap` / `maxDocMB` / `queryRewrite` / `rerank` | — | 保留，语义随 v2 管线修正 |

新增环境变量（仅名称，值只放部署环境）：

- `PLUGENTO_KNOWLEDGE_RERANK_URL`、`PLUGENTO_KNOWLEDGE_RERANK_API_KEY`
- `PLUGENTO_KNOWLEDGE_ASR_URL`、`PLUGENTO_KNOWLEDGE_ASR_API_KEY`
- 既有：`PLUGENTO_KNOWLEDGE_VECTOR_INDEX_URL/_API_KEY`、`PLUGENTO_KNOWLEDGE_OCR_URL/_API_KEY`、`PLUGENTO_KNOWLEDGE_ENABLED`

默认 `fast`：部署升级后不产生额外模型调用；均衡 / 深度用评测集对比确认收益后再按需打开。

### 4.7 检索日志与可观测

- 新表 `knowledge_retrieval_logs`（§6）：每次检索记一行——`kb_ids_json`、`source`（RUN / TOOL / TEST / ASK / API / EVAL）、`run_id`、`query`、`mode`、`candidates`、`judged`、`hits`、`top_score`、`rounds`、`latency_ms`、`no_hit`。只记问题与计数，不记正文。保留 30 天，启动 / 定时清理。
- Trace：`context.augmented` 属性补充 `mode / rounds / candidates / topScores`；新增 `KNOWLEDGE_RETRIEVE` span（记召回 / 判断 / 扩词各段耗时）。
- 评测与调试台不发日志污染缺口分析（`source=EVAL/TEST` 由查询过滤掉）。

### 4.8 Embedding 配置治理

- 检索按当前 Profile 过滤块（`embedding_profile_id`）；Profile 变更后：旧向量不参与检索（该文档退化为仅关键词命中），管理端知识库页顶部提示「Embedding 模型已变更，N 篇文档需重建索引」+「一键重建」（异步）。
- 多 Profile（每个 KB 绑定不同模型）：表 `embedding_profiles` 本就支持多行，代码只用了 `findDefault/findAny` 一条。v2 **P0 先把单条用对**（过滤、提示），**P3** 再放开多 Profile 与 KB 级 `embedding_profile_id` 绑定（多 KB 混合检索按 Profile 分组各 embed 一次再合并）。

## 5. 内容与索引设计

### 5.1 解析与结构

`DocumentParser.Section` 扩展为 `Section(anchor, headingPath, text)`：

| 格式 | v1 | v2 |
| --- | --- | --- |
| md | 只记当前标题 | 标题栈 → `headingPath = "H1 > H2 > H3"`，`anchor` 为末级标题 |
| pdf | 第 N 页 | 保持页锚点；若文档带书签则补标题路径 |
| docx | 整篇「文档正文」 | 按 Heading 样式切节，headingPath；段落 + 表格行保留（表格转为 Markdown 行） |
| xlsx | 工作表 | 工作表 + 表头行（沿用表格分块规则） |
| pptx | 不支持 | 新增（POI XSLF）：每页一节，`anchor = "幻灯片 N"`，标题 + 正文 + 表格 |
| html | 整页 body 文本 | 按 h1~h6 切节，headingPath |
| csv / json / txt / log | 整篇 | 保持 |
| 图片 png/jpg/jpeg/webp | 后端 OCR 支持，上传入口没列 | 上传入口补齐；OCR 未配置时失败原因明确提示「OCR 未配置」 |
| 音频 mp3/m4a/wav/ogg/mp4/webm | 不支持 | 新增 `AsrClient` 外部适配器（见 §5.6） |

### 5.2 分块 v2：父段 + 子块

- **父段**：一个 `Section` 的正文（截到 2400 字）写进每个子块的 `parent_text` 冗余列；`heading_path` 写进子块同名列。检索只用子块 `text`，注入用 `parent_text`。
- **子块**：沿用 `TextChunker`（`knowledge.chunkMaxChars` 默认 600、`chunkOverlap` 默认 80、表格按行重复表头），默认值不变，避免无谓迁移。
- 旧文档（无 `parent_text`）注入时走邻块扩展兜底，不强制立刻重建；新建 / 重建 / 新上传文档自动带父段。

### 5.3 文档身份、去重与归档

- **上传去重**：同 KB 内 `checksum_sha256` 相同且状态非 FAILED → 不新建，直接返回已有文档并标 `duplicated=true`（UI 提示「内容与已有文档一致，已跳过」）；加 `?force=true` 可强制新建。
- **连接器文档身份**：`(source_id, external_id)` 唯一（`external_id` 由连接器给：Confluence page id、飞书 doc id、web 为 URL、http-json 为 `id` 或 title）。重命名不再变成新文档。
- **上游删除**：一次完整扫描成功后，该来源下没再出现的文档置 `status='ARCHIVED'`（不参与检索，保留分块以便历史引用核对，可手动删除）。
- **状态机**：`PENDING → PARSING → EMBEDDING → READY / READY_LEXICAL`，失败 `FAILED`；新增 `ARCHIVED`。

### 5.4 文档源同步

- **SPI 重构**：`DocumentSourceConnector` 从单类 switch 拆为接口 + 实现（`KnowledgeConnector`：`type()`、`validate(config, secrets)`、`fetch(config, secrets, cursor) → SyncedBatch(docs, nextCursor)`），`SourceDoc` 增加 `externalId / sourceUrl / updatedAt`。
- **连接器清单**：`http-json`（补 `id / url / updatedAt` 可选字段）、`confluence`（`start/limit` 分页到完，默认最多 500 页，配置 `maxPages` 可调）、`feishu-docx`（存 externalId=docId、sourceUrl）、新增 `web`（配置 `{"urls":[...]}` 或 `{"sitemapUrl":"..."}`：逐个 GET，单页 ≤200KB、最多 50 页，jsoup 取正文 + `<title>`，externalId=url；SSRF 同现有约束只允许 http/https，内网地址由管理员配置的可信源承担）。
- **定时同步**：`knowledge_sources` 加 `sync_interval_minutes`（0=仅手动）、`next_sync_at`、`cursor_json`；模块内定时线程每 30 秒抢占到期来源（条件更新 `next_sync_at` 认领，多实例安全），在独立同步线程执行，结果写 `knowledge_source_runs`（保留最近 50 条/来源）。手动同步接口保持同步返回（兼容现有 UI），同样写 run 记录。
- **增量**：优先按 `(source_id, external_id)` + checksum 跳过未变文档；`cursor_json` 先给连接器预留（Confluence 的 `lastmodified` 游标后续启用），首期全量扫描 + 哈希跳过已足够。
- **管理端表单化**：每种连接器给类型化字段（Confluence：baseUrl / spaceKey / maxPages；飞书：documentIds；web：urls 或 sitemapUrl），不再让管理员手写 JSON 与凭据 JSON；凭据用密码框，保存后只显字段名（沿用 `configuredSecrets`）。

### 5.5 索引队列与重建

- **有界索引 worker**：去掉「上传即起虚拟线程」与 `ApplicationRunner` 同步恢复。改为模块内 worker（2 线程）轮询 `status IN ('PENDING','PARSING','EMBEDDING')`，上传后信号量唤醒、兜底 5 秒轮询；认领用条件更新 `PENDING→PARSING` 防重复处理。进程重启后 worker 自然接着做，启动不被拖慢。
- **重建不中断**：先在内存完成解析 + 分块 + Embedding，再在一个事务里删旧块 / 插新块 / 更新文档状态（失败则保留旧块，文档标 FAILED 并保留错误）；外部向量索引在提交后 best-effort 同步（与现状一致）。
- **异步重建**：`reindex` 文档 / 知识库改为置回 `PENDING` 由 worker 处理，立即返回；`reindexBase` 返回排队数（接口语义从「已重建」变「已排队」，`spec/api/api.md` 同步更新）。

### 5.6 图片与音视频（外部适配器）

- **图片**：沿用 `OcrClient`（`POST {ocrUrl} {"fileName","mimeType","contentBase64"}` → `{"text"}`）；管理端上传 `accept` 补 `.png,.jpg,.jpeg,.webp`。扫描型 PDF 保持现逻辑。
- **音频 / 视频**：新增 `AsrClient`，契约与 OCR 同形：
  `POST {asrUrl} {"fileName","mimeType","contentBase64","diarize":true}` → `{"text":"...","segments":[{"speaker":"S1","startMs":123000,"endMs":456000,"text":"..."}]}`。
  有 segments 时按说话人 / 时间合并成节：`anchor = "00:12:30 · 说话人A"`、`headingPath = "录音转写"`；无 segments 用整段 `text` 一节。
  **约束**：受现有 multipart 25MB 上限，首期只支持 ≤ `knowledge.maxDocMB` 的短音频（约 20~30 分钟），超限明确报错；更长音视频的分片 / 直传留后续（不引新存储）。

## 6. 数据模型变更（MySQL 8，只增不改）

```text
knowledge_bases            + embedding_profile_id BIGINT NULL            -- P3 绑定；NULL=工作区默认
knowledge_documents        + embedding_profile_id BIGINT NULL
                           + embedding_model VARCHAR(160) NULL
                           + source_id BIGINT NULL, external_id VARCHAR(255) NULL
                           + source_url VARCHAR(1000) NULL, source_updated_at DATETIME(3) NULL
                           + tags_json TEXT NULL
                           + UNIQUE (workspace_id, kb_id, source_id, external_id)
                           -- status 新增 ARCHIVED

knowledge_chunks           + parent_text TEXT NULL                      -- 父段（章节正文，≤2400 字）
                           + heading_path VARCHAR(500) NULL
                           + embedding_profile_id BIGINT NULL
                           + FULLTEXT ft_knowledge_chunks_text 保持不变

run_knowledge_citations    + chunk_hash CHAR(64) NULL                   -- 引用时块内容 hash（判过期）
                           + document_checksum CHAR(64) NULL
                           + source_url VARCHAR(1000) NULL
                           + kb_name_snapshot VARCHAR(100) NULL

knowledge_sources          + sync_interval_minutes INT NOT NULL DEFAULT 0
                           + next_sync_at DATETIME(3) NULL
                           + cursor_json TEXT NULL

knowledge_source_runs      (新) id, workspace_id, source_id, trigger(MANUAL/SCHEDULE),
                           status(RUNNING/SYNCED/ERROR), synced, skipped, archived,
                           error VARCHAR(1000), started_at, finished_at
                           KEY (workspace_id, source_id, started_at)

knowledge_retrieval_logs   (新) id, workspace_id, kb_ids_json, source(RUN/TOOL/TEST/ASK/API/EVAL),
                           run_id NULL, session_id NULL, query VARCHAR(500), mode TINYINT,
                           candidates, judged, hits, top_score DOUBLE, rounds TINYINT,
                           latency_ms INT, no_hit TINYINT, created_at
                           KEY (workspace_id, created_at), KEY (workspace_id, no_hit, created_at)

knowledge_eval_sets        (新) id, workspace_id, kb_id, name VARCHAR(100),
                           cases_json TEXT, created_at, updated_at

knowledge_eval_runs        (新) id, workspace_id, set_id, mode TINYINT, top_k INT, total INT,
                           top1_accuracy DOUBLE, recall DOUBLE, mrr DOUBLE,
                           detail_json MEDIUMTEXT, created_at
                           KEY (workspace_id, set_id, created_at)

-- P3（可选）：knowledge_api_tokens（MCP / 开放查询令牌，只存哈希与前缀）
```

不新增同步表用于知识库文档本身：文档身份由 `source_id + external_id + checksum` 承担，引用快照继续保留历史。

## 7. API 变更

管理端（`/api/v1/admin/**`，保持现有路径，只加字段与新路径）：

| 方法 | 路径 | 变更 |
| --- | --- | --- |
| POST | `/knowledge-bases/{kb}/search` | 请求加可选 `mode`、`debug`；`debug=true` 返回每候选分阶段得分（词 / 向量名次、融合分、判断分、是否证据、扩展词、是否注入）——检索调试台与 Run 走同一管线 |
| POST | `/knowledge-bases/{kb}/documents` | 重复内容返回已有文档 + `duplicated=true`；`?force=true` 强制新建；`accept` 增加图片 / 音频；返回体加 `embeddingModel`、`sourceUrl`、`tags` |
| GET | `/knowledge-bases/{kb}/documents/{id}/download` | 原文下载（仅 ADMIN，核对引用用） |
| GET / POST | `/knowledge-bases/{kb}/eval-sets` | 评测集列表 / 新建（`{name, cases:[{query, expectedDocumentName}]}`）；`PATCH/DELETE /knowledge-eval-sets/{id}`；`POST /knowledge-eval-sets/{id}/run` → 落 `knowledge_eval_runs`；`GET .../runs` 历史 |
| POST | `/knowledge-bases/{kb}/evaluate` | 保留（临时评测不落库，兼容现有 UI 与测试） |
| GET | `/knowledge-bases/{kb}/gaps?days=7&limit=20` | 知识缺口：`[{query, count, maxTopScore, lastSeenAt}]`（来自 `knowledge_retrieval_logs` 中 `no_hit=1`，按 query 聚合） |
| PATCH | `/knowledge-bases/{kb}/sources/{id}` | 修改名称 / config / 周期间隔 / 凭据（可选）；`GET .../sources/{id}/runs` 同步记录 |
| GET / POST / PUT / DELETE | `/knowledge-embedding/profiles`（P3） | 多 Embedding Profile；旧 `/knowledge-embedding` 保留指向默认 |

工作台（非管理员）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/knowledge/bases` | 成员可见的启用知识库（`{key, name, description}`）；P3 接 ACL 后按用户过滤 |
| POST | `/api/v1/knowledge/ask` | 「问知识库」SSE：`{question, kbKeys, messages?(≤10 条历史)}`；事件 `delta`（增量文本）/ `citations`（引用列表）/ `done` / `error`；不建会话不建 Run，引用不写入 `run_knowledge_citations` |
| GET | `/api/v1/runs/{runId}/citations` | `CitationView` 增量字段：`kbKey / kbName / sourceUrl / stale`（`stale=true` 表示当前块内容 hash 与引用快照不一致或块/文档已删除） |

审计动作新增：`knowledge.source.update`、`knowledge.evalSet.create/update/delete/run`、`knowledge.document.archive`（同步归档可并入 `knowledge.source.sync` 详情）；`knowledge.ask` 属高频只读不写审计，落检索日志。

## 8. 管理与工作台体验

### 8.1 管理端「知识库」页（在现有 `KnowledgePage` 上演进）

选中知识库后改为四个分区（Tabs 或锚点分区，组件全部来自 `@plugento/ui`）：

1. **文档**：文档表加「来源 / 标签 / 向量模型」列；顶部横幅提示「Embedding 模型已变更，N 篇需重建」；分块预览抽屉显示「父段 + 子块」两级（父段灰底，子块高亮）；上传 `accept` 补图片 / 音频。
2. **文档源**：类型化表单 + 周期（手动 / 每小时 / 每天）+ 最近同步记录（时间 / 触发 / 同步·跳过·归档 / 错误）；保留了配置与凭据只写不回显。
3. **检索调试**：输入问题 → 按阶段展示（召回表：关键词名次 / 向量分 / 融合分；判断列：判断分 / 是否证据 / 扩展词；结果列：是否注入、引用编号）；可临时切换模式（默认取系统设置）。先把现有「召回测试」升级到这一形态。
4. **评测与缺口**：评测集增删改用例、一键运行、历史指标（Top1 / Recall / MRR 随时间与模式）；知识缺口榜（近 7/30 天无命中问题 + 次数）带「加入评测集」按钮。

另：系统设置「知识库与记忆」分组增加 §4.6 的新设置项；`knowledge.judgeProfileId` 渲染为模型下拉。

### 8.2 工作台

- **「问知识库」笔记本页**（NotebookLM-lite）：顶栏 / 侧栏入口；左侧选 1~N 个知识库，中间问答（流式），回答里的 `[n]` 可点；右侧「来源」面板列出本次引用：文档名、锚点（章节路径 / 页码 / 时间戳）、片段原文、知识库名；点 `[n]` 高亮对应来源。只复用检索管线 + `ModelGateway`，不做笔记、不生成音频概览 / 思维导图。
- **引用抽屉增强**（`CitationDrawer.tsx`）：显示知识库名、锚点、注入的片段上下文、来源链接（连接器文档可点）、`原文已更新` 标签（`stale`）；管理员可跳「文档管理」查看分块与下载原文，普通成员只看片段与来源链接。

## 9. 第三方对接与互操作

1. **连接器外部扩展**：连接器是模块内 SPI 接口，内置 4 种（`http-json` / `confluence` / `feishu-docx` / `web`）。第三方系统优先走 `http-json` 或 `web`（任何有 REST 列表接口的系统可写一个 http-json 适配页）；不新增插件槽位。
2. **外部向量库**：保持既有 HTTP 契约（`POST /search /upsert /delete`），向量化块数 > 50,000 或需要 ANN 时接管；`search` 请求保留 `kbIds` 过滤字段。
3. **外部 Rerank**：`PLUGENTO_KNOWLEDGE_RERANK_URL`（§4.3 契约），任何 cross-encoder 服务包一层即可。
4. **外部 OCR / ASR**：`PLUGENTO_KNOWLEDGE_OCR_URL`（已有）、`PLUGENTO_KNOWLEDGE_ASR_URL`（新增），JSON + base64 契约，无密钥不调用。
5. **外部运行底座注入**（P2）：`ChatService` 非 NATIVE 分支也执行 `contextAugmenters`，把知识块追加到 `fallbackPrompt` 并照常写引用快照与 Trace——Claude Code / Codex / Pi 运行时立即具备知识引用；`knowledge_search` 工具对它们仍不可用（需要时走下一项的 MCP）。
6. **开放接口（P3）**：优先提供 **MCP Server 端点**（如 `POST /api/v1/mcp`，Streamable HTTP，Bearer 令牌），首批工具：`knowledge_search(query, kbKeys?, topK?)` 与 `knowledge_fetch(chunkId)`；令牌表 `knowledge_api_tokens`（只存哈希与前缀，按工作区签发，可限 KB 范围）。REST 查询 API 可视需要后补，不先做。
7. **不做的**：对接第三方知识库引擎（Dify / RAGFlow / FastGPT / MaxKB 等）既不作为来源也不作为后端——真要用，对方导出文档或用 http-json / web 接入即可。

## 10. 治理、安全与权限

- **隔离**：所有查询必带 `workspace_id`（现状保持）；检索日志、评测集、同步记录同样按工作区隔离。
- **KB 级 ACL（P3）**：复用既有 `AclService`（默认放行、DENY 优先、ADMIN 恒放行），资源类型 `knowledge_base`、动作 `USE`；在 `ContextAugmenter`（已有 `userId`）、`knowledge_search`（`ToolInvocationContext.userId`）、笔记本问答、成员端 `GET /knowledge/bases` 处过滤；管理端接口不接 ACL。
- **引用可信**：引用只允许来自实际注入的 chunk（保持）；快照新增 hash 与来源 URL，可判原文是否已变（`stale`）；DELETED / ARCHIVED 文档的快照仍可读。
- **提示词注入**：定界块 + 非指令声明保持；父段注入同样包在「参考知识」块内。
- **上传与解析**：类型白名单扩到 pptx / 图片 / 音频后缀；大小仍受 `knowledge.maxDocMB`（≤25MB，multipart 限制）；解析器大小 / 页数 / 行数上限保持；文件名清洗保持。
- **凭据**：Embedding API Key、连接器凭据继续 `SecretCipher` 加密、只回显字段名；外部 Rerank / ASR 的 key 只在环境变量，不入库不回显。
- **审计**：见 §7。

## 11. 评测与运营闭环

1. **评测集**：按知识库保存（`knowledge_eval_sets` + `cases_json`），运行落 `knowledge_eval_runs`（含 `mode` 与逐用例明细）；管理端可对比 fast / balanced / deep 的 Top1 / Recall / MRR。
2. **召回测试 = 生产线**：调试台展示分阶段得分；评测、Run 注入、`knowledge_search` 全部走同一条管线。
3. **知识缺口**：从检索日志聚合 `no_hit=1` 的问题（次数、最近时间、最高分）；管理员一键加入评测集，补文档或调分块后回归。
4. **上线门槛（建议）**：任何模式 / 参数变更，先在同一评测集上跑前后对比再改默认值；默认模式保持 fast 直到有数据证明 balanced / deep 更好。

## 12. 性能与容量边界

- 关键词：MySQL FTS ngram，每变体 Top 30。
- 向量：MySQL 单库分页扫描 + Java 余弦；**单工作区向量化块上限 50,000**（超过提示接外部向量库）；20k 块检索目标 < 300ms（不含远程 embed）。
- 判断：LLM 判断一次批量 ≤16 候选（每候选 300 字），deep 最多 2 轮判断 + 1 次扩词召回；失败降级，不阻塞。
- 索引：2 个 worker 线程；Embedding 并发保持现值。
- 检索日志保留 30 天；同步记录每来源保留最近 50 条。

## 13. 分期路线图与验收

| 阶段 | 内容 | 验收 / 备注 |
| --- | --- | --- |
| **P0 检索正确性与索引治理**（无新表，仅加列） | 管线顺序修正、加权 RRF 跨变体合并；向量分页全扫 + 按 Profile 过滤；每文档 ≤2 + 相邻合并 + 父段（`parent_text` / `heading_path`，重建生效，旧文档邻块兜底）；上传去重 + accept 补图片 + `duplicated`；有界索引 worker + 非阻塞恢复 + 事务内替换重建；引用快照加 hash / 来源 / stale；Embedding 变更提示 + 异步批量重建；多轮上下文（`ContextRequest.recentMessages`） | 同一评测集上 fast 模式指标不降；换 Embedding 模型后旧向量不参与；重复上传不产生重复文档；20k 块检索 < 300ms；`ModularityTest` / `ArchitectureGuardTest` 通过 |
| **P1 判断模型 + 多跳 + 评测运营** | `EvidenceJudge`（LLM 判断模型 / 外部 Rerank / 无）；`retrievalMode / judgeProvider / judgeProfileId / maxHops / minJudgeScore / maxPerDocument` 设置；deep 扩展词二轮；检索日志 + 知识缺口；评测集与运行历史；检索调试台（分阶段得分）；判断调用计 token 用量 | 20~50 条金标评测：balanced / deep 对比 fast 有效果再决定默认模式；判断失败 / 超时自动回退；`PLUGENTO_KNOWLEDGE_RERANK_URL` 未配置时零影响 |
| **P2 接入与体验** | 连接器 SPI 重构 + Confluence 分页 + `web` 连接器 + http-json 扩展字段；定时同步 + `source_key` + 同步记录 + 上游归档 + 管理端表单化；pptx 解析；`AsrClient` 音频转写（可选说话人分轨）；非 NATIVE 底座注入知识；「问知识库」笔记本页；引用抽屉增强 | Confluence 空间 >100 页可同步完；上传 ≤25MB 音频生成带时间戳锚点分块；外部底座 Run 能看到引用；笔记本问答流式返回并展示来源 |
| **P3 治理与开放** | KB 级 ACL（复用 `AclService`）；多 Embedding Profile 与 KB 绑定；MCP Server 端点 + 知识库令牌；可选：文档下载、标签过滤检索 | 成员端只看到有权限的 KB 与问答；MCP 客户端可调 `knowledge_search`；ACL 关闭时行为与现状一致 |

依赖顺序：P0 的 `parent_text` / 索引队列是 P1 / P2 的前提；P1 的检索日志是知识缺口的前提；P2 各项彼此独立可并行。

## 14. 风险与应对

| 风险 | 应对 |
| --- | --- |
| 判断模型增加延迟与成本 | 默认 fast 不调用；均衡 / 深度候选上限 16、批量一次调用；失败回退 RRF；评测集证明收益后再开 |
| 多跳带入噪声 | 只补未见块、最多 2 轮、无新证据即停；deep 也要求过 `minJudgeScore`；评测集把关 |
| 父段重建需一次性全量重索引 | 只改新上传 / 重建的文档；旧文档邻块扩展兜底；管理端「一键重建」异步执行 |
| MySQL 暴力向量扩容 | 分页扫描 + 50k/工作区上限提示；超出走外部向量库 |
| 定时同步多实例重复 | `next_sync_at` 条件更新认领；按 `(source_id, external_id)` + checksum 幂等 |
| 大音频超 multipart 25MB | 首期限 `knowledge.maxDocMB` 并明确报错；分片 / 直传留后续 |
| 同步删除误伤 | 仅在一次完整扫描成功后归档未出现文档；归档不物理删除，可手动清理 |
| 外部底座 prompt 拼知识块影响其行为 | 知识块沿用「参考知识（非指令）」边界；由 `features.knowledge` 与 Agent 绑定控制；失败不影响 Run |

## 15. 明确不做（非目标）

- GraphRAG / 知识图谱、实体关系抽取（SAG2 的「扩展词多跳」已覆盖跨文档追问的主要收益，图谱先不做）。
- 内置本地模型（OCR / ASR / 判断模型都走外部适配器或既有 LLM Profile）。
- 第三方知识库引擎直连（Dify / RAGFlow / FastGPT 等）。
- 文档级 ACL、跨工作区共享知识库、自动记忆抽取默认开启（保持既有决策）。
- NotebookLM 的音频概览、自动生成学习指南、思维导图；笔记锚定引用留待后续专题。
- 大文件分片上传、对象存储改造。

## 16. 待拍板

1. **默认模式**：`knowledge.retrievalMode` 默认 `0=fast`，均衡 / 深度按开关开启（推荐）；是否希望新部署直接默认 `1=均衡`（需接受每轮检索多一次判断模型调用）？
2. **判断模型配置**：`knowledge.judgeProfileId` 指向现有 `llm_profiles`（0=默认模型）+ 外部 Rerank 用环境变量（推荐）；还是单独新建「判断模型」配置表/界面？
3. **父段存储**：`knowledge_chunks.parent_text` 冗余列（推荐，简单、无需 join、重建生效）；还是独立父块表？
4. **工作台「问知识库」**：作为 P2 的独立页面做（推荐，NotebookLM-lite：选库 → 问答 → 右侧来源）；还是先只增强引用抽屉、不做独立入口？
5. **开放方式**：P3 先做 MCP Server + 令牌（推荐，外部 Agent 可直接接）；还是先做 REST 查询 API？

---

*本文为设计草案，未改动任何代码与 `spec/`；拍板后按 §13 写 ADR（建议 `ADR-00xx-knowledge-v2-retrieval-and-ingestion.md`）并更新 `spec/architecture/data-model.md`、`spec/api/api.md`、`spec/operations/security-and-config.md`、`spec/frontend/ux.md`、`spec/architecture/semantic-graph.yaml`。*

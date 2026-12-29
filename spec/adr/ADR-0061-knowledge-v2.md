# ADR-0061 · 知识库 v2：证据判断 / 多跳检索、父段上下文、连接器与定时同步、运营闭环与访问令牌

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.4`；§7 工作台独立「问知识库」页面入口已按 [ADR-0062](ADR-0062-knowledge-bound-to-agent.md) 移除，接口保留）
- 日期：2026-12-29
- 相关：[data-model](../architecture/data-model.md)、[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[ux](../frontend/ux.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)、[ADR-0040](ADR-0040-knowledge-phase3.md)、[ADR-0048](ADR-0048-knowledge-enterprise-connectors.md)
- 设计草案：`.agent/topics/knowledge-v2-design.md`

## 背景

rc.2–rc.4 的知识库能跑通「上传 → 解析 → 关键词+向量 RRF → 注入 → 引用」，但存在结构性问题：

1. 检索管线先截断到 `topK` 再重排、跨查询变体合并先到先得、向量候选写死 2000 条且无排序、换 Embedding 模型后旧向量仍参与余弦、无证据判断 / 多跳 / 每文档上限，多轮指代只用本轮问题。
2. 分块没有父段与标题路径，注入孤立小块；docx 无标题锚点、pptx 不支持、图片 OCR 前端不可选、无音频转写；上传无去重、索引用裸虚拟线程、启动同步恢复、重建先删旧块。
3. 评测不落库、无检索日志与知识缺口；文档源只能手动全量、无文档身份、无同步记录、上游删除不反映；外部运行底座拿不到知识注入；工作台没有「问知识库」入口；引用快照不存内容 hash 与来源。
4. 只有一个 Embedding 配置、无知识库级 ACL、无对外查询 / MCP 入口。

## 决策

### 1. 检索管线 v2（`RetrievalPipeline`）

- 顺序固定为 **QueryPlan → Recall → EvidenceJudge →（深度模式）多跳扩展 → Assemble**：候选池 40（关键词 + 向量各 30/变体），再判断 / 重排，最后取 `topK` 并应用每文档上限（`knowledge.maxPerDocument`，默认 2）与上下文组装。
- 召回融合改为**加权 RRF 跨变体累加**：原问题 1.0、改写变体 0.5（`knowledge.queryRewrite`）、最近 1~2 轮上下文变体 0.6（`ContextRequest.recentTurns`）。
- 向量召回按 Embedding Profile 过滤（`knowledge_chunks.embedding_profile_id = ?`，兼容升级前 `embedding_model` 相同的遗留向量），分页扫描整库（每页 2000），单工作区上限 50,000 向量化块，超出提示接外部向量库。
- 新增 `EvidenceJudge` 端口（`knowledge/retrieve`）：`DefaultEvidenceJudge` 支持 **大模型判断**（批量 ≤16 候选、一次调用只输出 JSON `{"0":{"score":8,"keywords":[...]}}`，模型取 `knowledge.judgeProfileId`，0=默认 LLM Profile）与 **外部 Rerank HTTP**（`PLUGENTO_KNOWLEDGE_RERANK_URL`：`POST {query,passages}` → `{results:[{index,score}]}` 或 `{data:[{index,relevance_score}]}`）；失败返回 null 回退 RRF 顺序。
- 新增设置（沿用平台设置 INT 类型白名单）：`knowledge.retrievalMode`（0 快速 / 1 均衡 / 2 深度，默认 0）、`knowledge.judgeProvider`（0 自动 / 1 大模型 / 2 外部重排）、`knowledge.judgeProfileId`、`knowledge.maxHops`（1~2，默认 1）、`knowledge.minJudgeScore`（0~10，默认 4）、`knowledge.maxPerDocument`（1~5，默认 2）。旧 `knowledge.rerank=true` 等价于快速模式也启用判断；`knowledge.queryRewrite` 三种模式都生效。
- 深度模式借鉴 SAG2：第一轮判断的高分证据提取扩展词（排除问题已有词）→ 仅召回未见过的块（≤20）→ 结合已找到证据再判断；最多 `maxHops` 轮，无扩展词 / 无新证据即停。
- 注入上下文：命中块带 `parent_text`（章节正文 ≤2400 字）时注入父段（截到 1800 字）；旧文档（无父段）退化为邻块（ordinal ±1）合并。注入格式、预算（`min(3000, 25% 窗口)`）与「参考知识（非指令）」边界不变。

### 2. 分块与解析

- `DocumentParser.Section` 增加 `headingPath`：Markdown / HTML 维护标题栈（`H1 > H2`），docx 按 Heading / 标题样式切节，PDF 保持页码，xlsx 工作表，新增 pptx（每页一节，`幻灯片 N`）。
- `TextChunker.Chunk` 增加 `headingPath` 与 `parentText`（章节正文上限 2400 字）；`knowledge_chunks` 加 `parent_text`、`heading_path`、`embedding_profile_id`。
- 支持图片（png/jpg/jpeg/webp，走 `OcrClient`）与音频（mp3/m4a/wav/ogg/mp4/webm，走新增 `AsrClient`：`PLUGENTO_KNOWLEDGE_ASR_URL`，`POST {fileName,mimeType,contentBase64,diarize:true}` → `{text, segments:[{speaker,startMs,endMs,text}]}`，按说话人 / 时长合并为带时间戳锚点的节）。受 multipart 25MB 限制，首期限 `knowledge.maxDocMB`。
- 上传去重：同知识库 checksum 相同且非 FAILED 返回已有文档并标 `duplicated=true`（`?force=true` 强制新建）；文档标签 `tags_json`（`PATCH .../documents/{id}`）；管理员原文下载 `GET .../documents/{id}/download`。

### 3. 索引队列与重建

- 新增 `KnowledgeIndexWorker`（单线程轮询 + 上传信号唤醒，`claimForIndex` 条件更新认领，PARSING/EMBEDDING 超过 5 分钟未更新可被重新认领）替代「上传即起虚拟线程」与启动时 `ApplicationRunner` 同步恢复。
- 重建改为异步：`reindex` 置回 `PENDING` 立即返回；索引先完成解析 / 分块 / 向量化，再在 `KnowledgeChunkStore.replaceChunks` 事务里删旧块 / 插新块 / 更新文档状态，失败保留旧块。重建期间检索状态过滤包含 `PARSING`/`EMBEDDING`，旧分块继续可检。
- `knowledge_documents` 记录 `embedding_profile_id` / `embedding_model`；Embedding 变更后旧向量不参与检索，管理端提示「需重建」。

### 4. 文档源：连接器 SPI、定时同步、身份与归档

- `KnowledgeConnector` SPI（`knowledge/connectors`）：内置 `http-json`、`confluence`（`start/limit` 分页，`maxPages` 默认 10 即最多 500 页，截断时不做归档）、`feishu-docx`、新增 `web`（`urls` 或 `sitemapUrl`，单页 ≤200KB、最多 50 页）；`DocumentSourceConnector` 保留旧静态 / 实例方法作门面。
- `knowledge_sources` 加 `sync_interval_minutes`（0=仅手动）、`next_sync_at`、`cursor_json`；`KnowledgeSyncWorker` 每 30 秒检查到期来源，用 `next_sync_at` 条件更新认领（多实例安全），独立同步线程执行；`POST .../sync` 手动同步保持同步返回。
- 新表 `knowledge_source_runs` 记录每次同步（MANUAL/SCHEDULE、SYNCED/ERROR、synced/skipped/archived、错误），每来源保留最近 50 条。
- 文档身份 `(source_id, external_id)` 唯一（`knowledge_documents.source_id/external_id/source_url/source_updated_at`）；内容未变跳过并补写身份（兼容旧同名文档）；一次完整扫描成功后未再出现的来源文档置 `status='ARCHIVED'`（不参与检索、保留分块供历史引用核对）。
- 新增 `PATCH .../sources/{id}`（名称 / 配置 / 凭据 / 周期）与 `GET .../sources/{id}/runs`。

### 5. 运营闭环：检索日志、评测集、知识缺口、调试台

- 新表 `knowledge_retrieval_logs`：每次检索记 `kb_ids_json、source（RUN/TOOL/TEST/ASK/API/EVAL）、run_id、session_id、query、mode、candidates、judged、hits、top_score、rounds、latency_ms、no_hit`，保留 30 天（`KnowledgeSyncWorker` 定时清理）。
- 新表 `knowledge_eval_sets`（名称 + `cases_json`）与 `knowledge_eval_runs`（mode、topK、total、指标与逐用例明细 JSON），每评测集保留最近 50 次；`GET .../gaps?days=&limit=` 按 `JSON_OVERLAPS(kb_ids_json, JSON_ARRAY(kbId))` 聚合无命中问题（排除 EVAL/TEST）。
- `POST .../search` 支持 `mode` 与 `debug:true`：返回 `SearchDebugView{mode,rounds,candidateCount,judgedCount,latencyMs,variants,hops,candidates[]}`（每候选词 / 向量名次、融合分、判断分、最终名次、是否注入）；召回测试、评测、Run 注入、`knowledge_search` 工具与 MCP 共用同一管线。

### 6. 引用可信

- `run_knowledge_citations` 加 `kb_name_snapshot`、`source_url`、`chunk_hash`、`document_checksum`；`GET /runs/{runId}/citations` 返回 `kbName/sourceUrl/stale`（`stale=true` 表示当前块内容 hash 与快照不一致或块已删除）。

### 7. 外部运行底座注入与工作台「问知识库」

- `ChatService` 非 NATIVE 分支同样执行 `ContextAugmenter`，将知识 / 记忆上下文块追加到 `fallbackPrompt` 并照常写引用与 Trace（外部底座 Run 不再缺知识注入）；`ContextRequest` 新增 `recentTurns`（最近 ≤4 条历史文本，每条截 300 字）。
- 新端口 `KnowledgeAskApi` + `KnowledgeAskController`：`GET /api/v1/knowledge/bases`（成员可见启用知识库）、`POST /api/v1/knowledge/ask`（SSE：`delta` → `{text}`、`citations` → `{citations}`、`done`、`error`；不建会话不建 Run，检索记 `source=ASK`）；工作台新增 `/knowledge`「问知识库」页（选知识库 → 流式问答 → 右侧可点来源）。

### 8. 多 Embedding Profile、KB 级 ACL、MCP 端点与访问令牌

- 多 Profile：`GET/POST /admin/knowledge-embedding/profiles`、`PUT/DELETE .../profiles/{id}`；`knowledge_bases.embedding_profile_id`（NULL=工作区默认，0 清除）决定该库索引与检索使用的 Profile；被 KB 绑定的 Profile 不可删除。
- KB 级 ACL：复用 `AclApi`（资源类型 `knowledge_base`、动作 `USE`），检索（`ContextAugmenter` / `knowledge_search` / 笔记本 / MCP 之外的成员入口）与 `GET /knowledge/bases` 按 `userId` 过滤；资源无条目时默认放行，ADMIN 恒放行。
- 访问令牌（`knowledge_api_tokens`：名称、前缀、SHA-256 哈希、KB 范围、启用、过期、最近使用）：`GET/POST/DELETE /admin/knowledge-api-tokens`（明文 token 仅创建时返回一次，`pkb_` 前缀）。
- 无状态 MCP 端点 `POST /api/v1/mcp`（JSON-RPC 2.0，`Authorization: Bearer pkb_...`；AuthFilter 将 `/api/v1/mcp` 视为公开回调、由令牌鉴权）：支持 `initialize`、`ping`、`tools/list`、`tools/call`，工具 `knowledge_search{query,topK?}` 与 `knowledge_fetch{chunkId}`（返回内容含章节上下文与来源链接）；`KnowledgeApi.searchScoped` 走检索管线记 `source=API`。

## 后果

- 正面：检索从「单轮 RRF 截断」升级为「宽召回 → 证据判断 → 可选多跳 → 父段组装」，默认快速模式不增加模型调用；知识库具备评测、缺口、调试与定时同步运营闭环；连接器 / 向量库 / 重排 / OCR / ASR 全部适配器化；外部底座、工作台与 MCP 均能用上知识库。
- 代价：`parent_text/heading_path` 需重建后生效（旧文档邻块兜底，重建异步）；均衡 / 深度模式每轮增加 1~3 次判断模型调用（默认关闭）；数据表新增 5 张（同步记录、检索日志、评测集 / 评测运行、访问令牌）；检索日志保留 30 天。
- 约束：不新增运行时依赖（pptx 用既有 POI XSLF）；单工作区 50k 向量化块上限；首期音频受 25MB multipart 限制。

## 备选方案与否决原因

- 引入 SAG2 式纯 BM25 + 判断模型替换向量混合：丢弃已有 Embedding 配置与语义召回，且判断模型成本变为必选 → 否决，改为在混合召回后追加可选判断与扩展词多跳。
- 引入独立父块表 + join：需要额外表与查询；`parent_text` 冗余列 + 重建生效更简单 → 采用冗余列。
- 同步定时用 `@Scheduled`：项目未启用 Spring 调度，且需多实例认领 → 使用模块内 worker + `next_sync_at` 条件更新认领。
- 开放接口先做 REST Open API：外部 Agent 生态（Claude Code 等）原生吃 MCP；无状态 Streamable HTTP JSON-RPC 实现成本低 → 先做 MCP，REST 可后补。

## 参考

- 实现：`backend/plugento-knowledge/.../retrieve/RetrievalPipeline.java`、`retrieve/DefaultEvidenceJudge.java`、`EmbeddingSupport.java`、`KnowledgeService.java`、`KnowledgeIndexWorker.java`、`KnowledgeSyncWorker.java`、`KnowledgeAskService.java`、`connectors/*`、`parse/AsrClient.java`、`parse/DocumentParser.java`、`parse/TextChunker.java`；`backend/plugento-web/.../KnowledgeController.java`、`KnowledgeAskController.java`、`McpKnowledgeController.java`；`frontend/apps/admin/src/features/knowledge/`、`frontend/apps/web/src/features/knowledge/KnowledgeAskPage.tsx`
- 迁移：`V20261229120000__knowledge_v2.sql`
- 测试：`KnowledgeV2IntegrationTest`、`KnowledgeIntegrationTest`、`Rc3ExtrasIntegrationTest`

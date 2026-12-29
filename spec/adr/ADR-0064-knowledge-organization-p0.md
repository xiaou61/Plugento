# ADR-0064 · 知识组织层 P0：上下文索引文本、标签过滤、分块编辑修订、摘要目录与 MCP 工具面

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-29
- 相关：[data-model](../architecture/data-model.md)、[api](../api/api.md)、[ux](../frontend/ux.md)、[ADR-0061](ADR-0061-knowledge-v2.md)、[ADR-0063](ADR-0063-multi-database-and-rc-migration-archive.md)
- 背景调研：`.agent/notes/2026-12-29-knowledge-base-industry-research.md`

## 背景

知识库 v2（ADR-0061）已具备宽召回、证据判断、多跳、父段注入、评测集与 MCP 入口，但离「可治理的知识平台」还差一层知识组织能力：

1. 分块关键词索引只覆盖 `text` 正文，文档标题与章节路径不参与关键词召回；向量化也只用正文。
2. 文档标签（`tags_json`）只能展示与编辑，检索（后台调试、问答、MCP）无法按标签过滤。
3. 命中不准确或知识缺口出现时，管理员不能直接修正分块，只能改原文件后整篇重建，也没有修订历史与回滚。
4. 文档没有摘要与章节目录，整体性问答与大模型浏览文档时缺少「先看大纲再读章节」的入口。
5. MCP 只有 `knowledge_search` / `knowledge_fetch` 两个工具；访问令牌不能限制可用工具，也没有调用频率上限。

## 决策

### 1. 上下文索引文本（Contextual Retrieval 零成本版）

- `knowledge_chunks` 新增 `index_text`（TEXT NULL）：索引与重建时写入 `文档名 > 标题路径\n正文`（标题路径与文档名相同时不重复拼接）；迁移回填存量分块 `index_text = text`。
- 新增 FULLTEXT 索引 `ft_knowledge_chunks_index_text (index_text) WITH PARSER ngram`；关键词召回改为 `MATCH(index_text) AGAINST (...)`，LIKE 兜底改为 `COALESCE(index_text, text)`。
- 向量化同样输入 `index_text`（Embedding Profile 可用时），让标题/章节语义进入向量空间。

### 2. 标签过滤进入检索

- 后台检索 `POST .../search` 请求体增加 `tags: string[]`（≤20 个）；`KnowledgeApi.search/searchDebug/searchScoped` 增加带 `tags` 的重载（旧签名保留并委托空列表）。
- `RetrievalPipeline.RetrieveRequest` 增加 `tags`；召回阶段在关键词 FTS、LIKE 兜底与向量扫描（内存按 `tagsJson` 过滤）统一应用 `JSON_CONTAINS(d.tags_json, JSON_QUOTE(tag))`，多个标签按 AND 语义。
- 调试台、知识库问答（`KnowledgeAskService`）、Run 注入与 MCP `knowledge_search` 透传标签过滤；未传 `tags` 行为与旧版一致。

### 3. 分块在线编辑、修订与回滚

- 新表 `knowledge_chunk_revisions`：每次编辑或回滚前把当前分块快照为一条修订（`chunk_id + revision_no` 唯一，`revision_no` 递增；含 `text/anchor/heading_path/parent_text/content_hash/created_by/created_at`）；删除文档或知识库时一并清理。
- `PATCH /api/v1/admin/knowledge-bases/{kbKey}/chunks/{chunkId}` 编辑分块正文：重新生成 `index_text` 与 `content_hash`、估算 token、按当前 Embedding Profile 仅重嵌该块，更新 `knowledge_chunks` 并同步 `VectorIndex`（外部向量索引失败只记日志不回滚数据库）；审计 `knowledge.chunk.update`。
- `GET .../chunks/{chunkId}/revisions` 返回修订列表（新→旧）；`POST .../chunks/{chunkId}/revisions/{revisionNo}/rollback` 先快照当前内容再恢复目标修订并重建该块索引；审计 `knowledge.chunk.rollback`。
- 旧版未带 `index_text` 的存量分块由迁移回填 `text`，编辑后自动升级为上下文索引文本。

### 4. 文档摘要与章节目录（PageIndex-lite）

- `knowledge_documents` 新增 `summary`（首个非空章节正文压缩空白后截断至 300 字）与 `toc_json`（按解析节的 `anchor + headingPath` 去重，最多 100 项）。
- `DocumentView` 增加 `summary` 与 `toc:[{anchor, headingPath}]`（旧构造器保留）；索引完成时写入。
- `KnowledgeApi.readDocument(workspaceId, documentId, kbKeys, section)` 返回文档摘要、目录与分块列表；`section` 非空时按 `anchor` / `headingPath` 模糊过滤，无匹配返回 404。

### 5. MCP 工具面补齐与访问令牌治理

- MCP 工具扩展为 4 个：`list_knowledge_bases`（按令牌 `kbKeys` 列出可见知识库）、`knowledge_search{query, topK?, tags?}`、`knowledge_fetch{chunkId}`、`read_document{documentId, section?}`（输出摘要、目录与章节分块）。
- `knowledge_api_tokens` 新增 `tools_json`（允许的 MCP 工具列表；NULL/空 = 全部）与 `rate_limit_per_minute`（0 = 不限，上限 600）；`POST /admin/knowledge-api-tokens` 接受 `tools` 与 `rateLimitPerMinute`，`GET` 返回两字段；审计记录工具范围与限流值。
- `TokenPrincipal` 携带 `tools` 与 `rateLimitPerMinute`；`tools/list` 只返回令牌允许的工具，越权 `tools/call` 返回 `isError:true`；`tools/call` 按令牌每分钟滑动窗口限流，超限返回 HTTP 429 `{"error":"请求过于频繁，请稍后再试"}`（内存窗口，多实例各自计数）。

### 6. 迁移版本约束（ADR-0063 的直接后果）

- 测试 / 本地 dev profile 加载 `db/devdata/V20261231000000__seed_dev.sql`，Flyway `outOfOrder=false`；共享测试库与本地 dev 库的历史最大版本为 `20261231000000`，因此 **rc.5 新增活跃迁移的时间戳必须大于 `20261231000000`**（本迁移为 `V20261231100000__knowledge_org_p0.sql`），否则老库会判定已最新而跳过。
- 生产不加载 devdata，迁移版本大于 rc.4 最大版本即可正常执行；新装环境（含 CI 空库）按版本排序先执行 devdata 种子再执行本迁移，devdata 不涉及知识库表，顺序无影响。

## 后果

- 正面：存量文档重建后即可获得「标题/章节 + 正文」的关键词与向量召回；标签过滤、分块在线修订回滚、摘要目录与 MCP 文档读取均可直接使用；访问令牌可按工具与频率收敛权限；管理端知识库页提供分块编辑/修订记录/回滚、检索调试标签过滤、访问令牌工具范围与限流配置。
- 代价：`knowledge_chunks` 多一份 `index_text` 存储与 ngram FULLTEXT 索引维护成本；编辑分块会同步重嵌该块（Embedding 配置存在且调用失败时编辑返回 500，原内容与修订快照保留在事务回滚前状态）；限流窗口为进程内内存，多实例不共享计数。
- 约束：`index_text` 上下文拼接规则与向量化输入需与索引/重建/编辑/回滚四处保持一致；新增迁移版本必须大于 `20261231000000`；Wiki 知识编译、文档级 ACL 与连接器权限同步仍属后续阶段。

## 备选方案与否决原因

- 用大模型为每个分块生成上下文摘要（Anthropic Contextual Retrieval 原版）：需要额外模型调用与费用，P0 先用「文档名 + 章节路径」零成本拼接，评测集对比后再评估是否引入模型摘要。
- 编辑分块后整篇重建文档：会重新解析原文件并覆盖人工修订，且耗时；改为只重嵌该块并保留修订历史。
- 标签过滤放在召回后截断：会因候选被过滤导致 topK 不足与融合分失真；改为召回阶段 SQL / 内存过滤。
- 令牌限流用 Redis 滑动窗口：当前部署允许无 Redis，P0 先用进程内分钟窗口，多实例精确限流留待后续。

## 参考

- [ADR-0061 知识库 v2](ADR-0061-knowledge-v2.md)
- [ADR-0063 多数据库与 RC 迁移归档](ADR-0063-multi-database-and-rc-migration-archive.md)
- `.agent/notes/2026-12-29-knowledge-base-industry-research.md`

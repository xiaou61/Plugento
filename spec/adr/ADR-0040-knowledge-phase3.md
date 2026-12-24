# ADR-0040 · 知识库 Phase 3：查询改写/Rerank、外部 VectorIndex、OCR、文档源与召回评测

- 状态：Accepted
- 日期：2026-12-24
- 相关：[ADR-0025 知识库与记忆](ADR-0025-knowledge-base-and-memory.md)、[API 规格](../api/api.md)、[数据模型](../architecture/data-model.md)、[安全与配置](../operations/security-and-config.md)

## 背景

原「明确不纳入 rc.3」的知识库 Phase 3（Rerank/OCR/外部向量库/企业文档源同步/召回评测）现纳入 rc.3，且不引入新运行时依赖（保持可选模块 + 平台设置开关默认关闭）。

## 决策

1. **查询改写与 Rerank**：`KnowledgeEnhancer` 复用 `ModelGateway`（当前默认 LLM Profile）；平台设置 `knowledge.queryRewrite`（默认 false，检索前改写查询）与 `knowledge.rerank`（默认 false，对候选片段重排）；模型不可用/失败时降级为原始检索，不阻塞回答。
2. **向量索引抽象**：新增 `VectorIndex` 端口；默认 `MysqlVectorIndex` 保持既有 `knowledge_chunks.embedding` 余弦检索；配置 `plugento.knowledge.vector-index-url`（`PLUGENTO_KNOWLEDGE_VECTOR_INDEX_URL`，可选 api-key）启用 `HttpVectorIndex`（外部向量库 HTTP 适配：upsert / deleteDocument / search），未配置时零变化。
3. **OCR**：`OcrClient` 对接外部 OCR 服务（`plugento.knowledge.ocr-url` / `ocr-api-key`）；索引图片或解析文本为空的扫描型 PDF 时调用 OCR 取文本，未配置时保持原有行为。
4. **表格增强**：`TextChunker` 对 Markdown 表格按行滑动切分且每块保留表头（不拆散表头与数据行）。
5. **企业文档源同步**：`knowledge_sources` 表 + `DocumentSourceConnector`（内置 `http-json`：GET 配置的 `url`，读取 JSON 数组或 `{"documents":[...]}` 中 `{title, content}` 生成 markdown 文档写入知识库）；管理端可登记/删除/同步（审计 `knowledge.source.create/delete/sync`，返回 `{synced,status,lastError}`）。
6. **召回质量评测**：`POST /api/v1/admin/knowledge-bases/{kbKey}/evaluate` 接收 `{cases:[{query, expectedDocumentName}], topK?}`，逐条检索计算 top1Hit / recallHit / rank，汇总 `top1Accuracy / recall / MRR`（审计 `knowledge.evaluate`）；管理端知识库页提供「召回质量评测」与「文档源同步」面板。

## 后果（正面 / 代价 / 约束）

- 正面：检索质量可量化评测，外部向量库/OCR/文档源按配置接入，不增加默认依赖。
- 代价：`queryRewrite`/`rerank` 开启后每轮检索增加 LLM 调用延迟与 Token；外部向量库与内置向量需在切换时重建索引（同一 KB 不混存）。
- 约束：外部服务地址与密钥只通过环境变量提供并加密保存；文档源同步拉取外部 URL 属管理员配置的可信源（生产需网络出口与内容大小限制约束），同步文档遵循既有 `knowledge.maxDocMB` 上限。

## 备选方案与否决原因

- 内置 cross-encoder Rerank 模型：引入大依赖与模型分发，本期用 LLM 重排提示词实现。
- 本地 tesseract OCR：需本机安装二进制与语言包，本期走 HTTP OCR 适配。

## 参考

- `backend/plugento-knowledge/.../KnowledgeEnhancer.java`、`vector/`、`parse/OcrClient.java`、`DocumentSourceConnector.java`

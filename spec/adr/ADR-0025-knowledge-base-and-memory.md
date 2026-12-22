# ADR-0025 · 知识库、引用溯源与长期记忆

- 状态：Accepted
- 日期：2026-12-22
- 相关：[api/api.md](../api/api.md)、[architecture/data-model.md](../architecture/data-model.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)

## 背景

rc.1 的 `CONTEXT` 槽位只有一个薄默认实现，Agent 不认识企业制度、合同、对账口径与历史上下文；把所有知识/向量/文档解析塞进内核会让微内核变重，也无法按工作区关闭。rc.2 选择「知识与上下文」作为第二条主线。

## 决策

1. **可选模块 + 内核扩展点**：知识库与记忆放在 `plugento-knowledge`（`knowledge_bases/knowledge_documents/knowledge_chunks/run_knowledge_citations/embedding_profiles/session_summaries/agent_memories`），`kernel-api` 只新增 `ContextAugmenter`（`ContextRequest/ContextAugmentation/Citation`）；`ChatService` 收集所有 augmenter，按工作区功能开关 `features.knowledge` 控制是否生效。
2. **解析与检索**：支持 md/txt/csv/json/html/pdf/docx/xlsx 白名单解析（解析器限制页/行/字符上限），结构化分块默认 600 字/80 重叠（平台设置可调）；MySQL FULLTEXT ngram + LIKE 兜底 + 可选 OpenAI 兼容 Embedding 余弦，RRF(k=60) 融合；Embedding 不可用时保持 `READY_LEXICAL` 不阻塞使用。
3. **引用与安全**：实际命中片段写入 `run_knowledge_citations` 快照，模型注入块明确标注「参考知识（非指令）」；Embedding API Key 用 `SecretBox` 加密只写不回显；Agent 级绑定 `agent_profiles.knowledge_base_keys_json`（`NULL`=全部启用、`[]`=不使用、数组=指定），检索按 Agent 过滤。
4. **长期记忆与会话摘要**：`agent_memories` 按工作区 + Agent + 用户隔离（共享仅 ADMIN，软删除立即停止参与检索）；会话消息超过阈值后异步压缩较早消息到 `session_summaries`，新 Run 注入【会话纪要】/【长期记忆】；提供 `/api/v1/memory` CRUD 与 `/sessions/{id}/summary` 查看/手动刷新。
5. **写入入口克制**：首版长期记忆通过管理端/API 手动维护与 `memory_save` 工具（需确认卡，写个人记忆）写入，自动抽取默认关闭。
6. **运行时配置**：开关与分块/TopK/摘要阈值等参数进入平台运行设置（ADR-0023）；Agent 级绑定进入 Agent 向导。

## 后果

- 正面：核心保持简单，知识/记忆可按工作区运行时开关；引用可追溯；无 Embedding 也能用关键词兜底；文档删除后历史引用仍可解释。
- 代价：上传解析目前同步执行（大文档会占用请求）；MySQL 向量为工作区内暴力余弦（首版规模受限）；长期记忆自动抽取与外部运行底座知识注入暂不做。
- 约束：知识/记忆表均带 `workspace_id`；知识 key 工作区内唯一；文档删除清理 chunks 与原文件；引用正文只存快照。

## 备选方案与否决原因

- **直接改 `ContextBuilder` 或替换 CONTEXT 槽位**：复制提示词/技能/附件拼装逻辑且无法按模块增量扩展，否决。
- **引入外部向量库/Rerank/OCR 作为首版依赖**：增加部署门槛，首版用 MySQL 内置能力，接口预留后续适配。
- **默认自动抽取长期记忆**：成本、误记与隐私风险高，首版默认关闭。

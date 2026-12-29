# ADR-0065 · 知识库 Wiki 知识编译与文档级 ACL

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-29
- 相关：[data-model](../architecture/data-model.md)、[api](../api/api.md)、[ux](../frontend/ux.md)、[ADR-0061](ADR-0061-knowledge-v2.md)、[ADR-0064](ADR-0064-knowledge-organization-p0.md)

## 背景

知识组织层 P0（ADR-0064）解决了检索上下文、标签过滤、分块修订、摘要目录与 MCP 工具面，但 #117 的 P1 仍缺两块：

1. 知识库只有文档/分块视角，缺少可浏览、可编辑、可回滚的互链 Wiki 页面；每个论断需要能追溯到文档来源锚点。
2. ACL 只做到知识库级（`knowledge_base/USE`），无法按文档限制检索结果；未授权文档仍会进入召回、证据判断与引用。

## 决策

### 1. Wiki 页面编译（确定性、无额外模型调用）

- `POST /api/v1/admin/knowledge-bases/{kbKey}/wiki/compile` 从当前 `READY` / `READY_LEXICAL` 文档确定性生成页面：
  - `index`：知识索引页，列出全部文档链接、摘要与来源；
  - `doc-{documentId}`：每篇文档一页，包含摘要、按章节路径/锚点分组的正文、每条内容后的 `来源：文档名#锚点`，以及「相关文档」互链与「返回知识索引」链接。
- 页面来源锚点写入 `source_refs_json`（`[{documentId, documentName, anchor}]`）。
- 重新编译时若标题/正文/来源未变化则跳过；有变化时先快照旧版本为修订，再写入新内容并递增 `version_no`。
- Wiki 页面暂不进入检索召回（仅作为知识浏览与人工校对层），后续可按需索引。

### 2. Wiki 数据模型与修订回滚

- 新表 `knowledge_wiki_pages`：`workspace_id, kb_id, slug, title, content_md, source_refs_json, status(PUBLISHED), version_no, created_by, updated_by, created_at, updated_at`；`UNIQUE(kb_id, slug)`。
- 新表 `knowledge_wiki_page_revisions`：每次编辑、回滚或重新编译覆盖前保存当前页面快照；`UNIQUE(page_id, version_no)`，按版本号倒序展示。
- `PATCH .../wiki/pages/{slug}` 编辑标题与正文（标题 1~200 字、正文 1~100000 字）；`POST .../wiki/pages/{slug}/revisions/{versionNo}/rollback` 先快照当前版本再恢复目标修订，页面 `version_no` 递增。
- 删除文档时清理其 `doc-{id}` 页面与修订；删除知识库时清理全部 Wiki 页面与修订。
- 审计：`knowledge.wiki.compile`、`knowledge.wiki.update`、`knowledge.wiki.rollback`。

### 3. 文档级 ACL

- 复用通用 ACL 引擎 `AclApi`（`acl_entries`），新增资源类型 `knowledge_document`（权限 `USE`）：资源无条目默认放行、有条目后按 USER/ROLE 主体匹配、DENY 优先、ADMIN 始终允许；管理入口复用 `GET/POST/DELETE /api/v1/acl/knowledge_document/{documentId}`。
- `RetrievalPipeline` 在召回阶段（关键词 FTS、LIKE 兜底、向量扫描）对 `req.userId()` 非空的检索按 `knowledge_document` ACL 过滤候选文档，同一次检索内按文档缓存判定结果；过滤发生在证据判断、多跳、注入与调试候选之前，确保未授权文档不进入模型上下文与引用。
- 管理员召回测试（`source=TEST`）与 MCP 访问令牌检索（`source=API`）不携带用户身份，不做文档级 ACL；仍受知识库级 ACL / 令牌 `kbKeys` 范围约束。
- 删除文档或知识库时同步清理其 `knowledge_document` ACL 条目。

### 4. 管理端

- 知识库页新增「Wiki 知识」分区：编译 Wiki、页面列表（标题/slug/版本/来源锚点数/更新时间）、Markdown 编辑弹窗、修订记录与回滚。

## 后果

- 正面：知识库获得可浏览、可编辑、可回滚的互链 Wiki 与来源锚点；文档级权限可收敛到单篇文档，未授权文档不会进入检索、判断与引用；复用既有 ACL 管理接口，无新增权限体系。
- 代价：Wiki 页面内容与文档分块是两套存储，文档更新后需重新编译才会刷新 Wiki（人工修订会被下一次编译覆盖前保留为修订，可回滚）；文档 ACL 判定在每次检索内按文档缓存，但每条召回仍会额外查询 ACL 条目。
- 约束：Wiki 暂不参与检索；图片向量/图搜图与表格结构化查询按需分期，不在本 ADR 范围内；新增 `knowledge_document` 资源类型的文档级权限管理界面沿用通用 ACL 接口，暂未单独做管理端页面。

## 备选方案与否决原因

- 用大模型生成 Wiki 页面：质量更高但引入模型调用与成本，P1 先做确定性编译保证可追溯与可回滚，后续再评估模型润色。
- 新建独立文档权限表：与通用 ACL 重复；复用 `acl_entries` 可继承 DENY 优先、ADMIN 放行与现有审计/管理接口。
- 在最终 topK 截断后过滤文档 ACL：会导致候选不足并让未授权内容进入判断模型；改为召回阶段过滤。

## 参考

- [ADR-0061 知识库 v2](ADR-0061-knowledge-v2.md)
- [ADR-0064 知识组织层 P0](ADR-0064-knowledge-organization-p0.md)

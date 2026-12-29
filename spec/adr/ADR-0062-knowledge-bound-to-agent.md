# ADR-0062 · 知识库跟随 Agent 绑定，工作台不设独立「问知识库」入口

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.4`）
- 日期：2026-12-29
- 相关：[ux](../frontend/ux.md)、[api](../api/api.md)、[ADR-0061](ADR-0061-knowledge-v2.md)、[ADR-0025](ADR-0025-knowledge-base-and-memory.md)

## 背景

ADR-0061 在知识库 v2 中额外提供了工作台 `/knowledge`「问知识库」独立页面，并在顶栏放置入口；它与 Agent 绑定的知识库使用路径并存。实际使用中顶栏入口过于显眼，容易让人误以为知识库是脱离 Agent 的独立功能；同时工作台会话界面不展示当前 Agent 绑定了哪些知识库，绑定关系不可见。

## 决策

- 知识库的默认消费方式是**绑定到 Agent**：`AgentProfile.knowledgeBaseKeys`（`null`=全部已启用、`[]`=不使用、列表=指定知识库键），在管理端「智能体」新建 / 编辑抽屉的「可用知识库」配置。会话运行时按当前 Agent 的绑定范围检索、注入上下文并生成引用（NATIVE 与外部运行底座一致），`knowledge_search` 工具同范围。
- 去掉工作台顶栏「问知识库」按钮与 `/knowledge` 前端页面；后端 `GET /api/v1/knowledge/bases`、`POST /api/v1/knowledge/ask` 保留（成员可见知识库列表供展示复用，SSE 问答接口不再有内置页面入口）。
- 工作台 `GET /api/v1/agents` 的 `AgentCatalogItem` 透出 `knowledgeBaseKeys`；会话头部在 Agent 信息行展示绑定：`知识库：全部已启用` / `知识库：<名称 / 名称>` / `知识库：未使用`（`knowledgeBaseKeys` 缺失则不展示；名称来自 `GET /api/v1/knowledge/bases`，失败退化为 key）。

## 后果（正面 / 代价 / 约束）

- 正面：知识库与 Agent 的关系在配置与会话头部都可见，不再有脱离 Agent 的独立功能入口。
- 代价：没有“不建会话直接查知识库”的工作台入口，直接问答走 Agent 或 MCP / 接口。
- 约束：`AgentCatalogItem` 新增 `knowledgeBaseKeys` 为增量字段；`/api/v1/knowledge/ask` 接口、检索日志 `source=ASK` 与相关测试保留。

## 备选方案与否决原因

- 保留「问知识库」入口并在会话里加绑定提示：入口仍会强化“知识库是独立功能”的误解，否决。
- 将「问知识库」改为内置知识库助手 Agent：需要额外内置 Agent 与权限模型，当前无必要，留待后续。

## 参考

- [ADR-0061](ADR-0061-knowledge-v2.md)
- [ADR-0025](ADR-0025-knowledge-base-and-memory.md)

# Plugento 0.0.1-rc.3

> 草稿：GitHub Release 正文，待打 tag 与发布时使用（尚未执行 `gh release create`）。

Plugento **0.0.1-rc.3** 是在 rc.2 基础上的候选发布版本：在原有微内核 + 14 槽位、多 Agent、企业接入、知识库与双 Go 网关之上，补齐团队协作会话与协作增强（通知、消息编辑/撤回、公开分享、跨工作区、通用 ACL）、工具与文档渐进披露、代码执行沙箱与交互式 HTML 产物、知识库 Phase 3、前端扩展点 2.0、MCP 网关 OpenAPI 源，以及可选的多实例 Redis Pub/Sub 会话广播与分布式锁。

## 本版本亮点

### 团队协作会话（ADR-0034）

- **会话角色量表**：会话从「一人私有」扩展为同工作区成员按角色共享——`Viewer`（只读）/ `Participant`（聊天与发起 Run）/ `Editor`（可撤回他人消息、确认或取消任意 Run、回退/分叉/重新生成）/ `Owner`（管理成员与删除会话）；`session_members` 分享，非成员访问会话/成员/Run/文件/会话 SSE 一律 404 不泄露，角色不足 403。
- **委托身份**：Run 记录 `initiator_user_id`，个人记忆注入、`memory_save`、工具上下文与用户 Token 配额/用量汇总均按 Run 发起人计算，共享会话不会错记或泄露会话所有者的记忆与配额。
- **Chat mode 与 `@Agent`**：`CHAT_MESSAGE` 人类消息只写事件、不建 Run、不写入 `messages`；显式 `@Agent` 才唤起 Agent，未读聊天以 `<chat>` 定界摘要附在下一次输入前（≤100 条，水位持久化不重播）。
- **深链与分享**：工作台引入 `/chat/:sessionId` 路由与分享弹窗，成员搜索、改角色、添加/移除；侧栏新增「共享给我的」分组与角色角标，界面按角色裁剪。
- **会话级实时与在场**：`GET /api/v1/sessions/{id}/events/stream` 回放 + 实时 `session.event` 帧与 `presence.updated` 在线在场；成员被移除或会话删除即时断流。

### 协作增强、通知与分享（ADR-0037）

- **站内通知**：`@成员` 提及与会话共享写入通知中心，支持铃铛未读数、单条已读与全部已读；仅向会话成员发送提及通知，防止向非成员/不存在用户注入通知。
- **消息编辑与撤回**：聊天消息可原地编辑（仅发送人本人）与撤回（发送人或 Editor+），撤回后 payload 标 `recalled:true` 并经会话 SSE 广播更新。
- **免登录公开分享链接**：Owner 创建/撤销分享链接（1~8760 小时，缺省/留空表示永久有效），token 明文只返回一次、库内只存 SHA-256，只读 `/share/:token` 页面不含成员与归属信息。
- **跨工作区成员协作**：成员目录支持 `scope=all` 跨工作区选人，共享会话在列表可见、可读可聊天，绑定会话文件仅成员可下载。
- **通用 ACL**：`acl_entries` 通用 ACL 引擎首期接入 Agent 使用权限（DENY 拦截创建会话并过滤 `/agents` 目录，ADMIN 不受影响）。

### 工具与文档渐进披露（ADR-0035）

- **工具渐进披露**（`tools.progressive`，默认关闭）：开启后 NATIVE Run 初始只下发常驻工具（模块内置工具、点名技能声明工具与 `tool_search`/`tool_describe`），其余已授权工具折叠进系统提示词 `【可用工具目录】`（按 `origin` 命名空间，受 `tools.catalogMaxTokens` 限制），按需 describe 展开 schema 并 pin 到本 Run；Trace `context.budget` 记录 `toolsSchemaTokens` 与 `toolsDisclosureMode`。
- **技能/文档渐进披露**（`skills.progressive`，默认关闭）：未点名绑定技能只注入一行大纲，模型通过只读 `skill_read` 按章节读取（仅限当前 Agent 绑定范围，不提供任意路径读取）。

### 代码执行沙箱与交互式 HTML 产物（ADR-0036 / ADR-0039）

- **代码执行可选模块**：`plugento-code-sandbox`（平台设置 `features.code-sandbox` 默认关闭）为 NATIVE Agent 提供 `python_run` 工具（默认每次调用走确认卡），在按 Run 隔离的本地 Docker Python 容器中执行（无网络、无宿主挂载、降权运行、超时与输出截断、Run 结束回收）。
- **沙箱后端可插拔**：外部 Agent 沙箱抽象为 `SandboxBackend` 契约，内置 LOCAL / DOCKER 行为不变；OpenSandbox 远程后端 / Code Interpreter 作为后续可选实现。
- **交互式 HTML 产物**：内置工具 `html_widget` 生成版本化 HTML 小组件，严格 CSP + `sandbox` iframe 渲染，`widget:message` 将结果回传输入框。

### 知识库 Phase 3（ADR-0040）

- 查询改写与 Rerank（平台设置 `knowledge.queryRewrite` / `knowledge.rerank`，默认关闭）、外部 `VectorIndex` 向量库、外部 OCR、Markdown 表格感知分块（保留表头）、`http-json` 文档源登记与同步（重复同步按同名 + 校验和幂等）、召回质量评测（Top1 / Recall / MRR）。

### 前端扩展点 2.0（ADR-0041）

- `@plugento/plugin-ui` 提供受控插槽注册表（`message.action` / `composer.toolbar` / `session.sidebar` / `run.detail.tab` / `settings.section` / `file.previewer`），内置聊天消息复制走同一接口；管理端新增知识库评测与 OpenAPI 源配置面板。

### MCP 网关 OpenAPI 源（ADR-0042）

- 新增第三类 Server 源 `openapi`：OpenAPI JSON 解析为 operation 列表，管理员白名单暴露工具；SSRF 默认拦截回环与私网文档地址（`PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE=false`）。

### 多实例集群（ADR-0038）

- 可选 `PLUGENTO_CLUSTER_REDIS_URL` 启用 Redis Pub/Sub 会话事件广播与分布式会话锁（`ClusterEventBus` / `ClusterLock`，默认单实例零依赖）；`presence.updated` 仍为节点内视角。

### 管理端与工程

- **系统设置中心**：管理端「系统设置」改为左侧分组导航 + 跨分组搜索 + 单条/分组恢复默认 + 粘性保存条，功能开关与参数分组展示，新增渐进披露、知识库 Phase 3 与代码执行沙箱等设置项；未保存改动有脏态提示。
- **文档与规格**：`spec/` 同步 rc.3 全部契约与 ADR-0034～ADR-0042，架构图新增会话协作流程图。
- **测试**：新增 `SessionCollaborationIntegrationTest`、`ProgressiveDisclosureIntegrationTest`、`Rc3ExtrasIntegrationTest` 等集成测试与对应前端单测；`scripts/e2e/api-e2e.mjs` 线上 API 全功能回归脚本入库。

## 升级与部署

- **数据库迁移**：Flyway 启动时自动执行，本版本新增（相对 rc.2）：
  - `V20261224100000__session_collaboration.sql`
  - `V20261224190000__notifications.sql`
  - `V20261224200000__share_links_and_acl.sql`
  - `V20261224210000__knowledge_phase3.sql`
  - `V20261224220000__html_widgets.sql`
  - 已有数据库升级前请照常备份。
- **nginx**：工作台新增 `/chat/:sessionId` 路由，需把 `/chat/*` 回退到 `apps/web/index.html`（如 `location / { try_files $uri $uri/ /index.html; }` 或单独 `location /chat/ { try_files $uri /index.html; }`）；`/api/` 的 SSE 需关闭 `proxy_buffering` 并延长 `proxy_read_timeout` 以支持会话级 SSE。
- **新增可选环境变量**：`PLUGENTO_CLUSTER_REDIS_URL`、`PLUGENTO_CLUSTER_CHANNEL`（默认 `plugento:session-events`）、`PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE`（默认 `false`）、`PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOWED_HOSTS`；代码执行模块 `PLUGENTO_CODE_SANDBOX_*`；渐进披露 `PLUGENTO_TOOLS_PROGRESSIVE` / `PLUGENTO_SKILLS_PROGRESSIVE`（默认 `false`）。完整清单见 `.env.example` 与 `spec/operations/security-and-config.md`。
- **平台设置新增项**（管理端「系统设置」，默认关闭/`false`）：`features.code-sandbox`、`tools.progressive`、`skills.progressive`、`tools.catalogMaxTokens`、`knowledge.queryRewrite`、`knowledge.rerank`。
- **后端**：`cd backend && mvn -B -DskipTests package`，产物 `backend/plugento-app/target/plugento-app-0.0.1-rc.3.jar`。
- **前端**：`cd frontend && pnpm install --frozen-lockfile && pnpm -r build`；部署 `apps/web/dist` 到 `/`、`apps/admin/dist` 到 `/admin/`，nginx 反代 `/api/`、`/v1/traces` 与 `/actuator/health`。
- **可选网关**：本 Release 附件提供 Linux amd64 的 `plugento-gateway`、`plugento-mcp-gateway`、`plugento-mock-mcp`；环境变量见 `.env.example` 与各目录 README。
- **本 Release 附件**：
  - `plugento-app-0.0.1-rc.3.jar`
  - `plugento-gateway-linux-amd64`
  - `plugento-mcp-gateway-linux-amd64`
  - `plugento-mock-mcp-linux-amd64`
  - `SHA256SUMS`

## 验证

- **自动化测试**：后端全量 `plugento-app` 集成测试 57 个 BUILD SUCCESS（含新增 `Rc3ExtrasIntegrationTest` 的 BUG-01/BUG-02 回归断言、`KnowledgeIntegrationTest`、`SessionCollaborationIntegrationTest`）；前端 `pnpm test` 44/44、`pnpm -r build` 与 `bundle:check` 通过。
- **2026-12-25 线上中测**（部署版本 `rc3` @ `e77f3d78`，缺陷修复提交 `1a05bf3a` 后复测）：
  - 线上 API 全功能回归（`scripts/e2e/api-e2e.mjs`，72 个检查点）：**67 通过 / 0 失败 / 5 项跳过**；跳过项均为模型路由网关上游返回 HTTP 503/502（`ENV-01`，环境阻塞而非 rc.3 缺陷），相关成功链路已由本地集成测试（Scripted Model / fake ACP）覆盖。
  - 浏览器 UI 自动化：**34 项通过**（其中 1 项为环境数据——网关日志页展示上游 503）/ **0 项应用缺陷**；覆盖工作台通知铃铛、对成员聊天、编辑/撤回、分享弹窗跨工作区开关与公开链接生成/只读页/撤销，管理端 17 个路由逐页巡检、知识库评测 UI 与系统设置展示。
  - 定向边界探测发现 3 个后端缺陷与 2 个前端体验缺陷（BUG-01 提及通知向非会话成员泄露、BUG-02 文档源重复同步产生重复文档、BUG-03 公开分享有效期文档口径不一致、BUG-04 剪贴板失败文案失实、BUG-05 知识库切换评测结果残留），均已在 `1a05bf3a` 修复；其中 BUG-01/02/04/05 已线上复验通过，BUG-03 为规格/ADR 口径同步（代码语义保持缺省永久有效）。
- 详细记录见 `.agent/notes/rc3-e2e-bug-list-20261225.md`。

## 已知限制

- **单实例前提**：会话实时（`SessionEventHub`）、会话锁、`RunEventHub` 与工具已披露集默认均为单 JVM 内存态；多实例部署需先配置 `PLUGENTO_CLUSTER_REDIS_URL` 启用 Redis Pub/Sub 会话事件广播与分布式锁（`presence.updated` 仍为节点内视角）。
- **模型上游可用性**：依赖部署方配置的模型路由网关/上游；上游不可用时（如 503/502）Run 会失败，线上回归中相关检查点会记 SKIP。
- **外部运行底座**：未上报 token 用量时不参与配额计量；OpenSandbox 远程后端 / Code Interpreter 尚未实现。
- **默认关闭的新能力**：`tools.progressive`、`skills.progressive`、`features.code-sandbox`、`knowledge.queryRewrite`、`knowledge.rerank` 默认关闭，关闭时对现有行为零影响；真实多人并发压测尚未执行。
- 详细范围与决策见 [`spec/README.md`](https://github.com/xiaou61/Plugento/tree/master/spec/README.md)、业务手册与 [`spec/adr/`](https://github.com/xiaou61/Plugento/tree/master/spec/adr/README.md)。

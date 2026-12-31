# ADR-0101 · MCP Apps 与 AG-UI / A2UI 交互协议（共用沙箱与回传通道）

- 状态：Accepted
- 日期：2026-12-31
- 相关：[扩展与槽位](../extensions/extensions-and-slots.md)、[安全与配置](../operations/security-and-config.md)、[前端体验](../frontend/ux.md)、[数据模型](../architecture/data-model.md)、[API](../api/api.md)、[ADR-0039](ADR-0039-interactive-sandbox-html-widget.md)

## 背景

0.0.2-rc.1 已有工作台交互式 HTML 产物（`html_widgets` + 严格 CSP 沙箱 iframe + `widget:message` 回传，ADR-0039）与 Run SSE 事件流，但缺对外协议面：

- 外部 MCP Server 不能用官方 MCP Apps 扩展（工具 `_meta.ui.resourceUri` → `ui://` 资源 + postMessage JSON-RPC 桥）向工作台提供仪表盘/表单/审批卡；
- 第三方前端无法用 AG-UI 事件协议接入 Plugento Agent，Agent 也只能输出手写 HTML 而非结构化声明式 UI（A2UI）。

## 决策

1. **MCP Apps 协议链路（首版端到端）**
   - **Go MCP 网关**：`tools/list` 解析工具 `_meta.ui.resourceUri`（仅接受 `ui://`，≤400 字符）随工具描述返回 `uiResourceUri`；新增 `mcp.Client.ReadResource`（`resources/read`，HTTP 与 stdio 双传输）；数据面新增 `POST /v1/mcp/resources/read`（内部 Token，仅 `ui://` 资源，复用该 Server 限流/熔断/凭据/OAuth，响应 >512KB 拒绝）。
   - **内核**：`McpToolDefinition`/`McpCallResult` 增加 `uiResourceUri` 与 `structuredContent`；`GatewayMcpToolProvider` 在声明了 UI 资源的工具调用成功后调用 `McpAppService.createWidgetFromToolCall`，把 ui:// 资源 HTML 快照写为 `html_widgets(kind=MCP_APP, source_ref=serverRef, source_uri=uiResourceUri, payload_json={extensionId,serverRef,toolName,toolCallId,content,structuredContent,isError})` 并广播 `HTML_WIDGET` 事件。资源 HTML 按**不可信内容**缓存到 `mcp_ui_resources`（`sha256`、大小上限 512KB、仅 `text/html`），复用交互产物严格 CSP + 无同源 `sandbox="allow-scripts allow-forms"` iframe 渲染（`GET /api/v1/widgets/{id}/render`）。
   - **postMessage JSON-RPC 桥**（`ArtifactsPanel` 内 `McpAppFrame` + `mcpAppBridge`）：只接受 `event.source === iframe.contentWindow` 的 JSON-RPC 2.0 消息；支持 `ui/initialize`、`tools/list`、`tools/call`、`ui/update-model-context`、`ui/message`（追加到 Composer 输入框、不自动发送）、`ui/open-link`（仅 http/https）；宿主在 iframe load 后推送 `ui/notifications/tool-result`；未知方法返回 -32601。
   - **UI 发起的工具调用**：宿主弹 AntD 确认框列出工具名与参数，用户确认后 `POST /api/v1/widgets/{id}/mcp-app/tool-call`（`@AuditAction mcp-app.tool.call`）→ `ToolGateway.invokeUiTool`（不依附 Run，但经工具注册表解析、参数校验、PolicyProvider 确认策略、输出护栏与不可信边界；需确认的策略返回 `CONFIRMATION_REQUIRED`）→ 同 Server 工具限 `{payload.extensionId}__{name}`。
   - **updateModelContext**：`POST /api/v1/widgets/{id}/mcp-app/context`（`@AuditAction mcp-app.context.update`）按 widget 覆盖写入 `mcp_ui_contexts`（≤16KB），后续 Run 由 `McpAppContextAugmenter`（`ContextAugmenter` 扩展点）注入系统提示词，并显式标注为不可信数据、只取资源未禁用界面。
   - **管理端审查/禁用**：`/api/v1/admin/mcp-apps/resources`（仅 ADMIN）：列表（`PageResult`）、内容预览、`POST .../refresh`（按 Server 发现并拉取工具声明的 ui:// 资源，缓存入 `mcp_ui_resources`）、`PUT .../{id}` 启停（`AuditAction mcp-app.resource.update` + `AuditChanges`）。资源被禁用后：产物 render/definition 返回 403、UI 工具调用与上下文更新被拒绝，新的工具调用不再生成该资源产物。管理端 MCP 网关页新增「MCP Apps · UI 资源审查」面板（原始 HTML 以文本展示、不在管理端执行）。

2. **A2UI 声明式交互界面**
   - 新增内置工具 `a2ui_widget{name?, spec}`（扩展 id `builtin-a2ui-widget`，`ModuleToolProvider`，内置只读）：`spec` 为 `{version:'a2ui/v1', title?, data?, components:[{id,type,props?,children?}]}`；后端校验组件白名单（`Card/Stack/Text/Table/Form/Input/Select/Button/Badge/Alert/Divider/List`）、id 唯一、children 为字符串数组、≤100KB；写入 `html_widgets(kind=A2UI, payload_json=spec)` 并广播 `HTML_WIDGET`。
   - 前端 `@plugento/ui/a2ui` 子路径导出 `A2uiRenderer`（**不进 `@plugento/ui` 主入口**，工作台按需懒加载独立 chunk 以满足首屏体积预算）：纯 React + AntD 组件声明式渲染、`{{path}}` 数据插值（纯文本）、再次校验白名单与深度/数量上限，不解析 HTML/脚本；用户操作（按钮 `action`/`payload` + 表单值）经同一回传通道（追加到 Composer，`[A2UI 操作] ...` 文本，不自动发送）。
   - `GET /api/v1/widgets/{id}/definition` 返回 `WidgetDefinition{kind,payload,...}`；A2UI 产物不提供 HTML 渲染（`render` 返回 400）。

3. **AG-UI 兼容事件端点**
   - `POST /api/v1/ag-ui/run`（`@AuditAction ag-ui.run`，`text/event-stream`）：接受 AG-UI `RunAgentInput`（`threadId/runId/sessionId/messages/state/tools/context/forwardedProps`），取最后一条 user 消息（字符串或 `{type:'text',text}` 片段）经 `ChatApi.startRun` 复用现有会话/Run/工具/确认/护栏链路；未传 `sessionId` 时新建会话（支持 API Key 绑定 Agent）。
   - `AgUiEventMapper` 映射内部 Run SSE → AG-UI 事件：`RUN_STARTED`、`THINKING_START/THINKING_TEXT_MESSAGE_CONTENT/THINKING_END`（thought.delta）、`TEXT_MESSAGE_START/CONTENT/END`（message.delta/done）、`TOOL_CALL_START/ARGS/END/RESULT`（tool.started/finished，按 toolCallId 去重）、`STATE_SNAPSHOT`（plan.updated）、`CUSTOM`（`plugento.confirmation.required` / `plugento.artifact.created` / `plugento.notice`）、`RUN_ERROR`、`RUN_FINISHED`。仅做兼容层，不修改内部事件模型。
   - 认证沿用 Cookie / PAT / OAuth / 应用级 API Key：`/api/v1/ag-ui/**` 要求 `chat` scope（`OpenPlatformScopes`），`AuthFilter.isServerCallback` 放行跨源写并新增 CORS 规则（允许 `Authorization`/`X-API-Key` 请求头；Cookie 为 `SameSite=Lax` 不随跨源 POST 发送）。

## 后果（正面 / 代价 / 约束）

- 正面：外部 MCP Server 与第三方前端都可接入；MCP Apps / A2UI 共用同一套不可信内容处理、沙箱 iframe、CSP、回传通道与管理端审查；无需新外部依赖。
- 代价：新增 `mcp_ui_resources` / `mcp_ui_contexts` 两张表与 `html_widgets` 四个列；UI 工具调用不产生 Run Trace span（审计由 `@AuditAction` + `AuditChanges` 记录）；`ui/initialize` 与 `ui/notifications/tool-result` 采用 2026-01 扩展草案字段，后续协议演进需适配。
- 约束：ui:// 资源 HTML 始终按不可信内容处理（`connect-src 'none'`、无同源权限、不放开 `allow-same-origin` 必须新 ADR）；工具调用必须经用户确认框 + 服务端策略确认 + `ToolGateway` 护栏；`A2uiRenderer` 只能渲染白名单组件与纯文本插值，不得引入 `dangerouslySetInnerHTML`；`/api/v1/ag-ui/**` 的 CORS 放行仅限请求头凭据，不得放开 Cookie 跨源。

## 备选方案与否决原因

- 为 MCP Apps 单写一套独立 iframe/桥：与 ADR-0039 沙箱重复，安全边界难一致，否决；改为在 `html_widgets` 上扩展 `kind` 并共用渲染与回传。
- UI 工具调用直接调 `McpGatewayClient`：绕过确认策略、护栏与审计，否决；改为 `ToolGateway.invokeUiTool`。
- 把 `A2uiRenderer` 从 `@plugento/ui` 主入口导出：工作台首屏 gzip 超预算（+~30KB，antd Table 进入主 chunk），改为 `@plugento/ui/a2ui` 子路径 + `React.lazy`。
- AG-UI 端点复用 `/api/v1/runs/{id}/events` 改造内部事件：会影响现有工作台与 ADR-0072 单实例事件模型，改为并列兼容层。

## 参考

- `mcp-gateway/internal/mcp/{client,http,stdio}.go`、`mcp-gateway/internal/gateway/data.go`（`resources/read`）
- `backend/plugento-kernel/.../application/McpAppService.java`、`McpAppContextAugmenter.java`、`tool/A2uiWidgetToolProvider.java`、`tool/GatewayMcpToolProvider.java`、`tool/ToolGatewayImpl.java#invokeUiTool`
- `backend/plugento-web/.../McpAppController.java`、`McpAppAdminController.java`、`AgUiController.java`、`AgUiEventMapper.java`、`WidgetController.java`
- `frontend/packages/ui/src/A2uiRenderer.tsx`、`frontend/apps/web/src/features/chat/{ArtifactsPanel.tsx,mcpAppBridge.ts}`、`frontend/apps/admin/src/features/mcp-gateway/McpAppsPanel.tsx`
- 迁移 `V20270111000000__mcp_apps_ag_ui.sql`（MySQL / PostgreSQL 同名同版本）

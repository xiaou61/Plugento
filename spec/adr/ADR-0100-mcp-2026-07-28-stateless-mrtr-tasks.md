# ADR-0100 · MCP 2026-07-28 规范升级（无状态核心 + MRTR + Tasks 扩展，双栈兼容 2025-06-18）

- 状态：Accepted
- 日期：2026-12-31
- 相关：[MCP 网关插件规范](../extensions/mcp-gateway-plugin-spec.md)、[架构总览](../architecture/overview.md)、[API 约定](../api/api.md)、[安全与配置](../operations/security-and-config.md)、[ADR-0020](ADR-0020-mcp-gateway-plugin-contract.md)、[ADR-0021](ADR-0021-mcp-gateway-redis-shared-state.md)、[ADR-0090](ADR-0090-tool-governance-meta-tool.md)、[ADR-0091](ADR-0091-unified-background-job-center.md)

## 背景

MCP `2026-07-28` 是自 `2025-11-25` 以来最大修订：移除协议级会话与 `Mcp-Session-Id`、取消 `initialize`/`notifications/initialized` 握手，每个请求在 `_meta` 中携带协议版本（`io.modelcontextprotocol/protocolVersion`）、客户端信息与能力（`clientCapabilities`）；新增 `server/discover`；引入多轮请求 MRTR（`resultType: "input_required"` + `inputRequests` / `requestState`，客户端带 `inputResponses` 重试）取代服务端主动请求（elicitation / sampling / roots）；Tasks 从核心实验移出为官方扩展 `io.modelcontextprotocol/tasks`（`tasks/get` 轮询 + `tasks/update` 回填 + `tasks/cancel`）；`subscriptions/listen` 取代 HTTP GET 与 `resources/subscribe`；Streamable HTTP POST 要求 `Mcp-Method` / `Mcp-Name` 头并支持 `x-mcp-header` 参数镜像头；列表/读取结果带 `CacheableResult`（`ttlMs` / `cacheScope`）；`_meta` 文档化 OTel `traceparent` / `tracestate` / `baggage` 透传；规范保留错误码 `-32020` HeaderMismatch、`-32021` MissingRequiredClientCapability、`-32022` UnsupportedProtocolVersion。

Plugento 的 `mcp-gateway`（Go）此前实现 `2025-06-18` 会话式 Streamable HTTP（`initialize` + `Mcp-Session-Id`），Mock MCP 与测试也固定 `2025-06-18`。若不升级，网关无法接入新的无状态 MCP Server / 客户端，也无法把协议级 HITL（MRTR）与长任务（Tasks）映射到工作台确认与后台任务中心。

## 决策

1. **网关作为双栈 MCP 客户端，自动协商协议版本（`internal/mcp`）**：
   - HTTP 客户端首次连接先以 `2026-07-28` 无状态 `server/discover`（`_meta` 携带协议版本、clientInfo、clientCapabilities 与 trace 字段，头 `MCP-Protocol-Version: 2026-07-28`、`Mcp-Method: server/discover`）探测：返回合法 `DiscoverResult` 时进入现代模式（选择 `2026-07-28`）；`UnsupportedProtocolVersionError(-32022)` 列出旧版支持时回退对应版本的 `initialize` 握手；HTTP 400/404 的规范保留错误码视为现代 Server；其余（404 纯文本、HTTP 200 + `-32601`、非法 discover 结果）回退 `2025-06-18` `initialize` + `Mcp-Session-Id`。
   - stdio 客户端同样先发 `server/discover` 探测，返回合法 `DiscoverResult` 或规范保留错误码进入现代模式，否则回退 `initialize`。
   - 现代模式每个请求注入 `_meta`（协议版本、客户端身份、`clientCapabilities`：`elicitation.form`、`sampling` 与扩展 `io.modelcontextprotocol/tasks`），携带匹配的 `MCP-Protocol-Version`、`Mcp-Method` 与（`tools/call` 的）`Mcp-Name`（非安全 ASCII 用 `=?base64?...?=` 编码），不再发送 `Mcp-Session-Id`；解析 `resultType`（缺省按 `complete`，未知值报错）。
   - 解析工具 `inputSchema` 的 `x-mcp-header` 注解（仅允许 properties-only 链上的 string/integer/boolean，空/非法 token/重复/嵌套于 items 或组合关键字等非法定义按规范把该工具排除出 `tools/list`），调用时镜像为 `Mcp-Param-{Name}` 头（按规范编码）。
   - `mcp.Client` 统一暴露 `Discover`、`ContinueCall`（MRTR 重试携带 `inputResponses` + `requestState`）、`GetTask` / `UpdateTask` / `CancelTask`、`Listen`（`subscriptions/listen`）、`ProtocolVersion` 与 `ToolsCacheInfo`。
2. **数据面扩展（`/v1/mcp/*`，仍内部 Bearer Token）**：
   - `POST /v1/mcp/tools/call`：请求接受可选 `inputResponses`、`requestState` 与 `traceparent` / `tracestate` / `baggage`；响应新增 `resultType`（`complete` / `input_required` / `task`）、`inputRequests`、`requestState`、`task` 与 `protocolVersion`。`input_required` 与 `task` 以 HTTP 200 返回并写调用日志（状态 `INPUT_REQUIRED` / `TASK`），不视为失败；调用方带 `inputResponses`/`requestState` 重试同一工具即为 MRTR 第二轮（无状态，新 JSON-RPC id）。
   - `POST /v1/mcp/tools/list`：响应新增 `protocolVersion`、`cacheTtlMs`、`cacheScope`、`cached`；在 `ttlMs` 新鲜期内直接返回缓存工具清单（cacheScope 语义为单 Server 缓存）。
   - `POST /v1/mcp/server/discover`：代理 `server/discover`（旧版 Server 返回由 `initialize` 合成的版本/能力/身份）。
   - Tasks 扩展：`POST /v1/mcp/tasks/get`（代理 `tasks/get`，完成后把 `result` 归一化为 `content` / `structuredContent` / `artifacts` 并复用产物上传回调）、`POST /v1/mcp/tasks/update`、`POST /v1/mcp/tasks/cancel`。
   - OTel：数据面请求的 `traceparent` / `tracestate` / `baggage` 写入请求上下文，现代请求写入 `_meta` 同名字段并同时作为 HTTP 头传播到上游；旧版 Server 亦收到 W3C HTTP 头。
3. **订阅与缓存**：
   - `tools/list` 解析 `ttlMs` / `cacheScope` 并持久化到 Server 记录（SQLite 增列 `protocol_version` / `cache_ttl_ms` / `cache_scope` 并对既有本地库 `ALTER TABLE` 补列；Redis 存储随 JSON 自动扩展），`ServerView` 与管理端展示协商协议版本与缓存元数据（无数据库迁移：不改 Java/Flyway 迁移，仅网关本地存储）。
   - 现代 Server 在 `server/discover` 中声明 `capabilities.tools.listChanged=true` 时，网关在工具刷新成功后后台打开 `subscriptions/listen`（`toolsListChanged: true`），收到 `notifications/tools/list_changed` 时广播 `tools.changed` 事件并刷新工具缓存。
4. **Plugento 侧衔接（最小可用，不改 Run 状态机）**：
   - `McpCallResult` 增 `resultType` / `inputRequestsJson` / `requestState` / `taskJson`（保留三参构造兼容 stdio 插件）；`McpGatewayCallRequest` 增 `inputResponsesJson` / `requestState` / `trace*`（保留旧构造重载）；新增 `McpTaskRequest` / `McpTaskView` / `McpDiscoverView` 与 `McpGatewayClient` 默认方法。
   - `HttpMcpGatewayClient` 透传 MRTR 字段与 W3C Trace Context（未显式提供时按 Run 的确定性 `traceId` 派生 `traceparent`），实现 `getTask` / `updateTask` / `cancelTask` / `discover`。
   - `GatewayMcpToolProvider`：`input_required` 转为面向模型的确认/澄清说明（elicitation → 用户确认/澄清文字；sampling → 模型采样请求摘要），`task` 转为后台任务句柄说明；确认卡由既有 `PolicyProvider` 决定，不因 MRTR 绕过确认策略。
   - Tasks → 后台任务中心：`HttpMcpGatewayClient` 收到 `resultType=task` 且带工作区上下文时，按幂等键 `mcp-task:<serverRef>:<taskId>` 入队 `MCP_TASK_POLL` 后台任务；`McpTaskPollHandler` 轮询网关 `tasks/get`：非终态抛异常触发任务中心退避重试（最多 30 次），`completed` 成功结束，`failed` 抛异常进入死信/重试，`input_required` 记录后结束（等待上游补充）。
   - **边界（已知未做）**：本期不自动把 MRTR `elicitation/create` 接入工作台确认卡并自动重试原工具（确认/澄清文字先回传给模型与用户）；`sampling/createMessage` 不自动调用模型网关补全（仅摘要回传）；`input_required` 的任务不自动 `tasks/update`。
5. **管理端**：MCP 网关页 Server 卡片展示 `MCP <protocolVersion>` 标签、协议行与 `ttlMs/cacheScope`；调用日志状态支持 `待补充输入`（INPUT_REQUIRED）与 `后台任务`（TASK）；插件页「从 MCP 网关接入」下拉与提示展示每个 Server 协商到的协议版本。
6. **Mock MCP 与文档**：`plugento-mock-mcp` 升级为双栈 Server（现代 `server/discover`、`_meta`/头校验与 `-32020`/`-32022` 错误码、`resultType`、`CacheableResult`、MRTR 工具 `ask_confirm` / `ask_sampling`、Tasks 工具 `start_task` 与 `tasks/get|update|cancel`、`subscriptions/listen` + `trigger_tools_changed`、`whoami` 回显 `_meta` 与协议头；旧版 `initialize` 路径保持兼容）。同步 `mcp-gateway/README.md`、`docs/plugin-development.md` 与网关插件模板。

## 后果（正面 / 代价 / 约束）

- 正面：网关可同时接入 2026-07-28 无状态 Server 与存量 2025-06-18 Server，无需拆分部署；每个 Server 协商结果可观测；MRTR 与 Tasks 有可用的数据面/后端代理链路；工具清单可按 `ttlMs` 缓存并支持 `subscriptions/listen` 推送失效；OTel trace 上下文可跨 MCP Server 透传；Mock MCP 可用于端到端联调与兼容性回归。
- 代价：`mcp-gateway` 本地 SQLite/Redis 记录增加 3 个字段（无 Java/Flyway 迁移）；每个现代请求多 `_meta` 构造与头校验；`tools/list` 缓存可能延迟感知上游变化（受 `ttlMs` 与健康探测/订阅刷新约束）；Tasks 轮询依赖后台任务中心调度间隔与退避（默认初始 30s）。
- 约束：`cacheScope=private` 时网关不跨授权上下文共享缓存（当前仅按 Server 维度的工具清单缓存，工作区凭据覆盖场景仍按工作区各自客户端刷新覆盖）；`x-mcp-header` 仅 HTTP 现代模式镜像，stdio 忽略；旧版 Server 不下发 `resultType` / `ttlMs`，网关按 `complete` / 不缓存处理；MRTR 与 Tasks 仅现代协议可用，旧版 Server 调用返回普通结果或网关 502；工作区凭据覆盖与 `discover` 缓存按客户端实例隔离。

## 备选方案与否决原因

- **直接切换到 2026-07-28、不再兼容 2025-06-18**：存量企业 MCP Server 与托管 stdio 插件大多仍为 `initialize` 握手，一刀切会破坏现有插件；双栈探测（现代优先、失败回退）代价可控。
- **在网关内部自动循环完成 MRTR（替客户端收集 elicitation/sampling）**：网关不持有用户会话与模型网关凭据，无法完成人工确认或模型补全；透传 `input_required` 给 Plugento/调用方更符合无状态规范，也保留后续接入工作台确认卡的扩展点。
- **网关维护 Tasks 状态机**：Tasks 任务是 Server 签发的不透明句柄，由上游 Server 持有；网关只做无状态代理 + 后台任务中心轮询，避免第二套任务状态。
- **为协商版本新增数据库迁移**：协议版本属于网关本地 Server 元数据，放在网关 SQLite/Redis 即可，无需改动业务库与 Flyway 迁移；`V20270110000000__mcp_2026.sql` 本次无需使用。
- **在网关内把 OTel trace 上下文补全/改写**：网关是透明代理，只透传上游调用方提供的 traceparent/tracestate/baggage，避免伪造 span。

## 实现记录（0.0.2-rc.2）

- Go `mcp-gateway`: `internal/mcp/protocol.go`（协议常量、`_meta`/clientCapabilities、头值 base64 sentinel、`x-mcp-header` 校验与提取、TraceContext、Discover/Cacheable 类型、订阅过滤器）；`http.go`（双栈协商、无状态请求、MRTR/Tasks/Discover/Listen）；`stdio.go`（双栈探测 + 通知路由）；`internal/gateway/{data.go,mcp2026.go,gateway.go,admin.go}`（数据面 MRTR/Tasks/Discover/缓存/OTel、`tools.changed` 订阅刷新、ServerView 协议与缓存字段）；`internal/domain`、`internal/store/{store.go,redis.go,backend.go}`（`SetServerProtocol`，SQLite 补列）。
- Mock MCP：`mcp-gateway/cmd/plugento-mock-mcp/main.go` 双栈 + 新工具与订阅流。
- Java：`McpCallResult` / `McpGatewayCallRequest` / `McpTaskRequest` / `McpTaskView` / `McpDiscoverView` / `McpGatewayClient`（kernel-api）；`GatewayMcpToolProvider`（kernel）；`HttpMcpGatewayClient`、`McpTaskPollHandler`、`McpGatewayConfiguration`（plugento-web）。
- 前端：`frontend/apps/admin/src/features/mcp-gateway/McpGatewayPanel.tsx`、`frontend/apps/admin/src/features/extensions/{types.ts,ExtensionsPage.tsx}`。
- 测试：Go `internal/mcp/mcp_test.go`（头编码、x-mcp-header、结果类型、现代流程、旧版回退）、`internal/gateway/mcp2026_test.go`（协商/缓存/trace/`server/discover`、MRTR 往返、Tasks 代理、`subscriptions/listen` 刷新）、`cmd/plugento-mock-mcp/main_test.go`（现代发现/头校验/版本错误、MRTR elicitation/sampling、Tasks 与订阅）；Java `GatewayMcpToolProviderTest`、`HttpMcpGatewayClientTest`、`McpTaskPollHandlerTest`。
- 文档：`spec/extensions/mcp-gateway-plugin-spec.md`、`mcp-gateway/README.md`、`docs/plugin-development.md`、`plugins/_gateway-template/README.md`。

## 参考

- MCP `2026-07-28` Key Changes：<https://modelcontextprotocol.io/specification/2026-07-28/changelog>
- MCP MRTR：<https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/mrtr>
- MCP Streamable HTTP：<https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http>
- MCP Versioning / Compatibility：<https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning>
- MCP Tasks extension：<https://modelcontextprotocol.io/extensions/tasks/overview>
- `mcp-gateway/internal/mcp/protocol.go`、`mcp-gateway/internal/gateway/mcp2026.go`、`backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/HttpMcpGatewayClient.java`

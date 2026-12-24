# 专题：MCP 网关 OpenAPI 源（REST 接口零改动接入）

> 状态：方向构思 / `0.0.1-rc.3` 候选（2026-12-23，讨论稿，未进 `spec/`）
> 相关：`spec/extensions/mcp-gateway-plugin-spec.md`、[ADR-0020](../../spec/adr/ADR-0020-mcp-gateway-plugin-contract.md)、[ADR-0021](../../spec/adr/ADR-0021-mcp-gateway-redis-shared-state.md)、`.agent/topics/team-collaboration.md`

## 1. 为什么做这个方向

- 起点：开源项目 **FastAPI-MCP**（约 1.18 万 star）在 FastAPI 应用里加两行代码，扫描现有路由、参数类型与 Pydantic 模型，自动把 REST 接口暴露成 MCP 工具；描述复用 summary/字段说明，鉴权复用 `Depends`。解决的问题是「为了接 MCP 把几十个业务接口重新写一遍 Tool Wrapper」。
- 现状：我们的 MCP 网关只支持 `http` / `stdio` 两种 Server 源，前提是**对端已经是 MCP Server**。业务系统如果是现成 REST（FastAPI、Spring、Go、.NET…），今天要么业务侧自己挂 FastAPI-MCP（Python 专属，且要改业务应用），要么手写 MCP Server 包装层。
- 目标：**业务侧零改动**，管理端在网关登记 OpenAPI 文档地址即可生成工具、勾选白名单并调用；鉴权、限流、熔断、日志、SSE 流转、审计全部复用网关现有能力。

## 2. 方案取舍（2026-12-23 讨论）

| 方案 | 谁做转换 | 结论 |
| --- | --- | --- |
| **形态 1：网关内置第三类 Server 源 `openapi`** | 网关 | **纳入 rc.3 规划（本专题）**：不改业务系统，任何有 OpenAPI 的后端都能接，凭据与治理只归网关 |
| 形态 2：业务侧挂 FastAPI-MCP | 业务应用 | 不选为平台方案：只适用 Python FastAPI，要改业务代码加依赖；属于业务侧自助选项，不阻塞 |
| 形态 3：平台部署独立 OpenAPI→MCP 适配器，登记成现有 `http` 源 | 适配器进程 | 过渡备选：网关和 Plugento 零改动，但多运维一个进程，凭据要经适配器二传 |

非目标：不做代码生成、不替换 `http`/`stdio` 源、不改变「确认决策留在 Plugento 内核」的边界。

## 3. 现有基础（代码事实）

- 网关（`mcp-gateway/` Go 模块）：Server 源 `http`（Streamable HTTP/SSE MCP）与 `stdio`（托管子进程）；`mcp_servers` / `mcp_call_logs`；`secretHeaders`/`secretEnv` 加密保管 + 按 workspace 覆盖（`mcp_server_workspace_credentials`）；OAuth/OBO（`mcp_server_oauth`）；每 Server 限流、熔断、60s 健康探测、SSE 流转事件、管理端试调用 `POST /admin/api/servers/{ref}/tools/call`、产物上传回调；数据面 `POST /v1/mcp/tools/list`、`POST /v1/mcp/tools/call`。
- Plugento 侧：插件清单 `mcp.transport=gateway` + `mcp.serverRef` + `mcp.tools` 白名单；`GatewayMcpToolProvider` 加 `{pluginId}__` 前缀；Agent 级 `plugin_keys_json` 过滤与 `TOOL_NOT_ALLOWED` 二次校验；`trustLevel` + MCP annotations 决定确认策略；管理端「从 MCP 网关接入」一键生成插件（`POST /api/v1/extensions/gateway`）。
- 缺口：`backend/` 目前没有引入 springdoc/OpenAPI（grep 无命中）；自研 Spring 服务要作为 OpenAPI 源，需业务侧先暴露 `/v3/api-docs`（或提供静态 `openapi.json`）。用户级鉴权：数据面已透传 `userId`，`userToken` 仍为预留。

## 4. 设计草案

### 4.1 登记与文档拉取

- `mcp_servers` 增加源类型（`type=http|stdio|openapi`）与 OpenAPI 配置：文档地址 `specUrl`（或直接上传 JSON）、可选 `baseUrl`（覆盖文档 `servers`）、复用 `headers`/`secretHeaders` 作为文档拉取与业务调用的鉴权凭据。
- 拉取 OpenAPI 3（首版仅 JSON，YAML 待定）；解析结果缓存（`tools_json` 同类），支持手动刷新与定时刷新；拉取失败写 `lastError` 并参与健康状态展示，不静默用旧文档。
- `specUrl` / `baseUrl` 只能由 ADMIN 配置并审计；仅允许 `http(s)`，默认拒绝回环/链路本地地址（防 SSRF），可配内网白名单。

### 4.2 operation → tool 映射

| 项 | 规则 |
| --- | --- |
| 工具名 | `operationId`；缺失时 `method + path` 归一化为 snake_case；去重、≤64 字符 |
| 描述 | `summary` + `description` 拼接；缺失时管理端标「缺描述，建议补齐」 |
| 入参 schema | path/query/header parameters + `requestBody`（`application/json`）合成一个 object JSON Schema；合并 required；剔除鉴权头参数 |
| annotations | `GET`/`HEAD` → `readOnlyHint=true`；`POST`/`PUT`/`PATCH`/`DELETE` → `readOnlyHint=false, destructiveHint=true`；仅 `builtin`/`verified` 可信，`community` 仍全确认 |
| 暂跳过 | 非 JSON 请求体（multipart 文件上传留后续）、无 schema 的 body |

### 4.3 白名单与暴露范围

- **默认全部不暴露**：管理员在管理端看到 operation 列表后勾选，勾选结果成为该 Server 的暴露白名单（与 `mcp.tools` 同思路；插件清单的 `mcp.tools` 继续二次收窄）。
- 导入预览对 `DELETE`/写操作标破坏性；路径含 `admin`/`actuator`/`internal` 等提示高风险，不自动勾选。
- 试调用沿用现有管理端试调用接口；从网关目录一键接入生成插件流程不变。

### 4.4 调用转发

- 按参数 `in`（path/query/header/body）把工具入参填回 HTTP 请求发出；URL = `baseUrl`（或文档 server）+ path；超时沿用 `timeoutSeconds`，受网关上限约束。
- 响应归一化：JSON body 放 `structuredContent`，`content` 给简短文本摘要；HTTP 错误或 `isError` 返回可读错误文本，不回传堆栈与密钥。
- 鉴权只由网关注入（`secretHeaders` / workspace 覆盖 / OAuth-OBO 的 `Authorization: Bearer`），不复刻业务应用自身鉴权。
- 产物回调首版不接（OpenAPI 响应文件暂不自动转为 Run 产物）。

### 4.5 治理复用

限流、熔断、健康探测、`mcp_call_logs`、SSE 流转图、审计、`workspaceId`/`runId`/`toolCallId` 对齐全部走现有链路，不新增并行机制。

## 5. 分阶段建议

**Phase A · 最小可用**
- 仅 JSON OpenAPI 3；只勾选 `GET` 只读接口；固定 headers 凭据；管理端支持登记、拉文档、勾选工具、试调用。
- 验收：登记一个 FastAPI 服务的 `/openapi.json`，勾选 2 个 GET 接口 → 从网关目录接入为插件 → 工作台调用成功，调用日志与 SSE 可见，只读自动执行、写接口走确认卡的规则保持正确。

**Phase B · 写操作与完整参数**
- path/query/body 全映射；POST/PUT/PATCH/DELETE；annotations 推断与 `trustLevel` 约束；工作区凭据覆盖、OAuth/OBO 接入；刷新策略完善。
- 验收：写接口被勾选时必须确认；不同工作区走不同凭据。

**Phase C · 增强（可裁剪）**
- YAML 文档、多 `servers` 选择、分页与大响应处理、multipart 文件上传与产物回调、用户级令牌（依赖 `userToken` 透传链路）。

## 6. 待拍板

1. 存储：`mcp_servers` 加 `type`/`spec_json` 列，还是新表存 OpenAPI 源配置与工具白名单？
2. 首版是否只收 JSON、不收 YAML？
3. 是否允许在数据面按请求指定 `specUrl`（建议不允许，只认管理端登记的 Server）？
4. 写操作默认不勾选、路径含 `admin` 的强制二次确认，是否接受？
5. 响应体过大时的截断上限与 `structuredContent` 约定。

## 7. 风险

- **SSRF**：`specUrl`/`baseUrl` 由 ADMIN 配置并审计，限制协议与目标网段。
- **误暴露管理端写接口**：默认全不选 + 破坏性标记 + 高风险路径提示；绝不自动全量暴露。
- **描述质量**：OpenAPI summary/字段 description 差会拉低模型选工具准确率；管理端提示补齐，验收看描述完整度。
- **用户级鉴权缺口**：`userToken` 预留未接登录链路，需要用户级权限的业务接口首版只能走服务级凭据。
- **文档漂移**：业务接口变更后工具列表靠刷新/健康探测同步，缓存失效策略要覆盖「文档拉取失败」场景。

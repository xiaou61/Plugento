# ADR-0042 · MCP 网关 OpenAPI 源（第三类 Server 源）

- 状态：Accepted
- 日期：2026-12-24
- 相关：[总体架构 §3.3](../architecture/overview.md)、[API 规格 §5.4](../api/api.md)、[安全与配置 §5.5](../operations/security-and-config.md)、[ADR-0021 MCP 网关 Redis 共享状态](ADR-0021-mcp-gateway-redis-shared-state.md)

## 背景

原「明确不纳入 rc.3」的 MCP 网关 OpenAPI 源现纳入 rc.3：网关加第三类 Server 源 `openapi`，把 REST 接口零改动接入为 MCP 工具。主要风险是 SSRF 与管理端写接口误暴露。

## 决策

1. **登记与存储**：Server `transport` 新增 `openapi`；`url` 存 OpenAPI 文档地址（首期只接收 JSON，`baseUrl` 可选，覆盖文档 `servers[0]`）。OpenAPI 配置与操作缓存存储在 `mcp_openapi_servers` 表（SQLite/Redis 双后端 `OpenAPIConfig`，含 `BaseURL` 与 `Operations[]`），沿用现有 Server 生命周期与 CRUD。
2. **SSRF 防护**：`validateOpenAPIURL` 只允许 http/https；默认拒绝回环、私网（RFC1918/ULA）、链路本地/元数据地址；需访问内网文档时显式设置 `PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE=true` 或 `PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOWED_HOSTS`（逗号分隔域名白名单）；拉取与每跳响应都受超时/大小限制。
3. **operation → tool**：`operationId`（缺省由 method+path 生成）命名工具，`summary+description` 作描述，path/query/header 参数与 JSON requestBody 合成入参 schema；`GET/HEAD` 推断只读，其余标 `destructive`；路径含 `admin/actuator/internal` 等标 `highRisk` 提示。
4. **白名单默认全关**：刷新只解析并保存 operations，`enabled` 默认 false；数据面 `tools/list`（`enabledOpenAPITools`）只返回管理员勾选的工具。管理端 `GET /servers/{ref}/tools` 返回 `{operations, tools}`，`PUT /servers/{ref}/tools {tools:[name...]}` 更新白名单并重写 Server 工具缓存（审计沿用既有管理端操作）。
5. **调用转发**：`callOpenAPI` 按参数位置回填 path/query/header/body，鉴权由网关注入（固定 headers / `secretHeaders` / 工作区凭据覆盖 / OAuth），复用现有 RequestLog、限流、熔断、健康探测与产物回调。
6. **管理端 UI**：MCP 网关登记弹窗增加 `openapi` 传输、OpenAPI 文档 URL 与 Base URL；「工具清单」抽屉对 openapi 源展示操作列表与暴露开关、保存白名单按钮。

## 后果（正面 / 代价 / 约束）

- 正面：REST 服务无需改造成 MCP 即可被 Agent 调用，且默认不暴露任何操作，误暴露面小。
- 代价：OpenAPI 描述质量影响工具可用性；文档漂移需手动「刷新工具」；YAML、multipart 与用户级 `userToken` 转发留待后续增量。
- 约束：数据面不允许按请求指定 `specUrl`，只认管理端登记的 Server；SSRF 默认拦截内网，放行需显式环境变量并仅限可信管理员环境。

## 备选方案与否决原因

- 放 `mcp_servers` 加列：OpenAPI 的 operations 列表较大且结构独立，新表更清晰且不影响既有 SQLite 迁移路径。
- 允许 YAML：需新增 YAML 解析依赖与别名展开风险，首期只收 JSON。

## 参考

- `mcp-gateway/internal/gateway/openapi.go`、`internal/store/openapi.go`、`internal/domain/openapi.go`

# MCP 网关（可选）

> 本页只在部署启用了 MCP 网关并接入 Plugento 后出现（「能力接入 → MCP 网关」）。它把企业里已有的 MCP Server 统一登记、鉴权、代理与治理，再以插件的形式接入给 Agent 使用。

![MCP 网关：Server 卡片、工具与实时流转](/images/08-mcp-gateway.png)

## 页面内容

- **实时流转**：顶部 SVG 实时展示「Plugento Agent → MCP 网关 → MCP Server」的调用路径，进行中 / 成功 / 失败用不同颜色流动，Server 节点显示调用中、完成耗时、产物数与失败原因；断线会自动重连。
- **MCP Server 卡片**：显示名称、传输方式（http / stdio / openapi）、URL 或命令、超时、工具标签、密钥项、最近错误与启停状态；命中熔断或配置了 OAuth 时会显示对应标签。
- **调用日志**：分页列出每次工具调用的时间、Server、工具、状态、耗时与关联 Run，支持按 runId / toolCallId 筛选，并可跳到 Plugento 运行记录详情。

## 登记 MCP Server

点「登记 MCP Server」，按传输方式填写：

- **http**：URL、请求头、密钥请求头；
- **stdio**（由网关托管进程）：启动命令（每行一个参数）、工作目录、环境变量、密钥环境变量；
- **OpenAPI（REST 接口零改动接入）**：填写「OpenAPI 文档 URL（JSON）」，可选「Base URL（可选）」覆盖文档里的服务地址；
- 超时时间与是否启用。

所有密钥字段加密保存、只写不回显，列表只显示是否已配置。

> [!NOTE]
> OpenAPI 源只接收 JSON 格式文档，YAML、multipart 上传与用户级用户令牌转发暂不支持。文档地址受 SSRF 防护：默认拒绝回环地址、内网与私网地址、链路本地与云元数据地址；确需访问内网文档时，请运维显式设置 `PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE=true` 或用 `PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOWED_HOSTS` 配置域名白名单，并限定在可信管理员环境使用。

## OpenAPI 源

除了 MCP Server，网关还支持把现有 REST 接口按 OpenAPI 文档接入为工具（第三类 Server 源 `openapi`）：

1. 按上面「登记 MCP Server」选择 OpenAPI 传输并保存，然后点 Server 卡片的「刷新工具」，网关会拉取 OpenAPI 文档并解析出操作列表（operationId 作为工具名，缺省由方法 + 路径生成；摘要与描述作为工具说明；路径/查询/请求头参数与 JSON 请求体合成入参）。
2. 打开「查看工具」抽屉查看每个操作：显示操作名、HTTP 方法、路径与标签。网关会按方法推断类型——`GET` / `HEAD` 标为「只读」，其余标为「破坏性」；路径包含 `admin`、`actuator`、`internal` 等敏感段时标为「高风险路径」。
3. **默认全部不暴露**：所有操作初始都是关闭状态，只有打开对应开关并点「保存白名单」，被勾选的操作才会出现在网关数据面并开放给 Agent。写操作与高风险路径请谨慎开启。
4. 保存白名单后，按下方「接入给 Agent」的流程：在「插件管理」点「从 MCP 网关接入」，选择该 Server 与要开放的工具（白名单中已勾选的操作才会出现在清单里），生成插件并授权给目标 Agent。

其他规则：

- 调用转发时鉴权由网关注入：固定请求头、密钥请求头与工作区凭据覆盖沿用 Server 配置（OAuth/OBO 仅支持 HTTP 传输的 MCP Server，OpenAPI 源不支持）；同时复用网关的限流、熔断、健康探测、调用日志与产物回调。
- 上游接口文档更新后，需手动点「刷新工具」重新解析；OpenAPI 描述质量会影响 Agent 选对工具与参数。
- 数据面不允许按请求临时指定 OpenAPI 文档地址，只认管理端登记的 Server。

## Server 卡片操作

| 操作 | 说明 |
| --- | --- |
| 查看工具 | 普通 MCP Server 按工具展示名称、只读/写操作/破坏性标签、描述与入参 Schema，每个工具都可以**试调用**（填 JSON 参数，可选带工作区 ID、用户 ID、用户令牌），直接查看返回内容、结构化结果与产物，走的是和 Agent 完全相同的网关链路；OpenAPI 源展示操作列表与暴露开关，勾选后点「保存白名单」生效（见下方「OpenAPI 源」） |
| 刷新工具 | 重新拉取该 Server 的工具清单；OpenAPI 源会重新拉取并解析 OpenAPI 文档 |
| 工作区凭据 | 为指定工作区保存一份凭据覆盖（覆盖 Server 级默认凭据），保存/清除立即生效 |
| OAuth/OBO | 配置令牌换取模式：`client_credentials`、`token_exchange` 或 `obo`，填写 Token URL、Client ID/Secret、Scope/Audience 与 OBO 用户 ID 参数（仅支持 HTTP 传输的 MCP Server） |
| 编辑 / 删除 | 修改 Server 配置或删除登记 |

## 接入给 Agent

MCP 网关本身不直接暴露给模型，需要接入成插件：

1. 打开「能力接入 → 插件管理」，点「从 MCP 网关接入」；
2. 选择要接入的 MCP Server、开放给 Agent 的工具，以及可信等级（如「已验证」）；
3. 系统自动生成并安装接入包，插件卡片上会标注「网关接入」；
4. 在「Agent 市场」编辑目标 Agent，在「可用插件」里勾选这个接入插件。

之后 Agent 调用这些工具时同样经过确认策略：写操作需要业务员在确认卡上同意。如果工具返回文件，网关会回调并把产物登记到工作台「产出文件」中。

## 治理

- 每个 Server 有独立的限流与熔断：超限返回 429，连续失败触发熔断（503）并在半开状态探测恢复；后台会定期做健康探测。
- 访问令牌有缓存并在失效时自动重试。
- 全部配置变更与凭据更新都会写入操作日志，密钥不回显。

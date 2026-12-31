# 专题：大规模工具治理与两阶段工具发现（Meta-Tool）方案

> 状态：已随 `0.0.2-rc.1` 实现 T1/T2/T3/T4（2026-12-31）——规格见 [ADR-0090](../../spec/adr/ADR-0090-tool-governance-meta-tool.md)；T5 用户令牌透传 / T6 长任务异步兜底按触发条件后续另立 ADR；本文保留原始讨论与设计记录
> 缘起：公众号「工程边界」《MCP 接入很简单，但挂满 50 个工具必翻车：Agent 两阶段 Meta-Tool 架构实战》（2026-12-27）带来的启发
> 相关：[ADR-0035 工具与文档渐进披露](../../spec/adr/ADR-0035-progressive-tool-and-doc-disclosure.md)、[ADR-0026 上下文预算与模块工具](../../spec/adr/ADR-0026-context-budget-and-module-tools.md)、[ADR-0020 MCP 网关插件契约](../../spec/adr/ADR-0020-mcp-gateway-plugin-contract.md)、[extensions-and-slots.md](../../spec/extensions/extensions-and-slots.md)、[agent-run-anomaly-insight.md](agent-run-anomaly-insight.md)

## 0. 一页结论

文章说的是「工具过 30~50 个后必然翻车」：schema 撑爆 Token、相似工具反复摇摆、首字延迟飙升；解法是两阶段 Meta-Tool（`search_tools` 动态发现 → `execute_tool` 统一执行）＋ 工具瘦身三条 ＋ 企业网关三块短板。

Plugento 的底子在 rc.3 已经按同一方向做过：ADR-0035 渐进披露就是「常驻工具 + 命名空间目录 + `tool_search` / `tool_describe` 按需展开」的两阶段发现，MCP 网关的按需绑定（`mcp.tools` 白名单 + Agent `pluginKeys` + 工作区启停）、限流、熔断、调用日志也都在。**不需要照搬 `execute_tool`，也不必新开模块**；文章真正指出的缺口有 5 个，按性价比排：

1. **可修正报错（T1，P0，纯局部改动）**：未知工具只回「未知工具：xxx」，异常统一「工具执行失败：<原异常>」，MCP 侧原样透传。文章要求每条报错都告诉模型下一轮怎么改。
2. **检索质量（T2，P0 无契约版 + P1 别名契约版）**：`tool_search` 是整串子串匹配（名字 / 短名 / 描述），`query="查订单"` 搜不到 `get_order_status`，`query="order status"` 也匹配不到带下划线的 `order_status`。文章建议别名同义词 + 混合检索；我们先做「拆词 + 别名」，语义排序列 P2。
3. **返回值裁剪（T3，P1，约定为主）**：内核只有一条 `contextWindow*0.8/4` 的兜底截断（默认 128000 上下文 → 约 2.56 万 token 才动手），宽表 JSON 基本整坨进上下文。按文章做「白名单 + 状态码语义化」，应落在插件封装约定与模板，而不是内核。
4. **用户令牌透传（T5，P1）**：网关支持 `token_exchange` / `obo`（`oauth.go`），但内核 `ToolGatewayImpl` 构造 `ToolInvocationContext` 时 `userToken` 恒传 `null`，对话路径只带 `userId`——依赖 `subject_token` 的流实际不可用，只能靠 `client_credentials` / `userIdParam`。这是文章「权限穿透」里我们唯一没闭上的口子。
5. **长任务异步兜底（T6，P2）**：网关超时直接 `fail`，模型可能误判失败重试。属于新机制，先做零成本的超时文案（「结果未知，不要重复调用」），完整 `pending + task_id + 幂等键` 列为 P2。

另有两条「防回归 / 观察项」：常驻模块工具最多已有 8 个（文章建议 3~5），再加就要先看 `toolsSchemaTokens` 预算；提示词前缀缓存（文章卖点）在我们「披露后直接调用」的模式下工具段每 Run 会变化一次，影响未实测，不改架构。

明确不做：改成 `execute_tool` 统一代理（理由见 §4.1）、向量语义工具检索、网关层通用 JSON 字段裁剪、工具 schema 截断、LLM 辅助选工具。

## 1. 文章做法速览

| 维度 | 文章的做法 |
| --- | --- |
| 三类症状 | 50~100 个工具 schema 吃掉 2 万+ Token 且每轮重复付费；`get_user_by_id` / `query_user_profile` 之类相似工具摇摆乱调；预填充变长导致 TTFT 飙升 |
| 三个误区 | OpenAPI 1:1 转 MCP（字段晦涩、返回冗余）；报错太「后端」（400 / NPE 堆栈，模型盲猜重试）；本地 stdio 直接搬生产（用户身份、多租户、连接池） |
| 两阶段 Meta-Tool | 只暴露两个元工具：`search_tools(query, top_k=5)` 在检索阶段按用户/角色过滤后返回 3~5 个候选 Schema；`execute_tool(tool_name, args)` 由网关做 Schema 校验、鉴权穿透、限流熔断与路由 |
| 两个红利 | 常驻工具固定约 500 Token，前缀 KV Cache 命中率高；「3~5 个超高频核心工具常驻 + 长尾走两阶段」热冷分层 |
| 工具瘦身三原则 | 聚合而非原子化（按业务意图封装复合工具）；返回值裁剪（字段白名单 + 状态码语义化，50 字段 → 5 字段）；面向修正的报错（带格式 / 枚举候选） |
| 网关三块短板 | 权限穿透（每次调用透传真实用户身份 OAuth/JWT，不做全局超管 Token）；按需绑定（按角色/域/租户白名单，且过滤发生在检索阶段）；超时与异步兜底（超 5~10s 返回 `pending + task_id`，配幂等键） |

## 2. 现状诊断（代码事实）

| 文章要求 | Plugento 现状 | 结论 |
| --- | --- | --- |
| 两阶段工具发现 | ADR-0035：`tools.progressive` 默认关（`PlatformSettingsService` L125–127）；开启后 NATIVE Run 只下发常驻工具 + `tool_search` / `tool_describe`（`ToolDiscoveryToolProvider`，`limit` 默认 8 最大 20，`describe` 单次 10） | ✅ 有 |
| 披露后可直接调用 | `ToolDisclosureRegistry`（进程内、每 Run 最多 200 个、512 个 Run），`ToolGateway.disclosedTools` + `DefaultHarnessEngine.runLoop` L77–80 每步按 name 合并 | ✅ 有（不是 `execute_tool`，见 §4.1） |
| 常驻 + 长尾分层 | `ChatService.pinnedTools` L2390–2427：所有可用模块工具 + 点名技能 `skills[].tools` 声明并匹配到的工具；其余折叠为【可用工具目录】按命名空间一行（`buildToolCatalog` L2433+，`tools.catalogMaxTokens` 默认 1500） | ✅ 有；常驻模块工具最多 8 个（§4.5） |
| 检索期权限过滤 | `ToolDiscoveryToolProvider.candidates` L129–137：`toolRegistry.listDescriptors(workspaceId, allowedPlugins)`，工作区启停 + Agent `pluginKeys` 先过滤再搜；`tool_describe` 未找到/未授权统一报错不区分（L227–230） | ✅ 有 |
| 检索质量（别名/同义词/向量） | `search` L171–185 只做 `name` / 短名 / `description` 的整串 `contains`；插件清单 `mcp.tools` 只是白名单（`ExtensionManager.PluginMcp` L33–40），没有别名入口 | ❌ 缺口（T2） |
| 工具契约瘦身（聚合/裁剪/报错） | 模块工具自己写短描述；插件 / MCP 工具描述与返回原样透传。结果只在 Harness 兜底截断：`max(200, contextWindow*0.8/4)`（`DefaultHarnessEngine` L135–138，默认上下文 128000 → 约 25600 token） | ⚠️ 粗（T3） |
| 可修正报错 | 内核固定话术：「未知工具：<name>」（`ToolGatewayImpl` L92）、「当前 Agent 未授权调用该插件工具（TOOL_NOT_ALLOWED）」（L101）、「工具执行失败：<Errors.message>」（L188）；MCP stdio 原样返回 `result.content()` 与 `isError`（`StdioMcpHost.SdkSession.callTool` L206）；网关失败文案「工具执行失败：<err>」（`data.go` L188） | ⚠️ 无结构（T1） |
| 参数校验 | 内核不做 JSON Schema 校验：`inputSchemaJson` 只用于下发模型（`OpenAiCompatibleModelProvider` L195–208）与工具元数据；非 JSON / 非对象参数在 `StdioMcpHost.parseArguments` L265–282 抛「工具参数不是合法 JSON / 必须是 JSON 对象」 | 缺口并入 T1 |
| 网关权限穿透 | `McpGatewayCallRequest` 带 `userId` + `userToken`（L4–13）；网关 `serveToolsCall` 写入 `mcp.WithUserContext`（`data.go` L171–173）；`oauth.go` 支持 `client_credentials` / `token_exchange`（缺 `userToken` 直接报错 L69–70）/ `obo`（无 `userToken` 退化为 `client_credentials + userIdParam` L75–84） | ⚠️ 内核 `ToolGatewayImpl` L177 传 `userToken=null`（T5） |
| 网关按需绑定 / 限流熔断 / 日志 | `mcp.tools` 白名单（`GatewayMcpToolProvider` L53–55）+ Agent `pluginKeys` + 工作区启停；`allowRate`（`data.go` L156）、`circuitOpen`（L161）、调用日志 / 产物上传（L212–230）/ SSE | ✅ 有 |
| 超时与异步兜底 | 网关 `context.WithTimeout(requestTimeout(server))`（`data.go` L171），超时走 `fail`（L187–189），无待处理任务 / 轮询 | ❌ 缺口（T6） |
| 提示词缓存 | 请求体只下发 `tools`（`OpenAiCompatibleModelProvider` L195–208），无缓存控制字段；usage 只解析 `prompt_tokens` / `completion_tokens`（L112–116），不读缓存命中；披露后 `mergeTools` 让工具清单在 Run 内增长一次 | 观察项（§4.8） |

补充事实：

- 渐进披露「不改名不截断」：披露返回的 `ToolDescriptor` 原样进后续步骤的 `ModelRequest.tools`（ADR-0035）；披露登记是**靠解析 `tool_search` / `tool_describe` 返回的 JSON** 反推（`ToolGatewayImpl.registerDisclosedTools` L213–239，要求 `name` + `inputSchemaJson` 字段，命名空间索引不登记）——动检索返回结构时必须保住这两个字段。
- 调用安全链（`ToolGatewayImpl.invoke`）：`resolve` 工作区启停 → `pluginKeys`（L95–103）→ `PolicyProvider` 确认 → `ConfirmationGate`，渐进披露不绕过。
- 发现工具描述已提示模型「尽量一次 describe 多个候选工具，减少往返」（`SEARCH_DESCRIPTOR` L46、`DESCRIBE_DESCRIPTOR` L55）；`MAX_STEPS = 20`（`DefaultHarnessEngine` L29），多轮发现更易触顶。
- 模块内工具的工具名/可用性：`knowledge_search`、`memory_save`（功能 `knowledge`）；`ask_user_question`（功能 `intent` 且 `intent.clarify`）；`html_widget`；`python_run`（功能 `code-sandbox`）；`skill_read`（`skills.progressive`）；`tool_search`、`tool_describe`（`tools.progressive`）。

## 3. 目标与非目标

**目标**

- G1（T1）内核产生的工具错误全部「可修正」：能定位、给出下一步动作或合法候选，且不泄露未授权工具名。
- G2（T2）中文业务词 / 带空格短语能命中下划线命名的工具；插件可声明别名；不改 `tool_search` 返回字段（`registerDisclosedTools` 依赖 `name` + `inputSchemaJson`）。
- G3（T5）网关 `token_exchange` / `obo` 在对话工具调用路径可用，且用户令牌不落明文。
- G4 每项改动有单测与集成断言；`ModularityTest` / `ArchitectureGuardTest` / `MigrationVersionFormatTest` 保持通过。

**非目标**

- 不改成 `execute_tool` 统一代理、不改工具命名与 schema。
- 不做向量语义工具检索、不做 LLM 选工具。
- 不在网关层做通用 JSON 字段裁剪。
- 不改 Trace 采样、不采集每轮模型输入（见 [agent-run-anomaly-insight.md](agent-run-anomaly-insight.md)）。
- 不新开 Maven 模块。

## 4. 候选设计

### 4.1 架构判断：保留「披露后直接调用」，不照搬 execute_tool

| 维度 | 文章两阶段（search_tools + execute_tool） | Plugento 现方案（tool_search / tool_describe → 直接调用） |
| --- | --- | --- |
| 模型看到的工具 | 恒 2 个元工具 | 常驻模块工具 + 发现工具，披露后逐步增加 |
| 额外往返 | 执行也走 `execute_tool`（args 变两层） | 发现一次，随后原生 tool_call，名字与 schema 原样 |
| 工具名保真 | 模型把 `tool_name` 填进字符串参数，拼错即失败 | 原生 function name，与 `ToolRegistry.resolve` 一致 |
| 集中校验点 | 网关统一校验 | `ToolGatewayImpl.invoke` 校验链（resolve / pluginKeys / Policy / Confirmation） |
| 前缀缓存 | 工具段恒定 | 披露那一步后工具段变化一次（§4.8） |
| 安全 | 检索阶段过滤 + 执行鉴权 | 检索阶段过滤 + 调用既有校验链（ADR-0035 已保证不放宽） |

结论：`execute_tool` 的两个真实好处（工具清单恒定、集中校验）对 Plugento 都不构成理由——清单恒定的收益未实测，原生 name 反而少一层拼错面；集中校验点已有。除非将来实测缓存收益显著，或 MCP 工具名冲突普遍，否则不改。

### 4.2 T1 可修正报错（P0）

改动都在内核与网关文案，纯局部、不改契约：

1. `ToolGatewayImpl` L92「未知工具」：开启 `tools.progressive` 时追加「请先调用 `tool_search` 检索工具名」；关闭时从当前已授权可用工具里挑与 `call.name()` 最相近的 3 个名字附上（包含关系 / 编辑距离，排序思路复用 `ToolDiscoveryToolProvider.matchRank` L238–248；候选只取 `listDescriptors(workspaceId, allowedPlugins)` 已授权集合）。
2. `ToolGatewayImpl` L101 `TOOL_NOT_ALLOWED`：附「当前 Agent 只被授权了插件 `<allowedPlugins>` 的工具，可用工具见系统提示词【可用工具目录】」——不列未授权工具名。
3. `ToolGatewayImpl` L188 兜底异常：保留原文并追加「请检查参数是否符合该工具的 inputSchema（JSON 对象）」；若 `argumentsJson` 不是合法 JSON，明确说「参数不是合法 JSON 对象」。
4. `ToolDiscoveryToolProvider` L227–230 `tool_describe` 未命中：统一话术保留（不区分不存在/未授权），追加「可用 `tool_search` 按关键词检索，或传 `namespace` 列出索引」。
5. 可选：`ToolGatewayImpl.invoke` 调用前做轻量顶层必填校验——解析 `descriptor.inputSchemaJson()` 的 `required`，只查顶层 key 是否存在，缺字段时直接返回「缺少必填参数：xxx（该工具必填：...）」；不做完整 JSON Schema 校验、不引依赖。
6. 网关超时文案（零成本，与 T6 解耦）：`data.go` L187–189 区分超时（`context.DeadlineExceeded`）→「工具执行超过 <timeoutSeconds>s 超时，结果未知，不要重复调用同一参数；先向用户说明或换查询方式」。
7. 上游 `isError` 内容原样保留（上游负责），不在网关改写。

测试：`ToolGatewayImpl` 目前没有独立单测文件（只有 `ConfirmationGateTest` / `GatewayMcpToolProviderTest` 在 `kernel/tool` 下）；补一个 `ToolGatewayImplTest` 或挂在 `ProgressiveDisclosureIntegrationTest` 增加「未知工具 / 未授权工具 / 非法 JSON 参数」三条报错断言。

### 4.3 T2 检索增强（P0 无契约版 + P1 别名）

**P0（不改清单、不改 `ToolDescriptor`）**

- `search`（L171–185）改为「查询拆词」：按空白与常见标点切分，每个词都要求命中 `name` 的归一化形式（`_` `-` 视作空格）或 `description`（子串、大小写不敏感）；整串命中的排最前（`matchRank` 从 0/1/2 扩为整串命中 > 全名/短名命中 > 描述词命中）；`namespace` 参数与返回结构不变。
- 效果：`query="order status"` 命中 `get_order_status`；中文整词仍需别名（P1）。
- 返回结构保持 `{total, tools:[ToolDescriptor...]}`，保住 `registerDisclosedTools` 依赖的 `name` + `inputSchemaJson`。

**P1（插件声明别名，动契约）**

- 方案 A（推荐）：插件清单 `mcp.tools` 从字符串数组扩展为对象数组 `{ "name": "...", "aliases": ["查订单", "订单状态"] }`，或新增同级 `mcp.toolAliases: { "<toolName>": ["..."] }`；`ExtensionManager.PluginMcp`（L33–40）解析；`GatewayMcpToolProvider` / `McpToolProvider` 传入；`ToolDescriptor` 加 `List<String> aliases`（保留旧 6 参构造器，默认 `List.of()`，现有 12 处 `new ToolDescriptor(` 与测试不受影响）；检索匹配与 `matchRank` 纳入别名。
- 方案 B（更小但更脏）：不加 `ToolDescriptor` 字段，`toolAliases` 只存在 `ExtensionManager`，由 `ToolDiscoveryToolProvider` 按 `origin` 查别名参与匹配；缺点：模块工具无别名、检索与描述数据分离。
- 同步：`spec/extensions/extensions-and-slots.md`、`docs/plugin-development.md`、清单校验器、`ExtensionManagerMcpTest`。
- 语义排序（P2）：`KnowledgeApi.embedText(workspaceId, text)`（kernel-api L142）可复用工作区默认 Embedding，未配置返回 null；`plugento-intent` 的 `KnowledgeIntentEmbeddingProvider` 已是同样用法。但 kernel 调 knowledge API 属隐性耦合，每次检索多一次 Embedding 调用，工具向量还需缓存失效策略，收益未验证，先不做。

### 4.4 T3 返回值瘦身（P1，约定为主）

- 归属：插件 / MCP 封装层，不是内核，也不是网关。
- 文档与模板：`docs/plugin-development.md` 增加「工具返回设计」小节（字段白名单裁剪、状态码转语义文本、长列表 top-N + 引导用参数翻页、大文件走 artifacts——网关已有 `structuredContent.artifacts` 上传与回传，`data.go` L212–230）；`plugins/_gateway-template` 示例工具按此写法；`spec/extensions/extensions-and-slots.md` 加一段推荐约定（非强制）。
- 内核可选兜底：新增设置 `tools.resultMaxTokens`（默认 0 = 沿用现有 `contextWindow*0.8/4` 公式；>0 时取 min），只在 `DefaultHarnessEngine` L135–138 改一处阈值；等实测上下文再决定是否加。
- 不做：网关对上游 JSON 做通用字段裁剪（网关不懂业务语义，误删必填字段会制造更难查的错）。

### 4.5 T4 常驻工具集预算（P1，观察为主）

现状（`tools.progressive=true` 时 `pinnedTools` 把 `listModuleTools` 全部常驻）：

- `knowledge_search`、`memory_save`（功能 `knowledge` 开）
- `ask_user_question`（功能 `intent` 开且 `intent.clarify` 开）
- `html_widget`
- `python_run`（功能 `code-sandbox` 开）
- `skill_read`（`skills.progressive` 开）
- `tool_search`、`tool_describe`（`tools.progressive` 开）

合计最多 8 个，比文章「3~5 个超高频常驻」多。但 ADR-0035 是有意为之：模块工具 schema 小，且是检索入口（`knowledge_search`）或强制交互（`ask_user_question`）；文章口径来自单 Agent 挂几十上百 MCP 工具的场景，不宜机械套用。

做法（先观察后动作）：

- 用现成 Trace `context.budget`（`toolsSchemaTokens` / `toolsPinnedCount` / `toolsDisclosureMode`，`ChatService` L1297–1305）看实际占比；初始工具 schema 明显偏高（例如超过上下文窗口的 5%）再动。
- 若动了，给 `ModuleToolProvider` 加 `defaultPinned()` 或平台设置里按模块工具开关是否常驻（默认保持不变）；不动插件。

### 4.6 T5 用户令牌透传（P1，需契约变更）

现状与问题：

- 网关 `oauth.go` 的 `token_exchange` 在 `userToken == ""` 时报「OAuth token_exchange 缺少用户令牌（userToken）」（L69–70）；`obo` 有 token 走 token-exchange（带 `subject_token` + client 凭据），无 token 退 `client_credentials` + `userIdParam`（L75–84）。
- 内核 `ToolGatewayImpl.invoke` L177 用 `userId(run)` + `null` 构造 `ToolInvocationContext`；`GatewayMcpToolProvider` L93 原样转发；`HttpMcpGatewayClient` L70 发 `userToken`。对话工具调用路径上 `userToken` 恒为空，`token_exchange` 不可用，`obo` 退化成 userIdParam。
- 难点：NATIVE Run 在虚拟线程里异步执行，工具调用已不在 HTTP 请求线程，取不到请求头里的用户令牌。

候选：

- 进程内 Map<runId, token>：`ChatController` / `ChatService` 发起 Run 时把当前用户的 access token 放入，`ToolGatewayImpl` 取出传入，Run 终态移除。零迁移，但多实例、重启后丢失（退化为 userIdParam / 静态凭据）。
- `runs` 增加加密列（`SecretBox`）保存发起 Run 时的用户令牌，Run 终态清理；需要迁移、`spec/architecture/data-model.md` 评审与令牌有效期处理。
- 或让网关用 `userId` 走 IdP 的 impersonation（需要 IdP 配合，不在本仓库）。

推荐：先确认是否有下游真的配置了 `token_exchange`；有则选进程内 Map 作为 P1，持久化列等明确要求再上。

### 4.7 T6 长任务异步兜底（P2）

- 现状：网关 `context.WithTimeout` 超时即 `fail`（L171、L187–189），模型拿到「工具执行失败：context deadline exceeded」，可能同一参数再试一次（重复副作用）。
- P2 标准形态：网关任务表（`mcp_tasks`：id、server_ref、tool、args 摘要、状态 PENDING/RUNNING/DONE/FAILED、结果或错误、幂等键、创建/过期时间）+ 超过同步阈值（如 10s）返回 `{status:"pending", task_id}` + 一个任务查询入口 + 幂等键去重。涉及新表、网关数据面、Agent 侧工具暴露，体量大。
- 先做零成本版：超时文案改为「结果未知，不要重复调用」（§4.2 第 6 条）。
- 触发条件：出现真实 >30s 的工具（BI 慢查询、批量导出）或网关调用日志里超时失败变多再立项。

### 4.8 观察项：提示词前缀缓存

- 文章强调恒定 2 个工具让前缀 KV Cache 命中率拉满。Plugento 披露后 `DefaultHarnessEngine` L77–80 每步 `mergeTools`，工具段在披露那步后变化一次；`OpenAiCompatibleModelProvider` 未带缓存控制字段，usage 也未读 `cached_tokens`（L112–116 只读 prompt / completion tokens）。
- 结论：不改架构；若要验证，先让 provider 解析 `prompt_tokens_details.cached_tokens` 并记入 Trace（小改），再对比同一会话开启 / 关闭 `tools.progressive` 的缓存命中；目前无数据。

## 5. 推荐组合与优先级

| 优先级 | 项 | 体量 | 契约变更 | 依赖 / 触发条件 |
| --- | --- | --- | --- | --- |
| P0 | T1 可修正报错（含网关超时文案） | 小 | 无 | 无 |
| P0 | T2 检索增强·无契约版（拆词 + 下划线归一化） | 小 | 无 | 无 |
| P1 | T2 别名契约版（`ToolDescriptor.aliases` + 清单） | 中 | 插件清单 + kernel-api record（保留旧构造器） | P0 版上线后 |
| P1 | T5 用户令牌透传（进程内版） | 小~中 | 内部接口 | 确认有 `token_exchange` 下游 |
| P1 | T3 返回瘦身约定（文档 + 模板） | 小 | 约定（非强制） | 无 |
| P1 | T4 常驻集观察（看 `toolsSchemaTokens`） | 观察 | 无 | 无 |
| P2 | T6 长任务异步兜底 | 大 | 新表 + 网关接口 | 出现真实慢工具 |
| P2 | 语义工具检索（embedding） | 中 | kernel → knowledge 耦合 | 实测收益后 |

- 最小可交付版本：T1 + T2 无契约版——纯内核 + 文案，零契约变更，可按现有模式同提交更新 `spec/extensions` 与测试。
- `0.0.1-rc.5` 之后即正式版：T2 别名契约版、T5 若要做，需在契约冻结前拍板。

## 6. 风险与未验证点

- 文章数字（50 个工具 2 万+ Token、30~50 红线）未在本仓库测量；用 `ContextBudget.estimateTools`（L88）对现有插件工具集算一次真实占比即可验证，本次未做。
- T2 拆词匹配的召回噪声未实测（如「状态」命中几十个工具）；`limit` 默认 8、最大 20 不变，需用真实工具集试。
- 别名方案改 `ToolDescriptor` 会影响全部构造点：现有 12 处 `new ToolDescriptor(`（主代码）+ 测试；保留了旧 6 参构造器，但波及面未逐一编译核对。
- T5 进程内令牌在多实例、重启后会退化；用户 access token 能否随 Run 拿到取决于登录方式（OIDC / 本地账号 / 企微渠道）；令牌不能写日志或审计。
- 超时文案只改善模型行为，不解决「结果未知」的幂等；T6 未做前仍有重复副作用风险。
- 提示词缓存收益未验证（provider 读不到 cached tokens）。
- stdio 插件（不走网关）没有用户级身份：凭据按工作区环境变量注入（`PLUGENTO_CONFIG_*`），本来就是工作区级，不在 T5 范围。

## 7. 开放问题（待拍板）

1. **立项与节奏**：T1 + T2 无契约版是否要做？放进下一个版本窗口，还是仅作讨论存档？
2. **别名形态**：`mcp.tools` 对象化、`mcp.toolAliases`，还是先不做别名、只做拆词？
3. **检索是否上语义**：别名 + 拆词够不够，还是要 embedding 混合排序？
4. **用户令牌**：网关有没有真实对接 `token_exchange` / `obo` 的下游？有则放进程内还是加密列落库？
5. **常驻工具**：是否精简到 3~5 个，还是保持「所有模块工具常驻」？
6. **超时兜底**：先上文案，还是直接立 T6？

# ADR-0090 · 工具治理补齐：可修正报错、检索增强（拆词 + 别名）与返回瘦身约定

- 状态：Accepted（0.0.2-rc.1 已实现：T1 可修正报错、T2 拆词检索与别名、T3 返回瘦身约定、T4 常驻工具只观察；T5 用户令牌透传 / T6 长任务异步兜底按触发条件后续另立 ADR）
- 日期：2026-12-30
- 相关：[extensions/extensions-and-slots.md](../extensions/extensions-and-slots.md)、[extensions/mcp-gateway-plugin-spec.md](../extensions/mcp-gateway-plugin-spec.md)、[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0020](ADR-0020-mcp-gateway-plugin-contract.md)

## 背景

公众号「工程边界」《MCP 接入很简单，但挂满 50 个工具必翻车：Agent 两阶段 Meta-Tool 架构实战》（2026-12-27）指出工具过 30~50 个后的三类症状（schema 撑爆 Token、相似工具摇摆乱调、预填充变长导致 TTFT 升高），并给出两阶段 Meta-Tool（`search_tools` + `execute_tool`）、工具瘦身三原则（聚合而非原子化、返回值裁剪、面向修正的报错）与企业网关三块短板（权限穿透、按需绑定在检索阶段过滤、超时与异步兜底）。

rc.3 的 ADR-0035 渐进披露已按同一方向落地：`tools.progressive` 开启后 NATIVE Run 只下发常驻工具（模块内置工具 + 点名技能声明的可用工具）+ `tool_search` / `tool_describe`，其余已授权工具折叠为【可用工具目录】，披露的工具经 `ToolDisclosureRegistry` 合并进后续模型步骤；MCP 网关的按需绑定（`mcp.tools` 白名单 + Agent `pluginKeys` + 工作区启停）、限流（`data.go` L156）、熔断（L161）、调用日志与产物上传（L212–230）也已具备。核对代码后，文章真正指出的缺口有五处：

- **检索质量**：`tool_search` 只做 `name` / 短名 / `description` 的整串子串匹配（`ToolDiscoveryToolProvider` L171–185）——`query="查订单"` 搜不到 `get_order_status`，`query="order status"` 也匹配不到带下划线的 `order_status`；插件清单 `mcp.tools` 只是白名单（`ExtensionManager.PluginMcp` L33–40），没有别名入口。
- **报错不可修正**：内核固定话术「未知工具：`<name>`」（`ToolGatewayImpl` L92）、「当前 Agent 未授权调用该插件工具（TOOL_NOT_ALLOWED）」（L101）、「工具执行失败：`<原异常>`」（L188）；`tool_describe` 未命中统一「工具不存在或未授权」（`ToolDiscoveryToolProvider` L227–230）。内核不做 JSON Schema 校验，非 JSON 参数直到 `StdioMcpHost.parseArguments`（L265–282）才报错；网关超时只回「工具执行失败：`<err>`」（`data.go` L187–189）。
- **返回值几乎没有裁剪**：只在 `DefaultHarnessEngine` 以 `max(200, contextWindow*0.8/4)` 兜底截断（L135–138；默认上下文 128000 → 约 2.56 万 token 才动手），宽表 JSON 基本整坨进上下文。
- **常驻工具集**：`tools.progressive=true` 时 `ChatService.pinnedTools`（L2390–2427）把全部可用模块工具常驻，当前最多 8 个（`knowledge_search`、`memory_save`、`ask_user_question`、`html_widget`、`python_run`、`skill_read`、`tool_search`、`tool_describe`，受功能/设置开关控制），高于文章建议的 3~5 个，但尚无预算数据证明需要精简。
- **权限穿透与长任务**：网关 `oauth.go` 的 `token_exchange` 在 `userToken` 为空时直接报错（L69–70），而内核 `ToolGatewayImpl` 构造 `ToolInvocationContext` 时固定传 `userToken=null`（L177）；本地账号登录没有用户令牌，OIDC 登录（`SsoService`）只在换取 userinfo 时临时使用 access_token 后即丢弃。网关超时即 `fail`，无 `pending + task_id` 异步机制。

故在 `0.0.2-rc.1` 中纳入本期能闭环的四件事（可修正报错、检索增强、返回瘦身约定、常驻集只观察），其余留后续。

## 决策

1. **版本与范围**：作为 `0.0.2-rc.1` 的规划功能（与 ADR-0089 同批）。在 ADR-0035 渐进披露之上补齐工具治理，**保留「披露后直接调用」架构，不改为 `execute_tool` 统一代理；不新开 Maven 模块；不引依赖；不改工具命名与 schema；不改 Trace 采样与 `trace_*` schema**。专题讨论稿 `.agent/topics/tool-governance-meta-tool.md` 中的建议以本文的拍板结论为准。
2. **可修正报错（T1）**——内核与网关文案，纯局部改动，不改校验链顺序（`resolve` → `pluginKeys` → `PolicyProvider` → `ConfirmationGate`）：
   - `ToolGatewayImpl.invoke` 未知工具（L92）：`tools.progressive` 开启时追加「请先调用 `tool_search` 检索工具名」；关闭时附当前**已授权可用**工具中与调用名最相近的 3 个名字（候选来自 `toolRegistry.listDescriptors(workspaceId, allowedPlugins)`，不列未授权工具）。
   - 未授权 `TOOL_NOT_ALLOWED`（L101）：只追加「请改用当前已授权的工具」，**不列未授权工具名**。
   - 兜底异常（L188）：保留原异常文本并追加「请检查参数是否符合该工具的 inputSchema（JSON 对象）」；`argumentsJson` 非合法 JSON 时明确说明「参数不是合法 JSON 对象」。
   - 调用前轻量顶层必填校验：解析 `descriptor.inputSchemaJson()` 的 `required`，仅检查顶层 key 缺失，缺失时直接返回「缺少必填参数：xxx」（不进入 provider）；不做完整 JSON Schema 校验、不引依赖。
   - `tool_describe` 未命中（L227–230）：保持「工具不存在或未授权」统一话术（不区分不存在/未授权），追加「可用 `tool_search` 按关键词检索，或传 `namespace` 列出索引」。
   - 网关超时文案（`mcp-gateway` `data.go` L187–189）：区分 `context.DeadlineExceeded`，返回「工具执行超过 `<timeoutSeconds>`s 超时，结果未知，不要重复调用同一参数；请先向用户说明或更换查询方式」；上游 `isError` 内容原样透传，不改写。
3. **检索增强（T2）**——`ToolDiscoveryToolProvider` 与插件清单别名契约：
   - 拆词匹配：`tool_search` 按空白与常见标点拆词，每个词都要求命中工具全名归一化形式（`_` `-` 视作空格）或 `description` 子串（大小写不敏感）；排序为整串命中 > 全名/短名命中 > 描述词命中（扩展现有 `matchRank` L238–248）；`namespace` 索引模式与返回结构 `{total, tools:[ToolDescriptor...]}` 不变——`ToolGatewayImpl.registerDisclosedTools`（L213–239）依赖返回项含 `name` + `inputSchemaJson` 字段，不得改动。
   - 插件别名：插件清单 `mcp` 新增可选 `toolAliases`（映射工具短名 → 别名数组，如 `{"get_order_status": ["查订单", "订单状态"]}`）；现有 `mcp.tools` 白名单写法（字符串数组 / `"*"` / 缺省）保持不变；`ExtensionManager.PluginMcp` 解析并校验（键必须为该插件工具短名，每条别名去空白后非空且 ≤40 字符，每工具 ≤8 条，上限实现时可微调）。
   - `ToolDescriptor`（`kernel-api`）增加 `List<String> aliases` 分量并保留旧 6 参构造器（默认 `List.of()`，现有 12 处主代码构造点与测试不被破坏）；`GatewayMcpToolProvider` / `McpToolProvider` 带入别名；`tool_search` 匹配与排序纳入别名；`tool_describe` 返回的 JSON 增加 `aliases` 字段（additive）。
   - 同步：`spec/extensions/extensions-and-slots.md`、`spec/extensions/mcp-gateway-plugin-spec.md`、`spec/agents/agents-and-skills.md`、`docs/plugin-development.md`、清单校验器与 `ExtensionManagerMcpTest`。
   - 不做向量 / embedding 语义检索（见备选方案）。
4. **返回值瘦身约定（T3）**——插件封装层约定，非强制：
   - `docs/plugin-development.md` 新增「工具返回设计」小节：字段白名单裁剪、状态码转语义文本、长列表 top-N + 分页提示、大文件走 `structuredContent.artifacts`（网关已上传并回传）；`plugins/_gateway-template` 示例工具按此写法；`spec/extensions/extensions-and-slots.md` 记一条推荐约定。
   - 内核截断公式（`DefaultHarnessEngine` L135–138）保持不变，不新增 `tools.resultMaxTokens` 设置；不做网关层通用 JSON 字段裁剪。
5. **常驻工具集维持现状、只观察（T4）**：维持 ADR-0035「`tools.progressive` 开启时全部可用模块工具常驻」的决策（当前最多 8 个），不新增常驻标记、不精简；用现有 Trace `context.budget` 的 `toolsSchemaTokens` / `toolsPinnedCount` / `toolsDisclosureMode` 观察占比，超阈值另立 ADR。
6. **不在本期（后续另立 ADR）**：
   - 用户令牌透传（T5）：网关 `token_exchange` / `obo` 依赖 `userToken`，但内核当前不传（`ToolGatewayImpl` L177），且本地账号登录无用户令牌、OIDC 登录不保留用户 access token。触发条件：出现配置 `token_exchange` / `obo` 的下游 MCP Server 时，再定令牌来源（进程内 Map 还是 `runs` 加密列）与多实例退化策略。
   - 长任务异步兜底（T6，`pending + task_id` + 幂等键）：触发条件：出现真实 >30s 的工具或网关调用日志超时失败变多；本期只有超时文案。
   - 语义（embedding）工具检索（`KnowledgeApi.embedText` L142 可复用但 kernel→knowledge 隐性耦合、成本未验证）、提示词缓存验证（provider 解析 `cached_tokens` 并对比开关前后命中，当前 `OpenAiCompatibleModelProvider` L112–116 只读 prompt / completion tokens）、内核 `tools.resultMaxTokens`。

## 后果

- 正面：模型能按报错自愈（补齐必填参数、改用正确工具、重试前先确认超时状态），减少盲猜重试；中文业务词与带空格短语能命中下划线命名的工具，插件可声明别名；插件返回更瘦、更易于模型消费；不新开模块、不引依赖、不改调用安全链。
- 代价：`ToolDescriptor` 加字段（保留旧构造器）；插件清单新增可选字段 `mcp.toolAliases` 与校验；`tool_search` 匹配逻辑改动需回归 `registerDisclosedTools` 依赖的返回字段；网关 Go 侧超时文案与测试同步。
- 约束：不泄露未授权工具名；不泄露「不存在 vs 未授权」的区分；工具名、`inputSchemaJson` 原样保留；`tool_search` 返回字段保持兼容；别名不超过清单校验上限。

## 备选方案与否决原因

- 照搬文章 `search_tools` + `execute_tool` 统一代理：工具名改为字符串参数 + 参数嵌套两层，拼错即失败；工具清单恒定带来的前缀缓存收益未实测；现有 `ToolGatewayImpl.invoke` 已是集中校验点（resolve / pluginKeys / Policy / Confirmation），无需另设代理，否决；保留 ADR-0035 的披露后直接调用。
- 用 embedding / 向量检索工具：`KnowledgeApi.embedText`（L142）可复用，但 kernel 调 knowledge API 属隐性耦合，每次检索多一次 Embedding 调用，工具向量还需缓存失效策略，收益未验证，本期否决，留后续。
- 网关层对上游 JSON 做通用字段裁剪：网关不懂业务语义，误删字段会制造更难排查的错误，否决；改为插件封装约定（T3）。
- 把 `mcp.tools` 白名单改成对象数组以承载别名：破坏现有字符串数组 / `"*"` 写法与校验，否决；改为新增同级可选字段 `mcp.toolAliases`。
- 内核新增 `tools.resultMaxTokens` 或精简常驻工具集：缺少实测数据（`toolsSchemaTokens` 占比未测算），本期只观察不做。
- 本期一并做用户令牌透传 / 长任务异步兜底：前置条件不成熟（无已确认的 `token_exchange` 下游；本地账号与 OIDC 登录均无持久用户令牌；无真实慢工具场景），否决，按 §决策 6 触发条件另立 ADR。

## 实现记录（0.0.2-rc.1）

- **T1 可修正报错**：`ToolGatewayImpl` 未知工具按 `tools.progressive` 提示 `tool_search` 或附当前已授权相近工具（≤3 个，不列未授权）；`TOOL_NOT_ALLOWED` 追加改用已授权工具提示；调用前 `validateArguments` 校验 `argumentsJson` 必须为 JSON 对象并检查 `inputSchemaJson.required` 顶层必填字段（不引依赖、不做完整 Schema 校验，不进入确认卡与 provider）；兜底异常保留原异常并追加 inputSchema 提示；`tool_describe` 未命中保留 `工具不存在或未授权` 并附 `hint`。`mcp-gateway` `data.go` 超时返回「工具执行超过 `<timeoutSeconds>`s 超时，结果未知，不要重复调用同一参数；请先向用户说明或更换查询方式」。
- **T2 检索增强与别名**：`ToolDiscoveryToolProvider.search` 按空白/标点拆词并归一化 `_`/`-` 为空格，每个词需命中全名归一化、短名、别名或描述（大小写不敏感）；排序为整串/全名/短名/别名命中 > 描述词命中；`tool_describe` 返回 `aliases` 字段。`ToolDescriptor`（kernel-api）新增 `List<String> aliases` 分量并保留旧 6 参构造器；`ExtensionManager.PluginMcp` 新增 `toolAliases`（`Map<String, List<String>>`，校验键在白名单内、每条 1~40 字符、每工具 ≤8 条、去重）；`GatewayMcpToolProvider` / `McpToolProvider` 带入别名；`ToolRegistry` 与 `ToolGatewayImpl.registerDisclosedTools` 透传别名。
- **T3 返回瘦身约定**：`docs/plugin-development.md` 新增「工具返回设计」小节与 `plugins/_gateway-template/plugin.json` 别名示例；`spec/extensions/extensions-and-slots.md` / `mcp-gateway-plugin-spec.md` 同步约定与清单字段；内核截断公式不变，不改网关层 JSON 裁剪。
- **T4 常驻工具集**：维持 ADR-0035 现状（最多 8 个模块工具常驻），只观察 `context.budget` 的 `toolsSchemaTokens` / `toolsPinnedCount` / `toolsDisclosureMode`。
- **测试**：`ToolGatewayImplTest`（未知工具/未授权/参数校验/兜底异常 4 项）、`ToolDiscoveryToolProviderTest`（拆词/别名/describe hint/aliases 4 项）、`ExtensionManagerMcpTest`（新增 `toolAliases` 解析与拒绝用例）、`GatewayMcpToolProviderTest` / `McpToolProviderTest`（别名透传）、`mcp-gateway` Go `TestToolCallTimeoutHint`；回归 `ProgressiveDisclosureIntegrationTest`、`ToolRegistry`/`ModularityTest`/`ArchitectureGuardTest`。

## 参考

- 公众号「工程边界」：《MCP 接入很简单，但挂满 50 个工具必翻车：Agent 两阶段 Meta-Tool 架构实战》（2026-12-27）
- 专题讨论稿：`.agent/topics/tool-governance-meta-tool.md`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`（可修正报错、披露登记）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolDiscoveryToolProvider.java`（检索与 describe）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolDisclosureRegistry.java`、`backend/plugento-builtin-harness/src/main/java/io/github/xiaou61/plugento/builtin/harness/DefaultHarnessEngine.java`（披露合并与截断）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/extension/ExtensionManager.java`（`PluginMcp`）、`backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/GatewayMcpToolProvider.java`、`backend/plugento-builtin-mcp/src/main/java/io/github/xiaou61/plugento/builtin/mcp/{McpToolProvider,StdioMcpHost}.java`
- `mcp-gateway/internal/gateway/{data.go,oauth.go}`
- `docs/plugin-development.md`、`plugins/_gateway-template`

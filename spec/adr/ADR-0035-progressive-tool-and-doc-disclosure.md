# ADR-0035 · 工具与文档渐进披露（命名空间发现 + 按需描述）

- 状态：Accepted（rc.3 需求先行，代码实现随后同步落地）
- 日期：2026-12-24
- 相关：[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[extensions/extensions-and-slots.md](../extensions/extensions-and-slots.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[architecture/data-model.md](../architecture/data-model.md)、[ADR-0026](ADR-0026-context-budget-and-module-tools.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)

## 背景

当前自建 NATIVE Run 在 `ChatService.doExecuteRun` 把 Agent 全部可用工具（`toolRegistry.listDescriptors(workspaceId, allowedPlugins)`）的完整 `name + description + inputSchemaJson` 一次性放进 `ModelRequest.tools` 发给模型，并在每次循环、每次模型请求中重复携带。核对代码事实：

- `ToolDescriptor` 有 `name, description, inputSchemaJson, readOnly, destructive, origin`；插件工具命名已经是 `{pluginId}__{toolName}`（`McpToolProvider`、`GatewayMcpToolProvider`），模块内置工具（`KnowledgeToolProvider` 的 `knowledge_search`/`memory_save`）无前缀、`origin` 为模块 `extensionId`。
- 一个 Agent `pluginKeys = null`（默认全部已启用插件）或接了 MCP 网关多工具服务时，工具数可达几十上百，schema token 占用显著；`ContextBudget` 估算 `fixedTokens` 时把工具 schema 算入，工具 schema 过大会挤占对话历史预算。
- `PolicyProvider.requiresConfirmation(TrustLevel, ToolDescriptor)` 只读 `trustLevel` 与 `descriptor.readOnly()`（`TrustAwarePolicyProvider` 与 `StrictConfirmPolicyProvider` 均如此）。
- `ToolGatewayImpl.invoke` 在调用前用 `toolRegistry.resolve(call.name(), workspaceId)` 解析工具，再按 `pluginKeys` 做 `TOOL_NOT_ALLOWED` 校验、走 `policyRequiresConfirmation` → `ConfirmationGate` → `provider.invoke(...)`。
- 技能方面：`ExtensionManager` 加载插件时已一次性把 `skills[].file` 全文读入 `PluginSkill.prompt`；`ChatService.buildSkillPrompt` 把 Agent 绑定的所有技能全文拼进 system prompt。`skills[].tools` 字段已被解析进 `PluginSkill.tools()`，但目前**没有任何运行时代码消费它**（仅测试断言）。

## 决策

渐进披露分两层：**工具按需展开 schema** 与 **技能/文档大纲→章节按需读取**，都由平台运行设置开关控制，**默认关闭**（保持既有行为不变，工作区显式开启后生效）。

### 1. 工具渐进披露（`tools.progressive`）

开启后仅对 NATIVE Run 生效（外部 ACP 底座有自己的工具加载，不走 `HarnessRequest.tools`）：

1. **模型可见的初始工具清单 = 轻量目录 + 常驻核心工具**：
   - 常驻工具（保持完整 `ToolDescriptor` 下发，含完整 `inputSchemaJson`）：
     - 所有模块内置工具（`ModuleToolProvider` 提供且当前可用的工具，如 `knowledge_search`、`memory_save` 与系统设置开启的 `skill_read`）——这些工具 schema 小且是检索入口；
     - 本次请求显式选中技能 `skillKey` 在 `skills[].tools` 中声明的工具（已在插件目录声明且名字匹配当前 Agent 可用工具）——用户点名技能意味着大概率马上要用。**名字匹配规则**：清单 `skills[].tools` 写的是短名（如 `read_table`，见 `plugins/_gateway-template/plugin.json`），`ToolDescriptor.name` 带 `{pluginId}__` 前缀；匹配时若声明项不含 `__`，同时尝试 `<该技能所属 pluginId>__<声明项>` 与 `<声明项>`（兼容模块工具），含 `__` 则按全名精确匹配；匹配结果仍必须落在当前 Agent 可用工具集内（继承 `pluginKeys`）。开启 `tools.progressive` 时 `skills[].tools` 除原管理端展示提示外增加这一常驻 pin 用途；默认关闭时不改变其「仅展示提示」语义（见 `mcp-gateway-plugin-spec.md`）。
   - 其余可用工具（已通过 `ToolRegistry.listDescriptors(workspaceId, allowedPlugins)` 过滤，天然继承工作区启停、模块开关与 `pluginKeys`）折叠为**命名空间目录**：命名空间 = `ToolDescriptor.origin()`（为空回退所属 `extensionId`），每个命名空间一行 `- <namespace>：N 个工具，如 <前 3 个工具短名>（描述见各工具）`，写入系统提示词的 `【可用工具目录】` 段（由 `ContextBuilder` 或 `ChatService` 统一拼入，受下方 token 上限约束）。命名空间本身不进 `ModelRequest.tools` 伪工具列表（避免无意义前缀调用）。
   - 同时给模型下发两个**只读内置发现工具**（由内核 `ToolDiscoveryToolProvider` 实现，`ModuleToolProvider`：`extensionId="builtin-tools"`、`trustLevel=BUILTIN`、`requiresPluginGrant()=false`、`available(workspaceId)` 读取 `PlatformSettingsApi.getBoolean(workspaceId, "tools.progressive")`；由 `BuiltinExtensionsConfiguration` 与其他 `ModuleToolProvider` 一样注册进 `ToolRegistry`）：
     - `tool_search{query, namespace?, limit?}`（`readOnly=true`）：按关键词（工具短名、全名、描述子串，大小写不敏感）在**当前 Agent 已授权且工作区已启用**的工具集中检索（尊重 `pluginKeys`），返回匹配工具的完整 `ToolDescriptor` JSON（`name/description/inputSchemaJson/readOnly/destructive/origin`）并把返回的工具登记进本 Run 已披露集（模型下一轮即可直接调用），最多 `limit`（默认 8，最大 20）个；`namespace` 传入且 `query` 为空时只列该命名空间下的工具索引（全名 + 一行描述，超长截断）。
     - `tool_describe{names: string[]}`（`readOnly=true`）：按工具全名返回完整 `ToolDescriptor`（单次最多 10 个），未找到或未授权的统一返回 `{"error":"工具不存在或未授权"}`，不区分「不存在」与「未授权」。
2. **按需展开机制（运行时 pinned 集）**：`kernel-api` 的 `ToolGateway` 接口新增默认方法 `default List<ToolDescriptor> disclosedTools(String runId, String workspaceId) { return List.of(); }`。`ToolGatewayImpl` 维护按 `runId` 记录的「本 Run 已披露工具全名集」（有界 `ConcurrentHashMap`，在 Run 进入终态、`cancelRun`、`deleteSession`、启动恢复时清理）；每当 `tool_search` / `tool_describe` 通过网关执行成功，就把返回给模型的工具全名登记进该集。`DefaultHarnessEngine.runLoop` 每步构造 `ModelRequest` 前取 `request.toolGateway().disclosedTools(request.runId(), request.workspaceId())`，与 `request.tools()`（初始常驻 + 发现工具）按 `name` 去重合并（先出现者优先），作为本步 `ModelRequest.tools`。下发的工具 `name` 保持原始全名 `{pluginId}__{tool}` 或模块工具原名不变，模型无需改名映射，也不解析自由文本。
3. **预算与 Trace**：`ContextBudget.fitHistory` 的 `estimateTools` 现在按初始下发清单估算（开启后显著下降）；Trace `context.budget` 事件 attributes 增加：
   - `toolsSchemaTokens`（当前下发工具 schema 估算 token，`estimateTools(tools)`）；
   - `toolsTotalAvailable`（当前 Agent 可用工具总数）；
   - `toolsPinnedCount`（初始常驻 + 已展开工具数）；
   - `toolsDisclosureMode`（`"full"` 或 `"progressive"`）。
   此外每次模型调用仍按现有 `LLM_CALL` span 记录，无需新增表列。
4. **调用安全不放宽**：`ToolGatewayImpl.invoke` 的既有校验链完全不变（`resolve` 工作区启停/可用性 → `pluginKeys` `TOOL_NOT_ALLOWED` → `PolicyProvider` 确认判定 → `ConfirmationGate`）。**模型即使猜测或构造未先 `describe` 的工具名直接调用，也仍按原有策略与确认规则执行或拒绝**——渐进披露只是「模型一开始看到的 schema 更少」，绝不放宽权限或确认要求；发现工具本身 `readOnly=true` 且 `trustLevel=builtin`，在默认策略下免确认直接返回。
5. **外部/插件冲突防护**：`tool_search` 与 `tool_describe` 为保留工具名，模块工具不允许占用这两个名字；若已有同名工具注册则启动时告警并保持内核发现工具优先（`ToolRegistry.resolve` 对这两个名字优先返回内核发现提供者）。

### 2. 技能与文档渐进披露（`skills.progressive`）

开启后仅对 NATIVE Run 生效，目标是「系统提示词只放大纲/当前选中技能，其余按需读取章节」，**当前选中的技能仍全文注入**（避免模型必须先调工具才知道怎么干活）：

- **默认注入**：当前生效技能集合（Agent `skillKeys` ∪ 本次请求 `skillKey`）中，**本次显式请求的 `skillKey` 全文注入**；Agent 绑定的其他技能改为注入「技能大纲」：每个技能一行 `- <skillKey>（<名称>）：<description>；章节：<H2 标题列表>`（从 `promptMd`/`prompt` 中解析 Markdown `## ` 标题，无标题则标「全文」；单技能描述截断 120 字）。Agent 未绑定但 `skillKey` 显式请求的技能照旧全文注入。
- **读取工具**：新增只读内置工具 `skill_read{skillKey, section?}`（`readOnly=true`，`trustLevel=builtin`）。它同样实现为 `ModuleToolProvider`（`extensionId="builtin-skills"`，`requiresPluginGrant=false`，`available(workspaceId)` 跟随 `skills.progressive` 开关，跟随系统提示词一起注入常驻工具）：
  - **授权范围**：允许读取的技能 Key = 当前 Agent 的 `skillKeysJson` ∪ 本 Run 的 `runs.skill_key`。提供者内部按 `ToolInvocationContext.runId()` 查 `runs` 取 `agentProfileId` 与 `skillKey`，再查 `agent_profiles.skill_keys_json` 得到允许集合——不依赖修改 `ToolInvocationContext`。不在允许集合内统一返回 `{"error":"技能不存在或未绑定"}`（不区分不存在/未绑定）。非 Run 上下文（`context == null`）调用一律拒绝。
  - `section` 为空时返回该技能的大纲与正文（若正文 > 12000 字符则只返回大纲与前 12000 字符并提示用 `section` 继续读）；`section` 非空时按 Markdown 二级标题（`## xxx`）精确或去空白后匹配返回该节文本（含其下三级子节，截断 12000 字符）。
  - 数据来源：插件技能直接读 `ExtensionManager.findSkill(key)`（其 `prompt` 即 `skills/*.md` 全文，已在加载时做目录逃逸校验）；自定义技能读 `skills` 表 `prompt_md`（按当前 `workspaceId` + `enabled` 过滤）。**不新建文件读取接口**，不开放任意路径读取。
  - 同理，`tool_search` / `tool_describe` 的 `ModuleToolProvider` 实现内部按 `context.runId()` 查 `runs.agent_profile_id` → `agent_profiles.plugin_keys_json` 得到当前 Agent 允许插件集合（与 `ToolGatewayImpl` 现有校验一致），再经 `ToolRegistry.listDescriptors(workspaceId, allowedPlugins)` 取候选工具；`tool_search` 结果也登记进本 Run 的已披露工具集（与 `tool_describe` 同规则，模型搜索到即可用）。
- 该能力与 `tools.progressive` 独立开关，互不强绑。

### 3. 平台设置与配置

在 `PlatformSettingsService` 新增分组 `disclosure`（标题「渐进披露」）：

| 设置项 | 类型 | 默认 | 范围/说明 | 环境变量默认 |
| --- | --- | --- | --- | --- |
| `tools.progressive` | bool | `false` | 开启后 NATIVE Run 默认只下发常驻工具（模块内置 + 点名技能声明工具）+ `tool_search`/`tool_describe`，其余按需展开 | `plugento.tools.progressive`（`PLUGENTO_TOOLS_PROGRESSIVE`），默认 `false` |
| `skills.progressive` | bool | `false` | 开启后 Agent 绑定但未点名的技能只注入大纲，提供 `skill_read` 按章节读取 | `plugento.skills.progressive`（`PLUGENTO_SKILLS_PROGRESSIVE`），默认 `false` |
| `tools.catalogMaxTokens` | int | `1500` | `【可用工具目录】`段最大估算 token（200~8000），超出按命名空间截断并注明总数 | 无（代码默认） |

同步修改 `application.yml`、根 `.env.example` 与 `spec/operations/security-and-config.md` 环境变量表。管理端「系统设置」新增「渐进披露」分组卡片（复用现有 `GET/PUT /api/v1/admin/settings` 白名单与审计 `settings.update`，无需新接口）。管理端「系统设置」说明文案注明两个开关只影响自建 NATIVE Agent。

## 后果

- 正面：工具/插件多时大幅减少初始 prompt schema token（`context.budget` 可直接对比开启前后 `toolsSchemaTokens`）；默认关闭对现有行为零风险；调用链的安全校验完全复用 `ToolGateway`；不引入新的外部依赖。
- 代价：模型需要先调一次 `tool_search`/`tool_describe` 才能拿到复杂工具 schema，增加一次（或数次）模型往返，`DefaultHarnessEngine.MAX_STEPS=20` 在多轮发现场景下更容易触顶（本 ADR 在 `tool_search`/`tool_describe` 描述中提示模型「尽量一次 describe 多个候选工具」，不改 `MAX_STEPS`）；`ToolGatewayImpl` 按 Run 记录已披露工具集必须在 Run 终态、`cancelRun`、`deleteSession` 与启动恢复时清理，防止内存增长。
- 约束：`tool_search`/`tool_describe` 的返回必须经过当前工作区启停与 `pluginKeys` 过滤；`skill_read` 严格限定绑定技能；所有返回给模型的工具 `ToolDescriptor` 保持原始名字与 schema（不截断 schema 字段，避免模型拼错参数）。

## 备选方案与否决原因

- **把工具 schema 写进系统提示词文本而不是 `tools` 字段**：部分模型/Provider 对工具调用格式要求 `tools` 参数驱动，放文本里调用成功率下降；改为动态扩充 `ModelRequest.tools` 的 pinned 集。
- **给所有模型请求默认开启渐进披露**：对小工具集（1~5 个工具）是净负收益（平白多一次工具调用），故默认关闭并由工作区开关控制。
- **截断或精简工具 `inputSchemaJson` 下发给模型**：模型拼参错误率上升、排查困难；只控制「一开始给哪些工具」，一旦给就给完整 schema。
- **开放通用文件/技能读取接口（任意 skillKey 或路径）**：存在提示词泄露与路径逃逸面；只允许读取当前 Agent 绑定/本 Run 指定技能，否决通用读取。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`（`tools`、`buildSkillPrompt`、`context.budget`）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`
- `backend/plugento-builtin-harness/src/main/java/io/github/xiaou61/plugento/builtin/harness/DefaultHarnessEngine.java`（`runLoop`）
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/extension/ExtensionManager.java`（`PluginSkill.tools`、`prompt`）
- 调研来源：Pi Roam `api("<namespace>")` 与文档 outline/section 机制（仅借鉴思路，不引入其技术栈）

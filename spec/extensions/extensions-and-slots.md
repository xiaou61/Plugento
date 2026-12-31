# 06 · 扩展、槽位与 SDK

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31
> 后续形态（设计已拍板，P0 网关与 P1 接入包适配已实现）：MCP 网关接入下的插件接入包规范见 [mcp-gateway-plugin-spec.md](mcp-gateway-plugin-spec.md)（[ADR-0020](../adr/ADR-0020-mcp-gateway-plugin-contract.md)，Accepted）；§8 Agent 级工具范围（`pluginKeys` 过滤与调用前校验）、P0 MCP 网关与 P1 插件接入包适配已于 2026-12-21 实现，P2 治理待实现。

## 1. 扩展类型

- **内置扩展（builtin）**：随应用启动注册，16 个 manifest（14 个槽位默认实现中 EXECUTOR/POLICY 各多一个替代实现，见 [architecture/overview.md](../architecture/overview.md#3-14-个能力槽位)）。`ExtensionManager` 启动时登记，管理端列表标记 `builtin=true`。
- **工具插件（tool-plugin）**：外部目录 `plugins/<id>/` 或管理端 zip 安装；实现 MCP（stdio 或 Streamable HTTP）并由 `McpToolProvider` 接入 `ToolRegistry`。
- **外部 Harness（harness-acp）**：设置 `PLUGENTO_ACP_COMMAND` 后登记为 `HARNESS` 槽位可选实现，通过 Agent Client Protocol v1 驱动外部 Agent 进程。
- **外部运行底座（可选模块）**：Codex / Claude Code / Pi 等完整运行时作为 Agent 的 `runtime_kind` 可选底座，**不使用槽位**，由独立模块 `plugento-external-agent` 提供 ACP + Docker 沙箱，详见 [agents/agents-and-skills.md](../agents/agents-and-skills.md) 与 [architecture/overview.md](../architecture/overview.md)。

## 2. 插件清单 `plugin.json`

```json
{
  "apiVersion": "plugento/v1",
  "id": "excel",
  "name": "Excel 表格",
  "version": "0.1.0",
  "kind": "tool-plugin",
  "contractVersion": "tools/v1",
  "description": "……",
  "trustLevel": "verified",
  "runtime": {
    "type": "stdio",
    "command": ["python", "server.py"],
    "cwd": ".",
    "timeoutSeconds": 60
  },
  "skills": [
    { "key": "excel-reconcile", "name": "两表对账", "description": "……", "file": "skills/excel-reconcile.md" }
  ],
  "config": [
    { "key": "maxTextLength", "label": "最大文本长度", "type": "number", "default": "10000", "required": false, "description": "……" },
    { "key": "apiToken", "label": "示例密钥", "type": "secret", "required": false, "description": "……" }
  ]
}
```

校验字段：`apiVersion`（只接受 `plugento/v1`）、`id`（小写字母/数字/连字符）、`name`、`version`、`kind`、`trustLevel`、`minHostVersion`（低于宿主版本拒绝）、`config`（key/label/type/secret/required/default/description/options）、`capabilities`、`resource`、`skills[]`（key/name/description/file 存在且不逃逸）；未知/非法字段拒绝。`runtime.command[0]` 为 `http://`/`https://` 时按 Streamable HTTP MCP 端点连接（预留）。

## 3. 信任等级与确认策略

| trustLevel | 规则 |
| --- | --- |
| `builtin` / `verified` | MCP `annotations.readOnlyHint=true` 的只读工具可直接执行；非只读工具仍按 Policy 处理 |
| `community`（默认） | 所有工具都需用户确认（不信任 annotations），用于第三方/示例插件如 `text-tools` |

- 默认 `POLICY` 槽位实现 `builtin-policy-trust` 即按上述规则判定；`builtin-policy-strict` 要求所有工具都确认，可在槽位绑定切换。
- 需要确认时 Run 进入 `WAITING_CONFIRMATION`，工作台出现确认卡，`POST /runs/{runId}/confirm {stepId, approve}` 后继续或拒绝（步骤状态 `DENIED`）。
- 工具名对外统一 `{pluginId}__{toolName}`（模块内置工具与 rc.3 发现工具 `tool_search`/`tool_describe`/`skill_read` 无 `__` 前缀，由 `ModuleToolProvider` 提供、`requiresPluginGrant=false`）。
- **工具命名空间与渐进披露（rc.3，ADR-0035）**：命名空间 = `ToolDescriptor.origin()`（为空回退所属 `extensionId`）；工作区开启 `tools.progressive`（默认关闭）后 NATIVE Run 只向模型下发常驻工具（模块内置工具 + 点名技能 `skills[].tools` 声明并匹配到授权工具集的项 + 发现工具），其余已授权工具以命名空间目录写进系统提示词，由 `tool_search`/`tool_describe` 按需返回完整 `ToolDescriptor` 并由 `ToolGateway.disclosedTools(runId, workspaceId)` 合并进后续模型步骤；**工具名与 `inputSchemaJson` 原样保留、不改名不截断**；`resolve` 启停、`pluginKeys`、`PolicyProvider`、`ConfirmationGate` 校验链不变。发现工具返回结果受当前工作区启停与 Agent `pluginKeys` 过滤，未授权与不存在统一提示。
- **工具治理补齐（0.0.2-rc.1，ADR-0090）**：调用前轻量校验 `argumentsJson` 必须为 JSON 对象且包含 `inputSchemaJson.required` 顶层字段（缺少必填参数直接返回可修正错误，不进入确认卡/provider；不做完整 JSON Schema 校验、不引依赖）；未知工具在 `tools.progressive` 开启时提示 `tool_search`，关闭时附当前已授权工具中相近的 ≤3 个名字（不列未授权）；`TOOL_NOT_ALLOWED` 只提示改用当前已授权工具；兜底异常保留原文并追加 inputSchema 提示；`tool_search` 按空白/标点拆词并归一化 `_`/`-`、支持 `ToolDescriptor.aliases`，排序为整串/全名/短名/别名 > 描述词；`tool_describe` 保留「工具不存在或未授权」并附 `hint`；插件清单 `mcp.toolAliases` 解析为 `PluginMcp.toolAliases` 并透传到网关/stdio 工具提供者的 `ToolDescriptor.aliases`；网关工具调用超时返回「结果未知，不要重复调用同一参数」提示（T3 返回瘦身约定见 docs/plugin-development.md 与 `plugins/_gateway-template`）。
- 仓库内两个示例插件：`plugins/excel`（`verified`，4 个工具 + 技能 `excel-reconcile`）、`plugins/text-tools`（`community`，带 config schema 示例含 secret 字段）；模板 `plugins/_template`。

## 4. 插件运行时

- `McpToolProvider` 通过 `McpHost`（`StdioMcpHost`，官方 MCP Java SDK）懒启动子进程，缓存工具清单与进程连接；启动失败记录 `lastError` 与 stderr。
- 进程环境变量：白名单继承（PATH/PATHEXT/SYSTEMROOT/SYSTEMDRIVE/WINDIR/COMSPEC/TEMP/TMP/TMPDIR/HOME/USERPROFILE/LANG/LC_ALL/LC_CTYPE/PYTHONIOENCODING）+ `PLUGENTO_ARTIFACT_DIR`（产出目录）+ 清单 `config` 的每个字段 `PLUGENTO_CONFIG_<key>`（已保存值优先，否则默认值；secret 字段以明文仅注入子进程环境，不落日志）；需额外透传的宿主变量名写在 `PLUGENTO_PLUGIN_ENV_PASSTHROUGH`（逗号分隔）。
- 保存配置后 `ToolRegistry.resetProvider(pluginId)` 关闭旧连接，下一次工具调用重建进程，使新配置/新版本生效。
- **运行隔离（ADR-0031）**：每个插件有 `runtimeIsolation`：`WORKSPACE`（默认，按工作区隔离：每个工作区独立会话、读取本工作区 `extension_configs`）或 `GLOBAL`（全局共享：单会话，只读取 `extension_global_configs` 一份全局配置，各工作区原有配置保留但不生效）。无工作区上下文的工具元数据探测只用 manifest 默认值；`McpToolProvider` 按工作区维护会话池。管理端「插件设置」可切换，存储于 `extension_runtime_settings`。
- stderr 按插件 id 写入环形缓冲（`StdioMcpHost` 最多保留 500 行；`GET /extensions/{id}/logs?tail=` 默认 200，取值夹在 1~500；health 取最近 50 行），stdout 专用于 MCP 协议。
- `run_once`/`exception` 处理：超时遵循 `runtime.timeoutSeconds`。
- 产出文件：工具结果 `structuredContent.artifacts[{file,name}]` 指向 `PLUGENTO_ARTIFACT_DIR` 内文件；核心校验路径不逃出目录，复制登记为 `files(kind=ARTIFACT)`，推送 `artifact.created` SSE。

## 5. 扩展生命周期

1. **发现/加载**：启动扫描 `plugins/`（`PLUGENTO_EXTENSIONS_DIR`）与安装目录（`PLUGENTO_EXTENSIONS_INSTALL_DIR`，默认 `data/extensions`），登记 manifest、技能与工具提供者；注册 `extension_installations`。
2. **zip 安装**：`POST /api/v1/extensions/install`（multipart zip，≤20MB，防 zip-slip/路径逃逸、校验必须含单一插件清单与 id 匹配）；解压到安装目录；当前版本归档到 `.versions/<pluginId>/<safeVersion>-<millis>`；更新/插入 `extension_installations` 与 `extension_install_versions`（`clearActive` 后插入 active）；注册工具与技能。审计 `extension.install`。
3. **配置**：`GET/PUT /api/v1/extensions/{id}/config`。secret 字段用 `SecretBox`（AES-256-GCM，`enc:v1:` 前缀）存入 `extension_configs.value_enc`（`GLOBAL` 模式存 `extension_global_configs`），接口只回显非 secret 值和 `configuredSecrets`；secret 留空表示保持原值。审计 `extension.config.update` 且脱敏。运行隔离切换接口 `PUT /api/v1/extensions/{id}/runtime-isolation`，审计 `extension.runtime-isolation`。
4. **启停（按工作区隔离）**：`PATCH /api/v1/extensions/{id} {enabled}` 只更新当前工作区的 `extension_installations.enabled`；`ToolRegistry` 按 `workspaceId` 读取安装记录判断启用状态（尚未写入记录的工作区默认启用），停用工具只从该工作区的模型可见列表与调用解析中移除，不影响其他工作区，服务重启后仍保持。审计 `extension.update`。
5. **版本历史与回滚**：`GET /extensions/{id}/versions`；`POST /versions/{version}/rollback` 校验归档在 `.versions` 内且 manifest id 一致，覆盖运行目录并切 active。审计 `extension.rollback`。
6. **日志/健康**：`GET /extensions/{id}/logs?tail=200`、`GET /extensions/{id}/health` 供管理端抽屉展示运行状态、连接状态、lastError、stderr 日志。
7. **卸载**：`DELETE /api/v1/extensions/{id}` 仅允许卸载非内置、非目录扫描加载的管理端安装插件；其他 workspace 仍有该扩展的安装记录时返回 400，否则删除本 workspace 的安装记录/配置/版本归档、注销工具并清理安装目录（同 id 目录插件重新加载）。审计 `extension.uninstall`。
8. **插件草稿生成（rc.4，[ADR-0050](../adr/ADR-0050-plugin-draft-generation.md)）**：`POST /api/v1/extensions/drafts/preview` 按受控模板生成 `plugin.json` + 自包含 `server.py`（Python MCP stdio，仅标准库，工具名/说明/JSON Schema/返回文本模板由管理员填写，占位符 `{字段}` 替换）+ `README.md`，返回 manifest/server.py 供人工检查；`POST /api/v1/extensions/drafts/install` 生成 zip 并调用上方同一 `installZip` 校验/版本归档/注册链路（审计 `extension.draft.install`）。默认 `community` 信任等级；拒绝重复 id、非法 schema/工具名；不执行任意用户代码、不热改宿主。

## 6. 槽位管理

- `SlotRegistry` 维护 14 个 `SlotType` 的已登记实现与 active 实现；`register` 登记并激活、`offer` 仅登记、`bind` 切换并写 `capability_bindings`。
- `GET /api/v1/slots` 返回中文 `label/description/currentExtensionId/options`；`PUT /api/v1/slots/{slot}/binding {extensionId}` 校验实现类型后切换。审计 `slot.bind`。
- 管理端按作用域分 2 组展示（Agent 运行能力 / 平台基础设施）；仅 `options > 1` 的槽位可点击切换，单实现槽位只读；分组见 [frontend/ux.md](../frontend/ux.md#52-页面清单)。
- 约束：同一时刻每个工作区每槽位仅一个 active 实现；`SlotRegistry` 保存全局默认实现与工作区覆盖，未单独绑定的工作区回落默认实现。绑定写入 `capability_bindings` 并在事务提交后切换内存绑定；启动时 `SlotBindingLoader` 回读恢复，重启不丢失工作区绑定。`GET /api/v1/slots` 与 `PUT /api/v1/slots/{slot}/binding` 均按当前管理员工作区解析，不再影响其他工作区。

### 6.1 内置模块工具扩展与前端扩展点（rc.3）

- **模块内置工具扩展**：`ModuleToolProvider` 可声明内置工具（`ToolDescriptor(..., extensionId)`），出现在 NATIVE Run 工具集中；rc.3 新增 `html_widget`（扩展 id `builtin-html-widget`，只读，不要求插件授权，ADR-0039）与 `tool_search`/`tool_describe`/`skill_read`（渐进披露，ADR-0035）；0.0.2-rc.2 新增 `a2ui_widget`（扩展 id `builtin-a2ui-widget`，只读，不要求插件授权，保存 A2UI 声明式 spec 为 `kind=A2UI` 交互产物，ADR-0101）。
- **前端扩展点 2.0**：`@plugento/plugin-ui` 导出 `ExtensionRegistry`、`extensionRegistry`、`registerExtension`、`ExtensionSlot` 与 `ExtensionSlotName`（`message.action` / `composer.toolbar` / `session.sidebar` / `run.detail.tab` / `settings.section` / `file.previewer`）；扩展项 `{id, slot, title?, order?, component}`，同插槽按 `order` 升序、重复 `id` 忽略；`ExtensionSlot` 只透传宿主显式 props。工作台内置「聊天消息复制」通过该接口注册（`builtin.chat-message.copy`）。远程插件代码注入插槽尚未开放（ADR-0041）。

## 7. SDK 与开发工具

| SDK/目录 | 语言 | 用途 |
| --- | --- | --- |
| `sdk/plugin-sdk-python/plugento_sdk.py` | Python | MCP stdio 工具插件最小服务端（initialize/ping/tools/list/tools/call），`@plugin.tool(..., read_only=)`；`plugento_init.py` 脚手架生成 plugin.json/server.py/skills |
| `sdk/plugin-sdk-ts/` | TypeScript/JS | TS 插件 SDK（`index.js` + `index.d.ts` + `test/plugin.test.mjs`） |
| `sdk/plugin-sdk-java/` | Java | `io.github.xiaou61.plugento.pluginsdk.*` 最小插件 SDK，CI 用 `javac` 编译检查 |
| `plugento-extension-sdk-java`（Maven 模块） | Java | 宿主内扩展 SDK：`ExtensionManifestBuilder`、`ConfigField`、`SlotRegistration`、`PlugentoExtension`、testkit（`ScriptedModelProvider`、`TempDirFileStorage`） |
| `sdk/channel-sdk/` | Python | 渠道接入 SDK（对应 `CHANNEL` 槽位 `ChannelAdapter`） |
| `sdk/harness-acp/` | 文档 | 外部 Harness 接入说明（ACP v1） |
| `sdk/ui-sdk/` | 文档 | 插件 UI 协议 `plugin-ui/v1`（iframe + postMessage） |

开发指南：[docs/plugin-development.md](../../docs/plugin-development.md)；后台测试：`McpToolProviderTest`、`ExtensionManifestBuilderTest`、`CommunityPluginTrustTest`、`ExcelReconcilePocTest`。

## 8. 安全边界（必须保持）

- zip 与 manifest 解压/读取均做路径规范化，禁止 `..`、绝对路径、符号链接逃逸；插件技能 `file` 同样校验。
- 插件配置的 secret 只加密存储、不回显、不写日志/审计（审计中脱敏为 `******`）；不得把真实密钥写入仓库的 `plugin.json` 或文档。
- 子进程环境变量按白名单构造（`StdioMcpHost.applySafeEnvironment`，2026-12-21）：默认只继承上列运行时变量 + `PLUGENTO_ARTIFACT_DIR` + `PLUGENTO_CONFIG_*`，宿主其他变量不泄漏；`PLUGENTO_PLUGIN_ENV_PASSTHROUGH` 可显式追加透传名单。
- 第三方扩展默认 `community` 信任等级：所有工具需用户确认。
- 渐进披露不构成权限边界：`tool_search`/`tool_describe` 仅返回已授权工具的描述，`skill_read` 仅能读取当前 Agent 绑定或本 Run 指定的技能，三者均只读不执行业务操作；模型未经 describe 直接调用已授权工具名仍按原策略与确认规则处理。
- 交互式 HTML 产物（`html_widget`）只能经 `/api/v1/widgets/{id}/render` 以严格 CSP + `sandbox` iframe（无 same-origin）渲染，前端只接受 `event.source === iframe.contentWindow` 的 `widget:message` 文本并追加到输入框，不自动发送；`builtin-html-widget` 产物按会话成员鉴权（ADR-0039）。
- **MCP Apps（ADR-0101）**：MCP 网关工具 `_meta.ui.resourceUri` 指向的 `ui://` 资源按**不可信内容**处理——网关数据面 `POST /v1/mcp/resources/read` 仅放行 `ui://`，后端仅接受 `text/html` 且 ≤512KB 缓存到 `mcp_ui_resources`；工具调用成功后快照为 `html_widgets(kind=MCP_APP)`，复用交互产物严格 CSP iframe；管理端可审查/禁用（禁用即 403 且不再生成产物）；iframe 内 JSON-RPC 桥只接受 `event.source === iframe.contentWindow` 的消息，方法白名单 `ui/initialize` / `tools/list` / `tools/call` / `ui/update-model-context` / `ui/message` / `ui/open-link`（仅 http/https），未知方法 -32601；UI 发起的 `tools/call` 先由宿主弹确认框，并经 `/api/v1/widgets/{id}/mcp-app/tool-call` → `ToolGateway.invokeUiTool`（确认策略/输出护栏/不可信边界）且只能调用同一 Server 工具（`{extensionId}__{name}`），审计 `mcp-app.tool.call`；`ui/message` 只追加到输入框不自动发送；`updateModelContext` 落 `mcp_ui_contexts`（≤16KB）并由 `McpAppContextAugmenter` 以不可信标注注入后续 Run。
- **A2UI 声明式界面（ADR-0101）**：`a2ui_widget` 只接受 `{version:'a2ui/v1', title?, data?, components:[{id,type,props?,children?}]}`（组件白名单 `Card/Stack/Text/Table/Form/Input/Select/Button/Badge/Alert/Divider/List`、id 唯一、children 为字符串数组、≤100KB），前端 `@plugento/ui/a2ui` 的 `A2uiRenderer`（懒加载子路径，不进 `@plugento/ui` 主入口）再次校验白名单并纯文本插值 `{{path}}`，不解析 HTML/脚本；操作经同一回传通道追加到输入框。
- **AG-UI 兼容端点（ADR-0101）**：`POST /api/v1/ag-ui/run` 复用现有会话/Run/工具/确认/护栏链路，仅做事件映射（`AgUiEventMapper`），不改变内部 Run 事件模型；`/api/v1/ag-ui/**` 需要 `chat` scope（PAT/OAuth/应用级 API Key），CORS 仅放行请求头凭据（`Authorization`/`X-API-Key`），不放宽 Cookie 跨源。
- 前端扩展点组件在宿主内运行，必须只使用宿主传入的受控 props，不得直接读取全局 Cookie/存储或发起网络请求（ADR-0041）。

# ADR-0102 · Agent Skills（SKILL.md）与 MCP Registry 发现

- 状态：Accepted（2026-12-31 落地，目标版本 `0.0.2-rc.2`，主题 #217）
- 日期：2026-12-31
- 相关：[agents-and-skills](../agents/agents-and-skills.md)、[mcp-gateway-plugin-spec](../extensions/mcp-gateway-plugin-spec.md)、[api](../api/api.md)、[data-model](../architecture/data-model.md)、[ux](../frontend/ux.md)、[security-and-config](../operations/security-and-config.md)、[ADR-0020](ADR-0020-mcp-gateway-plugin-contract.md)、[ADR-0070](ADR-0070-outbound-webhooks.md)、[ADR-0092](ADR-0092-security-guardrails-and-dlp.md)

## 背景

0.0.2-rc.1 的技能市场只有自有格式的自定义技能（Key / 名称 / 说明 / 提示词）与 5 个内置模板，不能与外部 Agent 生态交换技能；Agent Skills 开放标准（`agentskills.io`）以 `SKILL.md`（YAML frontmatter + Markdown 正文）成为 Claude Code / Codex / Cursor 等通用 Agent 的技能格式，社区技能库已大量存在。与此同时，MCP 网关只能手工登记 MCP Server（URL/命令/凭据），官方 MCP Registry 已收录大量 Server，管理员缺少只读发现、信任分级与一键预填登记的入口。

本期（R2-4 + R2-5）目标是**首版端到端**：技能市场兼容 `SKILL.md` 导入/导出并展示来源与信任标签；管理端新增 MCP 发现页，只读浏览官方 MCP Registry / Server Card，一键预填 MCP 网关登记表单（管理员补凭据并确认），并能把 Plugento 知识库 MCP 端点生成 Server Card。两类外部内容一律视为不可信输入，与工具/内容信任分级联动，为 R2-7 工具投毒与 rug-pull 检测预留钩子。

## 决策

### 1. 技能数据模型与迁移（`V20270112000000__skills_registry.sql`，MySQL/PostgreSQL 同名同版本）

`skills` 表新增列（既有列不改语义；`description` 放宽到 1024 以承载标准 frontmatter）：

| 列 | 说明 |
| --- | --- |
| `source` | 来源：`local`（管理端新增，默认）、`template`（模板安装）、`import`（SKILL.md 导入）；插件技能不落库，视图层标 `plugin` |
| `trust_level` | 信任等级：`local`（本地/模板，默认）、`community`（导入未验证）；插件技能视图层标 `official` |
| `license` / `compatibility` | 标准 frontmatter 可选字段（license ≤128、compatibility ≤500） |
| `metadata_json` | 标准 `metadata`（string→string 映射）JSON |
| `allowed_tools` | 标准 `allowed-tools`（空格分隔工具名，原样保存与展示） |
| `content_hash` | 技能正文 SHA-256（`Utils.sha256Hex(promptMd)`），供 R2-7 内容篡改/投毒检测比对 |

不新增表；旧数据默认 `source=local`、`trust_level=local`，`content_hash` 为空按需在下次更新时补齐。

### 2. SKILL.md 解析、校验与纯文本边界（`plugento-kernel`）

- `SkillMarkdown`：只实现标准 YAML 子集（顶层标量/块标量 `|`/`>`/嵌套映射/列表/行内列表），**不引入 YAML 依赖**；未知字段忽略（向前兼容），重复键、Tab 缩进、超过两层嵌套报错。
- 校验规则（中文可读错误，`IllegalArgumentException` → 400）：
  - `name` 必填：`^[a-z0-9]+(?:-[a-z0-9]+)*$`，≤64 字符（无首尾/连续连字符）；包内位于一级子目录时**必须与目录同名**；
  - `description` 必填：≤1024 字符；
  - `license` ≤128、`compatibility` ≤500；
  - `metadata`：string→string 映射，≤32 项，键 `[A-Za-z0-9_-]{1,64}`，值 ≤500；
  - `allowed-tools`：空格分隔工具名（或字符串列表），每项 `[A-Za-z0-9_.:/*()@-]` ≤100 字符，最多 50 个、总长 ≤1024；
  - 正文必填且 UTF-8 ≤60000 字节（适配 MySQL `TEXT` 上限）。
- `SkillPackage`：支持单文件 `content`、目录 `files[{path,content}]`、`zipBase64` 三选一导入：
  - 必须恰好包含一个 `SKILL.md`（包根或一级子目录；多级嵌套/多个/缺失均拒绝）；
  - 路径规范化：拒绝绝对路径、`..`/`.` 空片段、驱动器前缀，防路径穿越；zip 限 ≤1MB、条目 ≤200、解压总量 ≤1MB、`SKILL.md` ≤64KB；跳过 `__MACOSX/` 与 `.DS_Store`；
  - **首版只支持纯文本技能**：只保存 `SKILL.md` 正文与元数据；`scripts/`、`references/`、`assets/` 等文件不落盘，仅作为 `ignoredFiles` 返回并提示（脚本/附件后置或另行安全处理）。

### 3. 接口与审计

- `POST /api/v1/admin/skills/import`（ADMIN，`@AuditAction` `skill.import`）：请求 `{fileName?, content?, files?:[{path,content?}], zipBase64?}` → `{skill, ignoredFiles, warnings}`；同名（含插件技能）已存在时 400；导入后 `source=import`、`trustLevel=community`、`enabled=true`；`allowed-tools` 仅保存展示、**不授予工具权限**（仍由插件与策略决定），并返回提示 warning；正文 >500 行提示精简。
- `GET /api/v1/admin/skills/{id}/export`（ADMIN，只读）：返回 `application/zip`，内含 `<name>/SKILL.md`（`SkillMarkdown.render`：name/description/license/compatibility/metadata/allowed-tools + 正文），`Content-Disposition: attachment; filename="<name>.zip"`；仅限本工作区自定义技能（插件技能无 id 不可导出），不存在 404。旧 key 若不符合标准 name 规则，导出时规范化为合法 name。
- 管理端技能列表 `SkillAdminView` 增加 `source/trustLevel/license/compatibility/metadata/allowedTools/contentHash`；技能市场卡片展示来源标签（插件/本地/模板/导入）与信任标签（官方信任/本地信任/社区导入 · 未验证）。现有模板安装写 `source=template`，管理端新增写 `source=local`。

### 4. MCP Registry 发现（`plugento-web` BFF，只读）

- 外部端点固定为官方 Registry `GET {baseUrl}/v0/servers?limit=&search=&cursor=`（`plugento.mcp-registry.base-url`，默认 `https://registry.modelcontextprotocol.io`）；浏览器不直连外部，经管理端 BFF `GET /api/v1/admin/mcp-registry/search?q=&limit=&cursor=` 获取归一化条目 `{registryId, name, description, version, source, trustLevel, verified, transport, url, command, requiredConfig, secretConfig, repositoryUrl, homepageUrl, prefillRef, updatedAt}` 与 `{items, available, degraded, stale, nextCursor, message, source}`。
- **外部内容不可信**：宽容解析 `servers/items/data/results` 与 `server` 包装、`remotes[]`（`streamable-http`/`sse`）、`packages[]`（npm→`npx -y <id>`、pypi→`uvx <id>`、oci→`docker run -i --rm <id>`）、`environmentVariables[]`（`isSecret` 归入 secretConfig）、`_meta` 的 `isLatest`/`updatedAt`；字段类型不符或缺失时跳过该条目；同 `registryId` 去重优先 `isLatest=true`。
- **信任分级**：`official`（命名空间为 `io.modelcontextprotocol` / `com.modelcontextprotocol` / `io.github.modelcontextprotocol` / `com.github.modelcontextprotocol` / `io.github.github` / `com.github.github`，或条目显式 `verified=true`/`trustLevel=official`），否则 `community`；来源统一记为 `source=official-registry`。手动导入的 Server Card 信任等级按 `local`（本地未验证）。
- **SSRF / 超时 / 限流 / 降级**：查询前对完整目标 URL 复用 kernel-api 的 `OutboundUrlPolicy.validate(url, allowPrivate, "MCP Registry 地址")`（与出站 Webhook 的 `OutboundUrlGuard` 同源）（仅 http/https、禁止 userinfo、默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA；`plugento.mcp-registry.allow-private-host` 仅供测试/可信内网镜像）；`HttpClient` 不跟随重定向、连接超时 3s、请求超时 `timeoutMs`（默认 8000）、响应上限 2MB；每管理员用户固定分钟窗口限流 `rateLimitPerMinute`（默认 30，0 关闭，超限 429）；成功结果按 `q|limit|cursor` 缓存 `cacheSeconds`（默认 120，最多 200 条）；上游失败时优先返回 30 分钟内的陈旧缓存（`degraded=true, stale=true, available=true`），无缓存返回 `available=false` 的降级提示；连续 3 次失败熔断 30s。`enabled=false`（`PLUGENTO_MCP_REGISTRY_ENABLED`）直接返回未启用提示。
- **Server Card 生成**：`GET /api/v1/admin/mcp-registry/server-card` 返回 Plugento 知识库 MCP 端点（`POST /api/v1/mcp`）的 Server Card JSON（`serverCardVersion: "1.0"`、`serverInfo{name:"plugento-knowledge", title, version}`、`transport{type:"streamable-http", url}`、`authentication{type:"bearer", tokenPrefix:"pkb_"}`、`capabilities.tools`、4 个工具名与说明、`trustLevel:"official"`、`source:"plugento"`、`generatedAt`），公开地址优先 `plugento.mcp-registry.public-base-url`（`PLUGENTO_PUBLIC_BASE_URL`），否则取当前管理端请求的 scheme+Host；**不包含任何凭据或令牌**。
- Server Card / Registry 条目 JSON 的解析预填在浏览器端完成（`parseServerCardJson`），仅生成网关登记表单预填，不发起网络请求、不自动登记。

### 5. 一键预填登记与信任分级联动（MCP 网关 Go 服务）

- 管理员在「MCP 发现」页选择条目 → 跳转「MCP 网关」并预填登记表单 `{ref, name, transport, url, command, trustLevel, source, sourceName, sourceVersion}`，弹窗以 warning 提示外部条目不可信，管理员需核对端点/命令、补凭据并点击登记（仍走现有 `POST /api/v1/admin/mcp-gateway/servers`，经代理审计 `mcp-gateway.config`）。
- MCP 网关 `mcp_servers` 新增可选来源/信任字段 `source`（`manual`/`registry`/`server-card` 等，缺省 `manual`）、`trust_level`（`official`/`community`/`local`，缺省 `local`）、`source_name`（Registry 全名）、`source_version`；`ServerInput`/`ServerView` 透出，管理端网关卡片显示信任标签与来源；旧 SQLite 库打开时自动补列（`ALTER TABLE ... ADD COLUMN`，缺列忽略），Redis 存储随 `domain.Server` JSON 自动扩展；PATCH 仅改名称时保留来源/信任，可人工复核变更信任等级。该字段为 R2-7 工具投毒/rug-pull 检测与处置提供来源与信任基线。
- 校验：`trustLevel` 仅允许 `official`/`community`/`local`，来源字段长度受限（source ≤32、sourceName ≤200、sourceVersion ≤64），非法 400。

### 6. 管理端 UI

- 技能市场（`SkillsPage`）：新增「导入 SKILL.md」弹窗（单文件 / 目录 / zip 三选一，前端读文本/转 Base64/收集目录路径，后端校验），导入后弹窗提示 warnings 与被忽略文件；自定义技能卡片新增「导出 SKILL.md 包」；卡片展示来源、信任、license、compatibility、allowed-tools 标签。
- 新增「MCP 发现」页（`mcp-registry` 路由，能力 `mcp-gateway`，仅能力开启时显示）：关键词搜索 + 每页条数 + 加载更多、降级/不可用提示、条目卡片（信任/版本/传输/需配置/仓库）、「预填到 MCP 网关登记」按钮、「导入 Server Card JSON」弹窗、Plugento 知识库 Server Card 生成与复制/下载。
- 组件仅从 `@plugento/ui` 导入（新增导出 `GlobalOutlined` 图标）；白蓝企业风沿用 `SectionHead`、`plugento-market-card` 卡片网格与现有 Modal/Alert/JsonView。

### 7. 本期不包含

- SKILL.md 内 `scripts/`、`references/`、`assets/` 等附件的落盘与执行（首版纯文本，忽略并提示）；
- 技能/Registry 远程仓库同步、订阅与自动更新、签名校验与审核流；
- MCP Registry 写操作（发布/登记到官方 Registry）与自动登记（只读浏览 + 人工确认登记）；
- R2-7 的工具描述指纹变化检测与安全事件中心（本期只落信任分级、来源与 `content_hash` 数据基线）。

## 后果

**正面**

- 技能市场可与标准 `SKILL.md` 生态互换，来源/信任标签让管理员一眼区分插件、本地、模板与外部导入技能；
- 管理员可在管理端发现官方 Registry 条目并在数步内完成 MCP Server 登记，Plugento 知识库 MCP 端点可生成 Server Card 对外被发现；
- 外部内容只在 BFF 解析、只读展示与预填，不自动登记，SSRF/超时/限流/降级齐全；信任分级与 `content_hash` 为 R2-7 打底。

**代价与约束**

- 自研 YAML 子集解析器只覆盖标准 frontmatter 常用写法（不含锚点/多文档/复杂嵌套），复杂 YAML 会被明确拒绝；
- 首版不保存技能附件，导入含脚本的技能包只保留 SKILL.md；
- 每用户限流与缓存为单实例内存态（与既有单实例部署前提一致）；
- Registry 外部可用性不可控：降级时只能提示不可用或返回陈旧缓存，需管理员重试或手工导入 Server Card；
- MySQL `TEXT` 上限约束正文 ≤60000 字节（约 1.5 万汉字）。

## 备选方案与否决原因

- **引入 SnakeYAML 解析 frontmatter**：后端未直接依赖 snakeyaml，标准 frontmatter 只需 YAML 子集；自研解析器零依赖、报错可读、可单测。否决。
- **前端直连官方 Registry**：会绕过 SSRF 防护与限流，且受 CORS 影响；改为后端 BFF 统一防护与缓存降级。否决。
- **预填即自动登记 MCP Server**：外部内容不可信，凭据也需管理员补填；坚持人工确认登记。否决。
- **技能正文/附件整体落盘保存**：脚本与二进制涉及执行边界与存储治理，首版明确纯文本，附件后置。否决。
- **为 Registry 单独建表持久化目录**：发现页只需实时查询 + 短缓存；登记后的来源/信任写入网关 Server 字段即可。否决。

## 参考

- Agent Skills 标准（`agentskills.io`）：`SKILL.md` 目录结构与 frontmatter 字段 `name` / `description` / `license` / `compatibility` / `metadata` / `allowed-tools`
- 官方 MCP Registry：`registry.modelcontextprotocol.io`（`GET /v0/servers`）、Server Card 发现卡
- OWASP Top 10 for Agentic Applications 2026（ASI04 工具投毒与 rug-pull，R2-7 后续）
- 仓库实现：`SkillMarkdown`、`SkillPackage`、`SkillAdminService`、`McpRegistryService`、`McpRegistryController`、`mcp-gateway` `domain.Server` 来源/信任字段、管理端 `SkillsPage` 与 `mcp-registry` 页

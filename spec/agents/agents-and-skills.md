# 05 · 多 Agent、技能与市场

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31

## 1. 模型

Plugento 不是单 Agent 配置：工作区可维护多个 `AgentProfile`，每个 Agent = 系统提示词 + 模型 Profile + 分类/图标 + 一组技能 Key；工作台可为不同会话选择不同 Agent；技能同样支持“市场”（插件技能、技能模板、自定义技能）。“市场”在 rc.1 是**管理端页面 + 模板安装**形态，不涉及外部公网注册表。

```
AgentProfile 1 ── N（skill_keys_json）──► SkillKey（插件技能 / 自定义技能）
Session ──► AgentProfile（创建时指定；缺省取默认 Agent；无默认回退 workspace 1 默认）
Run ──► AgentProfile（会话绑定）+ 本次临时 skillKey
```

## 2. AgentProfile 字段

取自 `agent_profiles` 表与 `AgentProfileView`：

| 字段 | 说明 |
| --- | --- |
| `id` / `workspaceId` | 工作区隔离 |
| `name` | 必填，同工作区唯一（模板安装重名报错） |
| `icon` | emoji（默认 `🤖`）或上传后的 `/api/v1/agent-icons/...` URL（最多 255 字符） |
| `avatar` | 动效头像外观（`avatar_style_json`）：`shape / color / material / expression`，取值见 §2.3；缺省回退默认（circle / blue / flat / natural） |
| `description` | 简介 |
| `category` | 默认 `通用`；管理端候选：通用/办公/财务/研发/数据分析/客服 |
| `systemPrompt` | 注入系统提示词（未引用模板时的纯文本提示词；也支持 <code v-pre>{{> key}}</code> 片段与内置变量） |
| `promptTemplateId` / `promptVersionNo` / `promptVariables` | 引用提示词模板库（ADR-0060）：`prompt_template_id`、`prompt_version_no`（`NULL`=跟随线上版本，非空=固定版本）、`prompt_variables_json`（绑定处变量值）；模板模式与 `systemPrompt` 二选一，`promptTemplateId=0` 清除引用；运行时按线上/固定版本渲染后作为系统提示词基础段 |
| `modelProfileId` | 可空，空则使用默认模型 Profile |
| `skillKeys` | 绑定技能 Key 列表（去重、规范化） |
| `pluginKeys` | 可用插件 id 列表（`plugin_keys_json`）；`null` 兼容旧行为（可见工作区全部已启用插件工具），`[]` 不授予任何插件工具，数组仅允许所列插件；缺省创建/模板安装为 `null` |
| `isDefault` / `enabled` | 默认 Agent 只能一个；停用后不出现在工作台 `/agents` |

**Agent 级工具范围**：自建 Agent 的模型工具列表按 `pluginKeys` 过滤（`ChatService`）；`ToolGateway` 调用前再次校验目标工具所属插件是否在范围内，越权返回 `TOOL_NOT_ALLOWED`（不进入确认卡）。技能 `skillKeys` 仍只影响系统提示词，不限制工具。**rc.3 渐进披露**：工作区开启 `tools.progressive` 时（ADR-0035），模型初始只看到常驻工具（模块内置工具 + 本次点名技能 `skills[].tools` 声明的工具 + `tool_search`/`tool_describe`），其余已授权工具按命名空间目录列出、按需 describe 后 pin 进本 Run 的工具集；`pluginKeys` 校验与 `ToolGateway` 权限规则不变。**工具治理补齐（rc.1，ADR-0090）**：`tool_search` 支持拆词与 `mcp.toolAliases` 别名、排序为整串/全名/短名/别名优先；`tool_describe` 未命中保留「工具不存在或未授权」并附 `hint`；调用前只做 JSON 对象与顶层 `required` 轻量校验，未知工具/未授权工具/非法参数/缺少必填参数返回可修正提示（不泄露未授权工具名），完整参数校验仍由工具自身负责。管理端 Agent 向导「能力配置」步骤提供「可用插件」多选（新建与旧数据默认全选当前已启用工具插件，显式清空即 `[]`），Agent 卡片展示可用插件标签；`null`（历史数据/模板安装）显示为「全部已启用插件」。

### 2.1 官方 Agent 模板（`AgentProfileService.TEMPLATES`）

| templateKey | 名称 | 图标 | 分类 | 绑定技能 |
| --- | --- | --- | --- | --- |
| `office-assistant` | 通用办公助手 | 🤖 | 通用 | — |
| `excel-reconciler` | Excel 对账专员 | 📊 | 财务 | `excel-reconcile` |
| `text-analyst` | 文本洞察助手 | 📝 | 办公 | — |
| `finance-reviewer` | 财务审阅助手 | 🧾 | 财务 | `excel-reconcile` |
| `prd-writer` | 需求分析助手 | 📋 | 研发 | — |

模板安装 = 复制提示词/图标/分类/技能组合创建新的 AgentProfile，不保留到模板的引用。

### 2.2 图标上传

- 接口：`POST /api/v1/agent-profiles/icon`（管理员），multipart 字段 `file`；限制 ≤1MB，按 Content-Type 与文件头 magic 校验 PNG/JPG/WebP/GIF，拒绝伪装扩展名。
- 存储：`data/files/agent-icons/<uuid>.<ext>`；返回 URL `/api/v1/agent-icons/<fileName>`。
- 读取：`GET /api/v1/agent-icons/{fileName}` 公开（`AuthFilter` 放行 GET），`Cache-Control` 长缓存与 `X-Content-Type-Options: nosniff`，文件名白名单校验防路径穿越。
- 审计：`agent.icon.upload`。`icon` 作为静态回退图标：所有展示位默认用动效头像（见 §2.3），仅 WebGL 2 不可用、渲染错误或减少动态偏好时由 `AgentIcon` 展示（图片或 emoji 回退）。

### 2.3 动效头像外观

- 所有 Agent 展示位使用 [Bloub](https://github.com/meowsora/bloub) WebGL 2 动效头像（`@plugento/ui/avatar` 的 `AnimatedAgentAvatar`，ADR-0056）：工作台顶栏 40px（按运行状态切换 `idle / think / work / speak`）、聊天页空态 44px、侧栏 Agent 列表与「其他对话 / 共享给我的」分组 26px、管理端 Agent 市场卡片与模板卡片 36px、向导确认摘要 44px、外部运行底座列表 30px、向导「图标」字段 64px 预览；外观取对应 Agent 的 `avatar` 配置（模板、外部底座与分组无配置时用默认或固定外观）。Bloub 3.0 全页共享一个离屏 WebGL 2 上下文（各画布以 `bitmaprenderer` 接收位图，视口外实例自动暂停）；无 WebGL 2 / 渲染错误 / 减少动态偏好时回退静态 `AgentIcon`（`icon`），上下文丢失自动恢复。
- 可选值（Bloub 内置预设）：`shape`（circle/cloud/ghost/octopus/droplet/squircle/capsule/diamond/flower/hexagon/pebble/pentagon/spark/triangle）、`color`（ink/brown/red/orange/amber/green/turquoise/blue/purple/pink/gray）、`material`（flat/plush/sticker/matrix）、`expression`（natural/focus/curious/unsure/smile/surprise/concern/firm/drowsy）。
- 存储：`agent_profiles.avatar_style_json`（NULL=默认）；保存时缺省字段补默认、非白名单值 400；读取时缺失/脏数据回退默认。
- 管理端：Agent 向导「基本信息」的「图标」字段使用 64px `AnimatedAgentAvatar` 实时预览（外观取当前表单的 `avatar`，`icon` 作静态回退），下方「动效头像外观」字段（`AgentAvatarStyleField`）提供形状/颜色/材质/表情下拉与「恢复默认」，选择即更新该预览；Agent 市场卡片与管理端列表也以动效头像展示对应 Agent 的 `avatar` 外观。

## 3. 技能体系

技能是“可复用提示词模板”，不是可执行工具；工具来自插件。两类来源：

| 来源 | 存储 | 管理 |
| --- | --- | --- |
| 插件技能 | 插件目录 `skills/*.md`，在 `plugin.json.skills[]` 声明 | 随插件加载，只读；当前 `excel` 插件提供 `excel-reconcile` |
| 自定义技能 | `skills` 表（workspace_id + skill_key 唯一） | 管理端 CRUD 或模板安装 |

- `skillKey` 规则：`^[a-z0-9][a-z0-9-]*$`；不可与插件技能重复（列表合并时插件优先）。
- 工作台 `GET /api/v1/skills` 返回合并后的启用技能（插件技能 + 已启用自定义技能），供输入区勾选（单选，可取消）。
- **技能渐进披露（rc.3，ADR-0035，开关 `skills.progressive` 默认关闭）**：开启后 NATIVE Run 的系统提示词中，本次请求显式选中的 `skillKey` 仍全文注入；Agent 通过 `skillKeys` 绑定但本次未点名的技能只注入「技能大纲」一行（`- <skillKey>（<名称>）：<description>；章节：<Markdown 二级标题列表>`，无标题标「全文」），模型需要细节时调用只读内置工具 `skill_read{skillKey, section?}` 读取：`section` 为空返回大纲+正文（>12000 字符截断并提示按节读），`section` 为 `## 标题` 文本时精确/去空白匹配返回该节（含子节，≤12000 字符）。**授权范围**仅限当前 Agent 的 `skillKeys` ∪ 本 Run 的 `runs.skill_key`（提供者按 `ToolInvocationContext.runId` 查 `runs` 与 `agent_profiles` 得到），范围外统一返回「技能不存在或未绑定」；插件技能读 `ExtensionManager.findSkill` 内存文本，自定义技能读 `skills.prompt_md`（按当前 `workspaceId` + `enabled`），不开放任意路径读取。

### 3.1 官方技能模板（`SkillAdminService.TEMPLATES`）

| key | 名称 | 说明 |
| --- | --- | --- |
| `meeting-minutes` | 会议纪要整理 | 议题/结论/待办/负责人/截止时间，未明确标“待确认” |
| `weekly-report` | 周报生成 | 本周完成/关键进展/问题与风险/下周计划，可量化 |
| `data-cleaning` | 表格数据清洗 | 先检查列结构与数据质量，出方案确认后再写入结果文件 |
| `email-polish` | 商务邮件润色 | 保留事实、不新增承诺；主题/正文/结尾 |
| `contract-review` | 合同要点审阅 | 提取主体/金额/期限/违约责任/付款方式等，列风险与待法务确认事项 |

- 模板安装写为自定义技能记录（`source=template`、`trust_level=local`）；`GET /admin/skills/templates` 返回已安装标记；重复安装报冲突。
- 技能 CRUD：管理端 `/api/v1/admin/skills`（POST 默认 `enabled=true`，可自定义 key 或自动生成；管理端新增 `source=local`、`trust_level=local`）；审计 `skill.create/update/delete`。
- 技能记录附带来源与信任分级（0.0.2-rc.2，ADR-0102）：`source`（`plugin` 插件视图层 / `local` 本地 / `template` 模板 / `import` 导入）、`trust_level`（`official` 插件内置 / `local` 本地与模板 / `community` 导入未验证）、`content_hash`（正文 SHA-256，供 R2-7 篡改检测）；管理端卡片展示来源与信任标签。

### 3.2 提示词模板库（ADR-0060）

独立「提示词库」菜单（管理端 `prompts`）：模板 + 不可变版本 + 变量/片段渲染，运行时统一经 `PromptTemplateApi` 解析。

- **存储**：`prompt_templates`（`workspace_id + template_key` 唯一；`content`、`variables_json`、`tags_json`、`current_version`、`published_version`）与 `prompt_template_versions`（只增不改的版本快照：`content/variables_json/change_note/created_by/created_at`）。
- **草稿 / 线上双轨**：创建 = v1 且自动发布；编辑内容或变量 = 新草稿版本（`current_version+1`），仅改元数据不产生版本；发布 = 切换 `published_version`（运行时立即生效）；恢复 = 把旧版本复制为新草稿，不改线上；Key 创建后不可修改。
- **变量**：<code v-pre>{{name}}</code> 自定义变量（声明 `name/label/defaultValue/required/description`，每版本快照，最多 50 个；保留名 `date/datetime/agent_name/user_name/input/previous/payload` 不可声明）；解析顺序为绑定值 → 运行上下文 → 默认值，未解析占位符原样保留并在试渲染列出。
- **片段引用**：<code v-pre>{{> template-key}}</code> 解析被引用模板的线上版本并递归渲染（最多 5 层）；保存时校验存在、禁止自引用与循环；缺失/未发布/超深时保留原样并记入 `unresolved`。
- **绑定与运行时**：
  - Agent 向导「能力配置」→ 系统提示词来源可切换「自定义编写 / 引用提示词模板」，选模板 + 版本策略（跟随线上 / 固定版本）+ 变量值 + 预览渲染；存 `agent_profiles.prompt_template_id/prompt_version_no/prompt_variables_json`，校验必填变量；`ChatService` 运行时上下文提供 `date/datetime/agent_name/user_name`。
  - 定时任务与 Webhook 表单可选择提示词模板（跟随线上）+ 变量值（`scheduled_tasks` / `webhook_triggers` 同名列）；定时触发上下文提供 `date/datetime`，Webhook 额外提供 `payload`（事件 JSON 仍追加在末尾）。
  - 工作流步骤提示词支持内联 <code v-pre>{{> key}}</code> 片段（编辑器提供「插入提示词模板片段」下拉），执行时上下文提供 `input/previous/agent_name/date/datetime`。
  - 未绑定模板的纯文本提示词同样经模板渲染器渲染（支持片段与内置变量）。
- **引用与删除保护**：引用列表覆盖 `AGENT / SCHEDULED_TASK / WEBHOOK / WORKFLOW / PROMPT_TEMPLATE` 五类；仍被引用时删除返回 400。
- **试渲染**：`POST /api/v1/admin/prompts/preview` 只读 dry-run（自动填充 `date/datetime`，可传 `context`），不写审计；管理端编辑器与 Agent 向导用其生成预览与未解析提示。
- **内置模板**（5 个，一键导入）：`general-assistant`（通用办公助手）、`customer-service`（客服回复助手）、`meeting-minutes`（会议纪要整理）、`code-reviewer`（代码审查助手）、`excel-reconciler`（Excel 对账专员）。
- **管理端页面**：模板卡片（线上/草稿版本标签、Key、标签、变量、内容预览、编辑/版本/引用/删除）+ 关键词与分类筛选 + 分页 + 内置模板区；编辑抽屉含变量定义（含「从内容识别变量」）、片段插入、示例值实时试渲染；版本抽屉支持查看、行级 diff、发布、恢复为草稿；引用弹窗展示五类引用。

### 3.3 Agent Skills（SKILL.md）导入导出（0.0.2-rc.2，ADR-0102）

技能市场兼容 Agent Skills 开放标准（`agentskills.io`）：`skill-name/SKILL.md`（YAML frontmatter + Markdown 正文）。首版仅支持**纯文本技能**（`scripts/`、`references/`、`assets/` 等附件不保存，仅在导入结果 `ignoredFiles` 中提示忽略）。

- **frontmatter 校验**（`SkillMarkdown`，自研 YAML 子集解析，未知字段忽略）：`name` 必填（`^[a-z0-9]+(?:-[a-z0-9]+)*$`，≤64，无首尾/连续连字符；位于一级子目录时须与目录同名）；`description` 必填（≤1024）；`license`（≤128）、`compatibility`（≤500）、`metadata`（string→string，≤32 项）、`allowed-tools`（空格分隔工具名或字符串列表，≤50 个，≤1024）；正文必填且 UTF-8 ≤60000 字节。`allowed-tools` 仅声明与展示，**不授予工具权限**（仍由插件信任等级与 PolicyProvider 决定）。
- **导入**：`POST /api/v1/admin/skills/import`（ADMIN，审计 `skill.import`），请求三选一 `{content}`（单文件）/ `{files:[{path,content?}]}`（目录，读 `webkitRelativePath`）/ `{zipBase64}`（zip 包，≤1MB）；`SkillPackage` 校验恰好一个 `SKILL.md`（包根或一级子目录）、拒绝路径穿越与绝对路径、zip 条目 ≤200 且解压总量 ≤1MB；同名（含插件技能）已存在 400；落库 `source=import`、`trust_level=community`、`enabled=true`，保存 license/compatibility/metadata/allowedTools 与 `content_hash`；响应 `{skill, ignoredFiles, warnings}`（`allowed-tools` 不授权提示、正文 >500 行提示）。
- **导出**：`GET /api/v1/admin/skills/{id}/export`（ADMIN，只读）返回 `application/zip`，内含 `<name>/SKILL.md`（规范 frontmatter + 正文；旧 key 自动规范化为合法 name），`Content-Disposition: attachment; filename="<name>.zip"`；仅本工作区自定义技能可导出。
- **管理端技能市场**：新增「导入 SKILL.md」弹窗（单文件 / 目录 / zip）、自定义技能「导出 SKILL.md 包」按钮；卡片展示来源（插件/本地/模板/导入）、信任标签（官方信任/本地信任/社区导入 · 未验证）、license、compatibility、allowed-tools。

## 4. 运行时组合逻辑（`ChatService`）

1. **创建会话**：`POST /sessions {title?, agentProfileId?}`；未传则取工作区默认启用 Agent；`sessions.agent_profile_id` 落库。
2. **发起运行**：`POST /sessions/{id}/runs {content, attachmentIds, skillKey?}`。
   - 取会话绑定 Agent（若已删除/停用回退默认 Agent）；
   - `buildSkillPrompt(workspaceId, agentProfile, skillKey)`：先合并 AgentProfile 的 `skillKeys`，再追加本次请求的 `skillKey`，去重后逐个解析提示词（插件技能→插件定义；自定义技能→`skills.prompt_md`），注入系统提示词（`skills.progressive=true` 时未点名绑定技能改为大纲 + `skill_read`，见 §3）；
   - 其余系统提示词 = 解析后的基础提示词（绑定提示词模板时按线上/固定版本 + 变量渲染，否则为 `systemPrompt` 文本经模板渲染器展开片段/内置变量）+ 技能区块；附件登记为上传文件并在上下文引用（ADR-0060）；
   - 运行记录写入 `runs`（含 `agent_profile_id`、`skill_key`、rc.3 的 `initiator_user_id`=本次触发成员 user_id）；**委托身份**：`ContextAugmenter.ContextRequest.userId`（个人记忆/个人知识上下文）与 `ToolGatewayImpl` 的 `ToolInvocationContext.userId` 均取发起人（历史 Run 为空回退 `sessions.user_id`），会话所有者不再被冒用；用户维度 Token 配额按发起人检查与汇总。
   - **多人会话上下文**（ADR-0034）：`USER_MESSAGE`/`QUEUED_MESSAGE` 载荷记录 `senderId/senderName`；`ChatService` 组装 `ChatMessage` 历史时对 `USER` 消息加「发送人姓名：」前缀（`messages.content` 保持原文不变）；Run 真正开始执行时读取 `sessions.chat_heard_event_id` 之后的 `CHAT_MESSAGE`（≤100 条，超出取最近 100 条并注明省略条数）格式化为 `<chat>` 非指令参考块，拼在本轮用户提问之前（仅本次模型输入/外部底座 prompt，不写 `messages`），Run 进入 `RUNNING` 后原子推进水位，失败/取消不推进。
   - **渐进披露上下文**（ADR-0035）：`tools.progressive=true` 时 `ContextProvider`/`ChatService` 在系统提示词追加 `【可用工具目录】`（按 `origin` 命名空间列出非常驻工具，总长受 `tools.catalogMaxTokens` 限制）；`HarnessRequest.tools` 仅含常驻工具与 `tool_search`/`tool_describe`，`DefaultHarnessEngine` 每步通过 `ToolGateway.disclosedTools(runId, workspaceId)` 合并本 Run 已披露工具；`ContextBudget` 的 `context.budget` Trace 事件新增 `toolsSchemaTokens`、`toolsTotalAvailable`、`toolsPinnedCount`、`toolsDisclosureMode` 字段，`llmRequestJson.contextBudget` 同步包含。
3. **展示**：顶栏显示当前 Agent 名称/分类/绑定技能；技能标签点击后预填输入提示；运行详情与审计记录 Agent/技能上下文。

## 5. API 摘要

- 工作台：`GET /api/v1/agents`、`GET /api/v1/skills`、`POST /api/v1/sessions`。
- 管理端：`/api/v1/agent-profiles`（CRUD、`GET /templates`、`POST /templates/{key}/install`、`POST /icon`）、`/api/v1/agent-icons/{fileName}`、`/api/v1/admin/skills`（CRUD、`GET /templates`、`POST /templates/{key}/install`、`POST /import` 导入 SKILL.md、`GET /{id}/export` 导出 SKILL.md 包）、`/api/v1/admin/prompts`（CRUD、`/options`、`/builtin`、`/builtin/{key}/install`、`/{id}/versions`、发布/恢复、`/{id}/references`、`/preview`）。
- 详细字段/状态码见 [api/api.md](../api/api.md) 与 [architecture/data-model.md](../architecture/data-model.md)。

## 6. 运行底座：自建与外部 Agent（可选模块，默认关闭）

Agent 只有一种实体——`AgentProfile`；每个 Agent 通过 `runtime_kind` 选择**运行底座**：

- `NATIVE`（默认）：Plugento 自建，走内核 `HarnessEngine` + 14 槽位 + 模型配置/技能/MCP 工具/工具确认。
- 外部底座（如 `claude-code` / `codex` / `pi`，或管理员自定义的 `runtime_key`）：外部运行时自带执行循环、模型与工具，**不占用槽位**，由可选模块 `plugento-external-agent` 在 **Docker 云端沙箱**中经 ACP v1 执行。模块由 `plugento.external-agents.enabled` 控制（默认 `false`；关闭时管理端无「运行底座」菜单、接口 404、能力清单不含 `external-agents`、新建 Agent 只能选 `NATIVE`）。

- **创建/编辑 Agent**：管理端「Agent 市场」新建或编辑弹窗提供「运行底座」下拉：`自建（Plugento 内置 Harness）` + 当前工作区已启用的运行底座（内置 Claude Code / Codex / Pi）。选择外部底座时隐藏模型配置/技能组合/系统提示词（这些字段不生效），Agent 的图标/名称/分类/简介/默认/启停仍然有效；`AgentProfileService` 校验 `runtimeKind`（`NATIVE` 或 `^[a-z0-9][a-z0-9-]*$`），非 `NATIVE` 时允许 `systemPrompt` 为空。
- **版本化与发布门禁（ADR-0096）**：Agent 配置每次创建/更新/回滚自动生成不可变版本快照 `agent_profile_versions`（`AgentVersionSnapshots` 序列化 name/icon/avatarStyleJson/description/category/runtimeKind/systemPrompt/promptTemplateId/promptVersionNo/promptVariablesJson/modelProfileId/skillKeysJson/pluginKeysJson/knowledgeBaseKeysJson/isDefault/enabled；快照与最新版本相同则跳过；老数据首次操作自动补录 v1）；`agent_profiles.published_version_no / canary_version_no / canary_percent` 记录发布与灰度指针。`AgentProfileService` 提供版本列表/快照详情/字段级 diff、`publish`（可选 `gateDatasetId` 评测门禁：需 `EvalApi` 可用、评测集绑定当前 Agent、最近一次运行 `COMPLETED` 且全部通过，否则 400）、`setCanary`（0~100%，按 `session.id % 100 < percent` 稳定分桶，运行时 `ChatService.resolveAgentProfile` 用灰度快照覆盖内存配置）与 `rollback`（复制旧快照为新版本并恢复配置）；管理端 Agent 市场卡片「版本」按钮打开「版本与发布」抽屉。详见 [ADR-0096](../adr/ADR-0096-agent-versioning-and-release-gate.md)。
- **运行底座配置（`agent_runtimes`）**：`runtimeKey`、名称/图标/分类/简介、`protocol=ACP`、`command_json`（容器内启动命令）、`sandboxMode`（默认 `DOCKER`；`LOCAL` 仅供内部/测试）、`sandboxImage`（默认 `plugento-agent-runtime:latest`，镜像定义见 `docker/agent-runtime/`）、`permissionMode(READ_ONLY/WORKSPACE_WRITE/FULL_AUTO)`、`env`（非密钥）、`secretEnv`（AES-256-GCM 加密，只返回 `secretKeys`）、`enabled`。模块开启后首次访问自动为工作区补齐三个内置底座（默认启用、Docker 沙箱、默认镜像、`FULL_AUTO`）：`claude-code`（容器内命令 `plugento-claude-acp.sh`，镜像内 OpenClaude + `@zed-industries/claude-code-acp`，通过 `CLAUDE_CODE_EXECUTABLE=/usr/local/bin/openclaude` 接入 OpenAI 兼容接口）、`codex`（`plugento-codex-acp.sh`，写 `~/.codex/config.toml` 走 Responses API）、`pi`（`plugento-pi-acp.sh`，写 `~/.pi/agent/models.json` 与 `settings.json`）。三者都读取 `OPENAI_BASE_URL` / `OPENAI_MODEL`（env）与 `OPENAI_API_KEY`（secretEnv），由管理员在「运行底座」页填写。
- **会话与运行**：会话只绑定 `agentProfileId`；创建会话时若 Agent 的 `runtimeKind` 非 `NATIVE`，内核通过 `AgentExecutionPort.supports/isAvailable` 检查对应底座是否启用，未启用返回 400。`runs`/`sessions` 的 `agent_kind` 记录运行底座 kind（`NATIVE` 或 `claude-code` 等）。运行时 `ChatService` 注入 `List<AgentExecutionPort>`，按 `runtimeKind` 通用查找端口（`NATIVE` 走内置 Harness，其他交给外部模块）；每个 Run 在独立会话工作区复制上传附件，经 ACP stdio 与底座通信：首次运行 `session/new`，之后按 `external_agent_sessions` 映射（会话 + 运行底座 key）在底座声明 `agentCapabilities.loadSession` 时调用 `session/load` 恢复既有 ACP 会话（重放的历史 `session/update` 不映射到工作台），且只发送本轮用户消息；底座拒绝恢复（`ACP error`）或会话文件缺失时回退 `session/new`，由内核从会话事件流（`session_events`）按上下文预算重建降级 prompt（`AgentExecutionRequest.fallbackPrompt`），记录 `NOTICE(reset)`；恢复成功记录 `NOTICE(resume)`；新建/恢复得到的 ACP sessionId 都写回映射。`session/update` 文本映射为 `message.delta`/最终消息，`agent_thought_chunk` 映射为 `thought.delta`，`plan` 映射为 `plan.updated`，`tool_call`/`tool_call_update` 映射为 `tool.started`/`tool.finished`（含截断输出），并全部持久化为会话事件（`THOUGHT`/`PLAN`/`TOOL_CALL`/`TOOL_RESULT`）；`session/request_permission` 按权限档自动答复（`READ_ONLY` 仅读类，`WORKSPACE_WRITE` 允许读/改/删/移动，`FULL_AUTO` 全允许）。外部底座 Run 不使用工作台技能与工具确认卡，权限边界由权限档 + Docker 沙箱兜底。同一会话串行：已有未终态 Run 时新消息入队为 `QUEUED`，当前 Run 终态（含失败/取消）后自动拉起下一条；清空/压缩上下文与回退会调用 `AgentExecutionPort.resetSession` 丢弃 ACP 绑定，删除会话调用 `deleteSession` 清理映射与工作区/状态目录。见 [ADR-0028](../adr/ADR-0028-external-agent-acp-session-resume.md) 与 [ADR-0030](../adr/ADR-0030-session-journal-and-context-lifecycle.md)。
- **Docker 云端沙箱**：目前外部底座统一通过服务端 Docker 执行（`docker run --rm -i`、挂载工作区到 `/workspace`、挂载每会话持久状态目录 `ws-<id>/agent-state/s-<sessionId>` 到容器 `/root` 以保留 `~/.claude`/`~/.codex`/`~/.pi` 会话文件（宿主目录 0700）、`--cap-drop ALL`、`no-new-privileges`、CPU/内存/PID 限制、仅通过 `-e KEY` 注入底座 env、网络由 `PLUGENTO_EXTERNAL_DOCKER_NETWORK` 控制默认 `bridge`）；取消/超时杀进程树并 `docker rm -f` 容器（超时先发 ACP `session/cancel` 给 1.5s 落盘宽限再销毁，终态事件在容器销毁后上报）；超时默认 1800 秒（`PLUGENTO_EXTERNAL_RUN_TIMEOUT_SECONDS` 可覆盖）。`LOCAL` 模式仅保留给内部测试（清空宿主环境 + 独立工作区 + 杀进程树），管理端不提供该选项。运行沙箱通过 `SandboxBackend` 契约分发（`LOCAL`/`DOCKER` 为内置实现，后续远程后端可按同一契约扩展；`/status.sandboxModes` 由已注册后端动态生成，默认路径仍保持 Docker 轻量实现）。
- **工作台**：`/api/v1/agents` 返回 `AgentCatalogItem`（`runtimeKind=NATIVE` 时 `kind=NATIVE`，否则 `kind=EXTERNAL` 且带 `runtimeKind`）；外部底座的 Agent 在选择器和卡片显示「外部」标签，顶栏展示 `外部 Agent · 底座：<runtimeKind>`，隐藏技能选择并提示由 Docker 云端沙箱独立执行；消息、工具卡片、SSE、Run 记录与追踪沿用统一外壳。
- **管理端**：「能力接入」分组下按开关显示「运行底座」页：运行底座分页（名称/Key、协议与沙箱、权限档、命令/镜像、状态、编辑/删除），可编辑 Docker 镜像、容器内启动命令、env/secretEnv、权限档与启停；审计动作 `external.install/create/update/delete`。

### 6.1 代码执行工具（可选模块 `plugento-code-sandbox`，默认关闭，[ADR-0036](../adr/ADR-0036-sandbox-backend-and-code-execution.md)）

`features.code-sandbox` 打开时，`plugento-code-sandbox` 的 `ModuleToolProvider` 向 `ToolRegistry` 注册 `python_run{code,timeoutSeconds?}`（`BUILTIN`、非只读、`requiresPluginGrant=false`，无需 Agent pluginKeys 授权；默认策略下每次调用走确认卡，经 `ToolGateway` 写 Trace 与工具事件；不注入平台密钥与用户 token）。运行时由 `CodeSandboxRuntime`/`DockerCodeSandboxRuntime` 按 `(workspaceId, runId)` 懒启动一个本地 Docker Python 容器（`docker run --rm -i`、`--network none`、无宿主挂载、`--cap-drop ALL`、`no-new-privileges`、1 CPU/512m/128 pids、tmpfs `/tmp` 与 `/workspace` 各 64m、默认镜像 `python:3.12-slim`），容器内 Python 执行循环保留同 Run 内变量与导入；Run 结束、超时（默认 10s、最大 60s）或达到 30 分钟寿命后销毁容器，超时/异常后下次调用重建干净环境；stdout/stderr 各自截断默认 20000 字符（上限 200000）。`features.code-sandbox` 默认值来自 `PLUGENTO_CODE_SANDBOX_ENABLED=false`，管理端「系统设置」可覆盖；工具仅对 NATIVE Agent 生效，无新增数据表/接口；OpenSandbox Code Interpreter 等远程运行时作为后续可选后端。

### 6.2 Agent 治理中心（ADR-0105）

引擎自 0.0.2-rc.2 起提供**只聚合、不造第二套权限系统**的 Agent 治理中心：每 Agent 一份治理元数据 + 只读派生的治理检查项 + 复用工作流审批的变更评审，数据与既有限权/预算/评测/异常/审计全部同源。

- **治理档案**（`agent_governance_profiles`，每 Agent 一行，可懒创建）：`ownerUserId`（负责人，展示名取自 `users.display_name`）、`riskLevel`（`LOW`/`MEDIUM`/`HIGH`，默认 `MEDIUM`）、`autonomyLevel`（`READ_ONLY_AUTO` / `WRITE_CONFIRM` / `DUAL_CONFIRM`，默认 `WRITE_CONFIRM`）、`reviewCycleDays`（默认 90，1~3650）、`lastReviewedAt` / `lastReviewedBy` / `reviewNote`。无治理档案的 Agent 读取仍按默认值展示，且工具网关继续沿用工作区 `POLICY` 槽位；首次保存档案或记录评审时写入。删除 Agent 时一并清理治理档案与评审单。
- **自主等级 → ToolGateway 策略**（有治理档案时按 Agent 覆盖；`COMMUNITY` 信任等级始终高危）：
  - `READ_ONLY_AUTO`（只读自动）：可信只读自动；其余（写操作 / 高危 / 不受信只读）单人确认。
  - `WRITE_CONFIRM`（写操作确认）：可信只读自动；普通写操作单人确认；`destructive` / `COMMUNITY` 高危工具**双人确认**。
  - `DUAL_CONFIRM`（高风险双人确认）：可信只读与可信普通写自动；`destructive` / `COMMUNITY` 高危工具**双人确认**。
  - 双人确认由 `ConfirmationGate` 分两段等待：第一段通过后发布第二次 `confirmation.required`（`stage=2`、`requiredApprovals=2`、`firstApproverUserId`），第一位审批人重复确认会被忽略，需另一位不同用户（工作区 ADMIN 可作为非会话成员的第二审批人）确认后才执行工具；同一 Run 的拒绝/超时/取消沿用原路径。
- **治理检查项**（实时派生，不落库）：`OWNER_MISSING` 未指定负责人、`QUOTA_MISSING` 未配置 Agent Token 配额（共享/用户默认窗口均未设）、`COST_BUDGET_MISSING` 无启用的 Agent 级成本预算、`BROAD_PERMISSION` 宽权限（`pluginKeys=null` 允许全部插件；知识库启用且 `knowledgeBaseKeys=null` 同样提示）、`EVAL_UNBOUND` 评测模块启用但未绑定评测集、`STALE_REVIEW` 从未评审或超过评审周期。每项带 `fixAction`，管理端一键跳到治理档案、Agent 额度弹窗 / 编辑向导（`/agents?agentId=&focus=quota|edit`）、成本页新建 Agent 预算（`/cost?scope=AGENT&targetId=`）、评测页新建评测集预选 Agent（`/eval?agentId=`）。
- **变更评审复用工作流审批**：`POST /api/v1/admin/governance/agents/{agentId}/change-requests` 选择包含 `approval` 步骤且启用的工作流（需工作流模块启用）并提交负责人 / 风险等级 / 自主等级 / 评审周期变更；服务端启动一次工作流运行并由既有工作流审批入口（工作流页 / 我的待审批 / IM 审批指令）处理；审批通过（运行 `COMPLETED`）后管理员在治理中心点击「应用」才写入治理档案，驳回则取消等待中的运行并标记 `REJECTED`。
- **共享治理元数据**：`AgentGovernanceApi.card(workspaceId, agentId)` / `cards(...)` 返回 `GovernanceCardView`（负责人、风险/自主等级、评审、工具/技能/知识库边界、发布版本），供后续 R2-1 Agent Card 与 R2-6 Agent 身份复用，不重复建表。
- **管理端**：「治理中心」页位于「运行治理」分组（`/admin/governance`），聚合展示统计概览、Agent 治理清单（负责人、风险/自主等级、发布/最新/灰度版本、关联边界、最近评审、近 7 天异常、检查项标签）与治理档案抽屉（编辑档案、记录评审、修复检查项、提交/应用/驳回变更评审单）。详见 [ADR-0105](../adr/ADR-0105-agent-governance-center.md)。

## 7. 约束与后续方向

- 不删除仍被会话/运行引用的 Agent 时，运行期回退默认 Agent，不阻断历史读取。
- 模板为代码内置常量；后续“市场”扩展（远程仓库、安装来源签名、技能依赖工具校验）需另立 ADR。
- 外部运行底座暂不写回工作区生成的产物文件到工作台 Artifacts 列表；多轮记忆通过 `external_agent_sessions` 映射 + `session/load` 恢复底座自身会话实现（见 [ADR-0028](../adr/ADR-0028-external-agent-acp-session-resume.md)），底座不支持或会话缺失时回退为事件流重建的降级 prompt；清空/压缩/回退/删除会话会清理 ACP 绑定，删除会话同时清理工作区与状态目录。
- 技能只影响提示词，不授予工具权限；工具权限仍由插件信任等级 + PolicyProvider 决定（`skills[].tools` 在 `tools.progressive` 开启时仅作为常驻下发提示，不改变 `pluginKeys` 与白名单）。
- 渐进披露发现工具（`tool_search`/`tool_describe`/`skill_read`）仅返回工具描述与技能文本，不执行任何业务操作；所有业务工具调用仍经 `ToolGateway` 完整校验链。

## 8. Agent 评测中心（可选模块 `plugento-eval`，ADR-0049 / ADR-0095 / ADR-0106）

- **评测集与用例**：`eval_datasets` 绑定被测 Agent；用例支持 `CONTAINS / EXACT / REGEX / NOT_CONTAINS / LLM_JUDGE` 匹配，并可配置期望工具集合 `expectedTools`、脚本化多轮用户消息 `followUps`（最多 10 轮）与模拟环境 `mockResponses`（mock 工具响应与 HTTP 响应；`http` 自动暴露模拟工具 `http_request`）。
- **执行与轨迹指标**：`EvalService` 对每条用例创建临时会话逐轮发起真实 Run（单轮 120 秒超时自动取消，多轮共用同一会话，结束后删除临时会话）；子 Run 完成后从 `session_events` 的 `TOOL_CALL/TOOL_RESULT` 计算步骤数、冗余调用、无效工具错误率、首次成功步数与工具选择准确率（期望集合 vs 实际集合 Jaccard），配置了期望工具的用例要求工具集合完全一致才通过；结果按 P95/TTFT/成本与轨迹指标汇总。
- **模拟环境**：内核 `ToolMockApi` / `ToolMockRegistry` 按会话保存 mock 配置；`ChatService` 把 mock 工具描述追加到该会话原生 Run 的可见工具列表（同名真实工具优先），`ToolGatewayImpl` 在解析真实工具前按会话拦截返回，不影响其他会话与生产流量。
- **在线抽样评测与 A/B 实验**：工作区配置 `eval_online_configs`（开关/采样比例/评分标准）驱动定时与手动扫描已完成 Run，输入输出经 `GuardrailApi.redactPii` 脱敏后由默认模型 LLM Judge 判定，低分写入 `ONLINE_SAMPLE` 坏例标注；`eval_experiments` 对同一评测集运行 A/B 变体（可覆盖提示词/模型，通过临时克隆 Agent 并在结束后删除），输出 `winsA/winsB/ties`、胜率与成本差 `costA - costB`。
- **发布门禁**：`AgentProfileService.publish` 除评测集最近一次全部通过外，可选校验 `minToolAccuracy / maxInvalidToolRate / maxAvgSteps` 轨迹阈值（ADR-0106 扩展 ADR-0096）；管理端评测中心页展示轨迹列、在线抽样面板、A/B 实验面板与模拟配置表单，发布弹窗支持轨迹阈值输入。详见 [ADR-0106](../adr/ADR-0106-eval-center-v3-trajectory-simulation-online-sampling-and-ab.md)。

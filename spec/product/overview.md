# 00 · 产品总览

> 状态：Active · 版本：`0.0.2-rc.1`（开发中：10 个主题全部落地——运行异常巡检、工具治理补齐、统一后台任务中心、安全护栏与 DLP、成本与配额治理、性能可观测与 SLO 门禁、评测中心 2.0、Agent 版本化与发布门禁、执行链路加速、容量与多实例收口） · 更新：2026-12-31

## 1. 定位

**Plugento** 是面向传统企业的**插件化 Agent 工作台底座**：把企业已有系统（Excel、OA、ERP、财务、IM 等）做成可插拔扩展，业务人员在同一个工作台里用自然语言完成跨系统任务；IT/实施人员通过管理端安装插件、配置密钥与槽位、组合 Agent 与技能。

- 核心架构：**微内核 + 14 个全可替换能力槽位 + 多语言 SDK**
- 核心体验：流式对话、工具调用过程可见、写操作人工确认、文件产出可下载
- 当前阶段：`0.0.2-rc.1` 开发中（10 个主题（运行异常巡检、工具治理补齐、统一后台任务中心、安全护栏与 DLP、成本与配额治理、性能可观测与 SLO 门禁、评测中心 2.0、Agent 版本化与发布门禁、执行链路加速、容量与多实例收口已落地）：运行异常巡检、工具治理补齐、安全护栏与 DLP、成本与配额治理、统一后台任务中心与投递可靠性、性能可观测与 SLO 门禁、评测中心 2.0、Agent 版本化与发布门禁、执行链路加速、容量与多实例收口）；最新已发布 Release 为 `0.0.1-rc.5`（rc.5 在工作流 2.0、开放平台、群聊与审批闭环、权限治理、多数据库 PostgreSQL 等方向扩展）

## 2. 目标用户与角色

| 角色 | 诉求 | 使用入口 |
| --- | --- | --- |
| 业务人员（MEMBER） | 选 Agent/技能、上传文件、一句话完成对账/整理/查询，确认写操作，下载产物 | 工作台 `/` |
| 管理员（ADMIN） | 管理扩展、槽位、模型、Agent/技能市场、成员、运行记录、用量与操作日志 | 管理端 `/admin/` |
| 插件开发者 | 按 SDK 写 MCP 工具插件或自定义槽位实现，配置进插件进程 | `plugins/`、`sdk/`、`docs/plugin-development.md` |
| 运维/实施 | 部署后端+MySQL+Redis，配置环境变量、模型代理与 OTLP 接入 | 环境变量与部署文档 |

权限边界：`AuthFilter` 对 `/api/v1/extensions`、`/api/v1/slots`、`/api/v1/llm-profiles`、`/api/v1/agent-profiles`、`/api/v1/members`、`/api/v1/admin/**` 要求 ADMIN；工作台接口仅要求登录且按用户/工作区隔离数据（rc.3 起会话支持按角色共享给同工作区成员，见 §3.2 与 [ADR-0034](../adr/ADR-0034-team-collaboration-sessions.md)）。

## 3. rc.1 已实现范围

1. **认证与工作区**：本地账号（BCrypt）、服务端不透明会话 + HttpOnly Cookie（滑动空闲超时/绝对有效期、登出即时吊销、CSRF 同源校验）、成员 ADMIN/MEMBER 管理。
2. **14 个槽位全契约 + 默认实现**，并提供 POLICY（严格确认）与 EXECUTOR（平台线程池）可切换替代实现；槽位绑定落 `capability_bindings`。
3. **插件与扩展生命周期**：manifest 校验、config schema、zip 安装（20MB 上限）、`.versions` 归档、版本历史与回滚、启停与卸载（多工作区安全策略）、从 MCP 网关一键生成接入包、secret 加密（AES-256-GCM）且不回显、配置以 `PLUGENTO_CONFIG_<key>` 注入插件进程、stderr 环形日志（200 行）与健康查询。
4. **多 Agent 与市场**：5 个内置 Agent 模板、5 个技能模板、三步向导创建/编辑 Agent、Agent 技能组合与可用插件范围（`plugin_keys`）、每 Agent 多窗口 Token 配额（单位 M，5 小时/周/月；支持全站共享、每用户默认与单用户覆盖/提额，超额拒绝新 Run，ADR-0033）、会话绑定 Agent、Agent 图标上传（PNG/JPG/WebP/GIF，1MB，公开缓存读取）、技能 CRUD；rc.4 增加提示词模板库（版本化、变量与片段引用，ADR-0060）。
5. **POC 与工具链**：Excel 对账插件（读表/比对/写差异表）、text-tools 示例插件、MCP stdio 与 Streamable HTTP 客户端、ToolGateway/PolicyProvider/ConfirmationGate、ArtifactCollector、文件上传与下载。
6. **管理端**：分组导航（智能体/能力接入/运行治理/组织管理），含 Agent/技能市场、提示词库、模型配置、槽位绑定、插件管理、路由网关、MCP 网关、运行底座、运行记录、定时任务、用量统计、操作日志与成员管理；统一分页 `PagedTable`、操作日志中心与详情抽屉、运行详情（Trace 瀑布/事件/审计 Tabs）。
7. **审计**：登录/登录失败/logout + 所有 `@AuditAction` 写操作；脱敏请求参数与 before/after 差异；关键事件 `workspace_id=0` 全局可见；rc.5 支持按时间/操作者/资源的审计日志合规导出（CSV/JSON，脱敏不变，ADR-0071）。
8. **Agent 运行追踪**：`trace_runs/trace_spans/trace_events` + 独立 Trace 连接池；热路径 `TraceRecorder` → 有界队列/Redis Streams → `TraceWorker` 批量写；分级采样（默认 0.2）；OTLP HTTP JSON/Protobuf + gRPC 4317；7/30/90 天清理；管理端追踪详情与审计互链。
9. **SDK**：Java 扩展 SDK、Python/TS/Java 插件 SDK、渠道 SDK、UI SDK + `@plugento/plugin-ui`、ACP Harness 适配说明。
10. **CI 与压测**：GitHub Actions 后端测试（MySQL 8 service）、两个 Go 网关测试、前端构建、TS SDK 测试、Python/Java SDK 检查；k6 对账链路 smoke 脚本与 SLO v0 草稿（`scripts/loadtest/`）。
11. **Agent 可选运行底座（可选模块，默认关闭）**：新建/编辑 Agent 时可选择运行底座——自建（NATIVE，Plugento 内置 Harness）或外部底座（内置 Claude Code / Codex / Pi，基于 `plugento-external-agent` 模块的 ACP + Docker 云端沙箱）；外部底座自动补齐为可选底座，不占用 14 个槽位；工作台统一显示外部标签与工具卡片，管理端「运行底座」页维护镜像/命令/凭据/权限档。
12. **MCP 网关（独立 Go 服务，可选）**：统一登记远程 HTTP / 网关托管 stdio MCP Server；凭据加密、工作区凭据覆盖、OAuth Client Credentials / Token Exchange / OBO、限流熔断、健康探测、实时流转 SSE、调用日志、产物回调与 Redis 多实例共享状态；管理端经后端代理无感嵌入，并提供 Mock MCP Server 联调。
13. **模型路由网关（独立 Go 服务，可选）**：OpenAI 兼容 `/v1` 数据面，Provider/Key 池、模型路由与回退冷却、客户端虚拟 Key、请求日志、上下文窗口计量与实时流转图；管理页嵌入管理端「路由网关」。
14. **定时任务**：管理端按 Cron（UTC，6 段）创建定时触发器，到期以创建者身份向绑定会话发起 Run；多副本原子 claim、异步终态回写、会话缺失自动停用；迁移 `V20261221150000__scheduled_tasks.sql`。
15. **审计保留清理与 Trace 周期接管**：`PLUGENTO_AUDIT_LOG_RETENTION_DAYS` 可配置清理过期 `audit_logs`（默认关闭）；Redis Streams pending 消息按 `PLUGENTO_TRACE_PENDING_RECLAIM_INTERVAL_MS` 周期 `XAUTOCLAIM` 接管并重放。

### 3.1 rc.2 已实现范围（企业接入与触发 · 知识与上下文 · 平台可配 · 会话与前端体验）

1. **企业身份联合**：通用 OIDC（Authorization Code + PKCE S256 + 一次性 state，若返回 id_token 则按 JWKS 校验 RS256/iss/aud/exp）与企业微信网页授权；`sso_providers`/`external_identities`/`sso_login_states`；首次登录按配置自动开通仅 `MEMBER`，本地 `admin` 始终兜底；管理端「企业接入」页。
2. **企业微信双向渠道（可选模块）**：回调验签 + AES-256-CBC 解密 + CorpId 校验 + MsgId 去重；消息触发 Run、会话映射，支持「新会话 / 取消 / 同意 / 拒绝」；互动卡片 `template_card(button_interaction)` 确认（发起人校验、状态 CAS 幂等、超时自动拒绝与过期扫描）；访问 token 缓存重试；`features.wecom-channel` 运行时开关。
3. **Webhook 事件触发器**：token 仅创建时一次展示（库内只存 SHA-256 哈希与前缀）；公开入口按触发器限流（平台设置 + 单触发器覆盖，单实例内存窗口）且请求体上限 1MB；审计隔离并记录真实状态码；失败回写 lastError。定时任务、Webhook、企微统一经 `TriggerDispatchApi` 派发 Run。rc.5 新增出站 Webhook：订阅 Run 终态事件（run.completed / run.failed / run.cancelled），HMAC-SHA256 签名投递与失败重试（ADR-0070）。
4. **知识库与引用**：可选模块 `plugento-knowledge` 提供知识库/文档/分块/引用/Embedding 配置；支持 md/txt/csv/json/html/pdf/docx/xlsx 解析与边界限制、结构化分块、全文 ngram + 向量余弦 RRF 融合、异步上传索引（PENDING/PARSING/EMBEDDING/READY_LEXICAL/READY/FAILED）、分块预览、批量重建、Embedding 测试连接；Run 自动注入「参考知识（非指令）」并落引用快照，工作台展示引用标签与「引用来源」抽屉。
5. **上下文预算**：`ContextBudget` 按 `llm_profiles.context_window` 的 80% 统一裁剪历史（知识/记忆注入各有上限），`DefaultHarnessEngine` 每步模型调用前重新裁剪含工具结果的完整消息；Trace 记录 `context.budget`。
6. **会话摘要与长期记忆**：消息超阈值异步摘要写入 `session_summaries`，工作台展示会话纪要并可手动刷新；`agent_memories` 支持共享/个人记忆、管理端与工作台维护、软删除；内置 `memory_save`（需确认卡，写个人记忆）与 `knowledge_search`（只读检索并落引用）工具。
7. **平台运行设置**：管理端「系统设置」白名单配置功能开关（知识库与记忆、企微渠道、代码执行）与知识库/记忆/Webhook/企微运行参数，值存 `workspace_settings`，管理端覆盖优先于环境变量/代码默认，修改即时生效并审计 `settings.update`；Agent 级 `knowledgeBaseKeys` 绑定与 Webhook 单触发器限流覆盖。
8. **外部 Agent ACP 会话恢复（ADR-0028）**：`external_agent_sessions` 持久化会话映射；每会话沙箱状态目录挂载 `/root` 保留底座会话文件；`session/load` 恢复（忽略重放 update、只发本轮新消息），失败自动回退 `session/new`；运行超时默认 1800s。
9. **会话事件流、排队与上下文生命周期（ADR-0030）**：`session_events` 作为时间线与恢复真源；同会话单写者 `QUEUED` 排队与自动拉起、应用启动恢复；`reset / compact / rewind / fork / search`；工作台按事件恢复思考/计划/工具/通知/边界并支持回退、分叉、排队取消。
10. **前端模块化架构（ADR-0027）**：React Router 路由化与 admin/web feature 垂直切片；`@plugento/app-kit`（AuthProvider、CapabilitiesProvider、AppProviders）与 `@plugento/core` 统一 ApiClient；`@plugento/ui` 受控导出与样式分层；ESLint/Prettier/Vitest + Testing Library、bundle 体积预算与 CI 工程化门槛。
11. **Agent 输出 Markdown 渲染与消息操作（ADR-0029）**：`@plugento/ui/markdown` 的 `MarkdownContent` 支持流式增量解析/半截语法补全/淡入尾光标、CJK 强调、代码高亮与复制、表格滚动、KaTeX 公式与 Mermaid（懒加载 + 围栏闭合门控 + 失败回退）、链接/图片/HTML 安全默认值、行内引用 `[n]`、查看原文；工作台消息悬停操作含复制、从此分叉、最后一条助手消息「重新生成」（复用最后一条用户提问与附件/技能重跑）以及「有帮助 / 没帮助」反馈（`run_feedback` 落库并随会话回显）。
12. **文档与发布形态**：按「企业接入与触发 / 知识与上下文 / 会话与前端体验」主线同步 `spec/`、ADR-0023～0030 与双 VitePress 文档站（ADR-0022）。

### 3.2 rc.3 实现范围（含原「明确不纳入」项，已全部纳入实现）

1. **团队协作会话（主线，[ADR-0034](../adr/ADR-0034-team-collaboration-sessions.md)）**：会话从「一人私有」扩展为「同工作区成员按角色共享」——Viewer / Participant / Editor / Owner 四档角色量表；`session_members` 分享（仅限同工作区已登录成员，`ADMIN` 不自动可见、非成员 404 不泄露）；委托身份地基 `runs.initiator_user_id`（个人记忆、工具上下文、确认/取消与多窗口用户 Token 配额均按 Run 发起人计算）；深链 `/chat/:sessionId` 与分享弹窗；Chat mode（`CHAT_MESSAGE` 人类消息不建 Run，显式 `@Agent` 唤起 Agent，未读聊天以 `<chat>` 摘要附给下一次输入）；会话级 SSE 与在线在场；Phase A 共享地基与 Phase B 多人对话、会话级 SSE/在场已落地，Phase C 按时间裁剪。
2. **工具与文档渐进披露（并行主线，[ADR-0035](../adr/ADR-0035-progressive-tool-and-doc-disclosure.md)）**：可选平台设置 `tools.progressive`（默认关闭）开启后 NATIVE Run 初始只下发常驻工具（模块内置工具 + 点名技能声明工具 + `tool_search`/`tool_describe` 发现工具），其余工具以命名空间目录列出、按需 describe 展开 schema 并 pin 到本 Run；`skills.progressive`（默认关闭）开启后未点名绑定技能只注入大纲，通过只读 `skill_read` 按章节读取；Trace `context.budget` 记录工具 schema token 占比。
3. **代码执行可选模块与沙箱后端可插拔（B1/A1，[ADR-0036](../adr/ADR-0036-sandbox-backend-and-code-execution.md)）**：可选模块 `plugento-code-sandbox`（运行时开关 `features.code-sandbox` 默认关闭）为 NATIVE Agent 提供 `python_run` 工具（默认每次调用走确认卡），在按 Run 隔离的本地 Docker Python 容器中执行（无网络、无宿主挂载、降权，超时/输出截断，Run 结束回收）；外部 Agent 沙箱抽为 `SandboxBackend` 契约（内置 LOCAL/DOCKER 行为不变），OpenSandbox 远程后端 / Code Interpreter 作为后续可选实现。
4. **协作增强与 ACL（[ADR-0037](../adr/ADR-0037-session-collaboration-enhancements.md)）**：站内通知中心（`@成员` 提及、会话共享；铃铛轮询/全部已读）；聊天消息编辑与撤回（发送人/Editor+，会话内实时更新）；免登录公开分享链接（Owner 创建/撤销、token 哈希存储、只读 `/share/:token` 页面）；跨工作区成员协作（成员目录 `scope=all`）；通用 ACL 引擎（`acl_entries`，首期接入 Agent 使用权限；rc.5 扩展组织单元主体与统一查询/判定，ADR-0069）。
5. **多实例集群（[ADR-0038](../adr/ADR-0038-cluster-session-broadcast-and-lock.md)）**：可选 `PLUGENTO_CLUSTER_REDIS_URL` 启用 Redis Pub/Sub 会话事件广播与分布式会话锁，默认单实例零依赖。
6. **交互式沙箱 HTML 产物（[ADR-0039](../adr/ADR-0039-interactive-sandbox-html-widget.md)）**：内置工具 `html_widget` 生成版本化 HTML 小组件，严格 CSP + `sandbox` iframe 渲染，`widget:message` 回传文本到输入框。
7. **知识库 Phase 3（[ADR-0040](../adr/ADR-0040-knowledge-phase3.md)）**：查询改写/Rerank（默认关闭）、外部 VectorIndex、外部 OCR、Markdown 表格感知分块、http-json 文档源同步、召回质量评测（Top1/Recall/MRR）。
8. **前端扩展点 2.0（[ADR-0041](../adr/ADR-0041-frontend-extension-points-2.md)）**：`@plugento/plugin-ui` 受控插槽注册表（`message.action`/`composer.toolbar`/`session.sidebar`/`run.detail.tab`/`settings.section`/`file.previewer`），内置聊天消息复制走同一接口。
9. **MCP 网关 OpenAPI 源（[ADR-0042](../adr/ADR-0042-mcp-gateway-openapi-source.md)）**：第三类 Server 源 `openapi`，OpenAPI JSON 解析为 operation 列表，管理员白名单暴露、SSRF 默认拦截内网。

### 3.3 rc.4 实现范围（已发布）

1. **意图与澄清 v2（[ADR-0044](../adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，取代 ADR-0043 的前置分类设计）**：可选模块 `plugento-intent`（运行时开关 `features.intent` 默认关闭；无数据表、无新 REST/SSE 接口、不占槽位）。
   - **主模型内联澄清（v2-A）**：`intent.clarify=true` 时 NATIVE Run 获得内置只读工具 `ask_user_question`（`questions[1..intent.maxClarifyQuestions]`，每条 `{header?, question, options?[{label, description?}], multiSelect?}`）与 ≤100 tokens 澄清指引——由主模型自己决定是否提问；工具调用走现有工具事件/Trace，Run 正常结束，用户回答作为下一条 user 消息创建新 Run（软澄清，不改 Run 状态机与确认链路、不新增 SSE 事件）；同一 Run 第二次调用被拒绝。
   - **渠道与 Web 渲染（v2-B）**：Web 为 `ask_user_question` 工具调用渲染澄清问题卡片（选项按钮、多选、自由文本；单选点选项直接发送选项文字，多选/多题点「发送回答」；已答、只读角色与公开分享页为只读卡片；参数非法或工具失败回退普通工具卡片），回答走现有发消息接口创建新 Run；企业微信渠道把问题渲染为文本 + 编号（选项扁平编号 1..N），用户回复编号（单个或逗号/顿号分隔多选）映射为选项文字发起下一轮。
   - **轻量快路提示与影子信号（v2-C）**：`intent.fastPath=true` 时在澄清指引后附加零成本规则提示（消息过短、含指代、含糊动作且无数字/时间/文件等锚点），命中写 Trace `context.augmented` 属性 `fastPath/fastPathSource/fastPathRules`；`intent.embeddingRoute=true` 时规则未命中再用工作区默认 Embedding 服务比对歧义/明确原型语句，更像歧义请求时附加提示（未配置或失败静默跳过）；两项默认关闭，只作为澄清指引的补充输入。`intent.shadow=true` 时才保留 v1 的默认模型影子信号（只写 Trace `context.augmented` 供评测，不注入 prompt）；默认关闭时零额外模型调用。`intent.minConfidence` 废弃。
   - **离线评测（R4-6）**：`scripts/intent-eval/eval.mjs` 支持 `--mode tool`（默认，按 `ask_user_question` 调用与平台同规则校验统计应问提问率、误问率、平均提问数、额外调用恒 0、参数解析/校验失败率与规则判定的澄清覆盖）与 `--mode signal`（影子信号关键词命中、置信度校准与建议阈值扫描）；120 条 JSONL 场景集沿用。
2. **会话所有者转移与成员自离**：Owner 可在分享弹窗把成员设为所有者（原所有者降为编辑者并写 `NOTICE(owner-transferred)`）；共享成员可退出会话（`DELETE /api/v1/sessions/{id}/members/me`）；前端分享弹窗「设为所有者」与共享会话行「退出会话」。
3. **会话分支协作（[ADR-0054](../adr/ADR-0054-session-branch-collaboration.md) / [ADR-0055](../adr/ADR-0055-session-branch-complete-mechanism.md)）**：`sessions` 增加 `parent_session_id/base_event_id/branch_status/merged_at/branch_token_limit_m`，`workflow_runs` 增加 `source_session_id`；原 `fork` 升级为「创建分支」（标题 ` · 分支`、继承父会话成员并由父会话成员变更传播、父 Owner 自动为分支 EDITOR）；分支是独立会话、独立事件/上下文/Run 队列/产物，不改主线；`POST /api/v1/sessions/{id}/merge` 支持产物自动合并与冲突策略（`RENAME` 默认/`SKIP`/`REPLACE`）、可选 `cherryPickEventIds` 复制分支用户/助手消息到主线，主线追加 `NOTICE(kind=branch-merged)` 摘要并标记分支 `MERGED`；分支可设独立 Token 配额（`PATCH /sessions/{id}/branch`，用量仅统计该分支 Run，超限返回 429）；工作流 `sourceSessionId` 关联主线时每个 Agent 步骤自动建分支；前端侧栏以分支树挂载跨用户可见分支并显示「分支/已采纳」与限额，分支顶栏提供「返回主线 / 采纳到主线」，管理端工作流运行弹窗可填来源主线会话 ID。
4. **提示词模板库（[ADR-0060](../adr/ADR-0060-prompt-template-library.md)）**：管理端新增「提示词库」菜单（智能体分组）：`prompt_templates` + `prompt_template_versions` 两张表，草稿/线上双轨版本（创建即 v1 线上，编辑生成草稿版本，发布切换线上版本，恢复生成新草稿）、变量声明（<code v-pre>{{name}}</code>，内置 `date/datetime/agent_name/user_name/input/previous/payload`）、片段引用 <code v-pre>{{> key}}</code>（线上版本递归、最多 5 层、禁止循环）、试渲染预览与未解析提示、五类引用追踪与引用中删除保护、5 个内置模板一键导入；`agent_profiles` / `scheduled_tasks` / `webhook_triggers` 增加 `prompt_template_id` / `prompt_version_no` / `prompt_variables_json` 绑定列，工作流步骤支持内联 <code v-pre>{{> key}}</code> 片段；运行时统一经 `PromptTemplateApi` 渲染（ADR-0060）。
5. **知识库 v2（[ADR-0061](../adr/ADR-0061-knowledge-v2.md)）**：检索流水线（宽召回：关键词 + 按 Embedding Profile 过滤的向量加权 RRF → `EvidenceJudge` 证据判断 / 外部 Rerank（失败回退）→ 深度模式多跳扩展 → 父段/邻块注入）、索引队列（异步单 worker、事务内替换分块、上传去重、pptx / 图片 OCR / 音频 ASR、多 Embedding Profile 与非破坏性重建提示）、运营闭环（检索调试、评测集与运行、知识缺口、检索日志 30 天保留）、定时文档源同步与运行记录、KB 级 ACL、访问令牌（只存哈希与前缀）与无状态 MCP 端点 `/api/v1/mcp`（`knowledge_search`/`knowledge_fetch`）；工作台引用抽屉展示知识库名/来源/已过期标记，非 NATIVE 底座同样注入知识/记忆上下文块。
6. **知识库跟随 Agent 绑定（[ADR-0062](../adr/ADR-0062-knowledge-bound-to-agent.md)）**：绑定规则保持 `knowledgeBaseKeys`（`null`=全部已启用 / `[]`=不使用 / 列表=指定）；`/api/v1/agents` 目录透出 `knowledgeBaseKeys`，会话头部展示当前 Agent 绑定的知识库；工作台移除独立「问知识库」页面与入口（问答接口保留）。
7. **知识库企业数据源连接器（[ADR-0048](../adr/ADR-0048-knowledge-enterprise-connectors.md)）**：`knowledge_sources` 新增 `secrets_enc` 加密凭据，新增 `confluence`（空间页面）与 `feishu-docx`（云文档 raw_content）连接器，并新增 `web` 连接器，与既有 `http-json` 并列，视图只回显凭据字段名。
8. **OpenSandbox 可选沙箱后端（ADR-0036 A2/B2，默认仍为 DOCKER / 本地 Docker Python）**：外部 Agent 新增 `OpenSandboxBackend`（`sandbox_mode=OPENSANDBOX`，仅配置 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL` 后可用）：每会话复用远程沙箱（metadata 标注、TTL 续期、删除会话销毁），镜像内置 ACP WebSocket 桥（`docker/agent-runtime/plugento-acp-ws-bridge.mjs`）经 `use_server_proxy` 端口代理收发 ACP 行，附件经 execd 文件 API 上传到 `/workspace`；代码执行新增 `OpenSandboxCodeSandboxRuntime`（`PLUGENTO_CODE_SANDBOX_RUNTIME=opensandbox`）：按 `(workspace, run)` 复用沙箱与 Python Jupyter 上下文（`/code/context` + `/code` SSE），超时/结束/30 分钟后销毁。管理端「运行底座」沙箱模式选项由 `/status.sandboxModes` 动态生成。
9. **多 Agent 工作流编排（[ADR-0045](../adr/ADR-0045-multi-agent-workflow-orchestration.md) / [ADR-0051](../adr/ADR-0051-workflow-conditional-branches.md)）**：可选模块 `plugento-workflow`（运行时开关 `features.workflow` 默认关闭；3 张表）：固定步骤串行（`agent` 步骤调用指定 Agent、`approval` 人工审批节点、`condition` 条件分支节点；提示词模板 <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code>，条件步骤支持 <code v-pre>{{input}}/{{previous}}</code> + contains/notContains/equals/startsWith/endsWith 向后跳转 `trueStep/falseStep`），每个 Agent 步骤为触发者创建独立会话并发起普通 Run（复用确认卡、配额、审计与 Trace），管理端「工作流编排」页支持定义/运行/审批/取消与步骤详情；子 Agent 委派、DAG 并行留后续。
10. **钉钉 / 飞书机器人渠道（[ADR-0046](../adr/ADR-0046-enterprise-im-channels.md)）**：可选模块 `plugento-channel-im`（`features.im-channel` 默认关闭）：单聊机器人回调验签/解密/去重、消息触发 Run、文本确认（回复同意/拒绝，超时按拒绝处理）与澄清编号问答；密钥加密保存、只写不回显；群聊与主动推送留后续。
11. **组织治理与 SCIM（[ADR-0047](../adr/ADR-0047-org-governance-scim-and-policy-templates.md)）**：可选模块 `plugento-org`（`features.org` 默认关闭）：组织单元树、SCIM 2.0 入站 `/api/v1/scim/v2/Users` 与 `/Groups`（Bearer SCIM 令牌只存哈希）、组织级策略模板（白名单平台设置一键应用）；多租户与出站同步留后续。
12. **Agent 评测中心（[ADR-0049](../adr/ADR-0049-agent-evaluation-center.md)）**：可选模块 `plugento-eval`（`features.eval` 默认关闭；4 张表）：评测集绑定 Agent、用例（CONTAINS/EXACT/REGEX）、逐用例真实发起 Run 并统计通过率/平均耗时，自动清理临时会话。
13. **插件草稿生成（[ADR-0050](../adr/ADR-0050-plugin-draft-generation.md)）**：受控模板生成 Python MCP 工具插件草稿（`/api/v1/extensions/drafts/preview|install`），经现有 zip 校验/版本/安装/审计链路，不热改宿主。
14. **运行监控与可观测（[ADR-0058](../adr/ADR-0058-observability-module-and-realtime-dashboard.md)）**：运行追踪 / OTLP / 实时指标拆为可选模块 `plugento-observability`（`features.observability` 默认开启；3 张 `trace_*` 表），内核只保留 `TraceRecorder` 端口与 `NoopTraceRecorder`；管理端新增「监控大盘」实时大屏（KPI、运行/Token/调用趋势、工具 Top、最近运行与追踪管线，3 秒轮询）。
15. **工作台与管理端体验（ADR-0052 / ADR-0053 / ADR-0056 / ADR-0057 / ADR-0059）**：工作台默认白蓝企业风并保留暖白布局改版，支持白蓝/暖白预设与自定义强调色主题定制；Agent 动效头像（Bloub WebGL 2 懒加载，全页共享单个 WebGL 2 上下文；工作台顶栏/空态/侧栏与管理端市场卡片/外部底座/向导预览等所有展示位统一动效，无 WebGL 2 / 减少动态偏好时回退静态 `AgentIcon`）；命令面板与拖拽排序组件；Fluent 2 工作台与 Carbon 管理端表格模式；管理端 JsonView 可读 JSON 展示。
16. **模型路由网关客户端取消语义**：请求日志区分 `COMPLETED / FAILED / CANCELLED`——客户端首字节前取消（HTTP 499）或流中取消记 `CANCELLED` 且不计入失败统计，流式结束标记（`[DONE]`/`response.completed`）后客户端断开记 `COMPLETED`；`/admin/api/stream` 新增 `request.cancelled`。
17. **明确不纳入当前候选范围**：同意/意愿门增强（R4-3）、主动意愿信号与触发（R4-4）、行业意愿参考插件（R4-5）、硬澄清门与新 Run 状态、意愿标签分类、外部 ACP 底座适配、意图槽位/可替换识别器槽位、管理端意图评测页（Phase C 视评测结果再评估）；子 Agent 委派与 DAG 并行、钉钉/飞书群聊与主动推送、多租户与出站目录同步留后续。

### 3.4 0.0.2-rc.1 开发中范围（10 个主题）

1. **运行异常巡检（已落地，ADR-0089）**：规则版异常标记 `run_anomalies` + `RunInspectApi` 只读端口 + `FALSE_SUCCESS` / `MISSING_ENTITY_ARG` / `COST_DRIFT` 三条确定性规则；定时（默认 5 分钟）与手动扫描（`GET/POST /api/v1/admin/observability/anomalies[/scan]`）；运行记录异常徽标 /「仅看异常」/「扫描异常」、运行详情「异常」Tab、异常卡片「生成评测用例」与监控大盘按 Agent 分组 `byAgent`；不引 LLM、不改 Trace 采样、不新开模块。
2. **工具治理补齐（已落地，ADR-0090）**：T1 可修正报错（未知工具/未授权不泄露未授权名、参数必须为 JSON 对象与顶层 `required` 轻量校验、兜底异常附 inputSchema 提示、网关超时「结果未知」文案）；T2 `tool_search` 按空白/标点拆词并归一化 `_`/`-`、插件清单 `mcp.toolAliases` 与 `ToolDescriptor.aliases` 别名检索与排序；T3 返回值瘦身约定（`docs/plugin-development.md` 与 `plugins/_gateway-template`）；T4 常驻工具集维持现状只观察 `context.budget`。T5 用户令牌透传 / T6 长任务异步兜底按触发条件后续另立 ADR。
3. **安全护栏与 DLP（已落地，ADR-0092）**：工作区级 `guardrail_policies`（KEYWORD/REGEX × BLOCK/REDACT × INPUT/OUTPUT/TOOL/ALL）与 `/api/v1/admin/guardrails/policies` CRUD；`guardrails.enabled / piiRedaction / untrustedBoundary` 三个平台设置（默认关闭）；输入（ChatService 拒绝/脱敏后入队）、模型输出（ModelGatewayImpl 流式脱敏/中止）、工具输出（ToolGatewayImpl 脱敏/拦截 + 不可信边界包裹）三关口确定性检查；`guardrail.hit` 命中审计仅记策略名与阶段不落原文；管理端「安全护栏」策略页。
4. **成本与配额治理（已落地，ADR-0093）**：`model_prices` 模型单价表（精确/末尾通配符，每百万 tokens、含缓存输入单价与币种）与 CRUD；`usage_records` 扩展 `cached_tokens/cost_amount/currency` 并在 `ModelGatewayImpl` 按单价逐次计价（`OpenAiCompatibleModelProvider` 解析 cached token）；`cost_budgets` 工作区/Agent/用户日/月预算，`ChatService.startRun/regenerateLast` 启动前 429 硬停 + `ModelGatewayImpl` 每次调用前工作区兜底；`/api/v1/admin/cost/report|budgets/status` 成本归因报表与管理端「成本与配额」页；用量统计页展示缓存 Token 与费用。API Key 维度归因/预算留后续。
5. **统一后台任务中心与投递可靠性（已落地，ADR-0091）**：`background_jobs` 通用台账（幂等键 `(workspace_id, idempotency_key)`、`BackgroundJobHandler` SPI、到期认领、指数退避、死信与手动重试）+ `BackgroundJobApi` 聚合定时任务、出站 Webhook、推送投递、评测运行、工作流运行最近 200 条执行历史；管理端「任务中心」页（汇总卡/来源与状态筛选/自动刷新/重试与重跑）与 `/api/v1/admin/jobs` 接口（重试写 `job.retry` 审计）。
6. **性能可观测与 SLO 门禁（已落地，ADR-0094）**：`usage_records` 新增 `ttft_ms` 并在 `ModelGatewayImpl` 首内容 chunk 计时；`PerformanceService` 从 `runs/usage_records` 窗口样本（上限 2000）计算 Run/模型/Agent 的 p50/p95/p99、成功率、TTFT、Prompt/Completion/Cached 均值，并从 `trace_spans` 聚合 LLM/工具耗时分解；`plugento.observability.slo.*` 4 项阈值与 `GET /api/v1/admin/observability/performance` 返回 `sloBreached`；管理端「性能与 SLO」页（汇总卡/SLO 判定/按模型/按 Agent/5s 自动刷新）；`scripts/loadtest/check-slo.mjs` 读取 k6 summary 作为发版门禁。按 REST 接口服务端分位数与检索阶段单独分解留后续。
7. **评测中心 2.0（已落地，ADR-0095）**：匹配模式新增 `NOT_CONTAINS` 与 `LLM_JUDGE`（`expected` 作为评分标准，经 `ModelGateway` 调默认模型裁判，回复以 PASS/FAIL 开头判定通过）；`eval_runs` 新增 `p95_latency_ms/avg_ttft_ms/total_cost` 性能基准并按子 Run 的 usage 聚合；评测集 JSON 导出/批量导入（1~500 条、整批事务校验、审计 `eval.dataset.import`）；`eval_annotations` 坏例标注队列（标签/备注/认领/解决/忽略，来源 RUN/EVAL_RESULT）及 `/api/v1/admin/eval/annotations` 系列接口；管理端评测中心页新增基准列、导出导入与标注面板。在线抽样评测与「坏例一键转评测用例」留后续。
8. **Agent 版本化与发布门禁（已落地，ADR-0096）**：新建/更新/回滚自动生成不可变版本快照 `agent_profile_versions`（JSON 覆盖提示词、模型、技能/插件/知识库组合等可发布配置），老数据首次操作自动补录 v1；`GET /api/v1/agent-profiles/{id}/versions[/{versionNo}|/diff|/release]` 版本列表/快照/字段级 diff；`POST /{id}/publish` 发布指定/最新版本，可选 `gateDatasetId` 评测门禁（评测集须绑定当前 Agent 且最近一次运行 COMPLETED 且全部通过，否则 400）；`POST /{id}/canary` 0~100% 按会话 ID 稳定分桶用灰度版本快照覆盖运行时配置；`POST /{id}/versions/{versionNo}/rollback` 复制旧快照为新版本并恢复配置（写 `AuditChanges`），审计 `agent.publish/agent.canary.update/agent.rollback`；管理端 Agent 市场卡片「版本」按钮打开「版本与发布」抽屉（状态栏/版本历史/对比/快照 JSON/发布门禁选择/灰度比例/回滚）。
9. **执行链路加速（已落地，ADR-0097）**：Harness 同轮连续的只读且非 COMMUNITY、无需人工确认的工具用虚拟线程并行执行（写操作/需确认调用仍串行且作为分组边界，事件与结果按模型原顺序回填，`ToolGateway.canRunInParallel` 默认 false）；模型路由网关进程内 TTL+LRU 响应缓存（租户=客户端 Key ID 隔离、仅缓存确定性非流式纯文本补全、`X-Plugento-Cache: HIT/MISS`、`PLUGENTO_GATEWAY_RESPONSE_CACHE_*` 三个配置，semantic 模式做空白规范化键），`/admin/api/overview` 返回 `responseCache` 统计；`RetrievalPipeline` 接入 `RetrievalCache`（默认 30s TTL、500 条 LRU，按工作区/查询/知识库/用户/标签/模式隔离，文档分块替换/删除与 Embedding 变更按工作区失效，debug/测试/评测直通）；性能面板新增 `cacheHitRatePercent` 前缀缓存命中率（Run 汇总卡与按模型表展示）。
10. **容量与多实例收口（已落地，ADR-0098）**：平台设置新增「容量与背压」分组（`capacity.backpressureEnabled` 默认关、`capacity.maxActiveRunsPerWorkspace` 1~500 默认 20、`capacity.maxQueuedRunsPerWorkspace` 0~1000 默认 100）；`CapacityService` 按工作区实时聚合 runs 状态，`ChatService.startRun/regenerateLast` 超活跃上限拒绝新 Run（429「工作区并发运行数已达上限（N）…」）、超排队上限拒绝同会话入队（429「工作区排队任务已达上限（N）…」），进程内记录拒绝计数；`GET /api/v1/admin/capacity/status` 与「运行治理 · 容量与背压」页展示活跃/排队/饱和/分布式锁与拒绝计数；`ClusterLock.tryLock(name, ttlMs)` 为定时任务与后台任务调度轮询加 Redis 命名锁（数据库原子 claim 继续兜底，单实例/Redis 异常自动放行）；新增 `scripts/loadtest/k6-capacity.js`（ramp/soak）+ `analyze-capacity.mjs`（多档 summary 汇总、按 SLO 阈值识别拐点与建议容量上界、Markdown/JSON 输出、`--strict` 退出码）及自测；隔离环境真多人压测与拐点数字待运维执行后按模板补入。

## 4. 明确不在 rc.1–rc.4 范围 / 后续候选

- 真实外部 ACP agent（如 goose）生产联调（已有 fake ACP agent 测试与适配说明）
- 跨用户/远程 Agent & 插件市场下载、计费、组织多租户隔离（组织单元/SCIM 入站与策略模板已落地，跨租户隔离仍后置）
- ClickHouse 追踪存储替换（TraceStore 接口已预留；当前只用 MySQL）
- 更多企业渠道与群聊/主动推送（企业微信、钉钉/飞书单聊已落地；钉钉/飞书群聊与主动推送留后续；OpenSandbox 已作为可选沙箱后端落地）
- 正式压测基线、SLO 拍板与前端 Playwright E2E（k6 smoke 脚本已入库；Agent 评测中心已落地）
- 管理端可视化配置采样率（当前用环境变量）
- 扩展配置注入后动态重启已有插件进程（保存配置后懒重连已实现，运行中的长连接需下次调用生效）

## 5. 核心原则

1. **微内核稳定，能力全可插拔**：内核只依赖 `kernel-api`；内置实现与第三方走同一 `SlotRegistry` 路径。
2. **进程与权限边界清晰**：工具调用统一经 ToolGateway（策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送）。
3. **审计与追踪分离**：`audit_logs` 低频强一致不采样；运行追踪高频异步可采样可降级，通过 `run_id/session_id` 关联。
4. **企业级白蓝简约 UI**：所有业务页面只从 `@plugento/ui` 导入组件；玻璃拟态主题已否决，回归纯白/浅灰蓝简约风格。
5. **公开仓库零敏感信息**：凭据、密钥、真实服务器地址只存在服务器本机或被忽略本地文件；仓库只记录环境变量名与占位符。

## 6. 版本策略

- 当前版本：`0.0.2-rc.1`（开发中）；最新已发布 Release：`0.0.1-rc.5`；按 `0.0.2-rc.N` 迭代。
- 文档/代码/部署保持同一提交口径；不自行发版，提交推送由用户决定发布。

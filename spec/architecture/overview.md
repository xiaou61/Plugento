# 01 · 总体架构

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31

## 1. 架构图

### 1.1 总体架构图

![Plugento 整体架构](diagrams/plugento-architecture.svg)

### 1.2 业务架构图

![Plugento 业务架构](diagrams/plugento-business-architecture.svg)

> 运行追踪专题架构与业务流程图见 [operations/audit-and-tracing.md](../operations/audit-and-tracing.md) 与 `diagrams/agent-run-tracing-*.svg`；会话协作、渐进披露与 rc.4 分支协作/所有者转移流程见 [diagrams/session-collaboration-flow.svg](diagrams/session-collaboration-flow.svg)；独立 Go 服务见 `diagrams/model-routing-gateway.svg` 与 `diagrams/mcp-gateway-*.svg`。

## 2. 后端 Maven 模块（22 个：21 个能力/基础模块 + plugento-app 装配）

坐标 `groupId=io.github.xiaou61`，基础包 `io.github.xiaou61.plugento.<module>`，Java 25 + Spring Boot 4.1.1。

| 模块 | 职责 | 依赖的内部模块 | 数据表归属 |
| --- | --- | --- | --- |
| `plugento-common` | `Utils` 统一工具类（时间与日期边界解析、文本/CSV 转义、数字、SHA-256/HMAC、JSON、错误消息、Token 估算，ADR-0073）+ `AuditChanges`（有状态审计差异采集） | 无 | 无 |
| `plugento-kernel-api` | 槽位契约、DTO、错误、分页、`TraceRecorder`、扩展 manifest 类型、执行/模块端口（`AgentExecutionPort`/`AgentExecutionRequest`/`ModuleCatalog`/`PlatformModule`）与 `SecretCipher`；不依赖 Spring/MyBatis | `plugento-common` | 无 |
| `plugento-kernel` | `SlotRegistry`、`ExtensionManager`、Run 编排与状态机、ToolGateway/Policy、ModelGateway、ContextBuilder、RunEventHub、ArtifactCollector、SecretBox、持久化；rc.4 仅保留 `TraceRecorder` 端口调用与 `NoopTraceRecorder` 兜底（Trace 实现迁至 `plugento-observability`，ADR-0058）；rc.3 增 `SessionAccess`（会话角色判定）、`SessionEventHub`（会话级 SSE/在场/事件更新广播）、`ClusterEventBus`/`ClusterLock`（可选 Redis 多实例，ADR-0038）、`NotificationService`、`AclService`、`WidgetService`/`HtmlWidgetToolProvider`（ADR-0039）、`McpAppService`/`McpAppContextAugmenter`/`A2uiWidgetToolProvider`（MCP Apps 资源审查/上下文注入/A2UI 产物，ADR-0101）、`ToolGateway.disclosedTools` 与渐进披露内置工具提供者（`tool_search`/`tool_describe`/`skill_read`）、rc.5 出站 Webhook（`OutboundWebhookService`/`OutboundWebhookDispatcher`，ADR-0070）、主动推送（`PushDeliveryService` + 渠道 `pushText`，ADR-0081） | `common`、`kernel-api` | 31 张：30 业务/扩展/会话/运行（含 rc.3 `session_members`/`notifications`/`session_share_links`/`acl_entries`/`html_widgets`、rc.5 `outbound_webhooks`/`outbound_webhook_deliveries`、0.0.2-rc.2 `mcp_ui_resources`/`mcp_ui_contexts`）+ `audit_logs`（3 张 `trace_*` 归 `plugento-observability`） |
| `plugento-account` | 用户、工作区、成员角色、服务端不透明会话 + HttpOnly Cookie 认证、`LocalIdentityProvider`；rc.3 增成员目录查询（`searchDirectory` 本工作区，`searchAllDirectory` 跨工作区 `scope=all`，供 `/api/v1/member-directory` 与分享选人，只回 `id/displayName`） | `common`、`kernel-api` | 9 张：`users/workspaces/memberships/auth_sessions/refresh_tokens(旧)/workspace_settings/sso_providers/external_identities/sso_login_states` |
| `plugento-builtin-harness` | 默认 `HarnessEngine`（薄循环）、`AcpHarnessEngine` | `common`、`kernel-api` | 无 |
| `plugento-builtin-mcp` | `StdioMcpHost`（官方 MCP Java SDK）、`McpToolProvider`、工具懒启动/缓存/重连、stderr 日志环形缓冲 | `common`、`kernel-api` | 无 |
| `plugento-builtin-llm` | `OpenAiCompatibleModelProvider`（流式 + tool_calls 归一化） | `common`、`kernel-api` | 无 |
| `plugento-builtin-files` | `LocalFileStorage` | `common`、`kernel-api` | 无 |
| `plugento-web` | REST/SSE 控制器（含可观测管理端薄壳 `ObservabilityController`、应用包导出/导入与签名 `AppPackageService`/`AppPackageSigningService`，ADR-0082/ADR-0085、开放平台 OAuth2 应用/API Key/网页嵌入 `OAuthClientService`/`AppApiKeyService`/`EmbedAppService`/`EmbedChatService`，ADR-0085）、`AuthFilter`（Cookie/PAT/OAuth/API Key 统一鉴权与 scope 授权）、`AuditLogInterceptor`、CORS、`WebChannelAdapter` | `common`、`kernel-api`、`kernel`、`account` | 5 张（rc.5 开放平台：`oauth_clients`/`oauth_access_tokens`/`app_api_keys`/`embed_apps`/`embed_conversations`） |
| `plugento-extension-sdk-java` | Java 扩展 SDK：`ExtensionManifestBuilder`、`ConfigField`、`SlotRegistration`、`PlugentoExtension`、testkit | `common`、`kernel-api` | 无 |
| `plugento-external-agent` | 可选外部 Agent 运行底座模块（部署级开关 `plugento.external-agents.enabled`，默认关闭）：运行底座 CRUD/自动补齐内置底座、ACP v1 客户端、可插拔沙箱后端（`SandboxBackend`/`SandboxSession`/`SandboxProcess`，内置 Docker 云端沙箱与测试用 LOCAL 沙箱）、`AgentExecutionPort`（supports/isAvailable/start）与 `ExternalAgentAdminApi` 实现、`PlatformModule` 注册 | `common`、`kernel-api` | 2 张：`agent_runtimes`、`external_agent_sessions` |
| `plugento-channel-wecom` | 企业微信双向消息渠道模块（Bean 常驻，运行时开关 `features.wecom-channel` 默认关闭）：回调验签/AES 解密/去重、消息触发 Run、互动卡片与文本确认、超时扫描、`WeComChannelApi` 与 `PlatformModule` 注册 | `common`、`kernel-api` | 4 张：`wecom_channels`/`channel_conversations`/`channel_inbound_messages`/`channel_confirmations` |
| `plugento-channel-im`（rc.4，ADR-0046） | 钉钉/飞书机器人双向渠道模块（Bean 常驻，`features.im-channel` 默认关闭）：回调验签/解密与去重、消息触发 Run、文本确认与澄清编号问答、飞书开放平台回复与钉钉会话 Webhook 回复、超时扫描、`ImChannelApi` 与 `PlatformModule` 注册 | `common`、`kernel-api` | 4 张：`im_channels`/`im_conversations`/`im_inbound_messages`/`im_confirmations` |
| `plugento-knowledge` | 知识库与长期记忆模块（Bean 常驻，运行时开关 `features.knowledge` 默认关闭）：文档解析分块（md/txt/csv/json/html/pdf/docx/xlsx/pptx、图片 OCR、音频 ASR）、`RetrievalPipeline`（宽召回 + 加权 RRF + `EvidenceJudge` 证据判断 + 深度模式多跳扩展 + 父段注入）、`EmbeddingSupport` 多 Profile、`KnowledgeIndexWorker`/`KnowledgeSyncWorker`（异步索引与定时同步）、连接器 SPI（http-json/confluence/feishu-docx/web）、检索日志/知识缺口/评测集、`KnowledgeAskApi`（工作台问知识库）与 MCP 端点（访问令牌）、KB 级 ACL（复用 `AclApi`）、`KnowledgeApi`/`MemoryApi` 与 `PlatformModule` 注册 | `common`、`kernel-api` | 13 张：`knowledge_bases`/`knowledge_documents`/`knowledge_chunks`/`run_knowledge_citations`/`embedding_profiles`/`session_summaries`/`agent_memories`/`knowledge_sources`/`knowledge_source_runs`/`knowledge_retrieval_logs`/`knowledge_eval_sets`/`knowledge_eval_runs`/`knowledge_api_tokens` |
| `plugento-code-sandbox` | 代码执行可选模块（Bean 常驻，运行时开关 `features.code-sandbox` 默认关闭，[ADR-0036](../adr/ADR-0036-sandbox-backend-and-code-execution.md)）：`ModuleToolProvider` 提供 `python_run`，按 Run 隔离的本地 Docker Python 容器执行（无网络、无宿主挂载、降权、超时/输出截断、Run 结束回收）；可选 `OpenSandboxCodeSandboxRuntime`（`plugento.code-sandbox.runtime=opensandbox`）按 Run 复用 OpenSandbox Code Interpreter 沙箱与 Python Jupyter 上下文 | `common`、`kernel-api` | 无 |
| `plugento-intent` | 意图与澄清可选模块（Bean 常驻，运行时开关 `features.intent` 默认关闭，[ADR-0044](../adr/ADR-0044-intent-clarification-v2-inline-clarify.md)）：`intent.clarify` 开启时向 NATIVE Run 提供内置只读工具 `ask_user_question` 与 ≤100 tokens 澄清指引（主模型内联决定是否澄清）；`intent.fastPath`/`intent.embeddingRoute` 提供规则 / Embedding 快路提示（复用 `KnowledgeApi.embedText`）；`intent.shadow` 开启时保留 v1 `ContextAugmenter`（name=`intent`）的 LLM 影子信号仅写 Trace；无数据表、无新增 REST/SSE 接口 | `common`、`kernel-api` | 无 |
| `plugento-workflow` | 多 Agent 工作流编排可选模块（Bean 常驻，运行时开关 `features.workflow` 默认关闭（0.0.2-rc.2 起步骤类型新增 `a2a`：调用已登记远程 A2A Agent，ADR-0099），[ADR-0045](../adr/ADR-0045-multi-agent-workflow-orchestration.md) / [ADR-0051](../adr/ADR-0051-workflow-conditional-branches.md) / [ADR-0084](../adr/ADR-0084-workflow-parallel-subflow-and-canvas.md)）：步骤串行推进，类型 `agent`（调用指定 Agent）/ `approval` 人工审批 / `condition` 条件分支（字符串比较 + 向后跳转 `trueStep`/`falseStep` 并标记被跳过步骤）/ `parallel` 并行步骤（1~8 个子步骤虚拟线程并发执行，`onError=fail/continue`，`[子步骤名] 输出` 屏障聚合）/ `subflow` 子流程步骤（调用同工作区另一工作流，`parent_run_id` 归属，超时/取消同步取消子运行，最大嵌套深 3 层、防自引用/环）；提示词支持 <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code>；每个 agent 步骤/并行子步骤为触发者创建独立会话并发起普通 Run（复用确认、配额、审计与 Trace）；rc.5 审批节点增强（ADR-0074）：指定审批人、或签/会签、审批意见、转交、超时自动拒绝、成员待审批 `/api/v1/workflow-approvals/**`；rc.5 工作流 2.0（ADR-0075/0077/0083）：Agent 步骤级超时 `timeoutSeconds`（1~7200，默认 1800）与失败重试 `maxRetries`（0~5）、定义版本历史/回滚/dry-run、内置工作流模板 `GET /api/v1/workflow-templates`（无表）；无独立槽位 | `common`、`kernel-api`、`account` | 4 张：`workflow_definitions`/`workflow_runs`/`workflow_run_steps`/`workflow_definition_versions`（rc.5 `approval_json`、版本历史/回滚与试运行，ADR-0077；`parent_run_id`、`sub_steps_json`/`sub_workflow_id`/`input_template`，ADR-0084） |
| `plugento-org`（rc.4，ADR-0047） | 组织治理可选模块（Bean 常驻，`features.org` 默认关闭）：组织单元树、SCIM 2.0 入站 Users/Groups 同步（令牌只存哈希）、组织级策略模板应用到平台设置、`OrgApi` 与 `PlatformModule` 注册 | `common`、`kernel-api`、`account` | 4 张：`org_units`/`org_unit_members`/`org_scim_tokens`/`org_policy_templates` |
| `plugento-eval`（rc.4，ADR-0049 / ADR-0095 / ADR-0106） | Agent 评测中心可选模块（Bean 常驻，`features.eval` 默认关闭）：评测集/用例（CONTAINS/EXACT/REGEX/NOT_CONTAINS/LLM_JUDGE）、异步逐用例发起真实 Run 并统计通过率/耗时/TTFT/成本、自动清理临时会话、轨迹指标、脚本化多轮与 mock 工具/HTTP、在线抽样评测调度、A/B 实验、`EvalApi` 与 `PlatformModule` 注册 | `common`、`kernel-api` | 8 张：`eval_datasets`/`eval_cases`/`eval_runs`/`eval_results`/`eval_annotations`/`eval_online_configs`/`eval_online_samples`/`eval_experiments` |
| `plugento-a2a`（0.0.2-rc.2，ADR-0099） | A2A v1.0 双向互操作可选模块（Bean 常驻，运行时开关 `features.a2a` 默认关闭）：出站 Agent Card（含 RS256 JWS 签名与 JWKS）与 HTTP+JSON/SSE 协议服务（SendMessage/SendStreamingMessage/GetTask/ListTasks/CancelTask/SubscribeToTask，Task 映射 Run/工作流运行、Artifact 映射产物）；入站远程 A2A Agent 登记（Agent Card 拉取/验签、凭据 SecretBox、信任等级、SSRF 防护）与 `A2aClientApi` 远程任务客户端（供工作流 `a2a` 步骤轮询）；`A2aApi`/`A2aClientApi` 端口在 `kernel-api` | `common`、`kernel-api` | 2 张：`a2a_remote_agents`/`a2a_tasks`（另 `workflow_run_steps.remote_agent_id` 列由迁移新增） |
| `plugento-eval`（rc.4，ADR-0049） | Agent 评测中心可选模块（Bean 常驻，`features.eval` 默认关闭）：评测集/用例（CONTAINS/EXACT/REGEX）、异步逐用例发起真实 Run 并统计通过率/耗时、自动清理临时会话、`EvalApi` 与 `PlatformModule` 注册 | `common`、`kernel-api` | 4 张：`eval_datasets`/`eval_cases`/`eval_runs`/`eval_results` |
| `plugento-observability`（rc.4，ADR-0058） | 运行监控与可观测可选模块（Bean 常驻，`features.observability` 默认开启）：运行追踪采集/队列/Worker/批量落库/保留清理、OTLP HTTP+gRPC 接入、Run trace 查询、实时指标分钟桶聚合（`RealtimeMetricsAggregator`）与监控大盘接口 `ObservabilityApi`；内核仅保留 `TraceRecorder` 端口与空实现兜底 | `common`、`kernel-api`、`account` | 3 张：`trace_runs`/`trace_spans`/`trace_events` |
| `plugento-app` | Spring Boot 启动、`BuiltinExtensionsConfiguration` 装配、Flyway 迁移（`PLUGENTO_DB_DIALECT=mysql\|postgres` 选择方言目录，ADR-0063 / ADR-0087）、`DatabaseDialectConfiguration`（MyBatis `databaseId`）、`StartupConfigValidator`、`ModularityTest`、种子数据（按方言 `db/devdata/<dialect>`） | 全部模块 | 迁移脚本（MySQL/PostgreSQL 双方言等价 schema） |

### 2.1 依赖规则（`ModularityTest` 构建期强制）

- 允许方向：`app → 全部`；`web → kernel, account, kernel-api`；`account → kernel-api`；`kernel → kernel-api`；`builtin-* / extension-sdk-java / external-agent / channel-wecom / channel-im / knowledge / code-sandbox / intent / workflow / eval / a2a → kernel-api`；`org → account, kernel-api`；所有模块可依赖 `common`。
- 跨模块源码只能 import 对方的 `.api.` 包（`app` 仅装配豁免）。
- 内核不得依赖任何 builtin 模块；依赖图不得有环。
- 每张表单一归属，跨模块取数走端口，不跨模块直接查表。
- `ArchitectureGuardTest` 额外强制的固定检查：`kernel-api` 不依赖 Spring/MyBatis；Controller 不直接 import 持久化层；`/api/v1` 写接口必须带 `@AuditAction`（`AuthController` 手动审计白名单）；前端业务应用不直接依赖 antd 系列（只通过 `@plugento/ui`）。

## 3. 14 个能力槽位

契约全部在 `plugento-kernel-api` 的 `io.github.xiaou61.plugento.kernel.api.*`，由 `SlotRegistry` 维护实现与 active 绑定；`BuiltinExtensionsConfiguration` 启动时注册/offer。

| 槽位（`SlotType`） | 中文名 | 契约 | 默认实现 | 其他可用实现 |
| --- | --- | --- | --- | --- |
| `HARNESS` | Harness 执行引擎 | `HarnessEngine` | `builtin-harness-default`（薄循环） | `harness-acp`（配置 `PLUGENTO_ACP_COMMAND` 后登记） |
| `MCP_HOST` | MCP 宿主 | `McpHost` | `builtin-mcp`（StdioMcpHost） | — |
| `TOOL_PROVIDER` | 工具提供者 | `ToolProvider` | `builtin-tool-provider-registry`（AggregateToolProvider 汇总 ToolRegistry） | — |
| `MODEL_PROVIDER` | 模型供应商 | `ModelProvider` | `builtin-llm-openai`（OpenAI 兼容） | — |
| `CONTEXT` | 上下文编排 | `ContextProvider` | `builtin-context-default`（ContextBuilder） | — |
| `CHANNEL` | 消息渠道 | `ChannelAdapter` | `builtin-channel-web` | — |
| `TRIGGER` | 触发器 | `TriggerProvider` | `builtin-trigger-manual` | — |
| `EXECUTOR` | 执行器 | `RunExecutor` | `builtin-executor-virtual`（虚拟线程） | `builtin-executor-platform`（固定 8 平台线程池） |
| `FILE_STORAGE` | 文件存储 | `FileStorage` | `builtin-files-local` | — |
| `POLICY` | 确认策略 | `PolicyProvider` | `builtin-policy-trust`（trusted 只读自动执行） | `builtin-policy-strict`（所有工具都需确认） |
| `IDENTITY` | 身份认证 | `IdentityProvider` | `builtin-identity-local` | — |
| `EXTENSION_SOURCE` | 扩展来源 | `ExtensionSource` | `builtin-source-local` | — |
| `TELEMETRY` | 遥测导出 | `TelemetryExporter` | `builtin-telemetry-logging` | — |
| `UI` | 插件 UI 宿主 | `UiHost` | `builtin-ui-host` | — |

- `SlotRegistry.register` 登记并设为 active；`offer` 只登记不改 active；`bind` 切换 active 并写 `capability_bindings`。
- 管理端「槽位绑定」按作用域分 2 组展示：Agent 运行能力（HARNESS / CONTEXT / POLICY / TRIGGER）与平台基础设施（其余 10 个槽位）；仅登记多个实现的槽位可点击切换，单实现槽位只读展示（[ADR-0018](../adr/ADR-0018-slot-binding-page-scope-groups.md)）。

### 3.1 可选模块：外部 Agent 运行时（非槽位）

Codex、Claude Code、Pi 等外部 Agent 自带完整执行循环、模型与工具，**不占用 14 个槽位**，由独立可选模块 `plugento-external-agent` 提供：

- **模块注册表与能力清单**：可选模块注册 `PlatformModule` Bean 声明 `ModuleDescriptor`（id、名称、能力 `capabilities`、管理菜单 `adminMenus`、依赖 `requires`、可选功能开关 `featureKey`）；内核 `ModuleRegistry`（实现 `ModuleCatalog` 端口）启动时校验 id 唯一与依赖完整，并通过 `GET /api/v1/capabilities` 按当前工作区的功能开关（`workspace_settings` 的 `features.*`）过滤后返回能力集合与模块列表（见 [ADR-0023](../adr/ADR-0023-platform-runtime-settings.md)）。前端只按能力清单渲染菜单/入口。
- **运行时功能开关**：知识库与记忆（`features.knowledge`）、企业微信渠道（`features.wecom-channel`）的模块 Bean/Mapper 常驻，由 `PlatformSettingsApi` 在运行时读取开关：关闭时能力清单移除该模块、对应 Controller 返回 404、ContextAugmenter 跳过注入、企业微信回调/通知停止处理，但已有数据保留；打开无需重启。代码执行（`features.code-sandbox`）同样 Bean 常驻：关闭时能力清单移除 `code-sandbox` 且 `python_run` 对模型不可见/不可调用，无数据表。意图与澄清（`features.intent`）同样 Bean 常驻：关闭时能力清单移除 `intent`，`ask_user_question` 不可见/不可调用，`IntentSignalAugmenter` 直接返回空（不调模型、不写 Trace、行为不变），无数据表；`intent.fastPath` 开启时在澄清指引后附加规则快路提示（`intent.embeddingRoute` 再按工作区默认 Embedding 比对歧义/明确原型语句，未配置或失败静默跳过，均默认关闭）。工作流编排（`features.workflow`）同样 Bean 常驻：关闭时能力清单移除 `workflow`、管理端「工作流编排」菜单隐藏、`/api/v1/admin/workflows**` 与 `/api/v1/admin/workflow-runs**` 返回 404。钉钉/飞书渠道（`features.im-channel`）、组织治理（`features.org`）、Agent 评测中心（`features.eval`）同样 Bean 常驻，关闭时能力清单移除对应能力、菜单隐藏、管理接口与回调返回 404；运行监控与可观测（`features.observability`，默认开启）同样 Bean 常驻：关闭时能力清单移除 `observability`、监控大盘菜单隐藏、`/api/v1/admin/observability/**` 与 `/api/v1/admin/runs/{id}/trace|steps` 返回 404，`TraceRecorderImpl` 停止入队与新指标累计（已有 Trace 数据保留）；插件草稿生成位于装配层，随扩展管理接口始终可用。外部 Agent 底座、模型路由网关、MCP 网关仍以部署级环境变量控制进程/方法装配。
- **平台运行设置**：`plugento-kernel-api` 定义 `PlatformSettingsApi`，内核 `PlatformSettingsService` 以白名单定义（key、类型、范围、默认值、分组、说明）读写 `workspace_settings.value_json`，读取按「管理端覆盖 > 环境变量默认 > 代码默认」直读数据库并通过 `/api/v1/admin/settings` 暴露；写入校验类型/范围/交叉字段并记录审计 `settings.update`；当前驱动知识库/记忆/Webhook/企微参数与运行时开关。
- **运行底座（Agent 的一种属性，不是独立 Agent）**：新建/编辑 Agent 时在「运行底座」选项里选择 `自建（NATIVE）` 或某个外部底座（内置 `claude-code` / `codex` / `pi`，可自定义）；外部底座由可选模块 `plugento-external-agent` 在 Docker 云端沙箱中执行。模块开启时自动为工作区补齐 3 个内置底座（默认启用、`sandbox_mode=DOCKER`、默认镜像 `plugento-agent-runtime:latest`（定义见 `docker/agent-runtime/`，内置 OpenClaude/Codex/Pi 的 ACP 适配器与包装脚本）、`FULL_AUTO`，可在管理端「运行底座」页修改命令/镜像/权限档/env/secretEnv）。
- **开关**：`plugento.external-agents.enabled`（默认 `false`）；关闭时不注册该模块 Bean/Mapper/PlatformModule，`/api/v1/admin/external-agents/**` 返回 404，能力清单不含 `external-agents`，管理端不显示「运行底座」菜单，Agent 的运行底座只能选 `NATIVE`；模块开启时注册 `PlatformModule`（id `external-agents`，能力 `external-agents`，管理菜单 `external`）。
- **泛化执行端口**：`kernel-api` 定义 `AgentExecutionPort`（`supports(kind)`、`isAvailable(workspaceId, kind)`、`start(AgentExecutionRequest, HarnessEventSink)`）与 `AgentCatalogContributor`（预留的目录贡献端口，当前外部模块不贡献独立 Agent）。`AgentProfile.runtime_kind` 决定运行底座：`NATIVE` 走内核默认 Harness 链路，其他值（如 `claude-code` / `codex` / `pi` 或自定义底座 key）由 `ChatService` 通用查找支持该 kind 的 `AgentExecutionPort` 启动；内核不引用任何具体可选模块类型。`AgentController` 返回 `AgentCatalogItem`（`kind=NATIVE/EXTERNAL`、`runtimeKind`），并聚合可选 `AgentCatalogContributor`。外部模块仍提供 `ExternalAgentAdminApi` 给管理端。
- **协议**：首选 ACP v1（JSON-RPC 2.0 over stdio）：`initialize` → `session/new` → `session/prompt`，`session/update` 归一化为 `HarnessEvent`（文本增量、工具调用、完成/失败），`session/request_permission` 按权限档自动答复，`session/cancel` 取消。模板：`claude-code`（`npx -y @zed-industries/claude-code-acp`）、`codex`（`npx -y @agentclientprotocol/codex-acp`）、`pi`（`npx -y pi-acp`）。
- **沙箱**：`SandboxLauncher` 按 `sandbox_mode` 从已注册的 `SandboxBackend` 中选后端（新增后端只需实现 `SandboxBackend`/`SandboxSession`/`SandboxProcess`，`/status.sandboxModes` 动态生成）。内置 `LOCAL`（受信任本机进程：独立会话工作区、清理宿主环境仅保留 PATH/HOME/LANG + 连接器 env、取消时杀进程树）与 `DOCKER`（`docker run --rm -i`：只挂载会话工作区与状态目录、`--cap-drop ALL`、`no-new-privileges`、CPU/内存/PID 限制、仅通过 `-e KEY` 注入连接器 env、可配置网络）；OpenSandbox 远程后端作为后续可选实现。
- **状态与追踪**：`sessions`/`runs` 增加 `agent_kind`、`external_runtime_id`；外部 Run 复用 `runs`/`messages`/SSE/RunEventHub/Trace 与审计，不写 `run_steps`。

### 3.2 模型路由网关（独立 Go 服务 `gateway/`，MVP）

高级模型路由按 [ADR-0014](../adr/ADR-0014-model-config-context-window-and-routing-plugin.md) 作为插件化能力独立交付，不侵入 Java 内核（架构图见 [diagrams/model-routing-gateway.svg](diagrams/model-routing-gateway.svg)）：

- **形态**：`gateway/` 独立 Go 模块（Go 1.26 + `modernc.org/sqlite`，纯 Go 单二进制），提供数据面 `/v1/*` 与控制面 `/admin/api/*`（仅内网）；管理页面放在共享包 `frontend/packages/gateway-admin`，由 Plugento 管理端「路由网关」菜单（能力 `model-gateway`）承载，经 Java `GatewayAdminProxyController` `/api/v1/admin/gateway/**` 代理并复用系统 Cookie 会话与 ADMIN 校验（后端注入内部 Token，SSE 透传）；`apps/gateway` 仅作独立开发/可选入口，生产 nginx 8042 只暴露 `/v1/*` 与 `/healthz`。Plugento 把模型配置或外部底座的 Base URL 指向网关即可接入。
- **数据面**：`GET /v1/models`、`POST /v1/chat/completions`、`POST /v1/responses`；按模型别名查内存路由快照（`atomic.Pointer`，配置变更热更新），按优先级尝试 Provider 路由、按权重轮询 Provider 下多 Key；首字节返回前遇到 `401/403/404/408/429/5xx`/超时/网络错误自动切换 Key 或下一条路由，失败 Key 进入冷却（401/403 10 分钟、429 按 Retry-After 或 30 秒、其他 15 秒），成功即清除；SSE 原样透传并解析 usage（chat 与 responses 字段均兼容，缺省时用上下文/文本估算）。非流式确定性纯文本补全（需携带租户客户端 Key，排除 stream/tools/functions/n>1/temperature≠0/top_p≠1）可命中进程内 TTL+LRU 响应缓存（默认 60s、512 条，键含客户端 Key ID 实现租户隔离，`PLUGENTO_GATEWAY_RESPONSE_CACHE_*` 配置，semantic 模式对消息文本空白归一化），响应头 `X-Plugento-Cache: HIT/MISS`，命中直接回放不调用上游（ADR-0097）。
- **控制面与存储**：SQLite 表 `providers / provider_keys / models / model_routes / client_keys / request_logs`；上游 Key 用加密盒（`PLUGENTO_GATEWAY_SECRET_KEY` 派生 AES-256-GCM）存储，只回显脱敏前缀；客户端虚拟 Key（`sk-plg-...`）只存 SHA-256 哈希、明文仅创建时返回一次；请求日志异步入队写入，记录路由轨迹、TTFT、耗时、速度、prompt/completion/cached tokens 与上下文分块。
- **实时流转图**：网关通过 `/admin/api/stream` SSE 推送 `request.started` / `route.decided` / `upstream.first_token` / `request.completed` / `request.cancelled` / `request.failed`，经 Plugento 后端代理透传到管理端；管理 UI 用 SVG + `animateMotion` 实时绘制客户端 → 网关 → Provider 的流转动画、最近请求解释与上下文窗口分块。请求日志状态 `COMPLETED / FAILED / CANCELLED`：客户端在流式结束标记后断开记完成，中途断开或首字节前取消记 `CANCELLED`，不计入失败。
- **边界**：MVP 不含 Anthropic `/v1/messages`、嵌入接口、向量语义缓存（仅提供空白规范化等价缓存键）、多实例共享状态（响应缓存为进程内，各实例独立）；暂不支持按 Agent 限额/路由规则（后续插件增强）。

### 3.3 MCP 网关（独立 Go 服务 `mcp-gateway/`，P0 / P1 / P2 与 Redis 多实例共享状态已实现）

插件从「自带本地进程的 zip 包」演进为「能力接入包」：MCP Server（远程 Streamable HTTP/SSE 或网关托管 stdio 子进程）经独立 MCP 网关（`mcp-gateway/` Go 单二进制 + SQLite，可选 Redis 共享状态支持多实例）统一登记、鉴权、凭据注入与工具代理；Plugento 以 `McpGatewayClient` 端口（`HttpMcpGatewayClient`）调用网关数据面，`GatewayMcpToolProvider` 把网关工具按 `{pluginId}__{toolName}` 包装为 `ToolProvider`，保留 `StdioMcpHost` 兼容本地插件。管理端在「能力接入」分组与「路由网关」同级提供「MCP 网关」菜单（能力 `mcp-gateway`，经 `/api/v1/admin/mcp-gateway/**` 代理）。

- **P0（2026-12-21 已实现）**：`mcp-gateway/` 服务（`/v1/mcp/tools/list`、`/v1/mcp/tools/call`、`/admin/api/*`；支持远程 Streamable HTTP 与网关托管 stdio 子进程；上游凭据 AES-256-GCM 加密；`mcp_servers`/`mcp_call_logs` 两张 SQLite 表；产物上传回调已实现）；Plugento 侧 `McpGatewayConfiguration`/`McpGatewayAdminProxyController`（能力 `mcp-gateway`）与管理端「MCP 网关」基础管理页；CI 新增 `mcp-gateway` Go job。
- **P1（2026-12-21 已实现）**：清单 `mcp` 字段校验（`transport=gateway`、`serverRef`、`tools` 白名单、`timeoutSeconds`，与 `runtime` 互斥，禁止 `config[].type=secret`）与 `skills[].tools`；`GatewayMcpToolProvider`（工具缓存、白名单过滤、透传 `workspaceId/sessionId/runId/toolCallId`）与 `HttpMcpGatewayClient`；安装/回滚时经网关校验 `serverRef` 与白名单工具；管理端插件卡片「接入方式」标签与「卸载」入口（`ExtensionView.removable`）；卸载接口 `DELETE /api/v1/extensions/{id}`（审计 `extension.uninstall`，其他 workspace 仍安装时 400，否则清理本 workspace 的安装记录/配置/版本归档并注销工具，不删除网关中的 MCP Server）；内部产物回调 `POST /api/v1/internal/mcp-gateway/artifacts` 写入 `gateway-<runId>/` 暂存区，`ArtifactCollector` 登记后清理。
- **P2（2026-12-21 已实现）**：网关 `/admin/api/stream` SSE 实时事件（`call.started` / `call.completed` / `call.failed`，80 条环形缓冲 + 15s 心跳）经 Plugento 代理逐块透传，管理端「MCP 网关」页顶部「实时流转」SVG 展示轨迹；每 Server 限流（429）、连续失败熔断（503 + 半开探测）、后台健康探测；调用日志支持 `runId`/`toolCallId` 过滤；`POST /api/v1/extensions/gateway` 与插件页「从 MCP 网关接入」按网关目录生成插件清单；文档与网关版模板 `plugins/_gateway-template/`；按 workspace 凭据覆盖（`mcp_server_workspace_credentials` + `/admin/api/servers/{ref}/credentials` + 管理端「工作区凭据」弹窗）；OAuth/OBO 上游令牌换取（`mcp_server_oauth` + `/admin/api/servers/{ref}/oauth` + 管理端「OAuth/OBO」弹窗，支持 client_credentials / token_exchange / obo）；调用日志「追踪」跳转 Plugento 运行记录详情。Agent 级工具范围 `plugin_keys_json` 已先行实现。
- **多实例共享状态（2026-12-21 已实现，[ADR-0021](../adr/ADR-0021-mcp-gateway-redis-shared-state.md)）**：配置 `PLUGENTO_MCP_GATEWAY_REDIS_URL` 后，Server 配置/workspace 凭据/OAuth 配置/调用日志存 Redis（`store.RedisStore`），实时事件经 Redis Pub/Sub 广播、管理端变更经 `control` 频道让各实例失效缓存客户端，限流/熔断/活跃调用数/OAuth 令牌缓存共享；留空时仍为单实例本地 SQLite + 进程内状态。

目标规范见 [extensions/mcp-gateway-plugin-spec.md](../extensions/mcp-gateway-plugin-spec.md)（[ADR-0020](../adr/ADR-0020-mcp-gateway-plugin-contract.md)），设计图见 [diagrams/mcp-gateway-architecture.svg](diagrams/mcp-gateway-architecture.svg) 与 [diagrams/mcp-gateway-call-flow.svg](diagrams/mcp-gateway-call-flow.svg)。

### 3.4 上下文增强、统一预算与模块内置工具（rc.2，[ADR-0025](../adr/ADR-0025-knowledge-base-and-memory.md) / [ADR-0026](../adr/ADR-0026-context-budget-and-module-tools.md)）

- **ContextAugmenter SPI**：`kernel-api` 定义 `ContextAugmenter`，`ChatService` 对 NATIVE Run 收集所有增强器（知识库检索、会话纪要与长期记忆），传入 `contextWindow`，结果拼入 system prompt 并写 Trace `context.augmented`；知识/记忆分别受 `min(3000,25%)`、`min(1000,10%)` token 预算限制。
- **ContextBudget**：`ContextBudget.fitHistory` 按 `llm_profiles.context_window`（Agent 绑定优先，否则默认/128000）的 80% 裁剪历史，保留 system 与最新用户消息，结果写 Trace `context.budget` 与 `llm_request_json.contextBudget`；`HarnessRequest.contextWindow` 让 `DefaultHarnessEngine` 每步模型调用前再次裁剪完整消息列表（含工具结果，保留最新 assistant 工具调用对）并限制单个工具结果长度；外部运行底座不套用该窗口。
- **模块内置工具**：`ModuleToolProvider`（`extensionId/trustLevel/available(workspaceId)/requiresPluginGrant`）由 `BuiltinExtensionsConfiguration` 注册进 `ToolRegistry`；`knowledge` 模块提供 `knowledge_search`（只读）与 `memory_save`（写个人记忆，走确认卡与 `memory.create` 审计），随 `features.knowledge` 开关动态可见；`code-sandbox` 模块提供 `python_run`（BUILTIN 非只读、`requiresPluginGrant=false`，默认确认卡，按 Run 隔离的本地 Docker Python 容器），随 `features.code-sandbox` 开关动态可见；均不写内核 if 分支。
- **触发统一**：`TriggerDispatchApi` 统一 Webhook、定时任务、企业微信渠道发起 Run 的入口；公开 Webhook 入口在解析前限制 1MB 请求体。

### 3.5 团队协作会话、渐进披露与 rc.3 扩展项（rc.3，[ADR-0034](../adr/ADR-0034-team-collaboration-sessions.md) / [ADR-0035](../adr/ADR-0035-progressive-tool-and-doc-disclosure.md) / [ADR-0037](../adr/ADR-0037-session-collaboration-enhancements.md) / [ADR-0038](../adr/ADR-0038-cluster-session-broadcast-and-lock.md) / [ADR-0039](../adr/ADR-0039-interactive-sandbox-html-widget.md) / [ADR-0040](../adr/ADR-0040-knowledge-phase3.md)）

- **会话角色与访问收口**：`SessionAccess`（内核 `kernel.application`）按 `(workspaceId, userId, sessionId)` 解析角色——`OWNER` 取 `sessions.user_id`，其余取 `session_members.role`（`EDITOR`/`PARTICIPANT`/`VIEWER` 单调权限）；`ChatService`、`FileService`、`ChatApi.requireSessionAccess/requireRunAccess`（供 `plugento-knowledge` 纪要/引用与 `plugento-web` 文件下载使用）统一经它校验；非成员 404，成员角色不足 403。`ADMIN` 不自动可见任何会话。成员目录走 `plugento-account` 的 `AccountApi.searchDirectory`（只回 `id/displayName`，接口 `GET /api/v1/member-directory`，不走 `/api/v1/members/**`）。
- **委托身份（发起人）**：`runs.initiator_user_id` 记录触发者（历史回填 `sessions.user_id`）；`doExecuteRun` 的 `ContextAugmenter.ContextRequest.userId`、`ToolGatewayImpl` 的 `ToolInvocationContext.userId`、`ensureAgentQuota` 与 `UsageRecordMapper` 用户用量汇总全部改按 `COALESCE(runs.initiator_user_id, sessions.user_id)`。`TriggerDispatchApi`（Webhook/定时/企微）沿用现有 `userId` 参数作为发起人。
- **Chat mode 与 `CHAT_MESSAGE`（rc.3 已落地）**：`POST /api/v1/sessions/{id}/chat-messages` 只写 `session_events(CHAT_MESSAGE)` 并广播会话 SSE，不建 Run、不进 `messages`；Run 启动时读取 `sessions.chat_heard_event_id` 之后的未读聊天（≤100 条）拼为 `<chat>` 上下文块放在本轮用户提问之前，Run 进入执行后原子推进水位；`USER_MESSAGE`/`QUEUED_MESSAGE` 载荷记录 `senderId/senderName`，模型历史拼装时对 `USER` 消息加「姓名：」前缀（`messages` 不加列）。
- **会话级实时与在场（rc.3 已落地）**：`SessionEventHub`（内核内存态，按 `sessionId` 订阅）与 `GET /api/v1/sessions/{id}/events/stream?afterId=`：回放 `id > afterId` 的持久化事件 + 实时 `session.event` + `presence.updated`（`{count, names}`）；在场只由连接存在表示、不落库；Run SSE 放宽为会话成员（Viewer+）。移除成员时内核取消其未终态 Run 并 `SessionEventHub.evictUser` 断开其连接。`SessionEventHub`、`RunEventHub`、会话锁默认均为 JVM 内存态（单后端实例部署）；配置 `PLUGENTO_CLUSTER_REDIS_URL` 后 `ClusterEventBus` 经 Redis Pub/Sub 跨节点广播 `session.event` 与事件更新（`publishUpdate`），`ClusterLock`（Redis `SET NX PX` + Lua 释放，TTL 30s、等待 10s、同线程可重入）包住 ChatService 会话级临界区，支持多实例（ADR-0038）；`presence.updated` 仍为节点内视角。
- **工具与文档渐进披露（默认关闭）**：平台设置 `tools.progressive=true` 时，NATIVE Run 的 `HarnessRequest.tools` 只下发常驻工具（模块内置工具 + 点名技能 `skills[].tools` 匹配工具 + `tool_search`/`tool_describe` 发现工具），其余可用工具折叠进 `【可用工具目录】`（按 `ToolDescriptor.origin()` 命名空间，受 `tools.catalogMaxTokens` 限制）；模型调用 `tool_search`/`tool_describe` 后返回的 `ToolDescriptor` 由 `ToolDisclosureRegistry` 按 `runId` 登记，`ToolGateway.disclosedTools(runId, workspaceId)` 每步返回给 `DefaultHarnessEngine` 合并进 `ModelRequest.tools`；`ToolGatewayImpl` 的 `resolve`/`pluginKeys`/`PolicyProvider`/`ConfirmationGate` 调用链保持不变。`skills.progressive=true` 时未点名的绑定技能只注入大纲（标题列表+描述），并由只读 `skill_read` 按章节读取（仅限当前 Agent 绑定 ∪ 本 Run 指定技能）。`context.budget` Trace 事件新增 `toolsSchemaTokens`/`toolsTotalAvailable`/`toolsPinnedCount`/`toolsDisclosureMode`。
- **协作增强（[ADR-0037](../adr/ADR-0037-session-collaboration-enhancements.md)）**：`SessionAccess` 不再要求会话同工作区（按所有者/成员判定，目录 `scope=all` 支持跨工作区邀请）；`NotificationService` 在 `@成员` 提及与会话共享时写站内通知；`editChatMessage`/`recallChatMessage` 原地更新 `CHAT_MESSAGE` 载荷并经 `SessionEventHub.publishUpdate` 广播；`session_share_links` + `GET /api/v1/public/shares/{token}` 提供 Owner 管理的免登录只读分享；`AclService`（`acl_entries`，默认放行、DENY 优先、ADMIN 恒放行）首期在创建会话与 `/agents` 目录校验 `agent` + `USE`；rc.5 增加 `ORG` 组织单元主体（成员继承直属单元及全部上级单元，授予校验单元存在，删除单元清理其 ORG 条目）与 `/api/v1/acl/entries`、`/{resourceType}/{resourceId}/check` 统一查询/判定（ADR-0069）。
- **交互式 HTML 产物（[ADR-0039](../adr/ADR-0039-interactive-sandbox-html-widget.md)）**：`html_widget` 内置工具写 `html_widgets` 版本并广播 `HTML_WIDGET`；`WidgetController.render` 带严格 CSP（`sandbox allow-scripts allow-forms`、`connect-src 'none'`），工作台以无同源 `sandbox` iframe 渲染并经 `widget:message` 回传文本。
- **MCP Apps 与 AG-UI/A2UI（[ADR-0101](../adr/ADR-0101-mcp-apps-ag-ui-a2ui.md)）**：MCP 网关解析工具 `_meta.ui.resourceUri` 并提供数据面 `POST /v1/mcp/resources/read`（仅 `ui://`）；`GatewayMcpToolProvider` 在工具成功后经 `McpAppService` 把资源 HTML 快照为 `html_widgets(kind=MCP_APP)`，资源缓存于 `mcp_ui_resources` 供管理端审查/禁用（禁用即 403）；工作台 `McpAppFrame` 经 `postMessage` JSON-RPC 桥支持 `ui/initialize`、`tools/list`、`tools/call`（先用户确认→`ToolGateway.invokeUiTool` 确认策略/护栏/审计）、`ui/update-model-context`（`mcp_ui_contexts` → `McpAppContextAugmenter`）、`ui/message`（追加输入框）、`ui/open-link`；`a2ui_widget`（`builtin-a2ui-widget`）保存声明式 spec 为 `kind=A2UI`，前端 `@plugento/ui/a2ui` 的 `A2uiRenderer` 懒加载渲染白名单组件；`POST /api/v1/ag-ui/run` 为 AG-UI 兼容 SSE 端点（`AgUiEventMapper` 映射内部 Run 事件），`/api/v1/ag-ui/**` 需 `chat` scope 并单独放行 CORS。
- **知识库 Phase 3（[ADR-0040](../adr/ADR-0040-knowledge-phase3.md)）**：`KnowledgeService` 检索前后接入 `KnowledgeEnhancer`（`knowledge.queryRewrite`/`knowledge.rerank`）、`VectorIndex`（`MysqlVectorIndex` 默认 / `HttpVectorIndex` 外部）、`OcrClient`、`TextChunker` 表头保留、`knowledge_sources` 文档源同步、`evaluate` 召回评测；管理端知识库页提供评测与文档源面板。
- **MCP 网关 OpenAPI 源（[ADR-0042](../adr/ADR-0042-mcp-gateway-openapi-source.md)）**：`mcp-gateway` 的 `openapi` 传输解析 OpenAPI JSON 为 operation，`mcp_openapi_servers` 存配置与白名单（SQLite/Redis 双后端），SSRF 默认拒绝内网，管理端勾选白名单后生成工具。
- **前端扩展点 2.0（[ADR-0041](../adr/ADR-0041-frontend-extension-points-2.md)）**：`@plugento/plugin-ui` 导出插槽注册表与 `ExtensionSlot`，内置聊天消息复制走 `message.action` 插槽。

### 3.6 意图与澄清（v2：主模型内联澄清工具 + 渠道渲染 + 分层轻量信号，[ADR-0044](../adr/ADR-0044-intent-clarification-v2-inline-clarify.md)；取代 [ADR-0043](../adr/ADR-0043-intent-signal-and-clarification.md) 的前置分类设计）

- **可选模块与装配**：`plugento-intent`（仅依赖 `common`、`kernel-api`，已加入 `ModularityTest` 与 `plugento-app` 装配）；Bean 常驻，`PlatformModule` 声明 id/能力 `intent`、无管理菜单、`requires=[]`、`featureKey=features.intent`（默认关闭）；无数据表、无新增 REST/SSE 接口、不新增槽位。`features.intent=false` 时零行为变化。
- **内联澄清（v2-A 主路径）**：`features.intent=true` 且 `intent.clarify=true` 时，NATIVE Run 的工具目录增加内置只读工具 `ask_user_question`（入参 `questions` 1..`intent.maxClarifyQuestions` 条，每条 `{header?（≤12 字）, question, options?[{label, description?}], multiSelect?}`，`options` 2–4 项或省略=自由文本），system prompt 追加 ≤100 tokens 澄清指引（只在歧义影响结果/工具参数且无法从上下文或工具查证时调用、每轮最多一次、优先给选项、得到回答前不调用副作用工具）。工具调用走现有工具事件/Trace，tool result 提示模型结束本轮，Run 正常结束（**不新增 Run 状态、SSE 事件，不复用 `confirmation.required`/`confirm`**）；同一 Run 第二次调用被拒绝；用户回答作为下一条 user 消息创建新 Run。
- **Web 与渠道渲染（v2-B）**：Web 把 `ask_user_question` 工具调用（结果非失败、参数可解析）渲染为澄清问题卡片——`header` 标签、问题文本、选项按钮（含描述）、多选与自由文本输入；单选点选项直接发送选项文字，多选/多题点「发送回答」按「问题：回答」逐行拼接，回答经 `onClarifyAnswer` 走现有发消息流程创建新 Run（无新接口）；其后已有用户消息、只读角色（Viewer）、无回调（公开分享页）为只读卡片；参数非法或工具失败回退普通工具卡片。企业微信渠道在 `tool.finished` 成功时把问题渲染为文本 + 编号（选项按出现顺序扁平编号 1..N）发送，用户下一条文本若是编号（单个或逗号/顿号/空格分隔）则映射为选项文字再发起下一轮（单实例内存态，一次回复即清除）。
- **分层轻量信号（v2-C，默认全部关闭）**：`intent.fastPath=true`（需同时开启 `intent.clarify`）时按零成本规则（消息 ≤6 字、含指代词、含糊动作且无数字/时间/文件扩展名/@ 锚点）命中则在澄清指引后追加 `【澄清快路提示】` 并写 Trace `context.augmented`（augmenter=`intent`，attributes：`fastPath=true`、`fastPathSource=rule`、`fastPathRules`）；规则未命中且 `intent.embeddingRoute=true` 时调用 `KnowledgeApi.embedText`（用工作区默认 Embedding 服务）与「含糊/明确」原型语句质心做余弦比较，歧义质心高出 ≥0.08 时追加提示并写 `fastPathSource=embedding`（未配置或失败静默跳过，原型质心按工作区 LRU 缓存）；快路只作澄清指引的补充输入，不决定问题内容、不额外调用 LLM。
- **LLM 影子信号（可选评测通道）**：仅 `features.intent=true` 且 `intent.shadow=true` 时保留 v1 的 `IntentSignalAugmenter`/`IntentSignalService`（默认 LlmProfile 辅助调用 `runId=null`，10s 超时，失败回退 `ok=false` 不阻塞）写 Trace `context.augmented`（augmenter=`intent`，`shadow=true` 与 `ok/intent/confidence/ambiguous/missing/clarifyQuestion/clarifyHint/recognizer/latencyMs`；不存原文、不落库）；**不注入 prompt、不影响行为**；与 fastPath 同时开启时属性合并。默认关闭时零额外模型调用。
- **平台设置**（v2-A/B/C 已落地）：`intent` 分组：`features.intent`（bool 默认 false）、`intent.clarify`（bool 默认 false，是否提供 `ask_user_question` 与澄清指引）、`intent.maxClarifyQuestions`（1–3 默认 1）、`intent.shadow`（bool 默认 false，仅 Trace）、`intent.fastPath`（bool 默认 false，规则快路提示）、`intent.embeddingRoute`（bool 默认 false，Embedding 路由提示）；`intent.minConfidence` 随 v1 前置分类路径废弃并已从白名单移除（历史行不再读取）；不新增环境变量；系统设置页按分组通用渲染。
- **评测（R4-6）**：`scripts/intent-eval/dataset.zh-CN.jsonl`（120 条中文企业场景）+ 离线评测脚本；`--mode tool`（默认）按 `ask_user_question` 调用与平台同规则校验统计应问提问率、不应问误问率、平均提问数、额外调用恒 0、参数解析/校验失败率与规则判定的澄清覆盖；`--mode signal` 继续产出意图摘要关键词命中率、置信度校准与建议阈值扫描作对照（用于校准 `IntentSignalPrompt.MIN_CONFIDENCE`）；`node --test scripts/intent-eval/eval.test.mjs` 覆盖脚本指标逻辑；管理端评测页留后续。
- **实现状态**：v2-A（2026-12-26：内联工具 `ask_user_question` + 澄清指引 + 可选 `intent.shadow` 影子信号 + 设置项，默认关闭）与 v2-B/C（2026-12-27：Web 澄清问题卡片、企业微信文本 + 编号与编号回复映射、评测脚本 tool/signal 双模式与阈值校准、`intent.fastPath`/`intent.embeddingRoute` 快路提示，默认关闭）均已落地，目标版本 `0.0.1-rc.4`；v1 前置分类与 `promptBlock` 注入已删除。

### 3.7 多 Agent 工作流编排（[ADR-0045](../adr/ADR-0045-multi-agent-workflow-orchestration.md)）

- **可选模块**：`plugento-workflow`（依赖 `common`、`kernel-api`、`account`，`ModularityTest` 已收录）；`PlatformModule` id/能力 `workflow`、管理端菜单 `workflow`、`featureKey=features.workflow`（默认关闭）；无独立槽位。
- **定义**：`workflow_definitions.steps_json` 保存 1–10 个有序步骤，类型 `agent`（指定 `agentProfileId`，提示词模板支持 <code v-pre>{{input}}</code> / <code v-pre>{{previous}}</code>，留空直接用运行输入）、`approval`（人工审批）、`condition`（条件分支，`condition` 表达式 + 可选 `trueStep`/`falseStep`）、`parallel`（1~8 个子步骤 `{name,agentProfileId,prompt}` + `onError=fail/continue` + `timeoutSeconds`）或 `subflow`（`subWorkflowId` + `inputTemplate` + `timeoutSeconds`，保存时校验目标存在、不能自引用/成环、嵌套深度 ≤3）；运行输入非空且 ≤8000 字符。
- **执行**：`WorkflowService` 在虚拟线程中串行推进；每个 `agent` 步骤以触发者身份 `ChatApi.createSession` + `ChatApi.startRun` 发起普通 Run（标题「工作流「…」· 步骤名」），轮询 `getRun` 至终态后取最后一条 ASSISTANT 消息作为输出传给下一步（`WAITING_CONFIRMATION` 继续等待）；子运行失败/取消/步骤超时（默认 1800 秒、1~7200）或工作流取消时同步取消子运行，Agent 步骤失败可按 `maxRetries` 重试。`parallel` 步骤用虚拟线程并发执行各子步骤（每个子步骤同样创建独立会话/普通 Run），全部结束后屏障聚合 `[子步骤名] 输出`；`fail` 任一失败则步骤/运行失败，`continue` 标注失败项且步骤 COMPLETED。`subflow` 步骤以触发者身份创建子运行（`workflow_runs.parent_run_id`）、等待终态（`timeoutSeconds` 默认 1800），成功取子运行最后一个非条件已完成步骤输出，失败/超时父运行 FAILED，取消同步取消子运行。`approval` 步骤将运行置 `WAITING_APPROVAL`，由 `POST /api/v1/admin/workflow-runs/{id}/steps/{stepIndex}/decision` 通过或拒绝。`condition` 步骤按 <code v-pre>{{input}}/{{previous}}</code> + `contains|notContains|equals|startsWith|endsWith` 比较文本求值，跳到 `trueStep/falseStep`（缺省下一步，须大于当前索引且 ≤ 步骤数，步骤数表示结束），被跳过步骤置 `CANCELLED`（errorMessage=条件分支跳过）；<code v-pre>{{previous}}</code> 跳过条件步骤取最近非条件步骤输出。运行记录、最大 3 层子流程嵌套与审批均沿用既有 Run/确认/配额/审计链路。
- **状态与数据**：`workflow_runs.status`：`PENDING/RUNNING/WAITING_APPROVAL/COMPLETED/FAILED/CANCELLED`，`parent_run_id` 记录子流程归属；`workflow_run_steps.status`：`PENDING/RUNNING/WAITING_APPROVAL/COMPLETED/FAILED/CANCELLED/REJECTED`，`sub_steps_json` 保存并行子步骤配置+运行态、`sub_workflow_id`/`input_template` 保存子流程快照、`approval_json` 保存审批运行态；3 张表 `workflow_definitions` / `workflow_runs` / `workflow_run_steps` + 版本表 `workflow_definition_versions`（迁移 `V20261227120000__workflow_orchestration.sql`、`V20261231180000__workflow_approval_state.sql`、`V20261231200000__workflow_step_retry_timeout.sql`、`V20261231220000__workflow_versions.sql`、`V20270101000000__workflow_parallel_subflow.sql`）。
- **入口与权限**：管理端 `/api/v1/admin/workflows**`、`/api/v1/admin/workflow-runs**`（仅 ADMIN，写接口 `@AuditAction`）提供定义、版本/回滚、试运行、运行、审批、取消与运行详情；成员可用 `/api/v1/workflow-approvals/**` 审批与 `GET /api/v1/workflow-templates` 读取内置模板（并行调研/审批后发布/子流程示例，无需数据库表）；管理端「工作流编排」页面支持模板新建、列表/画布编排（节点拖拽与连线、布局仅前端 localStorage）、版本抽屉、试运行、运行详情列表与画布回放；定时、Webhook、企业微信触发工作流留后续。

### 3.8 沙箱可选后端 OpenSandbox（[ADR-0036](../adr/ADR-0036-sandbox-backend-and-code-execution.md) A2/B2，默认仍为 DOCKER / 本地 Docker）

- **外部 Agent 远程沙箱（A2）**：`OpenSandboxBackend`（id `OPENSANDBOX`，仅配置 `plugento.external-agents.opensandbox-url` 后 `available()` 为真，`SandboxLauncher.modes()/supportsMode()` 与 `/api/v1/admin/external-agents/status.sandboxModes` 据此动态包含 OPENSANDBOX）。每个 `(workspaceId, sessionId)` 复用一个 OpenSandbox 沙箱：metadata 标注 `source=plugento/kind=external-agent/plugentoWorkspaceId/plugentoSessionId`，TTL 由 `opensandbox-timeout-seconds` 决定并在每次 `open` 续期，缓存失效时按列表 metadata 认领复用的 Running 沙箱，删除会话时按缓存/列表销毁。沙箱 entrypoint 为 `sh -lc "mkdir -p /workspace && exec node /usr/local/bin/plugento-acp-ws-bridge.mjs --host 0.0.0.0 --port <bridgePort>"`（容器内监听 0.0.0.0 供 OpenSandbox 端口代理访问）（`docker/agent-runtime/` 已内置无依赖 Node 桥）；附件经 execd `POST /files/upload`（multipart metadata+file）上传到 `/workspace/<文件名>`；每 Run 将 `{command,env,cwd}` 写入 `/workspace/.plugento-acp.json`（mode 600），解析 `GET /v1/sandboxes/{id}/endpoints/{bridgePort}?use_server_proxy=true` 后以 JDK `java.net.http.WebSocket` 连接（连接头补 `OPEN-SANDBOX-API-KEY`；server proxy 在后端桥未监听时会先 accept 再以 1011 关闭，客户端观察 600ms 发现连接立即关闭则按未就绪每 500ms 重试），文本帧按行映射 ACP JSON-RPC，`\u0001` 前缀帧分流到 `stderr()`。
- **代码执行 OpenSandbox Code Interpreter（B2）**：`OpenSandboxCodeSandboxRuntime`（`plugento.code-sandbox.runtime=opensandbox` 时由 `CodeSandboxConfiguration` 的 `@Primary` 选择器启用，默认仍为 `DockerCodeSandboxRuntime`）：按 `(workspaceId, runId)` 懒创建并复用沙箱（镜像 `opensandbox-image`，entrypoint `/opt/code-interpreter/code-interpreter.sh`（镜像默认入口，启动 Jupyter；OpenSandbox 要求带 image 时显式传 entrypoint），metadata 标注 code-sandbox/runId），解析 execd 端点（44772）后 `POST /code/context {language:python}` 建立持久 Jupyter 上下文（沙箱 Running 时镜像内 Jupyter 可能尚未就绪，临时超时/5xx 每 500ms 重试至 60 秒），`POST /code` 以 SSE 读取 `stdout/stderr/result/error` 事件并映射为 `ExecutionResult`（输出截断沿用 `maxOutputChars`）；超时销毁沙箱并返回 `TimeoutError`，后台回收线程按 Run 状态与 30 分钟寿命销毁，`close()` 清理全部沙箱。
- **客户端与配置**：两个模块各自内置最小 `java.net.http` REST 客户端（不引入官方 SDK），强制 HTTP/1.1（规避 OpenSandbox 1.3.x uvicorn 对 h2c upgrade 下 POST body 丢失返回 400）；鉴权头 `OPEN-SANDBOX-API-KEY`（配置了 Key 且端点 `headers` 未带时，execd/文件上传/WebSocket 数据面请求自动补上）；`use_server_proxy=true` 返回的端点缺少端口时（如 `[server] eip` 只写裸 IP），若 host 与配置 base URL 相同则沿用 base URL 的显式端口。配置见 `spec/operations/security-and-config.md`（`PLUGENTO_EXTERNAL_OPENSANDBOX_*` 与 `PLUGENTO_CODE_SANDBOX_OPENSANDBOX_*`）。

### 3.9 钉钉 / 飞书机器人渠道（[ADR-0046](../adr/ADR-0046-enterprise-im-channels.md)）

- **可选模块**：`plugento-channel-im`（仅依赖 `common`、`kernel-api`）；`PlatformModule` 能力 `im-channel`、`featureKey=features.im-channel`（默认关闭），开关关闭时管理接口与回调 404。
- **回调**：`POST /api/v1/channels/dingtalk/{channelKey}/callback`（`timestamp`/`sign` 按 `HmacSHA256(timestamp+"\n"+signingSecret)` 校验，`msgId` 去重，回复回调携带的 `sessionWebhook`）；`POST /api/v1/channels/feishu/{channelKey}/callback`（支持 `challenge`、`verificationToken` 校验、`encryptKey` 的 AES-256-CBC 解密与 `X-Lark-Signature` 验签，`message_id` 去重，回复调用开放平台 `tenant_access_token` 与发消息接口）。
- **会话链路**：`im_conversations` 映射外部用户→本地成员/会话，`ExternalIdentityResolver` 按 `dingtalk`/`feishu` 自动开通；消息经 `TriggerDispatchApi.startRun` 发起 Run，`ask_user_question` 渲染为文本+编号、`confirmation.required` 写 `im_confirmations` 并文本提示回复「同意/拒绝」，支持「新会话/取消」，超时由扫描器按拒绝处理；订阅后兜底检查立即终态并回发最后助手消息。
- **管理端**：`/api/v1/admin/im-channels` CRUD（企业接入页「钉钉 / 飞书渠道」区），密钥经 `SecretCipher` 加密只写不回显。

### 3.10 组织治理与 SCIM（[ADR-0047](../adr/ADR-0047-org-governance-scim-and-policy-templates.md)）

- **可选模块**：`plugento-org`（依赖 `common`、`kernel-api`、`account`）；`PlatformModule` 能力 `org`、`featureKey=features.org`（默认关闭），管理端「组织治理」页（组织管理分组）。
- **组织单元与成员**：`org_units` 层级树 + `org_unit_members`；AccountApi 提供 `MemberDetail` 列表/查询/显示名与启停更新，组织模块通过 `.api.` 端口同步成员。
- **SCIM 2.0 入站**：`/api/v1/scim/v2/Users`、`/Groups`（GET/POST/PUT/DELETE，`Authorization: Bearer scim_...`，令牌只存 SHA-256 哈希与前缀）；Users 经 `ExternalIdentityResolver(providerKind=scim, issuer=scim:{workspaceId})` 自动开通/复用并更新显示名与 ACTIVE/DISABLED；Groups 映射组织单元，成员替换同步到 `org_unit_members`；filter 仅支持 `field eq "value"`。
- **策略模板**：`org_policy_templates` 保存白名单平台设置键值，`POST /api/v1/admin/org/policy-templates/{id}/apply` 调用 `PlatformSettingsApi.updateSettings` 应用并审计；不引入第二套配置。

### 3.11 知识库企业数据源连接器（[ADR-0048](../adr/ADR-0048-knowledge-enterprise-connectors.md)）

- `knowledge_sources` 增加 `secrets_enc`（`SecretCipher` 加密）；`DocumentSourceConnector` 支持 `http-json`、`confluence`（baseUrl/spaceKey + email/apiToken，REST 内容 API + HTML 转纯文本）与 `feishu-docx`（documentIds + appId/appSecret，tenant_access_token 缓存 + raw_content）；同步沿用同名文件 + SHA-256 幂等替换。

### 3.12 Agent 评测中心（[ADR-0049](../adr/ADR-0049-agent-evaluation-center.md)、[ADR-0095](../adr/ADR-0095-eval-center-v2-feedback-and-benchmark.md)、[ADR-0106](../adr/ADR-0106-eval-center-v3-trajectory-simulation-online-sampling-and-ab.md)）

- **可选模块**：`plugento-eval`（仅依赖 `common`、`kernel-api`）；`PlatformModule` 能力 `eval`、`featureKey=features.eval`（默认关闭），管理端「评测中心」页（运行治理分组）；8 张表 `eval_datasets`/`eval_cases`/`eval_runs`/`eval_results`/`eval_annotations`/`eval_online_configs`/`eval_online_samples`/`eval_experiments`。
- **执行**：`EvalService` 异步逐用例创建临时会话并发起真实 Run（沿用配额、确认、Trace），单用例 120 秒超时自动取消，取最后助手消息按 CONTAINS（忽略大小写）/EXACT（去首尾空白）/REGEX（DOTALL）/NOT_CONTAINS/LLM_JUDGE 判定，完成后删除临时会话并回填通过率/平均耗时/P95/TTFT/成本（ADR-0095）。
- **轨迹指标（ADR-0106）**：`EvalTrajectoryRules` 从子 Run 的 `session_events`（`TOOL_CALL`/`TOOL_RESULT`）计算步骤数、冗余调用、无效工具错误率、首次成功步数与工具选择准确率（期望工具集合 vs 实际，Jaccard）；配置了 `expectedTools` 的用例要求工具集合完全一致才通过；逐用例存 `eval_results.trajectory_json`，运行汇总 `toolAccuracy/avgSteps/redundantCalls/invalidToolRate/avgFirstSuccessStep`。
- **模拟用户与环境（ADR-0106）**：用例 `followUps` 脚本化多轮用户消息在同一临时会话逐轮 `startRun`；`mockResponses` 经 `EvalMocks` 校验后通过内核 `ToolMockApi`/`ToolMockRegistry` 按会话注册：`ChatService` 把 mock 工具描述并入本次原生 Run 的可见工具，`ToolGatewayImpl` 在真实解析前按 `sessionId` 拦截返回（`http` 非空自动暴露 `http_request`），用例结束后 `clearSession`，生产会话零影响。
- **在线抽样评测（ADR-0106）**：`EvalOnlineScheduler` 定时（`plugento.eval.online-scan-interval`，默认 PT5M，单轮最多 `online-scan-batch` 个 Run）与手动 `scanOnline` 对 `COMPLETED` 生产 Run 按 `run.id % 100 < sample_rate` 确定性抽样；`GuardrailApi.redactPii` 脱敏输入/输出后经 `ModelGateway` LLM Judge 判定，`FAIL` 样本写入坏例标注队列（`source_type=ONLINE_SAMPLE`，标签 `online-sampling`/`low-score`），记录裁判 tokens。
- **A/B 实验与发布门禁（ADR-0106）**：`POST /experiments` 对同一评测集让变体 A/B 各自运行（提示词/模型覆盖通过 `AgentProfileApi` 临时克隆 Agent 并在结束后删除），汇总 `winsA/winsB/ties`、`winRateA/winRateB` 与 `costDiff = costA - costB`；`AgentProfileService.publish` 的评测门禁在既有全通过检查之后可选校验 `minToolAccuracy/maxInvalidToolRate/maxAvgSteps`。

### 3.13 插件草稿生成（[ADR-0050](../adr/ADR-0050-plugin-draft-generation.md)）

- `PluginDraftService`（装配层）按受控模板生成 `plugin.json` + 自包含 Python MCP stdio `server.py` + `README.md` 并打包 zip；`POST /api/v1/extensions/drafts/preview` 预览 manifest/server.py，`POST /api/v1/extensions/drafts/install` 经 `ExtensionInstallApi.installZip` 走现有校验/版本归档/工具注册/审计；拒绝重复 id 与非法 schema/工具名。


### 3.14 运行监控与可观测（[ADR-0058](../adr/ADR-0058-observability-module-and-realtime-dashboard.md)）

- **可选模块**：`plugento-observability`（依赖 `common`、`kernel-api`、`account`）；`PlatformModule` 能力 `observability`、`featureKey=features.observability`（默认开启），管理端「监控大盘」页（运行治理分组）；3 张表 `trace_runs`/`trace_spans`/`trace_events`。
- **内核边界**：`kernel-api` 保留 `TraceRecorder`、`TraceIds` 与新增 `ObservabilityApi`；内核提供 `NoopTraceRecorder` 兜底。`ChatService`/`ToolGatewayImpl` 仅调用 `TraceRecorder`，不再引用任何 Trace 实现；`RunAdminApi` 只保留 Run 列表/反馈/`get`/`legacySteps`。
- **实时指标**：`RealtimeMetricsAggregator` 在入队前（采样前）按工作区分钟桶记录 Run 完成/失败/取消、耗时、Token、LLM/工具调用与错误、工具排行；`GET /api/v1/admin/observability/overview?window=5|15|60` 返回 summary/series/topTools/recentRuns/pipeline。指标为进程内内存态（重启清空、多实例按实例本地统计）。
- **管理端**：监控大盘为深蓝大屏（KPI 6 卡 + 3 张 ECharts 折线图 + 工具 Top CSS 条形 + 最近运行表 + 追踪管线面板），每 3 秒轮询；运行记录详情按钮按 `observability` 能力显隐。

### 3.15 A2A v1.0 双向互操作（[ADR-0099](../adr/ADR-0099-a2a-v1-dual-interop.md)）

- **可选模块**：`plugento-a2a`（依赖 `common`、`kernel-api`）；`PlatformModule` id/能力 `a2a`、管理端菜单 `a2a`、`featureKey=features.a2a`（默认关闭，关闭时协议端点与管理接口 404、能力清单不含 `a2a`）；2 张表 `a2a_remote_agents`/`a2a_tasks`。
- **出站（A2A v1.0 Server，HTTP+JSON 1.0 绑定 + Streaming SSE）**：`A2aServerController`（`plugento-web`）经 `A2aApi` 端口调用 `A2aService`；公开发现 `GET /.well-known/agent-card.json`（部署默认工作区默认目标）、`GET /api/v1/a2a/agent-cards/{targetKey}`、`GET /api/v1/a2a/jwks.json`；协议端点 `POST /api/v1/a2a/message:send`、`POST /api/v1/a2a/message:stream`、`GET /api/v1/a2a/tasks`、`GET /api/v1/a2a/tasks/{id}`、`POST /api/v1/a2a/tasks/{id}:cancel`、`POST /api/v1/a2a/tasks/{id}:subscribe`（均要求 `A2A-Version: 1.0`）。Agent Card 用 `tenant=agent-{id}` / `workflow-{id}` 路由多目标，`supportedInterfaces[0].url={base}/api/v1/a2a`；配置 `PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY` 后写入 RS256 JWS `signatures`（规范化 JSON 忽略顶层 `signatures`）并经 JWKS 发布公钥。Task 映射普通 Run（`agent-{id}`）或工作流运行（`workflow-{id}`），状态 `PENDING/QUEUED→SUBMITTED`、`RUNNING→WORKING`、`WAITING_CONFIRMATION/WAITING_APPROVAL→INPUT_REQUIRED`、`COMPLETED/FAILED/CANCELLED→COMPLETED/FAILED/CANCELED`；Artifact 为最终回答文本 + Run 产物文件（≤1MB 内联 raw，更大 url）。流式经 `ChatApi.subscribeRun` 将 `message.delta` 映射为 `artifactUpdate`，终态发 `statusUpdate` + 最终 Task 快照。
- **鉴权与 ACL**：复用开放平台 OAuth2 应用（`client_credentials`，新增 scope `a2a`）与 `AuthFilter`（`/api/v1/a2a/**` 视为服务端回调免同源校验，401/403 输出 A2A 错误形状）；Agent 目标经 `AclApi.isAllowed(ws,"agent",id,userId,role,"USE")` 判定；任务按 `created_by` 用户隔离；`send/cancel/subscribe/stream` 写 `@AuditAction`（`a2a.message.send/stream`、`a2a.task.cancel/subscribe`），Run/工作流运行沿用配额、成本、Trace 与审计。
- **入站**：管理端 `/api/v1/admin/a2a/**`（`agent-cards`、`tasks`、`remote-agents` CRUD + `refresh`）登记远程 A2A Agent：拉取 Agent Card（`A2aHttpClient` 仅 http/https、默认拒绝内网 SSRF、不跟随重定向、2MB 上限；仅接受 `HTTP+JSON` 1.0 接口；带 `signatures` 时强制按 `jku` 拉取 JWKS 验签 RS256/ES256），凭据 `SecretBox` 加密，`lastError`/`lastCheckedAt` 记录检查状态；`A2aClientService` 实现 `A2aClientApi` 调用远程 `message:send`/`tasks/{id}`/`tasks/{id}:cancel`。工作流新增 `a2a` 步骤（`remoteAgentId`、`prompt`、`timeoutSeconds`、`maxRetries`）：`WorkflowService.executeA2aStep` 渲染提示词 → 启动远程任务 → 轮询至终态，超时/取消/重试前尽力取消远程任务，输出写回步骤。
- **配置**：`PLUGENTO_A2A_ENABLED`（默认 false）、`PLUGENTO_A2A_WORKSPACE_ID`（默认 1，公开卡片工作区）、`PLUGENTO_A2A_ALLOW_PRIVATE`（默认 false）、`PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY`（兜底私钥，留空不签名）、`PLUGENTO_A2A_HTTP_TIMEOUT_SECONDS`（默认 15）；平台设置 `features.a2a`、`a2a.defaultAgentProfileId`、`a2a.requestTimeoutSeconds`。生产 nginx 需把 `/.well-known/agent-card.json` 反代到后端。

## 4. 核心运行时链路

```
浏览器(工作台/管理端)
   │ REST/SSE  HttpOnly Cookie 会话（/chat/:sessionId 深链）
   ▼
AuthFilter ──► Controller ──► AuditLogInterceptor(@AuditAction, afterCompletion)
   │                              │
   ▼                              ▼
SessionAccess（会话角色 OWNER/EDITOR/PARTICIPANT/VIEWER；非成员 404）
   ▼
ChatService ──► Session/Run 状态机（runs 业务 MySQL 同步；runs.initiator_user_id = 发起人）
   │  1. 解析 AgentProfile + 技能组合（rc.3 技能大纲/常驻工具 + 工具目录；未读 <chat> 注入）
   │  ├─► SessionEventHub ─► 会话 SSE / 在场
   │  └─► ToolGateway.disclosedTools(runId) ─► DefaultHarnessEngine 每步合并按需展开工具
   │  2. ContextProvider 组装系统提示词/技能/附件/历史（基础提示词经 PromptTemplateApi 渲染：绑定模板按线上/固定版本 + 变量，或纯文本展开 {{> key}} 片段与内置变量，ADR-0060）
   │  3. 写 TraceRecorder（run.started / LLM span / events 异步入队）
   ▼
HarnessEngine（SlotRegistry.HARNESS）
   ├──► ModelGateway ──► ModelProvider（OpenAI 兼容流式）
   │         └── usage_records / SSE message.delta
   └──► ToolGateway
            ├─ PolicyProvider 判定是否需要确认
            ├─ ConfirmationGate + SSE confirmation.required / POST /runs/{id}/confirm
            ├─ ToolRegistry ─► McpToolProvider ─► McpHost ─► 插件子进程(MCP stdio)
            ├─ ArtifactCollector ─► files(ARTIFACT)
            └─ TraceRecorder（TOOL span + confirmation events）
   ▼
RunEventHub（按 runId 分区 SSE） + TraceTransport（Redis Streams / 内存队列）
   ▼
TraceWorker ──批量──► TraceJdbc(MySQL trace_runs/trace_spans/trace_events)  [plugento-observability]
```

## 5. 前端结构

pnpm workspace（`frontend/`）：

| 包 | 职责 |
| --- | --- |
| `apps/web` | 工作台 SPA：登录、Agent 选择、分页会话（我的 + 共享给我的）、消息流/SSE、技能/附件、确认卡、产物面板；rc.3 引入 `react-router-dom` 路由 `/` 与 `/chat/:sessionId`、会话成员/分享、Chat mode 与 `@` 提及、会话级 SSE/在场 |
| `apps/admin` | 管理端 SPA：分组导航 + 9 个页面、统一 `PagedTable`、抽屉/Modal 管理 |
| `packages/gateway-admin` | 模型路由网关管理组件共享包（流转图、Provider/Key、模型路由、客户端 Key、请求日志、`GatewayClient` 上下文） |
| `apps/gateway` | 网关独立管理 SPA（开发/可选）：复用 `@plugento/gateway-admin`；构建产物输出到 `gateway/internal/web/dist` 供 Go embed |
| `packages/core` | 共享类型、`apiRequest`/`apiLogin`/`uploadForm`、`streamSse`、Token 存取 |
| `packages/ui` | 组件库封装：Ant Design 6 + Ant Design X 2 + ProComponents 3、白蓝主题 token、`PagedTable`、`AgentIcon`（静态回退）、`AnimatedAgentAvatar`（`./avatar` 子路径，Bloub WebGL 2）、全局 base.css |
| `packages/plugin-ui` | 插件 iframe UI 宿主 `PluginFrame`，实现 `plugin-ui/v1` postMessage 桥与安全校验 |

前端约定：业务应用只从 `@plugento/ui` 导入组件；颜色/圆角/阴影/CSS 变量集中在 `packages/ui/src/theme.tsx` 与 `packages/ui/styles/base.css`。工作台路由化后生产 nginx 需把 `/chat/*` 回退到 `apps/web` 的 `index.html`（同 `/admin/*`）。

## 6. 数据与部署拓扑（逻辑）

```
[Browser] ──HTTPS/HTTP──► [Reverse Proxy]
                            ├── /              → apps/web 静态
                            ├── /admin/        → apps/admin 静态
                            ├── /api/          → backend :port
                            ├── /v1/traces     → backend :port（OTLP HTTP JSON/Protobuf）
                            └── /actuator/health → backend
[Gateway UI + /v1 + /admin/api] ──► [plugento-gateway :9000]（独立 Go 服务，可选）
                                      ├── SQLite gateway.db（Provider/Key/路由/请求日志）
                                      └── 上游 LLM Provider（OpenAI 兼容 / Responses，多 Key 轮询回退）
[backend /v1/mcp + /admin/api] ──► [plugento-mcp-gateway :9100]（独立 Go 服务，可选，可多实例）
                                      ├── SQLite mcp-gateway.db（单实例）或 Redis（多实例共享配置/日志/事件/限流/熔断/令牌缓存）
                                      └── 上游 MCP Server（Streamable HTTP/SSE）或本机托管 stdio 子进程
[OTLP gRPC Client] ──4317──► backend
[backend]（0.0.1 单后端实例承诺（ADR-0072）：会话锁 / RunEventHub / SessionEventHub / 工具披露集 / 确认等待项 / 限流计数等为内存态） ──► 业务库 MySQL 8（默认）或 PostgreSQL 16（PLUGENTO_DB_DIALECT=postgres，ADR-0087；业务库含 trace 表，业务连接池 + Trace 独立连接池）
          ──► Redis/Valkey（Trace Streams 消费组）
          ──► 插件子进程（python/其他 MCP stdio）与数据目录 data/{files,artifacts,extensions}
          ──► LLM Provider（OpenAI 兼容，可经代理或 plugento-gateway）
```

> 实际地址、端口映射、凭据、服务器信息不在仓库内记录，见部署环境本机配置与 [operations/security-and-config.md](../operations/security-and-config.md)/[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)。

- **0.0.1 部署拓扑（[ADR-0072](../adr/ADR-0072-deployment-topology-single-instance.md)）**：后端为**单实例承诺**——nginx 只反代到一个 `backend`，不横向扩后端副本；`SessionEventHub`/`RunEventHub` SSE、会话锁本地表、工具披露集、`ConfirmationGate` 待确认项、`WebhookRateLimiter` 与 `EmbedRateLimiter` 计数、渠道澄清待选项/确认过期扫描、`RealtimeMetricsAggregator` 与定时线程（定时任务、工作流过期回收、知识库同步、出站 Webhook 轮询）均为进程内状态。配置 `PLUGENTO_CLUSTER_REDIS_URL` 仅把 `session.event`/事件更新广播与会话级锁扩到 Redis，不代表完整多实例支持；启动日志由 `StartupConfigValidator` 打印当前部署拓扑提示（单实例 INFO / 配置 Redis 时 WARN）。

## 7. 关键架构决策索引

- 微内核 + 槽位 + SDK：[ADR-0001](../adr/ADR-0001-microkernel-slots-and-sdks.md)
- 多 Agent 与市场：[ADR-0002](../adr/ADR-0002-multi-agent-and-marketplace.md)
- 白蓝简约企业 UI（取代玻璃主题）：[ADR-0003](../adr/ADR-0003-clean-white-blue-enterprise-ui.md)
- 统一分页与操作审计：[ADR-0004](../adr/ADR-0004-pagination-and-audit-center.md)
- 运行追踪 MVP：[ADR-0005](../adr/ADR-0005-agent-run-tracing-mvp.md)
- OTLP Protobuf/gRPC、采样与 Trace UI：[ADR-0006](../adr/ADR-0006-otlp-protobuf-grpc-sampling-trace-ui.md)
- JWT `jti` 唯一性：[ADR-0007](../adr/ADR-0007-jwt-jti.md)
- 模型配置上下文窗口与路由插件化：[ADR-0014](../adr/ADR-0014-model-config-context-window-and-routing-plugin.md)
- 模型路由网关 MVP（Go + SQLite + 流转图）：[ADR-0015](../adr/ADR-0015-model-routing-gateway-mvp.md)
- MCP 网关多实例 Redis 共享状态：[ADR-0021](../adr/ADR-0021-mcp-gateway-redis-shared-state.md)
- 服务端不透明会话 + HttpOnly Cookie 认证（取代 JWT localStorage）：[ADR-0017](../adr/ADR-0017-opaque-session-cookie-auth.md)
- 扩展配置环境变量注入：[ADR-0008](../adr/ADR-0008-extension-config-env-injection.md)
- Spec 元仓库：[ADR-0009](../adr/ADR-0009-spec-meta-repo.md)
- 团队协作会话（角色共享、委托身份、Chat mode）：[ADR-0034](../adr/ADR-0034-team-collaboration-sessions.md)
- 工具与文档渐进披露：[ADR-0035](../adr/ADR-0035-progressive-tool-and-doc-disclosure.md)
- 沙箱后端可插拔与代码执行可选模块（A1/B1）：[ADR-0036](../adr/ADR-0036-sandbox-backend-and-code-execution.md)
- 意图与澄清 v2（内联 `ask_user_question` + 问题卡片/渠道渲染 + 快路提示 + 影子信号，rc.4）：[ADR-0044](../adr/ADR-0044-intent-clarification-v2-inline-clarify.md)（取代 [ADR-0043](../adr/ADR-0043-intent-signal-and-clarification.md) 的前置分类设计）
- MCP Apps 与 AG-UI/A2UI 交互协议（0.0.2-rc.2）：[ADR-0101](../adr/ADR-0101-mcp-apps-ag-ui-a2ui.md)
- 多 Agent 工作流编排（固定步骤串行 + 人工审批，rc.4）：[ADR-0045](../adr/ADR-0045-multi-agent-workflow-orchestration.md)
- 企业 IM 渠道（钉钉/飞书）、组织治理/SCIM、知识库企业连接器、Agent 评测中心、插件草稿生成、工作流条件分支（rc.4）：[ADR-0046](../adr/ADR-0046-enterprise-im-channels.md)、[ADR-0047](../adr/ADR-0047-org-governance-scim-and-policy-templates.md)、[ADR-0048](../adr/ADR-0048-knowledge-enterprise-connectors.md)、[ADR-0049](../adr/ADR-0049-agent-evaluation-center.md)、[ADR-0050](../adr/ADR-0050-plugin-draft-generation.md)、[ADR-0051](../adr/ADR-0051-workflow-conditional-branches.md)
- 工作台视觉与主题定制、会话分支协作、动效头像、命令面板与拖拽排序、可观测模块与监控大盘、Fluent 2 / Carbon 交互模式（rc.4）：[ADR-0052](../adr/ADR-0052-workbench-warm-paper-ui.md)、[ADR-0053](../adr/ADR-0053-workbench-white-blue-and-theme-customization.md)、[ADR-0054](../adr/ADR-0054-session-branch-collaboration.md)、[ADR-0055](../adr/ADR-0055-session-branch-complete-mechanism.md)、[ADR-0056](../adr/ADR-0056-animated-agent-avatar-bloub.md)、[ADR-0057](../adr/ADR-0057-command-palette-and-sortable-list.md)、[ADR-0058](../adr/ADR-0058-observability-module-and-realtime-dashboard.md)、[ADR-0059](../adr/ADR-0059-fluent2-workbench-and-carbon-admin-patterns.md)
- 提示词模板库、知识库 v2、知识库跟随 Agent 绑定（rc.4）：[ADR-0060](../adr/ADR-0060-prompt-template-library.md)、[ADR-0061](../adr/ADR-0061-knowledge-v2.md)、[ADR-0062](../adr/ADR-0062-knowledge-bound-to-agent.md)

# 02 · 领域与数据模型

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31（多方言：MySQL 8 默认 + PostgreSQL 16，ADR-0087）

## 1. 数据表总览（rc.4 基线 75 张 + rc.5 新增 14 张（知识分块修订、Wiki 页面与修订、个人访问令牌、出站 Webhook 与投递记录、工作流定义版本历史、主动推送投递记录、开放平台 OAuth 应用/访问令牌/API Key/嵌入应用/访客会话映射、群聊会话归属）+ 0.0.2-rc.1 新增 7 张（`run_anomalies`、`background_jobs`、`guardrail_policies`、`model_prices`、`cost_budgets`、`eval_annotations`、`agent_profile_versions`）+ 0.0.2-rc.2 新增 15 张（`agentic_security_events`、`agentic_tool_fingerprints`、`agent_memory_reviews`、`agent_governance_profiles`、`agent_governance_change_requests`、`eval_online_configs`、`eval_online_samples`、`eval_experiments`、`mcp_ui_resources`、`mcp_ui_contexts`、`agent_identities`、`agent_auth_policies`、`agent_auth_proposals`、`a2a_remote_agents`、`a2a_tasks`）；当前代码活跃迁移建 111 张业务表：MySQL 8 与 PostgreSQL 16 各一份等价 schema（ADR-0087）+ 6 张模型路由 Gateway SQLite + MCP 网关 SQLite）

默认 MySQL 8（InnoDB、utf8mb4_0900_ai_ci、时间列 `DATETIME(3)`）；`PLUGENTO_DB_DIALECT=postgres` 时使用 PostgreSQL 16 等价 schema（时间列 `TIMESTAMP(3)`、布尔列 `BOOLEAN`、JSON 列 `JSON` 保留文本形态、`LONGBLOB`→`BYTEA`，差异见 §4 与 ADR-0087）；两种方言 JDBC 均统一按 UTC 读写。`plugento-account` 9 张、`plugento-kernel` 39 张（含 `audit_logs` 1 张；0.0.2-rc.1 新增 `background_jobs`（ADR-0091）、`guardrail_policies`（ADR-0092）、`model_prices` 与 `cost_budgets`（ADR-0093）、`agent_profile_versions`（ADR-0096）；0.0.2-rc.2 新增 `agentic_security_events` 与 `agentic_tool_fingerprints`（ADR-0103）、`agent_governance_profiles` 与 `agent_governance_change_requests`（ADR-0105））、`plugento-observability` 4 张（`trace_*` 3 张 + `run_anomalies` 1 张，ADR-0058/ADR-0089）、`plugento-external-agent` 2 张（`agent_runtimes`、`external_agent_sessions`）、`plugento-channel-wecom` 4 张、`plugento-channel-im` 5 张（`im_channels`/`im_conversations`/`im_inbound_messages`/`im_confirmations`/`im_group_sessions`，ADR-0086）、`plugento-knowledge` 9 张（含 `knowledge_sources`，rc.4 加 `secrets_enc`；0.0.2-rc.2 新增 `agent_memory_reviews`，ADR-0103）、`plugento-code-sandbox` 无表、`plugento-workflow` 4 张（rc.4 新增 `workflow_definitions`/`workflow_runs`/`workflow_run_steps`，`workflow_run_steps` 加条件列，`workflow_runs` 加 `source_session_id` 关联主线自动建分支；rc.5 `workflow_run_steps` 加 `approval_json` 审批运行态（ADR-0074）、`timeout_seconds`/`max_retries` 步骤级超时与重试（ADR-0075）、新增 `workflow_definition_versions` 版本历史（ADR-0077）、`sub_steps_json` 并行步骤运行态与 `sub_workflow_id`/`input_template` 子流程快照（ADR-0084），`workflow_runs` 加 `parent_run_id` 子流程归属与索引（ADR-0084））、`plugento-org` 4 张（`org_units`/`org_unit_members`/`org_scim_tokens`/`org_policy_templates`）、`plugento-eval` 8 张（`eval_datasets`/`eval_cases`/`eval_runs`/`eval_results`/`eval_annotations`，ADR-0095；0.0.2-rc.2 新增 `eval_online_configs`/`eval_online_samples`/`eval_experiments`，ADR-0106）、`plugento-a2a` 2 张（`a2a_remote_agents`/`a2a_tasks`，ADR-0099）、`plugento-web` 5 张（rc.5 开放平台：`oauth_clients`/`oauth_access_tokens`/`app_api_keys`/`embed_apps`/`embed_conversations`，ADR-0085）。rc.4 统一迁移 `V20261228090000__rc4_extended_modules.sql`。独立 Go 服务 `gateway/` 使用本地 SQLite（`gateway.db`，WAL），不与业务库共享连接；`mcp-gateway/` 另用自身 SQLite/Redis（见 §1.8 注）。

### 1.1 账号与工作区（`plugento-account`，10 张）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `users` | id, username(唯一), password_hash(BCrypt), display_name, status(ACTIVE), created_at, updated_at | 用户 |
| `workspaces` | id, name, created_at, updated_at | 工作区 |
| `memberships` | id, workspace_id, user_id, role(ADMIN/MEMBER), created_at | 成员关系与角色 |
| `auth_sessions` | id, user_id, workspace_id, token_hash(唯一，SHA-256), created_at, last_seen_at, expires_at, revoked_at, ip, user_agent；索引 `(user_id)`、`(expires_at)` | 服务端不透明会话；Cookie 只保存随机令牌，库中只存哈希；`revoked_at` 即时吊销，`last_seen_at` 用于滑动空闲超时 |
| `refresh_tokens` | id, user_id, token_hash(SHA-256), family_id, expires_at, revoked_at, created_at | 旧版 refresh token 哈希链（已废弃，不再读写；保留表兼容历史数据） |
| `workspace_settings` | id, workspace_id, setting_key(≤64), value_json, updated_at；唯一键 `(workspace_id, setting_key)` | 平台运行设置：功能开关、知识库/记忆、Webhook/企微与 rc.3 渐进披露参数（`tools.progressive`/`skills.progressive`/`tools.catalogMaxTokens`），`value_json` 存标量 JSON；管理端覆盖值优先于环境变量/代码默认值，修改即时生效并记审计 `settings.update` |
| `sso_providers` | id, workspace_id, provider_key(唯一), kind(oidc/wecom), name, enabled, config_json, secret_enc, created_by, created_at, updated_at | 企业身份提供方（OIDC / 企业微信网页授权）；`secret_enc` 用 `SecretBox` 加密只写不回显 |
| `external_identities` | id, provider_kind, issuer, subject, user_id, email, display_name, created_at, last_login_at；唯一键 `(provider_kind, issuer, subject)` | 外部身份与本地用户映射（首次登录可按配置自动开通 MEMBER） |
| `sso_login_states` | state_hash(PK), provider_id, return_to, redirect_uri, code_verifier, expires_at, created_at | SSO 登录一次性 state（10 分钟过期）与 PKCE verifier，回调校验后立即删除 |
| `personal_access_tokens` | id, workspace_id, user_id, name, token_prefix, token_hash(唯一，SHA-256), scopes_json, enabled, expires_at, last_used_at, created_at；索引 `(workspace_id, user_id, created_at)` | 个人访问令牌（ADR-0068）：`pat_` 前缀，明文仅创建时返回一次；scopes 支持 read/write，默认 90 天有效；成员移除时清理 |

### 1.2 内核业务与扩展（`plugento-kernel`，31 张，含 rc.3 新增 `session_members`/`notifications`/`session_share_links`/`acl_entries`/`html_widgets`、0.0.2-rc.2 新增 `agent_governance_profiles`/`agent_governance_change_requests`、`mcp_ui_resources`/`mcp_ui_contexts`；`audit_logs` 见 1.3，3 张 `trace_*` 归 `plugento-observability` 见 1.4）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `llm_profiles` | id, workspace_id, name, provider_kind, base_url, model, context_window(默认 128000，范围 1024~10000000), api_key_enc, is_default, enabled, created_at, updated_at | 模型 Profile；API Key 用 `SecretBox` AES-256-GCM 加密（`enc:v1:`），接口只返回 `hasApiKey`；`context_window` 为上下文窗口 tokens（简单配置，高级模型路由走扩展插件） |
| `usage_records` | id, workspace_id, run_id, model, prompt_tokens, completion_tokens, cached_tokens, cost_amount, currency, ttft_ms, latency_ms, created_at | 每次模型调用用量（0.0.2-rc.1 增 `cached_tokens/cost_amount/currency`，ADR-0093；增 `ttft_ms` 首 token 延迟，ADR-0094）；Agent 多窗口 Token 配额按 `run_id → runs.agent_profile_id` 归属 Agent，用户维度按 `COALESCE(runs.initiator_user_id, sessions.user_id)` 归属发起人（ADR-0034）在对应窗口汇总 `prompt_tokens + completion_tokens` |
| `files` | id, workspace_id, session_id, run_id, kind(UPLOAD/ARTIFACT), name, mime_type, size, storage_key, created_at | 上传文件与产出文件；`storage_key` 唯一路径 |
| `extension_installations` | id, workspace_id, extension_id, kind, version, trust_level, enabled, runtime_state, installed_by, last_error, created_at, updated_at | 工作区扩展安装/启停状态 |
| `extension_install_versions` | id, installation_id, version, manifest_json, package_path, active, installed_at | zip 安装版本归档与回滚（`package_path` 位于 `.versions` 下） |
| `extension_configs` | id, installation_id, config_key, value_enc, is_secret, updated_at；唯一键 `(installation_id, config_key)` | 扩展配置；secret 字段加密存储 |
| `extension_runtime_settings` | extension_id(PK), isolation_mode(`WORKSPACE`/`GLOBAL`, 默认 `WORKSPACE`), updated_at | 插件运行隔离模式（全局按 extension_id 唯一）；迁移 `V20261223120000__extension_runtime_isolation.sql` |
| `extension_global_configs` | extension_id, config_key, value_enc, is_secret, updated_at；主键 `(extension_id, config_key)` | `GLOBAL` 模式插件的全局配置；与工作区 `extension_configs` 互不影响 |
| `capability_bindings` | id, workspace_id, slot, extension_id, config_json, priority, enabled, created_at | 槽位绑定记录；按工作区生效并在启动时由 `SlotBindingLoader` 回读到 `SlotRegistry` |
| `agent_profiles` | id, workspace_id, name, icon(emoji 或上传 URL，VARCHAR 255), avatar_style_json(NULL=默认外观), description, category(默认 '通用'), runtime_kind(默认 'NATIVE'，或运行底座 key 如 `claude-code`/`codex`/`pi`), system_prompt, model_profile_id, skill_keys_json, plugin_keys_json, knowledge_base_keys_json, is_default, enabled, published_version_no, canary_version_no, canary_percent, created_at, updated_at | 多 Agent 配置；`runtime_kind` 选择运行底座（NATIVE 走内置 Harness，其余由可选模块执行）；`avatar_style_json` 存动效头像外观 `{shape,color,material,expression}`（Bloub 预设值，读取时非法/缺失字段回退默认蓝色圆形扁平；迁移 `V20261228200000__agent_avatar_style.sql`，ADR-0056）；`skill_keys_json` 存技能组合；`plugin_keys_json` 存可用插件 id 列表（`NULL` 兼容旧行为=全部已启用插件，`[]`=不授予任何插件工具），用于运行时工具过滤与调用前校验（迁移 `V20261221100000__agent_plugin_keys.sql`）；`knowledge_base_keys_json` 存可用知识库 key 列表（`NULL`=全部启用知识库，`[]`=不使用知识库，数组=指定知识库），知识检索按 Agent 过滤（迁移 `V20261222160000__agent_knowledge_and_webhook_limit.sql`）；`prompt_template_id/prompt_version_no/prompt_variables_json` 引用提示词模板库（`prompt_version_no NULL`=跟随线上版本，`prompt_variables_json` 存绑定变量值；迁移 `V20261229100000__prompt_template_library.sql`，ADR-0060）（Token 配额迁出到 `agent_token_quotas`，见 ADR-0033）；`published_version_no`/`canary_version_no`/`canary_percent`（默认 0）为发布与灰度指针（ADR-0096，`V20270108000000__agent_versions.sql`） |
| `agent_profile_versions`（0.0.2-rc.1 新增） | id, workspace_id, agent_profile_id, version_no, snapshot_json(LONGTEXT/TEXT), change_note(varchar 500), created_by, created_at；唯一键 `(agent_profile_id, version_no)`，索引 `(workspace_id, agent_profile_id)` | Agent 配置不可变版本快照（kernel 自有表，ADR-0096）：记录可发布配置 JSON（提示词/模型/技能/插件/知识库/头像外观/启停等），创建/更新/回滚自动追加版本，发布/灰度只切换 `agent_profiles` 指针；删除 Agent 时清理；迁移 `V20270108000000__agent_versions.sql` |
| `agent_governance_profiles`（0.0.2-rc.2 新增） | id, workspace_id, agent_profile_id, owner_user_id(可空), risk_level(LOW/MEDIUM/HIGH，默认 MEDIUM), autonomy_level(READ_ONLY_AUTO/WRITE_CONFIRM/DUAL_CONFIRM，默认 WRITE_CONFIRM), review_cycle_days(默认 90，1~3650), last_reviewed_at, last_reviewed_by, review_note(varchar 500), created_at, updated_at；唯一键 `uk_agent_governance_agent(agent_profile_id)`，索引 `idx_agent_governance_ws(workspace_id)` | 每 Agent 治理元数据（ADR-0105）：负责人、风险等级、自主等级、评审周期与最近评审；懒创建，删除 Agent 时清理；无记录时按默认值展示且工具网关沿用工作区 POLICY 槽位（有记录时按自主等级决定确认与双人确认）；迁移 `V20270115000000__governance_center.sql` |
| `agent_governance_change_requests`（0.0.2-rc.2 新增） | id, workspace_id, agent_profile_id, workflow_id, workflow_run_id, status(PENDING/APPROVED/REJECTED), proposed_json(TEXT), note(varchar 500), created_by, created_at, updated_at, resolved_at, resolved_by；索引 `idx_agent_gov_changes_ws_agent(workspace_id,agent_profile_id)`、`idx_agent_gov_changes_ws_status(workspace_id,status)` | Agent 治理变更评审单（ADR-0105）：复用工作流审批运行（`workflow_run_id`），`proposed_json` 存拟变更的 owner/risk/autonomy/reviewCycle；审批通过后显式应用才写治理档案，驳回则取消活动中的工作流运行并标记 REJECTED；迁移 `V20270115000000__governance_center.sql` |
| `agent_token_quotas` | id, workspace_id, agent_profile_id, scope(SHARED/USER), user_id(0=共享或用户默认，>0=单用户覆盖), window_type(FIVE_HOUR/WEEKLY/MONTHLY), limit_m DECIMAL(12,3), created_at, updated_at；唯一键 `(workspace_id, agent_profile_id, scope, user_id, window_type)` | 每 Agent 多窗口 Token 配额（单位 M）：共享额度与用户默认额度同时生效，单用户覆盖替换该用户对应窗口的默认额度；5 小时滚动窗口、自然周、自然月；任一窗口达到限额拒绝新 Run（迁移 `V20261223160000__agent_multi_window_token_quotas.sql`，ADR-0033）；升级时现有 Agent 统一授予 `SHARED/MONTHLY=100.000`（1 亿 tokens 月额度） |
| `skills` | id, workspace_id, skill_key, name, description(≤1024), prompt_md, enabled, created_at, source(local/template/import，默认 local), trust_level(local/community，默认 local), license, compatibility, metadata_json, allowed_tools, content_hash；唯一键 `(workspace_id, skill_key)` | 工作区自定义技能；与插件技能合并展示；0.0.2-rc.2 起兼容 Agent Skills（SKILL.md，ADR-0102）：记录来源、信任等级、标准 frontmatter 元数据（license/compatibility/metadata/allowed_tools）与正文 SHA-256 `content_hash`（供 R2-7 篡改检测）；迁移 `V20270112000000__skills_registry.sql`（description 放宽到 1024） |
| `prompt_templates` | id, workspace_id, template_key, name, description, category, tags_json, content(MEDIUMTEXT), variables_json, current_version, published_version, created_by, created_at, updated_at；唯一键 `(workspace_id, template_key)` | 提示词模板库（ADR-0060）：`content/variables_json` 为最新草稿，`published_version` 指向运行时生效的线上版本；创建即 v1 并自动发布，编辑内容/变量生成新草稿版本，发布切换线上版本，Key 创建后不可改；被引用时不可删除；迁移 `V20261229100000__prompt_template_library.sql` |
| `prompt_template_versions` | id, workspace_id, template_id, version_no, content, variables_json, change_note, created_by, created_at；唯一键 `(template_id, version_no)`，索引 `(workspace_id, template_id)` | 提示词模板不可变版本快照（只增不改）；「恢复为草稿」= 复制旧版本为新版本，不改线上版本 |
| `scheduled_tasks` | id, workspace_id, session_id, name, cron_expression, prompt, prompt_template_id, prompt_version_no, prompt_variables_json, push_channel_type, push_channel_key, push_target, enabled, created_by, last_run_at, last_error, created_at, updated_at；索引 `(workspace_id, enabled)`、`(enabled)` | 定时触发器：按 cron（UTC）周期自动向 session 发起 Run；`last_run_at` 原子 claim 防多副本重复；Run 异步，终态后回写 last_run_at/last_error，会话不存在时停用任务；`prompt_template_id` 非空时触发用提示词模板线上/固定版本渲染（ADR-0060，迁移 `V20261229100000__prompt_template_library.sql`）；`push_channel_type/push_channel_key/push_target` 为可选结果推送目标（wecom/dingtalk/feishu，ADR-0081） |
| `push_deliveries`（rc.5 新增） | id, workspace_id, source_type, source_id, channel_type, channel_key, target, content, status(PENDING/SUCCESS/FAILED), attempts, last_error, created_at, updated_at；索引 `(workspace_id, id)` | 主动推送投递记录（ADR-0081）：定时任务终态等来源推送到企业微信/钉钉/飞书渠道，最多 3 次重试，记录尝试次数与最后错误 |
| `webhook_triggers` | id, workspace_id, name, token_hash, token_prefix, session_id, prompt, prompt_template_id, prompt_version_no, prompt_variables_json, rate_limit_per_minute, enabled, created_by, last_triggered_at, last_error, created_at, updated_at；唯一键 `(token_hash)` | Webhook 事件触发器：URL token（只存 SHA-256 哈希与 prefix）POST 触发生成会话 Run；`rate_limit_per_minute` 为单触发器限流覆盖（NULL=跟随平台设置 `webhook.rateLimitPerMin`，0=关闭限流，0~600）；`prompt_template_id` 非空时触发用提示词模板渲染，`payload` 作为模板上下文且事件 JSON 追加在末尾（ADR-0060） |
| `outbound_webhooks`（rc.5 新增） | id, workspace_id, name, url, secret_enc, secret_prefix, events_json, enabled, created_by, created_at, updated_at；索引 `(workspace_id, id)` | 出站 Webhook 订阅：url 经 SSRF 校验；`secret_enc` 为 SecretBox 密文（`whsec_` 明文仅创建返回一次），`events_json` 为订阅事件数组（`run.completed`/`run.failed`/`run.cancelled`）（ADR-0070） |
| `outbound_webhook_deliveries`（rc.5 新增） | id, workspace_id, webhook_id, event_type, event_id, payload_json, status(PENDING/SUCCESS/FAILED), attempts, response_status, last_error, next_attempt_at, delivered_at, created_at, updated_at；索引 `(status, next_attempt_at)`、`(workspace_id, webhook_id, id)` | 出站 Webhook 投递记录：事件入队为 PENDING，投递器轮询到期记录签名 POST；失败退避重试最多 5 次后 FAILED；不存响应体（ADR-0070） |
| `sessions` | id, workspace_id, user_id, agent_profile_id, agent_kind(运行时底座 kind，如 NATIVE / claude-code), external_runtime_id(旧字段，兼容保留未使用), title, context_clear_message_id(最近一次上下文清空/压缩的消息边界，NULL 表示不截断), chat_heard_event_id(rc.3，Agent 已听到的最大 CHAT_MESSAGE 事件 id，NULL=0), parent_session_id(rc.4，分支所属主线会话，NULL=主线), base_event_id(rc.4，分叉事件点), branch_status(rc.4，ACTIVE/MERGED，NULL=主线), merged_at(rc.4，采纳时间), branch_token_limit_m(rc.4，分支独立 Token 配额 M，NULL/0=不限，ADR-0055), created_at, updated_at | 会话；`user_id` 为所有者（Owner）；`agent_kind` 记录创建时的运行底座；`context_clear_message_id` 之后的消息才进入原生模型历史；`chat_heard_event_id` 见 ADR-0034；分支字段见 ADR-0054/0055（索引 `idx_sessions_parent(parent_session_id)`，删除主线时解除子分支父子关系使其成为普通会话；分支创建时继承父会话成员并随父会话成员变更传播）；按 `updated_at DESC, id DESC` 排序 |
| `session_members`（rc.3 新增） | id, session_id, user_id, role(VARCHAR(16)：EDITOR/PARTICIPANT/VIEWER), invited_by, created_at, updated_at；唯一键 `(session_id, user_id)`、索引 `(user_id, session_id)` | 会话共享成员（不含 Owner，Owner 由 `sessions.user_id` 表示）；rc.3 支持跨工作区成员（目录 `scope=all`，ADR-0037）；被移除时取消其未终态/排队 Run 并记 `NOTICE(kind=cancelled, reason=member-removed)`；会话删除时级联清理（迁移 `V20261224100000__session_collaboration.sql`，ADR-0034） |
| `notifications`（rc.3 新增） | id, workspace_id, user_id, type(mention/session.shared), title, content, session_id, event_id, actor_id, read_at, created_at；索引 `(user_id, read_at, id)` | 站内通知中心：Chat mode `@成员` 提及与会话共享写入，按用户隔离，已读回执纯展示（迁移 `V20261224190000__notifications.sql`，ADR-0037） |
| `session_share_links`（rc.3 新增） | id, session_id, workspace_id, created_by, token_hash(唯一), token_prefix, expires_at, revoked_at, created_at | 免登录公开分享链接：只存 token 的 SHA-256 哈希与前缀，明文仅创建时返回一次；撤销/过期后公开接口统一 404（迁移 `V20261224200000__share_links_and_acl.sql`，ADR-0037） |
| `acl_entries`（rc.3 新增） | id, workspace_id, resource_type, resource_id, subject_type(USER/ROLE/ORG), subject_id, permission, effect(ALLOW/DENY), created_by, created_at, updated_at；唯一键 `(workspace_id, resource_type, resource_id, subject_type, subject_id, permission)` | 通用 ACL 引擎：无条目默认放行、`DENY` 优先、`ADMIN` 恒放行；`ORG` 主体 subjectId 为组织单元 ID（成员继承直属单元及全部上级单元），删除组织单元时清理其 ORG 条目（ADR-0069，无表结构变更）；首期接入 `agent` + `USE`（创建会话校验、`/agents` 目录过滤）（同迁移，ADR-0037），后续接入 `knowledge_base` / `knowledge_document` + `USE`（ADR-0061/0065） |
| `html_widgets`（rc.3 新增） | id, workspace_id, session_id, run_id, name, version, html(LONGTEXT), created_by, created_at, kind(VARCHAR(16) 默认 'HTML'：HTML/MCP_APP/A2UI), source_ref(VARCHAR(120)，MCP App 的 serverRef), source_uri(VARCHAR(400)，ui:// 资源 URI), payload_json(LONGTEXT，MCP App 工具结果载荷 / A2UI spec)；唯一键 `(session_id, name, version)` | 交互式沙箱 HTML 产物：同名版本号递增、每版保留；渲染走严格 CSP + `sandbox` iframe（迁移 `V20261224220000__html_widgets.sql`，ADR-0039）；0.0.2-rc.2 起同一产物表承载 MCP Apps（`kind=MCP_APP`，资源 HTML 快照 + 工具结果载荷）与 A2UI 声明式界面（`kind=A2UI`，payload 为 spec），`HTML_WIDGET` 事件 payload 增加 `kind/sourceRef/sourceUri`（迁移 `V20270111000000__mcp_apps_ag_ui.sql`，ADR-0101） |
| `mcp_ui_resources`（0.0.2-rc.2 新增） | id, server_ref(VARCHAR(120)), resource_uri(VARCHAR(400)), name(VARCHAR(200)), mime_type(VARCHAR(120)), html(LONGTEXT), sha256(VARCHAR(64)), size_bytes(BIGINT), enabled(BOOLEAN/TINYINT(1) 默认启用), fetched_at, updated_at；唯一键 `(server_ref, resource_uri)` | MCP Apps `ui://` 交互界面资源缓存与管理端审查状态（ADR-0101）：工具调用时按 `_meta.ui.resourceUri` 拉取并缓存，HTML 按不可信内容处理（仅 `text/html`、≤512KB）；管理端可预览/禁用，禁用后工作台 render/definition 返回 403、UI 工具调用与上下文更新被拒绝（迁移 `V20270111000000__mcp_apps_ag_ui.sql`） |
| `mcp_ui_contexts`（0.0.2-rc.2 新增） | id, widget_id(唯一), session_id, workspace_id, server_ref, resource_uri, context_json(LONGTEXT), created_at, updated_at；索引 `(session_id)` | MCP App 经 `updateModelContext` 上报的界面上下文（ADR-0101）：按 widget 覆盖保存、≤16KB，后续 Run 由 `McpAppContextAugmenter` 以「不可信数据」标注注入系统提示词，资源被禁用的上下文不注入 |
| `messages` | id, session_id, role(USER/ASSISTANT/SYSTEM), content, run_id, created_at | 对话消息（模型历史与摘要用；失败/取消也保存已流出的部分回答）；rc.3 **不加 `sender_user_id`**，发送人由对应 `USER_MESSAGE` 事件或 `runs.initiator_user_id` 推导，模型历史拼装时给 `USER` 加「姓名：」前缀；`CHAT_MESSAGE` 不入本表 |
| `session_events` | id, session_id, run_id(会话级事件与 `CHAT_MESSAGE` 为 NULL), seq(单 Run 内递增，会话级事件为 0), type(USER_MESSAGE/ASSISTANT_MESSAGE/THOUGHT/PLAN/TOOL_CALL/TOOL_RESULT/NOTICE/CONTEXT_BOUNDARY/QUEUED_MESSAGE，rc.3 新增 **CHAT_MESSAGE**), payload_json, created_at；索引 `(session_id, id)`、`(run_id)` | 会话事件流（journal）：前端按 id 顺序恢复完整时间线。rc.3 起 `USER_MESSAGE`/`QUEUED_MESSAGE` payload 增加 `senderId`、`senderName`；`CHAT_MESSAGE` payload 为 `{senderId,senderName,content,mentions?,editedAt?,recalled?}`（编辑写 `editedAt`，撤回写 `recalled:true` 且 content 置「已撤回消息」），只展示与未读摘要、不进模型 `messages`（ADR-0034/0037）；另含 `HTML_WIDGET` 会话事件（payload `{widgetId,name,version,kind?,sourceRef?,sourceUri?}`：HTML 产物 `kind=HTML`，MCP App `kind=MCP_APP` 带 serverRef/ui:// 资源 URI，A2UI `kind=A2UI`，ADR-0039 / ADR-0101） |
| `runs` | id, session_id, agent_profile_id, agent_kind, external_runtime_id(旧字段), status, skill_key, initiator_user_id(rc.3，发起人 user_id；历史回填 `sessions.user_id`), error_code, error_message, prompt_tokens, completion_tokens, started_at, finished_at | Run 状态机与汇总（业务库强一致）；`initiator_user_id` 决定运行身份（个人记忆、工具上下文 `userId`、用户 Token 配额、确认/取消归属）；`agent_kind` 非 NATIVE 时由外部 Agent 模块执行 |
| `run_steps` | id, run_id, seq, type, tool_name, request_json, response_json, status, error_message, started_at, finished_at | 旧步骤表（兼容历史数据；新 Run 步骤写入 Trace 库，管理端无 Trace 数据时回退读取） |
| `run_feedback` | id, workspace_id, run_id, user_id, rating(UP/DOWN), created_at, updated_at；唯一键 `(run_id, user_id)`、索引 `(workspace_id, run_id)` | 运行反馈（点赞/点踩）：按用户与 Run 唯一，幂等覆盖、可删除；`SessionDetail.feedbackByRun` 回显当前用户各 Run 反馈；rewind / regenerate 删除被移除事件所属 Run 的反馈，删除会话时清理该会话 Run 的反馈；迁移 `V20261222210000__run_feedback.sql` |
| `event_outbox` | id, event_type, payload_json, status, created_at, processed_at | 事件 outbox 预留表 |

### 1.3 审计（`plugento-kernel`，1 张）

`audit_logs`：id, workspace_id（`0` 表示全局认证事件）, actor_id, actor_username, actor_display_name, actor_role, action, description, http_method, path, request_json, changes_json, target_type, target_id, status_code, success, error_message, ip, user_agent, created_at；索引 `(workspace_id, created_at)`、`(workspace_id, actor_id)`、`(workspace_id, action)`、`(workspace_id, target_type, target_id)`（rc.4 性能：按 Run 回查审计日志）。`request_json`/`changes_json` 存脱敏后内容。

### 1.4 运行追踪（`plugento-observability` TraceJdbc，3 张）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `trace_runs` | id, workspace_id, run_id(唯一), session_id, trace_id, status, model, prompt_tokens, completion_tokens, duration_ms, error_code, error_message, started_at, finished_at, created_at, updated_at | Run 摘要（UPSERT），保留 90 天 |
| `trace_spans` | id, workspace_id, run_id(可空，支持 OTLP), session_id, trace_id, span_id(唯一), parent_span_id, seq, type, name, status, model, tool_name, prompt_tokens, completion_tokens, started_at, finished_at, duration_ms, error_message, request_summary, response_summary, attributes_json, created_at；索引 `(run_id, seq)`、`(workspace_id, created_at)`、`(trace_id)` | 步骤/span；`request_summary/response_summary/attributes_json` 在 7 天后清空，行 30 天后删除 |
| `trace_events` | id, event_id(唯一), workspace_id, run_id(可空), trace_id, span_id, seq, type, name, status, payload_json, created_at；索引 `(run_id, seq)`、`(workspace_id, created_at)` | 运行事件（run.started、confirmation.*、run.finished 等），7 天后删除 |

### 1.5 外部 Agent（`plugento-external-agent`，2 张；模块默认关闭）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `agent_runtimes` | id, workspace_id, runtime_key(同工作区唯一), name, icon, category, description, protocol(ACP), command_json, env_json, secret_env_enc, sandbox_mode(默认 DOCKER；LOCAL 仅供内部/测试), sandbox_image, permission_mode(READ_ONLY/WORKSPACE_WRITE/FULL_AUTO), enabled, created_at, updated_at；唯一键 `(workspace_id, runtime_key)` | 外部 Agent **运行底座**定义；模块开启后按工作区自动补齐 `claude-code`/`codex`/`pi`（默认启用、Docker 沙箱、默认镜像 `node:22-bookworm-slim`）；`secret_env_enc` 用 `SecretBox` 加密，接口只返回 `secretKeys` 名称 |
| `external_agent_sessions` | session_id(PK), workspace_id, runtime_key, acp_session_id, created_at, updated_at | 外部底座 ACP 会话映射：同一 Plugento 会话在同一 `runtime_key` 下复用 ACP sessionId，下一次 Run 调 `session/load` 恢复多轮记忆；恢复失败或切换底座时回到 `session/new` 并覆盖该行；清空/压缩/回退/会话删除时删除该行（删除同时清理 `ws-<id>/s-<session>` 与 `ws-<id>/agent-state/s-<session>` 目录） |

### 1.6 企业微信渠道（`plugento-channel-wecom`，4 张；运行时开关 `features.wecom-channel` 默认关闭）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `wecom_channels` | id, workspace_id, channel_key(唯一), name, provider_id, default_agent_profile_id, callback_token_enc, encoding_aes_key_enc, enabled, created_by, created_at, updated_at | 企业微信自建应用渠道配置；`provider_id` 复用 `sso_providers`（kind=wecom）的 corpId/agentId/secret；回调 Token 与 EncodingAESKey 加密保存只写不回显 |
| `channel_conversations` | id, workspace_id, channel_id, external_user_id, user_id, session_id, agent_profile_id, last_run_id, created_at, updated_at；唯一键 `(channel_id, external_user_id)` | 企业微信 userid 与本地成员/会话的映射；发送「新会话」时重置 session_id |
| `channel_inbound_messages` | id, channel_id, msg_id, created_at；唯一键 `(channel_id, msg_id)` | 入站消息去重（企业微信回调重试只处理一次） |
| `channel_confirmations` | id, task_id(唯一), channel_id, workspace_id, user_id, external_user_id, session_id, run_id, step_id, tool_name, arguments_preview, status(PENDING/APPROVED/REJECTED/EXPIRED/CANCELLED), expires_at, decided_at, created_at | 互动卡片/文本确认台账；状态 CAS 幂等，超时自动按拒绝处理 |

### 1.7 知识库与记忆（`plugento-knowledge`，16 张；运行时开关 `features.knowledge` 默认关闭；知识库 v2 见 [ADR-0061](../adr/ADR-0061-knowledge-v2.md)）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `knowledge_bases` | id, workspace_id, kb_key(工作区唯一), name, description, enabled, embedding_profile_id NULL(绑定的 Embedding 配置，NULL=工作区默认), created_by, created_at, updated_at | 工作区知识库；绑定 Profile 被引用时不可删除 |
| `knowledge_documents` | id, workspace_id, kb_id, name, mime_type, size_bytes, checksum_sha256, stored_path, status(PENDING/PARSING/EMBEDDING/READY/READY_LEXICAL/FAILED/ARCHIVED), error_message, chunk_count, embedding_profile_id, embedding_model, source_id, external_id, source_url, source_updated_at, tags_json, summary(摘要 ≤300 字), toc_json(章节目录 JSON `[{anchor,headingPath}]`，≤100 项), created_by, created_at, updated_at, indexed_at；UNIQUE(workspace_id, kb_id, source_id, external_id) | 知识文档：`KnowledgeIndexWorker` 异步索引（PENDING→PARSING→EMBEDDING→READY_LEXICAL/READY，重启由 worker 认领未完成文档）；支持 md/txt/csv/json/html/pdf/docx/xlsx/pptx、图片（png/jpg/jpeg/webp + OCR）与音频（mp3/m4a/wav/ogg/mp4/webm + ASR）；同 KB checksum 相同上传去重；文档源上游消失置 ARCHIVED（不参与检索、保留分块） |
| `knowledge_chunks` | id, workspace_id, kb_id, document_id, ordinal, text(子块), index_text(上下文索引文本：文档名 > 标题路径 + 正文), token_count, anchor, heading_path(标题路径), parent_text(父段：章节正文 ≤2400 字), content_hash, embedding(LONGBLOB float32), embedding_model, embedding_profile_id, created_at；FULLTEXT `ft_knowledge_chunks_text`、`ft_knowledge_chunks_index_text`（均 WITH PARSER ngram） | 分块（默认 600 字/80 重叠，`knowledge.chunkMaxChars`/`knowledge.chunkOverlap`）；检索用子块、注入用父段（旧文档邻块 ±1 兜底）；关键词 FTS 走 `index_text` ngram + 向量分页扫描（按 Profile 过滤）加权 RRF 融合，标签过滤在召回阶段按 `JSON_CONTAINS(d.tags_json, ...)` 应用；向量化输入 `index_text`；重建在事务内替换 |
| `knowledge_chunk_revisions` | id, workspace_id, kb_id, document_id, chunk_id, revision_no, text, anchor, heading_path, parent_text, content_hash, created_by, created_at；UNIQUE(chunk_id, revision_no) | 分块修订快照（ADR-0064）：每次编辑/回滚前保存当前内容，`revision_no` 递增；删除文档或知识库时清理 |
| `knowledge_wiki_pages` | id, workspace_id, kb_id, slug, title, content_md, source_refs_json, status(PUBLISHED), version_no, created_by, updated_by, created_at, updated_at；UNIQUE(kb_id, slug) | 知识库 Wiki 页面（ADR-0065）：`index` 知识索引 + `doc-{documentId}` 文档页；由 READY 文档确定性编译，带来源锚点与互链；可编辑、修订与回滚 |
| `knowledge_wiki_page_revisions` | id, workspace_id, kb_id, page_id, version_no, title, content_md, source_refs_json, created_by, created_at；UNIQUE(page_id, version_no) | Wiki 页面修订快照：编辑/回滚/重新编译覆盖前保存当前版本，按版本号倒序展示 |
| `run_knowledge_citations` | id, workspace_id, run_id, session_id, kb_id, document_id, chunk_id, rank_no, score, document_name_snapshot, anchor_snapshot, snippet_snapshot(注入上下文), kb_name_snapshot, source_url, chunk_hash, document_checksum, created_at | Run 知识引用快照；`chunk_hash` 与当前块比对得出 `stale`（原文已更新） |
| `embedding_profiles` | id, workspace_id, name, provider_kind, base_url, model, dimensions, api_key_enc, is_default, enabled, created_at, updated_at | 工作区 Embedding 配置（支持多个，OpenAI 兼容 `/embeddings`，API Key 加密只写不回显；知识库可绑定指定 Profile） |
| `session_summaries` | session_id(PK), workspace_id, summary, covered_until_message_id, created_at, updated_at | 滚动会话摘要：默认消息超过 10 条时异步把较早消息（保留最近 4 条）交给当前默认模型压缩，后续 Run 注入并只带摘要覆盖点之后消息；支持工作台查看与 `POST /api/v1/sessions/{id}/summary/refresh` 手动刷新；阈值/保留条数/自动摘要开关由平台设置 `memory.summaryThreshold`/`memory.keepRecent`/`memory.autoSummarize` 控制 |
| `agent_memories` | id, workspace_id, agent_profile_id NULL, user_id NULL, title, content, status(ACTIVE/PENDING/REJECTED/DELETED), source(USER/TOOL/UPDATE), source_session_id, created_by, created_at, updated_at | 长期记忆：`user_id NULL`=工作区共享（仅 ADMIN 可建/删），非空=个人；每轮按**当前 Run 发起人**（`ContextRequest.userId` 取发起人）+ Agent 注入 ACTIVE 记忆（默认最多 10 条，`memory.maxInjected` 控制），共享会话下成员个人记忆互不可见；0.0.2-rc.2 增 `source` 来源标记与记忆投毒防护（ADR-0103） |
| `knowledge_sources` | id, workspace_id, kb_id, name, connector_type(http-json/confluence/feishu-docx/web), config_json, secrets_enc, status, last_error, last_sync_at, last_synced_count, sync_interval_minutes(0=仅手动), next_sync_at, cursor_json, created_by, created_at, updated_at | 企业文档源同步（ADR-0040/0048/0061）：连接器 SPI；`KnowledgeSyncWorker` 每 30 秒按 `next_sync_at` 条件认领到期来源；凭据加密保存、只回显字段名 |
| `knowledge_source_runs` | id, workspace_id, source_id, trigger_type(MANUAL/SCHEDULE), status(RUNNING/SYNCED/ERROR), synced, skipped, archived, error, started_at, finished_at；KEY(workspace_id, source_id, started_at) | 文档源同步运行记录（每来源保留最近 50 条） |
| `knowledge_retrieval_logs` | id, workspace_id, kb_ids_json, source(RUN/TOOL/TEST/ASK/API/EVAL), run_id, session_id, query, mode, candidates, judged, hits, top_score, rounds, latency_ms, no_hit, created_at | 检索日志（只记问题与计数，不记正文；保留 30 天）；知识缺口按 `no_hit=1` 且排除 EVAL/TEST 聚合 |
| `knowledge_eval_sets` | id, workspace_id, kb_id, name, cases_json, created_at, updated_at | 持久化评测集（用例 `[{query, expectedDocumentName}]`） |
| `knowledge_eval_runs` | id, workspace_id, set_id, mode, top_k, total, top1_accuracy, recall, mrr, detail_json, created_at | 评测运行历史（含模式与逐用例明细，每评测集保留最近 50 次） |
| `knowledge_api_tokens` | id, workspace_id, name, token_prefix, token_hash(唯一), kb_keys_json(NULL=全部知识库), tools_json(NULL/空=全部 MCP 工具), rate_limit_per_minute(0=不限，上限 600), enabled, expires_at, last_used_at, created_by, created_at | 知识库访问令牌（MCP / 开放查询，只存 SHA-256 哈希与前缀，明文仅创建时返回一次）；可按工具范围与每分钟调用次数限流 |

### 1.8 模型路由网关（`gateway/` 独立 SQLite，6 张）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `providers` | id, name, kind(默认 openai), base_url, timeout_seconds(默认 120), enabled, created_at, updated_at | 上游 Provider（OpenAI 兼容地址，指向 `/v1` 根） |
| `provider_keys` | id, provider_id(FK CASCADE), name, api_key_enc(AES-256-GCM), key_prefix, weight, enabled, cooldown_until, last_error, created_at, updated_at | 上游 Key 池；接口只返回 `keyPrefix`/`hasApiKey`；运行时冷却状态在内存 keyHealth 并叠加展示 |
| `models` | id, alias(唯一), context_window(默认 128000), enabled, created_at, updated_at | 对客户端暴露的模型别名与上下文窗口 |
| `model_routes` | id, model_id(FK CASCADE), provider_id(FK CASCADE), upstream_model, priority(数字越小越先，默认 100), weight, enabled | 别名到 Provider/上游模型的路由行；失败按优先级与 Key 权重自动回退 |
| `client_keys` | id, name, key_hash(唯一，SHA-256), key_prefix, allowed_models_json, enabled, created_at, updated_at | 虚拟客户端 Key（`sk-plg-...`），明文仅创建时返回一次；`allowed_models_json` 为空表示全部模型 |
| `request_logs` | id(请求 ID), ts, path, client_name, client_key_id, requested_model, provider_id, provider_name, key_id, key_name, upstream_model, status(COMPLETED/FAILED/CANCELLED), http_status, error, prompt_tokens, completion_tokens, cached_tokens, ttft_ms, duration_ms, speed_tps, reroutes, stream, breakdown_json, route_trace_json；索引 `(ts DESC)` | 异步写入的请求日志；`breakdown_json` 保存上下文分块，`route_trace_json` 保存每次尝试的 Provider/Key/结果/耗时 |

### 1.9 钉钉 / 飞书 IM 渠道（`plugento-channel-im`，4 张；`features.im-channel` 默认关闭，ADR-0046）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `im_channels` | id, workspace_id, channel_type(dingtalk/feishu), channel_key(唯一), name, default_agent_profile_id, config_json, secret_enc, enabled, created_by, created_at, updated_at | IM 渠道配置；`secret_enc` 加密保存 signingSecret/appSecret/verificationToken/encryptKey，接口只回显 `hasSecret` |
| `im_conversations` | id, workspace_id, channel_id, external_user_id, user_id, session_id, agent_profile_id, last_run_id, reply_target, created_at, updated_at；唯一键 `(channel_id, external_user_id)` | 外部用户到本地成员/会话映射；`reply_target` 保存钉钉 sessionWebhook |
| `im_inbound_messages` | id, channel_id, msg_id, created_at；唯一键 `(channel_id, msg_id)` | 入站消息去重 |
| `im_confirmations` | id, task_id(唯一), channel_id, workspace_id, user_id, external_user_id, session_id, run_id, step_id, tool_name, arguments_preview, status(PENDING/APPROVED/REJECTED/EXPIRED/CANCELLED), expires_at, decided_at, created_at | 文本确认台账（回复同意/拒绝），超时自动按拒绝处理 |

### 1.10 组织治理与 SCIM（`plugento-org`，4 张；`features.org` 默认关闭，ADR-0047）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `org_units` | id, workspace_id, external_id(工作区唯一,可空), name, parent_id, created_at, updated_at | 组织单元树，SCIM Groups 映射 |
| `org_unit_members` | id, workspace_id, org_unit_id, user_id, created_at；唯一键 `(org_unit_id, user_id)` | 组织单元成员 |
| `org_scim_tokens` | id, workspace_id, name, token_hash(唯一), token_prefix, enabled, created_by, created_at, last_used_at | SCIM Bearer 令牌（只存 SHA-256 哈希与前缀，明文仅创建时返回一次） |
| `org_policy_templates` | id, workspace_id, name, description, settings_json, created_by, created_at, updated_at | 组织级策略模板（白名单平台设置键值，一键应用到工作区） |

### 1.11 Agent 评测中心（`plugento-eval`，8 张；`features.eval` 默认关闭，ADR-0049 / ADR-0095 / ADR-0106）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `eval_datasets` | id, workspace_id, name, description, agent_profile_id, created_by, created_at, updated_at | 评测集，绑定被测 Agent |
| `eval_cases` | id, dataset_id, workspace_id, name, input_text, expected_text, match_mode(CONTAINS/EXACT/REGEX/NOT_CONTAINS/LLM_JUDGE), expected_tools_json, follow_ups_json, mock_responses_json, created_at | 评测用例（ADR-0095 扩匹配方式；ADR-0106 增期望工具集合、脚本化多轮用户消息与 mock 工具/HTTP 配置） |
| `eval_runs` | id, workspace_id, dataset_id, agent_profile_id, triggered_by, status(PENDING/RUNNING/COMPLETED/FAILED), total_cases, passed_cases, avg_latency_ms, p95_latency_ms, avg_ttft_ms, total_cost, tool_accuracy, avg_steps, redundant_calls, invalid_tool_rate, avg_first_success_step, error_message, created_at, started_at, finished_at | 评测运行汇总（0.0.2-rc.1 增 `p95_latency_ms/avg_ttft_ms/total_cost` 性能基准，ADR-0095；0.0.2-rc.2 增轨迹汇总 `tool_accuracy/avg_steps/redundant_calls/invalid_tool_rate/avg_first_success_step`，ADR-0106） |
| `eval_results` | id, run_id, case_id, case_name, input_text, expected_text, actual_text, passed, latency_ms, error_message, trajectory_json, created_at | 逐用例结果（临时会话在用例完成后删除；`trajectory_json` 存轨迹指标，ADR-0106） |
| `eval_annotations` | id, workspace_id, source_type(RUN/EVAL_RESULT/ONLINE_SAMPLE), source_id, run_id, title, input_text, actual_text, note, tags_json, status(OPEN/CLAIMED/RESOLVED/IGNORED), assignee_id, created_by, created_at, updated_at；索引 `(workspace_id, status)`、`(source_type, source_id)` | 坏例标注队列（eval 模块自有表，ADR-0095）：记录失败/低质量样本的标签、备注、认领人与处理状态；迁移 `V20270107000000__eval_v2.sql` |
| `eval_online_configs` | workspace_id(PK), enabled, sample_rate(0~100), rubric, updated_by, updated_at | 在线抽样评测工作区配置（eval 模块自有表，ADR-0106）：确定性抽样 `run_id % 100 < sample_rate`，脱敏后 LLM Judge，默认关闭 |
| `eval_online_samples` | id, workspace_id, run_id(唯一), session_id, agent_profile_id, status(PENDING/PASS/FAIL/ERROR), verdict, reason, input_text, output_text, prompt_tokens, completion_tokens, annotation_id, sampled_at, judged_at；唯一键 `(run_id)`，索引 `(workspace_id, status)`、`(workspace_id, sampled_at)` | 在线抽样样本（eval 模块自有表，ADR-0106）：`input_text/output_text` 为 PII 脱敏后文本；FAIL 自动创建 `source_type=ONLINE_SAMPLE` 的坏例标注 |
| `eval_experiments` | id, workspace_id, dataset_id, name, status(PENDING/RUNNING/COMPLETED/FAILED), variant_a_json, variant_b_json, run_a_id, run_b_id, total_cases, wins_a, wins_b, ties, win_rate_a, win_rate_b, cost_a, cost_b, cost_diff, error_message, created_by, created_at, started_at, finished_at；索引 `(workspace_id, id)`、`(dataset_id)` | A/B 实验（eval 模块自有表，ADR-0106）：同一评测集对比两个提示词/模型/Agent 版本，输出胜率（胜场/totalCases）与成本差（costA-costB） |
| `run_anomalies` | id, workspace_id, run_id, rule(FALSE_SUCCESS/MISSING_ENTITY_ARG/COST_DRIFT), severity(HIGH/WARN/INFO), summary, evidence_json, detected_at, updated_at；唯一键 `(run_id, rule)`，索引 `(workspace_id, detected_at)`、`(workspace_id, rule, detected_at)` | 运行异常巡检结果（业务库，ADR-0089）：重扫幂等并保留首次 `detected_at`，证据仅截断片段（单字段 ≤500 字、总 ≤4000），保留 90 天并按 `run_id` 清理孤儿；迁移 `V20270102000000__run_anomalies.sql` |
| `background_jobs` | id, workspace_id, job_type, name, idempotency_key, payload_json, status(PENDING/RUNNING/SUCCEEDED/FAILED/DEAD), attempts, max_attempts, last_error, next_retry_at, started_at, finished_at, created_at, updated_at；唯一键 `(workspace_id, idempotency_key)`，索引 `(workspace_id, status)`、`(status, next_retry_at)` | 统一后台任务中心通用台账（kernel 自有表，ADR-0091）：幂等入队、到期认领、指数退避重试（30s×2^(attempt-1) 上限 1h）、死信与手动重试；迁移 `V20270103000000__background_jobs.sql` |
| `guardrail_policies` | id, workspace_id, name, kind(KEYWORD/REGEX), pattern, action(BLOCK/REDACT), scope(INPUT/OUTPUT/TOOL/ALL), enabled, created_by, created_at, updated_at；索引 `(workspace_id)` | 安全护栏与 DLP 工作区策略（kernel 自有表，ADR-0092）：关键词/正则策略在输入、模型输出或工具输出上拦截或脱敏；迁移 `V20270104000000__guardrail_policies.sql` |
| `agentic_security_events` | id, workspace_id, event_type, asi(ASI01–ASI10), severity(LOW/MEDIUM/HIGH/CRITICAL), title, detail_json, run_id, session_id, agent_profile_id, status(OPEN/ACKED/RESOLVED), acked_by, acked_at, created_at；索引 `(workspace_id, created_at)`、`(workspace_id, asi)`、`(workspace_id, status)` | Agentic 安全事件中心（kernel 自有表，ADR-0103）：聚合护栏命中、注入检测、污点写确认、工具拒绝/未授权、工具变更、记忆投毒/复核与异常 Run；`detail_json` 不落原文；迁移 `V20270113000000__agentic_security.sql` |
| `agentic_tool_fingerprints` | id, workspace_id, tool_name, extension_id, trusted_fingerprint, trusted_description, trusted_schema, observed_fingerprint, observed_description, observed_schema, status(TRUSTED/CHANGED/REJECTED), detected_at, reviewed_by, reviewed_at, created_at, updated_at；唯一键 `(workspace_id, tool_name)`，索引 `(workspace_id, status)` | 插件/MCP 工具描述与 Schema 指纹基线与 rug-pull 复核（kernel 自有表，ADR-0103）：变更冻结调用等待管理员复核 |
| `agent_memory_reviews` | id, workspace_id, memory_id, change_type(CREATE/UPDATE), title, content, agent_profile_id, source, source_session_id, requested_by, state(PENDING/APPROVED/REJECTED), reviewed_by, reviewed_at, created_at, updated_at；索引 `(workspace_id, state)`、`(workspace_id, memory_id)` | 共享记忆变更复核队列（knowledge 模块自有表，ADR-0103）：开启记忆投毒防护后共享记忆新增/更新需管理员确认 |
| `model_prices` | id, workspace_id, model_pattern, input_price_per_m, output_price_per_m, cached_input_price_per_m, currency, enabled, created_at, updated_at；唯一键 `(workspace_id, model_pattern)` | 模型单价表（kernel，ADR-0093）：每百万 tokens 价格、支持末尾 `*` 通配符与币种，`ModelGatewayImpl` 逐次计价；迁移 `V20270105000000__cost_governance.sql` |
| `cost_budgets` | id, workspace_id, scope(WORKSPACE/AGENT/USER), target_id(0=工作区), period(DAILY/MONTHLY), limit_amount, enabled, created_by, created_at, updated_at；唯一键 `(workspace_id, scope, target_id, period)` | 成本预算（kernel，ADR-0093）：新建 Run 前 429 硬停 + 模型调用前工作区兜底，按服务器时区自然日/自然月统计已用成本 |

### 1.12 开放平台（`plugento-web`，5 张，ADR-0085）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `oauth_clients` | id, workspace_id, name, client_id(唯一), secret_prefix, secret_hash, scopes_json, enabled, created_by, last_used_at, created_at, updated_at；索引 `(workspace_id, id)` | OAuth2 客户端（client_credentials）：`client_id` 为 `plg_` 前缀，`clientSecret` 为 `ocs_` 前缀、库内只存 SHA-256 哈希与前 12 字符前缀，明文仅创建时返回一次；scope 为 `chat`/`sessions`/`workflows`/`knowledge`（默认 `chat`，不含 `admin`） |
| `oauth_access_tokens` | id, client_id, workspace_id, token_prefix, token_hash(唯一，SHA-256), scopes_json, delegation_json(可空，Token Exchange 委托记录), expires_at, revoked_at, last_used_at, created_at；索引 `(client_id)`、`(workspace_id, id)` | OAuth2 访问令牌 `oat_` 前缀，固定 3600 秒有效；只存哈希与前缀；删除客户端时清理，客户端停用即时拒绝；Token Exchange 签发的令牌记录 `delegation_json`（subject/actor/audience/scopes，ADR-0104） |
| `app_api_keys` | id, workspace_id, name, key_prefix, key_hash(SHA-256 唯一), agent_profile_id(可空), scopes_json, enabled, expires_at, last_used_at, created_by, created_at, updated_at；索引 `(workspace_id, id)` | 应用级 API Key `pak_` 前缀，明文仅创建时返回一次；可选绑定单个 Agent（创建会话/发起 Run 校验）；默认 365 天有效 |
| `embed_apps` | id, workspace_id, name, public_key(唯一), agent_profile_id, title, allowed_origins_json, enabled, created_by, created_at, updated_at；索引 `(workspace_id, id)` | 网页嵌入应用：`publicKey` 为 `emb_` 前缀（公开标识）；`allowed_origins_json` 为规范化来源白名单数组，空数组表示仅同源；绑定启用中的 Agent |
| `embed_conversations` | id, embed_app_id, workspace_id, visitor_id, session_id, created_at, updated_at；唯一键 `(embed_app_id, visitor_id)`、索引 `(session_id)` | 匿名访客到复用会话的映射（访客隔离）；删除嵌入应用时清理并尽力删除访客会话 |

### 1.13 Agent 身份与按次授权（`plugento-kernel`，3 张，0.0.2-rc.2，ADR-0104）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `agent_identities` | id, workspace_id, subject_type(AGENT/EXTERNAL_TOOL), subject_id, subject_name, kid(唯一), algorithm(ES256), public_key_jwk, private_key_enc, status(ACTIVE/RETIRED/REVOKED), created_at, rotated_at, retired_at, last_used_at；索引 `(workspace_id, subject_type, subject_id, status)` | 工作负载身份：ES256 密钥对，私钥 SecretBox 密文，公钥 JWK 经 `/.well-known/agent-jwks.json` 发布（ACTIVE + 保留期内 RETIRED；REVOKED 不发布）；`kid="agk_"+sha256(公钥) 前 24 位`；迁移 `V20270114000000__agent_identity.sql` |
| `agent_auth_policies` | id, workspace_id, name, tool_pattern, agent_profile_id(0=所有 Agent), enabled, created_by, created_at, updated_at；索引 `(workspace_id)` | 按次授权策略：`tool_pattern` 精确或 `*` 通配；命中且总开关 `agentIdentity.perCallEnabled` 开启时工具调用需逐次授权 |
| `agent_auth_proposals` | id, workspace_id, run_id, session_id, step_id, agent_profile_id, user_id, tool_name, operation_summary, arguments_hash(SHA-256), arguments_summary, status(PENDING/APPROVED/DENIED/EXPIRED/CONSUMED/CANCELLED), delegation_json, token_hash(可空，一次性令牌 SHA-256), token_prefix, token_expires_at, decided_by, decided_at, consumed_at, expires_at, created_at；索引 `(workspace_id, created_at)`、`(run_id, step_id)` | 按次授权提案与一次性令牌：参数摘要脱敏截断，令牌只存哈希与前缀；`delegation_json` 记录 人/会话/Agent/工具 委托链 |

### 1.14 A2A 双向互操作（`plugento-a2a`，2 张；`features.a2a` 默认关闭，ADR-0099）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `a2a_remote_agents` | id, workspace_id, name, description, agent_card_url, endpoint_url, protocol_binding, protocol_version, tenant, trust_level, auth_type, auth_header_name, auth_secret_enc, card_json, card_signed, signature_verified, enabled, last_error, last_checked_at, created_by, created_at, updated_at；索引 `idx_a2a_remote_agents_ws(workspace_id, id)` | 已登记远程 A2A Agent（入站）：拉取并校验 Agent Card（仅 HTTP+JSON 1.0 接口；带 `signatures` 时按 `jku` JWKS 验签 RS256/ES256），保存卡快照与选定接口 `endpoint_url`/`tenant`；`trust_level` = `verified`/`community`；`auth_type` = `NONE`/`BEARER`/`HEADER`（自定义头名 `auth_header_name`），凭据 `auth_secret_enc` 用 SecretBox 加密只写不回显；`card_signed`/`signature_verified`/`last_error`/`last_checked_at` 记录卡片签名与最近检查状态；迁移 `V20270109000000__a2a.sql` |
| `a2a_tasks` | id, workspace_id, task_id(唯一 UUID), context_id, message_id, target_type(AGENT/WORKFLOW), target_id, session_id, run_id, workflow_run_id, status(缓存 A2A TaskState), input_text, output_text, error_message, created_by, created_at, updated_at；唯一键 `uk_a2a_tasks_task_id(task_id)`、`uk_a2a_tasks_ws_message(workspace_id, message_id)`，索引 `idx_a2a_tasks_ws_creator_updated(workspace_id, created_by, updated_at, id)`、`idx_a2a_tasks_ws_context(workspace_id, context_id)` | 出站 A2A 任务（Task↔Run/工作流运行，ADR-0099）：`target_type=AGENT` 时 `session_id`+`run_id` 映射普通会话与 Run，`WORKFLOW` 时 `workflow_run_id` 映射工作流运行；`message_id` 为首条消息幂等键；`status` 缓存最近同步的 TaskState（读任务/列表/流时按底层运行实时刷新并回写，`updated_at` 作为状态时间戳排序）；`output_text` 缓存完成后的最终回答；`context_id` 标识会话上下文（同一用户+contextId+同一 Agent 复用会话）；`created_by` 用于任务按用户隔离；迁移 `V20270109000000__a2a.sql` |

`workflow_run_steps.remote_agent_id`（BIGINT NULL）：A2A Agent 步骤（`step_type=a2a`）引用的远程 Agent ID 快照（`workflow_definitions.steps_json` 与运行步骤视图同步返回 `remoteAgentId`）。

## 2. 实体关系

```
workspaces 1 ── N memberships N ── 1 users
users 1 ── N auth_sessions（会话，按 token_hash 查找）
workspaces 1 ── N llm_profiles / skills / agent_profiles / files / extension_installations / capability_bindings / agent_runtimes
agent_profiles 1 ── N sessions (agent_profile_id 可空→默认 Agent 回退)
agent_profiles.runtime_kind ──► agent_runtimes.runtime_key（非 NATIVE 时选择外部运行底座）
agent_runtimes 1 ── N agent_profiles (runtime_kind=runtime_key)
sessions 1 ── N messages
sessions 1 ── N sessions（parent_session_id，rc.4 分支协作 ADR-0054：子分支仍为独立会话）
sessions 1 ── N session_members N ── 1 users（rc.3 共享成员；Owner = sessions.user_id）
sessions 1 ── N runs ── N run_steps (旧) / trace_spans / trace_events / usage_records
runs.initiator_user_id ──► users.id（rc.3 Run 发起人，与 sessions.user_id 可不同）
extension_installations 1 ── N extension_install_versions / extension_configs
runs 1 ── 1 trace_runs；runs 1 ── N run_feedback；run_id 关联 audit_logs(target_type='run')
```

## 3. 状态机

### 3.1 Run 状态

`PENDING → RUNNING → COMPLETED | FAILED | CANCELLED`；同一会话已有未终态 Run 时，新 Run 以 `QUEUED` 入队（`QUEUED → RUNNING`），当前 Run 终态后内核按 id 顺序自动拉起下一条排队 Run（同会话单写者，多人同时发消息同样按到达顺序排队）；工具需要确认时 `RUNNING → WAITING_CONFIRMATION → RUNNING`（同意）或继续流程；取消/超时 → `CANCELLED`。Run 终态后不可再变更；取消接口幂等（rc.3 起 Participant 只能取消自己发起的 Run，Editor/Owner 可取消任意 Run；确认同理）。`COMPLETED` 只落最终文本；`FAILED`/`CANCELLED` 也会把已通过 `message.delta` 流出的部分回答作为 `ASSISTANT` 消息落库（`run_id` 指向该 Run），避免用户与下一轮上下文丢失。Run 的每个阶段同步追加 `session_events`（用户消息在 Run 真正开始时落库并从 `QUEUED_MESSAGE` 转为 `USER_MESSAGE`），`FAILED`/`CANCELLED` 记录对应 `NOTICE`；被移除会话成员发起的未终态 Run 会被取消并写 `NOTICE(kind=cancelled, reason=member-removed)`；后端启动恢复时把遗留 `PENDING/RUNNING/WAITING_CONFIRMATION` 标为 `FAILED/INTERRUPTED` 并写 `NOTICE(interrupted)`，遗留 `QUEUED` 重新调度（额度与发起人按 `initiator_user_id` 校验）。

### 3.1.1 会话成员角色（rc.3，ADR-0034）

- `OWNER`（`sessions.user_id`）→ `EDITOR` → `PARTICIPANT` → `VIEWER` 权限递减；判定收口在内核 `SessionAccess`。
- 非成员（含未被分享的 `ADMIN`）访问会话/会话内 Run/会话 SSE/会话文件/成员列表/纪要/引用一律 404；成员角色不足执行某操作返回 403（`AccessDeniedException`）。
- `CHAT_MESSAGE` 不进 Run 状态机；`POST /sessions/{id}/chat-messages` 直接写 `session_events` 并广播会话 SSE，不触发排队或模型调用。

### 3.2 步骤 / Span 状态

- `RUNNING` → `SUCCESS` / `FAILED` / `DENIED`（用户拒绝）/ `CANCELLED`；
- OTLP 映射状态：status code 1 → `SUCCESS`，2 → `FAILED`，0/其他 → `UNSET`；
- 采样：非 `SUCCESS` span 始终保留，健康成功 span 按 `trace_id` 哈希采样。

### 3.3 扩展与版本

- 本地目录插件启动扫描注册（`plugins/` + `install-dir`）；zip 安装先解压校验 manifest → 写入 `.versions/<id>/<safeVersion>-<millis>` 归档 → 覆盖运行目录 → 注册工具 → 更新 `extension_installations` → `extension_install_versions` clearActive + insert active。
- 回滚校验版本包位于 `.versions` 且 manifest id 匹配 → 覆盖运行目录 → 更新版本与 active 记录；禁止路径逃逸。
- 启停：`extension_installations.enabled` + `ToolRegistry.setEnabled`。

### 3.4 会话（`auth_sessions`）

登录生成 32 字节随机会话令牌并 `Set-Cookie`（HttpOnly/SameSite=Lax），数据库仅存 SHA-256 哈希；每次请求按哈希查会话：不存在/已吊销/超过 `expires_at`/`last_seen_at + sessionIdleTtl` 早于当前时间 → 401（空闲过期时补写 `revoked_at`），有效时每 60s 节流更新 `last_seen_at` 并实时加载成员角色。登出、删除成员时写 `revoked_at` 立即失效。旧版 `refresh_tokens` 表保留但不再写入。

### 3.5 外部 Agent 运行

运行底座非 `NATIVE` 的 Agent 所发起的 Run 复用相同状态机：`PENDING → RUNNING → COMPLETED | FAILED | CANCELLED`；`WAITING_CONFIRMATION` 不用于外部底座（ACP 权限请求按底座 `permission_mode` 自动答复，边界由 Docker 沙箱兜底）。取消/超时时终止外部进程树并 `docker rm -f` 容器。每个外部会话在宿主保留独立状态目录（挂载为容器 `/root`），底座自身的会话文件用于下次 Run 的 `session/load` 恢复；超时先发 ACP `session/cancel` 给 1.5s 落盘宽限再销毁，且终态事件在容器销毁后才上报，避免下一条排队 Run 与旧容器竞争状态目录。外部底座不可恢复时降级 prompt 由 `session_events` 按上下文预算（`ContextBudget`，默认 128k 窗口）重建，并记录 `NOTICE(reset)`；恢复成功记录 `NOTICE(resume)`。

### 3.6 保留与清理

| 数据 | 策略 |
| --- | --- |
| `trace_events` | 7 天后删除（`raw-retention-days`） |
| `trace_spans` | 7 天后清空 `request_summary/response_summary/attributes_json`；30 天后删除行（`span-retention-days`） |
| `trace_runs` | 90 天后删除（`run-retention-days`） |
| 清理调度 | 默认每 30 分钟执行一次（`cleanup-interval-minutes`） |
| `audit_logs` | `PLUGENTO_AUDIT_LOG_RETENTION_DAYS`（默认 0=不清理）>0 时由 `AuditLogRetentionScheduler` 定时删除过期行 |
| 业务 `runs/messages/files` 等 | 由业务删除接口或运维归档处理 |
| `session_members` | 随会话删除一并清理（应用层删除，不加外键以保持现有 schema 风格）；移除成员时即时删行 |
| `SessionEventHub` / `RunEventHub` / 工具已披露集 | 仅 JVM 内存态，进程重启清空；会话 SSE 断开时注销订阅；Run 终态/取消/删除/启动恢复时清理按 Run 暂存的内存（工具已披露集等） |

### 3.7 工作流运行状态（rc.4，ADR-0045）

- `workflow_runs.status`：`PENDING` → `RUNNING` →（`WAITING_APPROVAL` ↔ `RUNNING`）→ `COMPLETED` / `FAILED` / `CANCELLED`；任一未终态可 `CANCELLED`（同步取消进行中的子运行）。
- `workflow_run_steps.status`：`PENDING` → `RUNNING` → `COMPLETED` / `FAILED` / `CANCELLED`；审批步骤 `PENDING` → `WAITING_APPROVAL` → `COMPLETED`（通过）或 `REJECTED`（拒绝 / 超时自动拒绝，ADR-0074）；条件分支跳过的中间 `PENDING` 步骤置 `CANCELLED`（errorMessage=条件分支跳过，ADR-0051）。
- `workflow_run_steps.approval_json`（rc.5，ADR-0074）：审批步骤运行态 `{mode(ANY/ALL), approverUserIds, timeoutMinutes, pendingApproverUserIds, approvedUserIds, records:[{userId, action(APPROVE/REJECT/TRANSFER/TIMEOUT_REJECT), toUserId, comment, at}]}`；更新以 `status` + 旧 `approval_json` 为条件防并发覆盖。
- `workflow_run_steps.timeout_seconds` / `max_retries`（rc.5，ADR-0075）：Agent 步骤单次子运行超时（1~7200 秒，默认 1800）与失败重试次数（0~5，默认 0），`startRun` 从定义快照写入；`STALE_RUNNING_SECONDS` 改为 `7200 + 300` 秒。
- `workflow_definition_versions`（rc.5，ADR-0077）：工作流定义版本快照（`version_no` 在 workspace+workflow 内唯一；创建=1，更新/回滚追加 +1，保存 name/description/steps_json/enabled/created_by/created_at），供版本历史列表与回滚；删除工作流时同步删除。
- `workflow_runs.parent_run_id`（rc.5，ADR-0084）：子流程运行时指向父运行 ID（普通运行/子流程内的普通步骤为空），索引 `(workspace_id, parent_run_id)`；子运行可见于运行分页并返回 `parentRunId`；子流程防环与嵌套深度（最大 3 层）运行时沿该列回溯祖先运行。
- `workflow_run_steps.sub_steps_json`（rc.5，ADR-0084）：`parallel` 步骤运行态 `{onError(fail/continue), items:[{name, agentProfileId, prompt, status, sessionId, childRunId, output, errorMessage, startedAt, finishedAt}]}`，`startRun` 从定义初始化配置快照，执行中加锁同步更新；`RunStepView.subSteps` 返回。子步骤状态同步骤状态机（`PENDING/RUNNING/COMPLETED/FAILED/CANCELLED`），`fail` 策略失败则步骤/运行 `FAILED`，`continue` 策略失败项标注 `[子步骤名] 失败：...` 且步骤 `COMPLETED`（`errorMessage=部分子步骤失败：...`）。
- `workflow_run_steps.sub_workflow_id` / `input_template`（rc.5，ADR-0084）：`subflow` 步骤的目标工作流 ID 与输入模板快照；运行以 `child_run_id` 记录子工作流运行 ID，子运行 `COMPLETED` 取最后一个非条件已完成步骤输出作为步骤输出，`FAILED`/超时则父运行 `FAILED`，`CANCELLED` 则父运行 `CANCELLED`；超时/取消父运行同步取消子运行及其子运行。`parallel`/`subflow` 步骤 `timeout_seconds` 分别为每个子步骤超时与等待子运行超时（默认 1800，1~7200）。

### 3.8 Agent 治理（0.0.2-rc.2，ADR-0105）

- `agent_governance_change_requests.status`：`PENDING`（工作流运行进行中/等待审批）→ `APPROVED`（工作流运行 `COMPLETED` 后管理员显式应用，写入 `agent_governance_profiles`）或 `REJECTED`（管理员驳回并取消仍活动的工作流运行）；`PENDING` 行的实时审批状态来自 `workflow_runs.status`（`workflowRunStatus`），不单独落库。
- 自主等级（`agent_governance_profiles.autonomy_level`）：`READ_ONLY_AUTO` / `WRITE_CONFIRM` / `DUAL_CONFIRM`；工具调用确认状态仍沿用 Run 状态机 `RUNNING ↔ WAITING_CONFIRMATION`，双人确认在同一 `WAITING_CONFIRMATION` 内分两段 `confirmation.required`（`stage=1/2`）等待两位不同用户确认。

### 3.9 按次授权提案（`agent_auth_proposals.status`，ADR-0104）

- `PENDING` →（用户确认批准）`APPROVED` →（网关签发并消费一次性令牌）`CONSUMED`；`PENDING` →（用户拒绝）`DENIED`；`PENDING` →（超过 `expires_at` 未决）`EXPIRED`；`PENDING` →（Run 取消）`CANCELLED`。终态不可回退；`markDecided/markExpired/markCancelled/setToken/consume` 均以 `WHERE status=...` 原子条件更新，`consume` 额外要求 `token_hash` 一致、`consumed_at IS NULL`、`token_expires_at >= now`（同一令牌仅能成功消费一次）。
- 一次性授权令牌 `aat_<64 hex>` 有效期 120 秒；`token_hash = SHA-256(token)`，`token_prefix` 为前 12 字符；令牌明文只存在于网关调用内存中。

## 4. 迁移规则

- 现状（rc.5 已发布；ADR-0063 / ADR-0087）：支持 MySQL 8（默认 `mysql`）与 PostgreSQL 16（`postgres`）双方言，由 `PLUGENTO_DB_DIALECT`（`plugento.db.dialect`）选择；活跃迁移按方言分目录：`backend/plugento-app/src/main/resources/db/migration/mysql/` 与 `.../postgres/`，均为 `V20261227000000__baseline_rc4.sql` 基线 + rc.5 的 11 个增量（`V20261231100000`~`V20270101040000`），**两方言活跃版本集合完全一致（26 个版本：`baseline_rc4` + rc.5 11 个增量 + 0.0.2-rc.1 增量 7 个 + 0.0.2-rc.2 增量 7 个（`V20270109000000__a2a.sql`、`V20270111000000__mcp_apps_ag_ui.sql`、`V20270112000000__skills_registry.sql`、`V20270113000000__agentic_security.sql`、`V20270114000000__agent_identity.sql`、`V20270115000000__governance_center.sql`、`V20270116000000__eval_v3.sql`），基线与增量合计等价 111 张表）**；文件名使用 14 位时间戳 `VyyyyMMddHHmmss__desc.sql`（`MigrationVersionFormatTest` 按方言扫描活跃目录与 `archive/rc.N/<方言>` 并校验跨方言版本集合一致；`PostgresMigrationDialectTest` 校验 PG 无 MySQL 专有语法、两侧表/列集合一致、索引/约束名唯一且 ≤63 字符）。
- 已应用迁移禁止修改，只能新增增量迁移；`ALTER TABLE` 需兼容已有生产数据。
- **按 RC 归档**（[ADR-0063](../adr/ADR-0063-multi-database-and-rc-migration-archive.md)；rc.1~rc.3 回溯归档已落地 2026-12-29，后续 RC 沿用）：
  - 目录：`db/archive/rc.N/<dialect>/` 存放该 RC 新增的原始增量迁移（只读留档，不在 Flyway locations 内）；`db/migration/<dialect>/` 为 Flyway 活跃位置，只保留「最近已归档 RC 的全量基线 `V<ts>__baseline_rcN.sql` + 当前未发布 RC 的增量」。
  - 归档滞后一个 RC：发布 rc.N 时把截至 rc.N-1 的增量合并为 `baseline_rc(N-1)` 并把 rc.N-1 及更早的原始增量移入 `archive/`；rc.N 自己的增量留在活跃链（rc.N-1 老库升级时要执行）。
  - 基线版本号取在「rc.N-1 最后一个增量版本」与「rc.N 第一个增量版本」之间（如 `baseline_rc3 = V20261224000000`，位于 rc.2 末尾 `20261223160000` 与 rc.3 首个 `20261224100000` 之间）：新装按序执行基线 + 后续增量；已在 rc.N-1 的库把基线判为 out-of-order 忽略（`spring.flyway.ignore-migration-patterns: "*:missing, *:ignored"`），被归档的旧增量按 missing 忽略，只执行 rc.N 增量；跨 RC 跳级会被基线执行失败拦截。
  - 升级政策：逐 RC 升级，不支持跨 RC 跳级。
  - 冻结与生成：已发布 RC 的归档文件与基线内容只读不改；基线由该方言迁移链在空库执行后 dump 生成，归档时校验「重放归档增量 == 只跑基线」。
  - 回溯（已落地）：rc.1~rc.3 共 30 个迁移归档到 `db/archive/rc.{1,2,3}/mysql/`，合并生成 `db/migration/mysql/V20261224000000__baseline_rc3.sql`（53 张表），由 `scripts/archive-rc.sh generate/verify` 生成并校验；rc.4 的 8 个增量于 2026-12-30 归档到 `db/archive/rc.4/mysql/`（PG 同名增量同步归档到 `db/archive/rc.4/postgres/` 留档），生成 `V20261227000000__baseline_rc4.sql`（MySQL 由 `archive-rc.sh generate/verify` 生成并校验，PostgreSQL 在 PG 16.2 上重放导出并校验，均 75 张表），旧 `baseline_rc3` 已从活跃目录移除；活跃链为 `baseline_rc4` + rc.5 11 个增量。`db/devdata` 种子版本挪到 `V20261231000000__seed_dev.sql`（在基线之后，幂等 `INSERT IGNORE`），dev/test profile 去掉 `out-of-order` 并忽略 `*:missing` / `*:ignored`。**rc.5 增量版本约束**：加载 devdata 的共享测试库 / 本地 dev 库历史最大版本为 `20261231000000`，因此 rc.5 活跃迁移时间戳必须大于 `20261231000000`（如 `V20261231100000__knowledge_org_p0.sql`），否则会被 Flyway 判定已最新而跳过；生产不加载 devdata，不受影响。
- **多数据库方言**（[ADR-0063](../adr/ADR-0063-multi-database-and-rc-migration-archive.md) / [ADR-0087](../adr/ADR-0087-postgres-dialect-and-database-support-matrix.md)，PostgreSQL 于 2026-12-30 落地，信创库复用待烟测）：按方言族分档（MySQL 系 / PostgreSQL 系复用 / 达梦等 Oracle 系另立第三方言）；`PLUGENTO_DB_DIALECT=mysql|postgres`（默认 `mysql`，启动校验非法值）决定 Flyway 迁移目录 `db/migration/<dialect>`、devdata 种子目录 `db/devdata/<dialect>` 与 MyBatis `databaseId`（`DatabaseDialectConfiguration` 注册 `DatabaseIdProvider`，不按 productName 猜）；方言差异 SQL 用 MyBatis 可重复注解 `databaseId="mysql"` / `databaseId="postgres"` 分叉（`ON DUPLICATE KEY UPDATE`→`ON CONFLICT ... DO UPDATE`、`INSERT IGNORE`→`ON CONFLICT DO NOTHING`、`JSON_OVERLAPS`/`JSON_CONTAINS`→`JSONB @>`、`MATCH ... AGAINST`→子串匹配、`<=>`→`IS NOT DISTINCT FROM`、多表 DELETE、`IF()`、`LOCATE`→`POSITION(LOWER...)`、布尔字面量 `TRUE/FALSE`、`TraceStoreWriter` 原生 JDBC 同理分叉；清单见 ADR-0087 §3）。PG 差异：`AUTO_INCREMENT`→`GENERATED BY DEFAULT AS IDENTITY`、`DATETIME(3)`→`TIMESTAMP(3)`、Java 布尔语义的 `TINYINT`→`BOOLEAN`、其余 `TINYINT`→`SMALLINT`、`JSON`→`JSON`（保留文本，不用 JSONB）、`LONGBLOB`→`BYTEA`、`FULLTEXT ngram` 索引不建（检索降级为 `POSITION(LOWER(...))` 子串匹配，中文召回限制见 ADR-0087 §4）；PG JDBC URL 必须带 `stringtype=unspecified` 与 `options=-c TimeZone=UTC`。已有 MySQL 基线文件不因加 PG 而修改；PG 侧文件为一次性逐表翻译的静态迁移，后续由 PG 链路独立演进。rc.4 归档已于 2026-12-30 执行（两方言活跃链收敛为 `baseline_rc4` + rc.5 11 个增量），详见 ADR-0087 §6。
- 当前迁移（活跃链：`baseline_rc4` + rc.5 的 11 个增量 + 0.0.2-rc.1 的 7 个增量 + 0.0.2-rc.2 的 `V20270114000000__agent_identity.sql`（ADR-0104：`agent_identities`/`agent_auth_policies`/`agent_auth_proposals` 与 `oauth_access_tokens.delegation_json`）；历史线性链 38 个已归档——rc.1 13 个、rc.2 累计 25 个、rc.3 累计 30 个、rc.4 累计 38 个，其中 rc.4 增量 31~38 于 2026-12-30 移入 `archive/rc.4/`；下列 31~38 保留原始记录，47~49 为后续新增的 rc.5 增量）：
  1. `V20261218161000__init_schema.sql` — 19 张基础表
  2. `V20261218180000__audit_logs.sql` — `audit_logs`
  3. `V20261219120000__agent_market.sql` — `agent_profiles.category`
  4. `V20261219160000__agent_icon.sql` — `agent_profiles.icon` 放宽到 VARCHAR(255)
  5. `V20261219180000__audit_details.sql` — `audit_logs.request_json/changes_json`
  6. `V20261219200000__trace_store.sql` — `trace_runs/trace_spans/trace_events`
  7. `V20261219213000__external_agents.sql` — `agent_runtimes`；`sessions`/`runs` 增加 `agent_kind`、`external_runtime_id`
  8. `V20261219220000__agent_runtime_kind.sql` — `agent_profiles.runtime_kind`（默认 `NATIVE`）
  9. `V20261219230000__widen_agent_kind.sql` — `sessions.agent_kind`/`runs.agent_kind` 放宽到 VARCHAR(64)
  10. `V20261219240000__llm_context_window.sql` — `llm_profiles.context_window`
  11. `V20261219250000__auth_sessions.sql` — `auth_sessions`（服务端不透明会话）
  12. `V20261221100000__agent_plugin_keys.sql` — `agent_profiles.plugin_keys_json`
  13. `V20261221150000__scheduled_tasks.sql` — `scheduled_tasks`
  14. `V20261221160000__webhook_triggers.sql` — `webhook_triggers`
  15. `V20261222120000__enterprise_sso.sql` — `sso_providers` / `external_identities` / `sso_login_states`
  16. `V20261222130000__wecom_channel.sql` — 企业微信渠道表
  17. `V20261222140000__knowledge.sql` — 知识库 / 文档 / 分块 / 引用 / Embedding 配置
  18. `V20261222150000__memory.sql` — 会话摘要与长期记忆
  19. `V20261222160000__agent_knowledge_and_webhook_limit.sql` — `agent_profiles.knowledge_base_keys_json`、`webhook_triggers.rate_limit_per_minute`
  20. `V20261222180000__external_agent_sessions.sql` — `external_agent_sessions`
  21. `V20261222190000__session_events.sql` — `session_events`、`sessions.context_clear_message_id`
  22. `V20261222210000__run_feedback.sql` — `run_feedback`
  23. `V20261223120000__extension_runtime_isolation.sql` — `extension_runtime_settings`、`extension_global_configs`
  24. `V20261223150000__agent_token_quota.sql` — `agent_profiles.token_quota_m`（随后即被 ADR-0033 迁移 DROP）
  25. `V20261223160000__agent_multi_window_token_quotas.sql` — `agent_token_quotas`，并 DROP `agent_profiles.token_quota_m`
  26. `V20261224100000__session_collaboration.sql` — rc.3（ADR-0034，已落地）新建 `session_members`；`runs` 加 `initiator_user_id`（回填 `sessions.user_id`）并加索引 `(session_id, initiator_user_id)` 与 `(initiator_user_id)`；`sessions` 加 `chat_heard_event_id`（ADR-0034）。渐进披露（ADR-0035）只读写 `workspace_settings` 白名单与内存态，**不需要数据库迁移**。
  27. `V20261224190000__notifications.sql` — rc.3 站内通知中心 `notifications`（消息撤回/编辑复用 `session_events` payload）
  28. `V20261224200000__share_links_and_acl.sql` — rc.3 免登录分享链接 `session_share_links` 与通用 ACL `acl_entries`
  29. `V20261224210000__knowledge_phase3.sql` — rc.3 知识库 Phase 3：企业文档源 `knowledge_sources` 等
  30. `V20261224220000__html_widgets.sql` — rc.3 交互式沙箱 HTML 产物 `html_widgets`
  31. `V20261227120000__workflow_orchestration.sql` — rc.4 多 Agent 工作流编排 `workflow_definitions` / `workflow_runs` / `workflow_run_steps`（ADR-0045）
  32. `V20261228090000__rc4_extended_modules.sql` — rc.4 扩展模块：钉钉/飞书 IM 渠道、组织治理/SCIM、知识库外部连接器密钥、Agent 评测、工作流条件步骤
  33. `V20261228170000__session_branches.sql` — rc.4 会话分支协作（ADR-0054）：主线/分支字段
  34. `V20261228180000__branch_quota_and_workflow_source.sql` — rc.4 分支配额、工作流来源主线自动建分支（ADR-0055）
  35. `V20261228200000__agent_avatar_style.sql` — `agent_profiles.avatar_style_json`（动效头像外观，ADR-0056）
  36. `V20261228230000__audit_log_target_index.sql` — `audit_logs (workspace_id, target_type, target_id)` 索引
  37. `V20261229100000__prompt_template_library.sql` — `prompt_templates`、`prompt_template_versions`；`agent_profiles` / `scheduled_tasks` / `webhook_triggers` 增加 `prompt_template_id`、`prompt_version_no`、`prompt_variables_json`（提示词模板库，ADR-0060）
  38. `V20261229120000__knowledge_v2.sql` — 知识库 v2（ADR-0061）：父段/结构锚点、来源身份、同步记录、检索日志、评测集与访问令牌
  39. `V20261231100000__knowledge_org_p0.sql` — rc.5 知识组织层 P0（ADR-0064）：`knowledge_chunks.index_text` + ngram FULLTEXT、`knowledge_documents.summary/toc_json`、`knowledge_chunk_revisions`、`knowledge_api_tokens.tools_json/rate_limit_per_minute`
  40. `V20261231120000__knowledge_wiki.sql` — rc.5 知识库 Wiki（ADR-0065）：`knowledge_wiki_pages`、`knowledge_wiki_page_revisions`
  41. `V20261231140000__personal_access_tokens.sql` — rc.5 个人访问令牌（ADR-0068）：`personal_access_tokens`
  42. `V20261231160000__outbound_webhooks.sql` — rc.5 出站 Webhook（ADR-0070）：`outbound_webhooks`、`outbound_webhook_deliveries`
  43. `V20261231180000__workflow_approval_state.sql` — rc.5 HITL 审批节点增强（ADR-0074）：`workflow_run_steps.approval_json`
  44. `V20261231200000__workflow_step_retry_timeout.sql` — rc.5 工作流 2.0 步骤级超时与重试（ADR-0075）：`workflow_run_steps.timeout_seconds`/`max_retries`
  45. `V20261231220000__workflow_versions.sql` — rc.5 工作流 2.0 版本历史（ADR-0077）：`workflow_definition_versions`
  46. `V20261231240000__scheduled_task_push.sql` — rc.5 主动推送（ADR-0081）：`scheduled_tasks` 推送配置列与 `push_deliveries`
47. `V20270101000000__workflow_parallel_subflow.sql` — rc.5 工作流 2.0 并行与子流程（ADR-0084）：`workflow_runs.parent_run_id` + 索引 `(workspace_id, parent_run_id)`；`workflow_run_steps.sub_steps_json`/`sub_workflow_id`/`input_template`
48. `V20270101020000__open_platform.sql` — rc.5 开放平台（ADR-0085）：`oauth_clients`、`oauth_access_tokens`、`app_api_keys`、`embed_apps`、`embed_conversations`
49. `V20270101040000__group_chat_email_cards_approval.sql` — rc.5 多渠道群聊、邮件推送、消息卡片与审批推送/超时升级（ADR-0086）：`im_group_sessions`；`im_confirmations`/`channel_confirmations` 加 `conversation_id`；`wecom_channels` 加 `config_json`；`push_deliveries` 加来源过滤索引
- 测试 profile 加载 `db/devdata/<dialect>`（workspace 1 + admin 种子账号；MySQL 版 `INSERT IGNORE`，PostgreSQL 版 `ON CONFLICT DO NOTHING` 并在显式 ID 后 `setval` 对齐 IDENTITY 序列）；生产不加载 devdata，由部署脚本初始化管理员。
- Trace 库 MVP 默认与业务库同实例、独立 Hikari 连接池；若配置独立 `PLUGENTO_TRACE_DB_URL`，需在目标库执行同等 trace 表迁移。
54. `V20270106000000__performance_ttft.sql` — 0.0.2-rc.1 性能可观测（ADR-0094）：`usage_records.ttft_ms`
55. `V20270107000000__eval_v2.sql` — 0.0.2-rc.1 评测中心 2.0（ADR-0095）：`eval_runs` 增 `p95_latency_ms`/`avg_ttft_ms`/`total_cost`；新建 `eval_annotations`
56. `V20270108000000__agent_versions.sql` — 0.0.2-rc.1 Agent 版本化与发布门禁（ADR-0096）：`agent_profiles` 增 `published_version_no`/`canary_version_no`/`canary_percent`；新建 `agent_profile_versions`
57. `V20270109000000__a2a.sql` — 0.0.2-rc.2 A2A v1.0 双向互操作（ADR-0099）：新建 `a2a_remote_agents`、`a2a_tasks`；`workflow_run_steps` 增 `remote_agent_id`
58. `V20270111000000__mcp_apps_ag_ui.sql` — 0.0.2-rc.2 MCP Apps 与 AG-UI/A2UI（ADR-0101）：`html_widgets` 增 `kind`/`source_ref`/`source_uri`/`payload_json`；新建 `mcp_ui_resources`、`mcp_ui_contexts`
59. `V20270112000000__skills_registry.sql` — 0.0.2-rc.2 Agent Skills 与 MCP Registry（ADR-0102）：`skills` 增 `source`/`trust_level`/`license`/`compatibility`/`metadata_json`/`allowed_tools`/`content_hash`，`description` 放宽到 1024
60. `V20270113000000__agentic_security.sql` — 0.0.2-rc.2 Agentic 安全 2.0（ADR-0103）：新建 `agentic_security_events`、`agentic_tool_fingerprints`、`agent_memory_reviews`；`agent_memories` 增 `source`
61. `V20270114000000__agent_identity.sql` — 0.0.2-rc.2 Agent 身份与按次授权（ADR-0104）：新建 `agent_identities`、`agent_auth_policies`、`agent_auth_proposals`；`oauth_access_tokens` 增 `delegation_json`
62. `V20270115000000__governance_center.sql` — 0.0.2-rc.2 Agent 治理中心（ADR-0105）：新建 `agent_governance_profiles`、`agent_governance_change_requests`
63. `V20270116000000__eval_v3.sql` — 0.0.2-rc.2 评测中心 3.0（ADR-0106）：`eval_cases` 增 `expected_tools_json`/`follow_ups_json`/`mock_responses_json`；`eval_results` 增 `trajectory_json`；`eval_runs` 增 `tool_accuracy`/`avg_steps`/`redundant_calls`/`invalid_tool_rate`/`avg_first_success_step`；新建 `eval_online_configs`、`eval_online_samples`、`eval_experiments`

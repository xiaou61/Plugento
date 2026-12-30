# Plugento 0.0.1-rc.5

Plugento **0.0.1-rc.5** 是 `0.0.1` 正式版前的最后一个候选版本（功能冻结 + 生产就绪）：在 rc.4 的微内核 + 14 槽位、多 Agent、工作流编排、知识库 v2、企业接入与双 Go 网关之上，新增工作流 2.0（并行/子流程/画布/回放）、开放平台（PAT / 出站 Webhook / OpenAPI 与 CLI / 应用包与签名 / OAuth2 应用 / 应用级 API Key / 网页嵌入）、多渠道群聊与审批推送闭环（企微/钉钉/飞书群聊 @机器人、邮件 SMTP 推送、统一消息卡片、审批推送与渠道内回调、超时升级、成员端待审批页）、ACL 组织单元主体 / 权限治理页 / 审计日志导出、知识组织层 P0 与 Wiki / 文档级 ACL、PostgreSQL 多数据库方言，以及单后端实例部署承诺、SLO v1、升级/备份/恢复 runbook、契约弃用手册与 0.0.1 发布检查表。

## 本版本亮点

### 工作流 2.0 与可视化编排（#115，ADR-0074 / 0075 / 0077 / 0084）

- **并行步骤 `parallel`**：一个步骤内 1~8 个子步骤用虚拟线程并发执行（每个子步骤复用 agent 步骤的会话/子 Run 机制），支持 `onError: fail | continue` 失败策略；子步骤状态/输出/子会话/子运行号持久化在 `workflow_run_steps.sub_steps_json`，聚合输出供后续步骤 `{{previous}}`。
- **子流程步骤 `subflow`**：引用同工作区工作流与输入模板，创建子 Run 并等待终态（超时用步骤 `timeoutSeconds`，默认 1800）；`workflow_runs.parent_run_id` 记录父子归属；自引用/环/嵌套深度 >3 拒绝。
- **内置模板**：`GET /api/v1/workflow-templates` 返回 3 个模板（并行调研、审批后发布、子流程示例），登录成员可用。
- **步骤超时/重试与版本**：Agent 步骤级 `timeoutSeconds`（1~7200，默认 1800）与 `maxRetries`（0~5）；定义版本历史追加式快照（创建/更新/回滚各 +1）与只读 dry-run 试运行（不建会话/不调模型/不落库）。
- **人工审批节点增强（ADR-0074）**：或签（ANY）/会签（ALL）、指定审批人、审批意见、转交、超时自动拒绝（`expireOverdueApprovals`）；成员端 `/api/v1/workflow-approvals/**` 审批接口与管理端审批操作。
- **管理端画布与回放**：工作流页新增模板面板、「从模板新建」、版本历史抽屉（回滚 / dry-run）与「画布编排 / 画布回放」视图——绝对定位节点 + SVG 连线（条件分支按 `trueStep/falseStep`），节点可拖拽、画布缩放平移、点击节点配置步骤；回放按 Run 步骤状态着色并查看输出/错误/审批/子运行号（节点布局仅前端保存，不新增服务端列）。
- 迁移 `V20270101000000__workflow_parallel_subflow.sql`；集成测试 `WorkflowV2IntegrationTest`（4 用例）。

### 开放平台与应用发布（#116，ADR-0068 / 0070 / 0082 / 0085）

- **个人访问令牌 PAT（ADR-0068）**：`/api/v1/pats` 创建/吊销，`pat_` Bearer 鉴权与 `read`/`write` scope，只存哈希与前缀。
- **出站 Webhook（ADR-0070）**：工作区级订阅 `run.completed` / `run.failed` / `run.cancelled` 等事件，`X-Plugento-Signature` HMAC-SHA256 签名、30/60/120/240 秒退避重试最多 5 次、失败记录；`OutboundUrlGuard` 做 SSRF 校验（默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA，`PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE` 可放行）。
- **OpenAPI 与 CLI（ADR-0067）**：`spec/api/openapi.yaml`（OpenAPI 3.0.3，稳定对外子集，本版本补充 rc.5 新接口说明）；零依赖 CLI `scripts/cli/plugento-cli.mjs` 支持「触发 Run → 轮询/SSE → 取结果」。
- **应用包导出/导入（ADR-0082）**：`plugento.app-package` v1 打包 Agent + 提示词模板 + 引用该 Agent 的工作流，可移植 JSON 导入重建；rc.5 扩展导出技能定义与知识库绑定引用，并新增可选 HMAC-SHA256 签名（`PLUGENTO_APP_PACKAGE_SIGNING_KEY`，篡改拒绝、旧包兼容）。
- **OAuth2 应用（client_credentials，ADR-0085）**：`oauth_clients` / `oauth_access_tokens`，管理接口 `/api/v1/admin/oauth-clients`（创建一次性返回 `clientSecret`，其余只显示前缀），`POST /api/v1/oauth/token` 兑换 `oat_` access token；`AuthFilter` 支持 Bearer 并按 scope 做路径授权（不可分配 `admin`、未知路径拒绝、可收窄）。
- **应用级 API Key**：`app_api_keys`，`/api/v1/admin/api-keys` 管理（一次性返回 `pak_` 明文），支持 `X-API-Key` 与 `Authorization: Bearer`，可选绑定 `agentProfileId` 限制会话/Run 范围。
- **网页嵌入（Chat SDK）**：`embed_apps` / `embed_conversations`，管理接口 `/api/v1/admin/embed-apps`；公开端点 `GET /api/v1/public/embed/{publicKey}/config|widget.js|page` 与 `POST /messages`（同步回复、访客会话复用与隔离、Origin 白名单与同源校验、访客限流、`AuthFilter` 白名单与 CORS 单独放行）；`docs/embed-example.html` 嵌入示例页。
- 管理端「企业接入」页新增 OAuth 应用、应用级 API Key、网页嵌入应用三个管理区块；迁移 `V20270101020000__open_platform.sql`；集成测试 `OpenPlatformIntegrationTest`（4 用例）与相关单测。

### 多渠道群聊、邮件推送与审批闭环（#119 / #118，ADR-0069 / 0071 / 0081 / 0086）

- **群聊机器人**：企业微信 / 钉钉 / 飞书群聊 @机器人触发 Run 并回复到群；按 `(channel_type, channel_key, conversation_id)` 映射 `im_group_sessions` 确定性会话与 owner 身份；入站消息按 messageId 去重（`im_inbound_messages` / `channel_inbound_messages`）；`GroupRateLimiter` 按群每分钟限流（`PLUGENTO_CHANNELS_GROUP_RATE_LIMIT_PER_MINUTE` 默认 20，管理端系统设置 `channels.groupRateLimitPerMinute` 可覆盖）；群内确认/澄清仅接受原触发者或管理员。
- **邮件 SMTP 推送通道**：`channelType=email`（target 为邮箱），`EmailSender` / `SmtpEmailSender` 读取 `PLUGENTO_SMTP_HOST/PORT/USERNAME/PASSWORD/FROM/STARTTLS`；未配置 `PLUGENTO_SMTP_HOST` 时投递记录 FAILED 并给出明确 lastError；定时任务推送配置与管理端页面支持 email。
- **主动推送与投递记录（ADR-0081）**：定时任务结果推送到企微/钉钉/飞书/邮件（`push_deliveries` 记录，`PLUGENTO_PUSH_MAX_ATTEMPTS` / `PLUGENTO_PUSH_RETRY_DELAY_MS` 控制重试）；管理端「推送记录」抽屉支持按 `sourceType/sourceId` 过滤与行内手动重投（`POST /api/v1/admin/push-deliveries/{id}/retry`，审计 `push-delivery.retry`）。
- **统一消息卡片**：`ChannelCard` 抽象 + 飞书/钉钉卡片渲染器（`FeishuCardRenderer` / `DingTalkCardRenderer`），不支持的渠道退化为文本 + 回复指令；回调沿用验签/解密/去重/限流。
- **审批推送、渠道内回调与超时升级**：审批步骤进入 WAITING_APPROVAL 时 `WorkflowApprovalNotifier` 按审批人渠道身份推送待审批通知（`notifyOnCreate` / `notifyChannel` 可配，默认开启，推送失败不影响审批主流程）；IM 渠道内回复「同意 `<runId>` [意见] / 拒绝 `<runId>` [意见] / 转交 `<runId>` `<toUserId>`」经 `ApprovalCommand` 调 `WorkflowApi.decideStep` / `transferStep`（按发送者身份鉴权）；审批步骤新增 `escalateUserIds` + `escalateBeforeMinutes`（需配合 `timeoutMinutes` 且提前分钟数小于超时）：超时前向升级对象提醒，超时自动拒绝时通知升级对象。
- **成员端「我的待审批」页**：工作台新增 `/approvals` 路由（顶栏「待审批」入口），展示待我审批运行（工作流名、步骤、或签/会签、超时、审批记录），支持「通过 / 拒绝」（意见 ≤500 字）与「转交」。
- **ACL 与审计（ADR-0069 / 0071）**：`acl_entries` 主体支持 `USER` / `ROLE` / `ORG`（组织单元成员继承直属单元与全部上级单元，DENY 优先，ADMIN 恒放行，组织单元删除联动清理）；`GET /api/v1/acl/entries` 统一查询与 `GET /api/v1/acl/{type}/{id}/check` 有效权限判定；管理端「组织管理 → 权限治理」页（条目筛选/授予/撤销/权限判定）；审计日志合规导出 `GET /api/v1/admin/audit-logs/export?format=xlsx|csv|json`（默认 XLSX，敏感字段脱敏口径不变）。
- 迁移 `V20270101040000__group_chat_email_cards_approval.sql`；集成测试 `GroupChatIntegrationTest`、`EmailPushIntegrationTest`、`WorkflowApprovalChannelIntegrationTest` 与 `AclGovernanceIntegrationTest`、`AuditExportIntegrationTest`、`WorkflowApprovalIntegrationTest`。

### 知识组织层 P0 与 Wiki（#117，ADR-0064 / 0065）

- **知识组织层 P0**：分块修订历史与回滚（`knowledge_chunk_revisions`，保存自动快照当前内容）、检索标签过滤、知识库访问令牌工具范围与限流（`knowledge_api_tokens`）、MCP 工具面（`knowledge_search` / `knowledge_fetch`）。
- **Wiki 与文档级 ACL**：从 READY 文档编译/更新 `knowledge_wiki_pages`（含修订历史与回滚）；文档级 ACL 复用通用 `/api/v1/acl/knowledge_document/{documentId}`（可在「权限治理」页管理）。

### 多数据库：PostgreSQL 方言与 CI 验证（#110，ADR-0063 / 0087）

- **方言开关**：`PLUGENTO_DB_DIALECT=mysql|postgres`（默认 `mysql`），决定 Flyway `db/migration/<dialect>` 与 `db/devdata/<dialect>`，`DatabaseDialectConfiguration` 的 `DatabaseIdProvider` 显式返回方言（不依赖 JDBC `productName`，便于信创兼容模式）。
- **PostgreSQL 等价迁移链**：`db/migration/postgres/` 与 MySQL 同名同版本（20 个活跃迁移文件，最终等价 89 张表，含 rc.5 全部增量）；`MigrationVersionFormatTest` 校验两方言活跃版本集合一致，`PostgresMigrationDialectTest` 校验无 MySQL 专有语法、表/列集合一致、标识符唯一且 ≤63 字符。
- **MyBatis 方言分叉**：`ON DUPLICATE KEY UPDATE` → `ON CONFLICT DO UPDATE`、`INSERT IGNORE` → `ON CONFLICT DO NOTHING`、`JSON_OVERLAPS` → JSON 运算符、知识库 ngram 全文检索 → PostgreSQL 大小写不敏感子串匹配降级（不依赖 `pg_trgm` 扩展，向量检索不受影响）；`DialectMapperStatementTest` 纯内存断言两种 `databaseId` 下选中正确 SQL。
- **CI**：新增 `backend-postgres` job（postgres:16 service）运行 `PostgresSmokeIntegrationTest`、`MigrationVersionFormatTest`、`PostgresMigrationDialectTest`；MySQL `backend` job 保持不变。
- **信创适配**：人大金仓 KingbaseES / openGauss 按 PostgreSQL 兼容模式复用 `postgres` 方言与驱动替换注意事项，**尚未在真实信创库烟测**（见 ADR-0087 支持矩阵）。

### 运维、QA、契约冻结与体验（#111 / #112 / #113，ADR-0066 / 0067 / 0072 / 0073 / 0078）

- **统一工具类 `Utils`（ADR-0073）**：合并原 Texts / Numbers / Digests / Errors / Json / TokenEstimates 等到 `io.github.xiaou61.plugento.common.util.Utils`（81 个文件重构）。
- **部署与运维**：单后端实例部署承诺与 `StartupConfigValidator` 拓扑提示（ADR-0072）；启动配置校验（缺 `PLUGENTO_SECRET_KEY`/数据库不可达 fail-fast）、`/actuator/health` 探针与 `PLUGENTO_SHUTDOWN_TIMEOUT` 优雅停机（ADR-0066）；升级/备份/恢复/回滚 runbook 与演练记录模板；SLO v1 与发版前 E2E 固定流程（ADR-0078）。
- **QA 工件**：`frontend/e2e/` 新增 `chat-flow.spec.ts`（登录 → 会话 → 流式回复 → 工具确认 → 产物 → 删除会话）、`admin-smoke.spec.ts`、`workflow-approval.spec.ts`、`helpers.ts`；`scripts/loadtest/k6-chat-flow.js` 扩展核心链路场景并新增 `scripts/loadtest/README.md`、`report-template.md`、`reports/README.md`；`spec/operations/external-acceptance-rc5.md` 记录 OIDC / 企微 / 钉钉飞书 / ACP / OpenSandbox 本地模拟覆盖范围与真环境待验收步骤。
- **契约与安全**：契约冻结与弃用政策（ADR-0067）+ 可执行操作手册 `spec/api/deprecation-policy.md`；`security-scan.yml`（PR 依赖变更 dependency-review；每周/手动 `pnpm audit --prod` 仅记录、`govulncheck`）；`spec/operations/release-checklist-0.0.1.md` 0.0.1 正式版发布检查表。

### 管理端工作台与文档

- 管理端新增「权限治理」页（组织管理分组）、「企业接入」开放平台区块、定时任务页 email 推送选项与推送记录抽屉（过滤/重试）、工作流页模板面板/版本抽屉/画布编排与回放。
- 工作台新增顶栏「待审批」入口与 `/approvals` 待审批页。
- `spec/`、`docs/` 双文档站与业务手册同步 rc.5 内容；语义图新增 `domain.open-platform`、`domain.channel-approval-push`、`domain.db-dialect` 并更新 `domain.workflow`。

## 升级与部署

- **升级路径**：遵循 ADR-0063 逐 RC 升级（rc.4 → rc.5，不跨 RC 跳级）；升级前按 `spec/operations/upgrade-backup-restore-runbook.md` 备份业务库与 Trace 库。
- **数据库迁移**：rc.4 的 8 个增量已归档为 `V20261227000000__baseline_rc4.sql`（MySQL 与 PostgreSQL 各一份，75 张表；新装从 `baseline_rc4` + 下述 11 个 rc.5 增量起步，既有 rc.4 库自动忽略旧基线与归档增量）。Flyway 启动时自动执行本版本新增（相对 rc.4，共 11 个）：
  - `V20261231100000__knowledge_org_p0.sql`
  - `V20261231120000__knowledge_wiki.sql`
  - `V20261231140000__personal_access_tokens.sql`
  - `V20261231160000__outbound_webhooks.sql`
  - `V20261231180000__workflow_approval_state.sql`
  - `V20261231200000__workflow_step_retry_timeout.sql`
  - `V20261231220000__workflow_versions.sql`
  - `V20261231240000__scheduled_task_push.sql`
  - `V20270101000000__workflow_parallel_subflow.sql`
  - `V20270101020000__open_platform.sql`
  - `V20270101040000__group_chat_email_cards_approval.sql`
  - PostgreSQL 方言使用同名同版本的 `db/migration/postgres/` 迁移链（`PLUGENTO_DB_DIALECT=postgres`）。
- **新增可选环境变量**：`PLUGENTO_DB_DIALECT`、`PLUGENTO_PUSH_MAX_ATTEMPTS`、`PLUGENTO_PUSH_RETRY_DELAY_MS`、`PLUGENTO_SMTP_HOST` / `PLUGENTO_SMTP_PORT` / `PLUGENTO_SMTP_USERNAME` / `PLUGENTO_SMTP_PASSWORD` / `PLUGENTO_SMTP_FROM` / `PLUGENTO_SMTP_STARTTLS`、`PLUGENTO_CHANNELS_GROUP_RATE_LIMIT_PER_MINUTE`、`PLUGENTO_APP_PACKAGE_SIGNING_KEY`、`PLUGENTO_OUTBOUND_WEBHOOK_POLL_INTERVAL_MS`、`PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE`。完整清单见 `.env.example` 与 `spec/operations/security-and-config.md`。
- **平台设置新增项**（管理端「系统设置」）：`channels.groupRateLimitPerMinute`（群聊限流默认值）、`channels.confirmTimeoutSeconds`（IM 渠道确认超时）等 rc.5 新增项；功能开关默认值不变（`features.observability` 默认开启，其余模块默认关闭）。
- **后端**：`cd backend && mvn -B -DskipTests package`，产物 `backend/plugento-app/target/plugento-app-0.0.1-rc.5.jar`。
- **前端**：`cd frontend && pnpm install --frozen-lockfile && pnpm -r build`；部署 `apps/web/dist` 到 `/`、`apps/admin/dist` 到 `/admin/`，`apps/gateway` 产物输出到 `gateway/internal/web/dist` 并内嵌进 Go 网关。
- **本 Release 附件**：
  - `plugento-app-0.0.1-rc.5.jar`
  - `plugento-gateway-linux-amd64`
  - `plugento-mcp-gateway-linux-amd64`
  - `plugento-mock-mcp-linux-amd64`
  - `SHA256SUMS`

## 验证

- **语义图发版前全量核对**：`python scripts/validate-graph.py` 通过（24 节点 / 94 codeSeeds / 72 specRefs / 42 边），逐节点复核 `verifiedAt` 后 `python scripts/render-graph.py` 重新生成 `spec/architecture/semantic-graph.html`。
- **CI（六个 job）**：Backend tests（MySQL + 全量集成测试）、Backend tests (PostgreSQL)（`PostgresSmokeIntegrationTest` + 迁移守卫测试）、Frontend and SDK checks、Docs sites build（三站构建）、MCP gateway（Go）、Model routing gateway（Go）在 master 上全绿。
- **迁移归档验证（2026-12-30）**：MySQL `scripts/archive-rc.sh generate rc.4 --version 20261227000000 --dialect mysql` 重放 38 个归档迁移生成 75 张表的 `baseline_rc4`，`verify rc.4` 通过；PostgreSQL 在 PG 16.2 重放 rc.4 迁移导出等价 `baseline_rc4`（75 张表）并逐表校验一致；新活跃链（`baseline_rc4` + 11 个 rc.5 增量）上全量 MySQL 集成测试 115 用例 0 失败、`PostgresSmokeIntegrationTest` 5 用例通过。
- **本地定向验证**：`WorkflowV2IntegrationTest`、`OpenPlatformIntegrationTest`、`AppPackageSigningUnconfiguredIntegrationTest`、`GroupChatIntegrationTest`、`EmailPushIntegrationTest`、`WorkflowApprovalChannelIntegrationTest`、`ScheduledTaskPushIntegrationTest`、`WorkflowApprovalIntegrationTest`、`AppPackageIntegrationTest`、`PersonalAccessTokenIntegrationTest`、`PostgresMigrationDialectTest`、`MigrationVersionFormatTest`、`DialectMapperStatementTest`、`ModularityTest`、`ArchitectureGuardTest` 均通过；前端 `pnpm lint` / `format:check` / `pnpm test` / `pnpm -r build` / `bundle:check` 通过；文档两站本地构建通过。

## 已知限制

- **外部环境验证待执行**：信创库（人大金仓 / openGauss）未在真实库烟测（ADR-0087 支持矩阵已标注）；真实 OIDC / 企业微信 / 钉钉飞书 / ACP / OpenSandbox 外部环境联调验收、真多人并发压测报告、Playwright 套件真环境执行与 rc.4→rc.5 真库升级演练需在目标环境按 `spec/operations/external-acceptance-rc5.md`、`scripts/loadtest/README.md`、`frontend/e2e/README.md`、`spec/operations/upgrade-backup-restore-runbook.md` 执行并记录。
- **渠道范围**：群聊机器人与主动推送覆盖企业微信 / 钉钉 / 飞书 + 邮件 SMTP；Slack / Teams / Telegram / 微信客服未接入（ADR-0086）。
- **画布 E2E**：管理端画布编排与回放已交付并有前端单测/构建验证，暂无浏览器 E2E 自动化用例。
- **默认关闭的新能力**：`features.workflow`、`features.im-channel`、`features.wecom-channel`、`features.knowledge`、`features.org` 等仍默认关闭；PostgreSQL 方言需显式设置 `PLUGENTO_DB_DIALECT=postgres`。
- **迁移归档**：rc.4 归档已于 2026-12-30 完成（两方言活跃链收敛为 `baseline_rc4` + rc.5 的 11 个增量，旧库升级只执行 rc.5 增量）；`0.0.1` 正式版发布前将按 ADR-0063 归档 rc.5 增量为 `baseline_rc5`。
- 详细范围与决策见 [`spec/README.md`](https://github.com/xiaou61/Plugento/blob/master/spec/README.md)、业务手册与 [`spec/adr/`](https://github.com/xiaou61/Plugento/blob/master/spec/adr/README.md)。

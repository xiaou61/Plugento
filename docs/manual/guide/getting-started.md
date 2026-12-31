# 开始使用

Plugento 有两个入口，使用同一套账号与权限：

| 入口 | 地址 | 给谁用 | 能做什么 |
| --- | --- | --- | --- |
| 工作台 | `/` | 业务人员（MEMBER） | 选 Agent、对话、上传文件、确认写操作、下载产物 |
| 管理端 | `/admin/` | 管理员（ADMIN） | 配成员、模型、插件、Agent、槽位、定时任务，查看运行与审计 |

## 1. 登录

- **本地账号**：在登录页输入用户名与密码。首次部署会初始化管理员账号，后续成员由管理员在「成员管理」中创建。
- **企业登录**：如果管理员在「企业接入」中启用了 OIDC 或企业微信登录，登录页表单下方会出现「企业 SSO」或「企业微信登录」按钮，点击后跳转到企业身份提供方完成登录。
  - 首次通过企业登录时，按管理员配置的「自动开通成员」开关决定是否自动创建 `MEMBER` 账号。
  - 本地 `admin` 密码登录始终保留，作为兜底入口。
- 登录状态保存在浏览器的 HttpOnly Cookie 中，页面不保存任何 Token；点击退出会立即吊销当前会话。

## 2. 角色与权限

| 能力 | 业务人员（MEMBER） | 管理员（ADMIN） |
| --- | --- | --- |
| 使用工作台（Agent、会话、上传、确认、下载） | ✅ | ✅ |
| 管理端配置（成员、模型、插件、Agent、槽位、定时任务等） | ❌ 不可见 | ✅ |
| 查看运行记录、用量统计、操作日志 | ❌ | ✅ |

权限边界由服务端强制校验：业务人员只能访问自己的工作台数据，管理端接口仅管理员可用。

## 3. 界面导览

### 工作台

- **左侧栏**：按 Agent 分组的会话列表，分为「我的会话」与「共享给我的」两组；顶部有「新会话」按钮，底部显示当前用户与角色。
- **顶栏**：当前会话标题、当前 Agent 的图标/名称/分类与绑定技能；会话成员数与在线人数、「分享」按钮（仅所有者）；会话上下文操作（清空上下文 / 压缩上下文 / 分叉会话），开启知识库能力时还有「记忆」与「刷新纪要」；头部还有站内通知铃铛；最右侧是运行状态（运行中 / 就绪）。
- **中间聊天区**：消息流（Markdown 渲染、代码复制、公式/图表、引用角标、查看原文/渲染、重新生成、有帮助/没帮助）、工具调用步骤卡片、人工确认卡、输入框（发送目标「对 Agent / 对成员」、`@` 提及面板、技能标签、附件上传、发送/取消运行）。
- **右侧产物/文件区**：上传的附件、Agent 生成的产物文件（可下载）、交互式 HTML 产物（交互产物）；开启知识库能力后还会出现「知识引用」。

详见 [工作台使用指南](/guide/workbench)、[团队协作会话](/guide/team-collaboration) 与 [渐进披露与代码执行](/guide/runtime-capabilities)。

### 管理端

侧栏菜单按业务域分组，只显示当前部署已开启的页面：

| 分组 | 页面 |
| --- | --- |
| 智能体 | Agent 市场、技能市场、提示词库、工作流编排（开启工作流能力后）；开启知识库能力后还有「知识库」 |
| 能力接入 | 模型配置、槽位绑定、插件管理；可选能力开启后显示路由网关、MCP 网关、运行底座 |
| 运行治理 | 监控大盘（默认开启）、运行记录、安全护栏与 DLP、定时任务、后台任务中心、成本与配额治理、性能与 SLO 面板（默认开启观测能力时）、工作区容量与背压、Webhook 触发器、评测中心（开启评测中心后）、用量统计、操作日志 |
| 组织管理 | 成员管理、企业接入（SSO / 渠道 / 开放平台）、组织治理（开启组织治理后）、权限治理、系统设置 |

> [!TIP]
> 某个菜单看不到，通常不是权限问题，而是该可选能力没有在部署中开启（例如路由网关、MCP 网关、运行底座、知识库）。联系部署/运维同学确认。

**系统设置**集中管理工作区级功能开关与运行参数：功能开关（运行监控与可观测、知识库与记忆、企业微信渠道、钉钉/飞书渠道、代码执行、工作流编排、组织治理、评测中心、意图与澄清）、知识库与记忆检索参数、触发与渠道参数、渐进披露开关、意图与澄清（内联澄清、规则/Embedding 快路提示、影子信号）、安全护栏与 DLP（总开关、PII 自动脱敏、工具结果不可信边界）、容量与背压（背压开关、单工作区活跃 / 排队上限）等；修改即时生效并写入操作日志。相关说明见 [渐进披露与代码执行](/guide/runtime-capabilities)、[知识库](/guide/admin/knowledge)、[安全护栏与 DLP](/guide/admin/guardrails)、[工作区容量与背压](/guide/admin/capacity) 与 [工作台使用指南](/guide/workbench)。

## 4. 推荐阅读顺序

1. 业务人员：[工作台使用指南](/guide/workbench) → [团队协作会话](/guide/team-collaboration) → [渐进披露与代码执行](/guide/runtime-capabilities)
2. 管理员：[成员管理](/guide/admin/members) → [模型配置](/guide/admin/models) → [插件管理](/guide/admin/extensions) → [Agent 市场与技能市场](/guide/admin/agents-and-skills)
3. 照着 [场景示例：月末供应商对账](/guide/scenario-reconciliation) 走一遍完整流程
4. 需要治理与排查时看 [运行记录、用量与操作日志](/guide/admin/observability)、[性能与 SLO 面板](/guide/admin/performance)、[成本与配额治理](/guide/admin/cost) 与 [后台任务中心](/guide/admin/job-center)；需要跨工作区协作或限制 Agent 使用范围时看 [访问控制与跨工作区协作](/guide/admin/access-control)
5. 需要多步骤自动化（并行、子流程、人工审批、画布回放）时看 [工作流编排](/guide/admin/workflow)；需要把 Agent 嵌入外部系统或网页、或让外部程序调用时看 [企业接入](/guide/admin/access)；需要内容拦截脱敏或容量保护时看 [安全护栏与 DLP](/guide/admin/guardrails) 与 [工作区容量与背压](/guide/admin/capacity)

## 5. 部署与升级提示（0.0.2-rc.1）

- **逐版本升级**：Plugento 遵循 ADR-0063 逐 RC 升级（rc.4 → rc.5 → 0.0.2-rc.1，不跨版本跳级）；升级前请先备份业务库与 Trace 库，按 `spec/operations/upgrade-backup-restore-runbook.md` 中的步骤执行升级、验证与回滚。启动时 Flyway 会自动执行本版本新增迁移（0.0.1-rc.5 → 0.0.2-rc.1 执行 7 个新增迁移，均为新增表 / 列 / 索引）。
- **数据库方言**：默认 MySQL 8。rc.5 起支持 PostgreSQL 16（设置 `PLUGENTO_DB_DIALECT=postgres` 并使用 `jdbc:postgresql://` 连接串，迁移目录自动切换到 `db/migration/postgres`）；信创库（人大金仓 / openGauss）按 PostgreSQL 兼容模式复用该方言，尚未在真实信创库烟测，部署前请按 `spec/adr/ADR-0087-postgres-dialect-and-database-support-matrix.md` 评估。
- **部署拓扑**：0.0.1 起仅承诺单后端实例（配置 `PLUGENTO_CLUSTER_REDIS_URL` 只扩展会话广播、会话锁与定时 / 后台任务调度命名锁，不代表完整多实例）；启动日志会打印当前拓扑提示。
- **0.0.2-rc.1 新增平台设置分组**：「系统设置」新增「安全护栏与 DLP」（`guardrails.enabled` / `piiRedaction` / `untrustedBoundary`，默认关闭）与「容量与背压」（`capacity.backpressureEnabled` 默认关闭、`maxActiveRunsPerWorkspace`、`maxQueuedRunsPerWorkspace`）。
- **新增环境变量（0.0.2-rc.1）**：`PLUGENTO_OBSERVABILITY_ANOMALY_SCAN_INTERVAL`、`PLUGENTO_OBSERVABILITY_ANOMALY_SCAN_BATCH`、`PLUGENTO_BACKGROUND_JOBS_POLL_INTERVAL_MS`、`PLUGENTO_SLO_RUN_P95_DURATION_MS`、`PLUGENTO_SLO_RUN_FAILURE_RATE_PERCENT`、`PLUGENTO_SLO_RUN_P95_TTFT_MS`、`PLUGENTO_SLO_MODEL_P95_LATENCY_MS`、`PLUGENTO_CAPACITY_BACKPRESSURE_ENABLED`、`PLUGENTO_KNOWLEDGE_RETRIEVAL_CACHE_TTL_SECONDS`、`PLUGENTO_GATEWAY_RESPONSE_CACHE_TTL_SECONDS` / `MAX_ENTRIES` / `SEMANTIC`；rc.5 及更早的 `PLUGENTO_DB_DIALECT`、`PLUGENTO_PUSH_*`、`PLUGENTO_SMTP_*`、`PLUGENTO_CHANNELS_GROUP_RATE_LIMIT_PER_MINUTE`、`PLUGENTO_APP_PACKAGE_SIGNING_KEY` 等完整清单见 `.env.example` 与 `spec/operations/security-and-config.md`。

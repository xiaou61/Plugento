<div align="center">

# Plugento

**插件化企业 Agent 工作台底座** —— 把企业已有系统接成插件，让业务人员用一句话把活干完。

[![Version](https://img.shields.io/badge/version-0.0.2--rc.1-2563eb)](https://github.com/xiaou61/Plugento/releases)
[![CI](https://github.com/xiaou61/Plugento/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/xiaou61/Plugento/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-25-orange)](backend/pom.xml)
[![Node](https://img.shields.io/badge/Node-20%2B-3c873a)](frontend/package.json)
[![Go](https://img.shields.io/badge/Go-1.26.2-00add8)](gateway/go.mod)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

[官网](https://xiaou61.github.io/Plugento/) · [技术架构文档](https://xiaou61.github.io/Plugento/docs/) · [业务使用手册](https://xiaou61.github.io/Plugento/manual/) · [演示副本](https://xiaou61.github.io/Plugento/demo/) · [设计规范（spec）](spec/README.md) · [插件开发指南](docs/plugin-development.md) · [发布记录](https://github.com/xiaou61/Plugento/releases)

</div>

---

## 为什么是 Plugento（Why）

企业要把 Agent 真正用进业务，通常卡在四件事上：

- **系统割裂**：Excel、ERP、OA、财务、工单各有一套数据和权限，每接一个系统就要重写一遍 Agent 编排与鉴权。
- **过程不可控**：Agent 一旦查数据、写文件、改业务单，谁确认过、用了什么凭据、改了什么都说不清。
- **能力易锁定**：模型、工具协议、运行方式迭代很快，把厂商 SDK 和业务逻辑写死在一起，后面很难替换。
- **落地门槛高**：没有管理后台、成员权限、审计与运行追踪，只能停在 Demo 阶段。

**Plugento 的答案**：一个微内核 + 全可插拔槽位的企业 Agent 工作台 —— 把模型、工具协议、运行底座与业务接入都做成可替换的契约，让「看得见、管得住、换得掉」成为默认能力。

- **微内核 + 14 个可替换槽位**：Harness、模型、工具、上下文、策略、存储、渠道、执行器、身份、扩展来源、遥测、UI 等能力都有契约与默认实现，可按需切换。
- **工具调用统一受控**：所有工具经 `ToolGateway`（策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送）；`community` 插件连只读工具也要确认，写操作必须用户确认后才执行。
- **插件化接入**：Excel 等本地插件、zip 上传/回滚/卸载、MCP 网关接入包、Python / TypeScript / Java 多语言 SDK，让业务系统变成可插拔能力。
- **模型与执行底座可替换**：OpenAI 兼容模型、独立模型路由网关（多 Provider/Key/路由/回退）、外部 Claude Code / Codex / Pi 运行底座（ACP + Docker 沙箱），不占用核心槽位。
- **可审计、可追踪、可运维**：审计与 Trace 分离；所有写操作与登录失败入审计（敏感字段自动打码），运行过程有步骤瀑布/事件/Trace ID，支持 OTLP 与 7/30/90 天分级保留；MySQL / PostgreSQL 双方言迁移、备份恢复 runbook 与发布检查表齐备。

> 面向需要把 Agent 落到真实业务里的团队：IT/实施在管理端配置模型、插件、Agent、工作流、渠道与治理规则；业务人员在白蓝简约的工作台里上传文件、对话、确认写操作、审批流程并下载产物。

## 界面预览

以下截图来自当前界面（本地真实运行，示例数据为演示用途）：

| 工作台：对话、工具步骤与知识引用 | 写操作确认卡：人工同意后才执行 |
| --- | --- |
| ![工作台：对话、工具步骤与知识引用](docs/screenshots/workbench-chat.png) | ![写操作确认卡](docs/screenshots/workbench-confirm.png) |
| **交互式 HTML 产物**：看板可筛选、按版本保留 | **我的待审批**：工作流审批通过 / 拒绝 / 转交 |
| ![交互式 HTML 产物](docs/screenshots/workbench-widget.png) | ![我的待审批](docs/screenshots/approvals.png) |
| **Agent 市场**：多 Agent 与技能 / 知识库组合 | **工作流运行回放**：并行、审批节点按状态着色 |
| ![Agent 市场](docs/screenshots/admin-agents.png) | ![工作流运行回放](docs/screenshots/admin-workflow-canvas.png) |
| **实时监控大盘**：Run、Token、工具调用与追踪管线 | **开放平台**：OAuth2 应用、API Key 与网页嵌入 |
| ![实时监控大盘](docs/screenshots/admin-observability.png) | ![开放平台](docs/screenshots/admin-open-platform.png) |
| **权限治理**：通用 ACL 条目与有效权限判定 | **定时任务**：Cron 触发与结果主动推送 |
| ![权限治理](docs/screenshots/admin-permissions.png) | ![定时任务](docs/screenshots/admin-scheduled.png) |

## 核心能力

### 工作台与多 Agent 协作

- **一句话干活**：选 Agent → 上传 Excel 等附件 → 自然语言下达任务 → 流式查看思考/计划/工具步骤 → 在确认卡上同意或拒绝写操作 → 在右侧下载产物、查看交互式 HTML 卡片与知识引用（[工作台使用指南](docs/manual/guide/workbench.md)）。
- **多 Agent + 技能 + 提示词模板**：Agent 三步向导（图标与动效头像、模型、技能、可用插件与知识库、共享/用户 Token 配额）；提示词模板库支持草稿/线上双版本、变量 `{{name}}`、片段引用 `{{> key}}`、试渲染与引用保护（[ADR-0060](spec/adr/ADR-0060-prompt-template-library.md)）。
- **团队协作会话**：会话角色（所有者 / 编辑者 / 参与者 / 查看者）、成员委托与发起人配额、Chat mode 人类聊天与 `@Agent`、会话实时与在场、站内通知、消息编辑/撤回、免登录公开分享、跨工作区协作、分支会话与采纳到主线（[ADR-0034](spec/adr/ADR-0034-team-collaboration-sessions.md)、[ADR-0054](spec/adr/ADR-0054-session-branch-collaboration.md)）。
- **澄清与交互**：意图与澄清 v2（内联 `ask_user_question` 澄清卡片、企业微信文本编号问答、`intent.fastPath`/`intent.embeddingRoute` 快路提示、`intent.shadow` 影子信号，默认关闭，[ADR-0044](spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)）；渐进披露与代码执行沙箱 `python_run`（[ADR-0036](spec/adr/ADR-0036-sandbox-backend-and-code-execution.md)）。
- **评测与反馈**：Agent 评测中心（CONTAINS / EXACT / REGEX 用例、真实 Run 回归、通过率与耗时，[ADR-0049](spec/adr/ADR-0049-agent-evaluation-center.md)）、运行反馈与重新生成、消息级「从此分叉 / 回退到这里」。

### 工作流 2.0 与可视化编排

- **多 Agent 工作流**：`agent` / `approval` / `condition` / `parallel` / `subflow` 步骤类型——并行步骤（1~8 个子步骤并发，`onError=fail|continue`）、子流程步骤（`parent_run_id` 归属、防环、嵌套 ≤3）、条件分支向后跳转、内置模板（并行调研 / 审批后发布 / 子流程示例）（[ADR-0045](spec/adr/ADR-0045-multi-agent-workflow-orchestration.md)、[ADR-0051](spec/adr/ADR-0051-workflow-conditional-branches.md)、[ADR-0084](spec/adr/ADR-0084-workflow-parallel-subflow-and-canvas.md)）。
- **审批节点增强**：或签 / 会签、指定审批人、审批意见、转交、超时自动拒绝、审批通知（IM / 邮件）与超时升级提醒；成员端工作台「我的待审批」页与 IM 渠道内 `同意/拒绝/转交 <runId>` 指令（[ADR-0074](spec/adr/ADR-0074-hitl-workflow-approval.md)、[ADR-0086](spec/adr/ADR-0086-group-chat-email-cards-and-approval-push.md)）。
- **可靠执行**：Agent 步骤级 `timeoutSeconds`（默认 1800）与 `maxRetries`（0~5）；定义版本历史 / 回滚与只读 dry-run 试运行（[ADR-0075](spec/adr/ADR-0075-workflow-step-retry-timeout.md)、[ADR-0077](spec/adr/ADR-0077-workflow-versions-and-dry-run.md)）。
- **画布编排与回放**：管理端「工作流编排」支持模板新建、版本抽屉与「画布编排 / 画布回放」——节点拖拽、缩放平移、按运行状态着色，点击节点查看输出、错误、审批与子运行号。

### 插件、14 个槽位与 MCP / 模型网关

- **插件全生命周期**：zip 上传校验（≤20MB、防路径逃逸）、版本归档、回滚、卸载、社区信任等级确认、插件配置 `PLUGENTO_CONFIG_<key>` 注入（secret 加密）、stderr 环形日志（500 行）、子进程环境变量白名单与工作区/全局运行隔离；受控模板生成 Python MCP 工具插件草稿（[ADR-0050](spec/adr/ADR-0050-plugin-draft-generation.md)）。
- **多语言 SDK**：Python / TypeScript / Java 插件 SDK、渠道 SDK、UI SDK、Harness 适配，`docs/plugin-development.md` 提供完整开发与发布说明。
- **14 个可替换槽位**：Harness、模型 Provider、工具 Provider、上下文、策略、存储、渠道、执行器、身份、扩展来源、遥测、UI 等；槽位绑定按工作区生效，切换即持久化。
- **独立 Go 服务**：模型路由网关（多 Provider / Key 池 / 路由 / 回退 / 流式转发 / 管理面与内嵌 UI）与 MCP 网关（Server 与工具目录、HTTP/stdio/OpenAPI 源、OAuth/OBO、限流熔断、实时流转图）；外部运行底座（Claude Code / Codex / Pi ACP，Docker 云端沙箱，支持 OpenSandbox 可选后端，[ADR-0036](spec/adr/ADR-0036-sandbox-backend-and-code-execution.md)）。

### 开放平台与应用发布

- **认证与令牌**：个人访问令牌 PAT（`pat_`，`read`/`write`，只存哈希与前缀，[ADR-0068](spec/adr/ADR-0068-personal-access-tokens.md)）；OAuth2 应用 `client_credentials`（`oat_` access token，scope 按路径授权，[ADR-0085](spec/adr/ADR-0085-open-platform-oauth-embed-and-signing.md)）；应用级 API Key（`pak_`，支持 `X-API-Key` 或 Bearer，可绑定单个 Agent）。
- **OpenAPI 与 CLI**：[`spec/api/openapi.yaml`](spec/api/openapi.yaml)（OpenAPI 3.0.3 稳定对外子集）与零依赖 CLI `scripts/cli/plugento-cli.mjs`，可完成「触发 Run → 轮询/SSE → 取结果」。
- **出站 Webhook**：工作区级订阅 `run.completed` / `run.failed` / `run.cancelled`，`X-Plugento-Signature` HMAC-SHA256 签名、指数退避重试、失败记录与 SSRF 防护（[ADR-0070](spec/adr/ADR-0070-outbound-webhooks.md)）。
- **应用包**：`plugento.app-package` v1 把 Agent + 提示词模板 + 工作流 + 技能 + 知识库绑定打包为可移植 JSON，导入重建；可选 HMAC-SHA256 包签名（[ADR-0082](spec/adr/ADR-0082-app-package-export-import.md)）。
- **网页嵌入（Chat SDK）**：创建嵌入应用后在第三方网页引入一行 `widget.js`（或 iframe），访客免登录对话，按 `allowedOrigins` 校验来源、访客会话隔离与限流；`docs/embed-example.html` 提供示例。
- **触发器与推送**：Webhook 触发器（URL token、限流、请求体上限）与定时任务（Cron，UTC 6 段）均可发起 Run，并可把结果推送到企业微信 / 钉钉 / 飞书 / 邮件。

### 知识库与长期记忆

- **知识库 v2**（`features.knowledge` 默认关闭）：检索流水线（宽召回加权 RRF → 证据判断 / 外部 Rerank → 多跳扩展 → 父段注入）、异步索引（md/txt/csv/json/html/pdf/docx/xlsx/pptx、图片 OCR、音频 ASR）、连接器（Confluence / 飞书云文档 / http-json / 网页·Sitemap）与定时同步、检索调试、评测集与知识缺口、文档级 ACL、KB 访问令牌与无状态 MCP 端点 `/api/v1/mcp`（[ADR-0061](spec/adr/ADR-0061-knowledge-v2.md)）。
- **知识组织层 P0 与 Wiki**：`index_text` 上下文索引、标签过滤、分块编辑 / 修订 / 回滚、文档摘要与章节目录、MCP 工具范围与限流（[ADR-0064](spec/adr/ADR-0064-knowledge-organization-p0.md)）；Wiki 页面确定性编译、修订回滚与 `knowledge_document` 级 ACL（[ADR-0065](spec/adr/ADR-0065-knowledge-wiki-and-document-acl.md)）。
- **跟随 Agent 绑定**：知识库跟随 Agent 使用（`knowledgeBaseKeys`），会话头部展示当前绑定，回答带可点击引用 `[1]` 与右侧「知识引用」片段（[ADR-0062](spec/adr/ADR-0062-knowledge-bound-to-agent.md)）。
- **长期记忆**：个人 / 共享记忆，`memory_save` 写入前需确认；统一上下文预算、会话摘要与自动刷新。

### 渠道与主动推送

- **企业级 IM 渠道**：企业微信 / 钉钉 / 飞书单聊与**群聊 @机器人**（解析 @ 与触发前缀、群会话归属 `im_group_sessions`、消息去重、按群限流、群内确认仅限原触发者或管理员）；回调验签 / 解密、文本确认与澄清编号问答（[ADR-0046](spec/adr/ADR-0046-enterprise-im-channels.md)、[ADR-0086](spec/adr/ADR-0086-group-chat-email-cards-and-approval-push.md)）。
- **消息卡片**：统一 `ChannelCard` 模型 + 飞书 / 钉钉交互卡片渲染，不支持卡片的渠道退化为文本 + 回复指令。
- **邮件与主动推送**：邮件 SMTP 推送通道（`PLUGENTO_SMTP_*`）；定时任务结果主动推送与投递记录（`push_deliveries`），失败按次数/间隔重试，管理端「推送记录」抽屉支持按来源过滤与手动重投（[ADR-0081](spec/adr/ADR-0081-proactive-push-scheduled-tasks.md)）。
- **审批推送**：进入待审批、超时前提醒、超时拒绝时推送给审批人 / 升级对象，可在渠道内直接回复审批指令完成处理。

### 权限治理、审计与安全

- **通用 ACL**：主体支持 `USER` / `ROLE` / `ORG`（组织单元成员继承直属单元与全部上级单元），无条目默认放行、`DENY` 优先、`ADMIN` 恒放行、按工作区隔离；管理端「权限治理」页统一查看 / 授予 / 撤销与有效权限判定，另有 `/api/v1/acl/entries` 与 `/check` 接口（[ADR-0069](spec/adr/ADR-0069-acl-org-subject-and-query.md)）。
- **组织治理与 SCIM**（`features.org` 默认关闭）：组织单元树、SCIM 2.0 入站 Users/Groups、组织级策略模板一键应用到平台设置（[ADR-0047](spec/adr/ADR-0047-org-governance-scim-and-policy-templates.md)）。
- **审计与导出**：所有写操作与认证事件入审计（`@AuditAction` + `AuditChanges` before/after），敏感字段自动脱敏；操作日志支持按条件导出 XLSX（默认）/ CSV / JSON（[ADR-0071](spec/adr/ADR-0071-audit-log-export.md)）。
- **密钥与安全边界**：`SecretBox` AES-256-GCM（`PLUGENTO_SECRET_KEY`）加密模型 / 插件 / 渠道 / 外部底座凭据，接口只写不回显；出站 URL SSRF 校验；CORS / CSP / iframe 沙箱；依赖扫描与安全回归清单见 [`security-and-config.md`](spec/operations/security-and-config.md) §6。

### 可观测、运维与多数据库

- **运行追踪与监控大盘**：可选模块 `plugento-observability`（`features.observability` 默认开启）：Trace / Span / 事件与 OTLP 导出（7/30/90 天分级保留）、实时监控大盘（活跃 Run、成功率、Token、LLM/工具调用、最近运行、追踪管线，[ADR-0058](spec/adr/ADR-0058-observability-module-and-realtime-dashboard.md)）。
- **单后端实例承诺**：0.0.1 只支持单后端实例（`PLUGENTO_CLUSTER_REDIS_URL` 仅扩展会话广播、会话锁与定时/后台任务调度命名锁），启动时打印拓扑提示（[ADR-0072](spec/adr/ADR-0072-deployment-topology-single-instance.md)）；启动配置校验 fail-fast、健康探针 `/actuator/health` 与优雅停机（[ADR-0066](spec/adr/ADR-0066-ops-readiness.md)）。
- **多数据库**：默认 MySQL 8；设置 `PLUGENTO_DB_DIALECT=postgres` 即切换 PostgreSQL 16 等价迁移链 + MyBatis `databaseId` 方言分叉，CI 含真实 PostgreSQL job；信创库（人大金仓 / openGauss）按 PG 兼容模式复用，尚未真机烟测（[ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md)、[ADR-0087](spec/adr/ADR-0087-postgres-dialect-and-database-support-matrix.md)）。
- **升级与回滚**：按 RC 归档迁移（rc.5 前已归档 rc.4 为 `baseline_rc4`，活跃链 = `baseline_rc4` + rc.5 增量 + 0.0.2-rc.1 增量 7 个）；升级步骤、备份恢复与演练模板见 [`upgrade-backup-restore-runbook.md`](spec/operations/upgrade-backup-restore-runbook.md)，正式版检查表见 [`release-checklist-0.0.1.md`](spec/operations/release-checklist-0.0.1.md)。
- **统一工具类**：`io.github.xiaou61.plugento.common.util.Utils` 收口文本 / 数字 / JSON / 摘要 / 错误等公共工具（[ADR-0073](spec/adr/ADR-0073-unified-utils.md)）。

### 体验与文档

- **白蓝简约企业风**：工作台与管理员端统一 `@plugento/ui` 组件与主题 token（白蓝 / 暖白主题预设、Fluent 2 工作台与 Carbon 管理端表格模式、命令面板、Bloub 动效头像、拖拽排序、JsonView）；深色监控大盘。
- **文档站**：官网单页站 + 技术架构站（直出 `spec/`）+ 业务使用手册 + rc.1 演示副本，均随 `master` 自动构建发布到 GitHub Pages。

> 更细的字段、接口、错误码、审计动作与 ADR 决策见 [`spec/`](spec/README.md)；每个版本的完整新增列表见 [`spec/README.md`](spec/README.md) 的版本口径与 [`.agent/notes/`](.agent/notes/) 发布说明。

## 官网与文档站

| 站点 | 地址 | 内容 |
| --- | --- | --- |
| **官网** | [xiaou61.github.io/Plugento](https://xiaou61.github.io/Plugento/) | 第一落点：定位、核心能力、界面预览、月末供应商对账场景、架构速览、快速开始、文档入口、FAQ 与开源许可（源码 `docs/landing/`） |
| **技术架构文档** | [xiaou61.github.io/Plugento/docs](https://xiaou61.github.io/Plugento/docs/) | 直接渲染 [`spec/`](spec/README.md) 真源：产品、架构、数据模型、API、前端、扩展、运维与 ADR 决策记录（源码 `docs/architecture/`，`srcDir` 指向 `spec/`） |
| **业务使用手册** | [xiaou61.github.io/Plugento/manual](https://xiaou61.github.io/Plugento/manual/) | 面向业务人员与管理员：工作台、Agent 与配额、技能 / 插件、工作流、知识库、SSO 与渠道、开放平台、审批、定时任务与 FAQ（源码 `docs/manual/`） |
| **演示副本** | [xiaou61.github.io/Plugento/demo](https://xiaou61.github.io/Plugento/demo/) | 37 页可翻页演示「月末供应商对账」（原样发布 `demo/rc1-walkthrough/`） |

三站共用 SEO / GEO 基线；本地构建：`cd docs && pnpm install --frozen-lockfile && pnpm build`（同时构建三个站点）。

## 快速开始

### 前置要求

- JDK 25、Maven 3.9+
- MySQL 8（默认；或 PostgreSQL 16，设置 `PLUGENTO_DB_DIALECT=postgres`）；Redis 可选（Trace Streams 与 MCP 网关共享状态）
- Python 3.12 + `openpyxl==3.1.5`（Excel 插件；`pip install openpyxl==3.1.5`）
- Node 20+ / pnpm（前端构建与开发）
- Go 1.26.2（仅构建可选网关时需要）
- Docker（仅外部 Agent 运行底座 / 代码执行沙箱需要）

### 1. 构建后端与前端

```bash
git clone https://github.com/xiaou61/Plugento.git
cd Plugento

# 后端可执行 jar（产物：backend/plugento-app/target/plugento-app-0.0.2-rc.1.jar）
cd backend && mvn -B -DskipTests package && cd ..

# 前端（产物：frontend/apps/{web,admin,gateway}/dist）
cd frontend && pnpm install --frozen-lockfile && pnpm -r build && cd ..

# 可选：两个 Go 网关
cd gateway && go test ./... && go build -o plugento-gateway ./cmd/plugento-gateway && cd ..
cd mcp-gateway && go test ./... && go build -o plugento-mcp-gateway ./cmd/plugento-mcp-gateway && cd ..
```

### 2. 准备环境变量并启动

复制 [`.env.example`](.env.example) 为本地忽略文件，按需填写后导出到进程环境（**不要把真实凭据写入仓库**）：

```bash
export PLUGENTO_DB_URL='jdbc:mysql://<host>:3306/plugento?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=utf8'
export PLUGENTO_DB_USER='<db-user>'
export PLUGENTO_DB_PASSWORD='<db-password>'
export PLUGENTO_AUTH_COOKIE_SECURE='false'
export PLUGENTO_SECRET_KEY='<随机长密钥：加密扩展配置与密钥>'

# 可选：默认模型（也可启动后在管理端「模型配置」添加）
export PLUGENTO_LLM_BASE_URL='https://<llm-host>/v1'
export PLUGENTO_LLM_MODEL='<model-name>'
export PLUGENTO_LLM_API_KEY='<llm-api-key>'

java -jar backend/plugento-app/target/plugento-app-0.0.2-rc.1.jar --spring.profiles.active=dev
```

- `dev` profile 会加载 `db/devdata` 的本地开发种子账号：`admin` / `plugento-dev`（**仅本地开发**）。
- 默认监听 `8080`（`PLUGENTO_PORT` 可改）；健康检查 `GET /actuator/health`。
- 启动时 Flyway 自动建表/迁移：新装执行 `db/migration/mysql` 的 `V20261227000000__baseline_rc4.sql` + rc.5 增量 + 0.0.2-rc.1 增量；老库按 [ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md) 归档规则升级（逐 RC，不跨版本跳级）。
- 使用 PostgreSQL 时设置 `PLUGENTO_DB_DIALECT=postgres` 并把 URL 换为 `jdbc:postgresql://...`（详见 [ADR-0087](spec/adr/ADR-0087-postgres-dialect-and-database-support-matrix.md)）。

### 3. 启动前端（开发模式）

```bash
cd frontend
pnpm --filter @plugento/web dev      # 工作台 http://localhost:5173
pnpm --filter @plugento/admin dev    # 管理端 http://localhost:5174/admin/
```

Vite 已把 `/api` 代理到 `http://127.0.0.1:8080`。生产部署由 nginx 同源托管 `apps/web/dist`（`/`）与 `apps/admin/dist`（`/admin/`）并反代 `/api/`、`/v1/traces`。

### 4. 可选：启动两个 Go 网关与外部运行底座

- **模型路由网关**：见 [`gateway/README.md`](gateway/README.md)；设置 `PLUGENTO_GATEWAY_ENABLED=true`、`PLUGENTO_GATEWAY_URL=http://127.0.0.1:9000`、`PLUGENTO_GATEWAY_ADMIN_TOKEN=<内部 Token>` 后管理端出现「路由网关」菜单。
- **MCP 网关**：见 [`mcp-gateway/README.md`](mcp-gateway/README.md)；设置 `PLUGENTO_MCP_GATEWAY_ENABLED=true`、`PLUGENTO_MCP_GATEWAY_URL=http://127.0.0.1:9100`、`PLUGENTO_MCP_GATEWAY_TOKEN=<内部 Token>` 与回调地址 `PLUGENTO_MCP_GATEWAY_CALLBACK_URL` 后管理端出现「MCP 网关」菜单；联调用内置 Mock MCP：`cd mcp-gateway && PLUGENTO_MOCK_MCP_ADDR=127.0.0.1:9200 go run ./cmd/plugento-mock-mcp`。
- **外部 Agent 运行底座**：`docker build -t plugento-agent-runtime:latest --build-arg NODE_IMAGE=node:22-bookworm-slim --build-arg NPM_REGISTRY=https://registry.npmjs.org docker/agent-runtime`，设置 `PLUGENTO_EXTERNAL_AGENTS_ENABLED=true` 后管理端出现「运行底座」菜单，详见 [`docker/agent-runtime/README.md`](docker/agent-runtime/README.md)。

### 5. 使用流程（管理员 → 业务人员）

1. 管理员登录 `/admin/`：在「成员管理 / 组织治理」维护成员与组织单元；在「模型配置」添加 OpenAI 兼容模型；按需安装插件或在「Agent 市场」用三步向导创建 Agent（图标、分类、运行底座、技能、插件、知识库、系统提示词）；在「工作流编排」创建并行 / 子流程 / 审批流程；在「定时任务」配置 Cron 与推送渠道；在「权限治理」配置 ACL；在「企业接入」配置 SSO、IM 渠道与开放平台（OAuth 应用 / API Key / 网页嵌入）；在「系统设置」开启所需模块开关。
2. 业务人员登录 `/`：选择 Agent 新建会话 → 上传附件 → 发送任务 → 查看工具步骤与知识引用 → 在确认卡上同意 / 拒绝 → 下载产物或查看交互产物；在顶栏「待审批」处理工作流审批；也可在 IM 渠道内对话与审批。
3. 管理员在「监控大盘」「运行记录」「用量统计」「操作日志」查看实时指标、步骤瀑布、Token 用量与审计详情，并可按条件导出 XLSX / CSV / JSON。

更多权限、接口、错误码与审计动作见 [`spec/api/api.md`](spec/api/api.md)、[`spec/frontend/ux.md`](spec/frontend/ux.md)。

## 架构速览

```text
工作台 /（React）                           管理端 /admin/（React）
        │  HttpOnly Cookie / SSE                     │  HttpOnly Cookie
        └────────────── nginx ───────────────────────┘
                         │ /api /v1/traces /actuator
              ┌──────────▼──────────┐
              │   plugento-web      │  REST / SSE / 鉴权（Cookie / PAT / OAuth / API Key）
              ├─────────────────────┤
              │   plugento-kernel   │  微内核：14 槽位 · ToolGateway · Policy · Confirmation
              ├──────────┬──────────┤
              │ account  │ builtin-*│  Harness / MCP Host / OpenAI 兼容模型 / 本地存储
              └────┬─────┴────┬─────┘
         MySQL 8 或 PostgreSQL 16（PLUGENTO_DB_DIALECT）
       + 可选业务模块：workflow / knowledge / channel-wecom / channel-im / code-sandbox / intent /
                       eval / org / observability / external-agent（ACP + Docker 沙箱）
       + 可选 Go 服务：gateway（模型路由） / mcp-gateway（MCP 代理）
```

- 后端 21 个 Maven 模块：`plugento-common`、`plugento-kernel-api`（不依赖 Spring）、`plugento-kernel`、`plugento-account`、`plugento-builtin-*`（harness / mcp / llm / files）、`plugento-web`、`plugento-extension-sdk-java`、`plugento-external-agent`、`plugento-channel-wecom`、`plugento-channel-im`、`plugento-knowledge`、`plugento-code-sandbox`、`plugento-intent`、`plugento-workflow`、`plugento-eval`、`plugento-org`、`plugento-observability`、`plugento-app`。
- 模块边界：跨模块只允许 import 对方 `.api.` 包（`plugento-app` 装配豁免）；`ModularityTest`、`ArchitectureGuardTest`、`ModuleRegistryTest` 守卫架构约束。
- 数据与接口细节见 [`spec/architecture/overview.md`](spec/architecture/overview.md)、[`spec/architecture/data-model.md`](spec/architecture/data-model.md)、[`spec/api/api.md`](spec/api/api.md)。

## 开发与测试

```bash
# 后端测试（真实 MySQL 测试库；连接只放 backend/config/test-db.local.env，勿提交）
./scripts/test-db.sh mvn -B -pl plugento-app -am test

# 只跑受影响测试
./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=AdminApiIntegrationTest,ChatFlowIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false

# PostgreSQL 方言冒烟（需 PostgreSQL 测试库，CI 见 backend-postgres job）
PLUGENTO_DB_DIALECT=postgres PLUGENTO_TEST_DIALECT=postgres ./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=Postgres*IntegrationTest,MigrationVersionFormatTest,PostgresMigrationDialectTest -Dsurefire.failIfNoSpecifiedTests=false

# 后端打包
cd backend && mvn -B -DskipTests package

# 前端类型检查 + 构建 + 产物体积预算
cd frontend && pnpm -r build && pnpm bundle:check

# 前端 lint / 单测 / 格式检查
cd frontend && pnpm lint && pnpm test && pnpm format:check

# Go 网关
cd gateway && go test ./... && cd ../mcp-gateway && go test ./...

# SDK 检查
cd sdk/plugin-sdk-ts && node --test test/plugin.test.mjs
python -m py_compile sdk/plugin-sdk-python/plugento_sdk.py sdk/channel-sdk/channel_sdk.py plugins/excel/server.py plugins/text-tools/server.py
python sdk/plugin-sdk-python/test_plugin_init.py

# 前端 E2E（Playwright / 零依赖 smoke）
cd frontend/e2e && pnpm install --frozen-lockfile
E2E_BASE_URL=http://localhost:8080 E2E_USERNAME='<user>' E2E_PASSWORD='<password>' node smoke.mjs
pnpm test   # Playwright 套件，运行方式见 frontend/e2e/README.md

# 线上 API 全功能回归（针对已部署环境；参数与结果文件说明见 scripts/e2e/README.md）
E2E_BASE=https://<host>:<port> E2E_SSH_HOST=quick-server node scripts/e2e/api-e2e.mjs

# 压测脚本（k6，仅隔离环境）
k6 run scripts/loadtest/k6-chat-flow.js -e BASE_URL=http://localhost:8080 -e LOADTEST_USERNAME='<user>' -e LOADTEST_PASSWORD='<password>'
```

- 测试库约定：本机 MySQL 不动，默认用服务器上的远程测试库 `plugento_test`（共享资源，同一时刻只跑一轮）；URL 指向本机时 `test-db.sh` 自动派生独占库并清理。PostgreSQL 测试库见 `spec/operations/testing-and-delivery.md`。详见 [`spec/operations/testing-and-delivery.md`](spec/operations/testing-and-delivery.md)。
- CI（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）六个 job：`Backend tests`（MySQL 8）、`Backend tests (PostgreSQL)`（PostgreSQL 16）、`Frontend and SDK checks`、`Docs sites build`、`MCP gateway (Go)`、`Model routing gateway (Go)`。
- 固定架构守卫：`ModularityTest`、`ArchitectureGuardTest`、`ModuleRegistryTest` 随测试自动运行。
- 发版前流程：`python scripts/validate-graph.py` → `python scripts/render-graph.py` → 按 [`release-checklist-0.0.1.md`](spec/operations/release-checklist-0.0.1.md) 执行版本号收口、迁移归档与发布说明。

## 项目结构

```text
backend/                   Java 25 + Spring Boot 4.1.1，Maven 21 模块
  plugento-common/         零依赖通用工具（统一 Utils：JSON / 摘要 / 文本 / 错误 / 数字解析 / TokenEstimates）
  plugento-kernel-api/     槽位契约、REST/SSE 模型与事件（不依赖 Spring）
  plugento-kernel/         微内核运行时（槽位、工具网关、策略、追踪、定时任务、ContextBudget、ACL 等）
  plugento-account/        账号 / 工作区 / 成员 / 会话认证 / 企业身份联合（OIDC / 企业微信） / PAT
  plugento-builtin-*/      默认 Harness / MCP Host / OpenAI 兼容模型 / 本地存储
  plugento-web/            REST / SSE / 鉴权 / 开放平台 / 内部回调 / 管理端代理
  plugento-extension-sdk-java/  Java 扩展 SDK
  plugento-workflow/       工作流 2.0（并行 / 子流程 / 条件 / 审批 / 版本与 dry-run）
  plugento-knowledge/      知识库 v2、Wiki、长期记忆、MCP 知识端点（默认关闭）
  plugento-channel-wecom/  企业微信双向渠道（默认关闭）
  plugento-channel-im/     钉钉 / 飞书渠道与群聊机器人（默认关闭）
  plugento-intent/         意图与澄清 v2（默认关闭）
  plugento-code-sandbox/   代码执行沙箱 python_run（默认关闭）
  plugento-eval/           Agent 评测中心（默认关闭）
  plugento-org/            组织治理与 SCIM（默认关闭）
  plugento-observability/  运行追踪、OTLP 与监控大盘（默认开启）
  plugento-external-agent/ 外部 Agent 运行底座 ACP + Docker 沙箱（默认关闭）
  plugento-app/            启动、Flyway、守卫测试、集成测试
frontend/                  pnpm workspace
  apps/web/                工作台（React 19 + @plugento/ui）
  apps/admin/              管理端（Agent / 工作流 / 知识库 / 渠道 / 运营 / 审计 / 组织与权限）
  apps/gateway/            模型路由网关管理 UI（嵌入 Go 二进制）
  e2e/                     Playwright 用例与零依赖 smoke
  packages/core|ui|gateway-admin|plugin-ui|app-kit  共享 API/SSE、组件库、网关管理、插件 UI 与鉴权
gateway/                   独立 Go 模型路由网关（数据面 + 管理面 + 内嵌管理 UI）
mcp-gateway/               独立 Go MCP 网关（含 plugento-mock-mcp 联调服务）
plugins/                   工具插件：excel（对账）、text-tools（示例）、_template（模板）
sdk/                       Python / TypeScript / Java 插件 SDK、渠道 SDK、UI SDK、Harness 适配
docker/agent-runtime/      外部运行底座统一镜像（Claude Code / Codex / Pi ACP 包装）
docs/                      官网单页站（landing）与两个 VitePress 文档站（architecture 直出 spec、manual 业务使用手册）、截图与插件开发指南
spec/                      设计与规范真源（product / architecture / api / frontend / agents / extensions / operations / adr）
scripts/                   测试辅助 test-db.sh、迁移归档 archive-rc.sh、CLI、压测 loadtest/、线上 API 回归 e2e/
```

## 文档与设计规范

- **在线文档站**：[官网](https://xiaou61.github.io/Plugento/)、[技术架构文档](https://xiaou61.github.io/Plugento/docs/)（直接渲染 `spec/`，随代码同步）与 [业务使用手册](https://xiaou61.github.io/Plugento/manual/)（面向业务人员与管理员）。
- **[`spec/`](spec/README.md)** 是设计与规范真源：做了什么、为什么这样设计、契约是什么、哪些决策已拍板都在这里；目录分为 `product/`、`architecture/`（含图与语义图）、`api/`、`frontend/`、`agents/`、`extensions/`、`operations/` 与 [`adr/`](spec/adr/README.md)（ADR-0001 ～ ADR-0098）；0.0.1 对外契约冻结与弃用政策见 [ADR-0067](spec/adr/ADR-0067-contract-freeze-and-deprecation-policy.md) 与操作手册 [`spec/api/deprecation-policy.md`](spec/api/deprecation-policy.md)。
- **运维、测试与发布入口**：[测试与交付](spec/operations/testing-and-delivery.md) · [升级 / 备份 / 恢复 Runbook](spec/operations/upgrade-backup-restore-runbook.md) · [0.0.1 发布检查表](spec/operations/release-checklist-0.0.1.md) · [rc.5 外部环境验收](spec/operations/external-acceptance-rc5.md) · [发版前 E2E 固定流程](frontend/e2e/README.md) · [压测与 SLO 基线](scripts/loadtest/README.md) · [安全与配置（开关矩阵 / 安全回归清单）](spec/operations/security-and-config.md)。
- 插件开发与接入：[`docs/plugin-development.md`](docs/plugin-development.md)。
- 协作约定（代码与 spec 同一提交更新、公开仓库脱敏红线、测试与部署约定）：[`AGENTS.md`](AGENTS.md)。
- 过程调研笔记保留在 [`.agent/notes/`](.agent/notes/) 与 [`.agent/topics/`](.agent/topics/)，最终结论沉淀到 `spec/`。

## 安全与公开仓库约定

- 本仓库为公开仓库：**任何被 Git 跟踪的文件都不得写入真实服务器地址/端口、账号、口令、Token、API Key、私钥或数据库/Redis 连接串**；只允许写环境变量名与占位符（见 [`.env.example`](.env.example) 与 [`spec/operations/security-and-config.md`](spec/operations/security-and-config.md)）。
- 扩展配置 secret、模型 API Key、外部底座密钥、MCP 上游凭据、渠道凭据等均使用 AES-256-GCM 加密保存，接口只回显配置状态、不回显明文；OAuth clientSecret / API Key / PAT 只存哈希与前缀；审计与日志自动脱敏。
- zip 插件与技能文件做路径规范化与大小校验；插件子进程环境变量默认只继承白名单（`PATH`/`HOME`/`TEMP` 等）+ 插件声明的配置。
- 生产部署请启用 HTTPS 并设置 `PLUGENTO_AUTH_COOKIE_SECURE=true`、强随机 `PLUGENTO_SECRET_KEY` 与网关内部 Token。
- 功能开关默认值、可选模块支持矩阵与 0.0.1 安全回归清单见 [`spec/operations/security-and-config.md`](spec/operations/security-and-config.md) §5.8/§6.1；依赖扫描见 `.github/dependabot.yml` 与 `.github/workflows/security-scan.yml`。

## 版本与路线图

- 当前版本：**`0.0.2-rc.1`**（已发布）；最新已发布 Release：**`0.0.2-rc.1`**（[`v0.0.2-rc.1`](https://github.com/xiaou61/Plugento/releases/tag/v0.0.2-rc.1)）。0.0.2-rc.1 发布说明见 [`.agent/notes/release-0.0.2-rc.1.md`](.agent/notes/release-0.0.2-rc.1.md)；rc.5 发布说明见 [`.agent/notes/release-0.0.1-rc.5.md`](.agent/notes/release-0.0.1-rc.5.md)。
- **0.0.2-rc.1 新增**：**运行异常巡检**（规则版 `run_anomalies` 定时/手动扫描、运行详情异常 Tab、异常转评测用例，ADR-0089）、**工具治理补齐**（可修正报错、参数顶层校验、`tool_search` 拆词与别名、返回瘦身约定，ADR-0090）、**统一后台任务中心与投递可靠性**（`background_jobs` 台账、退避重试/死信/幂等键与管理端任务中心，ADR-0091）、**安全护栏与 DLP**（关键词/正则拦截或脱敏、PII 脱敏、工具结果不可信边界，ADR-0092）、**成本与配额治理**（`model_prices` 计价、`cost_budgets` 日/月预算 429 硬停、成本报表，ADR-0093）、**性能可观测与 SLO 门禁**（TTFT、p50/p95/p99、耗时分解、`check-slo.mjs` 发版门禁，ADR-0094）、**评测中心 2.0**（LLM Judge / NOT_CONTAINS、性能基准、导出导入、坏例标注队列，ADR-0095）、**Agent 版本化与发布门禁**（不可变快照、字段级 diff、评测门禁发布、按会话灰度、回滚，ADR-0096）、**执行链路加速**（只读工具并行、网关租户隔离响应缓存、知识检索短缓存、缓存命中率，ADR-0097）、**容量与多实例收口**（单工作区并发/排队背压 429、调度 Redis 命名锁、ramp/soak 拐点报告工具，ADR-0098），以及对应管理端页面与测试。
- **rc.5**：**工作流 2.0**（并行步骤 / 子流程 / 模板 / 步骤超时重试 / 版本回滚与 dry-run / 管理端画布与运行回放，ADR-0075/0077/0084）、**开放平台**（PAT、出站 Webhook、OpenAPI 与 CLI、应用包导出导入与签名、OAuth2 应用、应用级 API Key、网页嵌入，ADR-0068/0070/0082/0085）、**群聊机器人 / 邮件推送 / 消息卡片 / 审批推送与渠道内回调 / 超时升级 / 成员待审批页**（ADR-0081/0086）、**ACL 组织单元主体 / 权限治理页 / 审计导出**（ADR-0069/0071）、**知识组织层 P0 与 Wiki**（ADR-0064/0065）、**PostgreSQL 多数据库方言**（ADR-0087）、统一 `Utils` 与运维 / QA / 发版工件（ADR-0066/0067/0072/0073/0078）。
- **rc.4**：意图与澄清 v2（[ADR-0044](spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，默认关闭）、会话所有者转移与分支协作（ADR-0054/0055）、多 Agent 工作流编排与条件分支（ADR-0045/0051）、提示词模板库（ADR-0060）、Agent 评测中心（ADR-0049）、插件草稿生成（ADR-0050）、知识库 v2 与跟随 Agent 绑定（ADR-0061/0062）、钉钉/飞书渠道（ADR-0046）、组织治理与 SCIM（ADR-0047）、OpenSandbox 可选沙箱后端（ADR-0036 A2/B2）、运行监控与可观测模块 + 监控大盘（ADR-0058）、动效头像 / 主题定制 / 命令面板 / Fluent 2 与 Carbon 模式（ADR-0053/0056/0057/0059）。
- **rc.3**：团队协作会话（角色、委托身份、Chat mode、实时与在场、站内通知、消息编辑/撤回、公开分享、跨工作区协作、通用 ACL）+ 工具与文档渐进披露 + 代码执行沙箱 + 交互式 HTML 产物 + 知识库 Phase 3（查询改写/Rerank、外部向量库、OCR、文档源、召回评测）+ 前端扩展点 2.0 + MCP 网关 OpenAPI 源 + Redis Pub/Sub 会话广播 + 系统设置分组导航，见 ADR-0034～ADR-0042。
- **rc.2**：企业身份联合（OIDC / 企业微信 / Mock OIDC）、企业微信双向渠道与互动卡片确认、Webhook 触发、知识库与引用溯源、统一上下文预算、会话摘要与长期记忆、`knowledge_search`/`memory_save`、平台运行设置、Agent 知识库绑定与多窗口 Token 配额、插件子进程环境变量白名单与运行隔离、槽位绑定按工作区生效、重新生成/运行反馈、双 VitePress 文档站。
- **rc.1**：微内核 + 14 槽位、多 Agent 与技能、插件全生命周期与卸载、MCP 网关（P0–P2 + Redis 共享状态 + Mock MCP）、模型路由网关、外部运行底座、定时任务、运行追踪与 OTLP、审计脱敏与保留清理、统一分页、白蓝企业 UI、CI 与 k6 压测脚本。
- **已知限制**：信创库（人大金仓 / openGauss）尚未真机烟测（ADR-0087）；Slack / Teams / Telegram / 微信客服渠道未接入（ADR-0086）；真多人并发压测报告、Playwright 真环境执行与真实 OIDC / 企微 / 钉钉飞书 / ACP / OpenSandbox 外部验收待目标环境执行；企业微信网页授权 / JS-SDK 可信域名需完成域名所有权与备案配置；0.0.1 为单后端实例部署承诺（ADR-0072），`PLUGENTO_CLUSTER_REDIS_URL` 仅扩展会话广播、会话锁与定时/后台任务调度命名锁；`features.workflow`、`features.knowledge`、`features.im-channel`、`features.wecom-channel`、`features.code-sandbox`、`features.intent`、`features.org`、`features.eval` 等可选模块默认关闭。
- **后续候选**：管理端 Trace 采样设置与多层 span 树、真实外部 ACP Agent / 企业微信 / IdP 生产联调、跨工作区/远程插件市场与计费、更多 IM 渠道适配。

## 贡献与许可

- 欢迎提交 Issue 与 Pull Request：大功能 / 大重构请先按模板开 Issue，小 bug 可直接切分支提 PR（有 Issue 时写 `Closes #N`）；请先阅读 [`CONTRIBUTING.md`](CONTRIBUTING.md)、[`AGENTS.md`](AGENTS.md) 与 [`spec/README.md`](spec/README.md)，涉及行为的改动请同步更新对应 `spec/` 文档与测试。
- 开源协议：[MIT License](LICENSE)。

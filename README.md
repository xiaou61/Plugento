<div align="center">

# Plugento

**插件化企业 Agent 工作台底座** —— 把企业已有系统接成插件，让业务人员用一句话把活干完。

[![Version](https://img.shields.io/badge/version-0.0.1--rc.4-2563eb)](https://github.com/xiaou61/Plugento/releases)
[![CI](https://github.com/xiaou61/Plugento/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/xiaou61/Plugento/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-25-orange)](backend/pom.xml)
[![Node](https://img.shields.io/badge/Node-20%2B-3c873a)](frontend/package.json)
[![Go](https://img.shields.io/badge/Go-1.26.2-00add8)](gateway/go.mod)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

[官网](https://xiaou61.github.io/Plugento/) · [技术架构文档](https://xiaou61.github.io/Plugento/docs/) · [业务使用手册](https://xiaou61.github.io/Plugento/manual/) · [演示副本](https://xiaou61.github.io/Plugento/demo/) · [设计规范（spec）](spec/README.md) · [插件开发指南](docs/plugin-development.md) · [发布记录](https://github.com/xiaou61/Plugento/releases)

</div>

---

## 为什么是 Plugento（Why）

企业要把 Agent 真正用起来，通常卡在四件事上：

- **系统割裂**：Excel、ERP、OA、财务、工单各有一套数据和权限，每接一个系统就要重写一遍 Agent 编排与鉴权。
- **过程不可控**：Agent 一旦查数据、写文件、改业务单，谁确认过、用了什么凭据、改了什么都说不清。
- **能力易锁定**：模型、工具协议、运行方式迭代很快，把厂商 SDK 和业务逻辑写死在一起，后面很难替换。
- **落地门槛高**：没有管理后台、成员权限、审计与运行追踪，只能停在 Demo 阶段。

**Plugento 的答案**：一个微内核 + 全可插拔槽位的企业 Agent 工作台。

- **微内核 + 14 个可替换槽位**：Harness、模型、工具、上下文、策略、存储、渠道、执行器、身份、扩展来源、遥测、UI 等能力都有契约与默认实现，可按需切换。
- **工具调用统一受控**：所有工具经 `ToolGateway`（策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送）；`community` 插件连只读工具也要确认，写操作必须用户确认后才执行。
- **插件化接入**：Excel 等本地插件、zip 上传/回滚/卸载、MCP 网关接入包、Python / TypeScript / Java 多语言 SDK，让业务系统变成可插拔能力。
- **模型与执行底座可替换**：OpenAI 兼容模型、独立模型路由网关（多 Provider/Key/路由/回退）、外部 Claude Code / Codex / Pi 运行底座（ACP + Docker 沙箱），不占用核心槽位。
- **可审计、可追踪、可运维**：审计与 Trace 分离；所有写操作与登录失败入审计（敏感字段自动打码），运行过程有步骤瀑布/事件/Trace ID，支持 OTLP 与 7/30/90 天分级保留。

> 面向需要把 Agent 落到真实业务里的团队：IT/实施在管理端配置模型、插件、Agent、运行底座与治理规则；业务人员在白蓝简约的工作台里上传文件、对话、确认写操作并下载产物。

## 界面预览

<p align="center">
  <img src="demo/rc1-walkthrough/images/14-workbench-home.png" alt="工作台：按 Agent 分组会话、对话主区与产物区" width="860">
</p>
<p align="center">
  <img src="demo/rc1-walkthrough/images/16-confirm-card.png" alt="写操作确认卡：人工同意或拒绝后才执行" width="860">
</p>
<p align="center">
  <img src="demo/rc1-walkthrough/images/12-agents-list.png" alt="管理端 Agent 市场：Agent 卡片、三步向导与 Token 配额配置" width="860">
</p>

## 官网与文档站

`docs/` 下维护一个官网单页站（Vite + 原生 HTML/CSS/TS，白蓝风）与两个 VitePress 文档站，均随 `master` 自动构建并发布到 GitHub Pages（含演示副本）：

| 站点 | 地址 | 内容 |
| --- | --- | --- |
| **官网** | [xiaou61.github.io/Plugento](https://xiaou61.github.io/Plugento/) | 第一落点：定位、核心能力、界面预览、月末供应商对账场景、架构速览、快速开始、文档入口、FAQ 与开源许可；自定义 Vite 单页站，白蓝风格：磁吸微内核（14 槽位模块吸合入场 + 连线电流 + 视差）、钉住视口的 3D 滚动「界面剧场」（相机镜头、四套剧本可换）、插槽实验台与 14 槽位横向走廊、能玩的 Bento 机关（源码 `docs/landing/`） |
| **技术架构文档** | [xiaou61.github.io/Plugento/docs](https://xiaou61.github.io/Plugento/docs/) | 直接渲染 [`spec/`](spec/README.md) 真源：产品、架构、数据模型、API、前端、扩展、运维与 ADR 决策记录（源码 `docs/architecture/`，`srcDir` 指向 `spec/`） |
| **业务使用手册** | [xiaou61.github.io/Plugento/manual](https://xiaou61.github.io/Plugento/manual/) | 面向业务人员与管理员：工作台、Agent 与 Token 配额、技能/插件、知识库、SSO 与企业微信、运行记录、定时任务与 FAQ（源码 `docs/manual/`） |
| **演示副本** | [xiaou61.github.io/Plugento/demo](https://xiaou61.github.io/Plugento/demo/) | 37 页可翻页演示「月末供应商对账」（原样发布 `demo/rc1-walkthrough/`） |

三站共用 SEO / GEO 基线：官网在 `docs/landing/index.html` 静态内置 description、canonical、OG 卡片与 JSON-LD，`public/` 提供 `sitemap.xml`、`robots.txt`、`llms.txt`；两个 VitePress 文档站共用 `docs/seo.mts`（每页 description、canonical、OG 卡片、JSON-LD、sitemap）（[ADR-0076](spec/adr/ADR-0076-official-site-and-seo-geo.md)、[ADR-0079](spec/adr/ADR-0079-official-site-custom-vite-three.md)、[ADR-0080](spec/adr/ADR-0080-official-site-white-blue-redesign.md)、[ADR-0083](spec/adr/ADR-0083-official-site-interactive-upgrade.md)、[ADR-0088](spec/adr/ADR-0088-official-site-cinema-scroll.md)）。

本地构建：`cd docs && pnpm install --frozen-lockfile && pnpm build`（同时构建三个站点）。

## 演示副本

用一个完整业务场景 —— **「月末供应商对账」** —— 串起成员、技能、模型、槽位、插件生命周期、MCP 网关、模型路由网关、Agent 三层向导、工作台工具确认、外部 Claude Code 底座、定时任务、运行追踪与操作日志审计：

- 演示剧本（37 页可翻页幻灯片 + PDF）：[`demo/rc1-walkthrough/`](demo/rc1-walkthrough/README.md)
- 逐页旁白脚本：[`narration.md`](demo/rc1-walkthrough/narration.md)
- 功能覆盖对照与实测记录：[`feature-coverage.md`](demo/rc1-walkthrough/feature-coverage.md)、[`verification.md`](demo/rc1-walkthrough/verification.md)

<p align="center">
  <img src="demo/rc1-walkthrough/images/18-run-done.png" alt="工作台月末对账：工具步骤、两次人工确认与产物下载" width="820">
</p>

## 核心能力（0.0.1-rc.5）

### rc.5 新增（0.0.1 正式版前最后一个 RC）

- **工作流 2.0 与可视化编排**（[ADR-0074](spec/adr/ADR-0074-hitl-workflow-approval.md) / [ADR-0075](spec/adr/ADR-0075-workflow-step-retry-timeout.md) / [ADR-0077](spec/adr/ADR-0077-workflow-versions-and-dry-run.md) / [ADR-0084](spec/adr/ADR-0084-workflow-parallel-subflow-and-canvas.md)）：并行步骤 `parallel`（1~8 子步骤并发、`fail`/`continue` 失败策略）、子流程步骤 `subflow`（`parent_run_id` 归属、防环、嵌套 ≤3）、内置工作流模板、Agent 步骤级超时/重试、审批节点增强（会签/或签、转交、审批意见、超时自动拒绝）、版本历史/回滚与 dry-run 试运行、管理端拖拽画布编排与运行轨迹回放。
- **开放平台与应用发布**（[ADR-0068](spec/adr/ADR-0068-personal-access-tokens.md) / [ADR-0070](spec/adr/ADR-0070-outbound-webhooks.md) / [ADR-0082](spec/adr/ADR-0082-app-package-export-import.md) / [ADR-0085](spec/adr/ADR-0085-open-platform-oauth-embed-and-signing.md)）：个人访问令牌 PAT、出站 Webhook 事件订阅（HMAC 签名与退避重试）、OpenAPI 3.0.3 描述与零依赖 CLI、应用包导出/导入（含技能与知识库引用）及 HMAC-SHA256 签名、OAuth2 `client_credentials` 应用与 scope 授权、应用级 API Key、网页嵌入（`widget.js` / `page` / `messages`，Origin 白名单、访客限流与会话隔离）。
- **多渠道群聊、主动推送与审批闭环**（[ADR-0069](spec/adr/ADR-0069-acl-org-subject-and-query.md) / [ADR-0071](spec/adr/ADR-0071-audit-log-export.md) / [ADR-0081](spec/adr/ADR-0081-proactive-push-scheduled-tasks.md) / [ADR-0086](spec/adr/ADR-0086-group-chat-email-cards-and-approval-push.md)）：企业微信/钉钉/飞书群聊 @机器人 → Run → 回复（群会话归属、消息去重、限流、群内确认策略）、邮件 SMTP 推送通道、统一消息卡片（飞书/钉钉渲染）、定时任务结果主动推送与投递记录重试/按来源过滤、审批待办推送与渠道内「同意/拒绝/转交」指令、超时升级提醒/通知、成员端「我的待审批」页；ACL 增加组织单元主体与统一查询/判定、管理端「权限治理」页、审计日志合规导出（XLSX/CSV/JSON）。
- **知识组织层 P0 与 Wiki**（[ADR-0064](spec/adr/ADR-0064-knowledge-organization-p0.md) / [ADR-0065](spec/adr/ADR-0065-knowledge-wiki-and-document-acl.md)）：分块修订与回滚、标签过滤、知识库 Wiki 编译/修订、文档级 ACL、MCP 工具范围与限流。
- **多数据库（PostgreSQL）**（[ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md) / [ADR-0087](spec/adr/ADR-0087-postgres-dialect-and-database-support-matrix.md)）：`PLUGENTO_DB_DIALECT=mysql|postgres` 方言开关、PostgreSQL 等价迁移链与 MyBatis `databaseId` 分叉、CI `backend-postgres` job 真库冒烟与信创支持矩阵。
- **运维、QA 与契约收口**（[ADR-0066](spec/adr/ADR-0066-ops-readiness.md) / [ADR-0067](spec/adr/ADR-0067-contract-freeze-and-deprecation-policy.md) / [ADR-0072](spec/adr/ADR-0072-deployment-topology-single-instance.md) / [ADR-0073](spec/adr/ADR-0073-unified-utils.md) / [ADR-0078](spec/adr/ADR-0078-slo-v1-and-prerelease-e2e.md)）：统一工具类 `Utils`、单后端实例部署承诺与拓扑提示、启动配置校验/健康探针/优雅停机、SLO v1 与发版前 E2E 固定流程、升级/备份/恢复 runbook、外部环境验收清单、契约弃用手册、0.0.1 发布检查表与依赖安全扫描工作流。

### 意图与澄清 v2（rc.4，默认关闭）

- **意图与澄清 v2**（[ADR-0044](spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，可选模块 `plugento-intent`，`features.intent` 默认关闭）：`intent.clarify=true` 时向 NATIVE Run 提供内置只读工具 `ask_user_question` 与 ≤100 tokens 澄清指引，主模型自行决定是否先问再干；Web 把该工具调用渲染为澄清问题卡片（选项按钮、多选、自由文本，回答作为下一条用户消息创建新 Run），企业微信渠道渲染为文本 + 编号并支持编号回复映射；`intent.shadow=true` 时只写 Trace 影子信号，`intent.fastPath` / `intent.embeddingRoute` 提供规则 / Embedding 快路提示（默认关闭）；离线评测脚本支持 `--mode tool`（v2 主路径）与 `--mode signal`（影子信号 + 阈值校准）。

### 多 Agent 工作流、提示词库与评测（rc.4）

- **多 Agent 工作流编排**（[ADR-0045](spec/adr/ADR-0045-multi-agent-workflow-orchestration.md) / [ADR-0051](spec/adr/ADR-0051-workflow-conditional-branches.md)，`features.workflow` 默认关闭）：可选模块 `plugento-workflow`，固定步骤串行（`agent` 步骤、`approval` 人工审批节点、`condition` 条件分支节点，`{{input}}`/`{{previous}}` 模板，条件支持 contains/notContains/equals/startsWith/endsWith 向后跳转），每个 Agent 步骤为触发者创建独立会话并发起普通 Run（复用确认卡、配额、审计与 Trace）；管理端新增「工作流编排」页（定义、运行、审批/取消与步骤详情）。
- **提示词模板库**（[ADR-0060](spec/adr/ADR-0060-prompt-template-library.md)）：管理端「提示词库」集中管理版本化系统提示词模板——草稿/线上双轨版本、变量 `{{name}}`、片段引用 `{{> key}}`（最多 5 层、禁止循环）、试渲染预览、内置模板导入与引用中删除保护；Agent、定时任务、Webhook 触发器与工作流步骤统一复用。
- **Agent 评测中心**（[ADR-0049](spec/adr/ADR-0049-agent-evaluation-center.md)，`features.eval` 默认关闭）：评测集绑定 Agent，用例按 CONTAINS/EXACT/REGEX 匹配，逐条发起真实 Run 并统计通过率与平均耗时，自动清理临时会话。
- **插件草稿生成**（[ADR-0050](spec/adr/ADR-0050-plugin-draft-generation.md)）：按受控模板预览并生成 Python MCP 工具插件草稿（`/api/v1/extensions/drafts/preview|install`），走现有 zip 校验、版本归档、安装与审计链路。

### 知识库 v2 与开放接入（rc.4）

- **知识库 v2**（[ADR-0061](spec/adr/ADR-0061-knowledge-v2.md)）：检索流水线（宽召回加权 RRF → 证据判断/外部 Rerank → 深度模式多跳扩展 → 父段/邻块注入）、异步索引队列（pptx / 图片 OCR / 音频 ASR、上传去重、多 Embedding Profile）、连接器（`confluence` / `feishu-docx` / `http-json` / `web`）与定时同步、检索调试/评测集/知识缺口/检索日志、KB 级 ACL、访问令牌与无状态 MCP 端点 `/api/v1/mcp`（`knowledge_search` / `knowledge_fetch`）。
- **知识库跟随 Agent 绑定**（[ADR-0062](spec/adr/ADR-0062-knowledge-bound-to-agent.md)）：工作台移除独立「问知识库」页面，`/api/v1/agents` 目录透出 `knowledgeBaseKeys`，会话头部展示当前 Agent 绑定的知识库。

### 会话分支、渠道与组织治理（rc.4）

- **会话所有者转移与成员自离**：Owner 可在分享弹窗把成员设为所有者（原所有者降为编辑者并写 `NOTICE(owner-transferred)`）；共享成员可退出会话（`DELETE /api/v1/sessions/{id}/members/me`）。
- **会话分支协作**（[ADR-0054](spec/adr/ADR-0054-session-branch-collaboration.md) / [ADR-0055](spec/adr/ADR-0055-session-branch-complete-mechanism.md)）：「创建分支」继承父会话成员、独立事件/上下文/配额并挂为侧栏分支树；支持「采纳到主线」（产物合并、冲突策略与 cherry-pick 事件）、分支配额与工作流自动分支。
- **钉钉 / 飞书机器人渠道**（[ADR-0046](spec/adr/ADR-0046-enterprise-im-channels.md)，`features.im-channel` 默认关闭）：可选模块 `plugento-channel-im`，单聊回调验签/解密/去重、消息触发 Run、文本确认与澄清编号问答，密钥加密保存、只写不回显。
- **组织治理与 SCIM**（[ADR-0047](spec/adr/ADR-0047-org-governance-scim-and-policy-templates.md)，`features.org` 默认关闭）：可选模块 `plugento-org`，组织单元树、SCIM 2.0 入站 Users/Groups 同步（令牌只存哈希）、组织级策略模板一键应用到平台设置。

### 运行底座、可观测与体验（rc.4）

- **OpenSandbox 可选沙箱后端**（[ADR-0036](spec/adr/ADR-0036-sandbox-backend-and-code-execution.md) A2/B2，默认仍 DOCKER / 本地 Docker）：外部 Agent 新增 `OPENSANDBOX` 沙箱模式（配置 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL` 后可选）——每会话复用远程沙箱、镜像内置 ACP WebSocket 桥（`docker/agent-runtime/plugento-acp-ws-bridge.mjs`）、附件与命令配置经 execd 文件 API 上传；代码执行新增 `OpenSandboxCodeSandboxRuntime`（`PLUGENTO_CODE_SANDBOX_RUNTIME=opensandbox`），按 Run 复用 Code Interpreter 沙箱与 Python Jupyter 上下文。
- **运行监控与可观测**（[ADR-0058](spec/adr/ADR-0058-observability-module-and-realtime-dashboard.md)）：运行追踪 / OTLP / 实时指标拆为可选模块 `plugento-observability`（`features.observability` 默认开启），管理端新增「监控大盘」实时大屏（KPI、趋势、工具 Top、最近运行与追踪管线，3 秒轮询）。
- **工作台与管理端体验**：Agent 动效头像（[ADR-0056](spec/adr/ADR-0056-animated-agent-avatar-bloub.md)，Bloub WebGL 2 懒加载并回退静态图标，管理端向导图标字段实时预览）、白蓝/暖白主题定制（[ADR-0053](spec/adr/ADR-0053-workbench-white-blue-and-theme-customization.md)）、命令面板与拖拽排序（[ADR-0057](spec/adr/ADR-0057-command-palette-and-sortable-list.md)）、Fluent 2 工作台与 Carbon 管理端模式（[ADR-0059](spec/adr/ADR-0059-fluent2-workbench-and-carbon-admin-patterns.md)）、管理端 JsonView；模型路由网关新增客户端取消语义（`CANCELLED` 不计入失败，流式结束标记后断开记完成）。

### 团队协作会话与协作增强（rc.3）

- **会话共享与角色量表**：会话从「一人私有」扩展为同工作区成员按角色共享——`Viewer`（只读）/ `Participant`（聊天与发起 Run）/ `Editor`（可撤回他人消息、确认或取消任意 Run、回退/分叉/重新生成）/ `Owner`（管理成员与删除会话）；`session_members` 分享、非成员统一 404 不泄露；深链 `/chat/:sessionId` 与分享弹窗。
- **委托身份与发起人配额**：Run 记录 `initiator_user_id`，个人记忆注入、`memory_save`、工具上下文与用户 Token 配额/用量汇总均按 Run 发起人计算，共享会话不会错记或泄露所有者的记忆与配额。
- **Chat mode 与 `@Agent`**：`CHAT_MESSAGE` 人类消息不建 Run（不写入 `messages`），显式 `@Agent` 才唤起 Agent；未读聊天以 `<chat>` 定界摘要附在下一次输入前（≤100 条，水位持久化不重播）。
- **会话级实时与在场**：`GET /api/v1/sessions/{id}/events/stream` 回放 + 实时 `session.event` 帧与 `presence.updated` 在线在场；成员被移除或会话删除即时断流。
- **站内通知**：`@成员` 提及与会话共享写入通知中心，支持铃铛未读数、单条已读与全部已读；仅向会话成员发通知，防通知注入。
- **消息编辑与撤回**：聊天消息可原地编辑（仅发送人本人）与撤回（发送人或 Editor+），撤回后 payload 标 `recalled:true` 并经会话 SSE 广播更新。
- **免登录公开分享链接**：Owner 创建/撤销分享链接（1~8760 小时或留空永久有效），token 明文只返回一次、库内只存 SHA-256，只读 `/share/:token` 页面不含成员与归属信息。
- **跨工作区协作与通用 ACL**：成员目录支持 `scope=all` 跨工作区选人；`acl_entries` 通用 ACL 引擎首期接入 Agent 使用权限（DENY 拦截创建会话并过滤 `/agents` 目录）。

### 工具与文档渐进披露（rc.3）

- **工具渐进披露**（[ADR-0035](spec/adr/ADR-0035-progressive-tool-and-doc-disclosure.md)，`tools.progressive` 默认关闭）：开启后 NATIVE Run 初始只下发常驻工具（模块内置工具、点名技能声明工具与 `tool_search`/`tool_describe`），其余已授权工具折叠进 `【可用工具目录】`（按 `origin` 命名空间，受 `tools.catalogMaxTokens` 限制），按需 describe 展开 schema 并 pin 到本 Run；Trace `context.budget` 记录工具 schema token 占比。
- **技能/文档渐进披露**（`skills.progressive` 默认关闭）：未点名绑定技能只注入一行大纲，模型通过只读 `skill_read` 按章节读取（仅限当前 Agent 绑定范围，不提供任意路径读取）。

### 代码执行沙箱与交互式 HTML 产物（rc.3）

- **代码执行可选模块**（`plugento-code-sandbox`，`features.code-sandbox` 默认关闭）：为 NATIVE Agent 提供 `python_run` 工具（默认每次调用走确认卡），在按 Run 隔离的本地 Docker Python 容器中执行（无网络、无宿主挂载、降权运行、超时与输出截断、Run 结束回收）。
- **沙箱后端可插拔**：外部 Agent 沙箱抽象为 `SandboxBackend` 契约，内置 LOCAL / DOCKER 行为不变，OpenSandbox 远程后端 / Code Interpreter 作为可选实现（rc.4 落地）。
- **交互式 HTML 产物**（[ADR-0039](spec/adr/ADR-0039-interactive-sandbox-html-widget.md)）：内置工具 `html_widget` 生成版本化 HTML 小组件，严格 CSP + `sandbox` iframe 渲染，`widget:message` 将结果回传输入框。

### 知识库 Phase 3（rc.3）

- 查询改写与 Rerank（平台设置 `knowledge.queryRewrite` / `knowledge.rerank`，默认关闭）、外部 `VectorIndex` 向量库、外部 OCR、Markdown 表格感知分块（保留表头）、`http-json` 文档源登记与同步（重复同步按同名 + 校验和幂等）、召回质量评测（Top1 / Recall / MRR）。

### 扩展点、MCP 网关 OpenAPI 源与多实例集群（rc.3）

- **前端扩展点 2.0**（[ADR-0041](spec/adr/ADR-0041-frontend-extension-points-2.md)）：`@plugento/plugin-ui` 提供受控插槽注册表（`message.action` / `composer.toolbar` / `session.sidebar` / `run.detail.tab` / `settings.section` / `file.previewer`），内置聊天消息复制走同一接口。
- **MCP 网关 OpenAPI 源**（[ADR-0042](spec/adr/ADR-0042-mcp-gateway-openapi-source.md)）：新增第三类 Server 源 `openapi`，OpenAPI JSON 解析为 operation 列表，管理员白名单暴露工具，SSRF 默认拦截回环与私网地址（`PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE=false`）。
- **多实例集群**（[ADR-0038](spec/adr/ADR-0038-cluster-session-broadcast-and-lock.md)）：可选 `PLUGENTO_CLUSTER_REDIS_URL` 启用 Redis Pub/Sub 会话事件广播与分布式会话锁（默认单实例零依赖）。0.0.1 正式版整体仍为**单后端实例**部署承诺（[ADR-0072](spec/adr/ADR-0072-deployment-topology-single-instance.md)），该变量只扩会话广播与会话锁，不代表完整多实例支持。
- **管理端系统设置中心**：系统设置改为左侧分组导航 + 跨分组搜索 + 单条/分组恢复默认 + 粘性保存条，功能开关与参数分组展示，新增渐进披露、知识库 Phase 3 与代码执行沙箱等 rc.3 设置项。

### 工作台与多 Agent

- **多 Agent 与技能市场**：工作区可维护多个 Agent（三步向导、图标上传、模板市场），每个 Agent 可组合多个技能、限定可用插件（`plugin_keys`）并绑定知识库（`knowledgeBaseKeys`）；示例内置 5 个 Agent 模板与 5 个技能模板。
- **Agent Token 配额（rc.2）**：支持按 5 小时（滚动）/周（自然周）/月（自然月）配置 Token 上限（单位 M）；可设全站共享额度与每用户默认额度，并支持在「用户额度」弹窗为单个用户单独提额或调整；任一窗口用尽拒绝新 Run，已运行中的回答允许完成。
- **流式会话与过程可见**：SSE 流式返回文本，工具调用以步骤卡片实时展示（入参/结果/耗时），写操作前弹出确认卡，产物在右侧下载；助手消息用 Markdown 渲染（表格横滚、代码高亮/复制、KaTeX 公式、Mermaid 图示、原文/渲染切换）；知识引用 `[n]` 可点击打开「引用来源」抽屉；会话纪要卡片可手动刷新，顶栏「记忆」抽屉管理工作区共享/个人长期记忆。
- **会话时间线与运行控制**：思考/计划/工具/通知从 `session_events` 完整恢复；同会话排队与取消、上下文清空/压缩/分叉、回退、重新生成、有帮助/没帮助反馈；顶栏「办公模式/编码模式」切换（办公模式展示业务化工具摘要，编码模式展示原始参数 JSON），支持三栏拖拽调宽与拖拽文件上传。
- **知识引用与引用来源**：回答中的引用角标可点击打开「引用来源」抽屉，侧栏同时保留「知识引用」列表；引用只来自实际命中的知识分块并保存片段快照。
- **文件与产物**：上传 Excel/CSV 等附件，插件产出文件经 `ArtifactCollector` 登记并可下载。
- **上下文预算**：按 Agent 模型的 `context_window` 80% 统一裁剪历史，对知识块（≤25% 窗口）、记忆（≤10% 窗口）与每步工具结果分别限预算，长会话与多轮工具调用不撑爆上下文窗口。

### 企业接入与触发（rc.2）

- **企业身份联合**：通用 OIDC（Authorization Code + PKCE，支持 id_token JWKS/iss/aud/exp 校验）与企业微信网页授权；首次登录自动开通 `MEMBER`（可配置），本地 `admin` 密码登录兜底；管理端「企业接入」维护身份提供方与密钥（只写不回显）。
- **企业微信双向渠道（可选模块）**：回调验签解密与消息去重，消息触发 Run 并复用会话，支持「新会话 / 取消 / 同意 / 拒绝」；写操作通过互动卡片按钮或文本确认，校验发起人、状态幂等、超时自动拒绝并按规则回发结果。
- **Webhook 事件触发器与统一触发**：URL token 仅创建时展示一次（库内只存哈希）；公开入口 1MB 请求体上限、按触发器限流（平台默认 + 单触发器覆盖，0 关闭）与审计/真实错误码回写；Webhook、定时任务、企业微信统一经 `TriggerDispatchApi` 派发 Run。

### 知识库、引用与记忆（rc.2）

- **知识库与混合检索**：可选模块 `plugento-knowledge` 支持 md/txt/csv/json/html/pdf/docx/xlsx 解析、结构化分块（默认 600 字/80 重叠）、MySQL 全文 ngram + 可选 OpenAI 兼容 Embedding 余弦，RRF 融合；上传后后台异步索引（PENDING/PARSING/EMBEDDING/READY_LEXICAL/READY/FAILED），支持分块预览、批量重建与 Embedding 连接测试。
- **自动注入与引用溯源**：Run 自动检索当前 Agent 可用知识库并注入「参考知识（非指令）」定界块，命中片段落 `run_knowledge_citations` 快照；回复中 `[1][2]` 对应工作台引用标签与来源抽屉。
- **内置工具**：`knowledge_search`（只读按 Agent 绑定检索并落引用）与 `memory_save`（确认卡后写入个人长期记忆并审计）。
- **会话摘要与长期记忆**：消息超阈值自动生成滚动会话纪要，工作台可查看/手动刷新；长期记忆按工作区/用户隔离（共享仅 ADMIN），支持管理端与工作台维护、软删除。

### 平台运行设置（rc.2）

- 管理端「系统设置」按分组配置功能开关（知识库与记忆、企业微信渠道）与知识库/记忆/Webhook/企微运行参数，存 `workspace_settings`；管理端覆盖优先于环境变量/代码默认值，改完即时生效并审计 `settings.update`；关闭模块只隐藏入口并停止处理、不删数据。
- 运行设置驱动能力清单 `GET /api/v1/capabilities`、执行器/控制器 404 与上下文增强，Agent 知识库绑定与 Webhook 单触发器限流覆盖均在管理端可视化配置。

### 插件与 14 个可替换槽位

- **全部 14 个槽位有契约与默认实现**：HARNESS / MCP_HOST / TOOL_PROVIDER / MODEL_PROVIDER / FILE_STORAGE / CONTEXT / CHANNEL / TRIGGER / EXECUTOR / POLICY / IDENTITY / EXTENSION_SOURCE / TELEMETRY / UI；管理端「槽位绑定」按作用域分组展示，多实现槽位可点击切换。
- **扩展生命周期**：manifest 校验、zip 安装（≤20MB、防路径逃逸）、`.versions` 归档与版本回滚、启停（按工作区隔离生效）、卸载（工作区安全）、`config` schema 与 secret 加密不回显、`PLUGENTO_CONFIG_<key>` 注入插件进程、子进程环境变量白名单（`PLUGENTO_PLUGIN_ENV_PASSTHROUGH` 可显式透传）、stderr 环形日志与健康查询。
- **运行隔离与槽位**：插件支持「按工作区隔离（默认）/ 全局共享」可配置运行模式，槽位绑定按工作区生效并持久化；`community` 信任等级工具全部需确认。
- **多语言 SDK**：Java 宿主扩展 SDK、Python / TypeScript / Java MCP stdio 插件 SDK、渠道 SDK、`@plugento/plugin-ui` iframe UI SDK 与 ACP Harness 适配。

### MCP 网关（独立 Go 服务，可选）

- 统一登记远程 Streamable HTTP/SSE 或网关托管 stdio 的 MCP Server，向上提供工具发现与调用代理（`/v1/mcp/tools/list`、`/v1/mcp/tools/call`）。
- 凭据 AES-256-GCM 加密；支持 Server 级默认凭据、**工作区凭据覆盖**、**OAuth Client Credentials / RFC 8693 Token Exchange / OBO** 令牌换取与缓存。
- 治理：每 Server 限流（429）、连续失败熔断（503 + 半开探测）、后台健康探测；每次调用发布 SSE 实时流转事件，调用日志按 `runId`/`toolCallId` 过滤。
- 产物回调：网关收集产物并上传到 Plugento，登记为工作台可下载产物。
- 多实例：配置 `PLUGENTO_MCP_GATEWAY_REDIS_URL` 后配置/凭据/日志/限流/熔断/事件共享到 Redis。
- 管理端「MCP 网关」菜单经后端代理无感嵌入，支持查看工具、单工具试调用、工作区凭据、OAuth/OBO 配置、调用日志与实时流转图。
- 自带 Mock MCP Server（`mcp-gateway/cmd/plugento-mock-mcp`，8 个工具 + 模拟 OAuth 令牌端点），用于联调与演示。

### 模型路由网关（独立 Go 服务，可选）

- OpenAI 兼容数据面：`/v1/chat/completions`、`/v1/responses`、`/v1/models`。
- Provider 与多 Key 池（AES-256-GCM 加密）、模型别名/上下文窗口/路由优先级与权重、客户端虚拟 Key 与模型白名单。
- 首字节前失败自动切换 Key / 路由并冷却；请求日志、Token/缓存/TTFT 统计、上下文窗口分块计量与 SSE 实时流转图。
- 管理页（`@plugento/gateway-admin`）嵌入管理端「路由网关」，复用 HttpOnly Cookie 会话，经 `/api/v1/admin/gateway/**` 代理访问。

### 外部 Agent 运行底座（可选模块，默认关闭）

- 新建/编辑 Agent 时可选择运行底座：自建 NATIVE，或 Claude Code / Codex / Pi 外部底座。
- 外部底座经 ACP 协议在 Docker 云端沙箱中执行，使用统一镜像 `docker/agent-runtime/`（`plugento-agent-runtime:latest`）；支持权限档（`READ_ONLY` / `WORKSPACE_WRITE` / `FULL_AUTO`）与密钥环境变量加密保存。
- 工作台统一展示「外部」标签、流式文本与工具卡片；运行记录与审计同样可查。

### 定时任务

- 管理端按 Cron 表达式（UTC，6 段）创建定时触发器，到期以创建者身份向绑定会话发起 Run。
- `last_run_at` 原子 claim 防止多副本重复触发；Run 异步执行，终态回写 `lastRunAt` / `lastError`；关联会话不存在时自动停用任务。
- 相邻执行间隔不得快于调度轮询间隔（默认 15s，可配）。

### 运行追踪与审计

- **Agent 运行追踪**：独立 `trace_runs` / `trace_spans` / `trace_events`（Trace 连接池可独立库）；热路径 `TraceRecorder` 入队（Redis Streams 或内存队列）→ `TraceWorker` 批量写库；Redis Streams 周期 `XAUTOCLAIM` 接管 pending 消息（默认 30s）。
- **OTLP**：HTTP JSON / Protobuf 入口 `POST /v1/traces` 与 gRPC 4317；分级采样（默认 0.2，错误/Run 摘要/确认事件始终保留）；7/30/90 天分级清理。
- **运行详情**：步骤瀑布图、事件时间线、关联审计日志三 Tabs，与审计详情互链。
- **可观测可选模块（rc.4）**：运行追踪/OTLP/实时指标已拆为独立可选模块 `plugento-observability`（`features.observability` 默认开启）；管理端新增「监控大盘」实时大屏（KPI、运行/Token/调用趋势、工具 Top、最近运行与追踪管线状态，每 3 秒刷新）。
- **操作审计**：登录/失败/登出与所有写操作通过 `@AuditAction` 统一入 `audit_logs`；请求参数与 before/after 变更自动脱敏（密码、令牌、密钥等打码）；支持按关键字/动作/结果筛选与详情抽屉。
- **审计保留清理**：`PLUGENTO_AUDIT_LOG_RETENTION_DAYS`（默认 `0`=不清理）>0 时定时清理过期日志。
- **用量统计**：按模型调用记录 Prompt/Completion Tokens 与耗时汇总及明细。

### 管理、安全与前端

- 服务端不透明会话 + HttpOnly Cookie（`SameSite=Lax`、空闲超时/绝对有效期、登出即吊销）、同源 CSRF 校验、本地账号 BCrypt、工作区成员 `ADMIN` / `MEMBER` 角色隔离。
- 所有列表统一 `PageResult` + `PagedTable`（10/20/50、总数、跳页）；敏感字段用 `SecretBox`（由 `PLUGENTO_SECRET_KEY` 派生 AES-256-GCM），接口只回显 `hasApiKey` / `configuredSecrets`。
- 前端 `@plugento/ui` 基于 Ant Design 6 / Ant Design X 2 / ProComponents 3 的白蓝简约企业主题；业务应用只从 `@plugento/ui` 导入组件。

## 架构速览

```text
工作台 /admin/（React）                    工作台 /（React）
        │  HttpOnly Cookie                      │
        └────────────── nginx ──────────────────┘
                         │ /api /v1/traces /actuator
              ┌──────────▼──────────┐
              │   plugento-web      │  REST / SSE / 鉴权 / 静态托管
              ├─────────────────────┤
              │   plugento-kernel   │  微内核：14 槽位 · ToolGateway · Policy · Confirmation
              ├──────────┬──────────┤
              │ account  │ builtin-*│  Harness / MCP Host / OpenAI 兼容模型 / 本地存储
              └────┬─────┴────┬─────┘
       MySQL 8（业务）    Trace 存储（MySQL + Redis Streams）
       + 可选外部模块：plugento-external-agent（ACP + Docker 沙箱）
       + 可选业务模块：plugento-observability（运行追踪与监控大盘） / plugento-channel-wecom（企业微信渠道） / plugento-knowledge（知识库与记忆） / plugento-code-sandbox（代码执行） / plugento-intent（意图与澄清）
       + 可选 Go 服务：gateway（模型路由） / mcp-gateway（MCP 代理）
```

- 后端 16 个 Maven 模块：`plugento-common`、`plugento-kernel-api`（不依赖 Spring）、`plugento-kernel`、`plugento-account`、`plugento-builtin-*`（harness / mcp / llm / files）、`plugento-web`、`plugento-extension-sdk-java`、`plugento-external-agent`、`plugento-channel-wecom`、`plugento-knowledge`、`plugento-code-sandbox`、`plugento-intent`、`plugento-app`。
- 模块边界：跨模块只允许 import 对方 `.api.` 包（`plugento-app` 装配豁免）；`ModularityTest`、`ArchitectureGuardTest`、`ModuleRegistryTest` 守卫架构约束。
- 数据与接口细节见 [`spec/architecture/overview.md`](spec/architecture/overview.md)、[`spec/architecture/data-model.md`](spec/architecture/data-model.md)、[`spec/api/api.md`](spec/api/api.md)。

## 快速开始

### 前置要求

- JDK 25、Maven 3.9+
- MySQL 8（需要 Redis 可选：Trace Streams 与 MCP 网关共享状态使用）
- Python 3.12 + `openpyxl==3.1.5`（Excel 插件；`pip install openpyxl==3.1.5`）
- Node 20+ / pnpm（前端构建与开发）
- Go 1.26.2（仅构建可选网关时需要）
- Docker（仅外部 Agent 运行底座需要）

### 1. 构建后端与前端

```bash
git clone https://github.com/xiaou61/Plugento.git
cd Plugento

# 后端可执行 jar（产物：backend/plugento-app/target/plugento-app-0.0.1-rc.5.jar）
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

java -jar backend/plugento-app/target/plugento-app-0.0.1-rc.5.jar --spring.profiles.active=dev
```

- `dev` profile 会加载 `db/devdata` 的本地开发种子账号：`admin` / `plugento-dev`（**仅本地开发**）。
- 默认监听 `8080`（`PLUGENTO_PORT` 可改）；健康检查 `GET /actuator/health`。
- 启动时 Flyway 自动建表/迁移（`classpath:db/migration/mysql`；新装从 rc.3 全量基线 `V20261224000000__baseline_rc3.sql` + 后续增量执行，老库按 [ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md) 归档规则升级）。

### 3. 启动前端（开发模式）

```bash
cd frontend
pnpm --filter @plugento/web dev      # 工作台 http://localhost:5173
pnpm --filter @plugento/admin dev    # 管理端 http://localhost:5174/admin/
```

Vite 已把 `/api` 代理到 `http://127.0.0.1:8080`。生产部署由 nginx 同源托管 `apps/web/dist`（`/`）与 `apps/admin/dist`（`/admin/`）并反代 `/api/`、`/v1/traces`。

### 4. 可选：启动两个 Go 网关与外部运行底座

- **模型路由网关**：见 [`gateway/README.md`](gateway/README.md)；启动后在 Plugento 环境变量设置 `PLUGENTO_GATEWAY_ENABLED=true`、`PLUGENTO_GATEWAY_URL=http://127.0.0.1:9000`、`PLUGENTO_GATEWAY_ADMIN_TOKEN=<内部 Token>`，管理端出现「路由网关」菜单。
- **MCP 网关**：见 [`mcp-gateway/README.md`](mcp-gateway/README.md)；设置 `PLUGENTO_MCP_GATEWAY_ENABLED=true`、`PLUGENTO_MCP_GATEWAY_URL=http://127.0.0.1:9100`、`PLUGENTO_MCP_GATEWAY_TOKEN=<内部 Token>` 与回调地址 `PLUGENTO_MCP_GATEWAY_CALLBACK_URL`，管理端出现「MCP 网关」菜单。联调可用内置 Mock MCP：`cd mcp-gateway && PLUGENTO_MOCK_MCP_ADDR=127.0.0.1:9200 go run ./cmd/plugento-mock-mcp`。
- **外部 Agent 运行底座**：构建沙箱镜像 `docker build -t plugento-agent-runtime:latest --build-arg NODE_IMAGE=node:22-bookworm-slim --build-arg NPM_REGISTRY=https://registry.npmjs.org docker/agent-runtime`，然后设置 `PLUGENTO_EXTERNAL_AGENTS_ENABLED=true`；管理端出现「运行底座」菜单，详见 [`docker/agent-runtime/README.md`](docker/agent-runtime/README.md)。

### 5. 使用流程（管理员 → 业务人员）

1. 管理员登录 `/admin/`：在「成员管理」添加业务员（`MEMBER`）；在「模型配置」添加 OpenAI 兼容模型（API Key 只写不回显）；按需在「插件管理」上传 zip 插件或「从 MCP 网关接入」；在「Agent 市场」用三步向导创建 Agent（图标、分类、运行底座、技能、可用插件、系统提示词）；在「定时任务」按需建 Cron 任务。
2. 业务人员登录 `/`：选择 Agent 新建会话 → 上传 Excel 等文件 → 发送自然语言任务 → 查看工具调用过程 → 在确认卡上同意/拒绝写操作 → 在右侧下载产物。
3. 管理员在「运行记录」「用量统计」「操作日志」查看步骤瀑布、事件、关联审计、Token 用量与脱敏后的操作详情；在「路由网关」「MCP 网关」查看实时流转与调用日志。

更多权限、接口、错误码与审计动作见 [`spec/api/api.md`](spec/api/api.md)、[`spec/frontend/ux.md`](spec/frontend/ux.md)。

## 开发与测试

```bash
# 后端测试（真实 MySQL 测试库；连接只放 backend/config/test-db.local.env，勿提交）
./scripts/test-db.sh mvn -B -pl plugento-app -am test

# 只跑受影响测试
./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=AdminApiIntegrationTest,ChatFlowIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false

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

# 线上 API 全功能回归（针对已部署环境，72 个检查点；结果写入 scripts/e2e/api-results.json）
# 需要：本机可 ssh 到部署机（默认别名 quick-server，可用 E2E_SSH_HOST 覆盖）、Node 18+；
#       部署机上有 /opt/plugento-app/ADMIN_CREDENTIALS.txt 与 MYSQL_ROOT_PASSWORD.txt、MySQL 端口 3308、python3；
#       管理员凭据可用 E2E_ADMIN_USER / E2E_ADMIN_PASSWORD 覆盖；模型上游不可用时依赖真实模型调用的检查点记 SKIP
E2E_BASE=https://<host>:<port> E2E_SSH_HOST=quick-server node scripts/e2e/api-e2e.mjs

# 压测脚本（k6，仅隔离环境）
k6 run scripts/loadtest/k6-chat-flow.js -e BASE_URL=http://localhost:8080 -e LOADTEST_USERNAME='<user>' -e LOADTEST_PASSWORD='<password>'
```

- 测试库约定：本机 MySQL 不动，默认用服务器上的远程测试库 `plugento_test`（共享资源，同一时刻只跑一轮）；URL 指向本机时 `test-db.sh` 自动派生独占库并清理。详见 [`spec/operations/testing-and-delivery.md`](spec/operations/testing-and-delivery.md)。
- CI（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）：后端测试（MySQL 8 service）、模型路由网关 / MCP 网关 Go 测试、前端构建与 SDK 检查。
- 固定架构守卫：`ModularityTest`、`ArchitectureGuardTest`、`ModuleRegistryTest` 随测试自动运行。
- 线上 API 回归脚本 [`scripts/e2e/api-e2e.mjs`](scripts/e2e/api-e2e.mjs)：针对已部署环境的 72 个检查点全功能回归，参数、前置条件与结果文件说明见 [`scripts/e2e/README.md`](scripts/e2e/README.md)。

## 项目结构

```text
backend/                   Java 25 + Spring Boot 4.1.1，Maven 14 模块
  plugento-common/         零依赖通用工具（JSON / 摘要 / 文本 / 错误 / 数字解析 / TokenEstimates）
  plugento-kernel-api/     槽位契约、REST/SSE 模型与事件（不依赖 Spring）
  plugento-kernel/         微内核运行时（槽位、工具网关、策略、追踪、定时任务、ContextBudget 等）
  plugento-account/        账号 / 工作区 / 成员 / 会话认证 / 企业身份联合（OIDC / 企业微信）
  plugento-builtin-*/      默认 Harness / MCP Host / OpenAI 兼容模型 / 本地存储
  plugento-web/            REST / SSE / 鉴权 / 内部回调 / 管理端代理
  plugento-extension-sdk-java/  Java 扩展 SDK
  plugento-external-agent/ 可选外部 Agent 模块（ACP + Docker 沙箱，默认关闭）
  plugento-channel-wecom/  可选企业微信双向渠道模块（默认关闭，平台设置可开）
  plugento-knowledge/      可选知识库与长期记忆模块（默认关闭，平台设置可开）
  plugento-code-sandbox/   可选代码执行模块（python_run，本地 Docker Python 容器，默认关闭）
  plugento-intent/         可选意图与澄清模块（内联澄清工具 + 可选影子信号，默认关闭）
  plugento-app/            启动、Flyway、守卫测试、集成测试
frontend/                  pnpm workspace
  apps/web/                工作台（React 19 + @plugento/ui）
  apps/admin/              管理端（含 Agent/插件/槽位/运行/审计/定时任务）
  apps/gateway/            模型路由网关管理 UI（嵌入 Go 二进制）
  packages/core|ui|gateway-admin|plugin-ui  共享 API/SSE、组件库、网关管理、插件 UI 协议
gateway/                   独立 Go 模型路由网关（数据面 + 管理面 + 内嵌管理 UI）
mcp-gateway/               独立 Go MCP 网关（含 plugento-mock-mcp 联调服务）
plugins/                   工具插件：excel（对账）、text-tools（示例）、_template（模板）
sdk/                       Python / TypeScript / Java 插件 SDK、渠道 SDK、UI SDK、Harness 适配
docker/agent-runtime/      外部运行底座统一镜像（Claude Code / Codex / Pi ACP 包装）
docs/                      官网单页站（landing，Vite + 原生 HTML/CSS/TS，白蓝风）与两个 VitePress 文档站（architecture 直出 spec、manual 业务使用手册）与插件开发指南
spec/                      设计与规范真源（product / architecture / api / frontend / agents / extensions / operations / adr）
demo/rc1-walkthrough/      rc.1 演示副本（剧本、截图、PDF、旁白、实测记录）
scripts/                   测试辅助脚本 test-db.sh、压测脚本 loadtest/、线上 API 回归 e2e/
```

## 文档与设计规范

- **在线文档站**：[官网](https://xiaou61.github.io/Plugento/)、[技术架构文档](https://xiaou61.github.io/Plugento/docs/)（直接渲染 `spec/`，随代码同步）与 [业务使用手册](https://xiaou61.github.io/Plugento/manual/)（面向业务人员与管理员）。源码在 `docs/landing/`、`docs/architecture/` 与 `docs/manual/`，本地构建：`cd docs && pnpm install && pnpm build`。
- **[`spec/`](spec/README.md)** 是设计与规范真源：做了什么、为什么这样设计、契约是什么、哪些决策已拍板都在这里；目录分为 `product/`、`architecture/`（含图）、`api/`、`frontend/`、`agents/`、`extensions/`、`operations/` 与 [`adr/`](spec/adr/README.md)（ADR-0001 ～ ADR-0067）；0.0.1 对外契约冻结与弃用政策见 [ADR-0067](spec/adr/ADR-0067-contract-freeze-and-deprecation-policy.md) 与操作手册 [`spec/api/deprecation-policy.md`](spec/api/deprecation-policy.md)。
- **运维、测试与发布入口**：[测试与交付](spec/operations/testing-and-delivery.md) · [升级 / 备份 / 恢复 Runbook](spec/operations/upgrade-backup-restore-runbook.md) · [0.0.1 发布检查表](spec/operations/release-checklist-0.0.1.md) · [rc.5 外部环境验收](spec/operations/external-acceptance-rc5.md) · [发版前 E2E 固定流程](frontend/e2e/README.md) · [压测与 SLO 基线](scripts/loadtest/README.md) · [安全与配置（开关矩阵 / 安全回归清单）](spec/operations/security-and-config.md)。
- 插件开发与接入：[`docs/plugin-development.md`](docs/plugin-development.md)。
- 协作约定（代码与 spec 同一提交更新、公开仓库脱敏红线、测试与部署约定）：[`AGENTS.md`](AGENTS.md)。
- 过程调研笔记保留在 [`.agent/notes/`](.agent/notes/) 与 [`.agent/topics/`](.agent/topics/)，最终结论沉淀到 `spec/`。

## 安全与公开仓库约定

- 本仓库为公开仓库：**任何被 Git 跟踪的文件都不得写入真实服务器地址/端口、账号、口令、Token、API Key、私钥或数据库/Redis 连接串**；只允许写环境变量名与占位符（见 [`.env.example`](.env.example) 与 [`spec/operations/security-and-config.md`](spec/operations/security-and-config.md)）。
- 扩展配置 secret、模型 API Key、外部底座密钥、MCP 上游凭据均使用 AES-256-GCM 加密保存，接口只回显配置状态、不回显明文；审计与日志自动脱敏。
- zip 插件与技能文件做路径规范化与大小校验；插件子进程环境变量默认只继承白名单（`PATH`/`HOME`/`TEMP` 等）+ 插件声明的配置。
- 生产部署请启用 HTTPS 并设置 `PLUGENTO_AUTH_COOKIE_SECURE=true`、强随机 `PLUGENTO_SECRET_KEY` 与网关内部 Token。
- 功能开关默认值、可选模块支持矩阵与 0.0.1 安全回归清单见 [`spec/operations/security-and-config.md`](spec/operations/security-and-config.md) §5.8/§6.1；依赖扫描见 `.github/dependabot.yml` 与 `.github/workflows/security-scan.yml`。

## 版本与路线图

- 当前版本：**`0.0.1-rc.5`**（发版准备完成、待打 tag）；最新已发布 Release：**`0.0.1-rc.4`**（[`v0.0.1-rc.4`](https://github.com/xiaou61/Plugento/releases/tag/v0.0.1-rc.4)）。下一版本为 **`0.0.1`** 正式版。
- rc.1 已包含：微内核 + 14 槽位、多 Agent 与技能、插件全生命周期与卸载、MCP 网关（P0–P2 + Redis 共享状态 + Mock MCP）、模型路由网关、外部运行底座、定时任务、运行追踪与 OTLP、审计脱敏与保留清理、统一分页、白蓝企业 UI、CI 与 k6 压测脚本。
- rc.2 新增：企业身份联合（OIDC / 企业微信 / Mock OIDC）、企业微信双向渠道与互动卡片确认、Webhook 事件触发器（限流/请求体上限/统一触发派发）、知识库与引用溯源（含 Embedding 维度适配）、统一上下文预算、会话摘要与长期记忆、`knowledge_search`/`memory_save` 内置工具、平台运行设置（功能开关与运行参数管理台可配）、Agent 知识库绑定与多窗口 Token 配额（共享/用户默认/单用户覆盖）、Webhook 单触发器限流覆盖、插件子进程环境变量白名单与运行隔离（按工作区/全局）、槽位绑定按工作区生效、重新生成/运行反馈与反馈统计、双 VitePress 文档站。
- 已知限制：企业微信网页授权/JS-SDK 可信域名需完成域名所有权与备案配置；外部运行底座未上报 token 时暂不参与配额计量；真实非 Mock OIDC IdP、外部 Docker 底座与定时任务真实触发尚未逐项联调；rc.3 会话实时、会话锁与事件中心在单后端实例下为内存态，0.0.1 正式版为单后端实例部署承诺（[ADR-0072](spec/adr/ADR-0072-deployment-topology-single-instance.md)），`PLUGENTO_CLUSTER_REDIS_URL` 仅启用 Redis Pub/Sub 会话广播与分布式会话锁、不代表完整多实例支持；`tools.progressive`/`skills.progressive` 默认关闭；真实多人并发压测尚未执行。rc.5 已知限制：信创库（人大金仓/openGauss）尚未真机烟测（ADR-0087）；Slack / Teams / Telegram / 微信客服渠道未接入（ADR-0086）；真多人压测报告、Playwright 真环境执行与真实 OIDC/企微/钉钉飞书/ACP/OpenSandbox 外部验收待目标环境执行。
- rc.3 新增：**团队协作会话**（会话角色量表、委托身份与发起人配额、深链分享 `/chat/:sessionId`、Chat mode 人类聊天与 `@Agent`、会话级实时与在场、站内通知、消息编辑/撤回、免登录公开分享、跨工作区协作、通用 ACL）+ **工具与文档渐进披露** + **代码执行沙箱**（`python_run`，`features.code-sandbox`）+ **交互式沙箱 HTML 产物** + **知识库 Phase 3**（查询改写/Rerank、外部向量库、OCR、文档源、召回评测）+ **前端扩展点 2.0** + **MCP 网关 OpenAPI 源** + **多实例 Redis Pub/Sub 会话广播** + 管理端系统设置分组导航，见 [ADR-0034](spec/adr/ADR-0034-team-collaboration-sessions.md)～[ADR-0042](spec/adr/ADR-0042-mcp-gateway-openapi-source.md)。
- rc.4 新增：**意图与澄清 v2**（[ADR-0044](spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，默认关闭，取代 [ADR-0043](spec/adr/ADR-0043-intent-signal-and-clarification.md)）：内联 `ask_user_question` 工具 + 澄清指引、Web 澄清问题卡片、企业微信文本 + 编号问答、`intent.fastPath`/`intent.embeddingRoute` 快路提示、`intent.shadow` 影子信号与 `scripts/intent-eval/` 双模式评测。**会话所有者转移与成员自离** + **会话分支协作**（分支继承、采纳到主线、分支配额，ADR-0054/0055）。**多 Agent 工作流编排与条件分支**（ADR-0045/0051）+ **提示词模板库**（ADR-0060）+ **Agent 评测中心**（ADR-0049）+ **插件草稿生成**（ADR-0050）。**知识库 v2**（检索流水线、证据判断/多跳、连接器与定时同步、评测闭环、KB ACL、访问令牌与 MCP 端点，ADR-0061）与**知识库跟随 Agent 绑定**（ADR-0062）。**钉钉/飞书渠道**（ADR-0046）、**组织治理与 SCIM**（ADR-0047）、**OpenSandbox 可选沙箱后端**（ADR-0036 A2/B2）、**运行监控与可观测模块 + 监控大盘**（ADR-0058）、**工作台/管理端体验**（动效头像、主题定制、命令面板、Fluent 2 / Carbon，ADR-0053/0056/0057/0059）。
- rc.5 新增：**工作流 2.0**（并行步骤 / 子流程 / 模板 / 步骤超时重试 / 版本回滚与 dry-run / 管理端画布与运行回放，ADR-0075/0077/0084）、**开放平台**（PAT、出站 Webhook、OpenAPI 与 CLI、应用包导出导入与签名、OAuth2 应用、应用级 API Key、网页嵌入，ADR-0068/0070/0082/0085）、**群聊机器人 / 邮件推送 / 消息卡片 / 审批推送与渠道内回调 / 超时升级 / 成员待审批页**（ADR-0081/0086）、**ACL 组织单元主体 / 权限治理页 / 审计导出**（ADR-0069/0071）、**知识组织层 P0 与 Wiki**（ADR-0064/0065）、**PostgreSQL 多数据库方言**（ADR-0087）、统一 `Utils` 与运维 / QA / 发版工件（ADR-0066/0067/0072/0073/0078）。
- 后续候选：管理端 Trace 采样设置与多层 span 树、前端 Playwright E2E、真实外部 ACP Agent/企业微信/IdP 生产联调、跨工作区/远程插件市场与计费；该方向中未纳入当前候选的同意/意愿门增强（R4-3）、主动意愿信号与触发（R4-4）、行业意愿参考插件（R4-5）、硬澄清门与意愿标签分类另行评估。

## 贡献与许可

- 欢迎提交 Issue 与 Pull Request：大功能 / 大重构请先按模板开 Issue，小 bug 可直接切分支提 PR（有 Issue 时写 `Closes #N`）；请先阅读 [`CONTRIBUTING.md`](CONTRIBUTING.md)、[`AGENTS.md`](AGENTS.md) 与 [`spec/README.md`](spec/README.md)，涉及行为的改动请同步更新对应 `spec/` 文档与测试。
- 开源协议：[MIT License](LICENSE)。

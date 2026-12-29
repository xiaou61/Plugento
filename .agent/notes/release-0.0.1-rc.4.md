# Plugento 0.0.1-rc.4

Plugento **0.0.1-rc.4** 是在 rc.3 基础上的候选发布版本：在原有微内核 + 14 槽位、多 Agent、企业接入、知识库与双 Go 网关之上，新增意图与澄清 v2、会话分支协作、多 Agent 工作流编排与条件分支、提示词模板库、知识库 v2（检索流水线 / 证据判断 / 开放接入）、钉钉与飞书渠道、组织治理与 SCIM、Agent 评测中心、插件草稿生成、运行监控与可观测模块，以及工作台/管理端体验改版（动效头像、主题定制、命令面板、Fluent 2 / Carbon 模式）。

## 本版本亮点

### 意图与澄清 v2（ADR-0044，取代 ADR-0043）

- **内联澄清工具（v2-A）**：可选模块 `plugento-intent`（`features.intent` 默认关闭）；`intent.clarify=true` 时 NATIVE Run 获得内置只读工具 `ask_user_question` 与 ≤100 tokens 澄清指引，主模型自行决定是否先问再干，工具调用走现有工具事件/Trace，用户回答作为下一条用户消息创建新 Run；同一 Run 第二次调用被拒绝。
- **渠道与 Web 渲染（v2-B）**：工作台把 `ask_user_question` 渲染为澄清问题卡片（选项按钮、多选、自由文本）；企业微信（及钉钉/飞书）渲染为文本 + 编号并支持编号回复映射。
- **快路提示与影子信号（v2-C）**：`intent.fastPath` 规则提示、`intent.embeddingRoute` Embedding 原型比对（默认关闭）、`intent.shadow` 影子信号仅写 Trace；`scripts/intent-eval/` 支持 `--mode tool` 与 `--mode signal` 双模式。

### 会话协作与分支（ADR-0054 / ADR-0055）

- **所有者转移与成员自离**：Owner 可在分享弹窗把成员设为所有者（原所有者降为编辑者，写 `NOTICE(owner-transferred)`）；成员可退出共享会话（`DELETE /api/v1/sessions/{id}/members/me`）。
- **会话分支协作**：原「分叉」升级为「创建分支」（标题 ` · 分支`、继承父会话成员并传播成员变更、父 Owner 自动为分支 EDITOR）；分支拥有独立事件/上下文/Run 队列/产物与 Token 配额（`PATCH /sessions/{id}/branch`）；`POST /api/v1/sessions/{id}/merge` 支持产物合并（`RENAME`/`SKIP`/`REPLACE`）与 `cherryPickEventIds` 采纳到主线，主线追加 `NOTICE(kind=branch-merged)` 并标记分支 `MERGED`；工作流 `sourceSessionId` 可为每个 Agent 步骤自动建分支。

### 多 Agent 工作流编排（ADR-0045 / ADR-0051）

- 可选模块 `plugento-workflow`（`features.workflow` 默认关闭，3 张表）：`agent` / `approval` / `condition` 固定步骤串行，`{{input}}` / `{{previous}}` 模板；条件步骤支持 `contains|notContains|equals|startsWith|endsWith` 向后跳转 `trueStep/falseStep`，被跳过步骤标记 `CANCELLED`；每个 Agent 步骤为触发者创建独立会话并发起普通 Run（复用确认卡、配额、审计与 Trace）；管理端「工作流编排」页支持定义、运行、审批、取消与步骤详情。

### 提示词模板库（ADR-0060）

- 管理端「提示词库」：`prompt_templates` + `prompt_template_versions` 草稿/线上双轨版本、变量 `{{name}}`（内置 `date/datetime/agent_name/user_name/input/previous/payload`）、片段引用 `{{> key}}`（最多 5 层、禁止循环）、试渲染预览与未解析提示、五类引用追踪与引用中删除保护、5 个内置模板一键导入。
- `agent_profiles` / `scheduled_tasks` / `webhook_triggers` 新增 `prompt_template_id` / `prompt_version_no` / `prompt_variables_json` 绑定列；Agent、定时任务、Webhook、工作流步骤统一经 `PromptTemplateApi` 渲染。

### 知识库 v2 与开放接入（ADR-0061 / ADR-0062 / ADR-0048）

- **检索流水线**：宽召回（关键词 + 按 Embedding Profile 过滤的向量加权 RRF）→ `EvidenceJudge` 证据判断 / 外部 Rerank（失败回退）→ 深度模式多跳扩展 → 父段/邻块注入；默认快速模式不调用判断模型。
- **索引与运营**：异步单 worker 索引队列、事务内替换分块、上传去重、pptx / 图片 OCR / 音频 ASR、多 Embedding Profile 与非破坏性重建提示；检索调试、评测集与运行、知识缺口、检索日志 30 天保留；`confluence` / `feishu-docx` / `http-json` / `web` 连接器与定时同步（`knowledge_sources.secrets_enc` 加密凭据）。
- **治理与开放**：KB 级 ACL（复用 `AclApi`）；`knowledge_api_tokens` 只存 SHA-256 哈希与前缀；无状态 MCP 端点 `/api/v1/mcp`（`knowledge_search` / `knowledge_fetch`）。
- **跟随 Agent 绑定（ADR-0062）**：工作台移除独立「问知识库」页面与入口，`/api/v1/agents` 目录透出 `knowledgeBaseKeys`，会话头部展示当前 Agent 绑定的知识库。

### 钉钉 / 飞书渠道、组织治理、评测中心与插件草稿

- **钉钉 / 飞书机器人渠道（ADR-0046）**：可选模块 `plugento-channel-im`（`features.im-channel` 默认关闭），单聊回调验签/解密/去重、消息触发 Run、文本确认与澄清编号问答，密钥加密保存、只写不回显。
- **组织治理与 SCIM（ADR-0047）**：可选模块 `plugento-org`（`features.org` 默认关闭，4 张表），组织单元树、SCIM 2.0 入站 Users/Groups（令牌只存哈希）、组织级策略模板一键应用到平台设置。
- **Agent 评测中心（ADR-0049）**：可选模块 `plugento-eval`（`features.eval` 默认关闭，4 张表），评测集绑定 Agent、CONTAINS/EXACT/REGEX 用例、逐用例真实 Run 与通过率/耗时统计、临时会话自动清理。
- **插件草稿生成（ADR-0050）**：受控模板生成 Python MCP 工具插件草稿（`/api/v1/extensions/drafts/preview|install`），经现有 zip 校验/版本/安装/审计链路。

### OpenSandbox 可选沙箱后端（ADR-0036 A2/B2）

- 外部 Agent 新增 `OPENSANDBOX` 沙箱模式（`PLUGENTO_EXTERNAL_OPENSANDBOX_URL` 配置后可选）：每会话复用远程沙箱、镜像内置 ACP WebSocket 桥、附件经 execd 文件 API 上传；代码执行新增 `OpenSandboxCodeSandboxRuntime`（`PLUGENTO_CODE_SANDBOX_RUNTIME=opensandbox`）按 Run 复用 Code Interpreter 与 Python Jupyter 上下文。

### 运行监控与可观测（ADR-0058）

- 运行追踪 / OTLP / 实时指标拆为可选模块 `plugento-observability`（`features.observability` 默认开启，3 张 `trace_*` 表），内核只保留 `TraceRecorder` 端口与 `NoopTraceRecorder`；管理端新增「监控大盘」实时大屏（KPI、运行/Token/调用趋势、工具 Top、最近运行与追踪管线，3 秒轮询）。

### 工作台 / 管理端体验与网关

- **动效头像与主题定制（ADR-0056 / ADR-0053）**：工作台顶栏、空态与侧栏（Agent 列表及分组）及管理端 Agent 市场卡片、模板卡片、向导摘要、外部运行底座列表、向导「图标」字段统一使用 Bloub WebGL 2 动效头像（全页共享一个离屏 WebGL 2 上下文，懒加载，无 WebGL 2 / 渲染错误 / 减少动态偏好时回退静态 `AgentIcon`，上下文丢失自动恢复）；工作台支持白蓝/暖白预设与自定义强调色。
- **交互改版（ADR-0057 / ADR-0059）**：命令面板与拖拽排序组件；Fluent 2 工作台（操作收进 `⋯`、底部单行输入工具区）与 Carbon 管理端表格模式（IBM Plex 字体、批量操作条、空态提示）；管理端 JsonView 展示接口与工具 JSON。
- **模型路由网关（gateway）**：请求日志区分 `COMPLETED / FAILED / CANCELLED`，客户端首字节前取消（499）或流中取消不计入失败统计，流式结束标记（`[DONE]` / `response.completed`）后客户端断开仍记完成；`/admin/api/stream` 新增 `request.cancelled`，管理页流转图/请求列表/详情展示已取消；OpenAI 兼容 provider 读到 `[DONE]` 后继续消费到 EOF，避免网关误记客户端断开。

## 升级与部署

- **数据库迁移**：Flyway 启动时自动执行，本版本新增（相对 rc.3）：
  - `V20261227120000__workflow_orchestration.sql`
  - `V20261228090000__rc4_extended_modules.sql`
  - `V20261228170000__session_branches.sql`
  - `V20261228180000__branch_quota_and_workflow_source.sql`
  - `V20261228200000__agent_avatar_style.sql`
  - `V20261228230000__audit_log_target_index.sql`
  - `V20261229100000__prompt_template_library.sql`
  - `V20261229120000__knowledge_v2.sql`
  - 已有数据库升级前请照常备份。
- **新增可选环境变量**：`PLUGENTO_EXTERNAL_OPENSANDBOX_*`、`PLUGENTO_CODE_SANDBOX_RUNTIME` / `PLUGENTO_CODE_SANDBOX_OPENSANDBOX_*`、`PLUGENTO_KNOWLEDGE_RERANK_URL` / `_API_KEY`、`PLUGENTO_KNOWLEDGE_ASR_URL` / `_API_KEY`。完整清单见 `.env.example` 与 `spec/operations/security-and-config.md`。
- **平台设置新增项**（管理端「系统设置」）：功能开关 `features.observability`（默认开启）、`features.workflow`、`features.im-channel`、`features.org`、`features.eval`、`features.intent`（后五项默认关闭）；知识库 v2 `knowledge.retrievalMode` / `knowledge.judgeProvider` / `knowledge.judgeProfileId` / `knowledge.maxHops` / `knowledge.minJudgeScore` / `knowledge.maxPerDocument`；意图与澄清 `intent.clarify` / `intent.maxClarifyQuestions` / `intent.shadow` / `intent.fastPath` / `intent.embeddingRoute`。
- **后端**：`cd backend && mvn -B -DskipTests package`，产物 `backend/plugento-app/target/plugento-app-0.0.1-rc.4.jar`。
- **前端**：`cd frontend && pnpm install --frozen-lockfile && pnpm -r build`；部署 `apps/web/dist` 到 `/`、`apps/admin/dist` 到 `/admin/`，`apps/gateway` 产物输出到 `gateway/internal/web/dist` 并内嵌进 Go 网关。
- **可选网关**：`plugento-gateway`、`plugento-mcp-gateway`、`plugento-mock-mcp` 构建方式同 rc.3，环境变量见 `.env.example` 与各目录 README。
- **本 Release 附件**：
  - `plugento-app-0.0.1-rc.4.jar`
  - `plugento-gateway-linux-amd64`
  - `plugento-mcp-gateway-linux-amd64`
  - `plugento-mock-mcp-linux-amd64`
  - `SHA256SUMS`

## 验证

- **发版前核对（2026-12-29）**：语义图 `python scripts/validate-graph.py` 通过（18 节点 / 58 codeSeeds / 37 specRefs / 28 边）并已 `python scripts/render-graph.py` 重新生成离线视图；3 个过期节点（`domain.chat-run`、`domain.auth-account`、`domain.frontend-shell`）已按 12-29 代码改动复核并更新 `verifiedAt`。8 张架构 SVG 已按 rc.4 现状更新（整体架构补 14 槽位更正与 rc.4 可选模块、业务架构补 rc.4 能力带、运行追踪两张标 plugento-observability 与监控大盘、会话协作补分支/所有者转移、模型路由网关补 CANCELLED 语义、MCP 网关补 OpenAPI 源与 Redis 多实例）。
- **自动化检查（本次整理时执行）**：`cd gateway && go test ./...` 通过（含 CANCELLED 用例）；`plugento-builtin-llm` 单测（`OpenAiCompatibleModelProviderTest` 2 用例）通过；`cd frontend && pnpm -r build` 通过（含 `apps/gateway` 重新产出并同步 `gateway/internal/web/dist`）；`pnpm lint` 0 error（7 条既有 warning）、`pnpm test` 78/78 通过；`cd docs && pnpm build` 两个 VitePress 站点构建通过（修复模板 `{{...}}` 占位符的 Vue 插值转义）。
- **全量后端测试（2026-12-29）**：`./scripts/test-db.sh mvn -B -pl plugento-app -am test` 跑完，各上游模块测试全部通过；`plugento-app` 74 用例首轮 1 失败（`SessionJournalIntegrationTest.queueAndCancelQueuedRun` 期望 `CANCELLED` 实际 `COMPLETED`，排队取消与 1500ms 延迟模型调用的时序竞态），单独重跑 `SessionJournalIntegrationTest` 3/3 通过，判定为既有偶发时序用例、与本次改动无关。
- **CI**：`.github/workflows/ci.yml` 在 push 到 `master` 或任意 PR 时触发五个 job（backend / gateway / mcp-gateway / docs / frontend）；`rc4` 分支推送不会自动跑，合并到 `master` 并确认五个 job 全绿后再打 tag。

## 已知限制

- **默认关闭的新能力**：`features.intent`、`features.workflow`、`features.im-channel`、`features.org`、`features.eval`、`features.code-sandbox`、`knowledge.queryRewrite` / `knowledge.rerank`、`intent.fastPath` / `intent.embeddingRoute` 等默认关闭，关闭时对现有行为零影响；`features.observability` 默认开启。
- **单实例前提**：会话实时（`SessionEventHub`）、会话锁、`RunEventHub` 与工具已披露集默认仍为单 JVM 内存态（配置 `PLUGENTO_CLUSTER_REDIS_URL` 启用 Redis 广播/锁）；可观测实时指标为进程内内存桶，重启清空、多实例按实例统计。
- **知识库 v2**：证据判断/多跳/外层 Rerank、OCR、ASR 需配置对应模型 Profile、`PLUGENTO_KNOWLEDGE_RERANK_URL`、`PLUGENTO_KNOWLEDGE_ASR_URL` 后才生效，未配置时按快速模式/回退路径工作。
- **后续项**：钉钉/飞书群聊与主动推送、多租户与出站目录同步、子 Agent 委派与 DAG 并行、真实外部 ACP Agent / 企业微信 / IdP 生产联调、正式压测与 SLO、Playwright E2E 仍留待后续。
- 详细范围与决策见 [`spec/README.md`](https://github.com/xiaou61/Plugento/blob/master/spec/README.md)、业务手册与 [`spec/adr/`](https://github.com/xiaou61/Plugento/blob/master/spec/adr/README.md)。

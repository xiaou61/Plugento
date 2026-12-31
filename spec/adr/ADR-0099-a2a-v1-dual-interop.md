# ADR-0099 · A2A v1.0 双向互操作（Agent Card / Task / Artifact 服务端 + 远程 A2A Agent 登记与工作流步骤）

- 状态：Accepted（2026-12-31 落地，目标版本 `0.0.2-rc.2`）
- 日期：2026-12-31
- 相关：[api](../api/api.md)、[architecture](../architecture/overview.md)、[data-model](../architecture/data-model.md)、[security-and-config](../operations/security-and-config.md)、[ux](../frontend/ux.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[ADR-0085](ADR-0085-open-platform-oauth-embed-and-signing.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)

## 背景

A2A（Agent2Agent）v1.0 于 2026-03 发布，成为跨组织 Agent 发现、委派与长任务协作的开放标准（Agent Card 发现、`SendMessage` / `SendStreamingMessage` / `GetTask` / `ListTasks` / `CancelTask` / `SubscribeToTask`，HTTP+JSON 与 Streaming SSE 绑定）。Plugento 现有底座：

- 外部运行底座 `plugento-external-agent` 只覆盖「本地子进程 / Docker 沙箱里的外部 Agent（ACP）」，不提供对外 Agent 对等接口；
- 开放平台有 OAuth2 应用（client_credentials）与通用 ACL，但缺少 A2A 协议端点与 Agent Card；
- 工作流 2.0 只能调用本工作区 Agent，不能把远程 A2A Agent 作为步骤。

本 ADR 定义首版端到端切片：出站把工作区 Agent / 工作流暴露为 A2A v1.0 Server；入站由管理端登记远程 A2A Agent，并在工作流新增「A2A Agent」步骤调用远程任务；审计、成本、配额、Trace 全部沿用现有 Run / 工作流运行链路。

## 决策

### 1. 可选模块与数据表（迁移 `V20270109000000__a2a.sql`，MySQL / PostgreSQL 同版本）

- 新模块 `plugento-a2a`（依赖 `plugento-common`、`plugento-kernel-api`，Bean 常驻）：`PlatformModule` id `a2a`、能力 `a2a`、管理菜单 `a2a`、`featureKey=features.a2a`（默认关闭；关闭时协议端点与管理接口统一 404、能力清单不含 `a2a`）。`kernel-api` 新增端口 `A2aApi`（出站协议/任务/管理）与 `A2aClientApi`（工作流调用远程任务）、`A2aException`（HTTP 状态 + A2A ErrorInfo reason）；`ChatApi` 新增 `listRunArtifacts(workspaceId, userId, runId)` 供产物投影。
- 2 张新表 + 1 个列：

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `a2a_remote_agents` | id, workspace_id, name, description, agent_card_url, endpoint_url, protocol_binding, protocol_version, tenant, trust_level, auth_type, auth_header_name, auth_secret_enc, card_json, card_signed, signature_verified, enabled, last_error, last_checked_at, created_by, created_at, updated_at；索引 `(workspace_id, id)` | 已登记远程 A2A Agent：Agent Card 快照与选定 HTTP+JSON 1.0 接口（endpointUrl/tenant）、信任等级 `verified`/`community`、认证 `NONE`/`BEARER`/`HEADER`；凭据 `SecretBox` 加密只写不回显 |
| `a2a_tasks` | id, workspace_id, task_id(唯一 UUID), context_id, message_id, target_type(AGENT/WORKFLOW), target_id, session_id, run_id, workflow_run_id, status(缓存 A2A TaskState), input_text, output_text, error_message, created_by, created_at, updated_at；唯一键 `(workspace_id, message_id)`、索引 `(workspace_id, created_by, updated_at, id)`、`(workspace_id, context_id)` | A2A 任务映射：`agent-{id}` 映射普通 Run+会话，`workflow-{id}` 映射工作流运行；`message_id` 首消息幂等；任务读时按底层 Run/工作流运行实时刷新状态与输出 |
| `workflow_run_steps.remote_agent_id` | BIGINT NULL | `a2a` 步骤的远程 Agent 快照（沿用 `workflow_definitions.steps_json` 的 `remoteAgentId`） |

- 平台设置白名单新增：`features.a2a`（bool，默认 `PLUGENTO_A2A_ENABLED=false`）、`a2a.defaultAgentProfileId`（int 0~999999，0=工作区默认 Agent）、`a2a.requestTimeoutSeconds`（int 5~600，默认 60，非流式 `SendMessage` 阻塞等待上限）。

### 2. 出站协议（A2A v1.0，HTTP+JSON 1.0 绑定 + Streaming SSE）

- **发现与 Agent Card**：`GET /.well-known/agent-card.json`（部署默认工作区 `PLUGENTO_A2A_WORKSPACE_ID` 的默认目标）、`GET /api/v1/a2a/agent-cards/{targetKey}`（`agent-{id}` / `workflow-{id}`）、`GET /api/v1/a2a/jwks.json` 均为公开只读端点。Agent Card 字段：`name`、`description`、`supportedInterfaces[{url:"{base}/api/v1/a2a", protocolBinding:"HTTP+JSON", protocolVersion:"1.0", tenant:targetKey}]`、`provider`、`version`、`capabilities{streaming:true, pushNotifications:false}`、`securitySchemes.oauth2`（`clientCredentials` 指向 `{base}/api/v1/oauth/token`，scope `a2a`）、`securityRequirements`、`defaultInputModes/defaultOutputModes:["text/plain"]`、`skills[{id:targetKey,name,description,tags}]`。配置 `PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY`（PKCS#8 PEM RSA 私钥）后按 RFC 8785 风格规范化 JSON（顶层忽略 `signatures`）计算 RS256 JWS 写入 `signatures[{protected,signature}]`，保护头含 `alg/typ/kid/jku`，公钥经 JWKS 发布；未配置则卡片不签名。
- **目标路由**：一个 HTTP+JSON 端点服务多个目标，用 A2A `tenant` 字段区分（`agent-{id}` / `workflow-{id}`）；未传 `tenant` 时按 `contextId` 复用已有上下文目标，否则使用默认目标（`a2a.defaultAgentProfileId` 或工作区默认/首个启用 Agent）。仅暴露启用中的 AgentProfile 与（`features.workflow` 开启时）启用中的工作流；已停用/不存在目标返回 404 `NOT_FOUND`。
- **端点**（接口 URL `{base}/api/v1/a2a`，`Content-Type: application/a2a+json`）：
  - `POST /message:send`（SendMessage，默认阻塞至终态/中断态或 `a2a.requestTimeoutSeconds`；`configuration.returnImmediately=true` 立即返回）；
  - `POST /message:stream`（SendStreamingMessage，SSE：首事件 `{task}` → `message.delta` 映射为 `artifactUpdate`（`append:true`）→ 终态 `statusUpdate` + 最终 `{task}` 快照后关闭）；
  - `GET /tasks`（ListTasks，游标分页 `pageSize` 1~100 默认 50 / `pageToken` / `totalSize` / `nextPageToken`，支持 `contextId`、`status`、`statusTimestampAfter`、`historyLength`、`includeArtifacts`，按更新时间倒序）；
  - `GET /tasks/{id}`（GetTask，`historyLength` 缺省 20、0 省略历史）；
  - `POST /tasks/{id}:cancel`（CancelTask，终态返回 400 `TASK_NOT_CANCELABLE`）；
  - `POST /tasks/{id}:subscribe`（SubscribeToTask，SSE 首事件为当前 `{task}`，终态/中断态或终态任务返回 400 `UNSUPPORTED_OPERATION`）。
- **版本**：所有协议请求必须携带 `A2A-Version: 1.0`（头或查询参数）；缺失/空按 0.3 处理并返回 400 `VERSION_NOT_SUPPORTED`。
- **任务映射**：Run 状态 `PENDING/QUEUED→TASK_STATE_SUBMITTED`、`RUNNING→TASK_STATE_WORKING`、`WAITING_CONFIRMATION→TASK_STATE_INPUT_REQUIRED`（中断态；在工作台确认后继续）、`COMPLETED→TASK_STATE_COMPLETED`、`FAILED→TASK_STATE_FAILED`、`CANCELLED→TASK_STATE_CANCELED`；工作流运行 `WAITING_APPROVAL→TASK_STATE_INPUT_REQUIRED` 同理。成功任务的 `artifacts`：`answer` 文本产物（最终回答）+ 每次 Run 产物文件（≤1MB 内联 `raw` base64，更大返回 `url` 指向 `/api/v1/files/{id}/content`；`metadata` 记 fileId/size/mimeType）；`metadata` 记 `targetKey/targetType/targetId/runId/workflowRunId/sessionId`；`history` 由会话消息（或输入/输出）映射为 `ROLE_USER/ROLE_AGENT` 消息。
- **上下文与多轮**：`contextId` 对应 Plugento 会话（同一用户+contextId+同一 Agent 复用会话）；`message.taskId` 指向未终态任务时在同一会话发起新一轮 Run（工作流目标不支持多轮，返回 400 `UNSUPPORTED_OPERATION`）；同一 `messageId` 重发幂等返回已创建任务。消息部分支持 `text` 与 `data`（序列化为文本）；`raw`/`url` 输入返回 400 `CONTENT_TYPE_NOT_SUPPORTED`；消息上限 32000 字符。
- **错误**：采用 google.rpc.Status 形状 `{error:{code,status,message,details:[{@type:"type.googleapis.com/google.rpc.ErrorInfo",reason,domain:"a2a-protocol.org"}]}}`，映射见 A2A v1.0 §5.4/§11.6（`TASK_NOT_FOUND` 404、`TASK_NOT_CANCELABLE`/`UNSUPPORTED_OPERATION`/`VERSION_NOT_SUPPORTED` 400、`CONTENT_TYPE_NOT_SUPPORTED` 400）；`AuthFilter` 对 `/api/v1/a2a/**` 的 401/403 也输出该形状。
- **鉴权与 ACL**：复用开放平台 OAuth2 应用（`POST /api/v1/oauth/token` client_credentials）与 `AuthFilter`；新增可分配 scope `a2a`（`/api/v1/a2a/**` 仅 `a2a` scope 可访问，`/api/v1/files/**` 允许 `chat` 或 `a2a`；scope 仍不可含 `admin`）；服务身份为客户端的创建者成员。Agent 目标在 `SendMessage` 时经 `AclApi.isAllowed(workspaceId,"agent",agentId,userId,role,"USE")` 判定（无条目默认放行、DENY 优先、ADMIN 恒放行），拒绝返回 403 `PERMISSION_DENIED`。任务仅所属用户可见（`created_by = 当前用户`）；PAT / 会话 Cookie 等既有凭证同样可通过 `AuthFilter` 调用。`/api/v1/a2a/**` 视为服务端回调，不受浏览器同源校验限制。
- **审计/成本/配额/Trace**：`message:send`/`message:stream`/`tasks/{id}:cancel`/`tasks/{id}:subscribe` 写审计（`a2a.message.send`、`a2a.message.stream`、`a2a.task.cancel`、`a2a.task.subscribe`，targetType `a2a_task`）；Agent 任务经 `ChatApi.createSession/startRun` 发起普通 Run，工作流任务经 `WorkflowApi.startRun`，配额、成本、Trace、运行审计全部沿用现有链路。`A2aServerController` 不接触持久化层（经 `A2aApi` 端口）。

### 3. 入站：远程 A2A Agent 登记与工作流「A2A Agent」步骤

- **管理端接口**（仅 ADMIN；`features.a2a` 关闭时 404）：
  - `GET /api/v1/admin/a2a/agent-cards` 列出出站暴露目标（targetKey/类型/名称/卡片路径/是否默认）；
  - `GET /api/v1/admin/a2a/tasks?page=&size=` 出站任务分页 `PageResult<TaskSummaryView>`；
  - `GET/POST /api/v1/admin/a2a/remote-agents`、`PATCH/DELETE /api/v1/admin/a2a/remote-agents/{id}`、`POST /api/v1/admin/a2a/remote-agents/{id}/refresh`：登记时服务端拉取 Agent Card（`A2aHttpClient`，仅 http/https、禁止内嵌口令、默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA，`PLUGENTO_A2A_ALLOW_PRIVATE=true` 可放行内网对端；不跟随重定向、响应上限 2MB、超时 `PLUGENTO_A2A_HTTP_TIMEOUT_SECONDS` 默认 15s），解析并选择 `protocolBinding=HTTP+JSON` 且 `protocolVersion=1.0` 的 `supportedInterfaces` 条目（缺失/非 1.0 返回 400），保存卡快照；卡片带 `signatures` 时强制验签：保护头 `alg` 支持 `RS256` / `ES256`，按 `jku` 拉取 JWKS 并以 `kid` 选公钥、对规范化卡片验签（失败 400「Agent Card 签名校验失败」），记录 `cardSigned/signatureVerified`。凭据 `authType` ∈ `NONE`/`BEARER`/`HEADER`（自定义头名仅字母数字与连字符且不得为协议保留头），非空凭据经 `SecretCipher`（SecretBox）加密保存，接口只回显 `hasCredential`，审计 `WebAuditSupport` 对 `authToken` 脱敏；更新时 `authToken` 留空保持原凭据、`authType=NONE` 清除；`refresh` 失败写入 `lastError` 并返回 400。审计动作 `a2a.remote.create/update/delete/refresh`。
- **工作流 A2A Agent 步骤**：`workflow_definitions.steps_json` 与运行步骤新增步骤类型 `a2a`（字段 `remoteAgentId`、`prompt`、可选 `timeoutSeconds` 1~7200 默认 1800、`maxRetries` 0~5 默认 0，`StepInput/StepView/RunStepView.remoteAgentId`）。保存校验：`features.a2a` 必须开启、远程 Agent 存在且启用（否则 400）；执行 `WorkflowService.executeA2aStep`：按 <code v-pre>{{input}}</code> / <code v-pre>{{previous}}</code> / <code v-pre>{{> key}}</code> 渲染提示词 → `A2aClientApi.startTask`（HTTP+JSON `POST {endpoint}/message:send`，`returnImmediately=true`，头 `Content-Type: application/a2a+json`、`A2A-Version: 1.0` 与解密后的认证头，带 `tenant`）→ 每 400ms `GET {endpoint}/tasks/{id}?historyLength=0` 轮询至终态（首次响应直接返回 `Message` 时视为立即完成）；`COMPLETED` 取 `artifacts` 文本（无则 `status.message`/`history` 末条 Agent 消息）作为步骤输出；`FAILED`/`REJECTED`/`INPUT_REQUIRED`/`AUTH_REQUIRED` 视为失败，`CANCELED` 同步为步骤取消；步骤超时/取消/失败重试前尽力 `POST {endpoint}/tasks/{id}:cancel`；失败按 `maxRetries` 重试。远程调用失败回写远程 Agent `lastError`。本步骤不改 Run 状态机，仍复用工作流运行/审批/取消/审计与 Stub 生命周期。
- **Agent 市场绑定远程 Agent**（把远程 Agent 伪装成 `runtime_kind` 的本地 Agent）后置，首版以工作流 `a2a` 步骤覆盖入站调用。

### 4. 管理端 UI

- 「能力接入」分组新增「A2A 互操作」页（`frontend/apps/admin/src/features/a2a/`，能力 `a2a`）：出站区展示 Agent Card（well-known）与 JWKS 地址、暴露目标表（类型/名称/targetKey/卡片地址/默认）；入站区登记远程 Agent（名称、Agent Card URL、信任等级、认证类型/头名/凭据、启用开关，刷新卡片/编辑/删除）；A2A 任务分页表（`PagedTable`）。沿用 `ListPanel` + `Table` + `Modal` + `@plugento/ui` 白蓝风格。
- 工作流编排页步骤类型新增「A2A Agent」（选择已登记远程 Agent、提示词模板、超时与重试），运行详情与画布节点标签展示 `A2A #remoteAgentId` 与输出。
- 企业接入页 OAuth 应用 scope 选项新增 `a2a`；系统设置页自动渲染 `features.a2a` 与 `a2a.*` 分组。

### 5. 配置项

| 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `PLUGENTO_A2A_ENABLED` | `false` | 运行时开关 `features.a2a` 的默认值（管理端系统设置可覆盖） |
| `PLUGENTO_A2A_WORKSPACE_ID` | `1` | 未认证公开卡片端点（`/.well-known/agent-card.json`、`/api/v1/a2a/agent-cards/**`、JWKS）使用的工作区 |
| `PLUGENTO_A2A_ALLOW_PRIVATE` | `false` | 远程 A2A 调用 SSRF 防护：默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA；内网可信对端可设 `true` |
| `PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY` 🔒 | 空 | Agent Card RS256 JWS 签名私钥（PKCS#8 PEM，支持 `\n` 转义）；留空不签名；只放环境变量 |
| `PLUGENTO_A2A_HTTP_TIMEOUT_SECONDS` | `15` | 远程 A2A HTTP 调用超时秒数（1~120） |

部署提示：生产 nginx 需将 `/.well-known/agent-card.json` 反代到后端（与 `/api/` 一致）；`/api/v1/a2a/**` 走现有 `/api/` 前缀无需额外转发。

### 6. 本期不包含（后置）

gRPC / JSON-RPC 绑定（仅 HTTP+JSON 1.0）、Push Notification 配置（`pushNotifications=false`，相关端点未实现）、`GetExtendedAgentCard`、`raw`/`url` 入站消息部分、工作流目标多轮任务、二手续聊的 `messageId` 幂等（仅首消息幂等）、远程 Agent 的签名密钥固定信任库（依赖 `jku` JWKS）、Agent 市场直接绑定远程 Agent、出站流跨实例恢复（沿用单实例内存 RunEventHub）。

## 后果

- 正面：Plugento Agent/工作流可用国际标准的 A2A v1.0 对外互操作（Agent Card 发现 + JWS 签名 + OAuth2 + ACL + 任务/流式/产物映射）；远程 A2A Agent 可登记、加密保存凭据、经工作流编排调用；全部为新增模块/默认关闭开关/新增表与列，未开启时零行为变化。
- 代价与约束：任务映射与状态实时从 Run/工作流运行派生，`ListTasks` 需先同步当前用户非终态任务（任务量受限）；流式输出以 `message.delta` 为 `artifactUpdate` 增量（最终 Task 的 answer 产物始终为最终回答）；远程卡片验签的规范化按 RFC 8785 风格近似（忽略 null 与顶层 `signatures`，卡片字段仅支持整数与简单小数，文档/样例卡片无浮点数）；公开卡片使用部署级默认工作区，多工作区需分别配置独立部署；
- 安全：远程调用默认拒绝内网地址（SSRF），凭据加密且审计脱敏，Agent Card 签名密钥只存环境变量；A2A 端点强制 `A2A-Version: 1.0` 与 `a2a` scope（不可含 admin），任务按用户隔离。

## 备选方案与否决原因

- 把每个 Agent 单独挂不同 HTTP 路径而非 A2A `tenant`：A2A v1.0 原生支持 `tenant` 路由多目标，单接口 URL 更符合 Agent Card 声明习惯；未用 `tenant` 时回退默认目标。
- 直接把远程 Agent 做成 `AgentExecutionPort` / Agent 市场绑定：需要改 AgentProfile、ChatService 与 Run 状态机，首版范围过大；工作流 `a2a` 步骤已满足入站端到端。
- 首版实现 JSON-RPC 与 gRPC 绑定：工作量翻倍且标准绑定等价，先落 HTTP+JSON + SSE，后置。
- 用外部 A2A SDK 引入依赖：JDK `java.net.http` + `java.security` 已足够实现 HTTP+JSON、SSE 与 JWS RS256/ES256，避免新增依赖且符合模块依赖收敛。

## 参考

- A2A v1.0 规范：https://a2a-protocol.org/latest/specification/
- [ADR-0085 开放平台 OAuth2 应用与嵌入](ADR-0085-open-platform-oauth-embed-and-signing.md)
- [ADR-0045 多 Agent 工作流编排](ADR-0045-multi-agent-workflow-orchestration.md)
- [api.md](../api/api.md)、[data-model.md](../architecture/data-model.md)、[security-and-config.md](../operations/security-and-config.md)

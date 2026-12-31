# 03 · API 规格

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31
> 基础前缀：`/api/v1`（OTLP 例外：`POST /v1/traces` 与 gRPC 4317）

## 1. 通用约定

- **认证**：除公开端点（`POST /api/v1/auth/login`、`POST /api/v1/auth/logout`、`GET /api/v1/auth/sso/**`、`GET/POST /api/v1/channels/wecom/{channelKey}/callback`、`GET /api/v1/agent-icons/{fileName}`、`POST /v1/traces`、`POST /api/v1/triggers/webhook/{token}`、`POST /api/v1/oauth/token`、`/api/v1/public/embed/{publicKey}/**`）外，均需有效的 HttpOnly Cookie 会话 `plugento_session`（服务端 `auth_sessions` 哈希校验；可选兼容 Bearer 同一不透明会话令牌，非 JWT）、`Authorization: Bearer pat_...` 个人访问令牌（ADR-0068：`read` 仅安全方法、`write` 含读写，缺 scope 403 `访问令牌缺少所需权限范围：<scope>`，PAT 不能调用 `/api/v1/pats`）、`Authorization: Bearer oat_...` OAuth2 访问令牌，或 `X-API-Key: pak_...` / `Authorization: Bearer pak_...` 应用级 API Key（ADR-0085：scope 为 `chat`/`sessions`/`workflows`/`knowledge`，按路径能力域授权，缺权限 403 `访问凭证缺少所需权限范围：<scope>`；`admin` 永不授予普通客户端）。非 GET/HEAD 的 `/api/v1/**` 写请求校验 `Origin`/`Referer` 同源或 `Sec-Fetch-Site`（允许 `same-origin`/`none` 及 `plugento.web.allowed-origins` 开发源），跨站返回 403；`/api/v1/oauth/token` 与 `/api/v1/public/embed/**` 豁免浏览器同源校验（前者服务端调用，后者按嵌入应用 `allowedOrigins` 校验 `Origin`/`Referer`）。
- **管理员路径**：`/api/v1/extensions/**`、`/api/v1/slots/**`、`/api/v1/llm-profiles/**`、`/api/v1/agent-profiles/**`、`/api/v1/members/**`（注意 `GET /api/v1/member-directory` **不在**此列，普通成员可用）、`/api/v1/admin/**`、`/api/v1/acl/**`（rc.3 通用 ACL 管理，Admin 恒放行）；非 ADMIN 返回 403。
- **会话成员权限（rc.3，ADR-0034）**：会话与 Run 相关接口从「仅所有者」改为按会话角色（`OWNER`/`EDITOR`/`PARTICIPANT`/`VIEWER`，下表「权限」列注明最低要求）；**非会话成员（含未被分享的 `ADMIN`）一律返回 404**（`会话不存在` / `Run 不存在` / `文件不存在`，不泄露存在性）；**已是成员但角色不足返回 403**（`AccessDeniedException`）。确认/取消额外允许 `Participant` 操作 `runs.initiator_user_id == 当前用户` 的本人 Run。
- **统一分页**：查询参数 `page`（默认 1）、`size`（默认 10，最大 100）；响应：
  ```json
  { "items": [], "total": 0, "page": 1, "size": 10 }
  ```
- **错误格式**：`{ "error": "中文错误信息" }`；400 参数/业务校验，401 未登录/令牌无效，403 无权限，404 资源不存在。
- **审计**：带 `@AuditAction` 的写接口在请求结束后由 `AuditLogInterceptor` 写入 `audit_logs`，含脱敏 `request_json` 与服务层 before/after `changes_json`；登录/刷新/退出由 `AuthController` 手动记录。
- **SSE**：`GET /api/v1/runs/{runId}/events?afterSeq=0`，`text/event-stream`，事件 `event:<type>` + `data:<json>`，收到 `run.finished` 结束。事件类型：`run.started`、`message.delta`、`message.done`、`thought.delta`（Agent 思考增量）、`plan.updated`（`entries[{content,priority,status}]`）、`tool.started`、`tool.finished`（含 `error` 与截断后的 `output`）、`notice`（`{kind,message}`：resume/reset/clear/compact/cancelled/interrupted/error 等）、`confirmation.required`、`artifact.created`、`error`、`run.finished`。历史回放与实时事件由 `RunEventHub` 按 `seq` 顺序串行投递（同一订阅不会并发回调、重复或乱序，`run.finished` 发送完成后结束响应）。同时这些过程事件会按会话持久化到 `session_events`（见下），前端打开/重载会话时从 `SessionDetail.events` 完整恢复时间线。订阅权限为**会话成员（含 Viewer）**。rc.3 另增会话级 SSE `GET /api/v1/sessions/{sessionId}/events/stream?afterId=`（见 §3），用于广播 `CHAT_MESSAGE`、新持久化事件与在线在场变化，token 增量仍走 Run SSE。

## 2. 认证 `/api/v1/auth`

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| POST | `/login` | 公开 | `{username,password}` → `{user,expiresInSeconds}` 并 `Set-Cookie: plugento_session=<随机不透明会话>; Path=/; HttpOnly; SameSite=Lax; Max-Age=<sessionMaxTtl>`（HTTPS 时可配 `Secure`）；响应体不含任何 Token；成功记 `auth.login`，失败记 `auth.login.failed`（`workspace_id=0`，密码脱敏） |
| POST | `/logout` | 公开 | 读取 Cookie 对应会话并吊销（`revoked_at`），返回 204 并 `Set-Cookie` 清除（`Max-Age=0`）；记 `auth.logout`（有效会话记录操作者） |
| GET | `/me` | 登录 | 当前用户 `UserView(id,username,displayName,role,workspaceId)`；登录态通过 Cookie 会话恢复 |
| GET | `/sso/providers` | 公开 | 已启用的企业身份提供方列表 `[{key,kind,name}]`（登录页据此显示企业登录按钮） |
| GET | `/sso/{key}/login?returnTo=` | 公开 | 生成一次性 state 并 302 跳转到 IdP（OIDC 带 PKCE S256；企业微信走网页授权）；`returnTo` 仅允许站内相对路径 |
| GET | `/sso/{key}/callback?code=&state=` | 公开 | 校验 state → 换取外部身份 → 映射/自动开通本地成员（`external_identities`）→ 签发与本地登录相同的 HttpOnly 会话 Cookie 并 302 回 `returnTo`；成功记 `auth.sso.login`，失败记 `auth.sso.login.failed` |

### 2.1 个人访问令牌 `/api/v1/pats`（ADR-0068）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/pats` | 登录（Cookie 会话） | 当前用户自己的 PAT 列表 `[{id,name,tokenPrefix,scopes,enabled,lastUsedAt,expiresAt,createdAt}]`（不含明文/哈希）；PAT 调用返回 403 |
| POST | `/api/v1/pats` | 登录（Cookie 会话） | `{name(1~100), scopes?(["read"]\|["read","write"]), expiresInDays?(1~3650 默认 90)}` → `{id,name,tokenPrefix,token(仅一次，pat_ 前缀),scopes,expiresAt,createdAt}`；审计 `pat.create` |
| DELETE | `/api/v1/pats/{id}` | 本人或 ADMIN（Cookie 会话） | 吊销令牌（204），吊销后立即 401；审计 `pat.revoke` |

### 2.2 OAuth2 应用与令牌端点（rc.5，ADR-0085）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/admin/oauth-clients?page=&size=` | ADMIN | OAuth 应用分页列表 `{items:[{id,name,clientId,secretPrefix,scopes,enabled,lastUsedAt,createdAt,updatedAt}],total,page,size}`（不含明文 secret/哈希） |
| POST | `/api/v1/admin/oauth-clients` | ADMIN | `{name(1~100), scopes?(["chat"])}`；scope 仅支持 `chat`/`sessions`/`workflows`/`knowledge`/`a2a`（未知或 `admin` 返回 400），为空默认 `chat` → `{client:OAuthClientView, clientSecret(仅一次，ocs_ 前缀)}`；`clientId` 为 `plg_` 前缀；审计 `oauth-client.create` |
| PATCH | `/api/v1/admin/oauth-clients/{id}` | ADMIN | `{name?, scopes?, enabled?}`；启用状态即时影响令牌签发与校验；审计 `oauth-client.update` |
| DELETE | `/api/v1/admin/oauth-clients/{id}` | ADMIN | 删除应用并清理其访问令牌（204），旧令牌立即 401；审计 `oauth-client.delete` |
| POST | `/api/v1/oauth/token` | 公开（client_credentials / Token Exchange） | 接受 JSON 或 `application/x-www-form-urlencoded`（亦支持 `Authorization: Basic base64(client_id:client_secret)`）：① `{grant_type:"client_credentials", client_id, client_secret, scope?}`——`scope` 为空格分隔字符串（JSON 也接受数组），必须是客户端允许范围的子集（越界/非法 400），成功返回 `{access_token(oat_ 前缀，仅此一次), token_type:"Bearer", expires_in:3600, scope}`；② RFC 8693 Token Exchange（ADR-0104，见下）；响应头 `Cache-Control: no-store`；客户端凭证错误/停用 401；client_credentials 不写审计、任何情况不记录明文 secret/token |

- **OAuth Token Exchange（RFC 8693，ADR-0104）**：`grant_type=urn:ietf:params:oauth:grant-type:token-exchange` + `subject_token`（同工作区的现有 `oat_`）+ `subject_token_type`（空或 `urn:ietf:params:oauth:token-type:access_token`）+ 可选 `scope`（与客户端 scope、subject scope 取交集，越界 400）/`audience`/`requested_token_type`/`actor_token`/`actor_token_type`。默认返回 `{access_token(新 oat_), issued_token_type:"urn:ietf:params:oauth:token-type:access_token", token_type:"Bearer", expires_in:3600, scope}`，委托信息写 `oauth_access_tokens.delegation_json` 并记 `oauth.token.exchange` 审计（不含令牌明文）。**AAuth 草案兼容为可选**（`agentIdentity.aauthCompat=true` 才开启）：`actor_token` 为 Agent 工作负载身份签发的紧凑 JWS `agent_token`（`actor_token_type` 可 `urn:ietf:params:oauth:token-type:jwt` 或 `urn:aauth:token-type:agent_token`），校验签名/撤销/过期/受众/工作区；开启后响应附带 `agent_token` 与 `agent_token_type:"urn:aauth:token-type:agent_token"`，`requested_token_type` 为 JWT/agent_token 时直接签发 `agent_token` 作为 `access_token`；未开启时携带 `actor_token` 返回 400。
- **公开身份元数据（ADR-0104，免登录）**：`GET /.well-known/agent-jwks.json` → `{keys:[{kty:"EC",crv:"P-256",x,y,kid,use:"sig",alg:"ES256"}...]}`（仅公钥；ACTIVE + 保留期内 RETIRED，REVOKED 不发布；`Cache-Control: max-age=300, public`）；`GET /.well-known/agent-identity.json` → `{issuer,jwksUri,tokenEndpoint,tokenExchangeGrantType,supportedSigningAlgs,coveredComponents,signatureTag,delegationHeader,aauthCompatSupported,aauthDraftName,tokenTypes}`。
- 访问令牌校验：`AuthFilter` 遇 `Authorization: Bearer oat_...` 走 OAuth 令牌校验——哈希存在、未吊销、未过期、客户端未停用、客户端创建者仍为工作区 `ACTIVE` 成员；通过后以创建者身份与令牌 scope 进入统一鉴权。默认失败 401，scope 不足 403。
- scope 路径映射与默认拒绝规则见 [ADR-0085](../adr/ADR-0085-open-platform-oauth-embed-and-signing.md)：`chat`（Agent/会话/Run/技能/文件；`sessions` 单独可访会话路径）、`workflows`（`/api/v1/admin/workflows**`、`/api/v1/admin/workflow-runs**`、`/api/v1/workflow-approvals**`）、`knowledge`（知识库/记忆及其管理接口）、`a2a`（`/api/v1/a2a/**` 协议端点，`/api/v1/files/**` 允许 `chat` 或 `a2a`，ADR-0099）；`GET /api/v1/auth/me` 与 `GET /api/v1/capabilities` 免 scope；其余路径一律需要不可分配的 `admin`。

### 2.3 应用级 API Key（rc.5，ADR-0085）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/admin/api-keys?page=&size=` | ADMIN | 分页列表 `{items:[{id,name,keyPrefix,agentProfileId,scopes,enabled,lastUsedAt,expiresAt,createdAt,updatedAt}],...}`（不含明文） |
| POST | `/api/v1/admin/api-keys` | ADMIN | `{name(1~100), agentProfileId?, scopes?, expiresInDays?(1~3650 默认 365)}` → `{key:ApiKeyView, apiKey(仅一次，pak_ 前缀)}`；审计 `api-key.create` |
| PATCH | `/api/v1/admin/api-keys/{id}` | ADMIN | `{name?, scopes?, agentProfileId?(0 清除绑定/null 不变/>0 绑定), enabled?, expiresInDays?}`；审计 `api-key.update` |
| DELETE | `/api/v1/admin/api-keys/{id}` | ADMIN | 删除（204）；审计 `api-key.delete` |

- 鉴权：`X-API-Key: pak_...` 或 `Authorization: Bearer pak_...`，scope 路径规则与 OAuth 令牌一致；失效/停用/过期 401。
- 绑定 `agentProfileId` 时：`POST /api/v1/sessions` 省略 Agent 自动绑定该 Agent、指定其他 Agent 返回 403；对非绑定 Agent 会话发起 Run / `regenerate` 返回 403 `该 API Key 仅可访问绑定的 Agent`。

### 2.4 网页嵌入与 Chat SDK（rc.5，ADR-0085）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/admin/embed-apps?page=&size=` | ADMIN | 嵌入应用分页列表 `{items:[{id,name,publicKey,agentProfileId,title,allowedOrigins,enabled,createdAt,updatedAt}],...}` |
| POST | `/api/v1/admin/embed-apps` | ADMIN | `{name, agentProfileId(须为启用中 Agent), title?(默认 Agent 名), allowedOrigins?([字符串], 仅 http/https 源、最多 20、空=仅同源), enabled?}` → `EmbedAppView`（`publicKey` 为 `emb_` 前缀）；审计 `embed-app.create` |
| PATCH | `/api/v1/admin/embed-apps/{id}` | ADMIN | 修改 name/agentProfileId/title/allowedOrigins/enabled；审计 `embed-app.update` |
| DELETE | `/api/v1/admin/embed-apps/{id}` | ADMIN | 删除嵌入应用、清理访客映射并尽力删除访客会话（204）；审计 `embed-app.delete` |
| GET | `/api/v1/public/embed/{publicKey}/config` | 公开（Origin/Referer 校验） | `{publicKey,title}`；不存在/停用 404，来源不允许 403；允许的 `Origin` 回显 `Access-Control-Allow-Origin` + `Vary: Origin` |
| GET | `/api/v1/public/embed/{publicKey}/widget.js` | 公开（Origin/Referer 校验） | 无外部依赖的嵌入脚本（悬浮按钮 + iframe），内容包含标题与 `/page` 地址；`Content-Type: application/javascript` |
| GET | `/api/v1/public/embed/{publicKey}/page` | 公开（Origin/Referer 校验） | iframe 内自包含聊天 HTML（CSP 限制，`textContent` 渲染，输入 ≤4000） |
| POST | `/api/v1/public/embed/{publicKey}/messages` | 公开（Origin/Referer 校验） | `{visitorId?(8~64 位字母数字下划线连字符，缺省生成), message(1~4000)}`，请求体 ≤64KB → `{reply, status, visitorId}`；以嵌入应用创建者身份为该访客创建/复用会话并发起 Run（同步等待终态，最长 60 秒）；来源不允许 403、不存在/停用 404、超长/非法 400、每访客每分钟 30 条超出 429 |
| OPTIONS | `/api/v1/public/embed/{publicKey}/**` | 公开 | CORS 预检：按同一来源规则返回 204 与 `Access-Control-Allow-Origin/Methods/Headers/Max-Age`，不允许来源 403 |

- 访客隔离：`embed_conversations(embed_app_id, visitor_id)` 唯一映射复用会话，不同 visitorId 使用不同会话；访客请求不写审计，不暴露会话 ID 与其他访客内容。
- 嵌入示例页见 `docs/embed-example.html`。

## 3. 工作台接口

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/capabilities` | 登录 | `CapabilitiesView{capabilities:string[], modules:[{id,name,description,capabilities,adminMenus}]}`：当前工作区已装配且功能开关启用的可选模块贡献的能力与模块清单（按 `workspace_settings` 的 `features.*` 动态过滤），前端据此渲染菜单/入口 |
| GET | `/api/v1/agents` | 登录 | Agent 目录：`AgentCatalogItem[]`（`id,kind(NATIVE/EXTERNAL),runtimeKind,name,description,systemPrompt,modelProfileId,isDefault,enabled,icon,avatar{shape,color,material,expression},category,skillKeys,knowledgeBaseKeys(null=全部已启用知识库,[]=不使用,列表=指定知识库键),…`）；`runtimeKind=NATIVE` 的 Agent 为 `kind=NATIVE`，选择外部运行底座的 Agent 为 `kind=EXTERNAL` 且携带 `runtimeKind`（如 `claude-code`） |
| GET | `/api/v1/skills` | 登录 | 合并插件技能与已启用自定义技能（`SkillView(key,name,description)`） |
| POST | `/api/v1/sessions` | 登录 | `{title?, agentProfileId?}` → `SessionView(…,agentProfileId,agentKind)`；缺省用默认 Agent；若所选 Agent 的 `runtimeKind` 非 `NATIVE`，对应运行底座未启用/不存在返回 400；`agentKind` 记录运行时底座 kind |
| GET | `/api/v1/sessions?page=&size=` | 登录 | 「我的 + 共享给我的」会话分页 `PageResult<SessionView>`（按 `updated_at DESC, id DESC`）；`SessionView` rc.3 增加 `ownerUserId`、`ownerName`、`role`（当前用户角色 `OWNER/EDITOR/PARTICIPANT/VIEWER`）、`memberCount`（含 Owner）；rc.4 增加 `parentSessionId`、`baseEventId`、`branchStatus`（`ACTIVE`/`MERGED`，主线为 null，ADR-0054）与 `branchTokenLimitM`（分支独立 Token 配额 M，NULL=不限，ADR-0055） |
| GET | `/api/v1/sessions/search?q=&page=&size=` | 登录 | 会话历史搜索（范围 = 我的 + 共享给我的；匹配标题、消息内容与事件载荷，`LOCATE` 子串匹配，SQL `EXISTS` 去笛卡尔积）：`PageResult<SessionView>` |
| GET | `/api/v1/sessions/{sessionId}` | 会话角色：Viewer+ | `SessionDetail(session, messages[], events[], activeRunId, feedbackByRun, presence?)`；`session.role` 为当前用户角色；`events` 为 `SessionEventView(id, runId, seq, type, payload(JSON 字符串), createdAt)`，`type` 取 `USER_MESSAGE`（rc.3 payload 增 `senderId/senderName`）/ `ASSISTANT_MESSAGE`（含 `partial`）/ `THOUGHT` / `PLAN` / `TOOL_CALL` / `TOOL_RESULT` / `NOTICE`（成员被移除取消记 `kind=cancelled, reason=member-removed`；rc.4 分支采纳记 `kind=branch-merged`，payload 见 `/merge`）/ `CONTEXT_BOUNDARY` / `QUEUED_MESSAGE`（增 `senderId/senderName`）/ `CHAT_MESSAGE`；`activeRunId` 为当前未终态 Run（RUNNING/PENDING/WAITING_CONFIRMATION/QUEUED 优先运行中），用于前端重连事件流；`feedbackByRun` 为当前用户在该会话各 Run 的反馈映射（`runId → UP/DOWN`）；`presence` 为 `{count, names}`（当前在线 SSE 连接数与去重后的前 5 个显示名，无连接时 `{count:0,names:[]}`） |
| DELETE | `/api/v1/sessions/{sessionId}` | 会话角色：Owner | 204；取消未终态 Run，删除会话的消息、事件、`session_members` 成员行，关闭会话 SSE，并调用运行底座端口清理外部绑定与状态目录；审计 `session.delete` |
| POST | `/api/v1/sessions/{sessionId}/context/reset` | 会话角色：Editor+ | 清空当前上下文（要求会话空闲，否则 400）：追加 `CONTEXT_BOUNDARY(reason=clear)` 事件、更新上下文边界、重置外部底座 ACP 绑定；历史事件与消息保留；返回 `SessionDetail`；审计 `session.context.reset` |
| POST | `/api/v1/sessions/{sessionId}/compact` | 会话角色：Editor+ | 压缩当前上下文（要求空闲）：当前上下文交给模型生成 ≤400 字摘要，追加 `CONTEXT_BOUNDARY(reason=compact, summary)`，写入一条 `【此前对话摘要】` 系统历史消息并重置外部底座绑定，后续上下文只带摘要与新消息；返回 `SessionDetail`；无模型/无可压缩内容返回 400；审计 `session.compact` |
| POST | `/api/v1/sessions/{sessionId}/rewind` | 会话角色：Editor+ | `{eventId}`：回退到指定事件（要求空闲），删除其后的事件与消息并按剩余最近边界恢复 `context_clear_message_id`，重置外部底座绑定；返回 `SessionDetail`；审计 `session.rewind` |
| POST | `/api/v1/sessions/{sessionId}/fork` | 会话角色：Editor+ | `{throughEventId?, title?, tokenLimitM?}`：**创建分支会话**（ADR-0054/0055）：复制会话（可只到指定事件）的消息与事件到新分支（标题缺省 `原标题 · 分支`，事件载荷中的 `messageId` 重映射；含 `CHAT_MESSAGE` 事件但副本 `chat_heard_event_id` 取复制后最大聊天事件 id 视为已读）；记录 `parentSessionId=源会话`、`baseEventId=throughEventId`（缺省为源会话当前最大事件 id）、`branchStatus=ACTIVE`、`branchTokenLimitM=tokenLimitM`；**新分支归执行创建的当前用户（Owner），继承父会话成员（排除创建者；父 Owner 自动成为分支 `EDITOR`），父会话成员变更递归传播到分支**；分支内操作不改主线；返回新 `SessionView`；审计 `session.fork` |
| PATCH | `/api/v1/sessions/{sessionId}/branch` | 分支 Editor+ | `{tokenLimitM?: number\|null}` 设置/清空分支独立 Token 配额（M，null/≤0 清空；非分支 400）；返回 `SessionView`；审计 `session.branch.update` |
| POST | `/api/v1/sessions/{sessionId}/merge` | 分支 `Editor+` 且所属主线 `Editor+` | **采纳分支到主线**（ADR-0054/0055，`sessionId` 为分支）：`{cherryPickEventIds?: number[], artifactConflictPolicy?: "RENAME"\|"SKIP"\|"REPLACE"}`，默认 `RENAME`；仅 `ACTIVE` 分支可采纳，主线会话或已采纳分支 400。自动合并分支产物（`files(kind=ARTIFACT)`）：无同名复制实体文件登记到主线；同名同 sha256 跳过；同名不同内容记冲突并按策略 `RENAME`（默认，复制为 `原名 (分支<id>).ext`）/`SKIP`/`REPLACE`（覆盖主线同名产物登记）；`cherryPickEventIds` 仅允许分支 `USER_MESSAGE`/`ASSISTANT_MESSAGE`（≤50 条），按序复制消息（`run_id` 置空）与事件到主线并广播 SSE；在主线追加 `NOTICE(kind=branch-merged)`（payload 含 `branchSessionId/branchTitle/baseEventId/summary/mergedArtifacts/renamedArtifacts/skippedArtifacts/conflicts/cherryPickedEvents/mergedBy/mergedByName/message`）；分支置 `branchStatus=MERGED`、写 `merged_at`；返回 `BranchMergeResult{branch, cherryPickedEvents, mergedArtifacts, renamedArtifacts, skippedArtifacts, conflicts}`；审计 `session.branch.merge` |
| GET | `/api/v1/sessions/{sessionId}/summary` | 会话角色：Viewer+ | 会话纪要 `{sessionId,summary,coveredUntilMessageId,updatedAt}`（尚未生成时 summary 为 null；知识库模块关闭时 404）；通过 `ChatApi.getSession` 校验会话访问权，非成员 404 |
| POST | `/api/v1/sessions/{sessionId}/summary/refresh` | 会话角色：Participant+ | 手动刷新会话纪要：把较早消息（保留最近 `memory.keepRecent` 条）交给模型压缩并写入 `session_summaries`；消息不足返回 400；审计 `memory.summary.refresh` |
| POST | `/api/v1/sessions/{sessionId}/runs` | 会话角色：Participant+ | `{content, attachmentIds[], skillKey?, mentions?:[{type:"user"|"agent", id?, label}]}` → `RunView`（`runs.initiator_user_id` = 当前用户；「对 Agent」模式的 `@成员` 仅记入 `QUEUED_MESSAGE`/`USER_MESSAGE` 载荷 `mentions` 展示、不通知）；审计 `run.start`（targetId=runId，actor 为当前用户）。非 NATIVE 运行底座的 Agent 忽略 `skillKey`：附件复制到会话工作区，在 Docker 云端沙箱中运行对应底座的 ACP 会话。同一会话同时只允许一个活跃 Run：已有未终态 Run 时新建 Run 状态为 `QUEUED`（落 `QUEUED_MESSAGE` 事件，待当前 Run 结束后自动按序执行）；无活跃 Run 时立即执行。用户 Token 配额按当前用户（发起人）检查 |
| POST | `/api/v1/sessions/{sessionId}/regenerate` | 会话角色：Editor+ | 重新生成最后一条用户提问的回答（要求会话空闲，否则 400；无用户提问或内容为空 400）：清理该提问之后的助手/思考/工具/通知事件与消息并重置外部底座绑定，复用用户消息（原提问人 `senderName` 前缀保留）、原 Run 的 `skill_key` 与上传附件（`files.run_id` 转到新 Run）重新发起 Run（新 Run `initiator_user_id` = 原提问发送人，配额按原提问发送人检查），不新增 `USER_MESSAGE`；返回新 `RunView`；审计 `run.regenerate`（targetId=runId） |
| GET | `/api/v1/runs/{runId}` | 会话角色：Viewer+ | Run 状态、tokens、错误、时间（非会话成员 404 `Run 不存在`） |
| POST | `/api/v1/runs/{runId}/confirm` | Participant（仅本人 `initiator_user_id` 发起的 Run）/ Editor+（任意 Run） | `{stepId, approve}` 幂等；不满足条件返回 403，非会话成员 404；审计 `run.confirm`（记录实际答复人） |
| POST | `/api/v1/runs/{runId}/cancel` | Participant（仅本人发起的 Run）/ Editor+（任意 Run，含他人排队 Run） | 取消运行（排队中 Run 同样按此规则）；不满足条件 403、非会话成员 404；审计 `run.cancel` |
| GET | `/api/v1/runs/{runId}/feedback` | 会话角色：Viewer+ | 当前用户对该 Run 的反馈 `{runId, rating(UP/DOWN 或 null), updatedAt}` |
| PUT | `/api/v1/runs/{runId}/feedback` | 会话角色：Viewer+ | `{rating: UP\|DOWN}`（其它值 400）：按 `(run_id, user_id)` 幂等覆盖写入 `run_feedback`；返回反馈视图；审计 `run.feedback` |
| DELETE | `/api/v1/runs/{runId}/feedback` | 会话角色：Viewer+ | 204；清除当前用户对该 Run 的反馈；审计 `run.feedback.clear` |
| GET | `/api/v1/runs/{runId}/events?afterSeq=` | 会话角色：Viewer+ | SSE 事件流（rc.3 从「仅所有者」放宽为会话成员均可订阅 token/工具/确认流；非成员 404） |
| POST | `/api/v1/files` | 登录 | multipart `file` 上传；审计 `file.upload`；返回 `FileView` |
| GET | `/api/v1/files/{fileId}/content` | 登录（按文件所属会话鉴权） | 下载文件内容：文件 `session_id` 非空时要求当前用户为该会话成员（任意角色，非成员 404 `文件不存在`，跨工作区成员同样放行）；`session_id` 为空（未绑定会话上传件）时保持同工作区可下载。审计不新增 |
| PATCH | `/api/v1/sessions/{sessionId}/chat-messages/{eventId}` | 发送人本人（Participant+） | `{content}` 编辑自己的聊天消息：仅原地更新 `CHAT_MESSAGE` 事件 payload（`editedAt`/`content`），已撤回或非本人 400/403，非法/空内容 400；返回更新后的 `SessionEventView` 并经会话 SSE 广播更新；不写审计 |
| DELETE | `/api/v1/sessions/{sessionId}/chat-messages/{eventId}` | 发送人本人或 Editor+ | 撤回聊天消息：payload 写 `recalled:true`、`recalledBy`、`recalledAt`，`content` 置「已撤回消息」；已撤回重复撤回幂等/400；返回更新后的 `SessionEventView` 并广播；不写审计 |
| POST | `/api/v1/sessions/{sessionId}/share-links` | 会话角色：Owner | `{expiresInHours?}`（1~8760 小时；不传/留空表示永久有效，`expiresAt=null`）→ `CreateShareLinkResult{link:{id,tokenPrefix,expiresAt,createdAt}, token, path:"/share/{token}"}`；token 32 随机字节 Base64url 明文只返回一次、库内只存 SHA-256；审计 `session.share-link.create` |
| GET | `/api/v1/sessions/{sessionId}/share-links` | 会话角色：Owner | 返回 `SessionShareLinkView[]`（仅前缀与到期时间） |
| DELETE | `/api/v1/sessions/{sessionId}/share-links/{linkId}` | 会话角色：Owner | 204；撤销链接；审计 `session.share-link.revoke` |
| GET | `/api/v1/public/shares/{token}` | 公开（免登录） | 只读会话视图 `PublicSharedSession{title,createdAt,updatedAt,messages[],events[]}`（不含成员/归属/内部配置）；无效/撤销/过期统一 404 |
| GET | `/api/v1/notifications?page=&size=` | 登录 | 当前用户站内通知分页 `PageResult<NotificationView{id,type,title,content,sessionId,eventId,actorId,read,createdAt}>`（`type`：`mention` / `session.shared` / `session.owner`） |
| GET | `/api/v1/notifications/unread-count` | 登录 | `{count}` 未读数 |
| POST | `/api/v1/notifications/{id}/read` | 登录（本人通知） | 204 标记已读（纯展示，不写审计） |
| POST | `/api/v1/notifications/read-all` | 登录 | 204 全部已读 |
| GET | `/api/v1/sessions/{sessionId}/widgets` | 会话角色：Viewer+ | 会话交互产物列表 `HtmlWidgetView{id,sessionId,runId,name,version,createdAt,kind,sourceRef,sourceUri}[]`（`kind`：`HTML` / `MCP_APP` / `A2UI`，ADR-0101） |
| GET | `/api/v1/widgets/{widgetId}/render` | 会话角色：Viewer+ | `text/html` 渲染沙箱产物（HTML 与 MCP_APP）；响应头 `Content-Security-Policy: sandbox allow-scripts allow-forms; default-src 'none'; ... connect-src 'none'; ...`、`nosniff`、`no-store`（ADR-0039）；MCP_APP 对应 ui:// 资源被管理员禁用时 403；A2UI 产物返回 400（请用 definition + 声明式渲染器） |
| GET | `/api/v1/widgets/{widgetId}/definition` | 会话角色：Viewer+ | 产物定义 `WidgetDefinition{id,sessionId,runId,name,version,kind,sourceRef,sourceUri,payload}`：MCP_APP `payload={extensionId,serverRef,resourceUri,toolName,toolCallId,content,structuredContent,isError}`；A2UI `payload` 为声明式 spec（ADR-0101）；资源禁用时 403 |
| GET | `/api/v1/widgets/{widgetId}/mcp-app/tools` | 会话角色：Viewer+ | MCP App 同 Server 工具列表 `UiToolView{name,description,inputSchemaJson,readOnly,destructive,uiResourceUri}[]`（经 MCP 网关实时 `tools/list`） |
| POST | `/api/v1/widgets/{widgetId}/mcp-app/tool-call` | 会话角色：Participant+ | MCP App 界面发起的工具调用 `{name, arguments?, confirmed?}` → `UiToolCallResult{status, toolName, argumentsJson, content, isError, structuredContentJson}`；`status`：`OK` / `ERROR` / `CONFIRMATION_REQUIRED`（策略需确认且未带 `confirmed:true` 时）；经 `ToolGateway.invokeUiTool`（注册表解析、参数校验、确认策略、输出护栏、不可信边界）；资源禁用 403；审计 `mcp-app.tool.call`（ADR-0101） |
| POST | `/api/v1/widgets/{widgetId}/mcp-app/context` | 会话角色：Participant+ | MCP App `updateModelContext` 上报 `{content?, structuredContent?}`（序列化后 ≤16KB，按 widget 覆盖写 `mcp_ui_contexts`）；后续 Run 由 `McpAppContextAugmenter` 以不可信标注注入系统提示词；资源禁用 403；审计 `mcp-app.context.update` |
| POST | `/api/v1/ag-ui/run` | 登录 / PAT / OAuth / API Key（需 `chat` scope；`AuthFilter` 放行跨源写 + CORS） | AG-UI 兼容 SSE 端点（`text/event-stream`，每帧 `data: <AG-UI 事件 JSON>`）：请求 `RunAgentInput{threadId?, runId?, sessionId?, title?, agentProfileId?, messages:[{id?,role,content}], state?, tools?, context?, forwardedProps?}`，取最后一条 user 消息（字符串或 `{type:'text',text}` 片段）经现有会话/Run 链路执行；未传 `sessionId` 时新建会话（API Key 绑定 Agent 时强制绑定）；输出 `RUN_STARTED`、`THINKING_START`/`THINKING_TEXT_MESSAGE_CONTENT`/`THINKING_END`、`TEXT_MESSAGE_START`/`CONTENT`/`END`、`TOOL_CALL_START`/`ARGS`/`END`/`RESULT`、`STATE_SNAPSHOT`（plan）、`CUSTOM`（`plugento.confirmation.required` / `plugento.artifact.created` / `plugento.notice`）、`RUN_ERROR`、`RUN_FINISHED`；审计 `ag-ui.run`（ADR-0101） |

## 4. 管理端接口

### 4.1 扩展与槽位

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/extensions?page=&size=` | 扩展分页列表（`ExtensionView`，含 `serverRef` 接入形态、`removable` 与 `runtimeIsolation`：`WORKSPACE`/`GLOBAL`）；`enabled` 修改审计 `extension.update` |
| POST | `/api/v1/extensions/gateway` | 从 MCP 网关目录生成插件接入包并安装：`{id,name,description?,serverRef,tools?,trustLevel?}`（`trustLevel` 仅 `community`/`verified`，默认 `community`；`tools` 空表示 `"*"`）；经网关校验 `serverRef`/白名单工具；审计 `extension.install` |
| PATCH | `/api/v1/extensions/{extensionId}` | `{enabled}` 启停 |
| PUT | `/api/v1/extensions/{extensionId}/runtime-isolation` | `{runtimeIsolation}`（`WORKSPACE` 默认 / `GLOBAL`）设置插件运行隔离模式；审计 `extension.runtime-isolation`；重置该插件全部会话 |
| POST | `/api/v1/extensions/install` | multipart zip（≤20MB）；审计 `extension.install`；归档版本；网关插件安装时校验 `serverRef` 与白名单工具 |
| DELETE | `/api/v1/extensions/{extensionId}` | 卸载非内置、管理端安装的插件：仅当其他 workspace 无该扩展安装记录时允许（否则 400）；删除本 workspace 的安装记录、配置与版本归档，注销工具并清理安装目录；同 id 的目录插件重新加载；审计 `extension.uninstall`；不删除网关中的 MCP Server；204 No Content |
| GET | `/api/v1/extensions/{extensionId}/config` | 配置 schema + 普通值回显 + `configuredSecrets`（secret 不回显）；按当前插件隔离模式读取工作区配置或全局配置 |
| PUT | `/api/v1/extensions/{extensionId}/config` | `{values:{key:value}}`；secret 留空保持；按当前隔离模式写入工作区或全局配置；审计 `extension.config.update`；保存后重置插件连接使新 env 生效 |
| GET | `/api/v1/extensions/{extensionId}/logs?tail=200` | 运行状态/连接状态/lastError/stderr 环形日志（≤500 行） |
| GET | `/api/v1/extensions/{extensionId}/health` | 扩展健康状态 |
| GET | `/api/v1/extensions/{extensionId}/versions` | 版本历史 |
| POST | `/api/v1/extensions/{extensionId}/versions/{version}/rollback` | 回滚；审计 `extension.rollback` |
| GET | `/api/v1/slots` | 当前管理员工作区的 14 槽位列表：`slot,label,description,currentExtensionId,options[{extensionId,name}]`（未绑定工作区回落全局默认实现） |
| PUT | `/api/v1/slots/{slot}/binding` | `{extensionId}` 仅切换当前工作区绑定并持久化；审计 `slot.bind` |

### 4.1.1 MCP Apps UI 资源审查（0.0.2-rc.2，[ADR-0101](../adr/ADR-0101-mcp-apps-ag-ui-a2ui.md)）

仅 ADMIN（`/api/v1/admin/**`）；列表统一分页 `PageResult`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/mcp-apps/resources?page=&size=` | 已缓存的 MCP UI 资源分页 `PageResult<UiResourceView{id,serverRef,resourceUri,name,mimeType,sizeBytes,sha256,enabled,fetchedAt,updatedAt}>` |
| GET | `/api/v1/admin/mcp-apps/resources/{id}` | 审查详情 `{resource, html}`（原始 HTML 供管理端审查，不在管理端执行） |
| POST | `/api/v1/admin/mcp-apps/resources/refresh` | `{serverRef}`：经 MCP 网关 `tools/list` 发现工具 `_meta.ui.resourceUri` 声明的 ui:// 资源并逐个 `resources/read` 缓存（仅 `text/html`、≤512KB）；返回 `RefreshResult{serverRef,discovered,fetched,errors,items}`；审计 `mcp-app.resource.refresh` |
| PUT | `/api/v1/admin/mcp-apps/resources/{id}` | `{enabled}` 启用/禁用该 UI 资源（`AuditChanges` 记录 before/after）；审计 `mcp-app.resource.update`；禁用后工作台该资源产物 render/definition 403、UI 工具调用与上下文更新 403、后续工具调用不再生成该资源产物 |

### 4.2 模型、Agent、技能、成员

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET/POST/PATCH/DELETE | `/api/v1/llm-profiles`（`/{id}`） | 模型 Profile CRUD；字段 `name/providerKind/baseUrl/model/contextWindow/apiKey/isDefault/enabled`，`contextWindow` 默认 128000、范围 1024~10000000（越界 400）；`apiKey` 加密、不回显；审计 `llm.create/update/delete` |
| POST | `/api/v1/llm-profiles/models` | `{baseUrl, apiKey}` → `string[]`：服务端请求 `{baseUrl}/models`（Bearer apiKey）解析 `data[].id` 并排序，供管理端「获取模型」弹窗选择；审计 `llm.models.fetch`（审计请求体中 apiKey 自动脱敏） |
| GET | `/api/v1/agent-profiles?page=&size=` | 工作区 Agent 分页 |
| GET | `/api/v1/agent-profiles/templates` | 5 个 Agent 模板（`AgentTemplate`） |
| POST | `/api/v1/agent-profiles/templates/{templateKey}/install` | 安装模板（重名报错）；审计 `agent.create` |
| POST/PATCH/DELETE | `/api/v1/agent-profiles`（`/{id}`） | Agent CRUD（icon/avatar/category/runtimeKind/skillKeys/pluginKeys/knowledgeBaseKeys/quota/isDefault/enabled）；`avatar{shape,color,material,expression}` 为动效头像外观（Bloub 预设白名单：shape ∈ circle/cloud/ghost/octopus/droplet/squircle/capsule/diamond/flower/hexagon/pebble/pentagon/spark/triangle，color ∈ ink/brown/red/orange/amber/green/turquoise/blue/purple/pink/gray，material ∈ flat/plush/sticker/matrix，expression ∈ natural/focus/curious/unsure/smile/surprise/concern/firm/drowsy）；缺省字段回退默认（circle/blue/flat/natural），非白名单值 400；PATCH 不传 `avatar` 保持原值，传对象整体替换；响应始终返回解析后的 `avatar` 对象；`runtimeKind` 默认 `NATIVE`，可填运行底座 key（需为已启用底座）；非 `NATIVE` 时 `systemPrompt` 可为空；`pluginKeys` 为可用插件 id 数组（`null` 兼容旧行为=全部已启用插件，`[]`=不授予插件工具，PATCH 不传=保持原值）；`knowledgeBaseKeys` 为可用知识库 key 数组（`null`=全部启用知识库，`[]`=不使用知识库，数组=指定知识库；PATCH 不传=保持原值），知识检索按 Agent 绑定的知识库过滤；`quota{sharedFiveHourM,sharedWeeklyM,sharedMonthlyM,userFiveHourM,userWeeklyM,userMonthlyM}` 为多窗口 Token 配额（单位 M，最多 3 位小数；null/0=该窗口不限；PATCH 不传 `quota` 保持原值，传对象整体替换 6 个字段，负数/超精度 400）。共享额度按 Agent 所有用户合计，用户默认额度按每个用户合计；新建 Run / 重新生成 / 排队 Run 启动前检查所有已配置窗口，超限返回 429 `{"error":"Agent「…」<窗口><共享/用户> Token 限额已用尽…"}`；已在运行的 Run 允许完成；审计 `agent.create/update/delete` |；`promptTemplateId`（null=更新时不修改 / 0=清除引用改回自定义提示词 / >0=引用提示词模板，校验模板与版本存在、必填变量有值）、`promptVersionNo`（null=跟随模板线上版本）、`promptVariables`（绑定处变量值；引用模板时 `systemPrompt` 可为空，模板解析优先级见 ADR-0060）
| GET | `/api/v1/agent-profiles/{id}/user-quotas` | 该 Agent 的单用户配额覆盖列表：`[{userId,fiveHourM,weeklyM,monthlyM}]`（未覆盖窗口为 null，回退用户默认额度） |
| PUT | `/api/v1/agent-profiles/{id}/user-quotas/{userId}` | 设置单用户覆盖 `{fiveHourM?,weeklyM?,monthlyM?}`（单位 M；null/0 清除该窗口覆盖；整体替换该用户覆盖；可高于或低于用户默认额度）；审计 `agent.quota.user.update` |
| DELETE | `/api/v1/agent-profiles/{id}/user-quotas/{userId}` | 清除该用户全部窗口覆盖，回退用户默认额度；审计 `agent.quota.user.delete` |
| GET | `/api/v1/agent-profiles/{id}/release` | Agent 发布状态：`{agentId, publishedVersionNo, latestVersionNo, canaryVersionNo, canaryPercent}`（ADR-0096） |
| GET | `/api/v1/agent-profiles/{id}/versions?page=&size=` | 版本历史分页 `PageResult<{versionNo, changeNote, createdBy, createdAt, published, canary}>`（倒序；创建/更新/回滚自动记录，老数据首次访问补录 v1） |
| GET | `/api/v1/agent-profiles/{id}/versions/{versionNo}` | 版本快照详情 `{versionNo, snapshotJson, changeNote, createdBy, createdAt}`；不存在 404 |
| GET | `/api/v1/agent-profiles/{id}/versions/diff?from=&to=` | 字段级差异 `{fromVersionNo, toVersionNo, changes:[{field, fromValue, toValue}]}`（逐字段比较快照，值截断 500 字） |
| POST | `/api/v1/agent-profiles/{id}/publish` | 发布版本 `{versionNo?, gateDatasetId?, minToolAccuracy?, maxInvalidToolRate?, maxAvgSteps?}`：`versionNo` 缺省最新版本；传 `gateDatasetId` 时启用评测门禁（需评测模块启用、评测集绑定当前 Agent、最近一次运行 `COMPLETED` 且 `totalCases>0 && passedCases==totalCases`，否则 400）；`minToolAccuracy`/`maxInvalidToolRate`（0~1）与 `maxAvgSteps`（≥0）为可选轨迹门禁阈值（ADR-0106），非空时要求最近一次运行汇总的 `toolAccuracy`/`invalidToolRate`/`avgSteps` 达标（指标为 null 视为不达标），未同时传 `gateDatasetId` 或越界 400；返回 `AgentReleaseView`；审计 `agent.publish` |
| POST | `/api/v1/agent-profiles/{id}/canary` | 设置灰度 `{versionNo?, percent}`：`percent` 0~100（0 关闭并清空灰度版本，非法 400）；运行时按 `session.id % 100 < canaryPercent` 稳定分桶用灰度版本快照覆盖 Agent 配置；返回 `AgentReleaseView`；审计 `agent.canary.update` |
| POST | `/api/v1/agent-profiles/{id}/versions/{versionNo}/rollback` | 回滚到指定版本（快照覆盖当前配置并生成新版本，changeNote「回滚至 vN」，不改 `publishedVersionNo`）；返回 `AgentProfileView`；审计 `agent.rollback` |
| POST | `/api/v1/agent-profiles/icon` | multipart 图标（PNG/JPG/WebP/GIF ≤1MB，magic 校验）→ `{url:"/api/v1/agent-icons/<uuid>.<ext>"}`；审计 `agent.icon.upload` |
| GET | `/api/v1/agent-icons/{fileName}` | 公开缓存读取图标（`Cache-Control` 1 年 + `nosniff`） |
| GET | `/api/v1/admin/skills?page=&size=` | 合并插件+自定义技能分页；视图含 `source/trustLevel/license/compatibility/metadata/allowedTools/contentHash`（ADR-0102） |
| GET | `/api/v1/admin/skills/templates` | 5 个技能模板及 installed 状态 |
| POST | `/api/v1/admin/skills/templates/{key}/install` | 安装技能模板；审计 `skill.create` |
| POST/PATCH/DELETE | `/api/v1/admin/skills`（`/{id}`） | 自定义技能 CRUD；审计 `skill.create/update/delete` |
| POST | `/api/v1/admin/skills/import` | 导入 Agent Skills（SKILL.md，ADR-0102，仅 ADMIN）：`{fileName?,content?,files?:[{path,content?}],zipBase64?}` 三选一（单文件 / 目录 / zip ≤1MB）；校验 frontmatter（name ≤64 小写字母数字连字符且与一级目录同名、description ≤1024、license/compatibility/metadata/allowed-tools），同名（含插件技能）已存在 400；首版仅保存纯文本 SKILL.md，其余文件列入 `ignoredFiles`；落库 `source=import`、`trustLevel=community` 并记录 `contentHash`；返回 `{skill, ignoredFiles, warnings}`；审计 `skill.import` |
| GET | `/api/v1/admin/skills/{id}/export` | 导出自定义技能为标准 SKILL.md 包（仅 ADMIN）：`application/zip`，内含 `<name>/SKILL.md`（规范 frontmatter + 正文），`Content-Disposition: attachment; filename="<name>.zip"`；不存在 404 |
| GET | `/api/v1/admin/prompts?page=&size=&keyword=&category=` | 提示词模板分页（keyword 匹配名称/Key/描述/内容/标签，category 精确筛选）：`PageResult<PromptTemplateView>`，含草稿 `content/variables`、`currentVersion`、`publishedVersion`、`publishedContent`（ADR-0060） |
| GET | `/api/v1/admin/prompts/options` | 绑定选择器轻量摘要列表 `PromptTemplateSummary[]` |
| GET | `/api/v1/admin/prompts/builtin` | 5 个内置提示词模板及 installed 状态 |
| POST | `/api/v1/admin/prompts/builtin/{key}/install` | 内置模板导入为工作区 v1 线上版本；审计 `prompt.create` |
| POST | `/api/v1/admin/prompts/preview` | 试渲染只读 dry-run（不写审计）：`{content,variables[],values{},context{}}` → `{rendered,unresolved[]}`；自动填充 `date/datetime` |
| POST/PATCH/DELETE | `/api/v1/admin/prompts`（`/{id}`） | 提示词模板 CRUD：Key 创建后不可改；编辑内容/变量生成草稿版本（`currentVersion+1`），元数据修改不产生版本；被引用时删除返回 400；审计 `prompt.create/update/delete` |
| GET | `/api/v1/admin/prompts/{id}/versions?page=&size=`、`/{id}/versions/{versionNo}` | 版本历史分页与单个版本（`PromptVersionView{versionNo,content,variables,changeNote,published,createdBy,createdAt}`） |
| POST | `/api/v1/admin/prompts/{id}/versions/{versionNo}/publish` | 设为线上版本（运行时生效）；审计 `prompt.publish` |
| POST | `/api/v1/admin/prompts/{id}/versions/{versionNo}/restore` | 旧版本内容恢复为新草稿版本（不改线上）；审计 `prompt.restore` |
| GET | `/api/v1/admin/prompts/{id}/references` | 引用列表 `PromptReference{type,id,name,detail,versionNo}[]`，type ∈ `AGENT/SCHEDULED_TASK/WEBHOOK/WORKFLOW/PROMPT_TEMPLATE` |
| GET | `/api/v1/member-directory?q=&scope=` | 登录 | 成员目录（rc.3）：`[{id, displayName}]`（只含 `ACTIVE` 成员，按 `displayName`/`username` 模糊匹配，最多返回 20 条，`q` 为空取前 20）；`scope` 默认本工作区，`scope=all` 跨工作区全量目录（供跨工作区邀请）。供分享弹窗与 `@` 选人。**注意路径不是 `/members/**`**，避免被 `AuthFilter` ADMIN 规则拦截；不返回 username/password/role |
| GET | `/api/v1/sessions/{sessionId}/members` | 会话角色：Viewer+ | 会话成员视图 `{owner:{userId,displayName}, members:[{userId,displayName,role,invitedBy,createdAt}], myRole}`；非成员 404 |
| POST | `/api/v1/sessions/{sessionId}/members` | 会话角色：Owner | 分享/添加成员 `{userId, role}` → `SessionMembersView`（`role` ∈ `EDITOR`/`PARTICIPANT`/`VIEWER`，不能授 `OWNER`；目标用户必须是当前工作区 `ACTIVE` 成员；若已存在该成员则按改角色处理记 `session.member.update`，否则新增）：写 `session_members` + `AuditChanges` before/after；新增审计 `session.member.add` |
| PATCH | `/api/v1/sessions/{sessionId}/members/{userId}` | 会话角色：Owner | 改成员角色 `{role}`（`EDITOR`/`PARTICIPANT`/`VIEWER`）→ `SessionMembersView`；目标不是该会话成员返回 404；审计 `session.member.update` |
| DELETE | `/api/v1/sessions/{sessionId}/members/{userId}` | 会话角色：Owner | 移除成员：删 `session_members` 行（目标不是成员 404）、取消该成员发起的全部未终态 Run（含 `QUEUED`，删 `QUEUED_MESSAGE`、写 `NOTICE(kind=cancelled, reason=member-removed)` 并拒绝其工具确认）、关闭其会话 SSE 连接（服务端 `closed` 帧断流并离开在场）；204；审计 `session.member.remove` |
| POST | `/api/v1/sessions/{sessionId}/owner` | 会话角色：Owner | 转移会话所有者 `{userId}` → `SessionMembersView`：目标必须是当前会话成员（非成员 404；目标是当前所有者 400；缺 `userId` 400）；原所有者降为 `EDITOR` 留在 `session_members`，新所有者成员行移除；写 `NOTICE(kind=owner-transferred)` 广播 `session.event` 帧、给新所有者写站内通知 `session.owner`；审计 `session.owner.transfer`（targetId=sessionId，changes 记 `ownerUserId` 前后值） |
| DELETE | `/api/v1/sessions/{sessionId}/members/me` | 会话角色：Viewer+（非 Owner） | 成员主动退出会话：Owner 调用 400（需先转让所有者）、非成员 404；删自身 `session_members` 行、取消其未终态 Run（含 `QUEUED`，写 `NOTICE(kind=cancelled, reason=member-left)` 并拒绝其工具确认）、关闭其会话 SSE 连接（`closed` 帧断流），之后访问一律 404，可被再次分享加入；204；审计 `session.member.leave` |
| GET | `/api/v1/sessions/{sessionId}/events/stream?afterId=` | 会话角色：Viewer+ | 会话级 SSE（`text/event-stream`）：订阅注册后先回放 `session_events` 中 `id > afterId` 的事件（`event: session.event`，`id: <sessionEventId>`，`data` 为 `SessionEventView` JSON），再接实时事件与 `event: presence.updated`（`data: {count, names}`，有连接建立/断开时广播；服务端每 15s 发 SSE comment `: ping` 防代理空闲断开）；被移除成员/会话删除时服务端以 `closed` 帧结束连接。连接关闭即离开在场，不落库 |
| POST | `/api/v1/sessions/{sessionId}/chat-messages` | 会话角色：Participant+ | 发送人类聊天消息 `{content, mentions?:[{type:"user"|"agent", id?, label}]}`（`content` trim 非空、≤4000 字符；`mentions[].type` 仅 `user`/`agent`）：写 `session_events` 类型 `CHAT_MESSAGE`（`run_id=NULL`、`seq=0`，payload 含 `senderId/senderName/content/mentions`），广播 `session.event`，返回该 `SessionEventView`（200）；**不建 Run、不写 `messages`、不进入排队**、不写审计（纯展示写入） |
| GET | `/api/v1/members?page=&size=` | 成员分页 |
| POST | `/api/v1/members` | `{username,password(≥8),displayName,role}`；审计 `member.create` |
| DELETE | `/api/v1/members/{userId}` | 移除成员；审计 `member.delete` |

### 4.2.1 知识库 Phase 3 与通用 ACL（rc.3，[ADR-0040](../adr/ADR-0040-knowledge-phase3.md) / [ADR-0037](../adr/ADR-0037-session-collaboration-enhancements.md)）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/evaluate` | ADMIN | `{cases:[{query,expectedDocumentName}], topK?}` → `EvalResult{total,top1Accuracy,recall,mrr,cases[]}`；审计 `knowledge.evaluate` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/sources` | ADMIN | 文档源列表 `KnowledgeSourceView[]` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/sources` | ADMIN | `{name, config(JSON字符串)}` 登记文档源（`http-json`：`{"url":"..."}`）；审计 `knowledge.source.create` |
| DELETE | `/api/v1/admin/knowledge-bases/{kbKey}/sources/{id}` | ADMIN | 204 删除文档源；审计 `knowledge.source.delete` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/sources/{id}/sync` | ADMIN | 同步文档源 → `SourceSyncResult{synced,status,lastError}`；审计 `knowledge.source.sync` |
| GET/POST | `/api/v1/acl/{resourceType}/{resourceId}` | ADMIN | 查询/授予 ACL 条目 `{subjectType(USER/ROLE/ORG), subjectId, permission, effect(ALLOW/DENY)}`；`ORG` 的 subjectId 为本工作区组织单元 ID（成员继承直属单元及全部上级单元，单元不存在 400）；授予审计 `acl.grant` |
| GET | `/api/v1/acl/entries?resourceType=&resourceId=&subjectType=&subjectId=&page=&size=` | ADMIN | 管理端统一查询：按可选条件过滤本工作区 ACL 条目，`id DESC` 分页返回 `PageResult`（`items` 为 `AclEntryView`，ADR-0069） |
| GET | `/api/v1/acl/{resourceType}/{resourceId}/check?userId=&permission=USE` | ADMIN | 判定某用户对资源的有效权限（含组织单元继承、DENY 优先、ADMIN 恒放行）→ `{resourceType,resourceId,userId,permission,allowed}` |
| DELETE | `/api/v1/acl/{resourceType}/{resourceId}/{entryId}` | ADMIN | 删除 ACL 条目；审计 `acl.revoke` |

### 4.2.2 知识库 v2（rc.4，[ADR-0061](../adr/ADR-0061-knowledge-v2.md)）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/search` | ADMIN | 请求体 `{query, topK?, mode?, debug?, tags?}`（`tags` 按文档标签 AND 过滤，召回阶段生效）：`debug=true` 时返回 `SearchDebugView{mode,rounds,candidateCount,judgedCount,latencyMs,variants,hops,candidates[{chunkId,documentId,documentName,anchor,snippet,lexicalRank,vectorRank,fusedScore,judgeScore,finalRank,injected}]}`（与 Run 注入、评测共用 `RetrievalPipeline`；记检索日志 `source=TEST`），否则返回 `SearchHit[]` |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}/documents/{id}` | ADMIN | 修改文档标签 `{tags:string[]}`（≤20 个、每个 ≤40 字）；审计 `knowledge.document.update` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/documents/{id}/download` | ADMIN | 下载文档原文件（核对引用用） |
| GET / POST | `/api/v1/admin/knowledge-bases/{kbKey}/eval-sets` | ADMIN | 评测集列表 / 新建 `{name, cases:[{query, expectedDocumentName}]}`（1~200 条）；新建审计 `knowledge.evalset.create` |
| PATCH / DELETE | `/api/v1/admin/knowledge-bases/{kbKey}/eval-sets/{id}` | ADMIN | 修改名称 / 用例；删除评测集；审计 `knowledge.evalset.update` / `knowledge.evalset.delete` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/eval-sets/{id}/run` | ADMIN | 运行评测集（使用当前检索模式与 `knowledge.topK`），落 `knowledge_eval_runs` → `EvalRunView{id,setId,mode,topK,total,top1Accuracy,recall,mrr,createdAt,cases[]}`；审计 `knowledge.evalset.run` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/eval-sets/{id}/runs` | ADMIN | 最近 50 次评测运行历史（含逐用例明细） |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/gaps?days=&limit=` | ADMIN | 知识缺口 `[{query,count,maxTopScore,lastSeenAt}]`：近 N 天（≤90）`no_hit=1` 且非 EVAL/TEST 的检索日志按问题聚合，按所属知识库过滤 |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}/sources/{id}` | ADMIN | 修改文档源 `{name?, config?, secrets?, syncIntervalMinutes?}`（校验连接器配置；周期 0=仅手动，按分钟设置下次同步时间）；审计 `knowledge.source.update` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/sources/{id}/runs` | ADMIN | 同步记录 `SourceRunView[{id,trigger(MANUAL/SCHEDULE),status,synced,skipped,archived,error,startedAt,finishedAt}]`（最近 20 条） |
| GET/POST/PUT/DELETE | `/api/v1/admin/knowledge-embedding/profiles[/{id}]` | ADMIN | 多 Embedding Profile 列表 / 新增 / 修改 / 删除（被知识库绑定时 400）；新增或修改审计 `knowledge.embedding.update` |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}` | ADMIN | 请求体增加 `embeddingProfileId`：不传不变、`0` 清除绑定、`>0` 绑定指定 Profile；`POST /admin/knowledge-bases` 同样接受 `embeddingProfileId` |
| GET / POST / DELETE | `/api/v1/admin/knowledge-api-tokens[/{id}]` | ADMIN | 知识库访问令牌列表（含 `tools`、`rateLimitPerMinute`）/ 签发 `{name, kbKeys?(null=全部), expiresInDays?, tools?(null/空=全部 MCP 工具), rateLimitPerMinute?(0=不限，上限 600)}` → `{id,name,tokenPrefix,token(仅一次, pkb_ 前缀),kbKeys,createdAt,expiresAt}` / 吊销；审计 `knowledge.token.create` / `knowledge.token.delete` |
| POST | `/api/v1/mcp` | 公开（Bearer `pkb_` 访问令牌，AuthFilter 放行） | 无状态 MCP（JSON-RPC 2.0，Streamable HTTP）：`initialize`、`ping`、`tools/list`、`tools/call`（`list_knowledge_bases{}`、`knowledge_search{query,topK?,tags?}`、`knowledge_fetch{chunkId}`、`read_document{documentId,section?}`），令牌无效/过期 401；`tools/list` 只返回令牌 `tools` 允许的工具（未配置=全部），越权调用返回 `isError:true`；`tools/call` 超过令牌 `rateLimitPerMinute` 返回 429 `{"error":"请求过于频繁，请稍后再试"}`；知识库检索按令牌 `kbKeys` 范围限定并记检索日志 `source=API` |
| GET | `/api/v1/knowledge/bases` | 登录成员 | 成员可见的启用知识库 `[{key,name,description}]`（按 KB 级 ACL 过滤） |
| POST | `/api/v1/knowledge/ask` | 登录成员 | 知识库问答 SSE（无内置工作台页面入口，ADR-0062；供集成/API 调用）：`{question, kbKeys?, history?[{role,content}], tags?}`（历史最多取最近 8 条；`tags` 按文档标签 AND 过滤）；事件 `delta` → `{text}`、`citations` → `{citations:[{rank,kbId,kbName,documentName,anchor,snippet,sourceUrl,score}]}`、`done` → `{}`、`error` → `{error}`；不建会话不建 Run，检索记 `source=ASK`，按 KB 级 ACL 过滤 |

**知识库 v2 检索与注入**：`RetrievalPipeline` 顺序为 QueryPlan（原问题 1.0、改写变体 0.5、最近上下文变体 0.6）→ Recall（关键词 FTS 走 `knowledge_chunks.index_text`（文档名 > 章节路径 + 正文）+ 按 Embedding Profile 过滤的向量分页扫描，候选池 40；`tags` 在召回阶段按文档标签 AND 过滤；`req.userId()` 非空时按 `knowledge_document` ACL 过滤候选文档）→ `EvidenceJudge`（均衡/深度：大模型判断或外部 Rerank，失败回退 RRF）→ 深度模式扩展词多跳（≤`maxHops` 轮、仅召回未见块）→ 选定 topK（每文档 ≤`maxPerDocument`，父段注入或邻块 ±1）。`ContextAugmenter` 与 `knowledge_search` 均传 `userId` 做 `knowledge_base` 资源 ACL（`USE`）过滤；非 NATIVE 运行底座同样注入（追加到 fallbackPrompt）。新环境变量：`PLUGENTO_KNOWLEDGE_RERANK_URL` / `_API_KEY`、`PLUGENTO_KNOWLEDGE_ASR_URL` / `_API_KEY`。

### 4.3 运行治理与日志

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/runs?page=&size=&status=&sessionId=` | 运行记录分页；`RunAdminView` 含 `feedback`（该 Run 的用户反馈 UP/DOWN，未反馈为 null） |
| GET | `/api/v1/admin/runs/feedback-summary` | 管理端反馈统计 `{up, down, total, upRate}`：当前工作区 `run_feedback` 按 rating 计数（join runs/sessions 限定工作区），`upRate` 为好评率百分比（0–100 四舍五入，无反馈为 0） |
| GET | `/api/v1/admin/runs/{runId}/steps` | 步骤时间线（优先 Trace spans，兼容旧 `run_steps`；由可观测模块提供，`features.observability` 关闭时 404） |
| GET | `/api/v1/admin/runs/{runId}/trace` | `RunTraceView{traceId,run,steps,events,auditLogs,anomalies}`（同上，可观测模块提供；`anomalies` 为 ADR-0089 异常列表，无异常为空数组） |
| GET | `/api/v1/admin/observability/overview?window=5\|15\|60` | 实时监控大盘窗口聚合 `OverviewView{windowMinutes,generatedAt,summary,series,topTools,recentRuns,pipeline,byAgent}`（`byAgent` 为按 Agent 分组统计：单次 Prompt Token 均值、平均耗时、异常数与占比，ADR-0089）；默认 15 分钟，范围 1~60；`features.observability` 关闭时 404 |
| GET | `/api/v1/admin/observability/anomalies?windowHours=&rule=&severity=&runIds=&page=&size=` | 异常分页列表 `PageResult<RunAnomalyView{id,runId,sessionId,agentProfileId,rule,severity,summary,evidenceJson,detectedAt,runStatus,promptTokens,completionTokens,startedAt,finishedAt}>`；`windowHours` 默认 24、范围 1~720；`rule` ∈ FALSE_SUCCESS/MISSING_ENTITY_ARG/COST_DRIFT；`severity` ∈ HIGH/WARN/INFO；`runIds` 最多 100 个供运行列表当页批量取徽标；`features.observability` 关闭时 404（ADR-0089） |
| GET | `/api/v1/admin/capacity/status` | 工作区容量与背压状态（ADR-0098，ADMIN）：`{backpressureEnabled,maxActiveRunsPerWorkspace,maxQueuedRunsPerWorkspace,activeRuns,pendingRuns,runningRuns,waitingConfirmationRuns,queuedRuns,saturated,queueSaturated,clusterLockEnabled,rejectedActive,rejectedQueued,generatedAt}`；开启背压后新 Run 超活跃上限或同会话入队超排队上限返回 429（`{"error":"工作区并发运行数已达上限（N）…"}` / `{"error":"工作区排队任务已达上限（N）…"}`） |
| GET | `/api/v1/admin/observability/performance?window=60` | 性能可观测（ADR-0094，`features.observability` 关闭时 404）：`PerformanceOverviewView{windowMinutes,generatedAt,runs,models,agents,breakdown,slos,sloBreached}`；`window` 1~1440 分钟；`runs` 含 samples/successRate/failureRatePercent/durationMs/ttftMs 分位数与平均 tokens 与 `cacheHitRatePercent`（cached/prompt 百分比，ADR-0097），`models` 含 `cacheHitRatePercent`，`models`/`agents` 按模型/Agent 分位数与平均 TTFT/Cached，`breakdown` 含 avgLlmMs/avgToolMs/份额/traceAvailable，`slos` 为 4 项 SLO 阈值判定 |
| POST | `/api/v1/admin/observability/anomalies/scan?sinceMinutes=60` | 手动回填扫描 `COMPLETED` Run（`sinceMinutes` 1~10080，默认 60），返回 `{scanned,flagged}`；ADMIN；审计 `observability.anomaly.scan`；`features.observability` 关闭时 404（ADR-0089） |
| GET | `/api/v1/admin/jobs?source=&status=&page=&size=` | 统一后台任务列表 `PageResult<JobView{key,source,sourceId,jobType,name,status,attempts,maxAttempts,idempotencyKey,lastError,nextRetryAt,startedAt,finishedAt,createdAt,updatedAt,retryable}>`；`source` ∈ job/scheduled/outbound/push/eval/workflow（空=全部）；`status` 支持 PENDING/RUNNING/SUCCEEDED/FAILED/DEAD/CANCELLED/WAITING/SCHEDULED/DISABLED；各来源最近 200 条合并排序分页（ADR-0091） |
| GET | `/api/v1/admin/jobs/summary` | 任务汇总 `{total,pending,running,failed,dead,succeeded,scheduled}`（ADR-0091） |
| GET | `/api/v1/admin/jobs/{source}/{sourceId}` | 单个任务详情（key = `source:sourceId`；不存在 404） |
| POST | `/api/v1/admin/jobs/{source}/{sourceId}/retry` | 手动重试/重跑：job/outbound 重置为 PENDING 重新执行/投递，scheduled 立即触发一次，push/eval/workflow 新建执行并返回新 `JobView`；ADMIN；审计 `job.retry`（targetId=`source:id`）；处理中/已成功等不可重试状态返回 400（ADR-0091） |
| GET | `/api/v1/admin/guardrails/policies?page=&size=` | 安全护栏策略分页 `PageResult<PolicyView{id,name,kind,pattern,action,scope,enabled,createdBy,createdAt,updatedAt}>`（ADR-0092） |
| POST | `/api/v1/admin/guardrails/policies` | 新建策略 `{name,kind,pattern,action,scope,enabled?}`；`kind ∈ KEYWORD/REGEX`、`action ∈ BLOCK/REDACT`、`scope ∈ INPUT/OUTPUT/TOOL/ALL`；非法正则/取值返回 400；审计 `guardrail.policy.create`（targetType=`guardrail-policy`） |
| PUT | `/api/v1/admin/guardrails/policies/{id}` | 修改策略（字段可空=保持原值），返回更新后的 `PolicyView`；审计 `guardrail.policy.update` |
| DELETE | `/api/v1/admin/guardrails/policies/{id}` | 删除策略；审计 `guardrail.policy.delete` |
| GET | `/api/v1/admin/security/overview` | 安全事件中心概览 `OverviewView{categories[ASI01–ASI10{asi,name,description,total,open}],totalEvents,openEvents}`（ADR-0103） |
| GET | `/api/v1/admin/security/events?asi=&eventType=&severity=&status=&page=&size=` | 安全事件分页 `PageResult<EventView{id,eventType,asi,severity,title,detailJson,runId,sessionId,agentProfileId,status,ackedBy,ackedAt,createdAt}>`；`asi ∈ ASI01~ASI10`、`severity ∈ LOW/MEDIUM/HIGH/CRITICAL`、`status ∈ OPEN/ACKED/RESOLVED`，非法 400 |
| POST | `/api/v1/admin/security/events/{id}/ack` | 处理安全事件 `{status:ACKED|RESOLVED}`（默认 ACKED）；审计 `security.event.ack`（targetType=`security-event`） |
| GET | `/api/v1/admin/security/tools?status=&page=&size=` | 工具指纹分页 `PageResult<ToolFingerprintView{id,toolName,extensionId,status,trustedFingerprint,observedFingerprint,trustedDescription,observedDescription,trustedSchema,observedSchema,detectedAt,reviewedBy,reviewedAt,createdAt,updatedAt}>`；`status ∈ TRUSTED/CHANGED/REJECTED` |
| POST | `/api/v1/admin/security/tools/refresh` | 刷新当前工作区全部插件/MCP 工具指纹（登记新工具、检测变更）→ `{refreshed}`；开关关闭时 400；审计 `security.tool.refresh` |
| POST | `/api/v1/admin/security/tools/{id}/approve` | 复核通过：当前观测指纹成为可信基线并恢复调用；审计 `security.tool.approve`（targetType=`tool-fingerprint`） |
| POST | `/api/v1/admin/security/tools/{id}/reject` | 复核拒绝：工具保持冻结（REJECTED）；审计 `security.tool.reject` |
| GET | `/api/v1/admin/security/memory-reviews?state=&page=&size=` | 共享记忆复核分页 `PageResult<ReviewView{id,memoryId,changeType,title,content,shared,agentProfileId,sourceSessionId,source,requestedBy,state,reviewedBy,reviewedAt,createdAt,updatedAt}>`（需 `features.knowledge`，否则 404） |
| POST | `/api/v1/admin/security/memory-reviews/{id}/approve` | 复核通过：共享记忆新增生效/更新写入；审计 `security.memory-review.approve` |
| POST | `/api/v1/admin/security/memory-reviews/{id}/reject` | 复核拒绝：CREATE 记忆置 REJECTED、UPDATE 保持原内容；审计 `security.memory-review.reject` |
| POST | `/api/v1/admin/security/redteam/import` | 导入（幂等）内置 OWASP Agentic 红队基线评测集 `{agentProfileId}` → `DatasetView`（7 条用例；需 `features.eval`，否则 404）；审计 `security.redteam.import`（targetType=`eval-dataset`） |
| GET | `/api/v1/admin/cost/report?days=30` | 成本归因报表 `CostReportView{days,from,to,totalCost,currency,requests,promptTokens,completionTokens,cachedTokens,byModel,byAgent,byUser}`；`days` 1~365，默认 30（ADR-0093） |
| GET | `/api/v1/admin/cost/budgets/status` | 预算状态列表 `BudgetStatusView{id,scope,targetId,targetName,period,limitAmount,usedAmount,usedPercent,exceeded,periodStart,periodEnd}`（按服务器默认时区自然日/自然月） |
| GET | `/api/v1/admin/cost/prices?page=&size=` | 模型单价分页 `ModelPriceView{id,modelPattern,inputPricePerM,outputPricePerM,cachedInputPricePerM,currency,enabled,createdAt,updatedAt}` |
| POST | `/api/v1/admin/cost/prices` | 新建单价 `{modelPattern,inputPricePerM,outputPricePerM,cachedInputPricePerM?,currency?,enabled?}`；模式支持精确或末尾单个 `*`；价格非负、币种 3~8 位大写；重复模式 400；审计 `model-price.create` |
| PUT | `/api/v1/admin/cost/prices/{id}` | 修改单价（字段可空=保持原值）；审计 `model-price.update` |
| DELETE | `/api/v1/admin/cost/prices/{id}` | 删除单价；审计 `model-price.delete` |
| GET | `/api/v1/admin/cost/budgets?page=&size=` | 成本预算分页 `BudgetView{id,scope,targetId,period,limitAmount,enabled,createdBy,createdAt,updatedAt}` |
| POST | `/api/v1/admin/cost/budgets` | 新建预算 `{scope: WORKSPACE\|AGENT\|USER, targetId?, period: DAILY\|MONTHLY, limitAmount, enabled?}`；AGENT/USER 需 targetId>0；重复范围/对象/周期 400；审计 `cost-budget.create` |
| PUT | `/api/v1/admin/cost/budgets/{id}` | 修改预算（字段可空=保持原值）；审计 `cost-budget.update` |
| DELETE | `/api/v1/admin/cost/budgets/{id}` | 删除预算；审计 `cost-budget.delete` |
| GET | `/api/v1/admin/usage?page=&size=` | 用量明细分页 |
| GET | `/api/v1/admin/usage/summary` | `{requests,promptTokens,completionTokens,avgLatencyMs}` |
| GET | `/api/v1/admin/audit-logs?page=&size=&keyword=&action=&success=` | 操作日志分页（含 `workspace_id=0` 全局认证事件），keyword 模糊匹配操作人/描述/动作/路径/targetId |
| GET | `/api/v1/admin/audit-logs/export?from=&to=&actor=&action=&targetType=&targetId=&success=&keyword=&format=csv|json&limit=` | ADMIN | 审计日志合规导出（ADR-0071）：`from`/`to` 为左闭右开 `[from, to)`，支持 ISO-8601 时刻或 `yyyy-MM-dd`（UTC 零点）；`actor` 模糊匹配用户名/显示名，`targetType`/`targetId`/`action` 精确，`success`/`keyword` 同列表；`format` 默认 `xlsx`（POI 生成，全部字符串单元格不成公式）或 `csv`（UTF-8 BOM、字段转义、防公式注入）、`json`（`AuditLogView[]`）；`limit` 默认 1000、最大 5000（超出夹取，≤0 400）；`id` 倒序；仅导出已脱敏记录；导出留痕审计 `audit.export` |
| GET | `/api/v1/admin/settings` | 平台运行设置 `SettingsView{groups:[{key,title,description,items:[{key,label,description,type(bool/int),value,defaultValue,overridden,min,max}]}]}`；当前值按「管理端覆盖 > 环境变量默认 > 代码默认」解析 |
| PUT | `/api/v1/admin/settings` | 修改平台设置 `{values:{key:value}}`：仅允许白名单 key，校验类型/范围/交叉字段（非法 400 且不部分写入）；值等于默认值时删除覆盖行；审计 `settings.update`（before/after 记入 `changes_json`） |
| POST | `/api/v1/admin/settings/reset` | 恢复默认 `{keys?:string[]}`（缺省或空数组=全部 key）；删除对应覆盖行并返回最新 `SettingsView`；审计 `settings.update` |
| GET | `/api/v1/admin/knowledge-bases?page=&size=` | 知识库分页 `KnowledgeBaseView{id,key,name,description,enabled,createdAt,updatedAt,embeddingProfileId}`（模块功能开关 `features.knowledge` 关闭时知识库/记忆/引用接口统一 404） |
| POST | `/api/v1/admin/knowledge-bases` | 新建知识库 `{key,name,description?,enabled?}`；审计 `knowledge.create` |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}` | 修改知识库 name/description/enabled；审计 `knowledge.update` |
| DELETE | `/api/v1/admin/knowledge-bases/{kbKey}` | 删除知识库（级联文档/分块/文件）；审计 `knowledge.delete` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/documents?page=&size=` | 文档分页（状态、错误、分块数、时间；`DocumentView` 含 `summary` 摘要与 `toc:[{anchor,headingPath}]` 章节目录） |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/documents` | multipart 上传文档（默认 ≤20MB，可由 `knowledge.maxDocMB` 调整，上限受 multipart 25MB 约束；支持 md/txt/csv/json/html/pdf/docx/xlsx/pptx/图片(png/jpg/jpeg/webp，走外部 OCR)/音频(mp3/m4a/wav/ogg/mp4/webm，走外部 ASR)；同 KB checksum 相同返回已有文档并标 `duplicated=true`，`?force=true` 强制新建），返回 `PENDING` 后台异步入索引（PARSING/EMBEDDING/READY_LEXICAL/READY/FAILED；分块大小/重叠取 `knowledge.chunkMaxChars`/`knowledge.chunkOverlap`）；有 Embedding 配置时向量化否则 READY_LEXICAL；服务重启恢复未完成状态文档；审计 `knowledge.document.upload`（记录上传时状态 PENDING） |
| DELETE | `/api/v1/admin/knowledge-bases/{kbKey}/documents/{id}` | 删除文档与分块/原文件（历史引用快照保留）；审计 `knowledge.document.delete` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/documents/{id}/reindex` | 置为 PENDING 由索引 worker 异步重建（先完整解析向量化再事务内替换分块，失败保留旧块）；审计 `knowledge.document.reindex` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/search` | 召回测试 `{query,topK}` → `[{chunkId,documentId,documentName,anchor,snippet,score}]`；Run 上下文检索取 `knowledge.topK` 并最多注入 `knowledge.maxContextHits` 条 |
| GET | `/api/v1/memory` | 当前用户可见的长期记忆（工作区共享 + 个人） |
| POST | `/api/v1/memory` | 新增长期记忆 `{title,content,shared?,agentProfileId?}`（`shared=true` 仅 ADMIN）；返回 `MemoryView` 含 `source/status`；开启记忆投毒防护时注入扫描命中 400，共享记忆进入复核队列（`status=PENDING`）；审计 `memory.create`（ADR-0103） |
| PUT | `/api/v1/memory/{id}` | 更新长期记忆 `{title,content}`（本人个人记忆或 ADMIN；共享仅 ADMIN）；返回含 `source=UPDATE/status`（共享且防护开启时 `status=PENDING_REVIEW` 并进入复核队列）；审计 `memory.update`（ADR-0103） |
| DELETE | `/api/v1/memory/{id}` | 软删除记忆（本人个人记忆或 ADMIN；共享仅 ADMIN）；审计 `memory.delete` |
| GET | `/api/v1/admin/knowledge-embedding` | Embedding 配置（只回显 hasApiKey） |
| PUT | `/api/v1/admin/knowledge-embedding` | 保存 Embedding 配置 `{name,baseUrl,model,dimensions?,apiKey?,enabled?}`；审计 `knowledge.embedding.update` |
| POST | `/api/v1/admin/knowledge-embedding/test` | 测试 Embedding 连接（可传 `{baseUrl,model,apiKey?}` 覆盖，缺省用已保存配置）→ `{ok,message,latencyMs}`；审计 `knowledge.embedding.test` |
| GET | `/api/v1/runs/{runId}/citations` | 会话成员（Viewer+）查看会话内任意 Run 的知识引用 `[{rankNo,documentName,anchor,snippet,score,kbName,sourceUrl,stale,...}]`（`stale=true` 表示当前块内容 hash 与引用快照不一致或块已删除）（经 `ChatApi.getRun` 按会话成员鉴权，非成员 404） |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/documents/{id}/chunks` | 文档分块预览：`[{id,ordinal,anchor,text,tokenCount,hasEmbedding,headingPath,parentText}]` |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}/chunks/{chunkId}` | 编辑分块正文 `{text}`（1~20000 字）：保存当前快照到修订、重建 `index_text`/`content_hash`、按当前 Embedding Profile 仅重嵌该块并同步向量索引 → `ChunkView`；审计 `knowledge.chunk.update` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/chunks/{chunkId}/revisions` | 分块修订列表（新→旧）`[{revisionNo,text,anchor,headingPath,parentText,contentHash,createdAt,createdBy}]` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/chunks/{chunkId}/revisions/{revisionNo}/rollback` | 回滚分块到指定修订（先快照当前内容再恢复并重建该块索引）→ `ChunkView`；审计 `knowledge.chunk.rollback` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/reindex` | 将该知识库全部非归档文档置为 PENDING 异步重建 → `{reindexed:n}`（排队数）；审计 `knowledge.document.reindex` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/compile` | 从 READY/READY_LEXICAL 文档确定性编译 Wiki 页面（`index` + `doc-{documentId}`，带来源锚点与互链；内容未变跳过，变化先快照旧版本）→ `{created,updated,skipped,total}`；审计 `knowledge.wiki.compile` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/pages` | Wiki 页面列表 `WikiPageView[{id,slug,title,contentMd,sourceRefs:[{documentId,documentName,anchor}],status,versionNo,updatedAt}]` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}` | Wiki 页面详情 `WikiPageView` |
| PATCH | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}` | 编辑 Wiki 页面 `{title(1~200), contentMd(1~100000)}`：先快照当前版本为修订再更新，`versionNo` 递增 → `WikiPageView`；审计 `knowledge.wiki.update` |
| GET | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}/revisions` | Wiki 修订列表（新→旧）`[{versionNo,title,contentMd,sourceRefs,createdAt,createdBy}]` |
| POST | `/api/v1/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}/revisions/{versionNo}/rollback` | 回滚 Wiki 页面到指定版本（先快照当前版本再恢复，`versionNo` 递增）→ `WikiPageView`；审计 `knowledge.wiki.rollback` |
| GET | `/api/v1/admin/wecom-channels` | 企业微信渠道列表（不返回回调 Token/EncodingAESKey，仅 has*；功能开关 `features.wecom-channel` 关闭时管理接口与回调统一 404） |
| POST | `/api/v1/admin/wecom-channels` | 新增渠道 `{channelKey,name,providerId,defaultAgentProfileId?,enabled?,callbackToken,encodingAesKey}`（复用 wecom 类型身份提供方凭据）；审计 `wecom-channel.create` |
| PATCH | `/api/v1/admin/wecom-channels/{id}` | 修改 name/providerId/defaultAgentProfileId/enabled，callbackToken/encodingAesKey 留空保持；审计 `wecom-channel.update` |
| DELETE | `/api/v1/admin/wecom-channels/{id}` | 删除渠道；审计 `wecom-channel.delete` |
| GET | `/api/v1/channels/wecom/{channelKey}/callback?msg_signature=&timestamp=&nonce=&echostr=` | 公开回调 URL 验证：校验签名并 AES 解密 echostr 返回明文；渠道不存在/停用 404 |
| POST | `/api/v1/channels/wecom/{channelKey}/callback?msg_signature=&timestamp=&nonce=` | 公开回调：验签+AES 解密→按 MsgId 去重→文本消息异步触发会话 Run（按 userid 映射/自动开通 MEMBER，复用会话，支持「新会话/取消/同意/拒绝」）；`template_card_event` 按 `TaskId` 与按钮 `EventKey` 回写确认（仅发起人可操作，幂等，超时自动拒绝）；返回 `success`；审计 `channel.wecom.inbound` / `channel.wecom.confirm` |
| GET | `/api/v1/admin/sso-providers` | 身份提供方列表（不返回 secret，仅 `hasSecret`） |
| POST | `/api/v1/admin/sso-providers` | 新增身份提供方 `{key,kind,name,enabled?,config,secret?}`（`kind=oidc/wecom`；secret 加密保存）；审计 `sso.create` |
| PATCH | `/api/v1/admin/sso-providers/{id}` | 修改 name/config/enabled，secret 留空保持；审计 `sso.update` |
| DELETE | `/api/v1/admin/sso-providers/{id}` | 删除身份提供方；审计 `sso.delete` |
| GET | `/api/v1/admin/scheduled-tasks?page=&size=` | 定时触发器分页：`ScheduledTaskView{id,sessionId,name,cronExpression,prompt,enabled,createdBy,lastRunAt,lastError,nextRunAt,createdAt,updatedAt,promptTemplateId,promptVersionNo,promptVariables,pushChannelType,pushChannelKey,pushTarget}` |
| POST | `/api/v1/admin/scheduled-tasks` | 新建定时触发器 `{name,sessionId,cronExpression,prompt,enabled?,promptTemplateId?,promptVersionNo?,promptVariables?,pushChannelType?,pushChannelKey?,pushTarget?}`（引用模板时 `prompt` 可空，触发时按模板线上/固定版本渲染）（cron 为 Spring 6 段表达式，UTC；相邻执行间隔须 ≥ 调度轮询间隔；到期以创建者身份对该会话 `startRun`；推送配置可选：三者需同时填写或全空，`pushChannelType`=wecom/dingtalk/feishu，Run 终态后把「任务名+状态+最终助手回复/错误」推送到该渠道目标，最多尝试 3 次，ADR-0081）；审计 `scheduled-task.create` |
| PATCH | `/api/v1/admin/scheduled-tasks/{id}` | 修改 name/sessionId/cronExpression/prompt/enabled/promptTemplateId/promptVersionNo/promptVariables（均可选；`promptTemplateId=0` 清除模板引用）；`pushChannelType/pushChannelKey/pushTarget` 同时提供则整体替换，全传空串清空推送配置；审计 `scheduled-task.update` |
| DELETE | `/api/v1/admin/scheduled-tasks/{id}` | 删除定时触发器；审计 `scheduled-task.delete` |
| GET | `/api/v1/admin/push-deliveries?status=&page=&size=` | ADMIN | 主动推送投递记录分页（`id` 倒序，可按 `PENDING/SUCCESS/FAILED` 过滤，非法状态 400）：`PushDeliveryView{id,workspaceId,sourceType,sourceId,channelType,channelKey,target,content,status,attempts,lastError,createdAt,updatedAt}`（ADR-0081） |
| POST | `/api/v1/admin/push-deliveries/{id}/retry` | ADMIN | 手动重投：按原投递记录内容新建一条投递（沿用来源/渠道/目标，仍按配置重试）并同步返回新 `PushDeliveryView`；记录不存在 404；审计 `push-delivery.retry` |
| GET | `/api/v1/admin/workflows?page=&size=` | 工作流定义分页：`WorkflowView{id,name,description,steps:[{index,name,type,agentProfileId,prompt,condition,trueStep,falseStep,approvalMode,approverUserIds,timeoutMinutes,timeoutSeconds,maxRetries,subSteps,onError,subWorkflowId,inputTemplate,remoteAgentId}]（`type=a2a` 时带 `remoteAgentId`，ADR-0099）,enabled,createdBy,createdAt,updatedAt}`（能力 `workflow` 未启用时 404；`parallel` 步骤带 `subSteps:[{name,agentProfileId,prompt}]` 与 `onError`，`subflow` 步骤带 `subWorkflowId`/`inputTemplate`，ADR-0084） |
| GET | `/api/v1/admin/workflows/{id}` | 工作流定义详情 |
| GET | `/api/v1/workflow-templates` | 登录成员可用（工作流模块未启用 404）：内置工作流模板列表 `WorkflowTemplateView{key,name,description,steps:[{name,type,agentProfileId,prompt,...}]}`；内置 `parallel-research`（并行调研）/`approval-publish`（审批后发布）/`subflow-example`（子流程示例），Agent 与子流程目标置空待用户选择；无需数据库表，ADR-0084 |
| GET | `/api/v1/admin/workflows/{id}/versions?page=&size=` | 工作流定义版本历史（按 versionNo 倒序分页）：`WorkflowVersionView{versionNo,name,description,steps,enabled,createdBy,createdAt}`（创建=版本 1，更新/回滚各追加一个版本，ADR-0077） |
| POST | `/api/v1/admin/workflows/{id}/versions/{versionNo}/rollback` | 回滚到指定历史版本：恢复该版本 name/description/steps/enabled 为当前定义并追加新版本快照；版本不存在 404；审计 `workflow.rollback` |
| POST | `/api/v1/admin/workflows/{id}/dry-run` | 试运行 `{input}`（非空且 ≤8000 字符，否则 400）：返回 `DryRunView{workflowId,workflowName,input,steps:[{index,name,type,renderedPrompt,condition,note}]}`，Agent 步骤渲染提示词（<code v-pre>{{input}}</code>/<code v-pre>{{agent_name}}</code>/<code v-pre>{{> key}}</code>，<code v-pre>{{previous}}</code> 为空），并行步骤渲染各子步骤提示词（`[子步骤名] 提示词`）、子流程步骤渲染输入模板，审批/条件步骤给出配置说明；不创建会话/运行、不调用模型、不落库；审计 `workflow.dry-run` |
| POST | `/api/v1/admin/workflows` | 新建工作流 `{name,description?,steps:[{name,type(agent/a2a/approval/condition/parallel/subflow),agentProfileId?,remoteAgentId?,prompt?,condition?,trueStep?,falseStep?,approvalMode?,approverUserIds?,timeoutMinutes?,timeoutSeconds?,maxRetries?,subSteps?,onError?,subWorkflowId?,inputTemplate?}],enabled?}（`a2a` 步骤需选择已启用远程 A2A Agent，要求 `features.a2a` 开启，提示词 ≤4000、`timeoutSeconds`/`maxRetries` 同 Agent 步骤，ADR-0099）`（1–10 步；agent 步骤需选择可用 Agent、提示词 ≤4000 字符；condition 步骤需 `condition` ≤500 字符且符合 <code v-pre>{{input}}\|{{previous}} contains\|notContains\|equals\|startsWith\|endsWith 文本</code>，`trueStep/falseStep` 为 0-based 步骤索引且必须大于当前索引、≤ 步骤数；approval 步骤可选 `approvalMode`=`ANY`（默认，或签）/`ALL`（会签，需至少 1 名审批人）、`approverUserIds`（≤20 个去重的工作区成员 ID，空=仅 ADMIN 可审批）、`timeoutMinutes`（1~1440，超时自动拒绝），审批人不存在/非法模式/超时越界 400，ADR-0074）；agent 步骤可选 `timeoutSeconds`（1~7200，默认 1800，单次子运行超时）与 `maxRetries`（0~5，默认 0，子运行 `FAILED` 或超时后按次重试，全部失败时 errorMessage 以 `重试 N 次后仍失败：` 开头，ADR-0075）；parallel 步骤需 `subSteps` 1~8 个 `{name,agentProfileId,prompt}`（均为可用 Agent、名称 ≤120、提示词 ≤4000）、`onError`=`fail`（默认，任一失败则步骤/运行失败）/`continue`（继续并标注失败项、步骤仍 COMPLETED）、`timeoutSeconds`（1~7200，子步骤独立超时默认 1800）；subflow 步骤需 `subWorkflowId`（同工作区已存在的工作流，不能引用自身/成环，保存时校验子流程链最大嵌套深度 3）、`inputTemplate`（≤4000，支持 <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code>）、`timeoutSeconds`（1~7200，等待子运行超时默认 1800），目标不存在/自引用/成环/超深 400，ADR-0084；审计 `workflow.create` |
| PUT | `/api/v1/admin/workflows/{id}` | 修改工作流（整体替换 name/description/steps/enabled）；审计 `workflow.update` |
| DELETE | `/api/v1/admin/workflows/{id}` | 删除工作流（已有运行记录保留）；审计 `workflow.delete` |
| POST | `/api/v1/admin/workflows/{id}/run` | 触发工作流运行 `{input, sourceSessionId?}`（input 非空且 ≤8000 字符；工作流需启用；`sourceSessionId` 非空时要求触发者对来源会话 `Editor+`，每个 Agent/并行子步骤自动从来源主线创建分支并在分支内执行，分支保持 ACTIVE 待人工采纳）；返回 `WorkflowRunView`（含 `sourceSessionId`）；异步入队执行：步骤顺序推进，parallel 步骤用虚拟线程并发子步骤并屏障聚合输出（`[子步骤名] 输出`）、subflow 步骤以触发者身份创建子运行（`parent_run_id`）等待终态（超时/取消同步取消子运行，嵌套深度 ≤3）；审计 `workflow.run` |
| GET | `/api/v1/admin/workflow-runs?workflowId=&page=&size=` | 工作流运行分页：`WorkflowRunView{id,workflowId,workflowName,triggeredBy,input,status,currentStepIndex,errorMessage,createdAt,updatedAt,finishedAt,steps:[RunStepView{index,name,type,agentProfileId,remoteAgentId,prompt,condition,trueStep,falseStep,status,sessionId,childRunId,output,errorMessage,startedAt,finishedAt,timeoutSeconds,maxRetries,subSteps,subWorkflowId,inputTemplate}],sourceSessionId,parentRunId}`；子流程子运行 `parentRunId` 指向父运行 |
| GET | `/api/v1/admin/workflow-runs/{id}` | 工作流运行详情（含各步骤状态、输出与子会话/子运行 id；approval 步骤带 `approval{mode,approverUserIds,timeoutMinutes,pendingApproverUserIds,approvedUserIds,records:[{userId,action(APPROVE/REJECT/TRANSFER/TIMEOUT_REJECT),toUserId,comment,at}]}`，ADR-0074；agent 步骤带 `timeoutSeconds`/`maxRetries`，ADR-0075；parallel 步骤带 `subSteps:[RunSubStepView{name,agentProfileId,prompt,status,sessionId,childRunId,output,errorMessage,startedAt,finishedAt}]`，subflow 步骤带 `subWorkflowId`/`inputTemplate` 且 `childRunId` 为子工作流运行 ID，ADR-0084） |
| POST | `/api/v1/admin/workflow-runs/{id}/steps/{stepIndex}/decision` | 审批等待中的 approval 步骤 `{approve:boolean, comment?}`（comment ≤500 字符，记入 records 与审计）：`ANY` 任一审批人通过即通过、`ALL` 需全部指定审批人通过（部分通过保持 `WAITING_APPROVAL`），通过则步骤 `COMPLETED` 并继续后续步骤，拒绝则步骤 `REJECTED`、运行 `FAILED`（errorMessage `审批被拒绝：<步骤>：<意见>`）；指定审批人时仅列表内成员可审批，未指定时仅 ADMIN；非审批人 403、重复审批或并发冲突 400；审计 `workflow.run.decide` |
| POST | `/api/v1/admin/workflow-runs/{id}/steps/{stepIndex}/transfer` | 转交审批 `{toUserId, comment?}`：当前审批人（或未指定审批人时的 ADMIN）把待审批步骤转交给同工作区 ACTIVE 成员（不能本人/已在审批人列表/不存在/停用/会签已通过者 → 400；非审批人 403），`pendingApproverUserIds` 替换为转交人，记录 `TRANSFER`；审计 `workflow.run.transfer` |
| POST | `/api/v1/admin/workflow-runs/{id}/cancel` | 取消未终态工作流运行（同步取消进行中的子运行）；审计 `workflow.run.cancel` |
| GET | `/api/v1/workflow-approvals/pending?page=&size=` | 登录成员可用（工作流模块未启用 404）：我的待审批分页 `PageResult<WorkflowRunView>`（`WAITING_APPROVAL` 且当前审批步骤 `pending` 含自己且未通过；或未指定审批人且为 ADMIN；按运行 id 倒序） |
| POST | `/api/v1/workflow-approvals/{runId}/steps/{stepIndex}/decision` | 登录成员审批 `{approve:boolean, comment?}`：授权与语义同上（仅审批人列表内成员或未指定审批人时的 ADMIN，否则 403）；审计 `workflow.run.decide` |
| POST | `/api/v1/workflow-approvals/{runId}/steps/{stepIndex}/transfer` | 登录成员转交审批 `{toUserId, comment?}`：语义同上；审计 `workflow.run.transfer` |
| GET | `/api/v1/admin/webhook-triggers?page=&size=` | Webhook 事件触发器分页：`WebhookTriggerView{id,name,tokenPrefix,sessionId,prompt,rateLimitPerMinute,enabled,createdBy,lastTriggeredAt,lastError,createdAt,updatedAt,promptTemplateId,promptVersionNo,promptVariables}` |
| POST | `/api/v1/admin/webhook-triggers` | 新建 Webhook 触发器 `{name,sessionId,prompt,rateLimitPerMinute?,usePlatformRateLimit?,enabled?,promptTemplateId?,promptVersionNo?,promptVariables?}`（引用模板时 `prompt` 可空，触发时渲染模板并额外提供 `payload` 上下文）（`rateLimitPerMinute` 0~600，null/`usePlatformRateLimit=true`=跟随平台设置）；响应 `WebhookTriggerCreateResult{trigger, token}`，token 仅此一次返回（库内只存 SHA-256 哈希与 tokenPrefix）；审计 `webhook-trigger.create` |
| PATCH | `/api/v1/admin/webhook-triggers/{id}` | 修改 name/sessionId/prompt/rateLimitPerMinute/enabled/promptTemplateId/promptVersionNo/promptVariables（均可选；`promptTemplateId=0` 清除模板引用；`rateLimitPerMinute` 传 0~600 覆盖，传 `usePlatformRateLimit=true` 清空覆盖重新跟随平台设置，不传保持原值）；审计 `webhook-trigger.update` |
| DELETE | `/api/v1/admin/webhook-triggers/{id}` | 删除 Webhook 触发器；审计 `webhook-trigger.delete` |
| POST | `/api/v1/triggers/webhook/{token}` | 公开入口（无需登录）；原始请求体上限 1MB（超限/非 JSON 对象 400，在解析前按字节截断读取）；token 校验通过且 enabled 则经 `TriggerDispatchApi` 对绑定会话 `startRun`（body 作为 `[Webhook 事件]` JSON 附加到 prompt）；返回 `{runId,status}`；无效/停用 404；超限 429（每分钟上限优先取触发器 `rate_limit_per_minute` 覆盖，否则取平台设置 `webhook.rateLimitPerMin`，0 关闭）；成功/失败均尽力写 `webhook-trigger.fire` 审计（失败状态码按真实异常映射，审计写入失败不影响 Run） |
| GET | `/api/v1/admin/outbound-webhooks?page=&size=` | ADMIN | 出站 Webhook 分页：`OutboundWebhookView{id,name,url,events,enabled,secretPrefix,createdAt,updatedAt}`（不含密钥明文） |
| POST | `/api/v1/admin/outbound-webhooks` | ADMIN | 新建 `{name(1~100), url, events:[run.completed|run.failed|run.cancelled], enabled?}`；url 仅 http/https、≤1000 字符、不允许内嵌用户名口令且通过 SSRF 校验（默认拒绝回环/私网/链路本地等，`PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE=true` 可放行）；事件非空且在白名单内；响应 `OutboundWebhookCreated{webhook, secret}`，`whsec_` 签名密钥仅此一次返回（库内只存 SecretBox 密文与前缀）；审计 `outbound-webhook.create` |
| PATCH | `/api/v1/admin/outbound-webhooks/{id}` | ADMIN | 修改 name/url/events/enabled（均可选，null 保持原值）；审计 `outbound-webhook.update` |
| DELETE | `/api/v1/admin/outbound-webhooks/{id}` | ADMIN | 删除出站 Webhook 及其投递记录；204；审计 `outbound-webhook.delete` |
| POST | `/api/v1/admin/outbound-webhooks/{id}/test` | ADMIN | 入队一条测试事件（event=`ping`）并返回待投递记录 `DeliveryView`；Webhook 停用 400；审计 `outbound-webhook.test` |
| GET | `/api/v1/admin/outbound-webhooks/{id}/deliveries?page=&size=` | ADMIN | 投递记录分页：`DeliveryView{id,webhookId,eventType,eventId,status(PENDING/SUCCESS/FAILED),attempts,responseStatus,lastError,nextAttemptAt,deliveredAt,createdAt}` |

**出站 Webhook（ADR-0070）**：订阅 `run.completed` / `run.failed` / `run.cancelled`（Run 终态经 `RunTerminalEvent` 入队，每条订阅一次事件一条 `outbound_webhook_deliveries`；`run.failed` 的 `data` 带 `errorCode`，不含回答正文与错误文本）。投递为 JSON POST：body `{eventId, event, occurredAt, workspaceId, data:{runId, sessionId, status, errorCode?}}`；请求头 `X-Plugento-Event`、`X-Plugento-Delivery`（=eventId）、`X-Plugento-Timestamp`（Unix 秒）、`X-Plugento-Signature: sha256=<hex(HMAC-SHA256(secret, timestamp + "." + body))>`（接收方应校验时间戳窗口并用常量时间比较签名）。2xx 记 SUCCESS；非 2xx/超时/网络错误按 30s、60s、120s、240s 退避重试，最多 5 次后 FAILED；不跟随重定向、不保存响应体；测试事件 `ping` 不受订阅列表限制。

**平台运行设置**持久化在 `workspace_settings`，管理端「系统设置」修改后即时生效（读取不做进程内缓存；多实例共享同一份值）。当前白名单：`features.knowledge`（知识库与记忆模块运行时开关）、`features.wecom-channel`（企业微信渠道运行时开关）、`features.code-sandbox`（代码执行模块运行时开关，bool，默认 `false`）、`features.workflow`（工作流编排模块运行时开关，bool，默认 `false`，rc.4/ADR-0045）、`features.im-channel`（钉钉/飞书渠道，默认 `false`，ADR-0046）、`features.org`（组织治理与 SCIM，默认 `false`，ADR-0047）、`features.eval`（Agent 评测中心，默认 `false`，ADR-0049）、`tools.progressive`（rc.3 工具渐进披露开关，bool，默认 `false`，仅影响 NATIVE Run）、`skills.progressive`（rc.3 技能大纲/按需读取开关，bool，默认 `false`，仅影响 NATIVE Run）、`tools.catalogMaxTokens`（rc.3 `【可用工具目录】`段 token 上限，int，200~8000，默认 1500，ADR-0035）、`knowledge.topK`（1~20 默认 5）、`knowledge.maxContextHits`（1~10 默认 5）、`knowledge.chunkMaxChars`（200~2000 默认 600）、`knowledge.chunkOverlap`（0~400 默认 80，须小于分块最大字符数）、`knowledge.maxDocMB`（1~25 默认 20）、`memory.summaryThreshold`（6~50 默认 10）、`memory.keepRecent`（2~10 默认 4，须小于摘要阈值）、`memory.maxInjected`（1~20 默认 10）、`memory.autoSummarize`（默认 true）、`webhook.rateLimitPerMin`（0~600 默认 60）、`wecom.confirmTimeoutSeconds`（60~540 默认 540）、`channels.confirmTimeoutSeconds`（钉钉/飞书文本确认超时，60~540 默认 540）；意图与澄清（v2-A 已落地，默认关闭，ADR-0044）`features.intent`（意图与澄清模块运行时开关，bool，默认 `false`）、`intent.clarify`（是否向 NATIVE Run 提供内置只读工具 `ask_user_question` 与澄清指引，bool，默认 `false`）、`intent.maxClarifyQuestions`（1~3 默认 1）、`intent.shadow`（LLM 影子信号，bool，默认 `false`，仅写 Trace 不注入）、`intent.fastPath`（规则快路提示，bool，默认 `false`，需同时开启内联澄清）、`intent.embeddingRoute`（Embedding 路由提示，bool，默认 `false`，需同时开启内联澄清，复用工作区默认 Embedding，未配置/失败静默跳过）；`intent.minConfidence` 已废弃并移出白名单；A2A 互操作（ADR-0099，默认关闭）`features.a2a`（A2A 模块运行时开关，bool，默认 `false`，`PLUGENTO_A2A_ENABLED`）、`a2a.defaultAgentProfileId`（默认暴露的 AgentProfile ID，0~999999，0=工作区默认 Agent）、`a2a.requestTimeoutSeconds`（非流式 `SendMessage` 阻塞等待上限，5~600 默认 60）。环境变量仅作为未覆盖时的默认值；机密密钥仍在各模块配置中加密保存，不进入通用设置。

**知识库模块内置工具**：`features.knowledge` 打开时 `knowledge` 模块向 `ToolRegistry` 注册两个内置工具（无需 Agent pluginKeys 授权，按模块开关与 Agent 知识库绑定生效）：`knowledge_search{query,topK?}`（只读，走与 Run 注入相同的检索管线、按当前 Agent 绑定的知识库检索，`userId` 参与知识库级 ACL 过滤，引用写入 `run_knowledge_citations`，检索日志 `source=TOOL`）与 `memory_save{content,title?}`（写操作，走工具确认卡，保存为**当前 Run 发起人**的个人长期记忆并写 `memory.create` 审计）。外部底座与知识库功能关闭时两个工具对模型不可见。

**代码执行模块内置工具**：`features.code-sandbox` 打开时 `code-sandbox` 模块向 `ToolRegistry` 注册 `python_run{code,timeoutSeconds?}`（无需 Agent pluginKeys 授权；`BUILTIN`、非只读，默认策略下每次调用需人工确认；经 `ToolGateway` 写 Trace 与事件；单次超时默认 10s、最大 60s，输出默认截断 20000 字符）；执行环境按 `(workspaceId, runId)` 隔离复用，Run 结束/超时销毁；关闭开关或外部底座运行时不向模型暴露，无新增 REST 接口（ADR-0036）。

**意图与澄清 v2（v2-A/B/C 已落地，默认关闭，ADR-0044）**：可选模块 `plugento-intent` 不新增 REST/SSE 接口与数据表。`features.intent=true` 且 `intent.clarify=true` 时，NATIVE Run 的工具目录增加内置只读工具 `ask_user_question{questions:[{header?,question,options?[{label,description?}],multiSelect?}]}`（`questions` 1..`intent.maxClarifyQuestions` 条，免确认，不参与 `PolicyProvider`/`ConfirmationGate`），并在 system prompt 追加 ≤100 tokens 澄清指引；工具调用走现有工具事件/Trace，Run 正常结束，用户回答作为下一条消息复用现有 `POST /api/v1/sessions/{id}/messages` 等既有发消息接口（不新增澄清接口、不改变 Run 状态）；同一 Run 第二次调用被拒绝。Web 工作台把该工具调用渲染为澄清问题卡片（选项按钮/多选/自由文本，回答调现有发消息接口）；企业微信渠道把问题渲染为文本 + 编号并支持编号回复映射。`intent.fastPath=true` 时按规则快路（`intent.embeddingRoute=true` 规则未命中再用工作区默认 Embedding 比对原型语句）在指引后追加提示并写 Trace `context.augmented`（fastPath 属性）；仅 `intent.shadow=true` 时同增强器写影子信号 Trace（属性见 [operations/audit-and-tracing.md](../operations/audit-and-tracing.md)），不注入 prompt。`features.intent` 关闭时能力清单不含 `intent`，无行为变化。

**渐进披露内置工具（rc.3，ADR-0035，内核注册 `ModuleToolProvider`，`requiresPluginGrant=false`，对模型工具名不加 `__` 前缀）**：`tool_search{query,namespace?,limit?}`（只读，`tools.progressive=true` 时可用，按当前 Agent `pluginKeys` 与工作区启停过滤检索，返回完整 `ToolDescriptor` 并登记进本 Run 已披露集）、`tool_describe{names[]}`（只读，`tools.progressive=true` 时可用，单次 ≤10 个，未授权/不存在统一提示不可见，登记进已披露集）由 `ToolDiscoveryToolProvider` 提供；`skill_read{skillKey,section?}`（只读，`skills.progressive=true` 时可用，只能读取当前 Agent `skillKeys` ∪ 本 Run `skill_key` 内的插件/自定义技能，返回大纲或指定二级标题章节，单次 ≤12000 字符）由内置技能读取提供者提供。三者 `trustLevel=builtin` 且 `readOnly=true`，默认策略下免确认；关闭对应开关或在外部底座运行时不对模型可见/调用返回工具不可用。普通插件工具调用链（`resolve` 启停 → `pluginKeys` `TOOL_NOT_ALLOWED` → `PolicyProvider` 确认 → `ConfirmationGate`）完全不变。

### 4.3.1 rc.4 扩展模块接口（渠道、组织/SCIM、评测、插件草稿、知识连接器）

**钉钉 / 飞书渠道（`features.im-channel` 未启用时 404）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/channels/dingtalk/{channelKey}/callback` | 公开回调（header `timestamp`/`sign`）：按 `HmacSHA256(timestamp+"\n"+signingSecret)` 校验；`msgId` 去重；文本消息异步触发 Run，返回 `{}` |
| POST | `/api/v1/channels/feishu/{channelKey}/callback` | 公开回调：支持 `challenge`、`verificationToken` 校验、`encryptKey` AES-256-CBC 解密与 `X-Lark-Signature` 验签；`im.message.receive_v1` 文本事件异步触发 Run，返回 challenge 或 `{}` |
| GET/POST/PATCH/DELETE | `/api/v1/admin/im-channels[/{id}]` | 渠道 CRUD：`ChannelInput{channelType(dingtalk/feishu),channelKey,name,defaultAgentProfileId?,enabled?,appId?,apiBaseUrl?,appSecret?,verificationToken?,encryptKey?,signingSecret?}`；返回 `ChannelView` 只含 `hasSecret` 不含密钥；写接口审计 `im-channel.create/update/delete` |

**组织治理与 SCIM（`features.org` 未启用时管理接口 404）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET/POST/PUT/DELETE | `/api/v1/admin/org/units[/{id}]` | 组织单元树 CRUD（`OrgUnitInput{externalId?,name,parentId?}`）；审计 `org.unit.create/update/delete` |
| GET/POST/DELETE | `/api/v1/admin/org/units/{id}/members[/{userId}]` | 查看/添加/移除组织单元成员；审计 `org.unit.member.add/remove` |
| GET/POST/DELETE | `/api/v1/admin/org/scim-tokens[/{id}]` | SCIM 令牌列表/创建（创建响应含一次性 `rawToken`，列表只含 `tokenPrefix`）/删除；审计 `org.scim-token.create/delete` |
| GET/POST/PUT/DELETE | `/api/v1/admin/org/policy-templates[/{id}]` | 策略模板 CRUD（`settingsJson` 为白名单平台设置键值对象）；审计 `org.policy.create/update/delete` |
| POST | `/api/v1/admin/org/policy-templates/{id}/apply` | 将模板设置应用到当前工作区，返回 `{applied}`；审计 `org.policy.apply` + `settings.update` |
| GET/POST/PUT/DELETE | `/api/v1/scim/v2/Users[/{id}]` | SCIM 2.0 Users（Bearer SCIM 令牌；GET 支持 `filter`/`startIndex`/`count`，过滤仅支持 `userName/displayName eq "value"`）；POST 自动开通成员，PUT 更新显示名/启停，DELETE 软停用；审计 `scim.user.*` |
| GET/POST/PUT/DELETE | `/api/v1/scim/v2/Groups[/{id}]` | SCIM 2.0 Groups（映射组织单元与成员）；审计 `scim.group.*` |

**Agent 评测中心（`features.eval` 未启用时 404）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET/POST/PUT/DELETE | `/api/v1/admin/eval/datasets[/{id}]` | 评测集 CRUD（`{name,description?,agentProfileId}`）；分页返回 `caseCount`；审计 `eval.dataset.*` |
| GET/POST/PUT/DELETE | `/api/v1/admin/eval/datasets/{id}/cases[/{caseId}]` | 评测用例 CRUD（`{name?,input,expected,matchMode(CONTAINS/EXACT/REGEX/NOT_CONTAINS/LLM_JUDGE),expectedTools?,followUps?,mockResponses?}`；ADR-0106 增期望工具集合、脚本化多轮用户消息最多 10 轮与 mock 工具/HTTP 配置，非法配置 400）；审计 `eval.case.*` |
| POST | `/api/v1/admin/eval/datasets/{id}/runs` | 启动评测运行（异步逐用例发起真实 Run，单用例 120 秒超时取消并删除临时会话）；审计 `eval.run.start` |
| GET | `/api/v1/admin/eval/runs?datasetId=&page=&size=`、`/api/v1/admin/eval/runs/{id}` | 评测运行列表/详情（详情含逐用例 `results`：actual/passed/latency/error/trajectory；运行汇总含 `toolAccuracy/avgSteps/redundantCalls/invalidToolRate/avgFirstSuccessStep` 轨迹指标，ADR-0106） |

**插件草稿生成**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/extensions/drafts/preview` | 预览插件草稿：`DraftInput{id,name,description?,version?,trustLevel?,toolName,toolDescription,inputSchema?,responseTemplate?,readOnly?}` → `DraftPreview{id,manifestJson,serverPy,readme}`；审计 `extension.draft.preview` |
| POST | `/api/v1/extensions/drafts/install` | 生成 zip 并调用现有 `installZip` 校验/安装；审计 `extension.draft.install` |

**知识库文档源变更**：`POST /api/v1/admin/knowledge-bases/{kbKey}/sources` 请求体扩展为 `{name,connectorType?(http-json/confluence/feishu-docx),config,secrets?}`；`KnowledgeSourceView` 增加 `configuredSecrets`（仅字段名）；同步由对应连接器拉取（ADR-0048）。

### 4.3.2 Agent 治理中心（0.0.2-rc.2，ADR-0105）

全部为 ADMIN 接口，聚合既有 Agent/版本/配额/预算/评测/运行异常/工作流能力，只新增治理元数据与变更评审单；无治理档案的 Agent 返回默认值（`MEDIUM` / `WRITE_CONFIRM` / 90 天）。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/governance/agents?page=&size=&keyword=&riskLevel=&autonomyLevel=&check=` | 治理清单分页 `PageResult<GovernanceAgentView>`：`agentId,name,icon,category,enabled,runtimeKind,ownerUserId,ownerName,riskLevel,autonomyLevel,reviewCycleDays,lastReviewedAt,lastReviewedBy,lastReviewedByName,reviewNote,reviewOverdue,daysSinceReview,publishedVersionNo,latestVersionNo,canaryVersionNo,canaryPercent,pluginScopeRestricted,pluginKeys,knowledgeScopeRestricted,knowledgeBaseKeys,quota{sharedFiveHourM,sharedWeeklyM,sharedMonthlyM,userFiveHourM,userWeeklyM,userMonthlyM,configured},costBudgetCount,evalEnabled,evalDatasetCount,latestEvalStatus(PASSED/FAILED/RUNNING/NOT_RUN),latestEvalAt,recentAnomalyCount(近 168h),recentAnomalies[{id,runId,rule,severity,summary,detectedAt}](最近 3 条),checks[{code,label,severity,detail,fixAction}]`；`keyword` 匹配 Agent 名/负责人名，`check` ∈ `OWNER_MISSING/QUOTA_MISSING/COST_BUDGET_MISSING/BROAD_PERMISSION/EVAL_UNBOUND/STALE_REVIEW`；按检查项数量倒序；`fixAction` ∈ `EDIT_GOVERNANCE/AGENT_QUOTA/CREATE_COST_BUDGET/EDIT_AGENT/CREATE_EVAL_DATASET/REVIEW_AGENT`；评测/可观测/工作流模块未启用时相应字段为 0/null/空数组 |
| GET | `/api/v1/admin/governance/agents/{agentId}` | 单个 Agent 治理视图（同 `GovernanceAgentView`）；不存在 404 |
| GET | `/api/v1/admin/governance/summary` | 治理摘要 `{agentCount,governedCount,highRiskCount,riskCounts[{key,label,count}],autonomyCounts[{key,label,count}],staleReviewCount,openCheckTotal,checkStats[{code,label,severity,count}],pendingChangeRequests,evalEnabled,workflowEnabled}` |
| PUT | `/api/v1/admin/governance/agents/{agentId}` | 更新治理档案 `{ownerUserId?,riskLevel?,autonomyLevel?,reviewCycleDays?}`（PATCH 语义：null/缺省保持原值；`ownerUserId=0` 清除负责人，>0 校验用户存在；`riskLevel` ∈ LOW/MEDIUM/HIGH，`autonomyLevel` ∈ READ_ONLY_AUTO/WRITE_CONFIRM/DUAL_CONFIRM，`reviewCycleDays` 1~3650，非法 400）；写 `AuditChanges` before/after；审计 `governance.agent.update`（targetType=agent） |
| POST | `/api/v1/admin/governance/agents/{agentId}/review` | 记录治理评审 `{note?}`（≤500 字）：写 `last_reviewed_at=now`、`last_reviewed_by=当前用户`、`review_note`；审计 `governance.agent.review`（targetType=agent） |
| POST | `/api/v1/admin/governance/agents/{agentId}/change-requests` | 提交变更评审 `{workflowId,note?,ownerUserId?,riskLevel?,autonomyLevel?,reviewCycleDays?}`：至少一个拟变更字段（`ownerUserId=0` 表示清除负责人）；需工作流模块启用且所选工作流启用并包含 `approval` 步骤，否则 400；启动工作流运行并创建 `PENDING` 评审单，返回 `GovernanceChangeRequestView{id,agentId,agentName,workflowId,workflowRunId,status(PENDING/APPROVED/REJECTED),workflowRunStatus,currentStepIndex,proposedOwnerUserId,proposedOwnerName,proposedRiskLevel,proposedAutonomyLevel,proposedReviewCycleDays,note,createdBy,createdAt,updatedAt,resolvedAt,resolvedBy}`（读取时实时附带工作流运行状态）；审计 `governance.change.create`（targetType=agent-governance-change，targetId=评审单 ID） |
| GET | `/api/v1/admin/governance/change-requests?agentId=&status=&page=&size=` | 变更评审单分页（`status` ∈ PENDING/APPROVED/REJECTED，其它 400）；`PENDING` 行实时查询工作流运行状态 `workflowRunStatus/currentStepIndex` |
| POST | `/api/v1/admin/governance/change-requests/{id}/apply` | 应用变更评审：要求评审单 `PENDING` 且工作流运行 `COMPLETED`（否则 400「工作流审批尚未通过」）；将 `proposed_json` 写入治理档案（写 `AuditChanges`），评审单置 `APPROVED` 并记录 `resolvedAt/resolvedBy`；审计 `governance.change.apply` |
| POST | `/api/v1/admin/governance/change-requests/{id}/reject` | 驳回变更评审：要求 `PENDING`；若工作流运行仍处于 PENDING/RUNNING/WAITING_APPROVAL 则调用 `cancelRun` 取消；评审单置 `REJECTED`；审计 `governance.change.reject` |

- 运行确认 `POST /api/v1/runs/{runId}/confirm {stepId, approve}` 不变；受治理 Agent（`WRITE_CONFIRM`/`DUAL_CONFIRM`）的高危工具或双人确认步骤允许非会话成员的工作区 ADMIN 确认，同一用户重复确认由 `ConfirmationGate` 忽略。
- Run 事件流 `confirmation.required` 载荷新增可选字段 `stage`（1/2）、`requiredApprovals`（1/2）、`firstApproverUserId`（第 2 段及双人确认时给出）；旧客户端忽略新增字段即可。

### 4.3.3 Agent 身份与按次授权（0.0.2-rc.2，ADR-0104）

工作负载身份、JWKS/元数据与 Token Exchange 见 §2.2；平台设置新增 `agentIdentity` 分组：`agentIdentity.signOutbound`（默认 false）、`agentIdentity.perCallEnabled`（默认 false）、`agentIdentity.proposalTimeoutSeconds`（60~540 默认 300）、`agentIdentity.aauthCompat`（默认 false）。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/admin/agent-identities?agentId=&page=&size=` | ADMIN | 工作负载身份分页 `PageResult<IdentityView{id,workspaceId,subjectType,subjectId,subjectName,kid,algorithm,publicKeyJwk,status,createdAt,rotatedAt,retiredAt,lastUsedAt}>`（不含私钥） |
| POST | `/api/v1/admin/agent-identities` | ADMIN | 生成/复用身份 `{subjectType?:AGENT\|EXTERNAL_TOOL, subjectId?, name?}`（AGENT 需存在 Agent；EXTERNAL_TOOL 需 `name`）；已有 ACTIVE 身份幂等返回；审计 `agent-identity.ensure`（targetType=`agent-identity`） |
| POST | `/api/v1/admin/agent-identities/{id}/rotate` | ADMIN | 轮换密钥：旧密钥 RETIRED（保留期内仍在 JWKS），返回新身份；活动密钥撤销后不可轮换（400）；审计 `agent-identity.rotate` |
| POST | `/api/v1/admin/agent-identities/{id}/revoke` | ADMIN | 撤销身份：状态 REVOKED 立即从 JWKS 移除；审计 `agent-identity.revoke` |
| GET | `/api/v1/admin/agent-identities/policies?page=&size=` | ADMIN | 按次授权策略分页 `PageResult<PolicyView{id,workspaceId,name,toolPattern,agentProfileId,enabled,createdBy,createdAt,updatedAt}>` |
| POST | `/api/v1/admin/agent-identities/policies` | ADMIN | 新建策略 `{name,toolPattern,agentProfileId?,enabled?}`；`toolPattern` 精确或 `*` 通配（仅 `[A-Za-z0-9_.:*-]`，至少一个非 `*`）；`agentProfileId` 0/null=所有 Agent，>0 需存在 Agent；审计 `agent-identity.policy.create`（targetType=`agent-auth-policy`） |
| PUT | `/api/v1/admin/agent-identities/policies/{id}` | ADMIN | 修改策略（字段可空=保持原值）；审计 `agent-identity.policy.update` |
| DELETE | `/api/v1/admin/agent-identities/policies/{id}` | ADMIN | 删除策略；审计 `agent-identity.policy.delete` |
| GET | `/api/v1/admin/agent-identities/proposals?status=&runId=&page=&size=` | ADMIN | 按次授权提案分页 `PageResult<ProposalView{id,workspaceId,runId,sessionId,stepId,agentProfileId,userId,toolName,operationSummary,argumentsHash,argumentsSummary,status,delegationJson,tokenPrefix,tokenExpiresAt,decidedBy,decidedAt,consumedAt,expiresAt,createdAt}>`；`status` ∈ PENDING/APPROVED/DENIED/EXPIRED/CONSUMED/CANCELLED（非法 400）；不含令牌哈希/明文 |
| GET | `/api/v1/admin/agent-identities/delegations?runId=` | ADMIN | 委托链 `DelegationChainView{runId,workspaceId,sessionId,humanUserId,agentProfileId,agentName,identityKid,identityStatus,identitySubjectType,tools:[{stepId,toolName,status,proposalId,authorizationStatus,tokenPrefix,createdAt}]}` |
| GET | `/api/v1/runs/{runId}/delegation` | Run VIEW 成员 | 同委托链视图；委托链为 人（Run 发起人/会话所有者）→ 会话 → Agent → 工具 |
| GET | `/api/v1/agent-authorizations/{id}` | Run 发起人/Editor+（CONFIRM 校验同上） | 提案详情 `ProposalView`（先按 Run VIEW 校验可见性） |
| POST | `/api/v1/agent-authorizations/{id}/decision` | 发起人/Editor+（`ChatApi.requireRunAccess(CONFIRM)`） | `{approve:true\|false, reason?}`：落定提案（APPROVED/DENIED）并唤醒等待中的工具调用；已处理时幂等返回当前状态；审计 `agent-auth.decision`（targetType=`agent-auth-proposal`） |

- **按次授权运行时**：命中策略的工具调用发布 `confirmation.required` 事件（附加 `authorizationRequired:true, proposalId, operationSummary, argumentsSummary, argumentsHash, expiresAt, delegationJson`，`argumentsJson` 为脱敏摘要）；工作台与 IM 的确认仍可调用 `POST /api/v1/runs/{runId}/confirm`（`ChatService.confirmRun` 会先经 `decideByRunStep` 落定提案再唤醒网关），也可调用本表决策接口。批准后网关签发一次性 `aat_` 令牌并立即消费（仅成功一次）才执行工具；拒绝/超时/取消返回错误结果且不执行；Run 取消唤醒时提案置 `CANCELLED`。

### 4.4 外部 Agent（可选模块，默认关闭）

模块关闭时不注册 `PlatformModule`/`AgentExecutionPort`/`AgentCatalogContributor`，能力清单不含 `external-agents`，`/api/v1/admin/external-agents/**` 统一返回 404，管理端不显示「外部 Agent」菜单，`/api/v1/agents` 仅返回自建 Agent。前端由 `GET /api/v1/capabilities` 驱动，不再探测 404。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/external-agents/status` | `{enabled:true, sandboxModes:["LOCAL","DOCKER"], permissionModes, defaultSandboxMode, dockerNetwork}`（配置 OpenSandbox 地址后 `sandboxModes` 追加 `"OPENSANDBOX"`，运行底座 `sandboxMode` 可选 OPENSANDBOX） |
| GET | `/api/v1/admin/external-agents/templates` | 3 个连接器模板：`claude-code`、`codex`、`pi`（含默认 ACP 启动命令） |
| POST | `/api/v1/admin/external-agents/templates/{templateKey}/install` | 安装模板（同 Key 报错；默认未启用）；审计 `external.install` |
| GET | `/api/v1/admin/external-agents?page=&size=` | 连接器分页；`secretEnv` 不回显，仅返回 `secretKeys` |
| POST | `/api/v1/admin/external-agents` | 新增连接器 `{runtimeKey,name,icon,category,description,protocol,command[],sandboxMode,sandboxImage,permissionMode,env,secretEnv,enabled}`；审计 `external.create` |
| PATCH | `/api/v1/admin/external-agents/{id}` | 修改连接器（`secretEnv` 非空项合并更新，空值保持原密钥）；启用 DOCKER 时必须配置 `sandboxImage`；审计 `external.update` |
| DELETE | `/api/v1/admin/external-agents/{id}` | 删除连接器；审计 `external.delete` |


### 4.5 A2A v1.0 双向互操作（可选模块 `plugento-a2a`，默认关闭，ADR-0099）

能力 `a2a`、`features.a2a` 关闭时以下管理接口与协议端点统一返回 404。出站暴露工作区启用中的 AgentProfile（`agent-{id}`）与工作流（`workflow-{id}`，需 `features.workflow` 开启）；Task 映射普通 Run（agent 目标）或工作流运行（workflow 目标），Artifact 映射最终回答与 Run 产物文件；审计、成本、配额与 Trace 沿用现有 Run/工作流运行链路。

**公开发现（免认证，只读；使用 `PLUGENTO_A2A_WORKSPACE_ID` 工作区，默认 1）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/.well-known/agent-card.json` | 默认目标 Agent Card（`Content-Type: application/a2a+json`；`supportedInterfaces[0]={url:"{base}/api/v1/a2a",protocolBinding:"HTTP+JSON",protocolVersion:"1.0",tenant:targetKey}`；`securitySchemes.oauth2` clientCredentials 指向 `{base}/api/v1/oauth/token`，scope `a2a`；`capabilities{streaming:true,pushNotifications:false}`；配置 `PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY` 时带 `signatures[{protected,signature}]`（RS256 JWS，保护头含 `alg/typ/kid/jku`，规范化为 RFC 8785 风格 JSON 并忽略顶层 `signatures`））；无可用 Agent 时 404 |
| GET | `/api/v1/a2a/agent-cards/{targetKey}` | 指定目标（`agent-{id}` / `workflow-{id}`）的 Agent Card；目标不存在/停用 404 A2A 错误（`error.details[0].reason=NOT_FOUND`） |
| GET | `/api/v1/a2a/jwks.json` | Agent Card 签名公钥 JWKS `{keys:[{kty:"RSA",use:"sig",alg:"RS256",kid:"plugento-a2a",n,e}]}`；未配置签名私钥时 `keys:[]` |

**协议端点（A2A v1.0 HTTP+JSON 绑定；`Content-Type: application/a2a+json`；需凭证且 scope 含 `a2a`，`/api/v1/files/**` 允许 `chat` 或 `a2a`；Agent 目标再经 ACL `agent/USE` 判定，拒绝 403 `PERMISSION_DENIED`；所有请求必须带 `A2A-Version: 1.0` 头或查询参数，缺失/空按 0.3 返回 400 `VERSION_NOT_SUPPORTED`）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/a2a/message:send` | SendMessage：请求体 `{tenant?, message:{messageId, role:"ROLE_USER", taskId?, contextId?, parts:[{text}\|{data}]}, configuration?{acceptedOutputModes?, historyLength?, returnImmediately?}}`；无 `taskId` 新建任务（同一 `messageId` 幂等返回原任务），带 `taskId` 延续未终态任务（同一会话发起新一轮 Run；工作流目标不支持多轮 400 `UNSUPPORTED_OPERATION`；终态任务 400 `UNSUPPORTED_OPERATION`）；`tenant` 缺省按 `contextId` 复用上下文目标或默认目标；`returnImmediately` 默认 false 时阻塞至终态/中断态或 `a2a.requestTimeoutSeconds`；返回 `{task:Task}`（`status.state` 见下，`artifacts` 含 `answer` 文本与产物文件，`metadata{targetKey,targetType,targetId,runId?,workflowRunId?,sessionId?}`，`history` 仅当 `configuration.historyLength>0`）；消息上限 32000 字符，`raw`/`url` 部分 400 `CONTENT_TYPE_NOT_SUPPORTED`；审计 `a2a.message.send` |
| POST | `/api/v1/a2a/message:stream` | SendStreamingMessage（SSE `text/event-stream`）：先同步创建任务并返回 `data:{"task":Task}`，随后 `message.delta` 映射 `data:{"artifactUpdate":{taskId,contextId,artifact:{artifactId:"{taskId}:answer",name:"answer",parts:[{text}]},append:true,lastChunk:false}}`，终态/中断态发送 `data:{"statusUpdate":{taskId,contextId,status}}` 与最终 `data:{"task":Task}` 后关闭；审计 `a2a.message.stream` |
| GET | `/api/v1/a2a/tasks` | ListTasks：查询参数 `contextId`、`status`（TaskState 全名，非法 400）、`pageSize`（1~100 默认 50）、`pageToken`（游标）、`historyLength`（缺省 0 不含历史）、`statusTimestampAfter`（ISO-8601）、`includeArtifacts`（默认 false 时 `artifacts` 字段整体省略）；返回 `{tasks:[Task], nextPageToken, pageSize, totalSize}`，按更新时间倒序，仅返回当前用户创建的任务 |
| GET | `/api/v1/a2a/tasks/{id}` | GetTask：`historyLength` 缺省 20、0 省略历史；返回 Task 对象；不存在/非本人 404 `TASK_NOT_FOUND`；`historyLength<0` 400 |
| POST | `/api/v1/a2a/tasks/{id}:cancel` | CancelTask：取消未终态任务（Run 或工作流运行）并返回更新后的 Task；终态任务 400 `TASK_NOT_CANCELABLE`；审计 `a2a.task.cancel` |
| POST | `/api/v1/a2a/tasks/{id}:subscribe` | SubscribeToTask（SSE）：首事件 `data:{"task":Task}`，随后 `statusUpdate`/`artifactUpdate` 至终态/中断态并发送最终 `{"task"}` 后关闭；任务不存在 404 `TASK_NOT_FOUND`、终态 400 `UNSUPPORTED_OPERATION`；审计 `a2a.task.subscribe` |

- **TaskState 映射**：Run `PENDING/QUEUED→TASK_STATE_SUBMITTED`、`RUNNING→TASK_STATE_WORKING`、`WAITING_CONFIRMATION→TASK_STATE_INPUT_REQUIRED`（中断态，工作台确认后继续）、`COMPLETED→TASK_STATE_COMPLETED`、`FAILED→TASK_STATE_FAILED`、`CANCELLED→TASK_STATE_CANCELED`；工作流运行 `WAITING_APPROVAL→TASK_STATE_INPUT_REQUIRED`、`CANCELLED→TASK_STATE_CANCELED`。`status.message` 在失败/取消/拒绝/中断态给出说明。
- **A2A 错误形状**：`{"error":{"code":<http status>,"status":"INVALID_ARGUMENT|FAILED_PRECONDITION|UNAUTHENTICATED|PERMISSION_DENIED|NOT_FOUND|RESOURCE_EXHAUSTED|INTERNAL","message":"...","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"TASK_NOT_FOUND|TASK_NOT_CANCELABLE|UNSUPPORTED_OPERATION|CONTENT_TYPE_NOT_SUPPORTED|VERSION_NOT_SUPPORTED|NOT_FOUND","domain":"a2a-protocol.org"}]}}`；`AuthFilter` 对 `/api/v1/a2a/**` 的 401/403 也输出该形状。

**管理端接口（仅 ADMIN；`features.a2a` 关闭时 404）**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/a2a/agent-cards` | 出站暴露目标列表 `[{targetKey,targetType,targetId,name,description,isDefault,agentCardPath}]` |
| GET | `/api/v1/admin/a2a/tasks?page=&size=` | 出站 A2A 任务分页 `PageResult<{taskId,contextId,targetKey,targetType,targetId,state,errorMessage,runId,workflowRunId,sessionId,createdBy,createdAt,updatedAt}>` |
| GET | `/api/v1/admin/a2a/remote-agents?page=&size=` | 已登记远程 A2A Agent 分页 `{items:[{id,name,description,agentCardUrl,endpointUrl,protocolBinding,protocolVersion,tenant,trustLevel,authType,authHeaderName,hasCredential,enabled,cardSigned,signatureVerified,skills:[{id,name,description,tags,examples}],lastError,lastCheckedAt,createdAt,updatedAt}],...}`（不回显凭据） |
| POST | `/api/v1/admin/a2a/remote-agents` | 登记远程 Agent `{name?, agentCardUrl, trustLevel?(verified\|community 默认 community), authType?(NONE\|BEARER\|HEADER 默认 NONE), authToken?, authHeaderName?, enabled?}`：服务端拉取并校验 Agent Card（仅 HTTP+JSON 1.0 接口；带 `signatures` 时强制按 `jku` 拉取 JWKS 验签 RS256/ES256；URL 经 SSRF 校验，默认拒绝回环/私网，`PLUGENTO_A2A_ALLOW_PRIVATE=true` 放行），凭据经 `SecretBox` 加密保存；`authType≠NONE` 必须有凭据；审计 `a2a.remote.create` |
| PATCH | `/api/v1/admin/a2a/remote-agents/{id}` | 修改 `{name?, agentCardUrl?, trustLevel?, authType?, authToken?, authHeaderName?, enabled?}`：`authToken` 留空保持原凭据，`authType=NONE` 清除凭据；`agentCardUrl` 变化时重新拉取校验卡片；审计 `a2a.remote.update` |
| DELETE | `/api/v1/admin/a2a/remote-agents/{id}` | 删除远程 Agent（204）；审计 `a2a.remote.delete` |
| POST | `/api/v1/admin/a2a/remote-agents/{id}/refresh` | 重新拉取并校验 Agent Card（更新端点/技能/签名状态）；失败写 `lastError` 并返回 400；审计 `a2a.remote.refresh` |

- 工作流 `a2a` 步骤：保存校验远程 Agent 存在且启用（且 `features.a2a` 开启）；执行时经 `A2aClientApi` HTTP+JSON 调用对端 `POST {endpoint}/message:send`（`returnImmediately=true`、`A2A-Version: 1.0`、解密认证头、带 `tenant`）后每 400ms `GET {endpoint}/tasks/{id}?historyLength=0` 轮询至终态，`COMPLETED` 取产物/状态消息文本作为步骤输出，超时/取消/重试前尽力 `:cancel`，失败按 `maxRetries` 重试。

## 5. 网关 API（独立 Go 服务 `gateway/` 与 `mcp-gateway/`）

Go 网关数据面 `/v1/*` 对外提供模型调用；管理 API `/admin/api/*` 只在内网监听（默认 `127.0.0.1:9000`），由 Plugento 管理端通过后端无感代理访问（见 5.3）；独立管理页 `apps/gateway` 仅作开发/可选入口，生产环境 8042 反代只暴露 `/v1/*` 与 `/healthz`。部署说明见 [gateway/README.md](../../gateway/README.md)。

### 5.1 数据面（OpenAI 兼容）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/healthz` | `{status:"ok", time}` |
| GET | `/v1/models` | `{object:"list", data:[{id: 模型别名, object:"model", created, owned_by:"plugento-gateway"}]}`；`PLUGENTO_GATEWAY_REQUIRE_CLIENT_KEY=true` 时需 `Authorization: Bearer sk-plg-...` |
| POST | `/v1/chat/completions` | 请求体透传并把 `model` 替换为选中的上游模型；流式 SSE 原样透传并解析 usage（兼容 `prompt_tokens/completion_tokens/prompt_cache_hit_tokens/prompt_tokens_details.cached_tokens`）；响应头附 `X-Plugento-Request-Id`、`X-Plugento-Provider`；非流式确定性纯文本补全且携带租户客户端 Key 时可命中响应缓存（ADR-0097）：响应头 `X-Plugento-Cache: HIT/MISS`（HIT 不调用上游），`stream=true`/带 tools/functions/n>1/temperature≠0/top_p≠1/匿名请求不缓存 |
| POST | `/v1/responses` | 同上，转发到上游 `{baseUrl}/responses`，解析 `input_tokens/output_tokens/input_tokens_details.cached_tokens` 与 `response.output_text.delta` |

- 错误统一 `{"error":{"message":"...","type":"..."}}`；模型未配置 404 `model_not_found`；客户端 Key 不允许该模型 403 `permission_error`；全部上游失败 502/503 `gateway_error`。
- 处理顺序：解析 body/model → 校验客户端 Key 与允许模型 → 按模型别名查内存路由快照 → 按 `priority` 升序尝试路由，同 Provider 内按 `weight` 轮询 Key；首字节写出前遇到可重试上游状态（401/403/404/408/429/5xx）、超时或网络错误则切换 Key/下一条路由，并把失败 Key 置入冷却（401/403 600s、429 取 `Retry-After` 或 30s 上限 300s、其他 15s）；成功后清空冷却。
- 非流式响应在响应体解析 usage；流式在转发过程中解析 SSE `data:` 中的 usage 与文本增量；上游未返回 usage 时 `promptTokens` 用上下文字符估算、`completionTokens` 用文本估算。
- 请求日志 `status` 口径：`COMPLETED` 成功（流式上游已下发结束标记 `[DONE]` / `response.completed` 后客户端断开仍按完整响应记成功）；`FAILED` 真实失败（模型未配置、上游拒绝、全部上游不可用、读取上游响应失败等）；`CANCELLED` 客户端主动取消（首字节写出前取消记 HTTP 499 `客户端已取消`，流式结束标记前断开记 HTTP 200 且 `error` 为「客户端已断开：…」），不计入失败数，SSE 事件为 `request.cancelled`。

### 5.2 管理 API（`Authorization: Bearer <PLUGENTO_GATEWAY_ADMIN_TOKEN>`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/admin/api/overview` | `{stats, active, providers, models, clientKeys, recentRequests, responseCache}`；`stats` 含 `total/completed/failed/cancelled/reroutes/promptTokens/completionTokens/cachedTokens/avgDurationMs`；`responseCache`（ADR-0097）含 `enabled/entries/maxEntries/ttlSeconds/hits/misses/stores/evictions/expired` |
| GET | `/admin/api/stream` | SSE 实时事件流（`data:` 为 `{type, ts, data}`）：`request.started`、`route.decided`、`upstream.first_token`、`request.completed`、`request.cancelled`、`request.failed`；附带最近 80 条环形缓冲与 15s 心跳 |
| GET/POST | `/admin/api/providers` | Provider 列表（含 keys）/ 新增 `{name,kind,baseUrl,timeoutSeconds,enabled}`（baseUrl 需 http/https） |
| PATCH/DELETE | `/admin/api/providers/{id}` | 修改 / 删除 Provider（级联删除 Key 与路由） |
| POST | `/admin/api/providers/{id}/keys` | 新增上游 Key `{name,apiKey,weight,enabled}`；`apiKey` 加密存储，响应只含 `keyPrefix` |
| PATCH/DELETE | `/admin/api/keys/{id}` | 修改 Key（`apiKey` 留空保持原值，填写则替换并清除冷却）/ 删除 |
| GET/POST | `/admin/api/models` | 模型路由列表 / 新增 `{alias,contextWindow(1024~10000000),enabled,routes:[{providerId,upstreamModel,priority,weight,enabled}]}` |
| PATCH/DELETE | `/admin/api/models/{id}` | 修改模型路由（`routes` 缺省保持原路由）/ 删除 |
| GET/POST | `/admin/api/client-keys` | 客户端 Key 列表 / 签发 `{name,allowedModels,enabled}`；POST 响应额外返回一次明文 `key`（`sk-plg-...`） |
| PATCH/DELETE | `/admin/api/client-keys/{id}` | 修改名称/允许模型/启用状态（不可改明文 Key）/ 删除 |
| GET | `/admin/api/requests?page=&size=&status=&model=` | 请求日志分页（`{items,total,page,size}`，默认 1/10，size ≤100；`status` 可取 `COMPLETED` / `FAILED` / `CANCELLED`） |
| GET | `/admin/api/requests/{id}` | 请求详情（含 `breakdown` 上下文分块与 `routeTrace` 路由轨迹） |

### 5.3 Plugento 管理端无感代理（`/api/v1/admin/gateway/**`）

浏览器只携带 Plugento 管理端 HttpOnly Cookie 会话访问 `/api/v1/admin/gateway/**`（`AuthFilter` 校验 `ADMIN` 角色，等同其他 `/api/v1/admin/**`）；`GatewayAdminProxyController` 在后端注入内部 `PLUGENTO_GATEWAY_ADMIN_TOKEN` 后转发到内网 Go 网关 `/admin/api/**`，浏览器不接触网关管理 Token，也没有 OAuth 或第二个登录页。需配置 `plugento.gateway.enabled=true`（对应环境变量 `PLUGENTO_GATEWAY_ENABLED`、`PLUGENTO_GATEWAY_URL`、`PLUGENTO_GATEWAY_ADMIN_TOKEN`）；关闭时代理不注册（404）、能力清单不含 `model-gateway`、管理端不显示「路由网关」菜单。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/gateway/{overview,providers,models,client-keys,requests,requests/{id}}` 等 | 透传 GET 到网关管理 API（白名单路径：`overview / stream / providers* / keys/* / models* / client-keys* / requests*`） |
| GET | `/api/v1/admin/gateway/stream` | SSE 透传网关实时事件流（`text/event-stream`，关闭缓冲，逐块 flush） |
| POST/PATCH/DELETE | `/api/v1/admin/gateway/**` | 透传到网关管理 API 写接口；审计动作 `gateway.config`（请求体中 `apiKey` 由 `WebAuditSupport` 脱敏） |

- 网关不可达时返回 502 `{"error":"模型路由网关暂不可用"}`；未知子路径返回 404。

### 5.4 MCP 网关（独立 Go 服务 `mcp-gateway/`，P0 / P1）

数据面与管理 API 均要求 `Authorization: Bearer <PLUGENTO_MCP_GATEWAY_TOKEN>`（未配置 Token 时仅开发模式放行并告警）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/healthz` | 健康检查 `{"status":"ok"}` |
| POST | `/v1/mcp/tools/list` | `{workspaceId, serverRef, userId?, userToken?}` → `{serverRef, tools:[{name,description,inputSchema,readOnly,destructive,uiResourceUri?}]}`；实时连接（或拉起 stdio 进程）拉取并刷新缓存；`uiResourceUri` 来自工具 `_meta.ui.resourceUri`（仅 `ui://`，ADR-0101）；`workspaceId` 用于选择工作区凭据覆盖，`userId/userToken` 用于 OAuth/OBO 令牌换取 |
| POST | `/v1/mcp/resources/read` | `{workspaceId, serverRef, uri}` → `{uri, mimeType, text}`：调用上游 `resources/read` 读取 MCP Apps `ui://` 资源（仅 `ui://` 前缀，其他 scheme 400；复用 Server 限流/熔断/凭据/OAuth；>512KB 拒绝；未知资源 502，ADR-0101） |
| POST | `/v1/mcp/tools/call` | `{workspaceId, sessionId, runId, toolCallId, serverRef, tool, arguments, userId?, userToken?}` → `{content, structuredContent?, artifacts:[{file,name}], isError}`；工具/上游/产物回调错误返回 200 + `isError:true`，鉴权/参数错误 4xx，未知 server 404，停用 server 的 list 409 / call 返回 200 `isError:true`；限流返回 429（`error` 字段），熔断打开返回 503（`error` 字段） |
| GET | `/admin/api/overview` | Server 数量、启用数、调用总数、活跃调用 `activeCalls`（Redis 模式下为所有实例共享）与最近 10 条调用 |
| GET/POST | `/admin/api/servers` | MCP Server 列表 / 登记（输入 `ref/name/transport/url/headers/secretHeaders/command/cwd/env/secretEnv/timeoutSeconds/enabled` 与可选来源/信任字段 `source/trustLevel/sourceName/sourceVersion`（ADR-0102，缺省 `manual`/`local`，`trustLevel` 仅 `official/community/local`）；secret 只写不回显，返回 `secretHeaderKeys/secretEnvKeys`；视图含 `circuitOpen`/`circuitFailures`/`oauthConfigured`/`oauthFlow`/`source`/`trustLevel`/`sourceName`/`sourceVersion`） |
| GET/PATCH/DELETE | `/admin/api/servers/{ref}` | 查看 / 修改 / 删除 Server（PATCH 不传 secret 保持原值，传 `{}` 清空） |
| POST | `/admin/api/servers/{ref}/refresh` | 实时拉取 `tools/list` 并更新缓存与 `lastError` |
| GET | `/admin/api/servers/{ref}/tools` | 缓存工具、`toolsFetchedAt`、`lastError` |
| POST | `/admin/api/servers/{ref}/tools/call` | 管理端试调用单个工具：`{tool, arguments?, workspaceId?, runId?, sessionId?, toolCallId?, userId?, userToken?}` → 同数据面 `tools/call` 响应；与数据面共用限流/熔断/工作区凭据/OAuth/产物回调/调用日志/SSE 事件；省略 `arguments` 按 `{}` 处理；经 Plugento 代理的写方法审计 `mcp-gateway.config` |
| GET/PUT/DELETE | `/admin/api/servers/{ref}/credentials` | 工作区凭据覆盖（`workspaceId` 查询参数或 PUT body）：GET 返回 `{workspaceId,configured,secretHeaderKeys,secretEnvKeys}`；PUT `{workspaceId,secretHeaders?,secretEnv?}` 合并保存（留空字段保持）；DELETE 清除；变更后丢弃该 Server 客户端缓存 |
| GET/PUT/DELETE | `/admin/api/servers/{ref}/oauth` | 上游 OAuth/OBO 配置（仅 HTTP 传输）：GET `{configured,flow,tokenUrl,clientId,scope,audience,userIdParam,hasClientSecret}`；PUT `{flow(客户端凭据/token_exchange/obo),tokenUrl,clientId,clientSecret?,scope?,audience?,userIdParam?}`（secret 留空保持、不回显）；DELETE 清除；变更后丢弃客户端缓存并清空令牌缓存 |
| GET | `/admin/api/calls?page=&size=&serverRef=&status=&runId=&toolCallId=` | 调用日志分页（`PageResult` 形状 `{items,total,page,size}`；支持按 serverRef / status / runId / toolCallId 过滤，用于与 Plugento Trace 对齐） |
| GET | `/admin/api/calls/{id}` | 单条调用日志 |
| GET | `/admin/api/stream` | SSE 实时事件流（`data:` 为 `{type, ts, data}`）：`call.started`、`call.completed`、`call.failed`；事件带 `id/serverRef/serverName/toolName/workspaceId/runId/toolCallId`，附最近 80 条环形缓冲与 15s 心跳 |

Plugento 管理端无感代理（`/api/v1/admin/mcp-gateway/**`）：`AuthFilter` 校验 ADMIN Cookie 会话，`McpGatewayAdminProxyController` 注入内部 `PLUGENTO_MCP_GATEWAY_TOKEN` 转发到网关 `/admin/api/**`；白名单路径 `overview / stream / servers* / calls*`（含 `servers/{ref}/credentials`，`stream` 为 SSE 逐块透传）；写方法（POST/PUT/PATCH/DELETE）审计 `mcp-gateway.config`；超时 180s。需 `plugento.mcp-gateway.enabled=true`（`PLUGENTO_MCP_GATEWAY_ENABLED`、`PLUGENTO_MCP_GATEWAY_URL`、`PLUGENTO_MCP_GATEWAY_TOKEN`）；关闭时代理 404、能力清单不含 `mcp-gateway`、管理端不显示「MCP 网关」菜单；网关不可达 502。

### 5.4.1 MCP Registry 发现（管理端只读 BFF，ADR-0102）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/mcp-registry/search?q=&limit=&cursor=` | ADMIN；经 BFF 查询官方 MCP Registry（`GET {plugento.mcp-registry.base-url}/v0/servers?limit=&search=&cursor=`）并归一化：返回 `{items:[{registryId,name,description,version,source,trustLevel,verified,transport,url,command,requiredConfig,secretConfig,repositoryUrl,homepageUrl,prefillRef,updatedAt}], available, degraded, stale, nextCursor, message, source}`；`q` ≤100、`limit` 1~50（默认 20）；查询前经 `OutboundUrlPolicy`（kernel-api，与出站 Webhook 同源）做 SSRF 校验（仅 http/https、禁止 userinfo、默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA）、不跟随重定向、响应 ≤2MB、超时默认 8s；每管理员用户每分钟 30 次（超限 429）；结果缓存 120s；上游失败返回 30 分钟内陈旧缓存（`available=true, degraded=true, stale=true`）或 `available=false` 提示，连续 3 次失败熔断 30s |
| GET | `/api/v1/admin/mcp-registry/server-card` | ADMIN；生成 Plugento 知识库 MCP 端点（`POST /api/v1/mcp`）的 Server Card JSON：`serverCardVersion:"1.0"`、`serverInfo{name:"plugento-knowledge",title,version}`、`description`、`protocolVersion:"2025-06-18"`、`transport{type:"streamable-http",url}`、`authentication{type:"bearer",tokenPrefix:"pkb_"}`、`capabilities.tools`、`tools[list_knowledge_bases,knowledge_search,knowledge_fetch,read_document]`、`trustLevel:"official"`、`source:"plugento"`、`generatedAt`；URL 基地址取 `plugento.mcp-registry.public-base-url`，留空取当前管理端请求 scheme+Host；不含凭据 |

Plugento 内部产物回调（P1，需 `plugento.mcp-gateway.enabled=true`）：`POST /api/v1/internal/mcp-gateway/artifacts`（`multipart/form-data`，字段 `workspaceId/sessionId/runId/toolCallId/serverRef/tool/name/contentType/file`，`Authorization: Bearer <PLUGENTO_MCP_GATEWAY_TOKEN>`；`AuthFilter` 放行该路径并排除 Cookie 会话）→ `{file, name}`。校验 Token、Run 归属（`workspaceId`，`sessionId` 需与 Run 一致）与大小上限 `plugento.mcp-gateway.max-artifact-mb`（默认 20MB，multipart 单文件上限 25MB），写入 `artifacts/gateway-<runId>/<uuid>__<name>` 暂存区，由 `ArtifactCollector` 登记 `files(ARTIFACT)` 后清理；审计 `mcp-gateway.artifact`。

### 5.5 MCP 网关 OpenAPI 源（rc.3，[ADR-0042](../adr/ADR-0042-mcp-gateway-openapi-source.md)）

- `POST/PATCH /admin/api/servers` 支持 `transport=openapi`：`url` 为 OpenAPI JSON 文档地址（只收 JSON），`baseUrl` 可选覆盖调用根地址；`GET /admin/api/servers` 返回 `baseUrl` 与 `openapiOperations[]`。
- `POST /admin/api/servers/{ref}/refresh` 拉取解析 OpenAPI 文档并缓存 operations（`name/method/path/description/readOnly/destructive/highRisk/enabled/hasBody/bodyParam/parameters/tool`），全部 `enabled=false`。
- `GET /admin/api/servers/{ref}/tools` 返回 `{ref,transport,baseUrl,tools,operations,toolsFetchedAt,lastError,lastCheckedAt}`；`PUT /admin/api/servers/{ref}/tools {tools:[name...]}` 保存白名单并重算 Server 工具缓存（仅 openapi 源，其他源 400）。
- 数据面 `POST /v1/mcp/tools/list` 只返回白名单内工具，`POST /v1/mcp/tools/call` 按 path/query/header/body 参数位置转发并复用凭据/OAuth/限流/熔断/日志链路。

## 6. OTLP 接入（对外）

| 协议 | 路径/端口 | Content-Type | 鉴权 |
| --- | --- | --- | --- |
| OTLP/HTTP JSON | `POST /v1/traces` | `application/json` | `Authorization: Bearer <key>` 或 `x-api-key: <key>`（`PLUGENTO_TRACE_OTLP_API_KEY`） |
| OTLP/HTTP Protobuf | `POST /v1/traces` | `application/x-protobuf` | 同上 |
| OTLP/gRPC | `TraceService.export`，端口 `PLUGENTO_TRACE_OTLP_GRPC_PORT`（默认 4317，0 关闭） | Protobuf | gRPC metadata `authorization` / `x-api-key` |

- 映射：`resourceSpans/scopeSpans/spans`（JSON）或 `ExportTraceServiceRequest`（Protobuf）→ `TraceRecorder.Span`，type=`OTLP_SPAN`；
- 属性：`gen_ai.tool.name` → `tool_name`；`gen_ai.request.model` → `model`；`gen_ai.usage.input_tokens|prompt_tokens` / `output_tokens|completion_tokens`；`plugento.workspace_id`（默认配置）、`plugento.run_id`、`plugento.session_id`；
- 鉴权失败返回 HTTP 401 / gRPC `UNAUTHENTICATED`；无 API Key 配置时默认不鉴权（生产必须配置）；
- 响应：JSON `{}`；Protobuf 空 `ExportTraceServiceResponse`。

## 7. 审计动作清单

| GET | `/api/v1/admin/eval/datasets/{id}/export` | 导出评测集与全部用例 `{dataset, cases}`（ADR-0095） |
| POST | `/api/v1/admin/eval/datasets/{id}/import` | 批量导入用例 `{cases:[{name?,input,expected,matchMode}]}`（1~500 条，支持 CONTAINS/NOT_CONTAINS/EXACT/REGEX/LLM_JUDGE，任一条非法整批拒绝）；审计 `eval.dataset.import` |
| GET | `/api/v1/admin/eval/annotations?status=&tag=&page=&size=` | 坏例标注分页 `PageResult<AnnotationView{id,sourceType,sourceId,runId,title,input,actual,note,tags,status,assigneeId,createdBy,createdAt,updatedAt}>`；`status` ∈ OPEN/CLAIMED/RESOLVED/IGNORED，非法 400；`tag` 内存过滤（ADR-0095） |
| POST | `/api/v1/admin/eval/annotations` | 新建标注 `{sourceType?,sourceId,runId?,title,input?,actual?,note?,tags?}`；`sourceType` 默认 RUN；`title` ≤200；`tags` ≤10 个每个 ≤32；状态 OPEN；审计 `eval.annotation.create` |
| PUT | `/api/v1/admin/eval/annotations/{id}` | 修改标注 `{note?,tags?,status?,assigneeId?}`（`assigneeId<=0` 清空）；审计 `eval.annotation.update` |
| POST | `/api/v1/admin/eval/annotations/{id}/claim` | 认领标注：状态置 CLAIMED、assigneeId=当前用户；审计 `eval.annotation.claim` |
| DELETE | `/api/v1/admin/eval/annotations/{id}` | 删除标注；审计 `eval.annotation.delete` |
| GET | `/api/v1/admin/eval/online/config` | 在线抽样评测配置 `OnlineConfigView{enabled,sampleRate,rubric,updatedBy,updatedAt}`（未配置时返回默认关闭/10%/默认评分标准）；ADR-0106 |
| PUT | `/api/v1/admin/eval/online/config` | 保存在线抽样配置 `{enabled?,sampleRate?(0~100),rubric?(≤2000)}`；审计 `eval.online.config` |
| GET | `/api/v1/admin/eval/online/samples?status=&page=&size=` | 在线抽样样本分页 `PageResult<OnlineSampleView{id,workspaceId,runId,sessionId,agentProfileId,status,verdict,reason,input,output,promptTokens,completionTokens,annotationId,sampledAt,judgedAt}>`；`status` ∈ PENDING/PASS/FAIL/ERROR，非法 400；`input/output` 为 PII 脱敏后文本 |
| POST | `/api/v1/admin/eval/online/scan?sinceMinutes=60` | 手动回填扫描当前工作区近 `sinceMinutes`（1~10080，默认 60）分钟完成的 Run，单次最多 500 个；返回 `{sampled,judged,flagged}`；审计 `eval.online.scan` |
| POST | `/api/v1/admin/eval/experiments` | 新建并异步启动 A/B 实验 `{name,datasetId,variantA,variantB}`，变体 `{label?,agentProfileId?,systemPrompt?,modelProfileId?}`；返回 `ExperimentView`；审计 `eval.experiment.create` |
| GET | `/api/v1/admin/eval/experiments?page=&size=`、`/api/v1/admin/eval/experiments/{id}` | A/B 实验列表/详情 `ExperimentView{id,datasetId,datasetName,name,status,variantA,variantB,runAId,runBId,totalCases,winsA,winsB,ties,winRateA,winRateB,costA,costB,costDiff,errorMessage,createdBy,createdAt,startedAt,finishedAt}`（`costDiff = costA - costB`） |
| DELETE | `/api/v1/admin/eval/experiments/{id}` | 删除 A/B 实验记录；审计 `eval.experiment.delete` |
`agent.canary.update`、`agent.create`、`agent.delete`、`agent.publish`、`agent.rollback`、`agent.icon.upload`、`agent.quota.user.delete`、`agent.quota.user.update`、`agent.update`、`app-package.export`、`app-package.import`、`audit.export`、`auth.login`、`auth.login.failed`、`auth.logout`、`auth.sso.login`、`auth.sso.login.failed`、`channel.wecom.confirm`、`channel.wecom.inbound`、`extension.config.update`、`extension.install`、`extension.rollback`、`extension.runtime-isolation`、`extension.uninstall`、`extension.update`、`external.create`、`external.delete`、`external.install`、`external.update`、`file.upload`、`gateway.config`、`knowledge.create`、`knowledge.delete`、`knowledge.document.delete`、`knowledge.document.reindex`、`knowledge.document.upload`、`knowledge.embedding.test`、`knowledge.evaluate`、`knowledge.source.create`、`knowledge.source.delete`、`knowledge.source.sync`、`knowledge.embedding.update`、`knowledge.update`、`knowledge.chunk.update`、`knowledge.chunk.rollback`、`knowledge.wiki.compile`、`knowledge.wiki.update`、`knowledge.wiki.rollback`、`llm.create`、`llm.delete`、`llm.models.fetch`、`llm.update`、`mcp-gateway.artifact`、`mcp-gateway.config`、`member.create`、`member.delete`、`memory.create`、`memory.delete`、`memory.update`、`memory.summary.refresh`、`security.event.ack`、`security.tool.refresh`、`security.tool.approve`、`security.tool.reject`、`security.tool.changed`、`security.memory-review.approve`、`security.memory-review.reject`、`security.redteam.import`、`acl.grant`、`acl.revoke`、`run.cancel`、`run.confirm`、`run.feedback`、`run.feedback.clear`、`run.regenerate`、`run.start`、`scheduled-task.create`、`scheduled-task.delete`、`scheduled-task.update`、`session.compact`、`session.context.reset`、`session.create`、`session.delete`、`session.fork`、`session.branch.merge`、`session.branch.update`、`session.member.add`、`session.member.leave`、`session.member.remove`、`session.member.update`、`session.owner.transfer`、`session.rewind`、`session.share-link.create`、`session.share-link.revoke`、`oauth-client.create`、`oauth-client.update`、`oauth-client.delete`、`api-key.create`、`api-key.update`、`api-key.delete`、`embed-app.create`、`embed-app.update`、`embed-app.delete`、`pat.create`、`pat.revoke`、`push-delivery.retry`、`outbound-webhook.create`、`outbound-webhook.update`、`outbound-webhook.delete`、`outbound-webhook.test`、`settings.update`、`skill.create`、`skill.delete`、`skill.update`、`slot.bind`、`sso.create`、`sso.delete`、`sso.update`、`webhook-trigger.create`、`webhook-trigger.delete`、`webhook-trigger.fire`、`webhook-trigger.update`、`wecom-channel.create`、`wecom-channel.delete`、`wecom-channel.update`、`workflow.create`、`workflow.delete`、`workflow.run`、`workflow.run.cancel`、`workflow.run.decide`、`workflow.run.transfer`、`workflow.rollback`、`workflow.dry-run`、`workflow.update`、`channel.dingtalk.confirm`、`channel.dingtalk.inbound`、`channel.feishu.confirm`、`channel.feishu.inbound`、`im-channel.create`、`im-channel.update`、`im-channel.delete`、`org.unit.create`、`org.unit.update`、`org.unit.delete`、`org.unit.member.add`、`org.unit.member.remove`、`org.scim-token.create`、`org.scim-token.delete`、`org.policy.create`、`org.policy.update`、`org.policy.delete`、`org.policy.apply`、`scim.user.create`、`scim.user.update`、`scim.user.delete`、`scim.group.create`、`scim.group.update`、`scim.group.delete`、`eval.dataset.create`、`eval.dataset.update`、`eval.dataset.delete`、`eval.case.create`、`eval.case.update`、`eval.case.delete`、`eval.run.start`、`extension.draft.preview`、`extension.draft.install`、`skill.import`、`governance.agent.update`、`governance.agent.review`、`governance.change.create`、`governance.change.apply`、`governance.change.reject`、`eval.online.config`、`eval.online.scan`、`eval.experiment.create`、`eval.experiment.delete`、`eval.dataset.import`、`eval.annotation.create`、`eval.annotation.update`、`eval.annotation.claim`、`eval.annotation.delete`、`mcp-app.context.update`、`mcp-app.resource.refresh`、`mcp-app.resource.update`、`mcp-app.tool.call`、`ag-ui.run`、`agent-identity.ensure`、`agent-identity.rotate`、`agent-identity.revoke`、`agent-identity.policy.create`、`agent-identity.policy.update`、`agent-identity.policy.delete`、`agent-identity.auto-provision`、`agent-auth.decision`、`agent-auth.proposal.created`、`agent-auth.approved`、`agent-auth.denied`、`agent-auth.expired`、`agent-auth.cancelled`、`agent-auth.token.issued`、`agent-auth.token.consumed`、`oauth.token.exchange`、`a2a.message.send`、`a2a.message.stream`、`a2a.task.cancel`、`a2a.task.subscribe`、`a2a.remote.create`、`a2a.remote.update`、`a2a.remote.delete`、`a2a.remote.refresh`。

## 8. 错误与审计注意点

- 不记录请求体中的密码/令牌/密钥：`AuditRequestCachingFilter` 仅缓存 JSON（64KB 上限），`WebAuditSupport` 对敏感键统一替换 `******`（字符串截断 400、整体 JSON 截断 4000）。
- 审计写入失败只打 warn，不影响业务请求；创建类接口可通过请求属性 `plugento.audit.targetId` 指定目标 ID（`run.start`、`run.regenerate` 已使用）。
- OTLP 端点 `/v1/traces` 与 `/api/v1/**` 的认证机制独立；生产通过 nginx 将 `/v1/traces` 反代到后端。
- 外部 Agent 的 `secretEnv` 在审计请求体中被 `WebAuditSupport` 脱敏，响应只含 `secretKeys`；`command`/`env` 属于管理员配置的可信运行参数。

## 9. 契约冻结与弃用政策（0.0.1，ADR-0067）

> 可执行操作手册与弃用台账见 [deprecation-policy.md](deprecation-policy.md)（标注格式、兼容窗口、PR 自查与移除检查清单）；以下为摘要。

- **冻结面**：`/api/v1/**` 路径/方法/请求响应字段与错误体、统一分页形状、SSE 事件名与 payload、MCP `/api/v1/mcp` 方法/工具/令牌前缀、插件 manifest/槽位/插件 SDK 公共 API、数据表/迁移规则、环境变量名与平台设置白名单、审计动作名。
- **兼容变更**：新增可选请求字段（缺省旧行为）、新增响应字段/端点/可选 SSE 事件、新增默认关闭的设置 key、新增列/表/索引——可直接在版本内发布，同提交更新本规格与测试。
- **破坏性变更**：重命名/删除字段、端点、事件、表列或修改字段语义/默认行为/权限边界，必须先新增 ADR，并在本规格标注 `Deprecated since 0.0.x，替代方案 X，计划移除版本 Y`，保留至少一个 minor 版本的弃用窗口（安全或数据正确性紧急修复可缩短并在 ADR 说明）。
- **实验性功能**：默认关闭的功能（`features.intent`、`features.code-sandbox` 等）可在 minor 版本调整行为，但需在规格与发布说明标注，且不得影响未开启该功能的环境。
- **版本规则**：补丁版本仅兼容修复；minor 可含兼容新功能；破坏性变更至少提升 minor 并附 ADR/弃用记录/迁移说明；`1.0.0` 表示契约稳定承诺。
- **发布检查表**：见 [testing-and-delivery.md](../operations/testing-and-delivery.md)「0.0.1 正式版发布检查表」与 [release-checklist-0.0.1.md](../operations/release-checklist-0.0.1.md)。

## 10. 对外 OpenAPI 与 CLI（rc.5，#116 / ADR-0067）

- **OpenAPI**：稳定对外子集见 `spec/api/openapi.yaml`（OpenAPI 3.0.3：`/api/v1/auth/*`、`/api/v1/agents`、`/api/v1/sessions/**`、`/api/v1/runs/**` 含 SSE `/events`、`/api/v1/knowledge/bases`、`/api/v1/pats/**`、`/api/v1/oauth/token`、`/api/v1/workflow-templates`、`/api/v1/workflow-approvals/**`、`/api/v1/public/embed/**`（免登录，嵌入端点按 allowedOrigins 校验 Origin）；认证为 PAT Bearer `pat_...`、OAuth2 应用 Bearer `oat_...`、应用级 API Key `X-API-Key: pak_...` 或 `plugento_session` Cookie；错误体 `{"error":"..."}`）。
- **CLI**：`scripts/cli/plugento-cli.mjs`（零依赖 Node 18+，PAT 鉴权）：环境变量 `PLUGENTO_URL`（实例地址）、`PLUGENTO_TOKEN`（PAT；`pats` 管理命令使用 `PLUGENTO_COOKIE` 浏览器会话）。命令：`agents` 列出可用 Agent、`chat <agentId> <message...>` 新建会话 → 发起 Run → 消费 SSE（`message.delta`/`tool.*`/`notice`/`error`/`run.finished`）并输出最终回复（`--json` 输出逐帧事件）、`run-status <runId>`、`cancel <runId>`、`pats list|create|revoke`。自测：`node --test scripts/cli/plugento-cli.test.mjs`（本地 mock HTTP，不访问真实环境）。

## 11. 应用包导出/导入（rc.5，#116，ADR-0082）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/admin/app-packages/{agentProfileId}/export` | ADMIN | 导出可移植应用包 `{format:"plugento.app-package",version:1,exportedAt,agent:{sourceId,name,description,systemPrompt,icon,avatar,category,skillKeys,runtimeKind,pluginKeys,knowledgeBaseKeys,promptVariables,promptTemplate:{key,name,description,category,tags,content,variables}?},workflows:[{name,description,enabled,steps:[StepInput]}],skills?:[{key,name,description,promptMd,enabled}],knowledgeBases?:[{key,name,description}],signatureAlg?,signature?}`；提示词模板导出实际生效版本内容；仅包含所有 Agent 步骤都引用该 Agent 的工作流（Agent 步骤 `agentProfileId` 与审批 `approverUserIds` 置空）；`skills` 仅含工作区自定义技能定义（插件/内置技能不随包）；`knowledgeBases` 在 `features.knowledge` 启用时按 `knowledgeBaseKeys` 带出；配置 `PLUGENTO_APP_PACKAGE_SIGNING_KEY` 时写入 `signatureAlg:"HMAC-SHA256"` 与对规范化 JSON 的 HMAC-SHA256 十六进制 `signature`；不包含模型/配额/文档/密钥；审计 `app-package.export` |
| POST | `/api/v1/admin/app-packages/import` | ADMIN | 导入应用包（body 同导出结构，旧包缺省新字段仍兼容）：`format`/`version=1`/`agent.name` 校验；带 `signature` 时须配置 `PLUGENTO_APP_PACKAGE_SIGNING_KEY`（未配置 400 明确提示；算法/签名不符 400 `应用包签名校验失败`），未签名包不校验；模板按 `key` 复用或新建（创建即发布）并绑定（`promptVersionNo=null`）；`skills` 按 key 复用或新建自定义技能；`knowledgeBases` 需 `features.knowledge` 启用（否则 400）并按 key 复用或新建知识库；新建 Agent（`modelProfileId=null`、`isDefault=false`、`enabled=true`）；工作流逐个新建并把 Agent 步骤重映射到新 Agent（审批人清空、保留审批模式/超时与 Agent 步骤超时/重试）；含工作流时要求 `features.workflow` 启用（否则 400）；失败尽力补偿删除本次创建项；返回 `{agent,promptTemplateId,promptTemplateCreated,workflowIds,createdSkillKeys,createdKnowledgeBaseKeys}`；审计 `app-package.import`（changes 记录 signed/signatureVerified 与新建项） |

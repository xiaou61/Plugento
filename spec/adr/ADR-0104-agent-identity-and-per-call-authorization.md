# ADR-0104 · Agent 身份与按次授权（工作负载密钥 / JWKS / HTTP Message Signatures / OAuth Token Exchange / 按次授权提案）

- 状态：Accepted（0.0.2-rc.2 已实现）
- 日期：2026-12-31
- 相关：[operations/security-and-config.md](../operations/security-and-config.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[api/api.md](../api/api.md)、[architecture/data-model.md](../architecture/data-model.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0085](ADR-0085-open-platform-oauth-embed-and-signing.md)、[ADR-0068](ADR-0068-personal-access-tokens.md)、[ADR-0092](ADR-0092-security-guardrails-and-dlp.md)

## 背景

rc.1 已有 OIDC/企微 SSO、PAT、OAuth2 应用（client_credentials）、应用级 API Key、OBO 用户令牌透传与 ACL，但身份主体始终是「用户 / 应用」：Agent 本身没有密码学身份，出站调用无法证明「这是哪个 Agent 在代表谁调用什么工具」；敏感工具调用只有布尔式「同意/拒绝」确认，缺少「操作 + 参数摘要」提案与一次性授权令牌；委托关系（人 → 会话 → Agent → 工具）也没有统一落审计与 Trace。

2026 年前沿方向中的 AAuth（OpenID Foundation Agent Auth WG，`draft-hardt-oauth-aauth-protocol`）主张「每个 HTTP 客户端（Agent）拥有自己的密钥身份、签名请求、按次授权（R3）」，但标准仍在 Internet-Draft 阶段。本期以 **OAuth Token Exchange（RFC 8693）为主、AAuth 草案兼容为可选**，首版服务内置工具调用与 MCP 网关出站，外部资源不支持时自动回退现有认证；默认全部关闭，不改变既有行为。

## 决策

1. **数据模型（迁移 `V20270114000000__agent_identity.sql`，MySQL / PostgreSQL 同名同版本）**：
   - `agent_identities`：`id, workspace_id, subject_type(AGENT/EXTERNAL_TOOL), subject_id, subject_name, kid(唯一), algorithm(ES256), public_key_jwk(TEXT), private_key_enc(TEXT), status(ACTIVE/RETIRED/REVOKED), created_at, rotated_at, retired_at, last_used_at`；索引 `(workspace_id, subject_type, subject_id, status)`。私钥为 SecretBox 密文（`enc:v1:`），公钥为 JWK（`kty=EC, crv=P-256, x/y, kid, use=sig, alg=ES256`）。
   - `agent_auth_policies`：`id, workspace_id, name, tool_pattern, agent_profile_id(0=所有 Agent), enabled, created_by, created_at, updated_at`；索引 `(workspace_id)`。`tool_pattern` 为精确工具名或 `*` 通配（仅允许字母、数字、下划线、点、冒号、短横线与 `*`，至少含一个非 `*` 字符）。
   - `agent_auth_proposals`：`id, workspace_id, run_id, session_id, step_id, agent_profile_id, user_id(Run 发起人), tool_name, operation_summary, arguments_hash(SHA-256), arguments_summary(脱敏摘要), status(PENDING/APPROVED/DENIED/EXPIRED/CONSUMED/CANCELLED), delegation_json, token_hash(唯一哈希，NULL 表示未签发), token_prefix, token_expires_at, decided_by, decided_at, consumed_at, expires_at, created_at`；索引 `(workspace_id, created_at)`、`(run_id, step_id)`。
   - `oauth_access_tokens` 新增 `delegation_json`（Token Exchange 委托记录，普通 client_credentials 为 NULL）。
2. **工作负载身份与 JWKS**：
   - 为每个 Agent（`subject_type=AGENT`，`subject_id=agent_profiles.id`）或外部工具（`EXTERNAL_TOOL`，以 `subject_name` 区分）生成 ES256（ECDSA P-256 + SHA-256）密钥对；`kid = "agk_" + sha256(公钥 SPKI) 前 24 位`；签发/轮换/撤销写审计（仅 `kid/status/subject`，绝不含私钥）。
   - 公开端点（非 `/api/v1`，免登录、`Cache-Control: max-age=300, public`）：`GET /.well-known/agent-jwks.json`（`{keys:[JWK...]}`，发布全部 `ACTIVE` + `retired_at` 在保留期内的 `RETIRED`；`REVOKED` 永不发布）与 `GET /.well-known/agent-identity.json`（`issuer, jwksUri, tokenEndpoint, tokenExchangeGrantType, supportedSigningAlgs, coveredComponents, signatureTag, delegationHeader, aauthCompatSupported, aauthDraftName, tokenTypes`）。
   - 密钥轮换：旧密钥标记 `RETIRED`（`retired_at/rotated_at=now`），新密钥 `ACTIVE`；保留期由部署级 `plugento.agent-identity.key-retention-days`（`PLUGENTO_AGENT_IDENTITY_KEY_RETENTION_DAYS`，默认 30，范围 1~90）控制，供外部资源平滑切换验签；撤销即 `REVOKED` 并从 JWKS 移除。撤销后的身份不允许再轮换，需重新生成。
3. **HTTP Message Signatures（RFC 9421）出站签名**：
   - `HttpMessageSignatures`（kernel，纯 JDK）实现最小可用子集：`ES256`（IEEE P1363 64 字节签名，JWS/RFC 9421 一致）、`Content-Digest: sha-256=:base64:`（RFC 9530）、`Signature-Input: sig1=("@method" "@target-uri" "content-digest" "agent-delegation" "content-type");created=<秒>;keyid="<kid>";alg="ES256";tag="plugento-agent-identity"`、`Signature: sig1=:base64:`、`Agent-Identity: <kid>`；同时提供 `verify`（按 `Signature-Input` 重建签名基并用公钥验签）与 JWK ↔ 公钥转换。
   - 出站接入点：`HttpMcpGatewayClient.callTool`（MCP 网关 `/v1/mcp/tools/call`）。开启 `agentIdentity.signOutbound` 且调用上下文绑定 Agent 时，附加 `Content-Digest / Signature-Input / Signature / Agent-Identity / Agent-Delegation`（无填充 base64url JSON：`{human:{userId}, session:{sessionId}, agent:{agentProfileId}, tool:{serverRef,name}, runId, toolCallId, issuedAt}`），并保留原有 `Authorization: Bearer <网关内部 Token>`；首次签名时按需生成 Agent 身份（不走 `AuditChanges`，直接写 `agent-identity.auto-provision` 审计）。签名失败/无身份/开关关闭时 `signOutbound` 返回 null，调用方**自动回退现有 Bearer 认证且不附加未签名的委托链头**。
4. **OAuth Token Exchange（RFC 8693，主路径）与 AAuth 草案兼容（可选，默认关闭）**：
   - `POST /api/v1/oauth/token` 新增 `grant_type=urn:ietf:params:oauth:grant-type:token-exchange`，沿用客户端认证（`client_id/client_secret` 或 Basic），`subject_token` 仅接受现有 `oat_` access token（`subject_token_type` 为空或 `urn:ietf:params:oauth:token-type:access_token`），且与客户端同工作区；`scope` 取「客户端 scope ∩ subject scope ∩ 请求 scope」收窄（越界 400）；返回 `{access_token(新 oat_), issued_token_type, token_type:"Bearer", expires_in:3600, scope}`，响应头 `no-store`；委托信息（grantType / subjectUserId / subjectTokenId / actor / audience / scopes）写入 `oauth_access_tokens.delegation_json` 并记 `oauth.token.exchange` 审计（不含令牌明文）。
   - **AAuth 兼容为可选项**：仅当工作区设置 `agentIdentity.aauthCompat=true` 时接受 `actor_token`（`actor_token_type` 为 `urn:ietf:params:oauth:token-type:jwt` 或 `urn:aauth:token-type:agent_token`）——由 Agent 工作负载身份私钥签发的紧凑 JWS `agent_token`（header `{alg:"ES256", typ:"agent_token+jwt", kid}`；payload `iss, sub:"agent:<agentId>", aud, iat, exp, jti, workspace_id, agent_id`），校验签名/状态/有效期/受众/工作区一致；响应额外附带 `agent_token` 与 `agent_token_type`；`requested_token_type` 为 JWT/agent_token 时直接签发 `agent_token` 作为 `access_token`。未开启时携带 `actor_token` 返回 400。AAuth 草案**不是硬依赖**：标准 RFC 8693 流程无需该开关即可用。
   - `AgentTokenJwt`（kernel，纯 JDK）负责 `agent_token` 编解码；`AgentIdentityService.issueAgentToken / verifyAgentToken` 提供签发与校验。
5. **按次授权（提案 → 确认 → 一次性令牌 → 消费）**：
   - 平台设置新增 `agentIdentity` 分组（默认全部关闭）：`agentIdentity.signOutbound`（bool，默认 false）、`agentIdentity.perCallEnabled`（bool，默认 false）、`agentIdentity.proposalTimeoutSeconds`（int，60~540，默认 300）、`agentIdentity.aauthCompat`（bool，默认 false）。
   - 命中判定：`requiresPerCall(workspaceId, agentProfileId, toolName)` = 总开关开启且任一启用策略（`agent_profile_id=0` 或等于当前 Agent，`tool_pattern` glob 匹配）。策略/设置缓存 3 秒，策略 CRUD 立即失效。
   - 运行时（`ToolGatewayImpl.invoke`）：命中策略的工具调用**优先于**普通确认流程：创建提案（操作摘要 = `调用工具 <name>：<description>`；参数摘要 = JSON 对象敏感键（含 token/secret/password/key/credential/authorization/cookie/private/signature）打码为 `***`、字符串截断 120、整体截断 900，非 JSON 对象仅写占位文案；`arguments_hash = SHA-256(原始参数)`；`delegation_json` 为 人/会话/Agent/工具 + runId/traceId），登记 `ConfirmationGate` 等待项，发布 `confirmation.required` 事件（沿用既有通道，附加 `authorizationRequired:true, proposalId, operationSummary, argumentsSummary, argumentsHash, expiresAt, delegationJson`，`argumentsJson` 字段承载脱敏摘要而非原文），写 Trace 事件 `authorization.required`。
   - 确认入口双通道：工作台既有 `POST /api/v1/runs/{runId}/confirm`（`ChatService.confirmRun` 先调 `decideByRunStep` 落定提案再唤醒网关）与 IM 渠道（企业微信/钉钉/飞书确认卡同样走 `confirmRun`）；新增 `POST /api/v1/agent-authorizations/{id}/decision`（`{approve, reason?}`，经 `ChatApi.requireRunAccess(CONFIRM)` 校验，写 `@AuditAction agent-auth.decision`）。批准 → 提案 `APPROVED`（`decided_by/decided_at`）；拒绝 → `DENIED`；超时（`proposalTimeoutSeconds`）→ `EXPIRED`；Run 取消 → `CANCELLED`。
   - 一次性授权令牌：批准后由网关调用 `issueOneTimeToken` 生成 `aat_` + 64 位 hex（32 字节随机），仅存 `token_hash=SHA-256` 与 `token_prefix`（前 12 字符），`token_expires_at=now+120s`；网关随即 `consumeToken` 校验哈希一致、未消费、未过期并原子置 `CONSUMED`（`consumed_at`），只有消费成功才调用工具；重复消费/错误令牌/重复签发一律失败。令牌明文不进入接口响应、审计或 Trace（只记前缀）。
   - 审计：`agent-auth.proposal.created`、`agent-auth.approved`、`agent-auth.denied`、`agent-auth.expired`、`agent-auth.cancelled`、`agent-auth.token.issued`、`agent-auth.token.consumed`；Trace 事件：`authorization.required / authorization.decided / authorization.token.issued / authorization.token.consumed`，工具 span 属性含 `perCallAuthorization=true, proposalId, authorizationTokenPrefix, delegationHumanUserId/SessionId/AgentProfileId/Tool/delegationJson`。
6. **委托链（人 → 会话 → Agent → 工具）**：`GET /api/v1/runs/{runId}/delegation`（Run 可见成员可读）返回 `DelegationChainView{runId, workspaceId, sessionId, humanUserId, agentProfileId, agentName, identityKid, identityStatus, identitySubjectType, tools:[{stepId, toolName, status, proposalId, authorizationStatus, tokenPrefix, createdAt}]}`；管理端提案记录同步展示委托链文本。
7. **管理端与工作台**：
   - 管理端新增「Agent 身份」页（路由 `agent-identity`，运行治理分组）：工作负载身份列表（生成/轮换/撤销）、按次授权策略 CRUD、按次授权记录（状态筛选、参数摘要、委托链、一次性令牌前缀、决定/消费时间）；系统设置自动出现「Agent 身份与按次授权」分组（含图标）。
   - 工作台确认卡扩展为按次授权卡片：标题「按次授权确认：」，展示操作摘要、参数摘要、参数 SHA-256、委托链与截止时间，按钮「授权并执行 / 拒绝」仍调用 `/api/v1/runs/{runId}/confirm`；IM 渠道复用现有确认卡（展示脱敏后的参数摘要）。
   - REST 管理接口：`/api/v1/admin/agent-identities`（`GET` 分页、`POST` 生成、`POST /{id}/rotate`、`POST /{id}/revoke`）、`/policies`（`GET/POST/PUT/DELETE`）、`/proposals`（`GET` 分页，`status/runId` 筛选）、`/delegations?runId=`；写接口审计动作 `agent-identity.ensure/rotate/revoke`、`agent-identity.policy.create/update/delete`。

## 后果（正面 / 代价 / 约束）

- 正面：Agent 拥有一等的密钥身份与可公开校验的 JWKS；出站 MCP 网关请求可签名并携带可审计委托链；Token Exchange（RFC 8693）作为标准主路径落地，AAuth 草案以可选 `agent_token` 兼容而不形成硬依赖；敏感工具调用具备「操作 + 参数摘要」提案、人工确认、一次性令牌签发与单次消费闭环，工作台与 IM 双通道确认均可用；全部默认关闭，关闭时零行为。
- 代价：新增 3 张表与 `oauth_access_tokens.delegation_json`、双侧迁移；`ToolGatewayImpl`/`ChatService` 构造函数各新增一个依赖；`HttpMcpGatewayClient` 增加签名头构造与失败回退；新增 `AgentIdentityApi` 端口与 3 个 Controller。
- 约束：
  - 一次性令牌仅 120 秒有效且只能签发/消费一次；令牌明文只存在于网关调用内存中，不落库、不回显、不进审计/Trace。
  - 提案 `arguments_summary` 只保存脱敏摘要，完整参数仅在现有工具事件/执行链路使用；提案等待阻塞虚拟线程（与普通确认一致），超时自动拒绝。
  - 出站签名失败必须回退现有 Bearer 认证（不附加未签名的委托链头）；`agent_token` 仅在工作区开启 `agentIdentity.aauthCompat` 时被 Token Exchange 接受。
  - JWKS 发布 ACTIVE + 保留期内 RETIRED 公钥；撤销立即移除；多实例下按需生成身份存在极低概率并发重复生成（各自 ACTIVE，kid 唯一，依赖单实例部署承诺 ADR-0072）。
  - 不实现 AAuth 草案全部消息类型（person/resource/auth token 等），只做 `agent_token` + 按次授权 + 委托链兼容子集。

## 备选方案与否决原因

- **新开可选模块 `plugento-agent-identity`**：按次授权必须深度嵌入 `ToolGatewayImpl`/`ChatService`（内核热路径），签名服务被 `plugento-web` 的 MCP 网关客户端直接使用；直接放入 `kernel-api` + `kernel` + `web`，与 ADR-0092 安全护栏同构，不新增 Maven 模块。
- **把 AAuth 草案做成硬依赖/唯一协议**：草案仍在 Internet-Draft 阶段、无生态对端，否决；以 RFC 8693 Token Exchange 与 RFC 9421 HTTP Message Signatures 为稳定基础，AAuth 兼容以默认关闭的设置项承载。
- **引入第三方 JOSE/JWT 库（Nimbus 等）**：仅需 ES256 签名/JWK，JDK `KeyFactory`/`Signature` 足够；自实现 `EcJose`/`HttpMessageSignatures`/`AgentTokenJwt` 避免新增依赖，并附 RFC 9421 签名基格式与验签单测。
- **一次性令牌直接用 JWT 无状态校验**：无法做到真正的单次消费与吊销语义；采用库内哈希 + 状态机 `APPROVED → CONSUMED` 原子更新，保证仅成功一次。
- **按次授权复用普通确认卡不落提案**：无法记录参数摘要、确认人、一次性令牌前缀与委托链，也不满足「提案 → 确认 → 一次性令牌」的可审计闭环；采用独立提案表但复用 `ConfirmationGate` 与 `confirmation.required` 事件，保证工作台/IM 既有确认链路无需改造即可兼容。

## 实现记录（0.0.2-rc.2）

- 迁移：`V20270114000000__agent_identity.sql`（MySQL / PostgreSQL）：`agent_identities`、`agent_auth_policies`、`agent_auth_proposals` 与 `oauth_access_tokens.delegation_json`。
- 内核：`kernel-api` 新增 `identity.AgentIdentityApi`、`McpGatewayCallRequest` 增加 `agentProfileId`；`kernel` 新增 `identity.{EcJose,HttpMessageSignatures,AgentTokenJwt}`、`application.AgentIdentityService`、持久化 `AgentIdentityMapper/Row`、`AgentAuthPolicyMapper/Row`、`AgentAuthProposalMapper/Row`；`PlatformSettingsService` 新增 `agentIdentity` 分组 4 项；`ToolGatewayImpl` 按次授权分支与 Trace 事件/属性；`ChatService.confirmRun` 落定提案；`GatewayMcpToolProvider` 透传 `agentProfileId`。
- 接口：`plugento-web` 新增 `AgentIdentityController`、`AgentAuthorizationController`、`AgentIdentityWellKnownController`；`OAuthClientService` / `OAuthTokenController` 支持 Token Exchange 与可选 `agent_token`；`HttpMcpGatewayClient` 出站签名与回退；`RunController` 增加 `GET /{runId}/delegation`；`application.yml` 新增 `plugento.agent-identity.issuer` 与 `key-retention-days`。
- 管理端/工作台：`frontend/apps/admin/src/features/agent-identity`（身份/策略/提案三标签页）与路由 `agent-identity`；系统设置分组图标；工作台 `PendingConfirmation` 扩展与按次授权确认卡。
- 测试：`HttpMessageSignaturesTest`、`AgentTokenJwtTest`、`AgentIdentityServiceTest`、`ToolGatewayImplTest`（按次授权批准/拒绝）、`HttpMcpGatewayClientTest`（签名头与回退）、`AgentIdentityIntegrationTest`（身份生命周期/JWKS/轮换/撤销、按次授权批准与拒绝及委托链/审计/Trace、Token Exchange 与 AAuth 兼容）；`AgentIdentityIntegrationTest` 依赖共享测试库，随 PR CI 运行。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/identity/HttpMessageSignatures.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/identity/AgentTokenJwt.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentIdentityService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/{AgentIdentityController,AgentAuthorizationController,AgentIdentityWellKnownController,OAuthClientService,HttpMcpGatewayClient}.java`
- `frontend/apps/admin/src/features/agent-identity/`
- `frontend/apps/web/src/features/chat/{MessageList.tsx,useChatSession.ts}`
- RFC 8693 OAuth 2.0 Token Exchange；RFC 9421 HTTP Message Signatures；RFC 9530 Digest Fields；AAuth 草案 `draft-hardt-oauth-aauth-protocol`（可选兼容）

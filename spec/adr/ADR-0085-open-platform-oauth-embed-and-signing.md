# ADR-0085 · 开放平台：OAuth2 应用、应用级 API Key、网页嵌入与应用包签名

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[security-and-config](../operations/security-and-config.md)、[ux](../frontend/ux.md)、[ADR-0068](ADR-0068-personal-access-tokens.md)、[ADR-0082](ADR-0082-app-package-export-import.md)

## 背景

主题 #116「开放平台与应用发布」已落地个人访问令牌（PAT，ADR-0068）与应用包导出/导入（ADR-0082）。剩余能力需要：
外部系统以应用（而非某个用户）身份按最小权限调用 API（client_credentials 的 OAuth2 应用、应用级 API Key）；
把 Agent 以聊天挂件形式嵌入第三方网页（Chat SDK / 网页嵌入）；
应用包携带技能定义与知识库绑定并支持 HMAC-SHA256 签名，防止发布包被篡改。

现有 PAT 只有 `read`/`write` 两档，不能按能力域授权，也不能代表应用而不是个人；应用包无签名与技能/知识库定义；没有公开的访客嵌入入口。以上能力均属于新增兼容面，不破坏既有 PAT/会话/应用包契约。

## 决策

### 1. 数据表与迁移（`V20270101020000__open_platform.sql`，5 张）

| 表 | 关键列 | 说明 |
| --- | --- | --- |
| `oauth_clients` | id, workspace_id, name, client_id(唯一), secret_prefix, secret_hash, scopes_json, enabled, created_by, last_used_at, created_at, updated_at | OAuth2 客户端；`client_id` 为 `plg_` + 24 位十六进制，`clientSecret` 为 `ocs_` + 64 位十六进制、库内只存 SHA-256 哈希与前 12 字符前缀，明文仅创建时返回一次 |
| `oauth_access_tokens` | id, client_id, workspace_id, token_prefix, token_hash(唯一), scopes_json, expires_at, revoked_at, last_used_at, created_at | 访问令牌 `oat_` + 48 位十六进制，只存 SHA-256 哈希与前 12 字符前缀；固定 3600 秒有效；删除客户端时同步删除令牌（停用客户端即时拒绝） |
| `app_api_keys` | id, workspace_id, name, key_prefix, key_hash(唯一), agent_profile_id(可空), scopes_json, enabled, expires_at, last_used_at, created_by, created_at, updated_at | 应用级 API Key：`pak_` + 48 位十六进制、哈希存储与前缀；可选绑定单个 Agent；默认 365 天有效（1~3650） |
| `embed_apps` | id, workspace_id, name, public_key(唯一), agent_profile_id, title, allowed_origins_json, enabled, created_by, created_at, updated_at | 网页嵌入应用；`public_key` 为 `emb_` + 24 位十六进制（公开标识，非密钥）；`allowed_origins_json` 为空数组表示仅同源 |
| `embed_conversations` | id, embed_app_id, visitor_id, workspace_id, session_id, created_at, updated_at；唯一键 `(embed_app_id, visitor_id)` | 匿名访客到复用会话的映射（访客隔离） |

表归属 `plugento-web`（该模块首次持久化，新增 `OpenPlatformConfiguration` `@MapperScan`）；迁移仍统一放在 `plugento-app` 的 Flyway 目录。

### 2. Scope 模型与凭证鉴权（`AuthFilter` + `OpenPlatformScopes`）

- 允许的 scope：`chat`、`sessions`、`workflows`、`knowledge`；`admin` 永不授予普通客户端（创建/修改/换 token 时声明 `admin` 或未知值返回 400）；默认最小 scope `["chat"]`。
- 路径授权（任一命中即可，未命中映射的 `/api/v1/**` 路径一律按 `admin` 拒绝）：
  - 免 scope（仍须凭证有效）：`GET /api/v1/auth/me`、`GET /api/v1/capabilities`；
  - `chat`：`/api/v1/agents/**`（Agent 目录）、`/api/v1/runs/**`、`/api/v1/skills`、`/api/v1/files/**`；
  - `chat` 或 `sessions`：`/api/v1/sessions/**`；
  - `workflows`：`/api/v1/admin/workflows/**`、`/api/v1/admin/workflow-runs/**`、`/api/v1/workflow-approvals/**`；
  - `knowledge`：`/api/v1/knowledge/**`、`/api/v1/memory/**`、`/api/v1/admin/knowledge-bases/**`、`/api/v1/admin/knowledge-embedding/**`、`/api/v1/admin/knowledge-api-tokens/**`；
  - 其余（含 `/api/v1/admin/**` 中非上述路径、`/api/v1/pats`、扩展/模型/成员/ACL/组织/评测/应用包/开放平台管理接口）→ 仅 `admin`，凭证请求返回 403 `访问凭证缺少所需权限范围：admin`。
- 服务身份：沿用 PAT 的 `AuthenticatedUser(userId, workspaceId, role)` 构造方式，绑定到凭证创建者（`created_by`）的当前成员身份；每次鉴权校验创建者仍为工作区 `ACTIVE` 成员并实时取其角色（客户端创建者被移除/停用后凭证立即失效）。管理端路径仍按角色校验 `ADMIN`（`workflows` scope 命中工作流路径后，若创建者为 MEMBER 仍会被管理员路径校验拒绝）。
- `AuthFilter` 读取顺序：`X-API-Key` 头（`pak_...`）优先，否则 Cookie/`Authorization: Bearer`；Bearer 以 `pat_`（PAT，read/write 语义不变）、`oat_`（OAuth 访问令牌）、`pak_`（API Key）前缀分流，其余走不透明会话。OAuth 令牌与 API Key 的 scope 校验彼此一致；PAT 行为不变。
- API Key 绑定 `agentProfileId` 时：`POST /api/v1/sessions` 未指定 Agent 会自动绑定该 Agent，指定其他 Agent 返回 403；对该绑定 Agent 会话发起 Run / 重新生成时校验会话所属 Agent，不匹配返回 403 `该 API Key 仅可访问绑定的 Agent`（读接口不额外过滤）。
- 令牌/密钥明文不在日志、审计与响应（除创建/签发当次）中出现；审计 `WebAuditSupport` 已对 `secret/clientSecret/apiKey` 等键脱敏。

### 3. 接口与审计

- 管理端（仅 ADMIN，`/api/v1/admin` 路径）：
  - `GET/POST /api/v1/admin/oauth-clients`（分页列表 / 创建）、`PATCH/DELETE /api/v1/admin/oauth-clients/{id}`（改名、scope、启停 / 删除并删除令牌）；审计 `oauth-client.create/update/delete`；创建响应 `{client, clientSecret}`，列表只含 `secretPrefix`。
  - `GET/POST /api/v1/admin/api-keys`、`PATCH/DELETE /api/v1/admin/api-keys/{id}`；`PATCH` 中 `agentProfileId=0` 清除绑定、`null` 保持不变；审计 `api-key.create/update/delete`；创建响应 `{key, apiKey}`。
  - `GET/POST /api/v1/admin/embed-apps`、`PATCH/DELETE /api/v1/admin/embed-apps/{id}`；审计 `embed-app.create/update/delete`。
- 令牌端点（公开，AuthFilter 白名单且不受 CSRF 同源校验限制）：
  - `POST /api/v1/oauth/token`：支持 `application/json` 与 `application/x-www-form-urlencoded`（及 `Authorization: Basic` 客户端认证）；`grant_type=client_credentials`，可选 `scope`（空格分隔，必须是客户端 scope 子集，非法/越界 400）；返回 `{access_token, token_type:"Bearer", expires_in:3600, scope}`，响应头 `Cache-Control: no-store`；客户端凭证错误 401；无审计注解（无登录主体），不记录明文 secret/token。
- 公开嵌入端点（免登录，AuthFilter 白名单）：`GET /api/v1/public/embed/{publicKey}/config|widget.js|page`、`POST /api/v1/public/embed/{publicKey}/messages`（另提供 OPTIONS 预检响应，返回 CORS 头）。
  - 来源校验：`Origin` 头存在时必须是同源（authority 与请求 Host/X-Forwarded-Host 一致）或精确命中 `allowedOrigins`，否则 403；无 `Origin` 时若带 `Referer` 则按 Referer 来源校验；均无视为同源/直连放行。`allowedOrigins` 为空时仅同源。
  - `widget.js`：手写无依赖脚本，渲染右下角悬浮按钮 + iframe（打开 `/page`），标题/尺寸来自服务端配置；`page`：自包含 HTML/JS 聊天页（无外部依赖，`textContent` 渲染防注入，CSP `default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors *`）。
  - `messages` 请求 `{visitorId?, message}`：`message` 1~4000 字符；`visitorId` 缺省生成（`v_` + 16 位十六进制），提供时须匹配 `^[A-Za-z0-9_-]{8,64}$`；请求体上限 64KB。以嵌入应用创建者身份通过 `ChatApi.createSession`/`startRun` 为访客创建/复用会话（标题 `网页嵌入：<name>`，Agent 为绑定 Agent），返回 `{reply, status, visitorId}`；同一 `(embed_app_id, visitor_id)` 按条带锁串行，非 COMPLETED 时轮询运行至终态（最多 60 秒），仅取该 Run 的 ASSISTANT 消息作为回复。
  - 限流：单实例内存固定窗口，按 `(embedAppId, visitorId)` 每访客每分钟 30 条，超限 429；未知/停用 `publicKey` 统一 404；停用/删除应用同步清理访客会话映射（删除时尽力删除对应会话）。
  - 访客消息只落在该会话的 `messages` 与嵌入映射表中，不写审计/管理端敏感配置；匿名访客无法枚举或访问其他 visitorId 的会话。

### 4. 应用包增强与签名（扩展 ADR-0082，不提升 `version`）

- 应用包新增可选字段：`skills: [{key,name,description,promptMd,enabled}]`（仅工作区自定义技能，按 Agent `skillKeys` 匹配；内置/插件技能不随包，引用 key 保留在 `agent.skillKeys`）与 `knowledgeBases: [{key,name,description}]`（`features.knowledge` 启用且模块可用时按 Agent `knowledgeBaseKeys` 带出，未知 key 以 key 作为名称占位）；`signatureAlg`、`signature`。
- 导入：`skills` 按 key 复用已有（含插件技能）或新建自定义技能；`knowledgeBases` 要求知识库模块启用（否则 400），按 key 复用已有知识库或新建（enabled=true）；失败补偿删除本次新建的工作流、Agent、提示词模板、技能与知识库。旧包（无新字段）保持兼容可直接导入，缺省字段按空处理。`ImportResult` 增加 `createdSkillKeys`、`createdKnowledgeBaseKeys`（旧字段不变）。
- 签名：可选环境变量 `PLUGENTO_APP_PACKAGE_SIGNING_KEY`（配置项 `plugento.open-platform.app-package-signing-key`）。配置后导出对规范化 JSON 计算 HMAC-SHA256 十六进制签名并写入 `signature` 与 `signatureAlg: "HMAC-SHA256"`；规范化规则：平台 JSON 序列化后递归按对象键字典序排序、数组保序、无空白、顶层忽略 `signature`/`signatureAlg`。导入带签名包时：未配置密钥返回 400 并明确提示 `PLUGENTO_APP_PACKAGE_SIGNING_KEY` 未配置；已配置则按常量时间比较校验，算法不符或签名不符返回 400 `应用包签名校验失败`。未签名旧包始终允许导入（不强制签名）。审计 `app-package.import` 的 `changes_json` 记录 `signed/signatureVerified` 与新建项，不记录签名密钥。

### 5. 管理端 UI

「企业接入」页（`AccessPage`）新增 `OpenPlatformSection` 三个区块：OAuth 应用、应用级 API Key、网页嵌入应用，沿用 `ListPanel` + `ModalForm` + `Table` 风格，支持列表、新建/编辑、启停开关、删除；创建后弹窗一次性展示 `clientSecret` / `apiKey` / 嵌入脚本与 Public Key 并可复制。嵌入应用行内可再次查看嵌入脚本与独立页面地址。另提供静态示例页 `docs/embed-example.html`。

### 6. 本期不包含

OAuth2 Authorization Code / PKCE / refresh_token / token introspection / revocation 端点、按用户授权的第三方应用（仅 client_credentials 应用身份）；应用级 API Key 的细粒度自定义角色或按路径白名单；嵌入式聊天的语音/文件上传/流式输出/多 Agent 切换；应用包跨版本迁移器与密钥轮换工具；把 OAuth 端点加入 `spec/api/openapi.yaml` 对外稳定子集。

## 后果

- 正面：外部系统可用应用身份 + 最小能力域调用 API；嵌入脚本零依赖即可挂到任意网页；应用包可携带技能与知识库绑定，并可用共享密钥 HMAC 校验来源与完整性；全部为新增接口/表/环境变量，不影响既有会话、PAT 与旧应用包。
- 代价：嵌入对话同步等待 Run 完成（工具确认类 Agent 可能阻塞到确认超时，建议嵌入 Agent 使用免确认工具或只读能力）；限流与访客会话串行锁为单实例内存态（符合 0.0.1 单实例部署承诺，ADR-0072）；`oauth_access_tokens` 目前不自动清理过期行（与 PAT 一致，删除客户端时清理）。
- 约束：OAuth/API Key 凭证不能访问开放平台自身管理接口；`admin` scope 不可分配；`PLUGENTO_APP_PACKAGE_SIGNING_KEY` 未配置时带签名包一律拒绝导入（不能静默忽略签名）。

## 备选方案与否决原因

- 让 OAuth 客户端携带用户身份（Authorization Code）：需要登录跳转与用户授权页，0.0.1 无此需求；client_credentials 已满足服务端集成。
- 把 admin scope 作为可分配 scope：最小权限原则下管理面（含开放平台自身）不应由外部应用凭证管理。
- 应用包签名使用非对称签名（Ed25519/RSA）：需要密钥对管理与分发，0.0.1 仅需共享密钥防篡改/确认来源；HMAC-SHA256 与出站 Webhook 签名一致且复用 `Utils.hmacSha256Hex`。
- 嵌入访客使用独立系统用户：需要新增系统账号/角色与 ACL 语义；沿用应用创建者身份 + 会话隔离即可满足访客隔离，且管理端可见会话便于审计。

## 参考

- [ADR-0068 个人访问令牌](ADR-0068-personal-access-tokens.md)
- [ADR-0082 应用包导出/导入](ADR-0082-app-package-export-import.md)
- [ADR-0072 部署拓扑（单实例）](ADR-0072-deployment-topology-single-instance.md)
- [api.md](../api/api.md)、[data-model.md](../architecture/data-model.md)、[security-and-config.md](../operations/security-and-config.md)

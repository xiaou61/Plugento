# ADR-0068 · 个人访问令牌（PAT）：开放平台 API 调用凭证

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-29
- 相关：[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[data-model](../architecture/data-model.md)、[ADR-0017](ADR-0017-opaque-session-cookie-auth.md)、[ADR-0067](ADR-0067-contract-freeze-and-deprecation-policy.md)

## 背景

开放平台主题（#116）需要让外部系统（CLI、脚本、第三方集成）以用户身份调用 `/api/v1/**`。现有认证只有浏览器 HttpOnly Cookie 会话（或同一不透明会话令牌的 Bearer 兼容），会话令牌无法限制只读/写入范围、没有独立有效期与吊销列表，也不适合发放给外部工具；知识库访问令牌（`pkb_`）仅面向知识库 MCP 端点，不能作为通用 API 凭证。

## 决策

### 1. 令牌格式与存储

- 令牌格式 `pat_` + 48 位十六进制（24 字节随机）；库内只存 SHA-256 哈希（唯一键）与前 12 字符前缀（`token_prefix`），明文仅在创建响应返回一次。
- 新表 `personal_access_tokens`：`id, workspace_id, user_id, name, token_prefix, token_hash(唯一), scopes_json, enabled, expires_at, last_used_at, created_at`；索引 `(workspace_id, user_id, created_at)`。
- 名称 1~100 字符；`scopes` 仅允许 `read` / `write`（默认 `["read"]`；包含 `write` 时自动补齐 `read`）；`expiresInDays` 1~3650，默认 90 天；`expires_at` 过期即拒绝。
- 成员被移除时同步删除其 PAT；`last_used_at` 每次鉴权更新（记录最近使用时间）。

### 2. 鉴权与权限边界

- `AuthFilter` 读取 Cookie / `Authorization: Bearer`：令牌以 `pat_` 开头时走 `PersonalAccessTokenApi.authenticate`，否则仍按原不透明会话令牌调用 `AccountApi.authenticate`（Cookie 优先，行为不变）。
- PAT 鉴权校验：哈希存在、`enabled=true`、未过期、所属用户 `ACTIVE`、仍属于令牌所在工作区；通过后返回令牌所属用户的 `AuthenticatedUser`（角色继承用户成员角色）与 scopes。
- scope 校验：安全方法（GET/HEAD/OPTIONS）需要 `read`（或 `write`），写方法需要 `write`；缺失返回 403 `{"error":"访问令牌缺少所需权限范围：<scope>"}`。管理员路径仍按用户角色校验 `ADMIN`（MEMBER 的 PAT 访问管理端返回 403 `需要管理员权限`）。
- PAT 不能调用 `/api/v1/pats` 管理接口（返回 403 `个人访问令牌不能管理访问令牌`），避免泄露令牌自行续期/扩散；令牌管理必须使用浏览器会话。
- 无效/过期/已吊销 PAT 返回 401（`访问令牌无效` / `访问令牌已过期` / `访问令牌已失效`）。

### 3. 管理接口与审计

- `GET /api/v1/pats`：当前登录用户自己的令牌列表（只含前缀、scopes、有效期、最近使用时间，不含明文/哈希）。
- `POST /api/v1/pats`：`{name, scopes?, expiresInDays?}` → `{id,name,tokenPrefix,token(仅一次),scopes,expiresAt,createdAt}`；审计 `pat.create`。
- `DELETE /api/v1/pats/{id}`：吊销本人令牌（ADMIN 可吊销本工作区任意令牌），返回 204；审计 `pat.revoke`。
- 审计与日志不记录令牌明文；服务层 `AuditChanges` 只记 id/name/prefix/scopes/expiresAt。

### 4. 本期不包含

OAuth2 应用、OpenAPI 文档与 CLI/SDK、出站 Webhook、应用包导出/导入、Chat SDK/网页嵌入仍留在 #116 后续推进。

## 后果

- 正面：外部系统可用最小权限（read/write）与独立有效期调用 `/api/v1/**`，可按用户吊销；PAT 继承用户角色与会话隔离/ACL/审计规则，无需改动业务接口。
- 代价：PAT 鉴权每次请求多一次哈希查询与 `last_used_at` 更新；PAT 写权限等同用户本人写权限，需妥善保管；管理接口暂仅支持本人（ADMIN 可吊销本工作区令牌，列表仅本人）。
- 约束：PAT 不能调用 `/api/v1/pats`；成员移除时 PAT 一并清理；scope 仅支持 read/write 两档，更细粒度 scope 留待 OAuth2 应用阶段。

## 备选方案与否决原因

- 复用浏览器会话令牌作为 API 凭证：无法限制只读/写入、无独立吊销列表与有效期，不适合发放给外部工具。
- 复用知识库访问令牌 `pkb_`：其作用域绑定知识库与 MCP 工具，不是通用用户身份凭证。
- 使用 JWT 自包含令牌：无法即时吊销，且与当前不透明会话体系不一致（ADR-0017）。

## 参考

- [ADR-0017 服务端不透明会话 Cookie 认证](ADR-0017-opaque-session-cookie-auth.md)
- [ADR-0067 契约冻结与弃用政策](ADR-0067-contract-freeze-and-deprecation-policy.md)
- [api.md](../api/api.md)

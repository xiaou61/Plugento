# ADR-0024 · 企业身份联合与企业微信双向渠道

- 状态：Accepted
- 日期：2026-12-22
- 相关：[api/api.md](../api/api.md)、[architecture/data-model.md](../architecture/data-model.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)

## 背景

rc.2「企业接入与触发」方向需要让企业成员用现有身份登录，并让企业微信成为 Agent 的可用交互渠道。既要支持通用 OIDC 身份提供方，也要支持企业微信自建应用网页授权；工作台还需在同一会话内完成工具写操作确认，不能只把确认链接丢回工作台。

## 决策

1. **账号与身份分离**：`sso_providers` 保存 OIDC/企业微信 provider（secret 用 `SecretBox` 加密只写不回显），`external_identities` 建外部身份到本地用户的唯一映射，`sso_login_states` 保存一次性 state（库内存哈希）与 PKCE verifier；首次登录可按 `autoProvision` 自动开通仅 `MEMBER` 成员，本地 `admin` 密码登录始终兜底。
2. **OIDC 与安全校验**：Authorization Code + PKCE(S256) 与 discovery；若令牌响应包含 `id_token`，按 `jwks_uri`（或配置 `jwksUri`）校验 RS256 签名及 `iss/aud/exp/nbf`，并与 userinfo subject 比对；未返回 `id_token` 时保持 token+userinfo 流程。
3. **企业微信双向渠道**：新增可选模块 `plugento-channel-wecom`，回调验签 + AES-256-CBC(PKCS#7) 解密 + CorpId 校验 + MsgId 去重；文本消息映射/自动开通成员并复用会话触发 Run，支持「新会话 / 取消 / 同意 / 拒绝」；互动确认使用 `template_card(button_interaction)`，按 `TaskId/EventKey` 回调，校验发起人、状态 CAS 幂等、超时自动拒绝（过期扫描器清理）；出站 access_token 内存缓存与失效重试。
4. **运行时开关**：模块 Bean 常驻，是否对外启用由平台设置 `features.wecom-channel` 控制（关闭时管理接口与回调 404，不删数据），与 `features.knowledge` 一致（见 ADR-0023）。
5. **触发统一**：Webhook、定时任务、企业微信渠道统一经 `kernel-api` 的 `TriggerDispatchApi` 派发 Run，不在各渠道重复实现会话 Run 入口。

## 后果

- 正面：企业可直接复用 OIDC/企业微信身份；企微内完成确认闭环，无需回工作台；密钥不回显；本地管理员兜底。
- 代价：真实 IdP/企业微信租户联调仍需单独环境验证；企业微信确认卡依赖真实回调 TLS/网络；会话映射与消息去重增加 4 张表。
- 约束：`SsoService` 只接受 admin 配置 provider；模块关闭只停用不改表数据；公开回调/Webhook 入口必须限流/校验签名且不记录 token 原文。

## 备选方案与否决原因

- **只做 OIDC，不做企业微信**：不满足企业微信作为首个 IM 渠道的方向，否决。
- **互动确认只发工作台链接**：用户体验割裂，且用户明确要求“复杂一点的”IM 内确认，否决。
- **直接把渠道塞进内核**：会引入企业微信加解密与回调协议依赖，违反微内核边界，改为可选模块 + `kernel-api` 端口。

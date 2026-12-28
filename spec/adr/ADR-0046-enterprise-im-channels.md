# ADR-0046 · 企业 IM 渠道扩展：钉钉与飞书机器人（文本确认 + 澄清编号问答）

- 状态：Accepted（2026-12-28 落地，目标版本 `0.0.1-rc.4`，默认关闭）
- 日期：2026-12-28
- 相关：[product/overview.md](../product/overview.md)、[architecture/overview.md](../architecture/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0024](ADR-0024-enterprise-sso-and-wecom-channel.md)

## 背景

rc.2 只落地了企业微信双向渠道（`plugento-channel-wecom`），R4-9 列为 rc.4 候选。企业客户常同时使用钉钉与飞书，第一版切片不做群聊与主动推送，只做单聊机器人：回调验签/解密 → 消息触发 Run → 文本确认（同意/拒绝）与澄清编号问答 → 结果回发。

## 决策

1. 新增可选模块 `plugento-channel-im`（仅依赖 `common`、`kernel-api`），`PlatformModule` 能力 `im-channel`、`featureKey=features.im-channel`（默认关闭），管理端「企业接入」页按能力显示钉钉/飞书渠道配置。
2. 渠道配置加密保存（`im_channels.secret_enc`）：钉钉保存 `signingSecret`，飞书保存 `appId`/`appSecret`/`verificationToken`/`encryptKey` 与可选 `apiBaseUrl`；接口只回显 `hasSecret` 与非敏感 `appId`/`apiBaseUrl`。
3. 回调公开端点：`POST /api/v1/channels/dingtalk/{channelKey}/callback`（header `timestamp`/`sign` 按 `timestamp+"\n"+signingSecret` 的 HmacSHA256 校验，`msgId` 去重，回复走回调携带的 `sessionWebhook`）；`POST /api/v1/channels/feishu/{channelKey}/callback`（支持 URL `challenge`、`verificationToken` 校验、`encryptKey` 的 AES-256-CBC 解密与 `X-Lark-Signature` 验签，`message_id` 去重，回复调用开放平台 `tenant_access_token` + 发消息接口）。
4. 复用现有会话/Run 端口与 `ExternalIdentityResolver`（providerKind=`dingtalk`/`feishu`，自动开通成员）：消息触发 `TriggerDispatchApi.startRun`，Run 事件中 `ask_user_question` 渲染为文本 + 编号（与企微同一格式），`confirmation.required` 建 `im_confirmations` 待确认行并发送文本「回复同意/拒绝」，回复「同意/拒绝」调用 `ChatApi.confirmRun`；后台扫描器按 `channels.confirmTimeoutSeconds` 超时自动拒绝并通知。
5. 运行极快完成时订阅可能错过 `message.done`，观察线程在订阅后兜底查询 Run 终态并回发最后一条助手消息。

## 后果

- 正面：钉钉/飞书单聊文本链路完整可用；密钥加密、去重、越权校验、超时拒绝、审计与企微口径一致；默认关闭不影响现有部署。
- 代价：无互动卡片（文本确认）；澄清待选项与过期扫描为单实例内存/定时器；群聊 @ 与主动推送留后续。
- 约束：群聊与多用户共享会话权限未在本期处理；真实平台联调仍需在渠道后台配置回调地址与密钥。

## 参考

- 实现：`backend/plugento-channel-im/`、`backend/plugento-web/.../ImChannelController.java`、`frontend/apps/admin/src/features/access/`
- 测试：`FeishuCryptoTest`、`ImChannelIntegrationTest`

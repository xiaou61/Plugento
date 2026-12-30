# 企业接入（SSO 与企业微信）

「组织管理 → 企业接入」用于把企业已有的身份系统和企业微信 / 钉钉 / 飞书应用接到 Plugento，并在 rc.5 起集中管理**开放平台**（OAuth2 应用、应用级 API Key、网页嵌入应用）。页面包含**身份提供方**、**企业微信渠道**（需开启企业微信双向渠道能力）、**钉钉 / 飞书渠道**（需开启钉钉/飞书渠道开关）、**组织治理与 SCIM**（需开启组织治理开关）以及**开放平台**区块。

## 1. 身份提供方（登录联合）

支持两种类型：

| 类型 | 用途 | 主要配置 |
| --- | --- | --- |
| OIDC | 对接企业统一身份（如 Keycloak、Azure AD、Okta 等标准 OIDC 提供方） | issuer、clientId、scopes、clientSecret |
| 企业微信 | 企业微信网页授权登录 | corpId、agentId、apiBase、authorizeEndpoint、corpSecret |

新增/编辑弹窗按类型切换字段，通用的还有：

- **名称**、**Provider Key**（唯一标识）
- **允许邮箱域名**：只放行指定企业邮箱域名的账号
- **自动开通成员**：首次登录时是否自动创建 `MEMBER` 账号
- **启用**：启用后登录页才会出现对应登录按钮

列表里显示每个提供方的类型、配置摘要、启用状态与**回调路径**（可复制，填到身份提供方后台的跳转地址中）。`clientSecret` / `corpSecret` 加密保存，只写不回显，编辑时留空表示保持不变。

启用后的效果：业务人员在登录页看到「企业 SSO」或「企业微信登录」按钮，跳转到企业身份提供方完成登录后回到 Plugento。本地 `admin` 密码登录始终保留为兜底入口。

## 2. 企业微信渠道（在企微里对话与确认）

把企业微信应用接成双向渠道后，员工可以直接在企业微信里给应用发消息，复用工作台的 Agent 与会话能力，写操作确认会以消息卡片的形式推送。

新增/编辑渠道需要填写：

| 字段 | 说明 |
| --- | --- |
| 名称、Channel Key | 渠道标识 |
| 复用的企业微信应用 | 选择已创建的「企业微信」类型身份提供方 |
| 默认 Agent | 员工首次发消息时使用的 Agent |
| 回调路径 | 可复制，填到企业微信应用的回调配置中 |
| Callback Token、EncodingAESKey | 企业微信后台配置的校验凭据，加密保存、只写不回显 |
| 启用 | 停用后回调返回 404 |

业务侧行为：

- 员工在企业微信中发送文本消息，会按 userid 映射（或按配置自动开通 `MEMBER`）并触发一次会话 Run，回复回到企业微信。
- 支持发送「新会话」「取消」「同意」「拒绝」等指令与消息卡片按钮。
- 确认卡只有**发起人**可以操作，重复点击幂等；超时未操作按拒绝处理。
- 管理员开启「意图与澄清」后，Agent 的澄清提问会以文本 + 编号发送到企业微信，可直接回复编号（如 `1` 或 `1,2`）或输入文字回答。
- 所有渠道消息与确认都会写入操作日志（`channel.wecom.inbound` / `channel.wecom.confirm`）。

> [!NOTE]
> 以上配置只填写企业自己后台给出的值；不要把真实的回调地址、Token、密钥写进文档、截图或仓库。

跨工作区的会话分享与按资源控制 Agent 使用权限（通用 ACL）见 [访问控制与跨工作区协作](/guide/admin/access-control)。

## 3. 钉钉 / 飞书渠道（rc.4，需开启「钉钉/飞书渠道」功能开关）

部署开启 `features.im-channel` 后，本页会出现「钉钉 / 飞书渠道」区块：

- **新增渠道**：选择钉钉或飞书机器人，填写 Channel Key、名称、可选默认 Agent，以及对应凭据：钉钉填 `signingSecret`；飞书填 `appId`、`appSecret`（可选 `apiBaseUrl` 与 `encryptKey`）以及 `verificationToken`。密钥加密保存，只写不回显。
- **回调地址**：`/api/v1/channels/dingtalk/{channelKey}/callback` 或 `/api/v1/channels/feishu/{channelKey}/callback`（页面可直接复制），填到钉钉/飞书机器人事件订阅配置中。
- **对话体验**：用户在钉钉/飞书单聊发送文本即可触发 Run；需要确认工具执行时收到文本提示，回复「同意」或「拒绝」；支持「新会话」「取消」；澄清提问以文本 + 编号呈现，可回复编号选择选项。确认超时时间由「系统设置 → 触发与渠道 → IM 渠道确认超时」控制，超时按拒绝处理。
- 首期仅支持单聊文本，暂不支持互动卡片、群聊与主动推送；消息/确认会写入操作日志 `channel.dingtalk.*` / `channel.feishu.*`。

## 4. 组织治理与 SCIM（rc.4，需开启「组织治理与 SCIM」功能开关）

开启 `features.org` 后，「组织管理 → 组织治理」页面提供：

- **组织单元**：手工维护层级与成员（也可由 SCIM Groups 同步生成）。
- **SCIM 令牌**：创建时一次性显示 `scim_...` 明文，之后只显示前缀；外部 IdP 使用 `Authorization: Bearer <令牌>` 调用 `/api/v1/scim/v2/Users` 与 `/Groups` 同步用户与组织组（过滤支持 `userName`/`displayName eq "value"`）。同步用户自动开通为工作区成员，停用（DELETE）为软停用。
- **策略模板**：把一组「系统设置」白名单键值保存为 JSON 模板，一键「应用到工作区」，应用中走同一设置校验并写审计。

## 5. 开放平台：OAuth2 应用、应用级 API Key 与网页嵌入（rc.5）

rc.5 在企业接入页新增「开放平台」区块，用于让外部系统安全地调用 Plugento（OpenAPI 描述见 `spec/api/openapi.yaml`，CLI 见 `scripts/cli/plugento-cli.mjs`）：

![企业接入：钉钉 / 飞书渠道、OAuth 应用、API Key 与网页嵌入](/images/admin-open-platform.png)

- **OAuth2 应用（client_credentials）**：新建时填写名称与 scope，创建成功后**只显示一次** `clientSecret`，之后只显示前缀，请立即保存。外部系统用 `POST /api/v1/oauth/token` 以 `grant_type=client_credentials`、`client_id`、`client_secret` 换取 `access_token`（`oat_` 前缀），随后以 `Authorization: Bearer oat_...` 调用 `/api/v1/**`；scope 决定可调用的路径范围（如 `chat`、`workflows`、`sessions`、`knowledge`），不能授予管理员权限，签发时还可以收窄。停用、过期或删除后令牌立即失效。
- **应用级 API Key**：新建时填写名称、scope，可选地**绑定一个 Agent**（绑定后该 Key 只能使用这个 Agent 的会话与运行，指定其他 Agent 会被拒绝）；创建成功后同样只显示一次 `pak_` 明文。调用时使用请求头 `X-API-Key: pak_...` 或 `Authorization: Bearer pak_...`。用于无独立会话管理需求的脚本或服务端集成。
- **网页嵌入应用**：填写名称、绑定 Agent、页面标题与「允许的来源域名」（每行或逗号分隔，例如 `https://example.com`；留空表示仅允许同源嵌入）。创建后得到 `publicKey`（`emb_` 前缀），在目标网页中引入 `widget.js` 即可在右下角显示悬浮聊天入口：

  ```html
  <script src="https://<你的 Plugento 地址>/api/v1/public/embed/<publicKey>/widget.js" async></script>
  ```

  也支持在 `iframe` 中嵌入 `/api/v1/public/embed/<publicKey>/page`。访客无需登录：同一访客（`visitorId`）的消息复用同一会话，不同访客相互隔离；每个嵌入应用有访客限流；来自未允许来源的请求返回 403，嵌入应用停用或删除后公开端点返回 404。仓库附可运行的本地示例页 [`docs/embed-example.html`](https://github.com/xiaou61/Plugento/blob/master/docs/embed-example.html)。

> [!WARNING]
> 凭证明文（`clientSecret` / `pak_` / `oat_` access token）只在创建或换取时返回一次，库中只保存哈希与前缀；请妥善保存，泄露后请删除并重建对应应用或 Key。`widget.js` 的嵌入地址包含 `publicKey`，请只发布到允许的域名并配置「允许的来源域名」。

## 6. 群聊 @机器人、审批通知与邮件推送（rc.5）

- **群聊 @机器人**：在企业微信 / 钉钉 / 飞书群聊中 @机器人 并带上问题，机器人会在**该群对应的固定会话**里发起一次 Run 并把回复发回群里。每个群第一次触发时会自动创建（或复用）对应会话并在「我的会话」中归属给渠道配置的成员；同一个群的消息共享上下文；重复的渠道回调会被自动去重，按群有每分钟消息上限（「系统设置 → 触发与渠道 → 群聊限流」可调，默认 20 次/分）。机器人只响应 @ 它的消息，不响应自己发出的消息；群里需要工具确认或澄清时，**只有原触发者或管理员**在该群的回复/确认才有效，其他人发的确认会被忽略。
- **群聊触发前缀**：企业微信渠道可在渠道配置里设置机器人名称与群聊触发前缀（`config_json` 中的 `botName` / `groupTriggerPrefix`），未 @ 但以触发前缀开头的消息也会触发。
- **审批通知**：工作流人工审批步骤进入等待审批时，系统会按审批人绑定的渠道身份（企业微信 / 钉钉 / 飞书用户）或邮箱推送「待审批」通知；审批人可直接在渠道里回复 `同意 <runId> [意见]`、`拒绝 <runId> [意见]` 或 `转交 <runId> <用户ID>` 完成审批，结果会回复到该会话。未指定审批人的步骤只有管理员可处理。通知开关与通知渠道在审批步骤上配置（默认开启）。
- **邮件推送**：定时任务等主动推送可以选择 `email` 渠道（填写收件人邮箱）。邮件通过部署时配置的 SMTP 发送（`PLUGENTO_SMTP_HOST` / `PLUGENTO_SMTP_PORT` / `PLUGENTO_SMTP_USERNAME` / `PLUGENTO_SMTP_PASSWORD` / `PLUGENTO_SMTP_FROM` / `PLUGENTO_SMTP_STARTTLS`）；未配置 SMTP 主机时，邮件投递记录会显示失败并给出原因，不影响其他渠道。
- 渠道内的消息、确认与审批操作会写入操作日志；密钥与 SMTP 密码加密或仅存部署环境变量，只写不回显。

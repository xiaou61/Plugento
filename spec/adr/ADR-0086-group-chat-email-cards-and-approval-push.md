# ADR-0086 · 群聊机器人、邮件推送通道、统一消息卡片与审批推送/渠道内审批

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[security-and-config](../operations/security-and-config.md)、[ux](../frontend/ux.md)、[ADR-0046](ADR-0046-enterprise-im-channels.md)、[ADR-0074](ADR-0074-hitl-workflow-approval.md)、[ADR-0081](ADR-0081-proactive-push-scheduled-tasks.md)

## 背景

主题 #119「多渠道群聊与主动推送」与 #118「全链路权限治理与 HITL 审批升级」在 rc.4 已落地单聊机器人、定时任务主动推送与企业微信互动确认卡、审批或签/会签/转交/超时自动拒绝与成员待审批接口；仍缺少：群聊 @机器人触发与群会话归属、群聊去重/限流/确认权限策略、邮件（SMTP）推送通道、投递记录按来源过滤、统一卡片模型与飞书交互卡片回调、审批待办推送与渠道内审批指令、超时前升级提醒，以及成员端「我的待审批」页。

## 决策

### 1. 群聊机器人（企业微信 / 钉钉 / 飞书）

- **入站与触发**：沿用各渠道回调验签/解密/1MB 上限/消息 ID 去重链路；群聊按渠道特征识别并仅处理「@机器人」或配置前缀触发的消息，其余静默忽略（不落去重表）：
  - 钉钉：`conversationType=2/group` + `conversationId`；`isInAtList=true`、文本含 `@<botName>` 或前缀 `groupTriggerPrefix` 触发。
  - 飞书：`message.chat_type=group` + `chat_id`；`mentions` 命中 `botName`（未配置 `botName` 时视为飞书仅推送 @机器人 的 mentions 即命中）、文本含 `@<botName>` 或前缀触发；`sender_type=app` 的机器人自发消息忽略。
  - 企业微信：XML 含 `ChatId`；文本以 `@` 开头、含 `@<botName>` 或前缀触发（`wecom_channels.config_json` 新增配置列存 `botName`/`groupTriggerPrefix`/`groupOwnerUserId`）。
  - 触发后剥离前缀与 `@提及` token，剩余文本作为 Run 输入。
- **会话归属与执行身份**：新表 `im_group_sessions`（`workspace_id, channel_type, channel_key, conversation_id, session_id, owner_user_id, last_run_id, last_trigger_external_user_id, created_at, updated_at`，唯一键 `(channel_type, channel_key, conversation_id)`）。首条消息时以渠道配置 `groupOwnerUserId` 或首触发者解析出的成员身份为 owner 创建会话并持久化；后续群聊 Run 一律以该 owner 身份执行（`triggerDispatch.startRun`/`subscribeRun`/`confirmRun` 均用 owner userId），避免任意成员身份越权。owner 仍须是工作区成员，否则创建会话失败并回复错误。
- **消息去重**：复用既有 `im_inbound_messages`（channel_id+msg_id 唯一）与 `channel_inbound_messages`；渠道 messageId 为空时群聊按 `sha256(channelKey:conversationId:externalUser:content)` 生成去重键；同一消息重放直接忽略。
- **限流**：`GroupRateLimiter`（kernel-api 纯 Java，单实例内存 60 秒滑动窗口）按 `channelId:conversationId` 计数；阈值取平台设置 `channels.groupRateLimitPerMinute`（0~600 默认 20，0 关闭，环境变量 `PLUGENTO_CHANNELS_GROUP_RATE_LIMIT_PER_MINUTE` 作默认值）。超限回复「群消息发送过于频繁，请稍后再试。」并忽略。单实例内存窗口满足当前单后端部署承诺（ADR-0072），多实例时改为共享计数即可（`shortcut:` 见代码注释）。
- **群内确认/澄清策略**：确认单新增 `conversation_id`（单聊为 NULL），群聊按群会话查询最新待确认单；仅原触发者或解析为 ADMIN 的成员可回复「同意/拒绝」，其他成员回复收到无权提示且确认单保持 PENDING；澄清编号问答同样仅原提问者或 ADMIN 可回答。确认/取消指令与卡片按钮回调走同一 `decideConfirmation` 逻辑，确认回写仍以 run owner 身份调用 `ChatApi.confirmRun`。
- **回复目标**：飞书群聊回复与卡片发到 `chat_id`（`receive_id_type=chat_id`）；钉钉回复沿用该消息回传的 `sessionWebhook`（天然回群）；企业微信自建应用只能按成员 `touser` 发送应用消息，群聊回复/确认卡发回触发成员（无法以 ChatId 发群消息，已在代码与本 ADR 注明限制）。
- **机器人自身消息**：飞书 `sender_type=app` 忽略；钉钉无 `senderStaffId`/`senderId` 的消息忽略；企业微信仅处理 `FromUserName` 非空文本。

### 2. 邮件（SMTP）推送通道

- `PushDeliveryService` 支持 `channelType=email`，target 为邮箱地址（正则 `^[^@\s]+@[^@\s]+\.[^@\s]+$`，非法直接 400/`IllegalArgumentException`），`channelKey` 可留空。
- `EmailSender` 端口 + `SmtpEmailSender`（`org.springframework.mail`，新增 `spring-boot-starter-mail` 依赖）按 `plugento.smtp.*` 手动构造 `JavaMailSenderImpl`：`PLUGENTO_SMTP_HOST`、`PLUGENTO_SMTP_PORT`（默认 587）、`PLUGENTO_SMTP_USERNAME`、`PLUGENTO_SMTP_PASSWORD`、`PLUGENTO_SMTP_FROM`、`PLUGENTO_SMTP_STARTTLS`（默认 true）；未配置 host 抛 `未配置 SMTP 主机（PLUGENTO_SMTP_HOST）`，投递记录落 FAILED 并保留 lastError（按 `plugento.push.max-attempts` 重试）。
- 定时任务推送配置 `pushChannelType` 允许 `email`：需 `pushTarget` 为合法邮箱，`pushChannelKey` 可空；`ScheduledTaskScheduler` 对 email 只要求 target 非空。管理端定时任务页推送渠道新增「邮件（SMTP）」并更新目标占位提示。
- 投递记录接口 `GET /api/v1/admin/push-deliveries` 增加可选 `sourceType`、`sourceId` 过滤（Mapper/Service/Controller/API 契约同步，新增索引 `(workspace_id, source_type, source_id, id)`）；管理端定时任务行内新增「推送记录」按钮，打开按 `sourceType=scheduled-task&sourceId=<taskId>` 过滤的抽屉，保留全量入口。

### 3. 统一消息卡片模型

- kernel-api 新增 `ChannelCard{title, markdown, buttons[{label, action(CONFIRM/CANCEL/REJECT/APPROVE/CUSTOM), payload}], fallbackHint}`：`toPlainText()` 生成文本降级（标题 + 正文 + 回复指令），`ChannelCard.confirmation(taskId, toolName, preview)` 构造确认卡。
- 渠道渲染：
  - 飞书：`FeishuCardRenderer.renderInteractive` 渲染 interactive card（header + markdown + action 按钮 value `{action, payload}`），`ImReplyClient.sendFeishuCard` 以 `msg_type=interactive` 发到 `open_id`/`chat_id`；卡片回调事件 `card.action.trigger` 经同一验签/解码/Token 校验、`event_id` 去重、群限流后由 `FeishuCardRenderer.parseAction` 解析，按 payload 定位确认单并复用 `decideConfirmation`。
  - 企业微信：`WeComClient.sendCard` 把 `ChannelCard` 渲染为 `template_card(button_interaction)`（按钮 key 映射 `approve`/`reject` 兼容既有 `template_card_event` 回调），失败降级文本。
  - 钉钉：`DingTalkCardRenderer` 提供 actionCard（有可访问动作链接时生成 markdown + 按钮链接）与 markdown/纯文本降级；当前群机器人回调无按钮回调能力，确认场景发纯文本 + 回复指令。
- 卡片回调与入站文本共享去重、验签、限流与确认权限判定，不新增绕过路径。

### 4. 审批推送、渠道内审批指令与超时升级

- **审批配置（向后兼容追加可选字段）**：`WorkflowApi.StepInput/StepView` 与 `steps_json` 追加：
  - `notifyOnCreate`（Boolean，缺省/旧数据视为开启）：进入 `WAITING_APPROVAL` 时向待审批人推送；仅当审批人具备可用渠道与联系方式时才实际发送。
  - `notifyChannel`（`auto`（默认）/`email`/`wecom`/`dingtalk`/`feishu`）。
  - `escalateUserIds`（≤20 名去重工作区成员）与 `escalateBeforeMinutes`（1~`timeoutMinutes-1`，必须同时配置 `timeoutMinutes`；未配置视为不开启超时升级）。
  - 新字段随 `ApprovalState`（`approval_json`）持久化到运行步骤，旧审批数据缺省字段即默认不升级、默认推送（无联系方式时静默跳过）。
- **联系方式解析**：`AccountApi.getMemberContact(workspaceId, userId)` 新增：`email` 取 `external_identities.email`（缺失时 username 含 `@` 可兜底），`externalIdentities{providerKind, issuer, subject, email}` 用于映射 IM 外部用户 ID（wecom userid / dingtalk staffId / feishu open_id）。`AccountApi.MemberDetail` 保持既有字段不变，避免破坏调用方。
- **通知投递**：`WorkflowApprovalNotifier` 通过 `PushDeliveryApi.deliver` 投递，固定 `sourceType=workflow-approval`、`sourceId=runId` 落 `push_deliveries`（可查询/重试/排查）；`auto` 依次尝试启用的企微/钉钉/飞书渠道匹配外部身份，未命中再尝试邮箱；显式渠道只走该渠道。任何失败只记日志，不阻断审批主流程。待审批通知文本：`待审批：【<工作流名>】运行 #<runId> 步骤「<步骤名>」` + 操作指令提示；转交成功通知新审批人。
- **渠道内审批指令**：`ApprovalCommand`（kernel-api）解析 `同意|通过|approve <runId> [意见]`、`拒绝|reject <runId> [原因]`、`转交|transfer <runId> <toUserId> [说明]`（仅带运行编号的指令，避免与工具确认的「同意/拒绝」冲突）。渠道回调完成既有验签/解密/去重后，按发送者映射到工作区成员调用 `WorkflowApi.decideStep`/`transferStep`（当前步骤索引取运行 `currentStepIndex`）；非审批人收到无权提示，工作流未启用/已结束/运行不存在均回复明确提示。权限边界完全由 `WorkflowService` 的审批人/ADMIN 校验决定，渠道层不绕过。
- **超时升级**：`expireOverdueApprovals` 保留原超时自动拒绝语义，新增：
  - 进入 `deadline - escalateBeforeMinutes` 窗口且尚未提醒时，标记 `escalationReminded`、写入审批记录 `ESCALATE`、记录审计 `workflow.run.escalate`，向 `escalateUserIds`（为空则待审批人/管理员）推送「审批即将超时」提醒；
  - 超时后写入 `TIMEOUT_REJECT`、审计 `workflow.run.timeout`，并向升级对象 + 待审批人（为空则管理员）推送「审批已超时」通知；
  - 提醒/超时状态更新仍走 `updateApprovalIfUnchanged` 乐观并发控制，通知失败不影响状态落库。

### 5. 成员端「我的待审批」页

- 工作台新增路由 `/approvals`（懒加载 `features/approvals`，复用工作台布局与登录态）与顶栏「待审批」入口；调用 `GET /api/v1/workflow-approvals/pending` 分页展示工作流名、当前步骤、审批方式（或签/会签）、超时时间与截止时间、审批人状态与审批记录；支持通过/拒绝（弹窗填写意见 ≤500 字）与转交（目标用户 ID + 说明），操作后刷新列表并提示。`features.workflow` 未启用（接口 404）时展示友好提示。组件仅从 `@plugento/ui` 导入。

### 6. 本期不包含

- Slack / Teams / Telegram / 微信客服、个人微信等渠道：需要各自应用注册、事件格式与凭据托管，超出本期凭据加密模型与测试能力。
- 飞书/钉钉/企微卡片按钮对审批通知的直接交互（当前审批通知为文本 + 回复指令；飞书卡片交互仅用于工具确认）；企业微信群聊主动发群消息（自建应用无群消息发送 API，回复/确认卡发回触发成员）。
- 审批通知的平台级默认渠道设置页面（当前按步骤 `notifyChannel` 与渠道列表自动匹配）；群聊限流多实例共享计数（单实例内存窗口）。

## 后果

- 正面：三个渠道群聊可 @机器人协作触发 Run，群会话归属确定、限流与确认权限可控；邮件成为第四种主动推送通道；模板化的卡片模型让渠道交互能力可扩展；审批待办可推送到 IM/邮箱并在 IM 内同意/拒绝/转交，临近超时可升级提醒；成员在工作台直接处理待审批。
- 代价：企业微信、钉钉的群聊体验受平台能力限制（企微无法发群消息、钉钉无按钮回调）；通知投递依赖成员在外部身份/邮箱中有联系方式，否则静默跳过；审批通知与推送复用 `push_deliveries` 同步重试，可能拖慢审批状态通知线程（不影响审批状态）。
- 安全：所有新入站路径复用渠道验签/解密/去重/限流；群聊执行身份固定为 owner；渠道审批指令最终权限由工作流审批人列表/ADMIN 角色判定；SMTP 凭据只从环境变量读取，不落库不回显；公开仓库不写入任何真实 SMTP 地址与凭据。

## 备选方案与否决原因

- 群聊每个成员各自建会话：群上下文割裂、回复指向混乱且易越权；单一群会话 + 固定 owner 更符合「群是一个协作单元」。
- 群限流落库计数：需要额外表/清理任务与事务竞争；单实例内存滑动窗口满足当前部署承诺。
- 审批通知直接调用渠道 `pushText` 而不落 `push_deliveries`：失败不可观测、不可重试；复用主动推送投递记录可直接查询与手动重投。
- 审批配置缺省不推送：会让已升级环境中的旧工作流静默失去提醒能力；选择缺省推送且仅在有可用渠道/联系方式时发送，旧数据无需迁移。

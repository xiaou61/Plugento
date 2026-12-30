# ADR-0081 · 主动推送：定时任务结果推送到企业微信 / 钉钉 / 飞书与投递记录

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[security-and-config](../operations/security-and-config.md)、[ADR-0046](ADR-0046-enterprise-im-channels.md)、[ADR-0078](ADR-0078-slo-v1-and-prerelease-e2e.md)

## 背景

主题 #119「多渠道群聊与主动推送」要求复用定时任务把运行结果（日报/告警等）主动推送到 IM 会话或群。现有企业微信渠道（`WeComChannelApi`）与钉钉/飞书渠道（`ImChannelApi`）只支持「入站回调 → 被动回复」，没有对外主动发送的端口；定时任务（`scheduled_tasks`）到期只向绑定会话发起 Run 并回写 `last_run_at`/`last_error`，结果只能在工作台查看，无法推送到企业 IM。也没有投递记录与失败重试。

## 决策

### 1. 渠道主动发送端口（`kernel-api`）

- `WeComChannelApi.pushText(workspaceId, channelKey, externalUserId, content)`：校验渠道 `enabled`、属于当前 workspace、`features.wecom-channel` 启用，取凭证后经 `WeComClient.sendText` 发送给成员 `touser`；失败抛异常（不吞）。
- `ImChannelApi.pushText(workspaceId, channelKey, externalUserId, content)`：校验渠道 `enabled`、属于当前 workspace、`features.im-channel` 启用；钉钉按该用户已保存会话的 `replyTarget`（Webhook）发送，无 Webhook 时抛错（用户需先与机器人会话一次）；飞书按 `apiBaseUrl` + `apiSecret` 调开放平台消息接口（`receive_id_type=open_id`）；失败抛异常。
- `externalUserId` 均为渠道内用户标识（企微 userid / 飞书 open_id / 钉钉用户；群聊后续扩展）。

### 2. 定时任务推送配置

- 迁移 `V20261231240000__scheduled_task_push.sql`：`scheduled_tasks` 增加 `push_channel_type(wecom/dingtalk/feishu)`、`push_channel_key`（≤64）、`push_target`（≤128）三列，均可空。SQL 文件（含首行注释）已应用并冻结，不再改动，避免 Flyway 校验和不一致。
- `ScheduledTaskApi.ScheduledTaskView` / `ScheduledTaskInput` 增加对应字段；`create` 与 `update` 校验：三者要么同时提供、要么全空（空串视同清空）；类型不在 `wecom`/`dingtalk`/`feishu` 或缺少任一项 → 400。审计快照包含推送配置（不含密钥）。
- 管理端定时任务新建/编辑弹窗增加「结果推送渠道（可选）」「推送渠道 Key」「推送目标」三个字段；清空三者即关闭推送。

### 3. 触发与推送文本

- `ScheduledTaskScheduler.applyTerminal`（定时 Run 到达终态并回写 `last_run_at`/`last_error` 之后）：若任务配置了推送，在虚拟线程中调用 `PushDeliveryService.deliver`（异常只记日志，不影响任务状态回写）。
- 推送文本：`【定时任务】<任务名>\n状态：<COMPLETED|FAILED|CANCELLED>\n<摘要>`；`COMPLETED` 取绑定会话最后一条非空 `ASSISTANT` 消息，否则取 `errorMessage`，摘要截断 1500、整体截断 2000 字符。

### 4. 投递记录与失败重试

- 新表 `push_deliveries(id, workspace_id, source_type, source_id, channel_type, channel_key, target, content, status, attempts, last_error, created_at, updated_at)`；`status` ∈ `PENDING` / `SUCCESS` / `FAILED`。
- `PushDeliveryService.deliver`：先落 `PENDING` 记录，循环最多 `plugento.push.max-attempts`（默认 3，`PLUGENTO_PUSH_MAX_ATTEMPTS`）次调用渠道 `pushText`，失败后等待 `plugento.push.retry-delay-ms`（默认 2000ms，`PLUGENTO_PUSH_RETRY_DELAY_MS`）再重试；成功置 `SUCCESS`（`attempts`、清空 `last_error`），耗尽置 `FAILED`（保留 `last_error` 截断 500 与 `attempts`）。渠道模块未装配记为失败原因（`企业微信渠道模块未启用` / `IM 渠道模块未启用`）。
- `GET /api/v1/admin/push-deliveries?status=&page=&size=`（仅 ADMIN）：投递记录分页（`id DESC`，可按状态过滤，非法状态 400），返回 `PushDeliveryView{...content...}`。
- `POST /api/v1/admin/push-deliveries/{id}/retry`（仅 ADMIN）：按原记录内容新建一条投递（沿用来源/渠道/目标，仍按 max-attempts 重试）并同步返回新投递记录；记录不存在 404；审计 `push-delivery.retry`。
- 管理端定时任务页右上「推送记录」抽屉：展示投递记录分页（时间/来源/渠道与目标/状态/尝试次数/最近错误）并支持行内「重试」。
- 配置：`application.yml` `plugento.push.max-attempts` / `retry-delay-ms`（`.env.example` 与 security-and-config 环境变量表同步）。

### 5. 本期不包含

群聊机器人（@机器人触发 Run、群会话归属与去重/限流）、更多渠道（Slack / Teams / Telegram / 微信客服）、邮件（SMTP）通道、消息卡片交互升级与渠道内审批回调、独立定时汇报模板（当前文本由任务名+状态+最终回复生成）、投递记录独立管理页（当前在定时任务页提供抽屉）与定时任务维度的投递过滤（当前按工作区列出）。

## 后果

- 正面：定时任务的运行结果可直接推送到企业微信/钉钉/飞书，失败自动重试并留下可查的投递记录（尝试次数/最后错误）；渠道发送能力抽成 `pushText` 端口，后续群聊/告警/工作流完成通知可复用；配置校验与空值清空语义明确。
- 代价：推送在终态后的虚拟线程中执行（无独立队列，服务重启时进行中的重试会丢失，记录停留在 PENDING/FAILED 需人工排查）；每次投递同步等待重试间隔（按任务粒度可接受）。
- 约束：仅投递到已启用且当前工作区的渠道；钉钉需用户先有会话 Webhook；推送内容仅含任务名/状态/最终回复或错误，不含凭据。

## 备选方案与否决原因

- 新建独立推送任务表/调度器：与定时任务重复调度/claim/cron 逻辑；直接复用 `scheduled_tasks` 的 claim 与终态回写链路最省。
- 复用出站 Webhook（ADR-0070）做 IM 推送：需要管理员自建协议适配器，无法直接利用渠道凭据加密与既有发送客户端。
- 在 `scheduled_tasks` 上直接记录最近一次推送结果：只能保留最后一次、无重试历史；独立 `push_deliveries` 才满足执行记录与审计要求。

## 参考

- [ADR-0046 企业 IM 渠道（钉钉/飞书）](ADR-0046-enterprise-im-channels.md)
- [api.md](../api/api.md)
- [data-model.md](../architecture/data-model.md)
- [security-and-config.md](../operations/security-and-config.md)

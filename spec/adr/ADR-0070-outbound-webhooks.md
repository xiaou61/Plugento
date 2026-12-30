# ADR-0070 · 出站 Webhook：事件订阅、HMAC 签名投递与重试

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[data-model](../architecture/data-model.md)、[ADR-0068](ADR-0068-personal-access-tokens.md)

## 背景

主题 #116「开放平台与应用发布」要求外部系统能订阅 Plugento 的事件（如 Run 完成/失败），由平台主动推送结果。现有 `webhook_triggers` 是入站方向（外部 POST 触发 Run），没有出站投递能力：缺少订阅配置、签名校验、失败重试与投递记录。rc.4 的 `RunEventHub`/`SessionEventHub` 只服务浏览器 SSE，不能用于服务端集成；内核虽已预留 `EventBus` 进程内端口（`kernel.event.EventBus`），但尚无发布方与订阅方。

## 决策

### 1. 数据模型

- `outbound_webhooks`：`id, workspace_id, name(1~100), url(≤1000), secret_enc, secret_prefix, events_json, enabled, created_by, created_at, updated_at`；索引 `(workspace_id, id)`。
- `outbound_webhook_deliveries`：`id, workspace_id, webhook_id, event_type, event_id, payload_json, status(PENDING/SUCCESS/FAILED), attempts, response_status, last_error, next_attempt_at, delivered_at, created_at, updated_at`；索引 `(status, next_attempt_at)` 供到期扫描、`(workspace_id, webhook_id, id)` 供按订阅分页。
- 订阅事件白名单：`run.completed`、`run.failed`、`run.cancelled`；测试事件 `ping` 仅由测试接口入队、不可订阅。
- 签名密钥 `whsec_` + Base64URL(32 字节随机)：创建响应仅返回一次明文；库内 `secret_enc` 为 `SecretBox` AES-256-GCM 密文，`secret_prefix` 仅前 10 字符用于展示。本期不提供密钥轮换。

### 2. 事件来源与入队（outbox）

- `ChatService` 在 Run 到达终态时经 `EventBus.publish(new RunTerminalEvent(workspaceId, sessionId, runId, status, errorCode))`：覆盖成功完成、执行失败、用户取消、排队超额失败、删除会话时取消在途 Run；发布异常只记日志，不影响 Run 收尾。
- `OutboundWebhookService` 监听 `RunTerminalEvent`，按 `status` 映射事件名（`COMPLETED→run.completed`、`FAILED→run.failed`、`CANCELLED→run.cancelled`），为工作区内 `enabled=1` 且订阅了该事件的 Webhook 各写一条 `PENDING` 投递（同一次事件共享同一 `eventId`，同步落库形成 outbox；单个订阅写入失败只记日志）。
- 负载：body `{eventId, event, occurredAt, workspaceId, data}`；`data` 只含 `runId`、`sessionId`、`status` 与非空时的 `errorCode`，不含回答正文、工具输出或错误文本。

### 3. 投递、签名与重试

- `OutboundWebhookDispatcher` 单守护线程每 `plugento.outbound-webhook.poll-interval-ms`（默认 5000ms，`PLUGENTO_OUTBOUND_WEBHOOK_POLL_INTERVAL_MS`）扫描到期 `PENDING` 投递（批 20），逐条 POST JSON：
  - `Content-Type: application/json`、`User-Agent: Plugento-Outbound-Webhook/1`
  - `X-Plugento-Event`、`X-Plugento-Delivery`（=eventId）、`X-Plugento-Timestamp`（Unix 秒）
  - `X-Plugento-Signature: sha256=<hex(HMAC-SHA256(secret, timestamp + "." + payload_json))>`；接收方应先校验时间戳窗口（建议 ±5 分钟）并用常量时间比较签名，再处理事件。
- 结果处理：HTTP 2xx 置 `SUCCESS`（记录 `response_status`、`delivered_at`、`attempts+1`）；非 2xx、超时（连接 5s / 请求 10s）或网络错误 `attempts+1`，未达 5 次置 `PENDING` 并按 30s / 60s / 120s / 240s 指数退避（`30s × 2^(attempts-1)`，上限 3600s）重试，达到 5 次置 `FAILED`；Webhook 已删除/停用、URL 校验失败或密钥不可用时直接置 `FAILED` 不再重试。
- 投递不跟随重定向（`HttpClient.Redirect.NEVER`，3xx 按失败处理），不保存响应体，`last_error` 截断 500 字符。
- 已知限制：多实例同时轮询时同一投递可能被重复发送（单实例承诺见 #112）；DNS 校验与实际连接之间存在重绑定时间窗（0.0.1 接受，后续可固定解析 IP 连接）。

### 4. SSRF 与输入校验

- `OutboundUrlGuard`（内核 `security`）：URL 必填且 ≤1000 字符、仅 `http`/`https`、禁止内嵌用户名口令；默认拒绝回环、私网（10/8、172.16/12、192.168/16）、链路本地（169.254/16 含云元数据）、CGNAT（100.64/10）、`0.0.0.0/8`、198.18/15、多播/保留段与 IPv6 回环/ULA（fc00::/7）/链路本地/IPv4 映射地址；`PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE=true` 仅用于测试或可信内网。保存（创建/更新）与每次投递前各校验一次。

### 5. 管理接口与审计

- 仅 ADMIN（`/api/v1/admin/outbound-webhooks/**` 在 AuthFilter 管理员路径内）：
  - `GET /` 分页列表（不含密钥明文）、`POST /` 创建（返回 `whsec_` 密钥一次）、`PATCH /{id}` 修改 name/url/events/enabled、`DELETE /{id}` 删除订阅与其投递记录（204）；
  - `POST /{id}/test` 入队 `ping` 测试事件并返回待投递记录（停用 400）；`GET /{id}/deliveries` 投递记录分页。
- 审计：`outbound-webhook.create` / `outbound-webhook.update` / `outbound-webhook.delete` / `outbound-webhook.test`；`AuditChanges` 快照只含 name/url/events/enabled/secretPrefix，不含密钥明文；`request_json` 亦不含密钥（密钥只在创建响应中出现）。

### 6. 本期不包含

`workflow.completed` / `message` 等更多事件类型、手工重投递接口、密钥轮换、工作区级限流/并发上限、多实例去重、邮件/IM 渠道推送（分别留在 #116 / #119 后续推进）。

## 后果

- 正面：外部系统可按事件订阅并验证签名，失败自动退避重试且有投递记录可查；订阅密钥加密存储、URL 有 SSRF 边界；事件入队使用 outbox 表，与现有业务表同库事务式落库，不引入新中间件。
- 代价：投递为进程内轮询（单实例假设），多实例部署时可能重复投递；`ChatService` 增加一次 `EventBus` 发布与监听方同步写库（每事件按订阅数插入一行，量小）。
- 约束：事件负载不含回答正文等敏感内容；接收方必须自行校验签名与时间戳；`outbound_webhooks` 删除即清理其投递记录。

## 备选方案与否决原因

- 复用 Go 模型路由网关或独立投递服务：0.0.1 不引入新服务/队列，内核调度器 + MySQL outbox 足够且易排查。
- 直接复用 `webhook_triggers` 表：入站与出站语义、字段与权限模型不同，混表会让触发限流/提示词渲染逻辑耦合。
- 明文存签名密钥：与 `SecretBox` 统一加密约定冲突，审计与密钥泄露风险更高。

## 参考

- [ADR-0068 个人访问令牌（PAT）](ADR-0068-personal-access-tokens.md)
- [api.md](../api/api.md)
- [security-and-config.md](../operations/security-and-config.md)
- [data-model.md](../architecture/data-model.md)

# ADR-0037 · 会话协作增强：站内通知、消息编辑/撤回、公开分享、跨工作区与通用 ACL

- 状态：Accepted
- 日期：2026-12-24
- 相关：[团队协作会话](ADR-0034-team-collaboration-sessions.md)、[API 规格](../api/api.md)、[数据模型](../architecture/data-model.md)、[安全与配置](../operations/security-and-config.md)

## 背景

rc.3 团队协作 Phase B 已实现会话共享、Chat mode 与会话 SSE；原「明确不纳入 rc.3」的 5 项协作能力（站内通知中心、消息撤回/编辑、免登录分享链接、跨工作区协作、通用 ACL 引擎）现全部纳入 rc.3。

## 决策

1. **站内通知中心**：`notifications` 表按用户隔离；Chat mode 的 `@成员` 提及与会话共享（`addSessionMember`）写入通知，类型 `mention` / `session.shared`；接口 `GET /api/v1/notifications`、`/unread-count`、`POST /{id}/read`、`/read-all`（已读回执纯展示，不写审计）。前端头部铃铛轮询未读数，点击定位会话。
2. **消息编辑/撤回**：`CHAT_MESSAGE` 事件原地更新 payload（`PATCH /sessions/{id}/chat-messages/{eventId}` 仅发送人；`DELETE` 发送人或 Editor+），写入 `editedAt` / `recalled:true` 并将 `content` 置为「已撤回消息」；已撤回不可再编辑；经 `SessionEventHub.publishUpdate` 广播 `session.event` 帧让在线成员即时更新（仍不写审计、不进模型 `messages`）。
3. **免登录公开分享**：`session_share_links` 表只存 token SHA-256 哈希与前缀，明文仅创建时返回一次；`POST/GET/DELETE /sessions/{id}/share-links`（仅 Owner，创建/撤销审计 `session.share-link.create/revoke`）；公开只读 `GET /api/v1/public/shares/{token}`（`AuthFilter` 放行，无效/撤销/过期统一 404），仅返回标题与展示时间线，不含成员、归属与内部配置；web 路由 `/share/:token`。
4. **跨工作区协作**：`SessionAccess` 与会话列表不再要求 `session.workspace_id = 当前工作区`，只按「所有者或 `session_members`」判定；跨工作区成员通过成员目录 `scope=all` 搜索添加；文件下载对绑定会话的成员放行（按文件所属会话鉴权）；执行 Run / 上下文操作沿 `session.workspace_id` 取 Agent 配置与知识库等数据。创建会话前校验通用 ACL。
5. **通用 ACL 引擎**：`acl_entries` 表按 `(workspace_id, resource_type, resource_id)` 维护 `ALLOW/DENY` 规则（主体 `USER/ROLE`，权限如 `USE`）；无条目默认放行，`DENY` 优先，`ADMIN` 恒放行，用户未显式传角色时按工作区成员角色解析；管理端 `GET/POST/DELETE /api/v1/acl/{resourceType}/{resourceId}`（审计 `acl.grant/revoke`），首期接入 Agent 使用（`POST /sessions` 与 `/agents` 目录按 `agent` + `USE` 过滤）。

## 后果（正面 / 代价 / 约束）

- 正面：协作闭环完整；公开分享与跨工作区通过 token 哈希、最小视图与 ACL 可控开放。
- 代价：工作台接口不再隐含工作区隔离，安全边界依赖会话成员判定与 ACL 接入点（新增资源类型必须调用 `AclApi` 并写 ADR/测试）；公开分享链接任何持链者可读，必须可撤销、可设置过期（1~8760 小时，缺省永久有效）并最小化返回字段。
- 约束：归档/统计仍按 `workspace_id` 归属；跨工作区成员的个人记忆/配额按发起人身份计算不变。

## 备选方案与否决原因

- 免登录页面复用登录会话 SSE：公开页不建立 SSE 连接，仅展示快照，避免匿名连接占用在场统计。
- 消息编辑直接改 `messages`：Chat 消息不进模型历史，原地改事件即可；模型历史消息保持不可改。
- 每条会话行加 `acl` 列：通用 `acl_entries` 可扩展到 Agent、知识库等资源。

## 参考

- [ADR-0034 团队协作会话](ADR-0034-team-collaboration-sessions.md)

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

## 后续补充（2026-12-26）：所有者转移与成员主动退出

补齐 ADR-0034 第一版明确未做的两个协作缺口，不新增表或列，沿用现有角色量表与访问控制收口：

- **所有者转移**：`POST /api/v1/sessions/{sessionId}/owner` `{userId}`（仅 Owner）。目标必须已是 `session_members` 成员（非成员 404；目标是当前所有者 400；缺 `userId` 400）。转移后 `sessions.user_id` 改为新 Owner，原 Owner 以 `EDITOR` 留在 `session_members`，新 Owner 成员行移除（Owner 不入表）。原 Owner 的现有 Run/操作权限按 Editor 收口，新 Owner 可管理成员与删除会话。写审计 `session.owner.transfer`（changes 记 `ownerUserId` 前后值）、给新 Owner 写站内通知 `session.owner`；并落一条现有 `NOTICE` 事件（`kind=owner-transferred`）经现有 `session.event` 帧广播（不新增 SSE 帧类型），前端收到后刷新会话详情与角色裁剪。
- **成员主动退出**：`DELETE /api/v1/sessions/{sessionId}/members/me`（非 Owner 成员；Owner 调用 400 提示先转让所有者，非成员 404）。复用「移除成员即时生效」逻辑：删自身成员行、取消其未终态 Run（含 `QUEUED`，写 `NOTICE(kind=cancelled, reason=member-left)` 并拒绝工具确认）、关闭其会话 SSE（`closed` 帧）；之后访问一律 404，可被再次分享加入。写审计 `session.member.leave`。
- **前端**：分享弹窗成员行新增「设为所有者」（Popconfirm 确认，转移成功后关闭弹窗并刷新会话与列表）；侧栏「共享给我的」会话行新增「退出会话」图标按钮（Popconfirm 确认，退出当前会话时清空并回到 `/` 首页）；Viewer/Participant/Editor 仍不显示分享弹窗入口。
- **测试**：`SessionCollaborationIntegrationTest#ownerTransferAndMemberLeave` 覆盖转移成功/非 Owner 403/非成员 404/目标为所有者 400/通知/审计/SSE 帧/原 Owner 降级后可操作但不能管理成员/新 Owner 管理成员与删会话、退出后 404 与 SSE 断流/Owner 退出 400/退出后可重新加入。

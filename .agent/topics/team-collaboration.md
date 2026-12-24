# 专题：团队协作会话（Team Collaboration）

> 状态：方向构思 → **已拍板为 rc.3 主线（2026-12-24）**：范围 Phase A→B（Phase C 按时间裁剪）；6 个待拍板项已拍板（见 §6）。正式契约与取舍以 `spec/` 与 [ADR-0034](../../spec/adr/ADR-0034-team-collaboration-sessions.md) 为准，本文为过程稿。
> 相关：`spec/architecture/data-model.md`、`spec/api/api.md`、`spec/frontend/ux.md`、`spec/operations/audit-and-tracing.md`、[ADR-0027](../../spec/adr/ADR-0027-frontend-modular-architecture.md)、[ADR-0030](../../spec/adr/ADR-0030-session-journal-and-context-lifecycle.md)、`.agent/topics/knowledge-and-context.md`

## 1. 为什么做这个方向

rc.1 打通了「能执行」：工作台、插件/槽位、MCP 网关、模型路由、外部运行底座、定时任务、审计与追踪。
rc.2 补齐了企业接入与触发、知识与上下文、会话事件流、前端模块化。

还缺一块：**会话是「一人私有」的**。

- `sessions` 按 `workspace_id + user_id` 归属，`requireOwnedSession` 把每个接口锁在创建者身上；同工作区的同事看不到、也进不来。
- 企业里真实的 Agent 任务是团队活：对账复核要两个财务一起看同一份差异、交接班要接手人能继续问、实施顾问要带着客户业务人员围着同一个 Agent 补充信息、主管要看完执行过程再拍板确认写操作。现在只能靠截图、转述或共用账号。
- 企微渠道已经证明「群里多个真人 + 一个 Agent」是刚需，但工作台本身还是单人模式。
- Pi Roam 把 multiplayer 当作核心原语（角色与能力刻度、在场、分享、Chat mode、万物有链接），且用「人际消息不排队、只给 Agent 的消息才排队」解决了多人 × 单写者的冲突，可以直接借。

目标一句话：**同一工作区的成员可以按角色共享一个会话——看到同一条实时时间线、知道谁在场、能像群聊一样互相说话，并在需要时 @Agent 干活；权限、审计和单写者队列不破。**

## 2. 开源项目调研（Pi Roam，可借鉴 / 不照搬）

来源：`earendil-works/pi` 的 `apps/roam/README.md` 与 `docs/things.md`、`docs/sessions.md`、`docs/plugins.md`、`docs/ui-extension-points.md`（2026-12-21 公开 alpha）。

| Roam 做法 | 可借鉴 | 不照搬 |
| --- | --- | --- |
| **place/thing 统一模型 + 角色刻度**：角色挂在 place（Global → 工作区 → 会话），沿层级继承、下级可覆盖；每种 thing 自有权能（Read/Write/Use…）；会话 Agent 对自己会话是 Editor、对上层最多 Participant；拒绝不泄露目标是否存在 | 会话角色 + 能力刻度；**委托权限上限**（以发起人身份运行，Agent 不超过发起人权限）；无权统一 404 | 通用 ACL 引擎一次做全；thing/kind 数据模型重写 |
| **SessionPresence / SessionHere + Share**：打开会话即「在场」，断开即离开（不落库、不超时）；Share 面板按角色邀请；界面按角色裁剪 | 在场只靠连接、不落库；分享弹窗按角色邀请；只读/可发言/可管理分档 | 免账号邀请链接、任意自定义 UI |
| **Chat mode**：多人在场时人和人互发消息，只有 `@Pi` 才唤起 Agent；聊天消息是展示写入、不触发 run；未读聊天以 `<chat>` 摘要随下一次给 Agent 的输入带上 | `CHAT_MESSAGE` 会话事件（只进时间线、不建 Run、不进队列）；未听聊天摘要注入；`@Agent` 显式唤起 | 每个会话级模式开关（Roam 是**每人自己**的模式，按人记忆）；第一版可先按人切换 |
| **万物有链接**：每个会话/对象有 URL，有权限的人点开即用；`@` 可提人、Agent、things，发送时展开 | 工作台路由化 `/chat/:sessionId`；复制链接即分享；`@Agent`、`@成员` | 无权限也能点开再申请访问的流程 |
| **角色化视图**：不同角色看到不同界面 | 权限裁剪按钮（Viewer 隐藏输入框、非 Editor 隐藏管理操作） | 插件级自定义视图 |
| 无沙箱 yolo、Agent 热改插件、Alpha 功能缺口（备份、定时任务） | — | 全部 |

结论：RC3 借「**角色 + 在场 + Chat mode + 可寻址**」四件事，做成企业版：登录身份与工作区边界、审计先行、分享仅限同工作区成员。

## 3. 现有基础（代码事实）

- **会话归属**：`sessions` 有 `workspace_id`、`user_id`（创建者）、`agent_profile_id`、`agent_kind`、`context_clear_message_id` 等（`V20261218161000__init_schema.sql:199` 起）。
- **所有权即鉴权**：`ChatService.requireOwnedSession(workspaceId, userId, sessionId)` → `SessionMapper.findOwned(id, workspaceId, userId)`（`ChatService.java:1487`）；`requireOwnedRun`（`:1538`）同样回落到 `findOwned`。`getSession/startRun/getRun/subscribeRun/confirmRun/cancelRun/feedback/resetContext/compact/rewind/fork/delete` 全部走这套，查不到一律 `NotFoundException("会话不存在")`（天然不泄露）。
- **运行身份绑定会话所有者**：`executeRun` 里 `long userId = session.userId == null ? 0L : session.userId;`（`ChatService.java:671`）传给 `ContextAugmenter` 等；`runs` 表**没有发起人字段**（`RunRow`）。多人协作时必须改为按 Run 的发起人。
- **单写者队列**：`startRun`（`ChatService.java:467`）在 `synchronized(sessionLock(sessionId))`（JVM 内 `ConcurrentHashMap<Long, Object>`）里用 `runMapper.findOpenBySession` 判定 `PENDING` / `QUEUED`，写 `QUEUED_MESSAGE` 事件；Run 结束后 `dispatchNextQueued`（`:801`）拉起下一条。**锁和活跃 Run 表都是单实例内存态**。
- **事件与实时**：`session_events` 持久化（`V20261222190000__session_events.sql`），类型 `USER_MESSAGE / ASSISTANT_MESSAGE / THOUGHT / PLAN / TOOL_CALL / TOOL_RESULT / NOTICE / CONTEXT_BOUNDARY / QUEUED_MESSAGE`；`RunEventHub` 内存按 `runId` 缓冲，SSE `GET /api/v1/runs/{runId}/events?afterSeq=`，收到 `run.finished` 结束；`SessionDetail.events` 是前端时间线真源（`SessionTimeline.tsx` 由 events 构建），`activeRunId` 用于重连。**没有会话级实时通道**，token 增量之外的变更（比如聊天消息）无法推给旁观者。
- **反馈已按人隔离**：`run_feedback(run_id, user_id)` 唯一键；`SessionDetail.feedbackByRun` 只回当前用户。
- **身份与成员**：`AuthenticatedUser(userId, workspaceId, role)`；成员管理接口 `/api/v1/members/**` 仅 ADMIN；普通登录成员没有「同工作区成员目录」接口可用来选人/@人。
- **前端**：admin 已引入 `react-router-dom`；web 还没有路由（`apps/web/package.json` 无 router，`App.tsx` 用 `currentSessionId` 内存状态选会话）——ADR-0027 Phase 3 未做。Composer 目前只有技能和附件，没有 `@` 提及。
- **没有**共享、会话成员、在场、人类聊天事件；Redis 目前只服务 Trace Streams（`RedisStreamTraceTransport`），聊天实时链路是单实例内存。

## 4. 总体设计（讨论稿）

### 4.1 角色与能力刻度

会话仍是工作区内对象，`sessions.user_id` 保留为所有者（Owner）；分享通过 `session_members` 授权给同工作区成员。

| 能力 | 查看者 Viewer | 参与者 Participant | 编辑者 Editor | 所有者 Owner |
| --- | --- | --- | --- | --- |
| 看时间线、实时流、在场、引用、产物 | ✓ | ✓ | ✓ | ✓ |
| 发聊天消息（人 → 人） | — | ✓ | ✓ | ✓ |
| 给 Agent 发消息（发起/排队 Run） | — | ✓ | ✓ | ✓ |
| 答复自己发起的 Run 的确认、取消自己的排队 | — | ✓ | ✓ | ✓ |
| 答复他人 Run 的确认、取消任意 Run | — | — | ✓ | ✓ |
| 重新生成 / 回退 / 压缩 / 清空上下文 / 分叉 | — | — | ✓ | ✓ |
| 分享、改角色、移除成员、删除会话 | — | — | — | ✓ |
| 给 Run 反馈（本来就按人） | ✓ | ✓ | ✓ | ✓ |

- 非成员访问任何会话/运行/流接口，一律与不存在同样返回 404（「会话不存在」或统一「会话不存在或无权访问」，保持不泄露）。
- **不提供免登录/公开链接**：分享对象必须是同工作区、已登录的成员（本地/OIDC/企微 SSO 登录进来的成员同样适用）。
- 管理端 ADMIN 是否自动可见所有会话（合规查看）——待拍板，默认不自动。

### 4.2 委托身份与权限上限（地基）

- `runs` 新增 `initiator_user_id`（触发类 Run 用触发器创建者；历史数据回填会话所有者）。`startRun` 记录发起人；`QUEUED_MESSAGE` 与 `USER_MESSAGE` 载荷写发送人 `{userId, displayName}`。
- `executeRun` 的 `userId` 从 `session.userId` 改为 **Run 的发起人**：贯通 `ContextAugmenter`（个人记忆注入/`memory_save`）、工具上下文、确认卡与审计的操作者。当前写进会话所有者个人记忆的问题会随共享暴露，必须一起改。
- 有效权限原则：**发起人权限 ∩ Agent 授权范围**。RC3 先不改工作区级资源模型（知识库、插件仍按工作区），先把「以谁的身份」贯通；资源级刻度以后接同一条链，不用再改运行链路。
- 确认与取消：参与者只能答复/取消自己发起的 Run；编辑者/所有者可操作会话内任意 Run；确认事件记录答复人。

### 4.3 Chat mode 与人类消息

- 新增会话事件 `CHAT_MESSAGE`（`type VARCHAR(32)` 够用）：载荷 `{senderId, senderName, content, mentions[]}`。**只写 `session_events` 和实时通道，不建 Run、不进 `messages`、不参与模型上下文历史**（除摘要）。
- 前端 Composer 提供发送目标：「发给 Agent」（默认）/「和成员聊天」；聊天模式下只有显式 `@Agent`（或 `@Pi` 之类的 Agent 提及）才转为发起 Run。模式按「人 × 会话」记住（Roam 做法），第一版可先仅本机记忆。
- Agent 听未读聊天：下一次给 Agent 的输入里附上一段 `<聊天记录>`（发言人行，最多 100 条，超出计条数），位置放在用户消息块之前；发送成功后把「已听到」水位推进到已投递的最后一条（`sessions.chat_heard_event_id`）；失败的发送不推进。系统提示补充一段如何读这段记录。
- 单写者不受影响：只有发给 Agent 的消息才走 `startRun` / 排队；人类聊天只是展示写入。多人同时 @Agent 仍按到达顺序排队，排队卡片显示发送人，只能被本人或编辑者/所有者取消。
- 对模型上下文的发言归属：同一会话多个真人发言时，`messages` 记 `sender_user_id`（或至少在历史里给非所有者发言加姓名前缀）——是否需要、怎么加，待讨论。

### 4.4 在场与实时通道

- 新增内核内存态 `SessionEventHub`（按 `sessionId` 的订阅列表，与 `RunEventHub` 同风格）+ SSE `GET /api/v1/sessions/{sessionId}/events/stream?afterId=`：先从 `session_events` 回放 `afterId` 之后的事件，再接实时事件（新持久化事件、`presence.updated`）。
- Token 级流式仍走现有 `GET /api/v1/runs/{runId}/events`：有活跃 Run 时，在场成员都能订阅同一个 Run 的 SSE（按会话访问权鉴权，不再要求所有者）；成员进入会话时用 `activeRunId` 重连。
- 在场 = 持有会话 SSE 连接：连接即加入、断开即离开，不落库、不超时（Roam 的 `SessionPresence`）；事件只带人数与首批名字（如 `{count, names}`），避免大房间广播全量名单。
- 多实例边界：`RunEventHub`、`SessionEventHub`、会话锁都是单实例内存态，聊天 Run 本身目前也不支持多实例；多实例时统一换 Redis Pub/Sub。需要在部署文档里写明单实例前提。
- 移除成员/改角色：立即注销其会话订阅，后续请求按新角色判定；已有 SSE 连接断开。

### 4.5 可寻址与分享体验

- 工作台路由化（补 ADR-0027 Phase 3）：`/chat/:sessionId` 即会话地址，刷新/直达/后退可用；复制链接发给同工作区成员就是分享入口。无权限打开只显示统一的无权限提示，不暴露会话是否存在。
- 会话侧栏：除了「我的会话」显示「共享给我的」（或合并列表加所有者/角色标记）；搜索同时覆盖两类。会话详情返回我的角色、所有者、成员数。
- 分享弹窗（仅 Owner）：同工作区成员搜索（新增普通登录成员可用的成员目录接口，只回 `id/displayName`，限定本工作区）、选角色、已分享成员列表、改角色、移除。
- `@` 提及第一版：`@Agent`（聊天模式下唤起 Agent）与 `@成员`（消息内显示高亮，不做站内通知；后续可接企微/站内提醒）。知识文档、文件等对象提及不在本主线第一版。
- 会话级派生数据跟着共享：纪要（`session_summaries`，会话级）成员可见；长期记忆分个人/共享（个人记忆按发起人，共享记忆本来就工作区级）；引用/产物/反馈按会话可见。
- 外部运行底座（ACP）：迁移为「共享会话」前先确认外部底座会话绑定在会话而非用户上、且确认答复人可正确记录；沙箱权限档由管理端配置，不随成员角色变化。

### 4.6 数据模型草案（新迁移，只增不改）

- `session_members(id, session_id, user_id, role, invited_by, created_at, updated_at)`，`UNIQUE(session_id, user_id)`，索引 `(user_id, session_id)`；Owner 不入表（用 `sessions.user_id`）。
- `runs.initiator_user_id BIGINT NULL`；历史迁移回填 `sessions.user_id`。
- `sessions.chat_heard_event_id BIGINT NULL`（Agent 已听到的聊天水位）。
- `session_events` 新增类型 `CHAT_MESSAGE`；`USER_MESSAGE` / `QUEUED_MESSAGE` 载荷加发送人字段。`messages` 是否需要 `sender_user_id` 待定。
- 迁移时间戳用 `V<yyyyMMddHHmmss>__desc.sql`（14 位），只新增。

### 4.7 API 草案（新增/变更）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/sessions` | 登录 | 返回我的 + 共享给我的；`SessionView` 增 `ownerUserId/ownerName/role/memberCount`（字段名待定） |
| GET | `/api/v1/sessions/search` | 登录 | 覆盖共享给我的会话 |
| GET | `/api/v1/sessions/{id}` | 会话成员 | 任何角色；非成员 404 |
| GET | `/api/v1/sessions/{id}/members` | 会话成员 | 成员及其角色、所有者 |
| POST | `/api/v1/sessions/{id}/members` | Owner | `{userId, role}`；审计 `session.member.add` |
| PATCH | `/api/v1/sessions/{id}/members/{userId}` | Owner | `{role}`；审计 `session.member.update` |
| DELETE | `/api/v1/sessions/{id}/members/{userId}` | Owner | 审计 `session.member.remove` |
| GET | `/api/v1/members/directory?q=` | 登录 | 本工作区成员目录（只回 id/displayName），供分享与 `@` 选人 |
| POST | `/api/v1/sessions/{id}/chat-messages` | Participant+ | `{content, mentions?}` → 写 `CHAT_MESSAGE` 并推送；不建 Run；审计 `session.chat`（可选） |
| POST | `/api/v1/sessions/{id}/runs` | Participant+ | 现有；载荷可带发送人/提及，Run 记 `initiator_user_id` |
| GET | `/api/v1/sessions/{id}/events/stream?afterId=` | 会话成员 | SSE：`session_events` 回放 + 实时事件 + `presence.updated` |
| GET | `/api/v1/runs/{runId}/events` | 会话成员 | 从「Run 所有者」放宽到会话成员（按角色：Viewer 也可看流） |
| POST | `/api/v1/runs/{runId}/confirm`、`/cancel` | 见 4.1 | 确认/取消按角色与发起人判定，记录答复人 |

其余 `reset/compact/rewind/fork/regenerate/delete/feedback` 按 4.1 的角色量表从 `findOwned` 迁到会话访问判定。

### 4.8 权限与审计落点

- 新增内核内 `SessionAccess`（或 `ChatService` 私有方法收口）：`require(sessionId, workspaceId, userId, tick)` 返回会话与我的角色；`ChatService` 所有入口、`RunController` 的 SSE/确认/取消都经过它。拒绝保持 404 语义。
- 审计新增动作：`session.member.add/update/remove`（含 before/after：角色、被授权人，脱敏无敏感字段）；`run.start` / `run.confirm` / `run.cancel` 沿用 `@AuditAction`，操作者是实际登录人（由 `AuthFilter` 注入，本身已是发起请求的人）。
- `session_events` 中 `USER_MESSAGE`/`QUEUED_MESSAGE`/`CHAT_MESSAGE` 均带发送人；时间线显示发送人姓名。

### 4.9 前端

- web 路由化（ADR-0027 Phase 3）：引入 React Router，`/chat/:sessionId`，刷新/后退/直达可用；分享链接即会话 URL。
- 会话侧栏分组/角标（我的、共享给我的），显示所有者与角色；会话头部显示成员/在场头像与「分享」按钮（Owner）。
- 时间线：聊天消息按发送人样式显示并加「聊天」标记（新增 `TimelineItem` 的 `chat` 类型）；多人会话里 Agent 提问/排队卡片显示发送人；Viewer 只读视图。
- Composer：发送目标切换（对 Agent / 对成员）+ `@` 提及（Agent、成员）；Viewer 隐藏输入区；无权限操作不渲染并给出统一提示。
- 分享弹窗：成员搜索、角色选择、成员列表、改角色/移除、复制链接。
- 所有新增页面元素仍只从 `@plugento/ui` 导入；白蓝企业风。

## 5. 分阶段建议

**Phase A · 共享地基（先做，最小可演示）**
- `session_members` + `SessionAccess` + 角色量表；`runs.initiator_user_id` 与运行身份贯通；审计动作。
- web 路由化 `/chat/:sessionId`；会话侧栏共享分组；分享弹窗与成员目录接口；`@Agent` 在多人场景下不需要（此时大家直接发消息都是给 Agent）。
- 验收：工作区成员 B 被 A 分享为 Viewer/Editor 后能打开链接看到同一会话；非成员 404；B 发起的 Run 的确认/记忆按 B；重置/压缩/删除仅 Owner（或按表）。
- 不做实时通道也能用（刷新可见）；这步把权限和归属做对。

**Phase B · 多人对话与在场**
- `CHAT_MESSAGE` 事件 + `SessionEventHub` + 会话 SSE + presence；Composer 发送目标切换与 `@Agent`；未读聊天摘要；确认/取消多人规则；移除成员断开订阅。
- 验收：两人同时在线看到对方在场和聊天消息；聊天不触发 Run；`@Agent` 排队带发送人；Agent 下一次回答能看到未读聊天摘要；确认卡多人判定正确。

**Phase C · 体验完善（可裁剪）**
- `@成员` 高亮、消息作者头像、在场名字；会话搜索结果带角色；外部 ACP 底座的共享会话回归与确认人验证；可选通知。

## 6. 风险与待拍板

**已拍板（2026-12-24）**：角色四档量表按 §4.1 执行；接受 Phase A 不做实时（仅 REST/刷新）、Phase B 上会话 SSE 与在场；ADMIN 不自动可见会话（必须被分享）；`@成员` 第一版只高亮不通知；第一版不做所有者转移与主动退出，移除成员时取消其在队列中的 Run 并记 `NOTICE`；模型历史中的用户消息按发送人加「姓名：」前缀（不加 `messages` 列）。

**原始待拍板项（保留备查）**
1. 角色是否就用「查看者 / 参与者 / 编辑者 / 所有者」四档（还是收敛成三档）？谁能确认写操作——发起人本人即可，还是必须 Editor+？
2. Phase A 先不做实时（只靠刷新），Phase B 再上 SSE/在场，是否接受？
3. 管理端 ADMIN 是否自动能看到/管理所有会话（合规视角），还是必须被分享？
4. `@成员` 第一版只做高亮、不做通知，是否可接受？
5. 是否允许转移所有者 / 成员主动退出？被移除成员排在队列里的消息如何处理（建议：取消并记 NOTICE）？
6. 多人会话里给模型的用户消息是否要加「发送人姓名」前缀？

**风险**
- **单实例前提**：会话锁、`RunEventHub`、新增 `SessionEventHub` 都是 JVM 内存态；今天聊天 Run 本身就不支持多实例。协作放大这一点，部署文档要写明；多实例时统一换 Redis Pub/Sub。
- **委托身份贯穿面**：`executeRun` 里把 `userId` 从会话所有者改成 Run 发起人会触及 ContextAugmenter（个人记忆）、工具上下文、审计、确认；需要逐一核对现有以 `session.userId` 取用户的地方，避免遗漏导致越权或记忆写错人。
- **共享后的可见性**：纪要是会话级、个人记忆按人、反馈按人、产物/引用跟会话；要逐个确认「共享会话」后哪些数据对新成员可见，不能顺带泄露所有者个人记忆。
- **外部运行底座**：ACP 会话状态、沙箱文件、`session/request_permission` 自动答复；共享前要验证确认人与角色判断在 `plugento-external-agent` 路径也生效。
- **实时连接清理**：移除成员/改权限后必须断开其 SSE 订阅；否则已建立的流仍能看后续事件。
- **`@Agent` 解析歧义**：聊天里打 `@Agent` 才转给 Agent，规则要明确（UI 插入固定 token vs 文本解析），避免误触发写操作。

## 7. 明确不在本主线（RC3 另议）

- 免登录/公开分享链接、跨工作区协作、组织多租户。
- 通用对象级 ACL / 自定义权限矩阵（先做会话角色 + 委托身份；资源刻度以后接）。
- 消息编辑/撤回、站内通知中心、协同编辑（canvas/markdown）、语音。
- 前端组件级 UI 扩展点（方向 4）、工具命名空间渐进披露（方向 5）、沙箱 HTML 产物（方向 6）——可并行但不占团队协作主线。

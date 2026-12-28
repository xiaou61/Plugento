# ADR-0054 · 会话分支协作（主线 + 分支 + 采纳到主线）

- 状态：Accepted（2026-12-28 落地最小切片，扩展 ADR-0030 / ADR-0034；完整机制见 ADR-0055）
- 日期：2026-12-28
- 相关：[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0030](ADR-0030-session-journal-and-context-lifecycle.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)

## 背景

会话共享后仍然只有一条线性时间线：多 Agent 或多人在同一会话里并发跑 Run / 改产物，缺少隔离；虽然已有 `forkSession`，但它只是复制为独立副本（标题 ` · 副本`、无父子关系、无合并语义），侧栏把它当成另一个普通会话，无法体现「主线—分支—采纳」的协作关系。用户要求多 Agent 协作时每个 Agent/人基于主线某个节点维持自己的分支，不能直接改现有分支。

## 决策

1. **数据模型（最小切片）**：`sessions` 增加 `parent_session_id`、`base_event_id`、`branch_status`（主线为 NULL；分支为 `ACTIVE` / `MERGED`）、`merged_at`。分支仍是一条普通 `sessions` 记录，复用现有事件、消息、Run 队列、权限、产物与删除逻辑；`SessionView` 增加 `parentSessionId`、`baseEventId`、`branchStatus`。
2. **fork 升级为创建分支**：`POST /api/v1/sessions/{sessionId}/fork` 保留原 URL 与事件复制语义，但记录 `parent_session_id=源会话`、`base_event_id=throughEventId`（未指定则取源会话当前最大事件 id）、`branch_status=ACTIVE`，标题追加 ` · 分支`（原 ` · 副本`）；新分支归执行创建的用户（Owner），不复制 `session_members`（沿用现有隐私边界）；删除主线会话时把直接子分支的 `parent_session_id/base_event_id/branch_status/merged_at` 清空，避免悬空指针。
3. **写者隔离**：每个分支是独立会话，拥有自己的事件时间线、上下文、Run 队列（沿用 ADR-0030 / ADR-0034 同会话单写者）、产物与运行环境；分支内操作不会修改主线或其他分支。主线本身不自动合并分支的任何事件。
4. **采纳到主线**：`POST /api/v1/sessions/{sessionId}/merge`（`sessionId` 为分支会话）：
   - 当前用户需为分支 `Editor+`，且为主线 `Editor+`；主分支或已采纳（`MERGED`）的分支返回 400。
   - 采纳不复制原始事件/消息、不搬移文件、不改写主线上下文；只在主线追加一条 `NOTICE(kind=branch-merged)` 事件（payload：`branchSessionId`、`branchTitle`、`baseEventId`、`summary`、`artifactNames`、`mergedBy`、`mergedByName`、`message`），并广播会话事件；分支更新为 `branch_status=MERGED`、`merged_at=now`。
   - `summary` 取分支最近一条助手消息截断；`artifactNames` 取该分支 `files(kind=ARTIFACT)` 的文件名列表；`message` 为可直接展示的摘要文本。
   - 审计动作 `session.branch.merge`（描述「采纳分支到主线」，`targetType=session`）；`session.fork` 描述调整为「创建分支会话」。
5. **前端体现**：
   - 顶栏按钮与消息操作改为「创建分支」「从此创建分支」；分支会话顶栏显示 `分支 · 来自主线「<主线标题>」` 与状态（已采纳），并提供「返回主线」（打开主线会话）与「采纳到主线」（分支 ACTIVE 且为 Editor+，`Popconfirm` 确认；成功后刷新列表并跳到主线看到采纳事件）。
   - 侧栏把分支缩进挂在所属会话下（按 `parentSessionId` 组装树，支持嵌套分支；父会话不可见时按普通行展示并带分支标记），分支行显示「分支」/「已采纳」小标；搜索为空时按 Agent 分组树展示，搜索中仍平铺展示。
   - 主线时间线把 `NOTICE(kind=branch-merged)` 渲染为普通成功/信息提示条（沿用现有 `NoticeRow`）。
6. **范围边界（本切片不做）**：工作流 / 子 Agent 委派自动创建分支、事件级/文件级自动合并与冲突处理、分支间 cherry-pick、分支成员自动继承、跨用户分支自动可见、分支独立配额。后续按 ADR 迭代扩展。

## 后果

- 正面：多 Agent/多人可以从同一节点各自开分支，互不覆盖；主线通过显式「采纳」吸收成果并留下可追溯的 `NOTICE` 与审计记录；复用现有会话/Run/SSE/权限实现，改动面小且向后兼容（旧会话 `parent_session_id` 为空即主线）。
- 代价：新增 4 个 `sessions` 列与 1 个接口；分支仍是复制事件的快照，分支之间不共享后续消息；采纳只回填摘要和产物文件名，不把分支消息并入主线上下文；分支的可见性仍受现有会话归属/分享规则约束（默认仅创建者可见，需显式分享给协作者）。
- 约束：分支/主线权限均经 `SessionAccess` 判定；主线上追加采纳事件必须走 `SessionEventHub` 广播；分支 README/接口变更需同步 `data-model.md`、`api.md`、`ux.md`。

## 备选方案与否决原因

- 保留 fork 仅改文案：没有父子关系与采纳语义，无法体现多 Agent 协作，否决。
- 在同一条会话内并发多写者：与 ADR-0030 单写者队列冲突且无法保证上下文/产物一致性，否决。
- 采纳时把分支事件/消息整体复制进主线：污染主线上下文、产生重复消息与引用 id 问题，先不做；只回填摘要 + 产物名字，后续再评估 cherry-pick。
- 新增独立 branches 表：当前只需父子字段与状态，独立表增加 join/迁移成本，最小切片先用 `sessions` 自关联。

## 参考

- 实现：`backend/plugento-kernel/.../ChatService.java`（`forkSession`、`mergeBranch`）、`SessionMapper.java`、`SessionController.java`、迁移 `V20261228170000__session_branches.sql`
- 前端：`frontend/apps/web/src/features/sessions/SessionSidebar.tsx`、`features/chat/useChatSession.ts`、`ChatHeader.tsx`、`App.tsx`、`sessions/api.ts`、`packages/core/src/types.ts`
- 测试：`SessionCollaborationIntegrationTest#sessionBranchesCreateAndMerge`、`App.test.tsx`、`SessionTimeline.test.tsx`

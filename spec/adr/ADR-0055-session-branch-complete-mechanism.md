# ADR-0055 · 会话分支协作完整机制（成员继承、工作流自动分支、cherry-pick/产物合并、分支配额）

- 状态：Accepted（2026-12-28 落地，扩展 ADR-0054）
- 日期：2026-12-28
- 相关：[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0054](ADR-0054-session-branch-collaboration.md)、[ADR-0030](ADR-0030-session-journal-and-context-lifecycle.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)

## 背景

ADR-0054 的最小切片只有单用户分支与摘要式采纳：跨用户看不到别人的分支、协作成员不同步、工作流/子 Agent 委派不会自动建分支、采纳只回填摘要与产物文件名（不复制文件、不能 cherry-pick 消息、无冲突处理），也没有分支级 Token 配额。用户要求补全为较完整的机制。

## 决策

1. **成员继承与传播**：`createBranch` 创建分支时复制父会话成员（排除创建者；父 Owner 若不是创建者则自动成为分支 `EDITOR`，保证主线 Owner 自动可见/可审阅/可采纳），分支 Owner 仍为创建者；之后父会话的成员新增/改角色/移除/退出/所有者转移在 `ChatService` 内递归传播到所有子分支（跳过作为子分支 Owner 的用户；移除时同时驱逐该用户在子分支的 SSE）。分支成员数随复制/传播自然变化；列表可见性沿用 `session_members` 规则，前端侧栏按 `parentSessionId` 把跨用户可见分支缩进挂在父会话下。
2. **工作流 / 子 Agent 委派自动建分支**：`workflow_runs` 增加 `source_session_id BIGINT NULL`；`WorkflowApi.startRun` 增加可选 `sourceSessionId`（控制器 `POST /api/v1/admin/workflows/{id}/run` body 增加 `sourceSessionId`；启动时要求触发者对来源会话 `Editor+`）。`sourceSessionId` 非空时，每个 `agent` 步骤不再新建普通会话，而是调用 `ChatApi.createBranch(..., sourceSessionId, null, title, null, agentProfileId)` 从来源主线自动创建分支（分支 Agent 覆盖为步骤指定 Agent，标题 `工作流「<名称>」· <步骤名>`），分支保留为 `ACTIVE` 供审阅后再显式采纳；未设置 `sourceSessionId` 时保持原独立会话行为。
3. **采纳增强（cherry-pick + 产物自动合并 + 冲突策略）**：
   - `POST /api/v1/sessions/{sessionId}/merge` body 扩展为 `{cherryPickEventIds?: number[], artifactConflictPolicy?: "RENAME"|"SKIP"|"REPLACE"}`，默认策略 `RENAME`；返回 `BranchMergeResult{branch, cherryPickedEvents, mergedArtifacts, renamedArtifacts, skippedArtifacts, conflicts}`（压缩包/摘要同时写入主线 `NOTICE(kind=branch-merged)` payload）。
   - **产物合并**：分支 `files(kind=ARTIFACT)` 自动合并到主线：无同名 → 复制实体文件到 `artifacts/merged/branch-<id>/<uuid>__<name>` 并登记新 `files` 行（满足 `uk_files_storage_key` 唯一约束）；同名且 sha256 相同 → 跳过；同名不同内容 → 记冲突并按策略处理：`RENAME`（默认）以 `原名 (分支<id>).ext` 复制、`SKIP` 跳过、`REPLACE` 复制实体文件后用新 `storage_key` 覆盖主线同名产物登记（旧文件物理保留）。
   - **事件 cherry-pick**：`cherryPickEventIds` 仅允许分支内 `USER_MESSAGE`/`ASSISTANT_MESSAGE` 事件（存在性与类型在采纳前整体校验，最多 50 条）；按分支事件 id 升序把对应消息复制进主线 `messages`（`run_id` 置空）并在主线追加同类型事件（payload 重映射 `messageId` 并带 `cherryPickedFromBranchId`/`cherryPickedFromEventId`），广播会话 SSE；不改写分支原始事件。
   - 采纳仍要求分支 `Editor+` 且主线 `Editor+`、仅 `ACTIVE` 分支可采纳；重复采纳/主线会话返回 400；审计 `session.branch.merge`。
4. **分支独立配额**：`sessions` 增加 `branch_token_limit_m DECIMAL(12,6) NULL`（单位 M，NULL/0 表示不限），`createBranch`/`POST /fork` 可在 body 传 `tokenLimitM`，另提供 `PATCH /api/v1/sessions/{sessionId}/branch` `{tokenLimitM}`（分支 `Editor+`；非分支 400；审计 `session.branch.update`）；`ChatService` 在 `startRun`、`regenerateLast`、`dispatchNextQueued` 校验分支配额：`usage_records` 关联该分支会话内 Run 的累计 tokens（`prompt+completion`）达到上限即抛 `QuotaExceededException`（HTTP 429），与 Agent 共享/用户配额叠加生效，不影响主线或其他分支。
5. **范围边界**：不实现跨兄弟分支直接 cherry-pick（通过嵌套分支/合并到父分支间接完成）、不做事件级自动合并（默认仅摘要+产物+可选 cherry-pick）、不做产物删除同步/跨分支文件系统工作区隔离、不做分支配额多窗口（仅分支生命周期总额度）。

## 后果

- 正面：多 Agent/多人协作形成完整闭环——成员自动继承与传播、工作流自动建分支、采纳可带产物/消息并按策略解冲突、分支有独立预算；所有状态仍落在 `sessions/files/messages/session_events`，复用现有权限、审计、SSE、配额与前端树形展示。
- 代价：`sessions` 增加 1 列、`workflow_runs` 增加 1 列及新迁移；成员变更/采纳逻辑变长；产物合并需要复制文件并写盘（失败会中止采纳并返回错误）；工作流来源会话权限要求触发者为 Editor+。
- 约束：新增迁移只增不改；`uk_files_storage_key` 唯一约束不得破坏（复制文件生成新 key）；成员传播沿 `parent_session_id` 递归且必须跳过子分支 Owner；`SessionView` 新增 `branchTokenLimitM`。

## 备选方案与否决原因

- 分支成员动态继承（不复制 `session_members`）：需要递归 SQL 与权限判定改造，成员数/列表查询复杂；选择创建时复制 + 变更传播，语义直观且可审计。
- 产物直接复用分支 `storage_key`：违反 `uk_files_storage_key` 唯一键，否决；改为复制实体文件到 `merged/branch-<id>/`。
- 采纳默认整段复制分支事件：污染主线上下文并产生引用/消息冲突，否决；保留摘要默认 + 显式 cherry-pick。
- 分支配额复用 Agent 配额表：无法表达分支生命周期总额度且与 Agent 共享配额语义冲突，否决；用 `sessions.branch_token_limit_m` + 会话维度用量统计。

## 参考

- 实现：`ChatService.java`（`createBranch`/`mergeBranch`/`updateBranchQuota`/`copyParentMembersToBranch`/`propagateMemberToBranches`/`ensureBranchQuota`）、`SessionMapper.java`、`FileMapper.java`、`UsageRecordMapper.java`、`SessionController.java`、`WorkflowService.java`、`WorkflowRunMapper.java`、迁移 `V20261228180000__branch_quota_and_workflow_source.sql`
- 前端：`apps/web/src/features/sessions/SessionSidebar.tsx`、`features/chat/ChatHeader.tsx`、`features/sessions/api.ts`、`packages/core/src/types.ts`、`apps/admin/src/features/workflow/*`
- 测试：`SessionCollaborationIntegrationTest#sessionBranchesCreateAndMerge`、`WorkflowIntegrationTest#workflowAutoCreatesBranchesFromSourceSession`

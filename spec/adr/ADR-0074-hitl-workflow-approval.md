# ADR-0074 · HITL 审批节点增强：会签/或签、转交、审批意见与超时自动拒绝

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[security-and-config](../operations/security-and-config.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)、[ADR-0051](ADR-0051-workflow-conditional-branches.md)、[ADR-0072](ADR-0072-deployment-topology-single-instance.md)

## 背景

主题 #118「全链路权限治理与 HITL 审批升级」要求把人工审批做成企业级闭环。rc.4 工作流的 `approval` 步骤只有最小实现：任意审批（实际只能经 `/api/v1/admin/**` 由 ADMIN 点击）只有通过/拒绝，没有指定审批人、审批意见、转交、会签/或签与超时处理；普通成员无法参与审批，审批结果也无法说明「谁、以什么意见、在什么时间」做出的。运行时步骤表 `workflow_run_steps` 只有步骤状态与 `output_text`/`error_message`，没有审批过程记录。

## 决策

### 1. 审批节点配置（`steps_json` 中 `approval` 步骤的可选字段）

| 字段 | 取值 | 说明 |
| --- | --- | --- |
| `approvalMode` | `ANY`（默认）/ `ALL` | 或签：任一审批人通过即通过；会签：全部指定审批人通过才通过（`ALL` 必须至少指定一名审批人） |
| `approverUserIds` | 工作区成员 ID 数组（≤20，去重，须为当前工作区成员） | 为空/缺省 = 未指定审批人，仅 `ADMIN` 可审批（保持旧口径） |
| `timeoutMinutes` | 1~1440 | 审批等待超时（分钟），超时自动拒绝；缺省不超时 |

- 校验在 `WorkflowService.validate`：审批人经 `AccountApi.getMemberDetail` 校验存在性（`plugento-workflow` 新增对 `plugento-account` 的 `.api.` 依赖，`ModularityTest` 白名单同步登记）；非法模式/超时/审批人返回 400。
- `WorkflowApi.StepInput` / `StepView` / `RunStepView` 增加上述字段与 `approval` 运行态视图；非审批步骤不携带。

### 2. 运行态存储与视图

- 迁移 `V20261231180000__workflow_approval_state.sql`：`workflow_run_steps` 增加 `approval_json TEXT NULL`。
- `approval_json` 结构（`ApprovalState`）：`{mode, approverUserIds, timeoutMinutes, pendingApproverUserIds, approvedUserIds, records:[{userId, action, toUserId, comment, at}]}`；`action` ∈ `APPROVE` / `REJECT` / `TRANSFER` / `TIMEOUT_REJECT`。
- `startRun` 创建步骤时按定义初始化审批态（`pendingApproverUserIds = approverUserIds`）；进入 `WAITING_APPROVAL` 时记录 `startedAt` 用于超时计算。历史运行无 `approval_json` 时按 `ANY` + 未指定审批人处理（向后兼容）。
- `RunStepView.approval` 输出 `ApprovalStateView{mode, approverUserIds, timeoutMinutes, pendingApproverUserIds, approvedUserIds, records}`，用于运行详情与审计追溯。

### 3. 审批判定、授权与并发

- `decideStep(workspaceId, userId, runId, stepIndex, approve, comment)`（原 5 参签名保留为默认重载，`comment` 可选、trim 后 ≤500 字符）：
  - 授权：`pendingApproverUserIds` 非空时仅列表内成员可审批；为空（未指定审批人）时仅 `ADMIN` 可审批；非审批人 403（`AccessDeniedException`），同一步骤重复审批 400。
  - **ANY**：首个通过即通过（步骤 `COMPLETED`，运行迁移到下一步或结束）；任一拒绝立即失败（步骤 `REJECTED`，运行 `FAILED`，`errorMessage = 审批被拒绝：<步骤名>：<意见>`）。
  - **ALL**：通过时把用户加入 `approvedUserIds` 并记录 `APPROVE`；全部 `pending` 均通过才通过，部分通过保持 `WAITING_APPROVAL`、启动线程再次 `transition WAITING_APPROVAL → RUNNING` 后才继续；任一拒绝立即失败。
  - 乐观并发：步骤更新走 `WorkflowRunStepMapper.updateApprovalIfUnchanged`（条件：`status = WAITING_APPROVAL` 且 `approval_json` 未被并发修改），冲突返回 400「审批状态已变化，请刷新后重试」，避免会签/转交互相覆盖；步骤更新与运行 `transition` 在同一事务内，任一步失败整体回滚。
  - 审计：`@AuditAction workflow.run.decide`（targetType=workflow-run），`AuditChanges` 记录前后状态、`approvedCount` 与 `comment`（非敏感）。

### 4. 转交

- `transferStep(workspaceId, userId, runId, stepIndex, toUserId, comment)`：当前审批人把待审批步骤转交给同工作区 `ACTIVE` 成员；不能转交本人、不能转交给已在 `pending` 的成员、目标不存在/停用 400；`ALL` 中已通过（已将 userId 加入 `approvedUserIds`）的成员不可再转交。
- 语义：以「替换 `pendingApproverUserIds` 中的转交人」实现（未指定审批人时收敛为 `[toUserId]`），不修改工作流定义；追加 `TRANSFER` 记录（`userId`=转交人、`toUserId`=目标、`comment`）；审计 `workflow.run.transfer`。

### 5. 超时自动拒绝

- `WorkflowService.expireOverdueApprovals()`（`reapStaleSafely` 每 60 秒调用，测试可直接调用）扫描 `WAITING_APPROVAL` 且当前审批步骤 `timeoutMinutes` 非空、`startedAt + timeoutMinutes` 已到的运行：运行条件迁移 `WAITING_APPROVAL → FAILED`（`审批超时自动拒绝：<步骤名>`），步骤置 `REJECTED`（`审批超时自动拒绝`），追加 `TIMEOUT_REJECT` 记录（`userId=0` 表示系统）。
- 只做超时自动拒绝，不做超时升级/自动通过（升级到上级留待后续）。

### 6. 接口（成员可用 + 管理端）

- 新增 `WorkflowApprovalController`（`/api/v1/workflow-approvals/**`，登录成员可用，模块未启用 404；授权在服务层按 pending 列表/ADMIN 判定，不依赖 `/api/v1/admin/**` 前缀）：
  - `GET /pending?page=&size=` 我的待审批（当前步骤 `pending` 含自己且未通过；或无指定审批人且为 ADMIN；按运行 id 倒序分页返回 `WorkflowRunView`）；
  - `POST /{runId}/steps/{stepIndex}/decision` `{approve, comment?}`（审计 `workflow.run.decide`）；
  - `POST /{runId}/steps/{stepIndex}/transfer` `{toUserId, comment?}`（审计 `workflow.run.transfer`）。
- 管理端 `WorkflowController`：`POST /api/v1/admin/workflow-runs/{id}/steps/{stepIndex}/decision` 支持 `comment`，新增 `POST .../transfer`；原路径仍仅 ADMIN（AuthFilter）。

### 7. 本期不包含

IM（企业微信/钉钉/飞书）与邮件审批推送、渠道内同意/拒绝回调、超时升级到上级、前端管理页的审批配置/意见/转交表单（TS 类型与 API 客户端字段已同步）留在 #118 后续。

## 后果

- 正面：审批节点支持指定审批人、或签/会签、审批意见、转交与超时自动拒绝；普通成员可通过 `/api/v1/workflow-approvals/**` 参与审批，审批过程（谁在何时通过/拒绝/转交及意见）完整留痕在 `approval_json` 与审计日志；未指定审批人的旧工作流行为不变。
- 代价：`plugento-workflow` 新增对 `plugento-account` API 的依赖并在 `ModularityTest` 登记；审批态更新依赖单行条件更新（高并发会签冲突时返回 400 让用户刷新重试）；超时回收 60 秒粒度。
- 约束：审批人必须是当前工作区成员；`ALL` 必须指定审批人；超时自动拒绝不可配置为自动通过。

## 备选方案与否决原因

- 新建独立审批记录表：增加表、迁移与查询成本；单步审批态用 `approval_json` 就能原子更新并随运行步骤返回，满足当前单实例/小规模审批。
- 在控制器层按 `/api/v1/admin/**` 限制审批：普通成员无法审批，HITL 只能管理员操作，不符合企业审批场景；改为成员接口 + 服务层授权。
- 只支持会签不区分或签：与旧「任意管理员通过即通过」行为冲突；保留 `ANY` 为默认值。

## 参考

- [ADR-0045 多 Agent 工作流编排](ADR-0045-multi-agent-workflow-orchestration.md)
- [ADR-0051 工作流条件分支](ADR-0051-workflow-conditional-branches.md)
- [api.md](../api/api.md)
- [data-model.md](../architecture/data-model.md)

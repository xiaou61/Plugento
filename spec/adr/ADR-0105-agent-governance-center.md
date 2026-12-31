# ADR-0105 · Agent 治理中心

- 状态：Accepted
- 日期：2026-12-31
- 相关：[Agent 与技能](../agents/agents-and-skills.md)、[API 约定](../api/api.md)、[数据模型](../architecture/data-model.md)、[前端 UX](../frontend/ux.md)、[审计与追踪](../operations/audit-and-tracing.md)、[ADR-0001](ADR-0001-microkernel-slots-and-sdks.md)、[ADR-0033](ADR-0033-multi-window-shared-user-token-quotas.md)、[ADR-0074](ADR-0074-hitl-workflow-approval.md)、[ADR-0089](ADR-0089-run-anomaly-insight.md)、[ADR-0093](ADR-0093-cost-guard-pricing-and-budgets.md)、[ADR-0096](ADR-0096-agent-versioning-and-release-gate.md)

## 背景

0.0.2-rc.1 起，Agent 已具备版本快照/发布门禁/灰度/回滚（ADR-0096）、通用 ACL、多窗口 Token 配额（ADR-0033）、成本预算（ADR-0093）、评测中心（ADR-0049/ADR-0095）、运行异常巡检（ADR-0089）、操作审计与工作流人工审批（ADR-0074），但这些能力分散在各自页面，缺少企业「agent governance」视角：谁拥有这个 Agent、它的风险等级与自主等级是什么、最近一次评审是什么时候、关联了哪些工具/知识库/配额/预算/评测、最近有没有运行异常、哪些治理检查项没通过，以及高危工具调用是否需要两位管理员确认。

本主题（R2-8）的目标是做一个**聚合型**治理中心：只聚合既有 ACL / 策略 / 配额 / 版本 / 评测 / 异常 / 审批能力，新增少量元数据表，**不造第二套权限系统**，并与后续 R2-1 Agent Card / R2-6 Agent 身份共享同一份治理元数据。

## 决策

1. **每 Agent 治理元数据表 `agent_governance_profiles`**（`agent_profile_id` 唯一）：`owner_user_id`（负责人，可空）、`risk_level`（`LOW`/`MEDIUM`/`HIGH`，默认 `MEDIUM`）、`autonomy_level`（`READ_ONLY_AUTO`/`WRITE_CONFIRM`/`DUAL_CONFIRM`，默认 `WRITE_CONFIRM`）、`review_cycle_days`（默认 90，范围 1~3650）、`last_reviewed_at`/`last_reviewed_by`/`review_note`（最近评审）。没有治理档案的 Agent 读取时按默认值展示（且工具网关继续沿用工作区 POLICY 槽位，不改变既有行为）；首次 `PUT` 治理档案或记录评审时懒创建。
2. **变更评审单表 `agent_governance_change_requests`**：`agent_profile_id / workflow_id / workflow_run_id / status(PENDING/APPROVED/REJECTED) / proposed_json / note / created_by / resolved_*`。审批流程完全复用可选工作流模块：提交时为工作流创建一次运行（所选工作流必须启用且至少包含一个 `approval` 步骤；工作流模块未启用时 400），审批人通过既有工作流审批入口（管理端工作流运行/成员端我的待审批/IM 渠道审批指令）处理；审批通过（运行 `COMPLETED`）后由管理员显式点击「应用」才把 `proposed_json` 写入治理档案并记 `APPROVED`；驳回时取消仍在等待的审批运行并记 `REJECTED`。读取评审单时实时附带工作流运行状态，不落库、不产生读取副作用。
3. **自主等级映射到既有 `ToolGateway` 策略**（`AgentGovernanceApi.policyFor`）：
   - 无治理档案：沿用工作区 `POLICY` 槽位（`TrustAwarePolicyProvider` 默认 / `StrictConfirmPolicyProvider` 等），行为不变。
   - 有治理档案：由自主等级决定（`community` 信任等级始终视为高风险，可信 = 非 `COMMUNITY`；高危 = `descriptor.destructive()` 或 `COMMUNITY`）：
     - `READ_ONLY_AUTO`（只读自动）：可信只读工具自动执行；其余（写操作/高危/不受信只读）单人确认。
     - `WRITE_CONFIRM`（写操作确认）：可信只读自动；普通写操作单人确认；`destructive` / `COMMUNITY` 高危工具双人确认。
     - `DUAL_CONFIRM`（高风险双人确认）：可信只读与可信普通写操作自动执行；`destructive` / `COMMUNITY` 高危工具双人确认。
   - 高风险双人确认复用 `ConfirmationGate` 分两段等待：第一段通过后 ToolGateway 发布第二次 `confirmation.required`（载荷追加 `stage=2`、`requiredApprovals=2`、`firstApproverUserId`），`ConfirmationGate.decide(runId, stepId, userId, approve)` 记录审批人并拒绝第一位审批人重复确认第二段；只有两位**不同**用户先后同意才执行工具。拒绝/超时/取消任一阶段按原拒绝路径处理并记录 `confirmation.decided` / 工具 Span。
   - 第二位审批人可以是工作区 `ADMIN`（即使不是会话成员）：`ChatService.confirmRun` 在会话权限校验失败时，若该 Run 的 Agent 自主等级为 `WRITE_CONFIRM` 或 `DUAL_CONFIRM` 且当前用户是工作区 ADMIN，则放行到 `ConfirmationGate`（仍受同用户不可重复确认约束）。`GET /api/v1/runs/{runId}/events` 的 `confirmation.required` 新增 `stage / requiredApprovals / firstApproverUserId` 字段（对既有消费方向后兼容）。
   - 已知限制：IM 渠道确认卡按 `runId+stepId` 绑定同一外部用户，同一渠道用户无法完成第二段确认；双人确认的第二位审批人需另一管理员在工作台完成（首版可接受，后续可在渠道侧按 `stage` 路由给其他管理员）。
4. **治理检查项（只读派生，不落库）**：`OWNER_MISSING`（未指定负责人）、`QUOTA_MISSING`（Agent Token 配额共享/用户默认均未配置）、`COST_BUDGET_MISSING`（无启用的 Agent 级成本预算）、`BROAD_PERMISSION`（`pluginKeys=null` 允许全部插件工具；启用知识库模块且 `knowledgeBaseKeys=null` 时同样提示）、`EVAL_UNBOUND`（评测模块启用但未绑定评测集）、`STALE_REVIEW`（从未评审或距上次评审超过评审周期）。每个检查项带 `severity` 与 `fixAction`（`EDIT_GOVERNANCE` / `AGENT_QUOTA` / `CREATE_COST_BUDGET` / `EDIT_AGENT` / `CREATE_EVAL_DATASET` / `REVIEW_AGENT`），管理端据此一键跳转：治理档案抽屉、Agent 市场额度弹窗/编辑向导（`/agents?agentId=&focus=quota|edit`）、成本页新建 Agent 预算（`/cost?scope=AGENT&targetId=`）、评测页新建评测集并预选 Agent（`/eval?agentId=`）。
5. **聚合数据来源与可选模块边界**：内核 `AgentGovernanceService` 直接读取 `agent_profiles`、`agent_profile_versions`、`agent_token_quotas`、`cost_budgets`、`users/memberships`；可选模块通过既有端口懒注入：`EvalApi.datasetHealth`（评测集数量与最近一次运行状态，默认方法返回空）、`ObservabilityApi.anomaliesByAgent`（近 168 小时每 Agent 异常总数/HIGH 数与最近 3 条明细，默认方法返回空）、`WorkflowApi`（变更评审，运行时以 `features.workflow` 开关判定）。评测/可观测/工作流模块未启用时对应关联显示为空/0，不报错。新增 `AgentGovernanceApi.card/cards` 输出精简治理元数据卡片（负责人、风险/自主等级、评审、工具/技能/知识库边界、发布版本），供后续 R2-1 Agent Card 与 R2-6 Agent 身份共享，不重复建表。
6. **接口**：`GET /api/v1/admin/governance/agents`（分页；支持 `keyword/riskLevel/autonomyLevel/check` 筛选，按检查项数量倒序）、`GET /api/v1/admin/governance/agents/{agentId}`、`GET /api/v1/admin/governance/summary`、`PUT /api/v1/admin/governance/agents/{agentId}`、`POST /api/v1/admin/governance/agents/{agentId}/review`、`POST /api/v1/admin/governance/agents/{agentId}/change-requests`、`GET /api/v1/admin/governance/change-requests`、`POST /api/v1/admin/governance/change-requests/{id}/apply`、`POST /api/v1/admin/governance/change-requests/{id}/reject`。写入接口全部 `@AuditAction`：`governance.agent.update`、`governance.agent.review`、`governance.change.create`、`governance.change.apply`、`governance.change.reject`，服务层 `AuditChanges` 记录治理档案/评审单前后值。
7. **管理端「治理中心」页**：位于「运行治理」分组（`/admin/governance`）：顶部统计卡（Agent 总数/已建档、待修复检查项、高风险与逾期评审、待处理变更评审）+ 检查项/自主/风险分布筛选标签；Agent 治理清单表格（负责人、风险/自主等级、发布/最新/灰度版本、关联边界标签、最近评审、近 7 天异常、可点击的检查项标签、治理档案抽屉）。抽屉内可编辑治理档案、记录评审、查看检查项并去修复、提交变更评审（选择含审批步骤的工作流）并查看/应用/驳回评审单。工作台确认卡对 `requiredApprovals=2` 显示「高风险操作需两位不同管理员先后确认（1/2、2/2）」，第一位审批人完成第一步后按钮禁用并提示由另一位管理员确认。

## 后果（正面 / 代价 / 约束）

- 正面：企业治理所需的所有权、风险/自主等级、评审周期、检查基线、变更审批与高危双人确认在一个页面闭环；不新建权限系统，ACL / 配额 / 预算 / 评测 / 异常 / 工作流审批全部沿用现有真源；既有 Agent/工具调用行为对无治理档案的 Agent 零变化；治理元数据以 `AgentGovernanceApi.card` 供 R2-1/R2-6 复用。
- 代价：新增 2 张表（双侧迁移 `V20270115000000__governance_center.sql`）；`AgentGovernanceService` 列表聚合对工作区全部 Agent 做内存组装（每 Agent 一次 `maxVersionNo` 查询，适合管理端单页规模）；`ToolGatewayImpl` 每次工具调用多一次治理档案查询（按 `agent_profile_id` 唯一索引）；`ConfirmationGate` 增加审批人身份与两段等待；工作台确认事件载荷新增字段；管理端 Agent 市场/成本/评测页增加 query 参数深链处理。
- 约束：变更评审只校验所选工作流包含审批步骤且启用，审批人/或签会签/超时等语义完全由工作流定义决定；审批通过后不会自动应用，必须管理员显式「应用」（防绕过评审单的竞态与误操作）；`reject` 只取消仍处于活动态的工作流运行；工作流运行在列表读取时实时查询，模块关闭时评审单仅显示存储状态；双人确认第一段与第二段各 10 分钟超时；`setup` 中治理检查项 `BROAD_PERMISSION` 以 `pluginKeys=null`/知识库未收窄为宽权限口径，不做工具级风险扫描（R2-7 安全事件中心范围）；`Ownership` 校验负责人必须是已有用户，不同步校验工作区成员关系（沿用 `users` 表只读查询）。

## 备选方案与否决原因

- **新造一套治理权限/审批表与审批流**：与既有 ACL 和工作流审批重复，违背「不造第二套权限系统」；变更评审直接复用工作流审批节点。
- **把治理字段直接加到 `agent_profiles`**：会让 Agent 快照/版本化与运行时读取全部携带治理字段，且治理元数据可独立于配置版本演进；独立表侵入最小、删除 Agent 时顺带清理。
- **双人确认做成「同一确认接口传 approve=true 两次」或按角色/固定用户**：由 `ConfirmationGate` 记录审批人并排除第一位审批人，且允许非会话成员的工作区 ADMIN 作为第二审批人，满足企业「四眼原则」又不要求预先配置审批人。
- **自主等级作为新的 `PolicyProvider` 槽位实现**：槽位策略是工作区级全局配置，而自主等级是每 Agent 的；在 `ToolGatewayImpl` 调用 `AgentGovernanceService.policyFor` 做按 Agent 策略覆盖，避免改变槽位语义；无治理档案时继续走槽位。
- **治理中心实时写「检查项结果」表 / 定时扫描**：检查项由现有数据即时派生，不引入一致性与调度成本；列表页规模有限（工作区 Agent 数），内存计算可接受。

## 实现记录（0.0.2-rc.2）

- 迁移：`V20270115000000__governance_center.sql`（MySQL / PostgreSQL）：新建 `agent_governance_profiles`（唯一键 `uk_agent_governance_agent(agent_profile_id)`、索引 `idx_agent_governance_ws`）与 `agent_governance_change_requests`（索引 `idx_agent_gov_changes_ws_agent`、`idx_agent_gov_changes_ws_status`）。
- 内核：`AgentGovernanceApi`（kernel-api `kernel.api.governance`）、`AgentGovernanceRow/Mapper`、`AgentGovernanceChangeRow/Mapper`、`AgentGovernanceService`；`AgentProfileMapper.listAllByWorkspace`、`SessionMapper.findMemberRole`；`AgentProfileService.delete` 调用 `AgentGovernanceApi.cleanupAgent`；`ToolGatewayImpl.resolveConfirmation` 接入自主等级，`ConfirmationGate` 支持分阶段审批人排除；`ChatService.confirmRun` 允许工作区 ADMIN 在受治理 Agent 的确认中作为审批人。
- 可选模块端口：`EvalApi.datasetHealth`（`EvalService` 实现，`EvalDatasetMapper.listAll`）、`ObservabilityApi.anomaliesByAgent`（`ObservabilityService` 实现，`RunAnomalyMapper.listRecentByAgent`）。
- Web：`GovernanceController`（`/api/v1/admin/governance/**`）及审计动作 `governance.agent.update / governance.agent.review / governance.change.create / governance.change.apply / governance.change.reject`。
- 管理端：`frontend/apps/admin/src/features/governance/`（`GovernancePage`、`api.ts`、`helpers.ts`、`types.ts`、`governance.css`）与 `governance` 路由；`AgentsPage` / `CostPage` / `EvalPage` 支持治理中心深链自动打开对应修复入口；`@plugento/ui` 导出 `SafetyCertificateOutlined`。工作台 `PendingConfirmation` / `useChatSession` / `MessageList` / `App.canActOnRun` 支持双人确认展示与第二位 ADMIN 审批。
- 测试：`GovernanceCenterIntegrationTest`（治理档案/检查项/评审/摘要/评测绑定、自主等级矩阵、双人确认端到端、变更评审提交→审批→应用/驳回与审计）；`ConfirmationGateTest` 双人确认单测；`ToolGatewayImplTest` 构造更新；前端 `governance/helpers.test.ts`。
- 文档：`spec/agents/agents-and-skills.md`、`spec/api/api.md`、`spec/architecture/data-model.md`、`spec/frontend/ux.md`、`spec/operations/audit-and-tracing.md`、语义图节点 `domain.agent-governance` 及受影响节点。

## 参考

- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/governance/AgentGovernanceApi.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentGovernanceService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ConfirmationGate.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/GovernanceController.java`
- `frontend/apps/admin/src/features/governance/GovernancePage.tsx`

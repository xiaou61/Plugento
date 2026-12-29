# ADR-0045 · 多 Agent 工作流编排（固定步骤串行：Agent 步骤 + 人工审批节点）

- 状态：Accepted（v1 已落地 2026-12-27，目标版本 `0.0.1-rc.4`，默认关闭）
- 日期：2026-12-27
- 相关：[product/overview.md](../product/overview.md)、[architecture/overview.md](../architecture/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)、[ADR-0034](ADR-0034-team-collaboration-sessions.md)、[ADR-0037](ADR-0037-session-collaboration-enhancements.md)、[ADR-0044](ADR-0044-intent-clarification-v2-inline-clarify.md)

## 背景

rc.1–rc.3 的平台能力是「会话绑定单个 Agent，每条用户消息发起一次 Run」：`AgentProfile` 只是配置（提示词、技能、可用插件/知识库），会话的 `agentProfileId` 创建后固定，`@Agent` 只唤起当前 Agent。企业场景里常见的「先让分析 Agent 分析 → 人工审批 → 再让汇总 Agent 汇总」这类跨多个 Agent 的固定流程没有承载；`.agent/topics/rc4-directions.md` 将其列为 rc.4 候选 R4-8（推荐方案 A）。

备选包括：引入新 Run 状态机与 DAG 调度器、复用 `@Agent` 让单个 Agent 内部切换、只用提示词模板伪编排。直接做完整 DAG/子 Agent 委派/条件分支的体量与风险过大；改动内核 Run 状态机会波及确认链路、队列、SSE 与所有客户端，也不必要。

## 决策

1. **新增可选模块 `plugento-workflow`**（仅依赖 `common`、`kernel-api`，加入 `ModularityTest` 与 `plugento-app` 装配）：Bean 常驻，`PlatformModule` id/能力 `workflow`、管理端菜单 `workflow`、`featureKey=features.workflow`（默认关闭，管理端「系统设置 → 工作流编排」开启后菜单与接口可用，关闭时 `/api/v1/admin/workflows**` 与 `/api/v1/admin/workflow-runs**` 返回 404）。
2. **第一版固定为「固定步骤串行」**：一个工作流定义由 1–10 个有序列步骤组成，步骤类型只有：
   - `agent`：调用指定 `AgentProfile`，提示词模板支持 <code v-pre>{{input}}</code>（运行输入）与 <code v-pre>{{previous}}</code>（上一步已完成的步骤输出），留空直接使用运行输入；
   - `approval`：人工审批节点，执行到此暂停等待审批，通过后继续，拒绝则工作流运行失败。
   子 Agent 委派、条件分支、并行、DAG、工具直调步骤不在 v1 范围。
3. **执行方式复用现有会话与 Run，不新增 Run 状态与内核改动**：每个 `agent` 步骤为触发者创建独立会话（标题「工作流「…」· 步骤名」），以触发者身份 `ChatApi.startRun` 发起普通 Run，轮询 `getRun` 直到终态后读取最后一条 ASSISTANT 消息作为步骤输出并传给下一步；确认卡、配额、审计、Trace、会话共享与排队全部原样沿用。步骤子会话对触发者可见（可在工作台打开并在需要时确认工具写操作），工作流运行记录额外保存 `sessionId`/`childRunId` 便于跳转。等待确认（`WAITING_CONFIRMATION`）期间工作流继续等待子运行终态；子运行失败/取消/30 分钟超时或工作流被取消时同步取消子运行并标记失败/取消。
4. **审批节点由管理接口驱动**：`POST /api/v1/admin/workflow-runs/{id}/steps/{stepIndex}/decision {approve}` 仅当工作流运行处于 `WAITING_APPROVAL` 且步骤为等待中的 `approval` 节点时生效；`POST /api/v1/admin/workflow-runs/{id}/cancel` 取消未终态运行。工作流运行状态：`PENDING / RUNNING / WAITING_APPROVAL / COMPLETED / FAILED / CANCELLED`；步骤状态：`PENDING / RUNNING / WAITING_APPROVAL / COMPLETED / FAILED / CANCELLED / REJECTED`。
5. **数据模型（Flyway `V20261227120000__workflow_orchestration.sql`）**：`workflow_definitions`（workspace_id、name、description、steps_json、enabled、created_by/at、updated_at）、`workflow_runs`（workflow_id/name、triggered_by、input_text、status、current_step_index、error_message、时间戳）、`workflow_run_steps`（run_id、step_index、step_name/type、agent_profile_id、prompt_text、status、session_id、child_run_id、output_text、error_message、started_at/finished_at）。
6. **管理端页面 `工作流编排`**（能力 `workflow` 控制导航显隐）：工作流定义分页/新建编辑弹窗（步骤列表：类型、名称、Agent、提示词模板、启用开关、删除）、运行按钮（输入文本触发）、运行记录分页（自动刷新）与详情抽屉（步骤输出、等待审批步骤的「通过并继续 / 拒绝」、取消运行）。
7. **审计与权限**：全部管理接口位于 `/api/v1/admin/**` 仅 ADMIN；写接口带 `@AuditAction`（`workflow.create/update/delete/run/run.decide/run.cancel`），定义增改删与审批/取消在服务层用 `AuditChanges` 记录 before/after。工作流运行以触发者（当前 ADMIN）身份创建子会话与 Run，沿用委托身份与配额口径。
8. **入口**：v1 仅管理端手动触发；定时/Webhook/企微触发器接入工作流运行留后续（当前可由触发器向会话发起 Run 达到单 Agent 定时效果）。

## 后果

- 正面：以可选模块 + 三张新表 + 管理端页面拿到「多 Agent 串行 + 人工审批」；不改内核 Run 状态机、队列、SSE 与确认链路，风险集中在可选模块；每个 Agent 步骤天然可审计、可追踪、可共享、可人工确认；默认关闭，关闭时零行为变化。
- 代价：每个 Agent 步骤产生一个独立会话（触发者侧栏可见，标题带工作流前缀），不共享历史上下文，步骤间只通过 <code v-pre>{{previous}}</code> 传递上一步输出；轮询等待子运行终态（400ms）为单实例内 drill 线程，多实例下工作流执行线程与子运行可能不在同一实例但状态查库可见；超时固定 30 分钟；步骤数量上限 10、输入上限 8000 字符、提示词上限 4000 字符。
- 约束：审批只控制工作流步骤推进，不替代工具级 `ConfirmationGate`（步骤内工具仍需在子会话确认或被自动策略放行）；步骤输出来自子会话最后一条助手消息并整段落库 `output_text`（不做额外脱敏，审计/权限沿用会话访问控制）；工作流运行与步骤记录保留在业务库，不自动清理。

## 备选方案与否决原因

- **内核新增 `WAITING_APPROVAL` 等 Run 状态或工作流调度状态机**：波及队列、SSE、确认卡、客户端与所有读写 Run 的地方，体量与回归面过大，否决。
- **复用单 Agent 在提示词里模拟多角色**：不是真正的多 Agent，无法分别绑定 Agent 配置/配额/插件范围，也无法审计与审批，否决。
- **第一版直接做 DAG / 条件分支 / 并行 / 子 Agent 委派**：需要表达式引擎与调度器，评测与 UI 都复杂，先以串行闭环验证需求，后续扩展，否决提前引入。
- **让工作流拥有一个专属会话并在同一会话内切换 Agent**：`sessions.agent_profile_id` 固定且 Run 不携带 Agent 覆盖，改内核成本高于独立子会话方案，否决。

## 参考

- [spec/product/overview.md](../product/overview.md) §3.3（rc.4 实现范围）、[spec/architecture/overview.md](../architecture/overview.md) §3.7
- 专题讨论稿：`.agent/topics/rc4-directions.md`（R4-8）
- 相关实现：`backend/plugento-workflow/`、`backend/plugento-web/.../WorkflowController.java`、`frontend/apps/admin/src/features/workflow/`、`WorkflowIntegrationTest`

# ADR-0077 · 工作流 2.0：定义版本历史/回滚与试运行（dry-run）

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)、[ADR-0051](ADR-0051-workflow-conditional-branches.md)、[ADR-0075](ADR-0075-workflow-step-retry-timeout.md)

## 背景

主题 #115「工作流 2.0 与可视化编排」运行时分期的第二批：rc.4/rc.5 的工作流定义（`workflow_definitions`）只有当前内容，`updateWorkflow` 直接覆盖，无法查看历史、误改后无法回滚；在真正触发一次运行（会创建子会话与模型调用）之前，也没法预览步骤提示词渲染结果与审批/条件配置，调试成本高。本期先补运行时侧的「版本历史/回滚」与「试运行 dry-run」，不涉及 DAG/并行与画布 UI。

## 决策

### 1. 版本历史与回滚

- 迁移 `V20261231220000__workflow_versions.sql`：新表 `workflow_definition_versions(id, workspace_id, workflow_id, version_no, name, description, steps_json, enabled, created_by, created_at)`；唯一键 `(workspace_id, workflow_id, version_no)`。
- 追加式快照：`createWorkflow` 写入版本 1；`updateWorkflow(ws,id,input,actorId)` 每次成功更新追加 `max(version_no)+1` 快照（`created_by=actorId`，Controller 传入当前用户）；`rollbackWorkflow(ws,id,versionNo)` 把指定版本的 `name/description/steps_json/enabled` 恢复为当前定义并**追加一个新版本**（历史只增不改）；删除工作流时同步删除其版本记录。
- `GET /api/v1/admin/workflows/{id}/versions?page=&size=` → `PageResult<WorkflowVersionView{versionNo,name,description,steps,enabled,createdBy,createdAt}>`（按 `version_no DESC` 分页）。
- `POST /api/v1/admin/workflows/{id}/versions/{versionNo}/rollback` → `WorkflowView`（回滚后的当前定义）；版本不存在 404；审计 `workflow.rollback`。

### 2. 试运行（dry-run）

- `POST /api/v1/admin/workflows/{id}/dry-run` `{input}` → `DryRunView{workflowId, workflowName, input, steps:[{index,name,type,renderedPrompt,condition,note}]}`。
- 校验输入与正式运行一致：trim 后非空、≤8000 字符，否则 400；工作流不存在 404。
- 语义：纯只读渲染——Agent 步骤按定义顺序用 `PromptTemplateApi.renderText` + <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code> 规则渲染提示词（`input` 为传入文本、`previous` 为空、`agent_name` 取当前 Agent 名称；Agent 不存在/停用写入 `note`），审批步骤给出 `note`（审批模式、指定审批人或「未指定审批人（仅 ADMIN）」、超时分钟），条件步骤给出 `condition` 与说明（不判定分支）；**不创建会话、不发起 Run、不调用模型、不写 `workflow_runs`/`workflow_run_steps`**；审计 `workflow.dry-run`。

### 3. 本期不包含

DAG/并行分支、子流程/子 Agent、循环节点、单步调试（逐步执行与中间输出查看）、工作流模板市场、可视化编排画布与运行轨迹回放（留在 #115 后续）。

## 后果

- 正面：每次修改/回滚可追溯、误改可一键恢复；dry-run 在无副作用前提下预览每一步提示词与审批配置，显著降低编排调试成本；表结构与唯一键保证版本号单调。
- 代价：每次更新/回滚多一条快照写入（含 `steps_json`，单条 ≤ 数 KB）；回滚语义为「恢复为新的当前版本」而非删除历史（符合审计直觉）。
- 约束：版本快照归工作流定义，不含运行记录；试运行不校验 Agent 可用性失败（只写入 note）；仅 ADMIN。

## 备选方案与否决原因

- 只保留最近 N 个版本：历史与审计完整性优先，工作流定义数量与变更频次低，全部保留成本可忽略。
- 回滚时直接删除后续版本：破坏审计连续性；改为追加新版本。
- dry-run 用真实 Run 试跑：会产生会话/模型费用与副作用，无法作为无成本调试手段。

## 参考

- [ADR-0045 多 Agent 工作流编排](ADR-0045-multi-agent-workflow-orchestration.md)
- [ADR-0051 工作流条件分支](ADR-0051-workflow-conditional-branches.md)
- [ADR-0075 工作流 2.0 步骤级超时与重试](ADR-0075-workflow-step-retry-timeout.md)
- [api.md](../api/api.md)

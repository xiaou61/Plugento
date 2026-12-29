# ADR-0051 · 工作流条件分支扩展（条件步骤 + 向后跳转 + 跳过标记）

- 状态：Accepted（2026-12-28 落地，扩展 ADR-0045，目标版本 `0.0.1-rc.4`）
- 日期：2026-12-28
- 相关：[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)

## 背景

ADR-0045 的 v1 工作流只能固定顺序串行。实际流程需要在某一步 Agent 输出满足条件时继续执行汇总/后续步骤，否则提前结束或跳转。R4-8 扩展首期选择最小可用分支：新增 `condition` 步骤类型，不引入 DAG/表达式引擎/新 Run 状态。

## 决策

1. 步骤类型扩展为 `agent` / `approval` / `condition`；`condition` 步骤带 `condition` 表达式与可选 `trueStep` / `falseStep`（0-based 目标步骤索引，缺省为下一步；允许目标为 `steps.size()` 表示结束）。
2. 表达式语法固定为 <code v-pre>{{input}}</code> 或 <code v-pre>{{previous}}</code> + 操作符 `contains` / `notContains` / `equals` / `startsWith` / `endsWith` + 比较文本（支持单/双引号包裹）；<code v-pre>{{previous}}</code> 跳过条件步骤，取最近一个已完成的非 condition 步骤输出。目标只能向后跳转（`> 当前索引` 且 `<= steps.size()`），避免环与死循环。
3. `workflow_run_steps` 通过迁移新增 `condition_text`、`true_step`、`false_step` 列；`WorkflowApi.StepInput/StepView/RunStepView` 增加对应字段，前端工作流编辑弹窗可添加条件步骤并选择成立/不成立目标，运行详情显示条件结果与被跳过步骤（状态 `CANCELLED`，`errorMessage=条件分支跳过`）。
4. 仍复用现有会话/Run 引擎与审批/取消机制；不新增 Run 状态与内核改动。

## 后果

- 正面：无需表达式引擎即可做「满足条件才继续/提前结束」的分支；历史步骤与条件判断结果留存在 `workflow_run_steps` 可审计。
- 代价：表达式能力有限（只支持输入/上一步文本的简单字符串比较，不支持嵌套/数值运算/与或组合）；仅支持向后跳转，完整 if/else 汇聚与 DAG 并行留后续。

## 参考

- 实现：`backend/plugento-workflow/.../WorkflowService.java`、`backend/plugento-kernel-api/.../WorkflowApi.java`、`frontend/apps/admin/src/features/workflow/`
- 测试：`WorkflowServiceTest`、`WorkflowIntegrationTest.workflowConditionBranch`

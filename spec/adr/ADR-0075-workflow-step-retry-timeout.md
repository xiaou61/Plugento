# ADR-0075 · 工作流 2.0 第一步：Agent 步骤级超时与失败重试

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)、[ADR-0051](ADR-0051-workflow-conditional-branches.md)

## 背景

主题 #115「工作流 2.0 与可视化编排」要求把 rc.4 的固定串行步骤升级为更可靠的多 Agent 编排。rc.4 的 `agent` 步骤：子运行超时写死 30 分钟、子运行失败或超时后步骤与工作流直接 `FAILED`，没有重试；模型/工具瞬时失败就无法恢复，长任务也无法按步骤单独设定超时。按分期建议先落运行时增强中的最小闭环：步骤级超时与失败重试（兼容现有固定步骤工作流与数据）。

## 决策

### 1. 步骤配置（`steps_json` 中 `agent` 步骤的可选字段）

| 字段 | 取值 | 默认 | 说明 |
| --- | --- | --- | --- |
| `timeoutSeconds` | 1~7200 | 1800（原 30 分钟） | 单次子运行尝试的超时，超过即取消子运行并按失败处理 |
| `maxRetries` | 0~5 | 0 | 子运行失败或超时后的最大重试次数（总尝试次数 = 1 + maxRetries） |

- 仅对 `agent` 步骤生效，其他类型步骤传了也忽略；越界返回 400（「超时需在 1~7200 秒之间」「重试次数需在 0~5 之间」）。
- `WorkflowApi.StepInput` / `StepView` / `RunStepView` 增加 `timeoutSeconds`、`maxRetries`；`serializeSteps`/`parseSteps` 读写，`WorkflowView` 返回。

### 2. 持久化与快照

- 迁移 `V20261231200000__workflow_step_retry_timeout.sql`：`workflow_run_steps` 增加 `timeout_seconds INT NULL`、`max_retries INT NULL`。
- `startRun` 创建步骤时从定义快照写入两列（非 agent 步骤为空），运行以快照为准，定义后续修改不影响在途运行。
- 回收阈值：`STALE_RUNNING_SECONDS` 由 35 分钟改为 `MAX_STEP_TIMEOUT_SECONDS + 300`（125 分钟），避免合法配置的长步骤被 `reapStaleSafely` 误判为陈旧运行；`STALE_PENDING_SECONDS`（120 秒）不变。

### 3. 执行语义（`executeAgentStep`）

- 对每次尝试创建新会话（`sourceSessionId` 非空时仍从主线建分支）并以触发者身份发起子 Run，轮询子运行状态（400ms 间隔）。
- **可重试失败**：子运行 `FAILED`，或超过 `timeoutSeconds`（先 `cancelQuietly` 子运行）。当前尝试序号 `< maxRetries` 时记录日志并进入下一次尝试；已用尽时步骤 `FAILED`、工作流运行 `FAILED`，`errorMessage` 在发生过重试时以 `重试 N 次后仍失败：` 开头（否则保持原错误文本）。
- **不可重试**：子运行 `CANCELLED`（步骤/运行置 `CANCELLED`）、查询子运行异常、工作流被取消，保持旧语义直接终态。
- 成功（`COMPLETED`）时步骤 `COMPLETED`、`outputText` 取最后一次成功子运行的助手回复并可继续后续步骤；重试会新建会话与子 Run，`step.sessionId`/`step.childRunId` 指向最后一次尝试，历史尝试的子会话/子运行仍保留在数据库中便于排查。
- 默认值下（无 `timeoutSeconds`/`maxRetries`）与原行为一致（30 分钟超时、不重试）。

### 4. 本期不包含

DAG/并行分支、子流程/子 Agent 委派、循环节点、dry-run 与单步调试、工作流版本发布/回滚、可视化编排画布与模板（留在 #115 后续分期）。

## 后果

- 正面：瞬时失败可自动重试恢复；每个 Agent 步骤可按任务单独设置超时（最长 2 小时）；配置随运行快照落库，审计与排查可追溯每次尝试；默认行为不变。
- 代价：一次步骤最多 1+5 次子运行（每次新建会话，产生多份会话/消息记录，属预期）；`reapStaleSafely` 的 RUNNING 陈旧判定放宽到 125 分钟，服务崩溃后的 RUNNING 运行回收更晚（仍会被回收）。
- 约束：重试按整步子运行重放，不保留上一次尝试的部分输出作为下一轮上下文；超时后异步取消子运行，子运行状态最终为 `CANCELLED`。

## 备选方案与否决原因

- 在会话内重试（同一会话重发）：「重新生成」语义与步骤重试混淆，且失败运行的部分消息会污染下一轮上下文；新建子会话更干净。
- 平台级全局重试/超时：无法满足不同步骤（快任务/长任务）的差异；步骤级配置随 `steps_json` 与运行快照保存，更符合编排直觉。
- 同步等待 + 无限重试：可能挂住执行线程；以 `maxRetries ≤5` 与 `timeoutSeconds ≤7200` 约束成本。

## 参考

- [ADR-0045 多 Agent 工作流编排](ADR-0045-multi-agent-workflow-orchestration.md)
- [ADR-0051 工作流条件分支](ADR-0051-workflow-conditional-branches.md)
- [api.md](../api/api.md)
- [data-model.md](../architecture/data-model.md)

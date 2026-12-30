# ADR-0084 · 工作流 2.0：并行步骤、子流程步骤与可视化画布/运行回放

- 状态：Accepted（2026-12-31 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-31
- 相关：[api](../api/api.md)、[data-model](../architecture/data-model.md)、[ux](../frontend/ux.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md)、[ADR-0051](ADR-0051-workflow-conditional-branches.md)、[ADR-0074](ADR-0074-hitl-workflow-approval.md)、[ADR-0075](ADR-0075-workflow-step-retry-timeout.md)、[ADR-0077](ADR-0077-workflow-versions-and-dry-run.md)

## 背景

主题 #115「工作流 2.0 与可视化编排」在 rc.5 已完成审批增强（ADR-0074）、步骤级超时/重试（ADR-0075）与版本历史/试运行（ADR-0077），剩余项是：同一 Run 内并行执行多个 Agent 子步骤、调用同工作区另一个工作流作为子流程、内置工作流模板，以及管理端可视化编排画布与运行轨迹回放。rc.4 的 `steps_json` 只有 `agent` / `approval` / `condition` 三种步骤，`workflow_runs` 无父子归属，运行只能逐步串行。

## 决策

### 1. 并行步骤（`parallel`）

- `steps_json` 新增步骤类型 `parallel`：
  - `subSteps`：1~8 个子步骤（`{name, agentProfileId, prompt}`），每个子步骤名称 ≤120 字符、必须选择当前工作区可用（存在且启用）的 Agent、提示词 ≤4000 字符；`prompt` 支持 <code v-pre>{{input}}</code> / <code v-pre>{{previous}}</code> / <code v-pre>{{> key}}</code>，留空使用运行输入。
  - `onError`：`fail`（默认，任一子步骤失败则并行步骤与运行失败）/ `continue`（继续执行其余子步骤并在输出中标注失败项，步骤仍 `COMPLETED`）；其他值 400。
  - `timeoutSeconds`：1~7200，作为每个子步骤子运行的独立超时（默认 1800）；`maxRetries` 对并行步骤不生效（子步骤不重试）。
- 执行语义（`WorkflowService.executeParallelStep`）：步骤进入 `RUNNING` 后用虚拟线程执行器（复用工作流模块既有的 `newVirtualThreadPerTaskExecutor`）并发运行各子步骤；每个子步骤复用 `agent` 步骤的既有机制——以父运行触发者身份创建独立会话（`sourceSessionId` 非空时从主线创建分支）并发起普通 Run，轮询子运行 `getRun` 到终态，读取最后一条 ASSISTANT 消息作为子步骤输出。
- **屏障聚合**：所有子步骤结束后统一汇总（不是一个通用 DAG 调度器，并行步骤是一个带汇合屏障的普通步骤）：
  - 全部成功或 `continue`：输出按子步骤配置顺序拼接为 `[子步骤名] 输出`，条目间以空行分隔，供后续步骤 <code v-pre>{{previous}}</code> 使用；`continue` 策略失败项输出 `[子步骤名] 失败：错误`，步骤仍 `COMPLETED`，`errorMessage` 记录 `部分子步骤失败：...` 便于排查。
  - `fail` 策略且存在失败：步骤 `FAILED`（`errorMessage=并行步骤失败：[子步骤名] 错误；...`），运行 `FAILED`。
  - 父运行被取消：取消所有进行中的子会话子运行，步骤 `CANCELLED`，未完成子步骤在运行态中标记 `CANCELLED`。
- **持久化**：迁移 `V20270101000000__workflow_parallel_subflow.sql` 给 `workflow_run_steps` 增加 `sub_steps_json TEXT NULL`，保存 `{onError, items:[{name, agentProfileId, prompt, status, sessionId, childRunId, output, errorMessage, startedAt, finishedAt}]}`（配置快照 + 子步骤运行态同列）；`startRun` 时按定义初始化，执行中在锁内同步序列化更新该行，运行视图 `RunStepView.subSteps` 暴露每个子步骤的状态/输出/子会话/子运行号/错误。未新建子表（子步骤生命周期与父步骤强绑定，随步骤一次返回）。

### 2. 子流程步骤（`subflow`）

- `steps_json` 新增步骤类型 `subflow`：
  - `subWorkflowId`：同工作区另一个工作流的 ID（必填）。
  - `inputTemplate`：输入模板（可选，≤4000 字符），支持 <code v-pre>{{input}}</code> / <code v-pre>{{previous}}</code> / <code v-pre>{{> key}}</code>，留空使用运行输入；渲染结果作为子运行输入。
  - `timeoutSeconds`：1~7200，等待子运行完成超时（默认 1800）。
- **子 Run 归属**：迁移给 `workflow_runs` 增加 `parent_run_id BIGINT NULL` 与索引 `(workspace_id, parent_run_id)`；子流程以父运行触发者 `triggeredBy` 创建子运行（继承父运行 `sourceSessionId`），`parent_run_id=父运行 ID`，`WorkflowRunView.parentRunId` 返回、运行列表以「子流程」标签展示。子运行同样写入步骤快照（含 `sub_workflow_id` / `input_template` 列）。
- 执行语义：父运行进入步骤 `RUNNING` 后创建并提交子运行（`childRunId` 记录子工作流运行 ID），轮询其终态直至成功/失败/取消/超时：
  - 子运行 `COMPLETED`：取子运行最后一个 `COMPLETED` 的非条件步骤输出作为本步骤输出，继续父运行后续步骤；
  - 子运行 `FAILED`：步骤/父运行 `FAILED`（`子流程失败：<子错误>`）；
  - 子运行 `CANCELLED`：步骤/父运行 `CANCELLED`；
  - 超时或父运行取消：取消子运行（连同其当前步骤的子运行，递归），步骤/父运行按 `FAILED（子流程超时）` / `CANCELLED` 收敛。
  - 子流程内若包含审批步骤，子运行进入 `WAITING_APPROVAL` 后照常出现在成员待审批列表，审批通过后继续；超时/取消父运行时同步取消等待审批的子运行。
- **防环与嵌套深度**（保存与运行双重校验）：
  - 保存时（`validate`）：目标不存在、引用自身（更新时 `subWorkflowId == 当前工作流 ID`）返回 400；沿目标工作流的所有 `subflow` 引用做深度优先遍历，发现回到自身/路径成环或超出深度返回 400；深度按「当前工作流之后的子流程链层数」计，最大 3 层（A→B→C→D 允许，A→B→C→D→E 拒绝）。
  - 运行时（`executeSubflowStep`）：沿 `parent_run_id` 向上回溯祖先运行的 `workflowId`，目标命中祖先链（自引用/环）或 `祖先层数 + 1 > 3` 时步骤失败；目标已停用或不存在同样失败；由此也覆盖定义在运行期间被修改导致的环。
- 条件分支的 `trueStep` / `falseStep` 仍为 0-based 主步骤索引（`parallel`/`subflow` 与其他类型一样占一个步骤序号），既有校验与跳过逻辑不变。

### 3. 内置工作流模板

- 新增只读端点 `GET /api/v1/workflow-templates`（登录成员可用，`features.workflow` 未启用 404，无审计动作）返回内置模板 `WorkflowTemplateView{key,name,description,steps:[StepInput]}`，至少 3 个：`parallel-research`（并行调研）、`approval-publish`（审批后发布）、`subflow-example`（子流程示例）。
- **不做数据库表**：模板是代码内置常量，`steps` 结构可直接填入创建/编辑表单；Agent 步骤 `agentProfileId` 置空由用户选择，子流程模板 `subWorkflowId` 置空由用户选择目标工作流。

### 4. 管理端可视化编排与运行回放

- **画布编排**：编辑弹窗新增「列表编排 / 画布编排」切换（页面内切换，`WorkflowCanvas` 组件）：绝对定位节点 + SVG 连线（绝对定位世界 + `translate/scale` 平移缩放），条件分支按 `trueStep/falseStep` 连线并标注「成立 / 不成立」，其余按下一步连线到下一步或「结束」节点；`parallel`/`subflow`/`approval`/`condition` 节点样式区分；支持节点拖拽改位置、拖拽空白平移、滚轮与按钮缩放/重置视图、点击节点在右侧面板直接编辑该步骤、添加/删除节点。
- **布局仅前端保存**：不新增后端列/接口；节点坐标保存到浏览器 `localStorage`（key 为 `plugento.workflow.canvas.v1.<workflowId>` / `template-<key>` / `new`，按步骤序号 `step-<index>` 存储，新增节点自动补默认位置、删除步骤自动清理）。
- **运行轨迹回放**：运行详情抽屉新增「步骤列表 / 画布回放」切换，同一画布读取 `WorkflowRunView.steps` 按步骤状态着色（`COMPLETED` 绿 / `FAILED`/`REJECTED` 红 / `WAITING_APPROVAL` 黄 / `RUNNING` 蓝 / `CANCELLED` 灰），点击节点在右侧面板查看该步骤输出、错误、审批信息、并行子步骤与子运行号，并保留等待审批时的通过/拒绝/转交操作。
- **版本历史与试运行**：工作流列表「版本」打开版本历史抽屉（分页列出 `GET /versions`，可回滚到指定版本并追加新快照），「试运行」打开输入弹窗调用 `POST /dry-run` 展示渲染提示词与并行/子流程说明；「工作流模板」面板展示模板卡片与「按模板新建」。
- 步骤编辑器支持 `parallel`（子步骤增删改：名称、Agent、提示词、失败策略、超时）与 `subflow`（工作流下拉 + 输入模板 + 超时），同时保留并提交审批模式/审批人/超时与 Agent 超时/重试字段，避免编辑丢失既有配置。

### 5. 配额、确认与审计边界

- 并行子步骤与子流程中的 Agent 步骤都创建普通会话与普通 Run，沿用触发者身份、Token 配额、`ConfirmationGate` 工具确认、运行追踪与审计，不绕过任何限制；子步骤/子流程不是「匿名内部调用」。
- 子流程子运行不额外记 `workflow.run` 审计（归属父运行，父运行的 `workflow.run` 与 `AuditChanges` 已留痕），子运行记录本身保留在 `workflow_runs`（含 `parent_run_id`）；模板接口为只读 GET，无需审计动作。
- 并行子步骤/子流程的失败信息与输出沿用既有截断（900 字符错误、TEXT 输出），不做额外脱敏（与既有步骤输出一致）。

### 6. 兼容与未包含项

- 兼容：既有 `agent`/`approval`/`condition` 串行、条件分支、会签/转签/超时、步骤级超时/重试、版本/回滚、dry-run、取消、运行列表全部保持；旧 `steps_json` 缺省新字段按原语义解析；迁移仅加可空列与索引，不回填、不修改已有迁移。`STALE_RUNNING_SECONDS` 仍为 `MAX_STEP_TIMEOUT_SECONDS + 300`：并行/子流程步骤等待均受自身 `timeoutSeconds ≤ 7200` 约束，不会超过陈旧阈值。
- 未包含（后续可扩展）：通用 DAG / 跨步骤扇入汇聚（并行步骤是单步屏障模型）；并行子步骤内嵌并行/子流程（子步骤只支持 Agent）；并行子步骤级重试（仅支持超时）；循环/回退节点；模板市场与模板入库；画布布局服务端持久化/多人协同；子流程跨工作区引用；并行子步骤单独审批节点。
- App 包导出（ADR-0082）跳过含 `subflow` 步骤的工作流（子流程引用工作区内的另一个工作流 ID，跨工作区导入无法保证目标存在），导出/导入保留 `parallel` 子步骤并把子步骤 Agent 重映射到导入的新 Agent。

## 后果

- 正面：工作流可在单步内并发多个 Agent 任务并汇合输出，可通过子流程复用已有工作流，并具备画布编排/拖拽定位/模板新建/运行回放的可视化编排体验；全部复用既有会话、Run、确认、配额与审计链路，不新增 Run 状态与内核改动。
- 代价：并行步骤同时创建多个子会话/子 Run 与模型调用（受 1~8 子步骤与 7200 秒超时约束）；`sub_steps_json` 随子步骤输出可能达到数十 KB；`workflow_runs.parent_run_id` 使运行列表包含子流程子运行（前端标注「子流程」）；保存时环/深度校验需遍历相关工作流定义（单工作区工作流数量很低）。
- 约束：嵌套深度最大 3；子步骤 1~8；所有子步骤结束后才汇聚；运行回放中的布局与编辑器共享本机浏览器坐标。

## 备选方案与否决原因

- 引入真正 DAG 调度器（任意节点并行/扇入/环）：需要持久化每个节点的依赖与调度状态、新的 Run 状态机与更复杂的 UI，超出 rc.5 范围；用「并行步骤 + 屏障聚合」在现有线性步骤模型内即可满足并行调研/多视角分析等主流场景。
- 子步骤结果建子表 `workflow_run_step_items`：需要额外迁移、Mapper 与 N+1 查询；子步骤结果与父步骤原子更新、随运行视图一次性返回，JSON 列足够且便于乐观并发控制。
- 子流程新建独立 Run 类型/异步事件：复用 `workflow_runs` + `parent_run_id`，子运行可见、可审批、可审计、可取消，且不改变既有表语义。
- 模板落库/画布布局落库：模板内容固定且需求允许前端预填，布局属个人视图偏好；不做服务端持久化避免额外表与写接口，前端 localStorage 足够。

## 参考

- 实现：`backend/plugento-workflow/.../WorkflowService.java`、`ParallelState.java`、`backend/plugento-kernel-api/.../WorkflowApi.java`、`backend/plugento-web/.../WorkflowController.java`、`frontend/apps/admin/src/features/workflow/`
- 迁移：`backend/plugento-app/src/main/resources/db/migration/mysql/V20270101000000__workflow_parallel_subflow.sql`
- 测试：`WorkflowServiceTest`、`WorkflowV2IntegrationTest`、`frontend/apps/admin/src/features/workflow/{steps,canvas}.test.ts`

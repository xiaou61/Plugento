# ADR-0106 · 评测中心 3.0：轨迹指标、模拟用户/环境、在线抽样评测与 A/B 实验

- 状态：Accepted（0.0.2-rc.2 实现）
- 日期：2026-12-31
- 相关：[Agent 与技能](../agents/agents-and-skills.md)、[API 约定](../api/api.md)、[数据模型](../architecture/data-model.md)、[前端 UX](../frontend/ux.md)、[安全与配置](../operations/security-and-config.md)、[ADR-0049](ADR-0049-agent-evaluation-center.md)、[ADR-0089](ADR-0089-run-anomaly-insight.md)、[ADR-0092](ADR-0092-security-guardrails-and-dlp.md)、[ADR-0095](ADR-0095-eval-center-v2-feedback-and-benchmark.md)、[ADR-0096](ADR-0096-agent-versioning-and-release-gate.md)

## 背景

评测中心 2.0（ADR-0095）已有评测集/用例、5 种匹配（含 LLM Judge）、P95/TTFT/成本性能基准、导出导入与坏例标注队列，但仍停留在「离线整集跑 + 最终答案正确性 + 耗时」：

1. **缺轨迹指标**：Agent 是否选对工具、步骤是否冗余、是否出现无效工具错误、第几步首次成功，现有评测结果不可见；只匹配最终答案会漏掉「答案碰巧对但过程乱调工具」的坏例。
2. **缺模拟用户/环境**：用例只有单轮输入，无法脚本化多轮用户追问，也无法为依赖外部工具/HTTP 的 Agent 提供稳定的 mock 响应，多轮任务不可回归。
3. **缺在线抽样评测**：生产 Run 结束后没有按比例的 LLM Judge 抽检，低分样本不能自动进入坏例标注队列；而直接把原文送裁判又有隐私与成本风险。
4. **缺 A/B 实验**：同一评测集无法一次性比较两个提示词/模型/Agent 版本并给出胜率与成本差。
5. **发布门禁只看答案**：ADR-0096 的 `publish` 门禁仅要求「最近一次评测全部通过」，无法约束轨迹质量（工具选择准确率、无效工具率、平均步骤数）。

评测趋势（trajectory 指标、模拟用户/环境、在线抽样、A/B 回归）要求在不新开模块、复用现有 `eval_*` 表与评测中心页面的前提下扩展。

## 决策

1. **轨迹指标从 session_events 确定性计算（`EvalTrajectoryRules`，纯函数）**：评测用例执行完成后，通过内核只读端口 `RunInspectApi.eventsOfRun(childRunId)` 读取子 Run 的 `TOOL_CALL` / `TOOL_RESULT` 事件（多轮或多次子 Run 按顺序合并），计算：
   - `steps`（工具调用次数）、`redundantCalls`（`toolName + argumentsJson` 重复签名除首次外的次数）、`invalidToolErrors`（`TOOL_RESULT.error=true` 或缺失结果的调用数）、`invalidToolRate = invalidToolErrors / steps`（无调用为 0）；
   - `firstSuccessStep`（第一个 `error=false` 的调用步序，1-based；无则为 null）；
   - `expectedTools`（用例可选的期望工具集合）与 `actualTools`（实际不同工具名集合，保序）：`toolSelectionAccuracy = |expected ∩ actual| / |expected ∪ actual|`（Jaccard；未配置期望工具时为 null），并记录 `matched/missing/unexpected/sequence`；
   - `trajectoryPassed`：未配置期望工具时为 true；配置时要求 `missing` 与 `unexpected` 均为空（工具集合完全一致）。
   - **用例通过条件**：`contentPassed && trajectoryPassed && 无执行错误`（只对配置了 `expectedTools` 的用例新增约束，既有用例行为不变）。
   - 逐用例轨迹存入 `eval_results.trajectory_json`；每次运行在 `eval_runs` 汇总 `tool_accuracy`（有配置期望工具用例的均值）、`avg_steps`（全部用例平均）、`redundant_calls`（合计）、`invalid_tool_rate`（总错误数 / 总步数）、`avg_first_success_step`（有首次成功用例的均值）。`ResultView` / `RunView` / `RunSummary` 均以 additive 字段返回。
2. **模拟用户与环境（`ToolMockApi` 内核端口 + `ToolMockRegistry`，会话级）**：
   - **脚本化多轮用户**：`eval_cases.follow_ups_json` 为后续用户消息数组（最多 10 轮，单条 ≤4000 字符）。`EvalService` 在同一个临时会话内逐轮调用 `ChatApi.startRun`，每轮结束后再发下一条，最终 `actual` 取最后一轮助手消息；用量/TTFT/成本按所有子 Run 聚合，轨迹事件跨轮合并，单轮 120 秒超时。
   - **mock 工具 / HTTP 响应**：`eval_cases.mock_responses_json` 经 `EvalMocks` 校验并规范化，支持 `{"tools": {"<toolName>": "输出" | [{output,error}...] | {description,inputSchema,readOnly,responses}}}`（也支持 `tools` 数组写法）与 `{"http": [{"match": "/path/", "status": 200, "body": ...}]}`；`http` 非空时自动向该会话的 Run 暴露模拟工具 `http_request`（入参 `url/method/body`，按 `match` 子串顺序命中返回 `HTTP <status>\n<body>`，status ≥400 视为 error）。
   - 内核 `ToolMockRegistry` 按 `sessionId` 保存配置：`ChatService` 构造原生 Run 可见工具列表时追加该会话的 mock 工具描述（与真实工具同名时真实工具优先，不覆盖既有工具）；`ToolGatewayImpl.invoke` 在真实解析前按 `sessionId` 拦截 mock 调用返回 `ToolResult`（无需确认、不落 Trace 工具 span），未命中配置则走原链路。评测用例在 `chatApi.createSession` 之后、`startRun` 之前注册 mock，用例结束（含异常）在 `finally` 中 `clearSession` 并删除临时会话；仅评测临时会话受影响，生产会话零行为。
3. **在线抽样评测（`eval_online_configs` + `eval_online_samples`）**：
   - 配置按工作区存表 `eval_online_configs`：`enabled`、`sample_rate`（0~100，默认 10）、`rubric`（≤2000 字符，默认通用评分标准）、`updated_by/updated_at`。接口 `GET/PUT /api/v1/admin/eval/online/config`（PUT 审计 `eval.online.config`）。
   - **确定性抽样**：对已完成（`COMPLETED`）的生产 Run，按 `run.id % 100 < sample_rate` 抽样（同一 Run 幂等，`eval_online_samples.run_id` 唯一键兜底）；`features.eval` 关闭或配置未启用/比例为 0 的工作区零行为。
   - **脱敏后再评**：`GuardrailApi.redactPii`（复用护栏内置 PII 规则：邮箱/身份证/银行卡/手机号 → `***`，不受护栏功能开关影响）对用户输入与助手最终输出脱敏后落库 `input_text/output_text` 并送入 LLM Judge；原文不进入样本表与裁判请求。
   - **LLM Judge 与低分闭环**：`ModelGateway` 默认模型裁判（`PASS` / `FAIL` 开头解析，与既有 `LLM_JUDGE` 同规则），记录裁判 `prompt_tokens/completion_tokens` 作为成本观测；`FAIL` 样本自动写入坏例标注队列（`source_type=ONLINE_SAMPLE`、`source_id=sample.id`、`run_id=生产 Run`、标签 `online-sampling` + `low-score`、备注带评分标准与裁判结论，`created_by=0`，按来源幂等不重复创建），并回填 `annotation_id`；裁判异常记 `ERROR`，`PASS` 记 `PASS`。
   - **调度与成本边界**：`EvalOnlineScheduler` 固定周期（`plugento.eval.online-scan-interval`，默认 PT5M）跨工作区按 id 倒序（最新优先）扫描最近一个周期（重叠 120 秒防漏）完成的 Run，单轮最多扫描 `plugento.eval.online-scan-batch`（默认 100）个 Run；手动接口 `POST /api/v1/admin/eval/online/scan?sinceMinutes=`（1~10080，默认 60，单次最多 500 个 Run，审计 `eval.online.scan`）并补偿该工作区遗留 `PENDING` 样本。接口 `GET /api/v1/admin/eval/online/samples?status=&page=&size=`（`PageResult`，status ∈ PENDING/PASS/FAIL/ERROR）。
4. **A/B 实验（`eval_experiments`）**：
   - 请求 `POST /api/v1/admin/eval/experiments` `{name, datasetId, variantA, variantB}`；变体 `{label?, agentProfileId?, systemPrompt?, modelProfileId?}`：`agentProfileId` 指定基准 Agent（缺省评测集绑定 Agent），`systemPrompt` / `modelProfileId` 为提示词/模型覆盖。
   - 执行：有提示词或模型覆盖时，通过 `AgentProfileApi` 克隆一个临时 Agent（名称 `A/B #<experimentId> <A|B> · <原名>`，继承源 Agent 的技能/插件/知识库组合并覆盖提示词或模型），实验结束后在 `finally` 中 `AgentProfileApi.delete` 清理临时 Agent；无覆盖时直接使用基准 Agent。A/B 各自创建一条 `eval_runs` 运行（`agent_profile_id` 为解析后的 Agent），顺序执行并等待完成。
   - 汇总：逐用例比较通过状态，`winsA = A通过且B失败`、`winsB = B通过且A失败`、`ties = 两者同结果`；`winRateA/winRateB = 胜场 / totalCases`；`costA/costB` 取两次运行 `total_cost`（无则 0），`costDiff = costA - costB`；状态 `PENDING/RUNNING/COMPLETED/FAILED`。接口 `GET /api/v1/admin/eval/experiments?page=&size=`、`GET/DELETE /api/v1/admin/eval/experiments/{id}`；审计 `eval.experiment.create/delete`。删除评测集同时删除其 A/B 实验记录。
5. **与 Agent 发布门禁打通（扩展 ADR-0096）**：`AgentPublishInput` 增加可选 `minToolAccuracy`、`maxInvalidToolRate`（0~1）与 `maxAvgSteps`（≥0）。`gateDatasetId` 非空时在既有「最近一次运行 COMPLETED 且全部通过」检查之后，再校验最近一次运行汇总的轨迹指标：`toolAccuracy ≥ minToolAccuracy`、`invalidToolRate ≤ maxInvalidToolRate`、`avgSteps ≤ maxAvgSteps`（指标为 null 视为不达标）；阈值未配 `gateDatasetId` 或超出范围返回 400 并给出明确原因。内核仍通过 `ObjectProvider<EvalApi>` 读取 `RunSummary`，不硬依赖 `plugento-eval`。管理端「版本与发布」抽屉发布弹窗新增三个可选阈值输入框。
6. **复用现有表与页面**：不新开模块、不改 `features.eval` 开关语义；`eval_datasets/eval_cases/eval_runs/eval_results/eval_annotations` 增列（全部可空/additive），新增 3 张 eval 自有表；管理端 `EvalPage` 在原页面增加轨迹列/用例模拟配置/在线抽样面板/A/B 实验面板，用例弹窗支持期望工具（逗号分隔）、多轮消息（每行一轮）与模拟环境 JSON；标注来源新增 `ONLINE_SAMPLE`。新增 `V20270116000000__eval_v3.sql`（MySQL 与 PostgreSQL 同名同版本，Schema 等价）。
7. **与 R2-7 红队评测集复用边界**：红队评测集沿用同一 `eval_datasets/eval_cases` 与匹配/LLM Judge/轨迹机制（可用 `NOT_CONTAINS`、`LLM_JUDGE`、期望工具与模拟环境表达安全断言）；本 ADR 不新增红队专用表或攻击生成器，具体红队用例集由 R2-7 主题提供。

## 后果（正面 / 代价 / 约束）

- 正面：评测从「最终答案」升级为「答案 + 轨迹」并可被发布门禁约束；多轮用户与 mock 工具/HTTP 让多步任务可离线回归；在线抽样把生产低分样本自动沉淀到现有坏例标注队列，且先脱敏再送裁判；A/B 实验给出胜率与成本差，支持提示词/模型/Agent 版本对比；全部接口与字段 additive，既有评测接口、用例与行为保持兼容。
- 代价：新增 3 张表 `eval_online_configs`/`eval_online_samples`/`eval_experiments` 与多列扩展（双侧迁移 `V20270116000000__eval_v3.sql`）；`EvalService` 注入 `ToolMockApi`/`RunInspectApi`/`GuardrailApi`/`PlatformSettingsApi`/`EvalOnlineProperties`，新增在线调度器与后台执行；A/B 实验在覆盖提示词/模型时会创建并删除临时 Agent（产生版本快照与审计记录，删除时清理）；在线抽样每个样本多一次裁判模型调用（不写 `usage_records`，仅在样本记录 tokens）。
- 约束：轨迹指标依赖 `session_events` 的 `TOOL_CALL/TOOL_RESULT` 事件，外部底座或未落该事件的运行轨迹为空（`steps=0`）；`toolAccuracy` 仅在用例配置 `expectedTools` 时非空，发布门禁阈值遇 null 视为不达标；在线抽样为确定性取模而非随机，样本分布随 Run ID 连续性变化；在线配置为工作区级且同一 Run 只评一次（不因规则调整重评）；多实例同时扫描时依赖 `run_id` 唯一键与「按来源查重」避免重复标注，裁判仍可能被重复调用一次；mock 工具仅对该会话的模型可见且优先于同名真实工具（真实工具同名时 mock 覆盖该会话内的调用）。

## 备选方案与否决原因

- **轨迹指标用 Trace 库 `trace_spans` 计算**：Trace 采样率默认 0.2 且写入异步，评测需要确定性全量；`session_events` 在同一业务库且 TOOL_CALL/TOOL_RESULT 始终落库，读成本低。
- **mock 环境做成全局工具插件**：无法按用例/会话隔离，并发用例会互相串味，且需 Agent 授权插件；会话级 `ToolMockRegistry` 对真实工具零侵入、用例结束即清理。
- **在线抽样用独立定时任务中心（`background_jobs`）逐 Run 建任务**：需要额外台账与重试语义且成本更高；沿用异常巡检（ADR-0089）的固定周期扫描 + 唯一键幂等更简单，手动扫描可即时回填。
- **A/B 变体通过修改数据集绑定 Agent 或传运行时 prompt 覆盖参数**：前者会污染评测集与 Agent 版本历史，后者需要扩展 `ChatApi.startRun` 与上下文拼装链路；临时克隆 Agent 复用既有创建/删除与版本快照，影响面小。
- **发布门禁强制要求轨迹阈值**：会让未配置期望工具的既有评测集无法发布；因此阈值全部可选，仅在请求显式传入时校验。

## 实现记录（0.0.2-rc.2）

- 迁移：`V20270116000000__eval_v3.sql`（MySQL / PostgreSQL）：`eval_cases` 增 `expected_tools_json/follow_ups_json/mock_responses_json`；`eval_results` 增 `trajectory_json`；`eval_runs` 增 `tool_accuracy/avg_steps/redundant_calls/invalid_tool_rate/avg_first_success_step`；新建 `eval_online_configs`、`eval_online_samples`、`eval_experiments`。
- 内核 / kernel-api：`ToolMockApi` + `ToolMockRegistry`（会话级 mock 工具/HTTP，`ChatService` 暴露描述、`ToolGatewayImpl` 优先拦截）；`GuardrailApi.redactPii`（复用护栏 PII 规则）；`AgentProfileApi.AgentPublishInput` 增加轨迹阈值字段，`AgentProfileService.checkEvalGate` 校验 `toolAccuracy/invalidToolRate/avgSteps`；`EvalApi` 扩展用例/结果/运行视图字段与在线抽样/A-B 实验 records 与方法。
- 评测模块：`EvalTrajectoryRules`（轨迹指标与 JSON 往返）、`EvalMocks`（mock 配置解析/校验/规范化）、`EvalService`（多轮+模拟执行、轨迹汇总、在线抽样配置/扫描/裁判/标注闭环、A/B 临时 Agent 克隆与胜率成本汇总）、`EvalOnlineProperties` + `EvalOnlineScheduler`、新增 Mapper/Row；`EvalController` 新增 `GET/PUT /online/config`、`GET /online/samples`、`POST /online/scan`、`POST/GET/DELETE /experiments` 与审计 `eval.online.config`、`eval.online.scan`、`eval.experiment.create`、`eval.experiment.delete`。
- 管理端：`EvalPage` 用例表单支持期望工具/多轮/模拟配置并展示轨迹列、运行表展示工具准确率/平均步骤/冗余/无效率、结果抽屉展示轨迹指标；新增 `OnlineSamplingPanel`（配置/立即扫描/样本表）与 `AbExperimentPanel`（新建实验/胜率成本差/详情/删除）；`AgentVersionDrawer` 发布弹窗支持轨迹门禁阈值；`agents/api.ts` 与 `eval/types.ts`、`eval/api.ts` 同步。
- 配置：`plugento.eval.online-scan-interval`（`PLUGENTO_EVAL_ONLINE_SCAN_INTERVAL`，默认 `PT5M`）与 `plugento.eval.online-scan-batch`（`PLUGENTO_EVAL_ONLINE_SCAN_BATCH`，默认 100），同步 `application.yml`、`.env.example` 与 `spec/operations/security-and-config.md`。
- 测试：`EvalV3IntegrationTest`（轨迹指标与期望工具过滤、mock 工具/HTTP 与脚本化多轮、在线抽样脱敏/低分入标注/幂等重扫、A/B 实验胜率成本差与临时 Agent 清理、发布门禁轨迹阈值、审计）；`EvalTrajectoryRulesTest`、`EvalMocksTest`、`ToolMockRegistryTest` 单测。
- 文档：ADR-0106、`spec/architecture/overview.md`、`spec/agents/agents-and-skills.md`、`spec/api/api.md`、`spec/architecture/data-model.md`、`spec/frontend/ux.md`、`spec/operations/security-and-config.md`、`spec/operations/testing-and-delivery.md`、语义图 `domain.evaluation` 与 `domain.agent-versioning` 节点。

## 参考

- `backend/plugento-eval/src/main/java/io/github/xiaou61/plugento/eval/application/EvalService.java`
- `backend/plugento-eval/src/main/java/io/github/xiaou61/plugento/eval/application/EvalTrajectoryRules.java`
- `backend/plugento-eval/src/main/java/io/github/xiaou61/plugento/eval/application/EvalMocks.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolMockRegistry.java`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/tool/ToolMockApi.java`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/eval/EvalApi.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentProfileService.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/EvalController.java`
- `frontend/apps/admin/src/features/eval/`
- `frontend/apps/admin/src/features/agents/AgentVersionDrawer.tsx`

# ADR-0095 · 评测中心 2.0：坏例标注队列、LLM Judge、数据集导入导出与性能基准

- 状态：Accepted（0.0.2-rc.1 已实现）
- 日期：2026-12-31
- 相关：[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0049](ADR-0049-agent-evaluation-center.md)、[ADR-0089](ADR-0089-run-anomaly-insight.md)、[ADR-0093](ADR-0093-cost-guard-pricing-and-budgets.md)、[ADR-0094](ADR-0094-performance-observability-and-slo-gate.md)

## 背景

rc.4 的评测中心（ADR-0049）只有评测集/用例/回归执行，用例匹配为 `CONTAINS / EXACT / REGEX` 三种确定性文本匹配，存在三类缺口：

1. **质量判断能力不足**：开放式回答无法用固定字符串断言，需要 LLM Judge（按评分标准由裁判模型给出 PASS/FAIL）；同时需要否定式断言（`NOT_CONTAINS`）表达「不能出现某些内容」。
2. **缺少人工反馈闭环**：运行记录 / 评测结果中的坏例只能口头反馈，没有标注队列记录标签、备注、认领人与处理状态（开放/已认领/已解决/已忽略），异常巡检（ADR-0089）发现的坏例也缺少统一沉淀入口。
3. **评测集无法跨环境迁移，评测运行缺少性能维度**：用例只能手工录入；评测运行只有平均耗时，没有 P95、平均 TTFT 与成本，无法按版本做性能基准对比。

对标同类平台（LangSmith/Langfuse/Dify 的标注队列、LLM-as-judge、数据集导入导出与实验对比），在 `plugento-eval` 既有 4 张表与 `features.eval` 开关内扩展，不新开模块、不改既有匹配语义。

## 决策

1. **匹配模式扩展（`eval_cases.match_mode` 仍为 `VARCHAR(16)`，无需变更列）**：新增 `NOT_CONTAINS`（忽略大小写，期望文本非空且实际输出不包含该文本即通过）与 `LLM_JUDGE`（`expected_text` 作为评分标准/Rubric）。
   - `LLM_JUDGE` 执行：`EvalService` 通过 `ModelGateway.stream` 调用模型（`ModelRequest` 不带 profile 走工作区默认模型，`runId` 为空不记 usage），system 提示要求「只输出一行结论：以 PASS 或 FAIL 开头 + 一句理由」，user 携带【用户输入】【评分标准】【实际输出】；解析回复首行是否以 `PASS` 开头（或行首 PASS 单词）判定通过；裁判调用异常记录到该用例 `errorMessage`（`LLM Judge 调用失败：…`）并判失败，不中断整次评测。裁判调用沿用 Guardrails 输出检查与 Cost 计价上下文（无 runId 不计 usage）。
   - `fillCase` 校验扩展为五种模式，非正则在保存时报 400。
2. **评测性能基准**：`eval_runs` 新增 `p95_latency_ms BIGINT`、`avg_ttft_ms BIGINT`、`total_cost DECIMAL(18,6)`。每个用例子 Run 达到终态后，通过 `EvalUsageMapper.aggregateByRun(childRunId)` 读取 `usage_records` 的 `AVG(ttft_ms)` 与 `SUM(cost_amount)`（记录数 >0 才计入），累加后汇总为本次评测运行的 `avgTtftMs`（有样本用例的 TTFT 均值）与 `totalCost`；`p95LatencyMs` 对逐用例墙钟耗时取 nearest-rank P95。`RunView` / `RunSummary` 增加三个字段（additive），管理端评测运行表与结果抽屉展示 P95、平均 TTFT 与成本，可按运行对比版本性能基准。
3. **评测集导出 / 导入**：`GET /api/v1/admin/eval/datasets/{id}/export` 返回 `{dataset, cases}`（含全部用例字段，可用于跨环境备份/迁移）；`POST /api/v1/admin/eval/datasets/{id}/import` 接收 `{cases:[CaseInput...]}`，单次 1~500 条，逐条校验（模式/正则/长度），任一条非法整批拒绝（事务回滚），审计 `eval.dataset.import`（targetType=`eval-dataset`）。
4. **坏例标注队列 `eval_annotations`（业务库，eval 模块自有表）**：字段 `id, workspace_id, source_type(RUN/EVAL_RESULT), source_id, run_id, title, input_text, actual_text, note, tags_json, status(OPEN/CLAIMED/RESOLVED/IGNORED), assignee_id, created_by, created_at, updated_at`；索引 `(workspace_id, status)`、`(source_type, source_id)`。
   - 接口（全部在 `features.eval` 门控下，ADMIN）：
     - `GET /api/v1/admin/eval/annotations?status=&tag=&page=&size=`（status 非法 400；tag 在已加载列表内过滤后分页）；
     - `POST /api/v1/admin/eval/annotations`（`sourceType` 默认 RUN，仅 RUN/EVAL_RESULT；`sourceId>0`；`title` 必填 ≤200；`input/actual/note` ≤4000；`tags` 去空去重最多 10 个且每个 ≤32 字符；新标注状态 OPEN；审计 `eval.annotation.create`）；
     - `PUT /api/v1/admin/eval/annotations/{id}`（可改 note/tags/status/assigneeId；`assigneeId<=0` 清空；审计 `eval.annotation.update`）；
     - `POST /api/v1/admin/eval/annotations/{id}/claim`（置 CLAIMED、assigneeId=当前用户；审计 `eval.annotation.claim`）；
     - `DELETE /api/v1/admin/eval/annotations/{id}`（审计 `eval.annotation.delete`）。
   - 标注与异常巡检/评测结果解耦：仅按来源类型与来源 ID 关联，不级联删除来源（删除评测集/运行不自动删标注；由管理员在标注队列清理）。
5. **管理端评测中心页增强**：用例弹窗匹配方式增加 `NOT_CONTAINS` 与 `LLM_JUDGE`（期望字段标签改为「期望输出 / LLM Judge 评分标准」）；评测集行新增「导出」按钮（浏览器下载 JSON），用例抽屉新增「导入 JSON」弹窗（粘贴导出 JSON 或 `{cases:[...]}`，服务端逐条校验）；评测运行表与结果抽屉新增 P95 耗时、平均 TTFT、成本列；新增「坏例标注队列」面板（表格：标题/来源/状态/标签/备注/操作；新建标注弹窗：来源类型/来源 ID/标题/输入/实际输出/备注/标签；操作：认领/解决/忽略/删除）。
6. **边界与后续**：不做自动 LLM Judge 在线抽样（后续可接统一任务中心定时抽样调用标注/评测）；不做按版本自动对比图表（当前通过评测运行列表的 P95/TTFT/成本列人工对比）；标注队列不自动把坏例转为评测用例（后续可加「转为用例」按钮）；`LLM_JUDGE` 是一次额外模型调用，会计入模型路由网关/供应商费用但不写 `usage_records`（无 runId），如需计量可后续补虚拟 runId；裁判模型使用工作区默认模型，不支持按评测集指定裁判模型。

## 后果（正面 / 代价 / 约束）

- 正面：开放式回答可用 LLM Judge 按评分标准判定；支持否定断言；评测运行带 P95/TTFT/成本性能基准；评测集可导出/导入跨环境迁移；坏例有统一标注队列（标签/备注/认领/解决/忽略），为质量治理和异常巡检提供沉淀入口；全部默认不变（既有匹配行为、既有接口字段仅 additive）。
- 代价：`eval_runs` 增加 3 列 + 新建 `eval_annotations` 表（双侧迁移）；`EvalService` 注入 `ModelGateway`/`EvalUsageMapper`/`EvalAnnotationMapper`，LLM_JUDGE 每个用例多一次模型调用；管理端评测页新增导入导出与标注队列区块。
- 约束：LLM_JUDGE 判定依赖裁判模型输出以 PASS 开头，格式异常按失败处理；标注 tag 过滤先全量读后内存过滤分页（单工作区标注量预期较小）；导入 500 条上限、事务整批成功/失败；删除评测集不级联删标注。

## 备选方案与否决原因

- **LLM Judge 走独立裁判模型配置**：需要新增评测集/设置字段与模型选择 UI，本期先用工作区默认模型，简单可用；后续按需求扩展。
- **把标注队列放进 `plugento-observability` 或新模块**：标注围绕评测/运行质量闭环，放 `plugento-eval` 与评测中心同一功能开关与页面，避免跨模块与多一个开关；不新开模块。
- **LLM Judge 在评测服务外单独做批处理**：评测执行已在虚拟线程异步逐用例 Run，直接在同一流程内调用裁判模型即可复用结果落库与超时/清理逻辑。
- **导出为 CSV/XLSX**：评测用例含多行文本与正则/评分标准，JSON 无损且与导入结构一致；CSV/Excel 易转义出错，暂不提供。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270107000000__eval_v2.sql`（MySQL / PostgreSQL）：`eval_runs` 增 `p95_latency_ms/avg_ttft_ms/total_cost`；新建 `eval_annotations`。
- 模块：`kernel-api` `EvalApi` 扩展匹配模式/导出导入/标注 records 与 `RunView/RunSummary` 性能字段；`plugento-eval` 新增 `EvalUsageMapper`/`EvalUsageRow`、`EvalAnnotationMapper`/`EvalAnnotationRow`，`EvalService` 实现 NOT_CONTAINS/LLM_JUDGE（`ModelGateway` 裁判）、P95/TTFT/成本聚合、导出导入、标注 CRUD/认领；`EvalController` 新增 7 个端点与审计 `eval.dataset.import`、`eval.annotation.*`。
- 管理端：`EvalPage` 新匹配模式/性能基准列/导出导入/坏例标注队列面板；`eval/api.ts` 与 `eval/types.ts` 同步。
- 测试：`EvalV2IntegrationTest`（LLM_JUDGE PASS/FAIL、NOT_CONTAINS、P95/TTFT 基准字段、导出/导入及非法 400、标注创建/标签过滤/认领/解决/删除/非法校验/审计）；`EvalIntegrationTest` 回归通过。
- 文档：ADR-0095、api/data-model/ux/testing/product 与语义图 `domain.evaluation` 节点同步。

## 参考

- `backend/plugento-eval/src/main/java/io/github/xiaou61/plugento/eval/application/EvalService.java`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/eval/EvalApi.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/EvalController.java`
- `frontend/apps/admin/src/features/eval/`

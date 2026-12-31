# ADR-0093 · 成本与配额治理：模型单价、cached token 计价、成本归因与预算硬停

- 状态：Accepted（0.0.2-rc.1 已实现）
- 日期：2026-12-31
- 相关：[product/overview.md](../product/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0015](ADR-0015-model-routing-gateway-mvp.md)、[ADR-0033](ADR-0033-multi-window-shared-user-token-quotas.md)、[ADR-0089](ADR-0089-run-anomaly-insight.md)

## 背景

平台已有 `usage_records`（每次模型调用 prompt / completion tokens 与耗时）与每 Agent 的多窗口 Token 配额（ADR-0033，单位 M），但存在四个缺口：

1. **没有货币化成本口径**：Token 数不等于预算/账单，管理员无法按模型单价看到「花了多少钱」，也无法按工作区/Agent/用户归因。
2. **没有预算硬停**：只能在事后看用量统计，单个工作区或某个 Agent/用户跑飞时没有日/月金额兜底。
3. **没有 cached token 口径**：供应商（DeepSeek / OpenAI 等）在 `usage.prompt_tokens_details.cached_tokens` 或 `prompt_cache_hit_tokens` 返回缓存命中 token，内置 `OpenAiCompatibleModelProvider` 丢弃了该字段（模型路由网关 Go 侧已记录 `cached_tokens`，但内核直连路径没有）。
4. **现有配额模型粒度单一**：仅 Agent 级 Token 窗口配额，缺少面向管理层的工作区级/用户级金额预算与成本归因报表。

对标同类平台的 Cost Guard（含网关按 key/团队/模型的成本归因与预算控制），在「不新开模块、不动既有 Token 配额语义」的前提下，补齐成本治理闭环：模型单价表 → 每次调用计价并落库 → 成本归因报表 → 预算校验与硬停。

## 决策

1. **模型单价表 `model_prices`（业务库，kernel 自有表）**：字段 `id, workspace_id, model_pattern, input_price_per_m, output_price_per_m, cached_input_price_per_m, currency, enabled, created_at, updated_at`；唯一键 `(workspace_id, model_pattern)`；价格单位**每百万 tokens**，`DECIMAL(12,4)`，非负；`currency` 默认 `CNY`，3~8 位大写字母；`model_pattern` 支持精确模型名或末尾单个通配符 `*`（如 `gpt-4o*`）；匹配规则：精确匹配优先，否则匹配最长前缀的通配符；单价 CRUD 仅 ADMIN，路径 `/api/v1/admin/cost/prices`，审计 `model-price.create/update/delete`。工作区价格快照缓存 30 秒，CRUD 立即失效。
2. **`usage_records` 扩展**：新增 `cached_tokens INT NOT NULL DEFAULT 0`、`cost_amount DECIMAL(18,6) NULL`、`currency VARCHAR(8) NULL`。`OpenAiCompatibleModelProvider` 解析 `usage.prompt_tokens_details.cached_tokens`（兼容 `prompt_cache_hit_tokens`）并通过 `ModelChunk.cachedTokens` 上报（保留旧 5 参构造器兼容所有既有调用）；`ModelGatewayImpl` 汇总 cached tokens，按工作区单价计算本次成本并随 usage 记录落库。**计价公式**：`billablePrompt = max(0, prompt - cached)`；`cost = billablePrompt × input_price_per_m / 1e6 + cached × cached_input_price_per_m / 1e6 + completion × output_price_per_m / 1e6`，结果保留 6 位小数、HALF_UP；未匹配到启用单价时 `cost_amount/currency` 为 NULL（不计费、不阻断）。
3. **成本预算表 `cost_budgets`**：字段 `id, workspace_id, scope(WORKSPACE/AGENT/USER), target_id(0=工作区), period(DAILY/MONTHLY), limit_amount DECIMAL(14,4), enabled, created_by, created_at, updated_at`；唯一键 `(workspace_id, scope, target_id, period)`；周期按服务器默认时区自然日/自然月计算；`limit_amount > 0`；预算 CRUD 仅 ADMIN，路径 `/api/v1/admin/cost/budgets`，审计 `cost-budget.create/update/delete`。
4. **预算硬停**：`CostService.assertBudgets(workspaceId, agentProfileId, userId)` 在 `ChatService.startRun` / `regenerateLast` 创建新 Run 前检查所有启用且适用的预算（工作区 / 当前 Agent / 当前发起人），已用金额 ≥ 限额时抛 `QuotaExceededException` → HTTP 429（消息含范围、周期、已用/限额），不创建 Run、不 rewind；`CostService.assertWorkspaceBudget(workspaceId)` 在 `ModelGatewayImpl.stream` 每次模型调用前再兜底检查工作区预算，超限抛异常使 Run 以 FAILED 收尾（防止多步循环绕过启动前检查）。已开始的 Run 允许完成（沿用 ADR-0033 软预算口径）。未配置任何启用预算时零行为。
5. **成本归因报表 `GET /api/v1/admin/cost/report?days=30`（1~365）**：基于 `usage_records` + `runs/sessions/agent_profiles/users` 聚合，返回 `totalCost/currency/requests/promptTokens/completionTokens/cachedTokens` 以及 `byModel`（含 currency）、`byAgent`（Agent 名/ID）、`byUser`（发起人 `COALESCE(runs.initiator_user_id, sessions.user_id)`，姓名/用户名）三组归因；`GET /api/v1/admin/cost/budgets/status` 返回每个预算的 `targetName/limitAmount/usedAmount/usedPercent/exceeded/periodStart/periodEnd`；`GET /api/v1/admin/usage` 与 `/summary` 增加 `cachedTokens/costAmount/currency/totalCost`。
6. **管理端**：运行治理新增「成本与配额」页（`features/cost`，路由 `cost`）：汇总卡（估算总费用/请求数/Prompt/Completion/Cached Tokens）、成本报表（按模型/Agent/用户）、成本预算（状态表 + 配置表 + 新建/编辑/删除）、模型单价（分页表 + 新建/编辑/删除，通配符与每百万 tokens 计价提示）；「用量统计」页新增 Cached tokens/费用列与缓存 Token/估算费用汇总卡。
7. **边界与后续**：不替代、不改变既有 Agent 多窗口 Token 配额（ADR-0033），两者同时生效；成本为估算值（依赖配置的单价，不接入供应商账单）；`API Key` 维度归因/预算与按模型/Agent 预算以外的币种换算、预算告警通知留后续；外部运行底座未上报 token 的调用无法计价；流式/多轮调用按每次模型请求分条记录 usage。

## 后果（正面 / 代价 / 约束）

- 正面：管理员配置模型单价后即可看到每次调用与各维度的估算成本，支持 cached token 计价与供应商缓存观察；工作区/Agent/用户日/月预算在创建 Run 前 429 硬停并在模型调用前兜底；报表/用量页可视；默认无单价/无预算时行为与既有完全一致，不引依赖、不新开模块。
- 代价：新增 2 张表 + `usage_records` 3 列（双侧迁移）、`CostAdminApi`/`CostService`/Controller/管理端页面；`ModelChunk` 增加 `cachedTokens`（保留 5 参构造器，全部既有调用无需改动）；`ChatService` / `ModelGatewayImpl` 增加 1 个依赖与预算检查；预算查询每次新建 Run/模型调用读启用预算表（行数很少），单价 30 秒缓存。
- 约束：未配置单价时 `cost_amount` 为 NULL、报表总额为 0；预算超限只拒绝新 Run，进行中的 Run 允许完成（与 Token 配额一致）；成本没有审批/币种汇率换算，仅按单价表币种展示；`cost_budgets` 按 `target_id` 引用 Agent/用户但不做跨模块存在性校验（删除 Agent/用户后残留预算行需人工清理）。

## 备选方案与否决原因

- **在 `llm_profiles` 上加单价字段**：单价按模型而非按 Profile，切换 Profile 共享模型时重复配置，且无法按通配符（如 `gpt-4o*`）覆盖新模型；改用独立 `model_prices`。
- **接入供应商账单/外部计费服务**：需要外部凭据与网络，内网部署不可用；本仓库以单价表估算并落每次调用成本，满足预算与归因。
- **只在模型路由网关做成本治理**：直连内核的 `ModelGatewayImpl` 不经过 Go 网关，且 Agent/用户维度在业务库；必须在 kernel 侧计价与拦截。
- **预算只在 Run 启动前检查**：多步工具循环在单次 Run 内可产生多次模型调用；启动前 429 + 每次模型调用前工作区兜底，兼顾体验与止损。
- **新开 `plugento-cost` 模块**：与内核 ChatService/ModelGateway/Usage 强耦合，且收口期不开大模块；放入 kernel + kernel-api + web 即可。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270105000000__cost_governance.sql`（MySQL / PostgreSQL）：`usage_records` 加 `cached_tokens/cost_amount/currency`；新建 `model_prices`、`cost_budgets`。
- 内核：`kernel-api` 新增 `CostAdminApi`；扩展 `UsageAdminApi`/`ModelChunk`（`cachedTokens` + 5 参兼容构造器）；`kernel` 新增 `ModelPriceMapper`/`CostBudgetMapper`/`CostStatsMapper` 及 Row、`CostService`（单价/预算 CRUD、计价 quote、报表、`assertBudgets`/`assertWorkspaceBudget`、30 秒单价缓存）；`OpenAiCompatibleModelProvider` 解析 cached token；`ModelGatewayImpl` 记录 cached/cost/currency 并调用工作区预算兜底；`ChatService` 启动/重新生成前预算检查。
- 接口：`plugento-web` 新增 `CostAdminController`（`/api/v1/admin/cost/prices|budgets|budgets/status|report` + 审计 `model-price.*`、`cost-budget.*`）；用量接口新增字段。
- 管理端：`frontend/apps/admin/src/features/cost`（`CostPage`），路由 `cost` 注册到运行治理；`UsagePage` 增加缓存 token/费用列与汇总卡。
- 测试：`CostGovernanceIntegrationTest`（通配符单价 + cached token 精确计价 0.0182、usage 记录/汇总、报表 byModel/byAgent/byUser、工作区日预算超限 429、放宽/删除后恢复、审计）；回归迁移/架构守卫测试。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/CostService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ModelGatewayImpl.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`
- `backend/plugento-builtin-llm/src/main/java/io/github/xiaou61/plugento/builtin/llm/OpenAiCompatibleModelProvider.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/CostAdminController.java`
- `frontend/apps/admin/src/features/cost/`

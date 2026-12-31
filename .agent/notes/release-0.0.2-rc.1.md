# Plugento 0.0.2-rc.1

Plugento **0.0.2-rc.1** 是 `0.0.1-rc.5` 之后的第一个候选版本，聚焦企业级治理、可靠性与性能收口：新增运行异常巡检、工具治理补齐、统一后台任务中心与投递可靠性、安全护栏与 DLP、成本与配额治理、性能可观测与 SLO 门禁、评测中心 2.0、Agent 版本化与发布门禁、执行链路加速、容量与多实例收口共 10 个主题（ADR-0089～ADR-0098），并同步管理端页面、规格文档、语义图与自动化测试。本版本无破坏性变更，数据库迁移均为新增表/列/索引。

## 本版本亮点

### 1. 运行异常巡检（#192，ADR-0089）

- 规则版异常标记 `run_anomalies`：`FALSE_SUCCESS`（失败工具后仍输出成功话术）、`MISSING_ENTITY_ARG`、`COST_DRIFT` 三条确定性规则；证据仅存截断片段（单字段 ≤500 字、总 ≤4000），保留 90 天。
- 定时（默认 5 分钟，`PLUGENTO_OBSERVABILITY_ANOMALY_SCAN_INTERVAL`）与手动扫描（`POST /api/v1/admin/observability/anomalies/scan`，审计 `observability.anomaly.scan`）；`RunInspectApi` 只读端口与 `GET /api/v1/admin/observability/anomalies`。
- 管理端运行记录异常徽标 /「仅看异常」/「扫描异常」、运行详情「异常」Tab、异常卡片「生成评测用例」与监控大盘按 Agent 分组 `byAgent`；迁移 `V20270102000000__run_anomalies.sql`。

### 2. 工具治理补齐（#193，ADR-0090）

- T1 可修正报错：未知工具提示（渐进披露开启提示 `tool_search`，否则给出 ≤3 个已授权相近工具且不泄露未授权名称）、`TOOL_NOT_ALLOWED` 提示、参数必须是 JSON 对象与顶层 `required` 轻量校验、兜底异常附 inputSchema 提示、MCP 网关超时文案「结果未知，不要重复调用同一参数…」。
- T2 `tool_search` 拆词与归一化（`_`/`-`）、插件清单 `mcp.toolAliases` / `ToolDescriptor.aliases`（白名单、去重、≤8 个、≤40 字符）别名检索与排序、`tool_describe` 返回别名。
- T3 返回值瘦身约定与 `docs/plugin-development.md` / `plugins/_gateway-template` 示例；T4 常驻工具只观察；管理端插件卡片展示 MCP 工具与别名。

### 3. 统一后台任务中心与投递可靠性（#194，ADR-0091）

- `background_jobs` 通用台账（唯一幂等键 `(workspace_id, idempotency_key)`、`BackgroundJobHandler` SPI、到期认领、指数退避 30s×2^(attempt-1) 上限 1h、死信与手动重试）。
- `BackgroundJobApi` 聚合定时任务、出站 Webhook、推送投递、评测运行、工作流运行最近 200 条执行历史；`GET /api/v1/admin/jobs/**`（重试写 `job.retry` 审计）。
- 管理端「任务中心」页（汇总卡、来源与状态筛选、自动刷新、重试与重跑）；迁移 `V20270103000000__background_jobs.sql`。

### 4. 安全护栏与 DLP（#195，ADR-0092）

- `guardrail_policies`（KEYWORD/REGEX × BLOCK/REDACT × INPUT/OUTPUT/TOOL/ALL）与 `/api/v1/admin/guardrails/policies` CRUD（审计 `guardrail.policy.create/update/delete`）。
- 平台设置新增 `guardrails` 分组：`guardrails.enabled`、`guardrails.piiRedaction`（手机号/邮箱/身份证号/银行卡号脱敏为 `***`）、`guardrails.untrustedBoundary`，默认关闭。
- 输入（`ChatService` 拒绝/脱敏后入队）、模型输出（`ModelGatewayImpl` 流式脱敏/中止）、工具输出（`ToolGatewayImpl` 脱敏/拦截 + 不可信边界包裹）三关口；命中审计 `guardrail.hit` 只记策略名与阶段不落原文；管理端「安全护栏」页；迁移 `V20270104000000__guardrail_policies.sql`。

### 5. 成本与配额治理（#196，ADR-0093）

- `model_prices` 模型单价（每百万 tokens、支持末尾 `*` 通配符、cached 输入单价与币种）；`usage_records` 扩展 `cached_tokens/cost_amount/currency`，`OpenAiCompatibleModelProvider` 解析 cached token，`ModelGatewayImpl` 按 `billablePrompt=max(0,prompt-cached)` 逐次计价。
- `cost_budgets` 工作区/Agent/用户日/月预算，`ChatService.startRun/regenerateLast` 启动前 429 硬停 + `ModelGatewayImpl` 调用前工作区兜底；`/api/v1/admin/cost/prices|budgets|budgets/status|report` 成本归因报表与管理端「成本与配额」页；用量统计页展示缓存 Token 与费用；迁移 `V20270105000000__cost_governance.sql`。

### 6. 性能可观测与 SLO 门禁（#197，ADR-0094）

- `usage_records.ttft_ms` 首 Token 延迟（`ModelGatewayImpl` 首个内容 chunk 计时）；`PerformanceService` 从 `runs/usage_records` 窗口样本（上限 2000）计算 Run/模型/Agent p50/p95/p99、成功率、TTFT、Prompt/Completion/Cached 均值，并从 `trace_spans` 聚合 LLM/工具耗时分解。
- `plugento.observability.slo.*` 4 项阈值（`PLUGENTO_SLO_*` 可覆盖）与 `GET /api/v1/admin/observability/performance?window=60` 返回 `sloBreached`；管理端「性能与 SLO」页；`scripts/loadtest/check-slo.mjs` 读取 k6 summary 作为发版门禁；迁移 `V20270106000000__performance_ttft.sql`。

### 7. 评测中心 2.0（#198，ADR-0095）

- 匹配模式新增 `NOT_CONTAINS` 与 `LLM_JUDGE`（`expected` 为评分标准，经 `ModelGateway` 默认模型裁判，PASS/FAIL 判定）。
- `eval_runs` 新增 `p95_latency_ms/avg_ttft_ms/total_cost` 性能基准并按子 Run usage 聚合；评测集 JSON 导出/导入（1~500 条整批校验，审计 `eval.dataset.import`）。
- `eval_annotations` 坏例标注队列（标签/备注/认领/解决/忽略，来源 RUN/EVAL_RESULT）与 `/api/v1/admin/eval/annotations` 系列接口；管理端评测页基准列、导出导入与标注面板；迁移 `V20270107000000__eval_v2.sql`。

### 8. Agent 版本化与发布门禁（#199，ADR-0096）

- `agent_profile_versions` 不可变版本快照（创建/更新/回滚自动记录，同值跳过，老数据首次操作补录 v1），`agent_profiles` 新增 `published_version_no/canary_version_no/canary_percent`。
- 版本列表/详情/字段级 diff；`POST /{id}/publish` 可选 `gateDatasetId` 评测门禁（评测集须绑定当前 Agent 且最近一次运行 `COMPLETED` 全通过，否则 400）；`POST /{id}/canary` 0~100% 按 `session.id % 100 < percent` 稳定分桶灰度；`POST /{id}/versions/{versionNo}/rollback` 复制旧快照为新版本并恢复配置；审计 `agent.publish/agent.canary.update/agent.rollback`。
- 管理端 Agent 市场「版本」按钮与「版本与发布」抽屉（状态栏/版本历史/对比/快照 JSON/发布门禁/灰度/回滚）；`ChatService.resolveAgentProfile` 灰度覆盖；迁移 `V20270108000000__agent_versions.sql`。

### 9. 执行链路加速（#200，ADR-0097）

- Harness 同轮连续只读工具并行：`ToolGateway.canRunInParallel` 默认 `false`，仅只读、非 COMMUNITY、策略无需确认的工具返回 `true`；虚拟线程并发执行，事件与 tool 消息按模型原顺序回填，写操作/需确认调用保持串行并作为分组边界。
- 性能面板新增前缀缓存命中率 `cacheHitRatePercent`（`RunPerf/ModelPerf`）。
- 模型路由网关租户隔离响应缓存：进程内 TTL+LRU（默认 60s / 512 条，`PLUGENTO_GATEWAY_RESPONSE_CACHE_*`），键含客户端 API Key ID，仅缓存确定性非流式纯文本补全，`X-Plugento-Cache: HIT/MISS`，`/admin/api/overview` 返回 `responseCache` 统计。
- 知识检索短 TTL 结果缓存 `RetrievalCache`（默认 30s / 500 条 LRU，`PLUGENTO_KNOWLEDGE_RETRIEVAL_CACHE_TTL_SECONDS`），分块替换/文档删除/Embedding 变更按工作区失效，缓存键携带 `AclApi.aclVersion` 使 ACL 变更后立即失效。

### 10. 容量与多实例收口（#201，ADR-0098）

- 平台设置新增「容量与背压」分组：`capacity.backpressureEnabled`（默认关闭，`PLUGENTO_CAPACITY_BACKPRESSURE_ENABLED`）、`capacity.maxActiveRunsPerWorkspace`（1~500，默认 20）、`capacity.maxQueuedRunsPerWorkspace`（0~1000，默认 100）。
- `CapacityService` 实时聚合工作区活跃/排队 Run；`ChatService.startRun/regenerateLast` 超限返回 429（并发上限 / 排队上限中文提示），进程内累计拒绝计数；`GET /api/v1/admin/capacity/status` 与管理端「运行治理 · 容量与背压」页。
- `ClusterLock.tryLock(name, ttlMs)` 为定时任务与后台任务调度轮询加 Redis 命名锁（数据库原子 claim 兜底，单实例/Redis 异常放行）。
- `scripts/loadtest/k6-capacity.js`（ramp/soak）+ `scripts/loadtest/analyze-capacity.mjs`（多档 k6 summary 汇总、按 SLO v1 阈值识别拐点与建议容量上界、Markdown/JSON、`--strict`）+ 自测 `analyze-capacity.test.mjs`。

### 管理端与文档

- 新增/增强管理端页面：运行记录异常与异常 Tab、安全护栏、成本与配额、性能与 SLO、评测中心 2.0、任务中心、Agent 版本与发布抽屉、容量与背压；插件卡片展示工具别名；设置页新增「安全护栏与 DLP」「容量与背压」分组。
- `spec/` 新增 ADR-0089～ADR-0098 与对应 api/data-model/ux/agents/extensions/operations 文档；语义图新增 `domain.agent-versioning`、`domain.execution-acceleration`、`domain.capacity-multi-instance` 等节点并复核全部触及节点。

## 升级与部署

- **升级路径**：遵循 ADR-0063 逐 RC 升级（`0.0.1-rc.5` → `0.0.2-rc.1`，不跨 RC 跳级）；升级前按 `spec/operations/upgrade-backup-restore-runbook.md` 备份业务库与 Trace 库。
- **数据库迁移**：本版本不新增基线，活跃链为 `V20261227000000__baseline_rc4.sql` + rc.5 的 11 个增量 + 0.0.2-rc.1 的 7 个增量（MySQL 与 PostgreSQL 同名同版本，共 19 个版本、等价 96 张表）。自 `0.0.1-rc.5` 升级仅执行以下 7 个新增迁移（均为新增表/列/索引）：
  - `V20270102000000__run_anomalies.sql`
  - `V20270103000000__background_jobs.sql`
  - `V20270104000000__guardrail_policies.sql`
  - `V20270105000000__cost_governance.sql`
  - `V20270106000000__performance_ttft.sql`
  - `V20270107000000__eval_v2.sql`
  - `V20270108000000__agent_versions.sql`
- **新增环境变量**（完整见 `.env.example` 与 `spec/operations/security-and-config.md`）：
  - `PLUGENTO_OBSERVABILITY_ANOMALY_SCAN_INTERVAL`、`PLUGENTO_OBSERVABILITY_ANOMALY_SCAN_BATCH`
  - `PLUGENTO_BACKGROUND_JOBS_POLL_INTERVAL_MS`
  - `PLUGENTO_SLO_RUN_P95_DURATION_MS`、`PLUGENTO_SLO_RUN_FAILURE_RATE_PERCENT`、`PLUGENTO_SLO_RUN_P95_TTFT_MS`、`PLUGENTO_SLO_MODEL_P95_LATENCY_MS`
  - `PLUGENTO_CAPACITY_BACKPRESSURE_ENABLED`
  - `PLUGENTO_KNOWLEDGE_RETRIEVAL_CACHE_TTL_SECONDS`
  - `PLUGENTO_GATEWAY_RESPONSE_CACHE_TTL_SECONDS`、`PLUGENTO_GATEWAY_RESPONSE_CACHE_MAX_ENTRIES`、`PLUGENTO_GATEWAY_RESPONSE_CACHE_SEMANTIC`
- **新增平台设置分组**（管理端「系统设置」）：`guardrails`（`guardrails.enabled` / `piiRedaction` / `untrustedBoundary`，默认关闭）、`capacity`（`capacity.backpressureEnabled` 默认关闭 / `maxActiveRunsPerWorkspace` / `maxQueuedRunsPerWorkspace`）。
- **后端**：`cd backend && mvn -B -DskipTests package`，产物 `backend/plugento-app/target/plugento-app-0.0.2-rc.1.jar`。
- **前端**：`cd frontend && pnpm install --frozen-lockfile && pnpm -r build`；部署 `apps/web/dist` 到 `/`、`apps/admin/dist` 到 `/admin/`，`apps/gateway` 产物输出到 `gateway/internal/web/dist` 并内嵌进 Go 网关。
- **本 Release 附件**：
  - `plugento-app-0.0.2-rc.1.jar`
  - `plugento-gateway-linux-amd64`
  - `plugento-mcp-gateway-linux-amd64`
  - `plugento-mock-mcp-linux-amd64`
  - `SHA256SUMS`

## 验证

- **语义图发版前全量核对**：`python scripts/validate-graph.py` 通过（32 节点 / 151 codeSeeds / 117 specRefs / 68 边）；自 `v0.0.1-rc.5` 以来触及的节点（含 `shared.tool-registry`、`domain.extensions`、`domain.model-gateway`、`domain.acl-governance` 及 10 个主题新增/更新节点）逐一复核并更新 `verifiedAt`；`python scripts/render-graph.py` 重新生成 `spec/architecture/semantic-graph.html`。
- **CI（六个 job）**：Backend tests（MySQL + 全量集成测试）、Backend tests (PostgreSQL)（`PostgresSmokeIntegrationTest` + 迁移守卫测试）、Frontend and SDK checks、Docs sites build（三站构建）、MCP gateway（Go）、Model routing gateway（Go）在 master 上全绿。
- **主题测试（已合并且 CI 通过）**：`RunAnomalyIntegrationTest`/`RunAnomalyRulesTest`、`ToolGovernanceIntegrationTest`/`ToolGatewayImplTest`/`ToolDiscoveryToolProviderTest`、`BackgroundJobCenterIntegrationTest`、`GuardrailIntegrationTest`、`CostGovernanceIntegrationTest`、`PerformanceObservabilityIntegrationTest`/`PerformanceStatsTest`、`EvalV2IntegrationTest`/`EvalIntegrationTest`、`AgentVersioningIntegrationTest`/`AgentVersionSnapshotsTest`、`DefaultHarnessEngineParallelTest`/`RetrievalCacheTest`/`gateway cache_test.go`、`CapacityServiceTest`/`CapacityIntegrationTest`/`scripts/loadtest/analyze-capacity.test.mjs`；`ArchitectureGuardTest`、`ModularityTest`、`PostgresMigrationDialectTest`、`MigrationVersionFormatTest` 通过。
- **发版前本地构建**：后端 `mvn -B -DskipTests package`、前端 `pnpm install --offline --frozen-lockfile && pnpm -r build`、Go 网关 `GOOS=linux GOARCH=amd64 go build -trimpath -ldflags "-s -w"` 交叉编译并生成 `SHA256SUMS`；文档站随 CI `Docs sites build` 构建通过。

## 已知限制

- **隔离环境真多人压测待执行**：`scripts/loadtest/k6-capacity.js`（ramp/soak）与 `analyze-capacity.mjs` 拐点报告工具已就绪，真实压测数字与拐点仍需在隔离环境执行后按 `scripts/loadtest/README.md` / `report-template.md` 补入，仓库不预填。
- **外部环境验收待执行**：真实 OIDC / 企业微信 / 钉钉飞书 / ACP / OpenSandbox 外部环境联调验收按 `spec/operations/external-acceptance-rc5.md` 在目标环境执行并记录；信创库（人大金仓 / openGauss）未在真实库烟测（ADR-0087）。
- **默认关闭的新能力**：`features.workflow`、`features.im-channel`、`features.wecom-channel`、`features.knowledge`、`features.org`、`features.eval`、`features.intent`、`features.code-sandbox` 仍默认关闭；背压 `capacity.backpressureEnabled`、安全护栏 `guardrails.enabled` 默认关闭；网关响应缓存仅对携带租户客户端 Key 的非流式确定性纯文本补全生效（TTL 默认 60s，0 关闭）。
- **多实例边界**：`PLUGENTO_CLUSTER_REDIS_URL` 覆盖会话广播、会话锁与定时/后台任务调度命名锁；其余进程内状态（RunEventHub 实时增量、工具确认等待项、渠道澄清待选项、实时限流计数等）仍为单实例语义（ADR-0072）；容量拒绝计数为单实例进程内指标；知识检索缓存 ACL 版本为本地计数器，多实例间一致性受 30s TTL 约束。
- **0.0.1 正式版检查表**：`spec/operations/release-checklist-0.0.1.md` 仍作为后续正式版的历史检查清单保留；本版本按 `0.0.2-rc.N` 候选版发布。
- 详细范围与决策见 [`spec/README.md`](https://github.com/xiaou61/Plugento/blob/master/spec/README.md)、业务手册与 [`spec/adr/`](https://github.com/xiaou61/Plugento/blob/master/spec/adr/README.md)。

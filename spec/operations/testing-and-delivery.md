# 09 · 测试、CI 与交付

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31

## 1. 测试分层

### 1.1 后端单元/契约测试（各模块 `src/test`）

| 模块 | 测试 | 覆盖 |
| --- | --- | --- |
| `plugento-common` | `UtilsTest`（7） | 统一工具类（ADR-0073）：截断/单行化/trimToNull/requireText、CSV 转义与公式注入防护、时间格式化与 ISO/yyyy-MM-dd 边界解析、SHA-256/HMAC 标准向量、JSON/错误/Token 估算 |
| `plugento-kernel` | `ModuleRegistryTest`（4） | 可选模块能力汇总与排序、重复 id/缺失依赖启动失败、空注册表 |
| `plugento-builtin-mcp` | `StdioMcpHostEnvironmentTest`（1） | 插件子进程环境变量白名单：不继承宿主密钥、显式 env 注入 |
| `plugento-web` | `OpenPlatformScopesTest`（4）、`AppPackageSigningServiceTest`（3）、`EmbedOriginPolicyTest`（3）、`EmbedRateLimiterTest`（1） | 开放平台 scope 规范化与路径授权/收窄（admin 不可分配、未知路径拒绝）；应用包规范化 JSON 与 HMAC-SHA256 签名/篡改/未配置校验；嵌入来源白名单规范化与同源判定；嵌入访客固定窗口限流 |
| `plugento-kernel` | `AuditLogRetentionServiceTest`（2） | 审计日志 retention-days 配置、cutoff 计算、默认关闭 |
| `plugento-kernel` | `TraceWorkerReclaimTest`（1）、`TraceWorkerPoisonBatchTest`（1） | TraceWorker 周期 XAUTOCLAIM 接管 pending 并重放写库；毒丸批次达到最大重试次数后 ack 丢弃并继续消费 |
| `plugento-kernel` | `ContextBudgetTest`（3）、`WebhookRateLimiterTest`（2） | 上下文 80% 预算裁剪历史/截断最新消息/TokenEstimates；Webhook 固定窗口限流 |
| `plugento-kernel` | `OutboundUrlGuardTest`（3） | 出站 Webhook SSRF 校验：默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA、仅 http(s) 与禁止内嵌用户信息/超长、allowPrivate 放行 |
| `plugento-builtin-harness` | `AcpHarnessEngineTest`、`DefaultHarnessEngineTrimTest`（2） | ACP 外部 Harness 适配；每步模型调用前消息裁剪与工具调用对保留 |
| `plugento-builtin-llm` | `OpenAiCompatibleModelProviderTest` | OpenAI 兼容流式与 tool_calls 归一化 |
| `plugento-builtin-mcp` | `McpToolProviderTest` | MCP 工具发现、调用、错误处理 |
| `plugento-extension-sdk-java` | `ExtensionManifestBuilderTest` | Java 扩展 SDK manifest 构建与校验 |
| `plugento-external-agent` | `SandboxLauncherTest`（5） | 沙箱后端分发与扩展点、LOCAL/DOCKER 参数隔离、会话目录写入与清理 |
| `plugento-code-sandbox` | `CodeSandboxToolProviderTest`（4）、`DockerCodeSandboxRuntimeTest`（2） | `python_run` 描述/开关/参数校验/超时截断/错误映射；Docker 运行参数隔离与配置默认值 |

### 1.2 后端应用集成测试（`plugento-app`，已落地 50 个，真实 MySQL + 真实插件进程；PostgreSQL 方言由 CI `backend-postgres` job 定向运行）

| 测试类 | 用例数 | 覆盖 |
| --- | --- | --- |
| `AdminApiIntegrationTest` | 1 | 管理端全链路：登录、扩展/配置/槽位/模型/Agent/技能/成员/用量/审计分页、权限校验 |
| `AgentTokenQuotaIntegrationTest` | 3 | 多窗口配额（M）：共享月额度衰减/旧月份不计入/调整清除、共享 5 小时窗口、每用户周额度与单用户覆盖提额/清除后回退默认 |
| `ChatFlowIntegrationTest` | 2 | Cookie 会话登录 → 会话 → Run → 工具确认 → SSE/完成 → 消息与步骤（含 Trace 异步落库等待）、退出吊销与跨站 CSRF 拒绝；失败运行保留已流出的部分回答 |
| `RegenerateAndFeedbackIntegrationTest` | 2 | 重新生成：清理上一轮助手输出并复用最后一条用户提问重跑、无提问记录返回 400；反馈可点赞/点踩/取消并随会话回显 |
| `AgentPluginScopeIntegrationTest` | 2 | Agent 级插件工具范围：`pluginKeys` 过滤模型可见工具，越权调用被拒绝 |
| `CommunityPluginTrustTest` | 1 | `community` 插件所有工具强制确认 |
| `ExcelReconcilePocTest` | 2 | Excel 对账 POC（读表、按主键比对、生成差异表 Artifact） |
| `MigrationVersionFormatTest` | 3 | Flyway 迁移按方言目录扫描、文件名 14 位时间戳格式、跨方言活跃版本集合一致（含 `db/migration/postgres/`）与归档目录命名 |
| `PostgresMigrationDialectTest` | 4 | PostgreSQL 迁移守卫（纯文件，不连库，ADR-0087）：PG 迁移无 MySQL 专有语法、PG/MySQL 活跃迁移建表与列集合一致（83 表）、PG 索引/约束名唯一且 ≤63 字符、devdata 按方言分目录 |
| `PostgresSmokeIntegrationTest`（仅 `PLUGENTO_TEST_DIALECT=postgres` 时运行；MySQL job 跳过） | 5 | PostgreSQL 方言冒烟（ADR-0087）：数据库产品名/MyBatis `databaseId=postgres`/`information_schema` 表数与 Flyway 无失败；管理员登录、Agent/会话、Run（SSE 流式完成）、Run 反馈 upsert、平台设置 JSON 列 upsert 与重置、异步 Trace 落库（`TraceStoreWriter` PG 分支）；知识库创建/中文文档上传分块/关键词检索（子串降级）/缺口 `@>` 查询；定时任务 CRUD；全部方言分叉 Mapper 直接回归（ACL、配额、扩展配置/全局配置、运行时隔离、外部会话、IM/企微/组织成员去重、`claimRun` 空值与时间戳匹配、会话纪要 upsert、知识检索日志 `listGaps`、`MessageMapper.insertBatch` 主键回填） |
| `ModularityTest` | 2 | 模块依赖规则、无环、跨模块仅 api 包 |
| `TraceIntegrationTest` | 4 | OTLP JSON、OTLP Protobuf、采样（保留/丢弃）、retention 清理 |
| `TraceGrpcIntegrationTest` | 1 | gRPC OTLP 鉴权与入库 |
| `ScheduledTaskIntegrationTest` | 1 | 定时触发器 CRUD、cron 校验、nextRunAt、审计；`ScheduledTaskSchedulerTest` 覆盖到期触发 |
| `WebhookTriggerIntegrationTest` | 2 | Webhook 触发器 CRUD、token 一次性返回、公开入口、停用 404、审计；会话删除后 404 与审计真实状态码/lastError；`WebhookRateLimiterTest` 覆盖按触发器限流与关闭 |
| `OutboundWebhookIntegrationTest` | 1 | 出站 Webhook（ADR-0070）：事件白名单/URL 校验 400；创建只回显一次 `whsec_` 密钥且库内存 SecretBox 密文；run.completed 经 EventBus 入队并签名投递（HMAC-SHA256 校验、事件头/投递 id/负载字段）；run.failed 携带 errorCode；测试事件 `ping` 首次 500 进入 PENDING 重试后成功、连续 5 次失败置 FAILED；停用后测试 400 且不再入队；删除清理投递记录；审计动作齐全且无密钥明文 |
| `AuditExportIntegrationTest` | 1 | 审计导出（ADR-0071）：默认 XLSX（POI 解析校验 18 列表头、筛选行数、`=1+1` 为字符串单元格）、CSV（UTF-8 BOM、Content-Disposition、时间/操作者/资源/成功/关键字筛选、逗号与引号转义、公式注入前置单引号、id 倒序、工作区隔离）、JSON + limit、非法参数 400（format/时间/区间/limit）、导出已脱敏 `member.create` 无口令明文、非 ADMIN 403、导出留痕 `audit.export` |
| `WorkflowApprovalIntegrationTest` | 1 | HITL 审批节点增强（ADR-0074）：审批模式/超时/审批人存在性校验 400；或签指定审批人（非审批人/非列表 ADMIN 403、成员待审批列表、审批意见入 records）；会签逐人累计（重复审批 400、部分通过保持 WAITING_APPROVAL、任一人拒绝即 FAILED 并带意见、全部通过 COMPLETED）；转交（pending 替换为目标、原审批人 403、目标审批通过、非法目标/转给自己 400）；超时自动拒绝（回拨 startedAt 调 `expireOverdueApprovals`，运行 FAILED/步骤 REJECTED/TIMEOUT_REJECT，未配置超时不受影响）；未指定审批人仅 ADMIN 可审批（旧行为兼容）；`audit_logs` 留痕 `workflow.run.decide/transfer` |
| `WorkflowStepRetryIntegrationTest` | 1 | 工作流 2.0 步骤级超时与重试（ADR-0075）：`timeoutSeconds` 1~7200 / `maxRetries` 0~5 校验 400 与视图回显；失败一次后重试成功（两次子会话 1 FAILED + 1 COMPLETED、输出取成功结果、模型调用 2 次）；重试耗尽以 `重试 1 次后仍失败：` 开头；默认不重试不带重试前缀；`timeoutSeconds=1` 慢模型触发子运行超时取消（子运行 CANCELLED、步骤/运行 FAILED） |
| `AppPackageIntegrationTest` | 1 | 应用包导出/导入（ADR-0082）：导出格式/版本/模板生效内容/工作流（Agent 步骤去 ID、审批人去审批人列表）；同工作区导入复用已有模板并新建 Agent 与工作流（Agent 步骤重映射、超时/重试/审批模式保留、审批人清空、modelProfileId=null）；新模板 key 导入创建模板并发布绑定；format/version/缺 agent 校验 400；工作流模块关闭时导入含工作流包 400 |
| `OpenPlatformIntegrationTest` | 4 | 开放平台剩余项（ADR-0085）：OAuth2 应用创建只回显一次 clientSecret、JSON/表单/Basic 换 token、scope 收窄与越权 403（admin/未映射路径/越界 scope 400）、停用/过期/删除 401、审计无明文 secret；应用级 API Key 创建只回显一次、X-API-Key/Bearer 鉴权、绑定 Agent 创建会话/Run 限制与越权 403、启停/清除绑定/过期/删除、审计无明文；网页嵌入管理/公开 config/widget.js/page/messages（mock 模型同步回复）、Origin 白名单与同源、访客会话复用与隔离、空/超长/非法 visitorId 400、不存在/停用 404、审计；应用包导出带自定义技能定义与知识库绑定并签名、导入复用、篡改内容/签名 400、旧包兼容与审计；`AppPackageSigningUnconfiguredIntegrationTest` 覆盖未配置签名密钥导出不签名与带签名包 400 |
| `A2aIntegrationTest` | 4 | A2A v1.0 双向互操作（ADR-0099）：模块关闭 404、Agent Card（接口/tenant/鉴权 scheme/技能/默认 Agent 切换）/公开卡片/JWKS 与 404 A2A 错误；OAuth2 `a2a` scope 与 chat scope 403、`A2A-Version` 缺失/0.3 400 `VERSION_NOT_SUPPORTED`、`CONTENT_TYPE_NOT_SUPPORTED`；SendMessage 阻塞完成与 Artifact/metadata、messageId 幂等、多轮延续、GetTask/ListTasks（分页/上下文/includeArtifacts/history）、CancelTask 与 `TASK_NOT_CANCELABLE`、ACL DENY 403、审计；SendStreamingMessage/SubscribeToTask SSE 事件序列；本地 mock A2A 对端登记（Agent Card 解析、凭据加密不回显、刷新/删除/审计脱敏）与工作流 `a2a` 步骤端到端（轮询至 COMPLETED、输出传递、停用校验）；`plugento-a2a` 离线单测覆盖 JCS 规范化、RS256 签名/JWKS/验签、ES256 验签、Agent Card 解析与状态映射 |
| `WorkflowVersionDryRunIntegrationTest` | 1 | 工作流 2.0 版本与试运行（ADR-0077）：创建即版本 1、更新追加版本 2、版本历史倒序分页；回滚到 v1 恢复旧名称/提示词/审批模式并追加版本 3、不存在版本 404；dry-run 渲染 Agent 提示词（含 input 与 agent_name）与审批说明、不创建会话/workflow_runs、空/超长输入 400、未知工作流 404；`audit_logs` 留痕 `workflow.rollback`/`workflow.dry-run` |
| `WorkflowV2IntegrationTest` | 4 | 工作流 2.0 并行/子流程/模板（ADR-0084）：并行步骤并发子步骤并聚合 `[子步骤名] 输出` 供后续 `{{previous}}` 使用、视图暴露子步骤状态/输出/子会话/子运行号、dry-run 渲染子步骤提示词；并行 fail 策略步骤/运行 FAILED、continue 策略标注失败项且步骤 COMPLETED；子流程以触发者创建子运行（`parentRunId`/`parent_run_id`）并取子运行最终输出、自引用/成环/不存在目标 400、子步骤数量/失败策略校验 400；`GET /api/v1/workflow-templates` 返回 3 个内置模板（并行调研/审批后发布/子流程示例），版本列表与 dry-run 接口可用；`plugento-workflow` 单测补充并行/子流程步骤解析与聚合输出 |
| `ScheduledTaskPushIntegrationTest` | 1 | 主动推送（ADR-0081）：定时任务配置飞书推送（部分字段/非法类型 400）；到期触发 Run 完成后向飞书 mock 发送「【定时任务】+ 任务名 + COMPLETED + 最终助手回复」并落 `push_deliveries` SUCCESS；`/api/v1/admin/push-deliveries` 状态过滤分页（非法状态 400）；投递首次失败重试成功（attempts=2）；不存在渠道重试耗尽 FAILED（attempts=3 保留错误）；非法渠道类型 400；PATCH 空串清空推送配置；手动重投接口成功新建 SUCCESS 投递与不存在记录 404 |
| `KnowledgeIntegrationTest` | 1 | 知识库与记忆：创建、上传 md 解析分块、关键词检索、Run 注入与引用、Embedding 配置/测试连接/向量重建/分块预览/批量重建、`knowledge_search`/`memory_save` 工具、长期记忆与会话纪要注入/查看/手动刷新/删除、Agent 知识库绑定过滤、删除文档后不再命中 |
| `KnowledgeV2IntegrationTest` | 1 | 知识库 v2（ADR-0061）：上传去重、检索调试与证据判断/多跳检索、快速评测集与知识缺口、引用过期标记、Embedding Profile 绑定、KB 级 ACL、访问令牌只存哈希与无状态 MCP 端点（`knowledge_search`/`knowledge_fetch`） |
| `KnowledgeOrgP0IntegrationTest` | 1 | 知识组织层 P0（ADR-0064）：上下文索引文本按标题召回、文档标签过滤（search/debug/MCP）、摘要与章节目录、分块编辑/修订列表/回滚与索引同步、访问令牌工具范围与每分钟限流（429）、MCP `list_knowledge_bases`/`read_document`（含 section 过滤） |
| `KnowledgeWikiAclIntegrationTest` | 1 | 知识库 Wiki 与文档级 ACL（ADR-0065）：Wiki 编译（索引页 + 文档页、来源锚点与互链）、编辑/修订列表/回滚、重复编译跳过、`knowledge_document` ACL 过滤工具检索（未授权文档不进入结果、ADMIN 与其他文档不受影响、撤销后恢复） |
| `ToolGatewayImplTest` / `ToolDiscoveryToolProviderTest` | 8 | 工具治理补齐（ADR-0090）：未知工具提示（渐进披露提示 tool_search / 关闭时附已授权相近工具）、未授权不泄露工具名、非法 JSON/非对象/缺顶层必填参数直接返回可修正错误、兜底异常附 inputSchema 提示；tool_search 拆词与下划线归一化、别名检索、tool_describe 返回 aliases 与未命中 hint；`ExtensionManagerMcpTest` 覆盖 mcp.toolAliases 解析/白名单/上限校验，`GatewayMcpToolProviderTest`/`McpToolProviderTest` 覆盖别名透传，mcp-gateway Go `TestToolCallTimeoutHint` 覆盖超时文案 |
| `EvalV2IntegrationTest` | 1 | 评测中心 2.0（ADR-0095）：LLM_JUDGE 按评分标准 PASS/FAIL、NOT_CONTAINS 匹配、非法 matchMode 400；评测运行返回 p95LatencyMs/avgTtftMs/totalCost 性能基准；评测集导出与导入（新增 2 条、非法模式整批 400、`eval.dataset.import` 审计）；坏例标注创建/状态 OPEN/标签过滤/认领/解决/非法校验/删除与 `eval.annotation.*` 审计 |
| `EvalV3IntegrationTest` | 1 | 评测中心 3.0（ADR-0106）：轨迹指标（工具选择准确率/步骤/冗余调用/无效工具错误率/首次成功步数、期望工具不匹配用例不通过）；mock 工具与 mock HTTP 响应、脚本化多轮用户；在线抽样（PII 脱敏后裁判、FAIL 进入坏例标注 `ONLINE_SAMPLE`、幂等重扫、非法配置 400）；A/B 实验（提示词覆盖胜率/成本差、临时 Agent 清理）；发布门禁轨迹阈值（达标发布、过高/未配评测集 400、无轨迹指标拒绝）；`eval.online.*`/`eval.experiment.*` 审计；单测 `EvalTrajectoryRulesTest`/`EvalMocksTest`/`ToolMockRegistryTest` |
| `AgentVersioningIntegrationTest` | 1 | Agent 版本化与发布门禁（ADR-0096）：创建即 v1、更新生成 v2、版本列表/详情 404/diff 字段差异；未运行评测与未全部通过的评测集发布 400、全通过评测集发布 v2；灰度非法比例 400、50% 设置与关闭；回滚 v1 恢复配置并生成 v3、审计 `agent.publish/agent.canary.update/agent.rollback`、删除 Agent 清理版本；内核单测 `AgentVersionSnapshotsTest` 覆盖快照序列化/还原/diff |
| `GovernanceCenterIntegrationTest` / `ConfirmationGateTest` | 1 | Agent 治理中心（ADR-0105）：治理档案默认值/更新/校验与 `ownerUserId=0` 清除、6 类检查项（评测开启后 `EVAL_UNBOUND` 消失、清理负责人/记录评审后检查项消除）、列表筛选（风险等级 / 检查项）与摘要、`governance.agent.update/review` 审计、共享治理卡片；自主等级矩阵（READ_ONLY_AUTO/WRITE_CONFIRM/DUAL_CONFIRM 对只读/普通写/destructive/community 的确认与双人确认判定）；高危双人确认端到端（两段 `confirmation.required`、同一管理员重复确认被忽略、非会话成员 ADMIN 作为第二审批人确认后工具执行完成）；变更评审复用工作流审批（未启用工作流/无审批步骤 400、提交→等待审批→未通过拒绝应用→审批通过→显式应用更新治理档案、驳回取消运行且不改档案、三类 `governance.change.*` 审计）；前端 `governance/helpers.test.ts` 覆盖检查项一键跳转路由、查询构造、配额格式化与评审状态推导 |
| `CapacityServiceTest` / `CapacityIntegrationTest`（及 `scripts/loadtest/analyze-capacity.test.mjs`） | 2 | 容量与多实例收口（ADR-0098）：背压关闭零行为、活跃/排队上限 429 拒绝与进程内拒绝计数、未饱和与字符串设置值解析；集成测试开启背压（maxActive=1/maxQueued=1）后阻塞模型验证另一会话新 Run 429、同会话首个入队 QUEUED 第二个 429、`/api/v1/admin/capacity/status` 饱和/拒绝计数与释放后归零；`analyze-capacity.test.mjs` 覆盖 k6 summary 解析、VU 排序、拐点识别、soak 识别、阈值覆盖与 Markdown 渲染 |
| `DefaultHarnessEngineParallelTest` / `ToolGatewayImplTest` / `RetrievalCacheTest` / `PerformanceStatsTest`（及 `gateway/internal/gateway/cache_test.go`） | - | 执行链路加速（ADR-0097）：同轮只读工具并行（两调用同时在途、结果按原顺序回填）、写操作与需确认/COMMUNITY 工具保持串行（最大并发 1、事件交替顺序）、并行批次异常传播；检索缓存键规范化/租户隔离/TTL/LRU/按工作区失效、缓存命中率计算；网关响应缓存键资格（stream/tools/n/non-zero temperature 不缓存）、租户隔离（不同 API Key 不共享）、精确 vs 规范化模式、管理概览 `responseCache` 统计 |
| `PerformanceObservabilityIntegrationTest` / `PerformanceStatsTest` | 4 | 性能可观测与 SLO（ADR-0094）：fake provider 延迟 30ms 后返回带 cached 的 chunk → usage 记录 `ttftMs ≥ 20` 与 cached=200；`/api/v1/admin/observability/performance?window=60` 返回 Run/模型/Agent 分位数、耗时分解与 4 项 SLO 判定；`features.observability=false` 时 404；`PerformanceStatsTest` 覆盖空样本/null/nearest-rank 分位数/舍入/乱序 |
| `CostGovernanceIntegrationTest` | 1 | 成本与配额治理（ADR-0093）：通配符模型单价（输入 10/输出 20/缓存 1 每百万）与 cached token=200 精确计价 0.0182 落库、用量接口字段与汇总、成本报表 byModel/byAgent/byUser、工作区日预算 0.01 超限 429、放宽预算后恢复、删除预算与 `cost-budget.create` 审计、单价更新/删除 |
| `GuardrailIntegrationTest` | 2 | 安全护栏与 DLP（ADR-0092）：策略 CRUD 校验（非法正则/类型/动作 400）与 `guardrail.policy.*` 审计；输入 BLOCK 返回 400 + `guardrail.hit` 审计；输入 REDACT + PII 落库/模型上下文脱敏；工具输出 REDACT + 不可信边界包裹；模型输出 REDACT；模型输出 BLOCK → Run FAILED 且 errorMessage 含策略名 |
| `AgenticSecurityIntegrationTest` | 6 | Agentic 安全 2.0（ADR-0103）：默认关闭设置项与 ASI 概览；工具指纹 rug-pull（首次登记放行 → 描述变更冻结调用并写 ASI04 事件 → 管理员复核通过恢复 → Schema 变更拒绝仍冻结）；污点与指令层级（工具输出 `<untrusted-content>` 包裹、确定性注入检测事件、污点 Run 写操作在宽松策略下仍强制确认停在 WAITING_CONFIRMATION）；记忆投毒防护（注入内容 400 拒绝 + MEMORY_BLOCKED 事件、来源标记/个人更新、共享记忆新增 PENDING 与更新复核通过/拒绝）；可选 LLM 分类器（UNSAFE 拒绝、模型故障降级确定性规则放行）；内置红队评测集幂等导入 7 条用例并在评测中心回归全部通过；`ToolGatewayImplTest` 新增指纹冻结/污点强制确认/指令层级包裹 3 项 |
| `BackgroundJobCenterIntegrationTest` | 1 | 统一后台任务中心（ADR-0091）：`TEST_JOB` 处理器幂等入队（相同 idempotencyKey 返回同一任务）、失败退避（attempts 1 保持 PENDING 并设置 nextRetryAt）、耗尽进死信（DEAD）、手动重试重置并执行成功、`job.retry` 审计、推送投递聚合与重投、scheduled/eval/workflow 来源聚合与非法 source 400 |
| `RunAnomalyIntegrationTest` | 1 | 运行异常巡检（ADR-0089）：失败工具 + 成功话术 → 手动扫描命中、`runIds` 查询、重扫幂等保留 `detected_at`、trace 视图带 `anomalies`、overview 含 `byAgent`、`features.observability=false` 时接口 404；模块单测 `RunAnomalyRulesTest`（7 项） |
| `OpsReadinessIntegrationTest` | 1 | 运维就绪探针（ADR-0066）：`/actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness` 免登录返回 UP；`StartupConfigValidatorTest` 覆盖缺失 `PLUGENTO_SECRET_KEY` 启动失败与 dev 放行 |
| `AclGovernanceIntegrationTest` | 1 | 通用 ACL 组织单元主体与统一查询（ADR-0069）：ORG 父单元 ALLOW 对子单元成员生效、非组织成员不可见且建会话 403；ROLE 与 ORG 并存时 DENY 优先；统一判定 `/check`（含 ADMIN 恒放行）；成员移出/加入组织单元即时生效；`/entries` 条件过滤与分页（非 ADMIN 403）；非法/不存在组织单元 400；跨工作区条目隔离；删除组织单元清理 ORG 条目；`acl.grant`/`acl.revoke` 审计 |
| `PersonalAccessTokenIntegrationTest` | 1 | 个人访问令牌（ADR-0068）：创建只回显一次与列表仅前缀、PAT Bearer 鉴权、只读/写入 scope 校验（403）、PAT 不能管理令牌、成员隔离与角色继承、吊销 401、过期 401、审计无明文 |
| `PromptTemplateIntegrationTest` | 1 | 提示词模板库（ADR-0060）：变量渲染、片段引用 <code v-pre>{{> key}}</code>、草稿/线上版本发布与恢复、Agent/定时任务/Webhook 绑定校验与运行时渲染、引用中删除保护 |
| `SettingsIntegrationTest` | 1 | 平台运行设置白名单/范围/交叉校验、运行时开关联动能力清单/接口 404/模块工具显隐（含 `features.code-sandbox` 与 `python_run`）、审计与恢复默认 |
| `WeComChannelIntegrationTest` | 1 | 企业微信双向渠道：回调验签解密、MsgId 去重、消息触发 Run、互动卡片按钮确认、越权拒绝、文本确认、超时自动拒绝、停用 404 与审计 |
| `SsoIntegrationTest` | 1 | 企业身份联合：OIDC 与企业微信登录跳转、state/PKCE、回调签发会话、自动开通 MEMBER、二次登录复用、停用拒绝与审计 |
| `ExternalAgentIntegrationTest` | 3 | 外部运行底座：模块能力清单、内置底座补齐、底座 CRUD/密钥不回显、创建 Agent 选择 `runtimeKind`、`/agents` 目录、会话绑定 AgentProfile、ACP 运行（文本/思考/计划/工具与输出/权限请求）、SSE 与 `session_events` 持久化、多轮 `session/load` 恢复与回放忽略、恢复被拒时回退历史 prompt、审计、底座停用后创建会话 400 与清理；rc.3 Phase C 回归：外部底座（ACP）会话共享给 Participant 成员后，成员可查看会话、发起 Run（`initiator_user_id`=成员）、订阅 Run SSE 与会话 SSE 回放 |
| `SessionJournalIntegrationTest` | 3 | 会话事件流与生命周期：同会话串行排队（`QUEUED` → 自动执行 → 取消排队消息）、上下文清空/压缩（摘要与新历史边界）、分叉/回退、会话历史搜索、后端启动恢复遗留 `RUNNING` 为 `INTERRUPTED` |
| `GatewayAdminProxyIntegrationTest` | 1 | 网关管理无感代理：`model-gateway` 能力清单、匿名 401、Cookie 会话转发、后端注入内部 Token、写请求透传、SSE 透传、未知路径 404 |
| `McpGatewayAdminProxyIntegrationTest` | 1 | MCP 网关管理代理与插件从网关接入（能力清单、工具列表、安装/校验/卸载） |
| `SessionAuthIntegrationTest` | 1 | 服务端会话：HttpOnly/SameSite Cookie、库内只存哈希、空闲超时后 401 并吊销会话 |
| `ArchitectureGuardTest` | 4 | 固定架构检查：kernel-api 框架无关、Controller 不直连持久化层、`/api/v1` 写接口必须有 `@AuditAction`（`AuthController` 手动审计白名单）、前端业务应用只通过 `@plugento/ui` 引用组件库 |
| `SessionCollaborationIntegrationTest`（**rc.3 Phase A+B 已落地，rc.4 增加会话分支用例**，6 个用例） | 6 | 会话角色与委托身份：Owner 分享 Viewer/Participant/Editor；非成员访问会话/成员/Run/文件/会话 SSE 一律 404、角色不足 403；成员目录 `/api/v1/member-directory` 仅回 id/displayName；Participant 发 Run 记 `initiator_user_id` 且工具上下文 userId 取发起人、事件带 `senderId/senderName`、只能确认/取消本人 Run；Editor 可确认/取消任意 Run、`regenerate`（新 Run 发起人取原提问发送人）/`fork`（创建分支会话：记录 `parentSessionId/baseEventId/branchStatus`、标题 ` · 分支`、新会话归创建者且不复制成员）；分支隔离（分支内 Run 不改主线事件/消息）；分支成员继承与父会话成员变更传播（父 Owner 自动为分支 EDITOR、加入/移除成员同步到分支）；分支配额 `PATCH /sessions/{id}/branch` 设置后超额分支 Run 429、清空恢复；`merge`（非成员 404、主线或重复采纳 400、分支 Editor+ 且主线 Editor+；产物自动合并与 `RENAME` 同名冲突处理、`cherryPickEventIds` 复制分支用户/助手消息到主线、主线追加 `NOTICE(kind=branch-merged)`、分支 `MERGED`、摘要含分支助手回复、审计 `session.branch.merge`）；Owner 增改成员与移除成员（取消其未终态/排队 Run、写 `NOTICE(member-removed)`、后续 404）；绑定会话文件仅成员可下载、未绑定上传件同工作区可下载；审计 `session.member.add/update/remove`；`CHAT_MESSAGE` 只写事件不建 Run/不写 `messages`（Viewer 403、空/超长/非法提及 400）；未读聊天以 `<chat>` 块拼在本轮提问前（最多 100 条）、进执行后原子推进 `chat_heard_event_id`、下一轮不重复；模型历史 USER 消息带「姓名：」前缀且 `messages` 原文不变；`reset`/`rewind`/`fork` 的水位规则（含副本视为已读不重播）；会话 SSE 回放+实时+`session.event` 帧与 `presence.updated` 在场（连接/断开）、移除成员与删除会话断流；`GET /sessions/{id}` 带 `presence` |
| `ProgressiveDisclosureIntegrationTest`（**rc.3 已落地**，5 个用例） | 5 | 渐进披露（ADR-0035）：`tools.progressive` 默认关闭时全量下发、无发现工具与工具目录、`context.budget` 记 `full`；开启后初始 `HarnessRequest.tools` 仅含常驻模块内置工具（`tool_search`/`tool_describe`）+ 点名技能声明工具，其余已授权工具折叠进系统提示词 `【可用工具目录】`（按 `origin` 命名空间，受 `tools.catalogMaxTokens` 限制，未授权插件不出现）；`tool_search`（关键词/命名空间索引）与 `tool_describe` 结果受 `pluginKeys` 过滤、未授权与不存在统一 `{"error":"工具不存在或未授权"}`、返回的完整 `ToolDescriptor` 在下一步进入 `ModelRequest.tools`（`ToolGateway.disclosedTools`）且 Run 终态清理、命名空间索引不登记；未 describe 直接调用已授权只读工具照常执行、未授权工具仍被 `TOOL_NOT_ALLOWED` 拒绝；`skills.progressive` 开启后未点名绑定技能只注入一行大纲、点名的技能（含 `runs.skill_key`）全文注入，`skill_read` 返回大纲+正文或按 `##` 二级标题读章节（含子节）、不在绑定范围统一 `{"error":"技能不存在或未绑定"}`；`context.budget` 含 `toolsSchemaTokens/toolsTotalAvailable/toolsPinnedCount/toolsDisclosureMode` 且写入 `llmRequestJson.contextBudget`；平台设置 `disclosure` 分组默认值/范围/类型校验与审计 `settings.update`。**未覆盖**：`skills[].tools` 声明的插件技能常驻 pin、超长目录真实截断断言 |
| `Rc2ProtocolIntegrationTest`（**0.0.2-rc.2 协议互操作**，2 个用例） | 2 | MCP Apps 与 AG-UI/A2UI（ADR-0101）：ui:// 资源缓存/管理端审查列表与预览（普通成员 403）、工具调用后生成 `kind=MCP_APP` 产物并带严格 CSP 渲染、`definition` 返回工具结果载荷、UI 发起的工具调用只读直接执行/写操作 `CONFIRMATION_REQUIRED` 后确认执行并写 `mcp-app.tool.call` 审计、`updateModelContext` 落库并在后续 Run 注入系统提示词（不可信标注）、管理端禁用资源后 render/definition/tool-call/context 全部 403、`a2ui_widget` 生成 `kind=A2UI` 产物（render 400、definition 返回 spec）、`POST /api/v1/ag-ui/run` SSE 输出 `RUN_STARTED`/`TEXT_MESSAGE_*`/`RUN_FINISHED` 且线程/文本正确；未登录 401、空/空白消息 400；单元测试覆盖 `AgUiEventMapperTest`、`McpAppServiceTest`、`McpAppContextAugmenterTest`、`A2uiWidgetToolProviderTest`、网关 `TestMcpAppsToolMetaAndResourceRead`、前端 `A2uiRenderer.test.tsx` 与 `mcpAppBridge.test.ts` |
| `Rc3ExtrasIntegrationTest`（**rc.3 扩展项已落地**，6 个用例） | 6 | 原「明确不纳入 rc.3」能力回归：站内通知（会话共享 + `@成员` 提及通知写入/未读数/单条已读/全部已读；@ 非会话成员与不存在用户 id 不产生通知，防通知注入）；聊天消息编辑（仅本人、已撤回不可编辑）与撤回（本人/Editor+、owner 可撤回他人）经会话 SSE 更新；公开分享链接（Owner 创建/列出/撤销、明文 token 只返回一次、免登录只读视图不含 userId/members、无效 token 404）；跨工作区成员协作与 Agent ACL（`acl_entries` DENY 拦截创建会话、`/agents` 目录过滤、跨工作区成员访问会话与下载绑定会话文件放行、跨工作区未绑定文件拒绝）；交互式 HTML 产物（`html_widget` 版本递增、列表/渲染接口、CSP 头含 `sandbox allow-scripts allow-forms` 与 `connect-src 'none'`）；知识库 Phase 3（`evaluate` Top1/Recall/MRR、http-json 文档源登记/同步/删除（重复同步按同名+校验和幂等，同名文档保持 1 份）、Markdown 表格分块保留表头、平台设置 `knowledge.queryRewrite/rerank` 默认值）；集群锁未配置 Redis 时无操作降级不阻塞会话运行 |
| `IntentIntegrationTest`（**rc.4 意图与澄清 v2-A/B/C 已落地**，5 个用例）+ `plugento-intent` 单测（`AskUserQuestionToolProviderTest`/`IntentSignalAugmenterTest`/`IntentSignalPromptTest`/`IntentSignalServiceTest`/`IntentFastPathTest`/`IntentEmbeddingRouteTest`） | 5 | 意图与澄清 v2（ADR-0044）：默认关闭与仅开模块零行为；`intent.clarify` 工具可见可调/指引注入/同 Run 仅一次/免确认/不调影子模型；`intent.shadow` 仅写 Trace（shadow=true）与失败不阻塞；`intent.fastPath` 规则命中追加提示与 Trace `fastPath/fastPathSource/fastPathRules`、明确请求不追加；规则快路/Embedding 原型比对与余弦校验、`AskUserQuestionToolProvider` 参数校验与单 Run 去重 |
| `WorkflowIntegrationTest`（**rc.4 工作流编排已落地**，3 个用例）+ `plugento-workflow` 单测（`WorkflowService` 步骤模板渲染/解析/条件表达式） | 3 | 多 Agent 工作流编排（ADR-0045/0051/0055）：条件分支按上一步输出跳转（成立执行后续步骤并渲染 <code v-pre>{{previous}}</code>，不成立跳结束并标记被跳过步骤 CANCELLED）、非法条件/向后跳转 400；模块关闭接口 404；新建三步骤（agent + approval + agent）工作流；首步以触发者创建子会话并起普通 Run、提示词渲染 <code v-pre>{{input}}</code>，完成后等待审批；通过审批后第二步渲染 <code v-pre>{{previous}}</code> 并完成；拒绝审批置 `FAILED`/`REJECTED`；等待审批时取消置 `CANCELLED`；空步骤 400；`sourceSessionId` 关联主线时 Agent 步骤自动从主线创建分支（`parentSessionId`/`branchStatus=ACTIVE`）并在分支内运行、主线不产生新消息 |
| `ImChannelIntegrationTest`（rc.4，1 用例） | 1 | 钉钉/飞书渠道（ADR-0046）：钉钉签名校验失败 400、合法回调触发 Run 与 msgId 去重、community 工具文本确认「同意」后最终回复发回钉钉会话 Webhook；飞书 challenge/token 校验、消息事件触发 Run 并通过开放平台 API（tenant_token + Bearer）回复；关闭模块 404 |
| `OrgIntegrationTest`（rc.4，1 用例） | 1 | 组织治理（ADR-0047）：SCIM 令牌创建不回显、无令牌 401、SCIM Users 创建/过滤/停用与显示名更新、Groups 映射组织单元与成员替换删除、策略模板应用到工作区设置、关闭模块 404 |
| `EvalIntegrationTest`（rc.4，1 用例） | 1 | Agent 评测中心（ADR-0049）：评测集/用例 CRUD、异步逐用例发起真实 Run、CONTAINS/EXACT/REGEX 混合匹配统计通过率 3/4、平均耗时、临时会话自动清理、关闭模块 404 |
| `PluginDraftIntegrationTest`（rc.4，1 用例） | 1 | 插件草稿生成（ADR-0050）：预览 manifest/server.py、非法 schema/工具名 400、生成安装并出现在扩展列表、重复 id 拒绝、卸载后可再次生成 |
| `OpenSandboxBackendTest`（4 用例）/ `OpenSandboxCodeSandboxRuntimeTest`（5 用例） | 9 | OpenSandbox 可选后端（ADR-0036 A2/B2，mock HTTP/WebSocket 服务）：建箱/复用/续期/删除与 metadata/entrypoint（桥监听 0.0.0.0）/API Key；附件与配置经文件 API 上传到 `/workspace`、配置 mode 600；WebSocket 桥收发 ACP 行与 `\u0001` stderr 帧、握手后立即关闭判定未就绪、destroy 关闭；未配置 URL 不可用；Code Interpreter 按 `(workspace, run)` 复用沙箱（显式传默认入口、不带 sleep）、Jupyter 未就绪时重试创建 `/code/context`、解析 `/code` SSE stdout/result/stderr/error、输出截断、执行超时销毁沙箱、close 清理 |

### 1.3 前端与 SDK 检查

- `cd frontend && pnpm -r build`：`@plugento/core`、`@plugento/ui`、`@plugento/app-kit`、`@plugento/plugin-ui`、`@plugento/gateway-admin`、`apps/web`、`apps/admin`、`apps/gateway` 类型检查与构建（`apps/gateway` 产物输出到 `gateway/internal/web/dist` 并由 Go embed 打包）。
- `cd frontend && pnpm lint`：ESLint flat config（禁止业务/共享包直接依赖 antd 系列、`@plugento/core` 不依赖 React、`react-hooks` 规则）。
- `cd frontend && pnpm test`：Vitest + Testing Library（`@plugento/core` HTTP 客户端、`@plugento/app-kit` Auth/Capabilities Provider、`@plugento/ui` AgentIcon、管理端路由注册表、工作台会话切换/会话纪要/知识引用；jsdom 环境，RTL 每例自动 cleanup）。**rc.3 Phase A+B 已落地**：工作台 `/chat/:sessionId` 深链解析与无权空态、侧栏「共享给我的」分组与角色/所有者角标、角色裁剪（Viewer 隐藏输入区与上下文操作、Participant 隐藏上下文操作且对他人发起的 Run 不显示同意/拒绝）、Owner 分享弹窗（成员搜索/改角色/添加/移除）、Composer 发送目标切换（对成员发送不建 Run、`@Agent` 唤起 Run、按用户×会话记入 localStorage）、`@` 提及面板（成员目录搜索并随 Run 发送 `mentions`）、`CHAT_MESSAGE` 时间线与用户消息发送人标签、会话 SSE 按 id 去重合并与 `presence.updated` 在场展示。
- `cd frontend && pnpm -r typecheck`：各应用/包 TypeScript 类型检查（含 `packages/ui`）；`pnpm format:check` 检查管理端、工作台、`packages/ui`、`app-kit`、`core` 源码与 `scripts/*.mjs`、工具链配置的 Prettier 格式（管理端 `McpGatewayPanel.tsx` 迁移自旧文件暂列 `.prettierignore`）。
- `cd frontend && pnpm bundle:check`：按 `dist/index.html` 的入口脚本与 modulepreload 统计首屏 JS gzip，并校验全部 `.js` 的单 chunk 与合计（含懒加载）体积（管理端：首屏 ≤950 KB、单 chunk ≤540 KB（Vite 8 Rolldown 合并共享 vendor 进入口 chunk，说明见 `scripts/check-bundle-budget.mjs`）、含懒加载合计 ≤1100 KB；工作台：首屏 ≤490 KB、单 chunk ≤490 KB、含懒加载合计 ≤1600 KB（首屏与入口 chunk 490 KB 见 ADR-0059）），CI 在 `pnpm -r build` 后执行。
- 前端架构规范见 [frontend/ux.md](../frontend/ux.md) §3 与 [ADR-0027](../adr/ADR-0027-frontend-modular-architecture.md)：管理端 `/admin/<tab>` 路由、feature 垂直切片、`@plugento/ui` 受控导出与样式分层、`@plugento/app-kit` 公共 Provider、能力清单驱动菜单。
- `cd gateway && go test ./...`：Go 模型路由网关单测/集成测试（`internal/contextinfo` token 估算与上下文分块、`internal/gateway` 假上游回退/流式 usage/Responses/客户端 Key 鉴权/管理员鉴权测试）。
- `node --test scripts/cli/plugento-cli.test.mjs`：开放平台 CLI 自测（#116：PAT Bearer 鉴权、建会话 → 发起 Run → SSE 消费与最终回复、失败退出码、HTTP 错误与 `--help`；本地 mock HTTP）。
- `node --test scripts/loadtest/analyze-capacity.test.mjs`：容量与拐点报告分析自测（ADR-0098：k6 summary 解析、VU 排序与拐点识别、soak 识别、阈值覆盖、Markdown 渲染）。
- `node --test scripts/intent-eval/eval.test.mjs`：意图与澄清离线评测脚本自检（ADR-0044：tool 主路径 / signal 影子信号的指标、参数校验与阈值扫描，不调用模型）；`node scripts/intent-eval/eval.mjs --dry-run` 校验 120 条场景集。
- `node --test docker/agent-runtime/plugento-acp-ws-bridge.test.mjs`：OpenSandbox ACP WebSocket 桥自检（本地起桥 + 假底座，验证 stdout/stderr 帧与文本帧写入 stdin，不依赖 OpenSandbox 服务）。
- `cd mcp-gateway && go test ./...`：Go MCP 网关单测/集成测试（含 rc.3 OpenAPI 源：`TestOpenAPISourceFlow` 登记/刷新/白名单/调用与 `TestOpenAPISSRFBlockedByDefault` 默认拦截回环与私网地址）。
- `cd tools/mock-oidc && go test ./...`：Mock OIDC 身份提供方测试（discovery、authorize + PKCE S256、token 换码、RS256 id_token/JWKS 验签与 userinfo）；联调/演示时可用它代替真实 OIDC IdP，但不替代真实 IdP 兼容性验证。
- `cd sdk/plugin-sdk-ts && node --test test/plugin.test.mjs`：TS 插件 SDK 单测。
- `python -m py_compile sdk/plugin-sdk-python/plugento_sdk.py sdk/channel-sdk/channel_sdk.py plugins/excel/server.py plugins/text-tools/server.py`：Python 插件/SDK 语法检查。
- `cd sdk/plugin-sdk-python && python -m unittest test_plugin_init.py`：插件脚手架生成/校验测试。
- `javac -d <out> sdk/plugin-sdk-java/src/main/java/io/github/xiaou61/plugento/pluginsdk/*.java`：Java 插件 SDK 编译检查。

### 1.4 手工/浏览器自测（部署后）

- 工作台：登录、切换 Agent、新建会话、发送消息、SSE 流式、工具确认卡、产物下载、会话分页。（rc.3）`/chat/:sessionId` 刷新/直达/后退、复制分享链接给第二成员打开、Viewer 只读裁剪、两人同时在线看到在场与聊天消息、`@Agent` 排队带发送人、Agent 回答参考未读聊天摘要、确认卡按发起人/角色判定、移除成员后其页面立即断流且后续请求 404、刷新后水位不重播旧聊天；管理端「系统设置」开启 `tools.progressive`/`skills.progressive` 后以多工具 Agent 验证首轮工具列表收敛、`tool_search`/`tool_describe` 展开并在 Trace `context.budget` 看到 `toolsSchemaTokens` 与 `toolsDisclosureMode`。
- 管理端：9 个页面、分页（10/20/50/跳页）、Agent 模板/图标上传、技能模板、槽位切换（仅多实现槽位可切换，单实现只读）、插件管理页仅展示工具插件卡片 + 上传 zip 安装、配置、日志、版本回滚，运行详情三 Tabs、审计详情与互链。
- 对外 OTLP：`POST /v1/traces`（JSON/Protobuf）正确/错误 key、采样行为；gRPC 4317 端口监听与鉴权（公网可达性取决于防火墙放行）。
- 外部运行底座（模块开启时）：管理端「运行底座」查看/编辑内置底座；「Agent 市场」新建 Agent 选择运行底座（Claude Code / Codex / Pi）；工作台选择该 Agent → 新建会话 → 流式文本与工具卡片；运行记录/审计可见。
- 模型路由网关（嵌入形态）：登录 Plugento 管理端 → 能力清单含 `model-gateway` 时出现「路由网关」菜单（无二次登录/Admin Token 输入）→ 新增 Provider/Key → 新增模型路由 → 签发客户端 Key → 用虚拟 Key 调 8042 `/v1/chat/completions`（流式/非流式）与 `/v1/responses` → 管理端流转图实时动画与最近请求更新、SSE 经后端代理「实时更新」→ 请求日志详情展示路由轨迹与上下文分块；验证 8042 根路径/`/admin/api` 404、`/v1/*` 无 Key 401、错误模型 403/404、失败回退与 Key 冷却。
- 发版前固定 E2E 流程（ADR-0078）：按 `frontend/e2e/README.md` 依次执行 API smoke（含可选 Run 全链路）→ Playwright 管理端登录 → 手工核心链路 → 清理测试数据并记录结果。
- 自测时使用临时测试数据并在必要时清理；不得把真实管理员口令、key 写入仓库或截图文档。

## 2. 本地运行测试

### 2.1 测试数据库约定

- **不使用本机 MySQL 服务**（root 密码未知/不动本机服务）；测试统一使用服务器上的测试实例。
- 连接信息只写在被忽略的 `backend/config/test-db.local.env`（`PLUGENTO_TEST_DB_URL/USER/PASSWORD`）。
- `scripts/test-db.sh` 行为：
  - 测试库地址指向本机（`127.0.0.1`/`localhost`）时，自动派生独占库 `plugento_run_<时间>_<pid>`（`createDatabaseIfNotExist=true`），成功后自动删除；失败或 `--keep` 时保留并提示 `--drop` 命令。
  - 远程测试库不派生独占库（账号通常只授权测试库，库名必须以 `_test` 或 `_e2e` 结尾，否则脚本拒绝运行）；远程库是共享资源，**同一时刻只跑一轮**测试。
  - PostgreSQL 测试库（URL 以 `jdbc:postgresql:` 开头，库名须以 `_test`/`_e2e` 结尾）：不派生独占库、不支持 `--drop`；需同时设置 `PLUGENTO_DB_DIALECT=postgres` 与 `PLUGENTO_TEST_DIALECT=postgres`。
  - 脚本内部会 `cd backend`，请始终从仓库根目录调用。

```bash
# 仓库根目录执行（Git Bash）
./scripts/test-db.sh mvn -B -pl plugento-app -am test

# 仅跑某几个测试（-am 会带上游模块，需关闭“无匹配测试即失败”）
./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=TraceIntegrationTest,TraceGrpcIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false

# 本机库模式下保留本次独占库用于排查；之后手动删除（远程库不适用）
./scripts/test-db.sh --keep mvn -B -pl plugento-app -am test
./scripts/test-db.sh --drop <库名>
```

> 注意：脚本内部会 `cd backend`，在 Git Bash 中请在仓库根用 `./scripts/test-db.sh` 调用，不要依赖调用后的当前目录。

### 2.2 常用命令

```bash
# 前端构建
cd frontend && pnpm install --frozen-lockfile && pnpm -r build

# TS 插件 SDK 测试
cd sdk/plugin-sdk-ts && node --test test/plugin.test.mjs

# Go 模型路由网关测试 / 交叉编译
cd gateway && go test ./... && GOOS=linux GOARCH=amd64 go build -trimpath -ldflags "-s -w" -o dist/plugento-gateway-linux-amd64 ./cmd/plugento-gateway

# 后端打包（产出 backend/plugento-app/target/plugento-app-<version>.jar）
cd backend && mvn -B -DskipTests package
```

- 测试 profile：`src/test/resources/application-test.yml` 使用 `PLUGENTO_TEST_DB_*`，`plugento.db.dialect` 默认 `${PLUGENTO_DB_DIALECT:mysql}`；Flyway 加载 `db/migration/<dialect>` + `db/devdata/<dialect>`（`V20261231000000__seed_dev.sql`；MySQL 与 PostgreSQL 各一份），Trace 使用内存队列、采样率 1.0、gRPC 关闭（由专门测试启动/覆盖）。
- PostgreSQL 本地验证（需本机/容器有 PostgreSQL 16；Git Bash 示例，占位值勿提交）：
  ```bash
  export PLUGENTO_DB_DIALECT=postgres PLUGENTO_TEST_DIALECT=postgres
  export PLUGENTO_TEST_DB_URL='jdbc:postgresql://127.0.0.1:5432/plugento_test?stringtype=unspecified&options=-c%20TimeZone%3DUTC'
  export PLUGENTO_TEST_DB_USER=<pg-user> PLUGENTO_TEST_DB_PASSWORD=<pg-password>
  ./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest='Postgres*IntegrationTest,MigrationVersionFormatTest,PostgresMigrationDialectTest' -Dsurefire.failIfNoSpecifiedTests=false
  ```
  无 Docker/PostgreSQL 的开发机无法本地执行 PG 冒烟，以 CI `backend-postgres` job 结果为准。
- 测试依赖：Python 3.12 + `openpyxl==3.1.5`（Excel 插件）。

## 3. CI（GitHub Actions）

工作流 `.github/workflows/ci.yml`，触发：push 到 `master`、任意 PR；权限 `contents: read`。

| Job | 环境 | 步骤 |
| --- | --- | --- |
| `backend`（Backend tests） | ubuntu-latest，MySQL 8.0 service，Temurin Java 25，Python 3.12 | checkout → 安装 `openpyxl==3.1.5` → `bash scripts/test-db.sh mvn -B -pl plugento-app -am test`（全量；`PostgresSmokeIntegrationTest` 因未设 `PLUGENTO_TEST_DIALECT` 自动跳过）→ `javac` 编译 Java 插件 SDK |
| `backend-postgres`（Backend tests (PostgreSQL)） | ubuntu-latest，PostgreSQL 16 service（`POSTGRES_DB=plugento_test`，一次性容器凭据 `postgres/postgres`），Temurin Java 25 | 环境变量 `PLUGENTO_TEST_DB_URL=jdbc:postgresql://127.0.0.1:5432/plugento_test?stringtype=unspecified&options=-c%20TimeZone%3DUTC`、`PLUGENTO_DB_DIALECT=postgres`、`PLUGENTO_TEST_DIALECT=postgres`；checkout → `bash scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=Postgres*IntegrationTest,MigrationVersionFormatTest,PostgresMigrationDialectTest -Dsurefire.failIfNoSpecifiedTests=false` |
| `gateway`（Model routing gateway (Go)） | ubuntu-latest，Go 1.26（`go-version-file: gateway/go.mod`） | checkout → `cd gateway && go test ./...` |
| `mcp-gateway`（MCP gateway (Go)） | ubuntu-latest，Redis 7 service，Go 1.26（`go-version-file: mcp-gateway/go.mod`） | checkout → `cd mcp-gateway && go test ./...`（`MCP_GATEWAY_TEST_REDIS_URL` 指向 service） |
| `docs`（Docs sites build） | ubuntu-latest，pnpm 12，Node 24 | checkout → `cd docs && pnpm install --frozen-lockfile && pnpm build`（官网落地页 + 技术架构站 + 业务手册站） |
| `frontend`（Frontend and SDK checks） | ubuntu-latest，pnpm 12，Node 24，Python 3.12 | checkout → `pnpm install --frozen-lockfile` → `pnpm lint` → `pnpm format:check` → `pnpm test` → `pnpm -r typecheck` → `pnpm -r build` → `pnpm bundle:check` → `node --test test/plugin.test.mjs` → Python SDK 语法检查与脚手架单测 |

- CI 中 MySQL 的 `root/root` 仅为一次性容器凭据；测试 profile 中的 auth/secret key 为测试专用假值。
- 合并前必须六个 job 全绿（backend / backend-postgres / gateway / mcp-gateway / docs / frontend）；历史 JWT 问题见 [ADR-0007](../adr/ADR-0007-jwt-jti.md)（已由 [ADR-0017](../adr/ADR-0017-opaque-session-cookie-auth.md) 取代）。
- 官网与文档站（[ADR-0076](../adr/ADR-0076-official-site-and-seo-geo.md)、[ADR-0079](../adr/ADR-0079-official-site-custom-vite-three.md)、[ADR-0080](../adr/ADR-0080-official-site-white-blue-redesign.md)、[ADR-0083](../adr/ADR-0083-official-site-interactive-upgrade.md)、[ADR-0088](../adr/ADR-0088-official-site-cinema-scroll.md)）：`.github/workflows/docs.yml` 在 `master` 推送 `docs/**`、`spec/**`、`demo/rc1-walkthrough/**` 时构建三个站点并合并发布到 GitHub Pages——`/Plugento/` 官网单页站（`docs/landing`，Vite + 原生 HTML/CSS/TS，白蓝风磁吸微内核 + 钉住视口的 3D 滚动界面剧场（四套剧本）+ 插槽实验台与 14 槽位横向走廊 + 能玩的 Bento，产物 `dist/`）、`/Plugento/docs/` 技术架构站（直出 `spec/`）、`/Plugento/manual/` 业务使用手册、`/Plugento/demo/` 演示副本；官网在 `index.html` 静态内置 description / canonical / OG / JSON-LD，`public/` 提供 `sitemap.xml`、`robots.txt`、`llms.txt`；两个 VitePress 文档站共用 `docs/seo.mts`（每页 description / canonical / OG / JSON-LD / sitemap）。`ci.yml` 的 `docs` job 只验证三站可构建。

## 4. 交付流程（Runbook）

> 地址、端口、账号、口令、服务器路径等只存在运维本机/服务器，不写入本仓库。

1. **变更前**：在 `spec/` 中更新/新增规格与 ADR（如涉及决策），必要时在 `.agent/` 记录调研过程。
2. **本地验证**：后端测试（`scripts/test-db.sh`）、前端构建、SDK 检查；涉及界面时本地或预发自测。
3. **打包**：`mvn -B -DskipTests package` 确认成功且 jar 大小合理（避免锁文件/半成品包）；前端 `pnpm -r build` 产出 `apps/web/dist`、`apps/admin/dist` 与内嵌到 Go 的 `gateway/internal/web/dist`；如部署网关，再交叉编译 Linux `plugento-gateway` 二进制。
4. **部署**：仅部署到运维指定的当前服务器（quick-server；旧服务器已停用不再同步）。上传 jar 与前端 dist → 替换产物 → 重启 `plugento.service` → 查看服务状态与健康检查；网关为可选服务（独立 systemd unit + 数据目录 + 600 权限 `EnvironmentFile`），重启/升级时替换二进制并检查 `/healthz`。
5. **生产配置**：服务器 `EnvironmentFile`（600）配置业务库、`PLUGENTO_SECRET_KEY`、`PLUGENTO_AUTH_COOKIE_SECURE`/会话 TTL（HTTPS 后设 `cookie-secure=true`）、模型 Key、Trace 相关变量；网关注入 `PLUGENTO_GATEWAY_SECRET_KEY`、`PLUGENTO_GATEWAY_ADMIN_TOKEN`、`PLUGENTO_GATEWAY_REQUIRE_CLIENT_KEY=true`；Plugento 后端注入 `PLUGENTO_GATEWAY_ENABLED=true`、`PLUGENTO_GATEWAY_URL=http://127.0.0.1:9000` 与相同值的 `PLUGENTO_GATEWAY_ADMIN_TOKEN`；Redis 使用独立 DB 编号避免与同机其他业务冲突；OTLP API Key 单独文件保管。
6. **反向代理**：nginx 同源提供 `/`（web，rc.3 起需把 `/chat/*` 回退到 `apps/web/index.html`，如 `location / { try_files $uri $uri/ /index.html; }` 或单独 `location /chat/ { try_files $uri /index.html; }`）、`/admin/`（admin，`/admin/*` 回退 `admin/index.html`）、`/api/`（SSE 需关闭 `proxy_buffering`、延长 `proxy_read_timeout` 以支持 Run SSE 与会话级 SSE）、`/v1/traces`、`/actuator/health`；`/v1/traces` 需单独 location 反代到后端；生产启用 HTTPS 监听并设置 `PLUGENTO_AUTH_COOKIE_SECURE=true`（HTTP 端口 308 跳转 HTTPS，`/api/` 传 `Host`、`X-Forwarded-Proto`、`X-Forwarded-Host`，后端配置 `server.forward-headers-strategy=framework`）；证书可用 `acme.sh` 通过 DNS-01 向 Let's Encrypt 签发（免费动态域名即可，域名/Token/证书仅存服务器不入库），`--install-cert` 带 nginx reload 并配置定时 `--cron` 续期；网关单独一个 nginx 端口只反代 `/v1/` 与 `/healthz` 到网关回环地址（其余路径 404；关闭 `proxy_buffering`、`proxy_read_timeout` ≥ 600s 以支持 SSE/长流），管理页经 Plugento 管理端 `/api/` 代理访问。
7. **部署后验证**：健康检查、工作台/管理端冒烟、关键 API、OTLP smoke（正确/错误 key、采样）、日志无异常；gRPC 端口需云安全组/防火墙放行才可从公网直连。
8. **提交与推送**：大功能 / 大重构走 Issue → 分支 → PR；小 bug 与文案/样式小修可直接从最新 `master` 切分支提 PR（不强制一 bug 一 Issue，有 Issue 时 PR 正文写 `Closes #N`，见仓库根 `CONTRIBUTING.md`）；代码 + `spec/` 更新 + `.agent/` 必要记录一起提交，提交信息说明变更；推送分支并创建 PR，CI 六个 job 全绿后由维护者审阅合并，不直接推送 `master`。
9. **回滚**：保留上一版 jar 与前端产物；数据库迁移只增不回滚，回滚应用前确认旧版本兼容新表结构。

### 4.1 升级 / 备份 / 恢复 / 回滚 Runbook（ADR-0066）

> 以下命令中的连接参数、路径与凭据只来自服务器本机 `EnvironmentFile`（600）或运维本机环境，不写入仓库。详细步骤、命令模板与演练记录模板见 [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md)。

- **升级前备份（业务库 + Trace 库）**：使用 `mysqldump --single-transaction --routines --triggers` 分别导出业务库与 Trace 库到服务器备份目录，记录文件大小与校验和；备份文件保留时间按合规要求执行。应用产物（当前 jar、前端 dist、插件与 `data/` 目录）一并打包含时间戳的归档。
- **恢复演练**：在独立测试库（库名以 `_test` 结尾）导入最近一次备份，启动同版本应用做健康检查与核心页面冒烟，记录恢复耗时与结果；不要在业务库上做恢复演练。
- **逐 RC 升级**：遵循 ADR-0063 逐 RC 升级（不跨 RC 跳级）：停止服务 → 备份 → 替换 jar 与前端产物 → 启动（Flyway 自动执行活跃增量；老库把基线/归档判为 ignored/missing 跳过）→ 检查 `/actuator/health/readiness` 与日志无异常 → 核心流程冒烟（登录、会话、知识库、工作流等）。
- **启动失败排查**：先看日志中的启动校验错误（如未配置 `PLUGENTO_SECRET_KEY`、数据库不可达、迁移校验失败），修正服务器本机环境后重启；不要绕过校验把 `PLUGENTO_ALLOW_EMPTY_SECRET_KEY` 设到生产。
- **应用回滚**：停止服务 → 恢复上一版 jar 与前端 dist → 启动 → 健康检查与冒烟。回滚前确认上一版代码兼容当前表结构（迁移只增不回滚：新增列/表允许旧代码忽略，破坏性变更必须先提供兼容窗口或备份回退方案）。
- **优雅停机**：`systemctl stop` 发送 SIGTERM 后最多等待 `PLUGENTO_SHUTDOWN_TIMEOUT`（默认 30s）排空在途 HTTP/SSE；SSE 超时会被断开，客户端重连/回放即可；Run、文档、同步状态持久化在数据库。
- **健康探针**：`/actuator/health`（聚合）、`/actuator/health/liveness`（进程存活）、`/actuator/health/readiness`（就绪）；`show-details=never` 不暴露依赖细节。审计日志保留默认 `0`（不清理），生产按合规要求设置 `PLUGENTO_AUDIT_LOG_RETENTION_DAYS`（如 180/365）与清理间隔。

### 4.2 依赖与供应链扫描

- `.github/dependabot.yml`：每周检查 `backend`（Maven）、`frontend` / `docs`（npm/pnpm）、`gateway` / `mcp-gateway`（Go modules）与 GitHub Actions 依赖更新；每个生态的 minor/patch 更新通过 `groups` 合并为一个 PR，major 升级仍单独提 PR 人工处理。
- `.github/workflows/security-scan.yml`：PR 改动依赖清单时运行 `dependency-review-action`（高危阻断）；每周定时与手动触发 `pnpm audit --prod --audit-level=high`（frontend/docs，只记录不阻断）与 `govulncheck ./...`（两个 Go 网关，存在 go.mod 时）。
- 后端发版前手动执行 OWASP dependency-check：`cd backend && mvn -B -DskipTests org.owasp:dependency-check-maven:aggregate -DfailBuildOnCVSS=9`（NVD 数据下载较慢，可配置 `NVD_API_KEY` 环境变量加速）；结果与处理结论写入发布说明。
- 处理原则：高危/严重漏洞在发版前修复或升级依赖；暂无法升级的需在发布说明记录影响范围与缓解措施。

### 4.3 部署拓扑（0.0.1，ADR-0072）

- **单后端实例承诺**：0.0.1 只支持单个 `backend` 进程对外服务；nginx 只反代到一个 upstream，禁止横向扩后端副本。可横向扩展的只有无状态前端静态资源与独立 Go 网关（`gateway/`、`mcp-gateway/` 自带 Redis 多实例方案，不在本条承诺内）。
- **进程内状态（不可跨实例共享）**：`SessionEventHub`/`RunEventHub` SSE、会话锁本地表、工具披露集、`ConfirmationGate` 待确认项、`WebhookRateLimiter` 计数、渠道澄清待选项/确认过期扫描、`RealtimeMetricsAggregator` 实时指标、定时线程（定时任务、工作流过期回收、知识库同步/索引、出站 Webhook 轮询等，多实例会重复执行或重复投递）。
- **`PLUGENTO_CLUSTER_REDIS_URL`**：仅把 `session.event`/事件更新广播与会话级分布式锁扩到 Redis，属部分能力增强；启动时 `StartupConfigValidator` 打印部署拓扑提示（单实例 INFO / 配置 Redis 时 WARN）。
- **容量边界**：单实例容量受业务库（MySQL 8 默认 / PostgreSQL 16）连接池、SSE 长连接数、虚拟线程并发 Run、Trace 有界队列（默认 10000）与附件磁盘约束；定量 SLO 与真多人并发压测报告在 #112 压测批次补入 `scripts/loadtest/slo-baseline.md`。
- **升级方式**：单实例滚动停机升级，依赖优雅停机（默认 30s，ADR-0066）排空在途 HTTP/SSE，见 §4.1。

## 5. 版本与发布

- 版本从 `0.0.1` 起，按 `0.0.2-rc.N` 迭代（当前版本 `0.0.2-rc.1`，已发布；最新已发布 Release `0.0.2-rc.1`）；后续按 RC 收口，稳定后发布 `0.0.2`。
- 未经用户明确指示不发正式版、不打 tag、不创建 GitHub Release。
- 按 RC 归档（[ADR-0063](../adr/ADR-0063-multi-database-and-rc-migration-archive.md)）：发布 rc.N 时把截至 rc.N-1 的增量移入 `db/archive/` 并合并为基线（`scripts/archive-rc.sh generate <rc.N-1> --version <ts>` 生成、`verify` 校验「重放归档增量 == 只跑基线」）；rc.N 增量留在活跃目录，升级逐 RC。`scripts/archive-rc.sh` 目前仅实现 `mysql` 方言；PostgreSQL 基线归档需在具备 `pg_dump` 的环境手工执行（`pg_dump --schema-only` 规范化），且需把 PG 活跃迁移收敛到与 MySQL 归档后相同的版本集合（[ADR-0087](../adr/ADR-0087-postgres-dialect-and-database-support-matrix.md) §6）。
- **rc.4 归档（已执行，2026-12-30）**：rc.4 的 8 个增量（`V20261227120000`~`V20261229120000`）已移入 `db/archive/rc.4/mysql/`（PG 同名增量同步移入 `db/archive/rc.4/postgres/` 留档），旧 `baseline_rc3` 已从两方言活跃目录移除；活跃链统一为 `V20261227000000__baseline_rc4.sql` + rc.5 的 11 个增量（`V20261231100000`~`V20270101040000`），两方言等价 89 张表：
  1. MySQL：在 MySQL 8 实例上执行 `./scripts/archive-rc.sh generate rc.4 --version 20261227000000 --dialect mysql` 生成 `V20261227000000__baseline_rc4.sql`（重放 38 个归档迁移，75 张表），`./scripts/archive-rc.sh verify rc.4 --dialect mysql` 通过（重放 archive/rc.1..rc.4 == 只跑 baseline_rc4，75 张表）；
  2. PostgreSQL：`scripts/archive-rc.sh` 仅支持 mysql，PG 基线在 PostgreSQL 16.2 上重放 rc.4 的 PostgreSQL 迁移（`baseline_rc3` + 8 个 rc.4 增量）后按 `pg_catalog` 目录导出生成 `db/migration/postgres/V20261227000000__baseline_rc4.sql`（与 `pg_dump --schema-only` 等价，75 张表），并在空库重放新基线校验与重放侧逐表一致；
  3. 验证：`MigrationVersionFormatTest`（3）与 `PostgresMigrationDialectTest`（4）通过；全量 MySQL 集成测试 115 用例（0 失败）与 PostgreSQL `PostgresSmokeIntegrationTest`（5 用例）在新活跃链上通过；既有 rc.4 库升级时旧基线/归档增量由 `spring.flyway.ignore-migration-patterns` 按 missing/ignored 忽略，只执行 rc.5 的 11 个增量。
- 每个需求完成后同步更新相关 `spec/` 文档并在提交中说明验证结果。

### 5.1 0.0.1 正式版发布检查表（ADR-0067）

> 详细可执行检查表（版本号 bump 命令、迁移归档、语义图、发布说明结构）见 [release-checklist-0.0.1.md](release-checklist-0.0.1.md)；契约弃用操作手册见 [deprecation-policy.md](../api/deprecation-policy.md)。

- [ ] 版本号收口：`backend/pom.xml`、`frontend/apps/*/package.json`、文档头（`spec/README.md`、`README.md`、`spec/product/overview.md` 等）统一为 `0.0.1`；`AGENTS.md` / `CONTRIBUTING.md` 版本口径同步。
- [ ] 契约冻结复核：对照 [api.md](../api/api.md) §9 与 ADR-0067 检查本次版本是否有未走弃用流程的破坏性变更；实验性功能标注与默认关闭状态复核。
- [x] 迁移归档（ADR-0063 / ADR-0087）：rc.4 的 8 个增量已归档并生成 `baseline_rc4`（MySQL `archive-rc.sh generate/verify` 通过，38 个归档迁移 == baseline，75 张表；PostgreSQL 等价 `baseline_rc4` 在 PG 16.2 重放导出并校验 75 张表一致，两者活跃链统一为 `baseline_rc4` + rc.5 11 个增量，2026-12-30 完成）；`MigrationVersionFormatTest` / `PostgresMigrationDialectTest` 通过；全量 MySQL 115 用例与 PG 冒烟 5 用例通过。
- [ ] 语义图全量核对：`python scripts/validate-graph.py` 通过，自上次发版以来触及的节点已复核并更新 `verifiedAt`，`python scripts/render-graph.py` 重新生成 HTML。
- [ ] 自动化验证：CI 六个 job（Backend tests、Backend tests (PostgreSQL)、Model routing gateway、MCP gateway、Docs sites build、Frontend and SDK checks）全绿；安全回归清单（security-and-config §6.1）逐项确认；依赖扫描无未处理高危项。
- [ ] 发布说明与产物：更新发布说明（新功能、兼容性/弃用、升级步骤、已知问题）；`cd backend && mvn -B -DskipTests package` 产出 jar；交叉编译 Go 网关二进制；生成 `SHA256SUMS`。
- [ ] GitHub Release 与文档站：打 tag、创建 Release 并上传 jar + Go 二进制 + `SHA256SUMS`；确认文档站部署（技术架构站 + 业务手册站）与线上健康检查/关键页面冒烟。
- **发版前必须核对语义图**（[architecture/semantic-graph.yaml](../architecture/semantic-graph.yaml)）：`python scripts/validate-graph.py` 通过；逐节点复核 `verifiedAt` 与自上次发版以来触及的断言，过期节点更新后重新生成离线视图 `python scripts/render-graph.py`（产出 `spec/architecture/semantic-graph.html`）。

## 6. 质量门禁（合并/推送前）

- [ ] 大功能 / 大重构已关联 Issue（`Closes #N`）；小修可直接 PR 并在描述写清问题；从最新 `master` 切分支，未直接推送 `master`
- [ ] 后端相关测试通过（至少受影响的集成测试 + `ModularityTest` + `MigrationVersionFormatTest`）
- [ ] 前端 `pnpm -r build` 通过（若改前端）
- [ ] `cd gateway && go test ./...` 通过（若改网关）
- [ ] SDK 检查通过（若改 SDK/插件）
- [ ] `spec/` 已同步（接口/表/环境变量/页面/决策/实现日志）
- [ ] 发版前：语义图已全量核对（`python scripts/validate-graph.py` 通过，触达节点已复核并更新 `verifiedAt`，`python scripts/render-graph.py` 已重新生成 HTML）
- [ ] 敏感信息扫描无命中；未提交忽略文件
- [ ] CI 六个 job 全绿（backend / backend-postgres / gateway / mcp-gateway / docs / frontend；文档改动触发 Docs 工作流时也需通过）

## 7. 当前测试与交付缺口

- 压测入口：`scripts/loadtest/k6-chat-flow.js`（k6：登录 → 会话列表 → 新建会话 → 发起 Run →（默认）轮询终态 → 删除会话；支持 `LOADTEST_USERS` 多用户池、`LOADTEST_AGENT_ID`、`LOADTEST_WAIT_RUN`/`LOADTEST_RUN_TIMEOUT_MS`；阈值 `checks>0.99`/`chat_flow_fail_rate<0.01`/`run_start_duration p95<2s`/`run_terminal_duration p95<30s`）+ `scripts/loadtest/slo-baseline.md`（**SLO v1 已拍板**，ADR-0078；`scripts/loadtest/check-slo.mjs <summary.json>` 按 SLO v1 阈值判定 k6 报告作为发版门禁，ADR-0094；容量阶梯 `scripts/loadtest/k6-capacity.js`（ramp/soak）+ `scripts/loadtest/analyze-capacity.mjs` 生成拐点报告，ADR-0098；真多人压测报告待隔离环境执行后按模板补入 `scripts/loadtest/reports/`，运行说明与报告模板见 `scripts/loadtest/README.md`、`scripts/loadtest/report-template.md`）。
- 前端 E2E 入口：`frontend/e2e/smoke.mjs`（零依赖 HTTP 冒烟：登录→会话列表→创建会话→可选 `E2E_RUN_FLOW=1` 发起 Run 并等待终态→删除会话）与 `frontend/e2e/admin-login.spec.ts`（Playwright 管理端登录 smoke）；**发版前固定执行流程**（隔离环境、API smoke、Playwright、手工核心链路、数据清理与结果记录）见 `frontend/e2e/README.md`（ADR-0078），Playwright 暂不接入 CI；rc.5 补齐 `chat-flow.spec.ts`（登录 → 会话 → 流式回复 → 工具确认 → 产物 → 删除会话）、`admin-smoke.spec.ts`、`workflow-approval.spec.ts` 与 `helpers.ts`。
- 外部环境验收：OIDC / 企业微信 / 钉钉飞书 / ACP 外部底座 / OpenSandbox 的本地模拟覆盖范围与真环境待验项、验收记录模板见 [external-acceptance-rc5.md](external-acceptance-rc5.md)。
- Trace gRPC 4317 公网可达性依赖云安全组放行，目前仅本机/内网验证。
- PostgreSQL 16 由 CI `backend-postgres` job 验证；开发机无 Docker/PG，PG 冒烟未在本地运行。信创数据库（KingbaseES / openGauss 等）仅完成方言复用设计，**未在真实信创库烟测**，接入前需按 ADR-0087 §7 逐项验证驱动、Flyway 识别与 SQL 兼容性。
- rc.4 基线归档（`baseline_rc4`）与 PG 活跃链收敛已于 2026-12-30 完成（MySQL `archive-rc.sh generate/verify` + PostgreSQL 16.2 重放导出，均 75 张表等价）；信创库仍待真机烟测。
- 审计日志保留清理：`PLUGENTO_AUDIT_LOG_RETENTION_DAYS`（默认 0=关闭）>0 时 `AuditLogRetentionScheduler` 定时删除过期 `audit_logs`（`AuditLogRetentionServiceTest`）。
- rc.3 会话协作与渐进披露：**单后端实例**是会话实时（`SessionEventHub`）、会话锁与 `RunEventHub` 的部署前提，多实例部署需先补 Redis Pub/Sub 与分布式锁；`tools.progressive`/`skills.progressive` 默认关闭，关闭时对现有行为零影响；真实多人并发压测尚未执行。
- 线上接口性能基线（2026-12-28，服务端本机 8 并发逐接口 3–4s 采样 + 写接口单次调用）：已优化知识检索（Embedding 查询/分块 LRU 缓存 + 单飞合并 + 分块并行向量化）、扩展列表运行隔离模式批量查询、能力清单与知识增强单次读取设置快照、会话摘要轻量鉴权、Run 鉴权单查询（`RunMapper.findAccess`）、OIDC 发现文档缓存、`audit_logs(workspace_id, target_type, target_id)` 索引与 `listForRun` UNION 重写、配置/隔离模式未变化时不再重置插件连接；SSO 登录清理过期 state 改为尽力而为（并发下 DELETE/INSERT 偶发死锁导致 500）。固有开销不列为优化目标：BCrypt 登录/建成员（约 100ms）、外部 Embedding 服务单次调用（新查询约 100–150ms，命中缓存后 <10ms）、模型同步执行（`POST /sessions/{id}/runs` 耗时=Run 时长）、Go 网关代理（gateway / mcp-gateway）、审计日志关键字子串 LIKE 全表扫描（后续可改全文索引）。新需求接口同轮补测并优化：可观测大盘 `observability/overview` 改单次聚合与不查总数的最近运行（6→2 次查询）、分支复制消息/事件改批量插入（`MessageMapper/SessionEventMapper.insertBatch`）、工作流运行列表批量取步骤消除 N+1。明细见 `.agent/notes/online-api-perf-20261228.md`。

## 8. 固定架构检查（防 AI 生成代码跑偏）

| 检查 | 位置 | 拦住什么 |
| --- | --- | --- |
| `ModularityTest` | `plugento-app` 测试 | POM 内部依赖越界、跨模块 import 非 `.api.` 包、模块循环依赖、内核依赖 builtin |
| `ArchitectureGuardTest` | `plugento-app` 测试 | `kernel-api` 混入 Spring/MyBatis 依赖；Controller 直接访问 Mapper/Row；`/api/v1` 写接口漏加 `@AuditAction`；前端业务应用绕过 `@plugento/ui` 直接依赖 antd 系列 |
| `ModuleRegistryTest` | `plugento-kernel` 测试 | 可选模块重复 id、依赖缺失时未 fail-fast、能力清单聚合错误 |
| `MigrationVersionFormatTest` | `plugento-app` 测试 | Flyway 迁移文件名不符合 14 位时间戳 |
| `ExternalAgentIntegrationTest` / `SettingsIntegrationTest` 等集成测试 | `plugento-app` 测试 | 核心链路回归；默认关闭模块时 `/capabilities` 不含能力、外部接口 404（在 `AdminApiIntegrationTest` 中校验）；平台设置白名单/范围/交叉校验、运行时开关联动能力清单与接口 404、审计与恢复默认（`SettingsIntegrationTest`） |

以上检查都在每次 `./scripts/test-db.sh mvn -B -pl plugento-app -am test` 与 CI 中自动运行；AI/贡献者提交代码前不需要额外工具，但必须让这些守卫测试通过。

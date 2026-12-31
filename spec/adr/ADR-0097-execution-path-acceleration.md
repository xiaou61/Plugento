# ADR-0097 · 执行链路加速

- 状态：Accepted
- 日期：2026-12-31
- 相关：[架构总览](../architecture/overview.md)、[API 约定](../api/api.md)、[前端 UX](../frontend/ux.md)、[安全与配置](../operations/security-and-config.md)、[ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md)、[ADR-0090](ADR-0090-tool-governance-meta-tool.md)、[ADR-0093](ADR-0093-cost-guard-pricing-and-budgets.md)、[ADR-0094](ADR-0094-performance-observability-and-slo-gate.md)

## 背景

工具调用、模型前缀缓存命中率、模型路由网关重复请求与知识检索/证据判断开销是 Run 耗时的主要构成。此前：`DefaultHarnessEngine` 同轮多个工具一律串行调用（即使多个工具都是只读查询）；模型路由网关没有响应缓存，相同确定性请求反复消耗上游；知识检索每次 Run 都完整执行关键词+向量召回与 EvidenceJudge 模型调用；性能面板只有 cached token 均值，没有直观的缓存命中率。需要在**不改变写操作/工具确认语义**的前提下降低延迟与上游成本。

## 决策

1. **同轮只读工具并行（Harness）**：
   - `ToolGateway` 新增默认方法 `canRunInParallel(runId, workspaceId, call)`，默认 `false`（未实现时保持串行）；`ToolGatewayImpl` 覆写：仅当工具解析存在、信任等级非 `COMMUNITY`、`ToolDescriptor.readOnly()==true` 且 `policyRequiresConfirmation(...)==false` 时返回 `true`。写操作、community 信任工具与需人工确认的工具始终返回 `false`。
   - `DefaultHarnessEngine` 将同轮 `toolCalls` 切成连续可并行批次：连续的并行安全调用用虚拟线程并发 `gateway.invoke`，**先按原顺序发出全部 `ToolRequested`，全部完成后再按原顺序发出 `ToolFinished` 并把 tool 消息按原顺序回填**（保持 OpenAI 工具调用配对与上下文裁剪 `fitMessages` 的成组约束）；写操作/需确认调用作为分组边界串行执行（原有逐条 `ToolRequested → invoke → ToolFinished` 流程保持不变）；批内某个调用抛异常时按顺序发出错误事件并抛出首个异常终止 Run；取消时对批次内调用发出「已取消」并终止。
2. **提示词前缀缓存可观测**：
   - 解析 `cached_tokens` 已由 ADR-0093/0094 在 `OpenAiCompatibleModelProvider` 与 `ModelGatewayImpl` 完成并写入 `usage_records.cached_tokens`；本次在 `ObservabilityApi.RunPerf` 与 `ModelPerf` 增加 `cacheHitRatePercent`（`cached_tokens / prompt_tokens * 100`，保留 1 位小数，prompt≤0 或 cached≤0 时为 0，上限 100），`PerformanceService` 计算，管理端「性能与 SLO」页汇总卡与按模型表展示「前缀缓存命中率」。`DefaultHarnessEngine` 每步消息仍以 system 开头、工具清单按「初始工具 + 渐进披露新工具」稳定追加，不重排已有工具段，避免破坏供应商前缀缓存。
3. **模型路由网关租户隔离的响应缓存（Go `gateway`）**：
   - 新增进程内 TTL + LRU 缓存（`internal/gateway/cache.go`），配置 `PLUGENTO_GATEWAY_RESPONSE_CACHE_TTL_SECONDS`（默认 60，0 关闭）、`PLUGENTO_GATEWAY_RESPONSE_CACHE_MAX_ENTRIES`（默认 512）、`PLUGENTO_GATEWAY_RESPONSE_CACHE_SEMANTIC`（默认 false，规范化键模式）。
   - **租户隔离**：缓存键为 `sha256(tenant + \x00 + path + \x00 + canonicalJSON)`，`tenant` 为已校验的客户端 API Key ID；未携带客户端 Key 的请求不缓存，不同租户/Key 之间绝不共享缓存条目。
   - **只缓存确定性非流式响应**：`stream=true`、携带 `tools`/`functions`/`tool_choice`/`tool_config`/`web_search_options`、`n>1`、`temperature` 非 0 或 `top_p` 非 1 的请求直接透传不缓存；仅缓存上游 2xx 完整非流式响应。
   - `semantic=false` 为精确缓存（完整请求体规范化 JSON 哈希）；`semantic=true` 为规范化缓存键：去除 `user`/`metadata`/`stream_options`/`stream` 等易变字段，把 `messages`/`input`/`prompt` 中的文本段落折叠连续空白（仅空白等价的请求共享缓存条目，属于可解释的等价规范化，不做向量语义匹配）。
   - 响应头 `X-Plugento-Cache: HIT|MISS` 标识命中；命中时直接回放缓存响应体、解析 usage 并记录请求日志（事件与日志 `cacheHit=true`），不调用上游；`GET /admin/api/overview` 增加 `responseCache` 统计（entries/maxEntries/ttlSeconds/hits/misses/stores/evictions/expired/enabled）。
4. **知识检索短 TTL 结果缓存**：
   - 新增 `RetrievalCache`（`plugento-knowledge`，`@Value("${plugento.knowledge.retrieval-cache-ttl-seconds:30}")`，最多 500 条 LRU）：键为工作区 + `AclApi.aclVersion`（ACL grant/revoke/removeSubject 递增，授权变化后旧缓存条目立即不再命中）+ 规范化查询（空白折叠）+ topK + 排序去重的知识库范围/标签 + 最近轮次（保留顺序）+ 用户 ID + 模式覆盖；`RetrievalPipeline.retrieve` 对普通请求（非 debug、非 TEST/EVAL 来源）先查缓存再执行未命中逻辑，结果写回缓存。
   - 失效：知识分块替换（`KnowledgeChunkStore.replaceChunks`）、文档删除、Embedding 配置新增/更新/删除（`KnowledgeService` 中既有 `embeddingSupport.invalidate` 位置）同步按工作区失效检索缓存；TTL 上限兜底知识库启停/设置变更等弱一致场景；debug/测试/评测请求直通保证评测结果实时。
5. **上下文压缩与工具消息裁剪**：维持现有 `fitMessages` 上下文预算裁剪与 `compactSession` 摘要压缩；并行工具结果仍按原顺序回填，裁剪逻辑成组保留 assistant(toolCalls) 与其全部 tool 结果（`DefaultHarnessEngineTrimTest` 回归保障）。本次不改变摘要触发策略与存储结构。

## 后果（正面 / 代价 / 约束）

- 正面：同轮只读工具（知识检索、网页/目录查询等）延迟从串行之和降为最大值；写操作与确认流程语义不变；网关确定性重复请求可直接命中缓存，按租户隔离且不缓存带工具/非零温度请求，避免脏缓存；知识检索在短时间重复问法下跳过召回与 EvidenceJudge 模型调用；性能面板可直接观察前缀缓存命中率。
- 代价：`AgentProfile` 无变更；无数据库迁移（网关缓存为进程内内存状态，重启清空，多实例网关各自缓存）；`RetrievalCache` 为进程内状态，多实例下最长 30 秒不一致且失效仅本实例生效；`DefaultHarnessEngine` 新增虚拟线程并发调用路径与并发测试。
- 约束：缓存命中响应仍记录请求日志但 `TTFT=0`、无上游路由尝试；网关缓存不提供跨实例共享；`semantic` 模式仅做文本空白规范化，不能合并真正语义相近但措辞不同的请求；检索缓存键不包含工作区设置快照，设置/知识库启停变更最多延迟 TTL 生效（写操作与文档变更已即时失效）；并行工具执行的日志/Trace 写入由 `ToolGatewayImpl` 原有同步路径保证，事件顺序仍为模型调用顺序。

## 备选方案与否决原因

- **在 `ToolGatewayImpl` 内对同轮调用做并行**：网关看不到模型是否在同一轮发出多个工具，且确认等待与事件顺序需要 Harness 编排；在 Harness 分组、网关只回答「是否并行安全」职责更清晰。
- **网关缓存所有 2xx 响应（含流式/tools）**：流式需完整缓冲才能缓存，破坏首字延迟；tools/非零温度/非确定性请求缓存会导致错误行为；仅非流式确定性文本补全收益明确且安全。
- **网关匿名请求共享缓存或按 IP 做租户**：存在跨租户数据泄露风险；要求客户端 API Key（租户）存在才缓存，隔离边界明确。
- **网关语义缓存使用 Embedding 向量召回**：网关不持有 Embedding 配置且引入外部依赖与误命中风险；本期提供可解释的空白规范化等价缓存，向量语义缓存留后续独立 ADR。
- **检索缓存放在 RetrievalPipeline 外由每个调用方缓存**：调用方众多（上下文增强、问知识库、工具、检索 API）容易遗漏；在管线入口统一缓存并在数据变更点统一失效。
- **知识库变更用版本号全量失效替代 TTL**：需要给每个知识库/文档维护版本列并让缓存键携带版本，改动面大；当前 TTL + 关键写路径失效已满足短缓存诉求。

## 实现记录（0.0.2-rc.1）

- 工具并行：`ToolGateway.canRunInParallel` 默认方法；`ToolGatewayImpl.canRunInParallel` 只读/非 COMMUNITY/无需确认判定；`DefaultHarnessEngine.runToolCalls` 连续并行批次（虚拟线程）、顺序事件与结果回填、异常/取消处理；单测 `DefaultHarnessEngineParallelTest`（并行验证、写操作串行最大并发 1、批次异常传播）与 `ToolGatewayImplTest.canRunInParallelOnlyForReadOnlyWithoutConfirmation`。
- 前缀缓存可观测：`ObservabilityApi.RunPerf/ModelPerf` 增 `cacheHitRatePercent`；`PerformanceService.cacheHitRate` + `PerformanceStatsTest`；管理端 `PerformancePage` 展示命中率。
- 网关缓存：`gateway/internal/gateway/cache.go`（`responseCache`、`responseCacheKey`、`semanticPayload`、`writeCachedResponse`、`cacheStats`）；`config.go` 新增三个环境变量；`gateway.go` 初始化缓存；`proxy.go` 命中回放/未命中 `X-Plugento-Cache: MISS` 与缓存写入；`admin.go` overview 返回 `responseCache`；测试 `cache_test.go`（键资格/租户隔离/精确 vs 规范化/温度与 stream 绕过/LRU/TTL/overview 统计）。
- 检索缓存：`RetrievalCache`（LRU + TTL + stats）、`RetrievalPipeline.retrieve` 缓存包装与 `invalidateWorkspace`、`KnowledgeChunkStore`/`KnowledgeService` 失效钩子；单测 `RetrievalCacheTest`（键规范化与隔离、TTL、失效、LRU）。
- 文档：ADR-0097、`spec/architecture/overview.md`、`spec/api/api.md`、`spec/frontend/ux.md`、`spec/operations/security-and-config.md`、`spec/operations/testing-and-delivery.md`、`spec/product/overview.md`、`.env.example`、`gateway/README.md`、语义图节点 `domain.execution-acceleration`。

## 参考

- `backend/plugento-builtin-harness/src/main/java/io/github/xiaou61/plugento/builtin/harness/DefaultHarnessEngine.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/tool/ToolGatewayImpl.java`
- `backend/plugento-knowledge/src/main/java/io/github/xiaou61/plugento/knowledge/retrieve/RetrievalCache.java`
- `backend/plugento-knowledge/src/main/java/io/github/xiaou61/plugento/knowledge/retrieve/RetrievalPipeline.java`
- `gateway/internal/gateway/cache.go`
- `gateway/internal/gateway/proxy.go`

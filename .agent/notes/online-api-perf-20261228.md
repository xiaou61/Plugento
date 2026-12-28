# 线上后端接口压测与优化（2026-12-28）

## 范围与方法

- 对象：线上环境（部署主机本机回环后端端口，经反向代理对外），rc.4 线上版本。
- 覆盖：全部 211 个 REST 映射端点（85 个读接口并发压测，128 个写接口调用实测；未启用的可选模块端点也逐一确认返回 404）。
- 方法：在服务器本机用 Python 多线程对每个读接口做 8 并发 × 3–4s 采样（p50/p95/p99），写接口单次调用计时；另起旧版 jar（临时回环端口）与新版本同机同时 A/B，取 3 轮中位数消除共享 4 核宿主负载波动；所有请求带管理员会话 Cookie。
- 说明：线上库数据量较小（会话 26、运行 83、审计 ~930 行、知识分块 14）；压测过程中 `knowledge.evaluate` 每次调用都会写审计，曾把 `audit_logs` 推到 8000+ 行，测试结束后已清理本次基准产生的审计噪声与遗留测试用户（恢复至 1391 行）。

## 基线慢接口（服务端 p50，基线水位 auth/me ≈ 10ms）

| 接口 | 基线 p50 / p95 | 根因 | 修复 | 结果 |
| --- | --- | --- | --- | --- |
| `POST /admin/knowledge-bases/{kb}/search` | 193 / 281ms | 每次检索同步调外部 Embedding（~150ms）+ 多次查设置/配置 | 查询向量 LRU+TTL 缓存、相同查询单飞合并、设置快照、Embedding 配置 30s 缓存 | p50 30ms（归一化 -86%），3 轮 A/B 中位 -79% |
| `POST /admin/knowledge-bases/{kb}/evaluate` | 139 / 247ms | 同上，每个用例重复查 base + 设置 | 同上 + 用例复用 kbId/设置快照 | p50 43ms（-69%），A/B -72% |
| `GET /api/v1/extensions` | 29 / 40ms | N+1：19 个扩展逐个查 `extension_runtime_settings` | 一次 `listAll()` 批量取模式 | p50 13.6ms（-53%），A/B -38% |
| `GET /api/v1/admin/runs/{id}/trace` | 24 / 35ms | 5 次查询；`listForRun` 审计查询 OR 条件退化为按主键倒序全表扫描（审计表增长后 50ms+） | traceId 从事件推导（5→4 查询）；新增 `audit_logs(workspace_id,target_type,target_id)` 索引 + `listForRun` UNION 重写 | 同数据量下 p50 50.6→24.3ms（-52%），c1 23.1→11.6ms（-50%） |
| `GET /api/v1/auth/sso/{key}/login` | 22 / 32ms | 每次登录请求外部 OIDC discovery 文档 | 发现文档 10 分钟缓存（增删改 provider 时失效） | A/B 中位 -20%，并修复并发死锁 500 |
| `GET /api/v1/capabilities` | 19 / 26ms | 每个模块各查一次 `workspace_settings` | `PlatformSettingsApi.effectiveValues` 一次读取快照 | p50 10.8ms（-42%），A/B -27% |
| `GET /api/v1/sessions/{id}/summary` | 20 / 27ms | 鉴权调 `getSession` 拉整份会话详情（消息/事件/反馈 6 次查询） | 改用 `ChatApi.requireSessionAccess` 轻量鉴权 | p50 11.7ms（-40%），A/B -20% |
| `GET /api/v1/runs/{id}/citations` | 20 / 34ms | `requireRun` 分查 Run、Session、成员角色（3 次） | `RunMapper.findAccess` 单次 JOIN 查询（所有 Run 鉴权接口受益） | p50 12.6ms（-35%） |
| `GET /api/v1/admin/runs/feedback-summary` | 17 / 27ms | UP/DOWN 两次 COUNT | 单次 GROUP 聚合 | p50 10ms（-40%） |
| `GET /api/v1/external-agents` | 17 / 26ms | `ensureBuiltinBases` 每个内置模板各查一次 | 一次查已有 key 集合 | p50 15ms（-14%），查询 5→3 |
| `GET /api/v1/extensions/{id}/config` | 16 / 23ms | 4 次查询（sync + find + mode + config） | 复用 sync 结果，3 次查询 | -9~-19% |
| `PUT /api/v1/extensions/{id}/config`（值未变） | 164ms | 配置未变化也 `resetProvider` 重启 MCP 插件进程 | 值未变时不写库、不审计、不重置连接 | 26ms（-84%） |
| `PUT /api/v1/extensions/{id}/runtime-isolation`（模式未变） | 152ms | 同上，重复重置插件连接 | 模式未变直接返回 | 22ms（-86%） |
| `POST /admin/knowledge-bases/{kb}/documents/{id}/reindex` | 264ms | 分块逐块串行调外部 Embedding | 分块并行（4 并发）+ 内容向量缓存（重建命中缓存） | 缓存命中 ~100ms（-60%） |
| `POST /admin/knowledge-bases/{kb}/documents` | 99ms | 上传同步部分 + 后台索引 | 后台索引并行向量化 | 66–72ms（-27%） |

另外修复压测中暴露的并发缺陷：`SsoService.buildAuthorizeUrl` 每次登录先 `DELETE FROM sso_login_states WHERE expires_at < ?` 再 `INSERT`，8 并发下偶发 InnoDB 死锁导致 500（5/822）；清理改为尽力而为（捕获异常继续插入），16 并发复测 963 请求 0 个 500。

## 固有开销 / 未优化项（非代码可优化或需产品取舍）

- `POST /api/v1/auth/login`（~116ms）、`POST /api/v1/members`（~112ms）：BCrypt 密码哈希，安全边界不降强度。
- `POST /sessions/{id}/runs`（单次 0.3–1.6s）：同步执行模型 Run，耗时即模型链路时长；`POST /runs/{id}/cancel`（~0.2s）：取消/收尾多次写库。
- `POST /admin/knowledge-embedding/test`（~100–250ms）：显式外部 Embedding 连通性测试。
- `knowledge.search` / `evaluate` 缓存未命中（新查询）：仍需一次外部 Embedding 调用（~100–150ms），这是外部服务延迟。
- `gateway/*`、`mcp-gateway/*`：Go 网关反向代理，Java 层仅 ~1–2ms，耗时在网关自身。
- `admin/audit-logs` 关键字过滤：6 列 `LIKE '%kw%'` 子串全表扫描，随审计表行数线性变慢（本次测试数据膨胀到 8000+ 行时 70ms+，清理后恢复）；后续可改 MySQL FULLTEXT(ngram) 或外部检索。
- `sessions.get`（~17ms，5 次必要查询）、`sessions.list`（2 次查询 + 关联子查询）：功能所需查询，无 N+1。

## 验证与部署

- 单测/集成：`KnowledgeIntegrationTest`、`SettingsIntegrationTest`、`ChatFlowIntegrationTest`、`ExternalAgentIntegrationTest`、`SsoIntegrationTest`、`AdminApiIntegrationTest`、`ModularityTest`、`ArchitectureGuardTest`、`MigrationVersionFormatTest`、`RegenerateAndFeedbackIntegrationTest`、`SessionAuthIntegrationTest` 均通过。
- 部署：线上后端 jar 已替换（保留同名 `.bak-时间戳` 备份），重启后 `/actuator/health` 200，HTTPS 登录/接口正常，Flyway 迁移 `V20261228230000__audit_log_target_index.sql` 已应用。
- 说明：线上运行包 = 949203ad 基线 + 本次性能修复（未包含同日另一会话提交的 rc4 协作/界面新功能，避免未验收功能上线）；本次改动已随提交 4649d0b7 进入仓库（`spec/architecture/data-model.md` 与 `spec/operations/testing-and-delivery.md` 已同步）。

## 第二轮：新需求接口压测与优化（同日 18:15–18:30）

部署包含分支协作 / 可观测模块 / 动感头像等新功能的版本后，对新接口补测：

| 接口 | 优化前 p50 / p95（8 并发） | 根因 | 修复 | 结果 |
| --- | --- | --- | --- | --- |
| `GET /api/v1/admin/observability/overview?window=15` | 54 / 84ms | 大盘一次请求 6 次查询（RUNNING / WAITING_CONFIRMATION 各查 count+list，最近运行又查 count+list） | `RunAdminApi.countOpenByStatus` 单次聚合 + `recent` 不查总数（6→2 次查询） | p50 16ms / p95 25ms（同等负载下约 -70%） |
| `POST /api/v1/sessions/{id}/fork`（分支复制） | 140–156ms（8 事件 2 消息） | 复制消息/事件逐行 insert，长会话线性放大 | `MessageMapper.insertBatch` / `SessionEventMapper.insertBatch` 批量插入（回填自增 id 后重映射 messageId） | 61–68ms（-55%） |
| `GET /api/v1/admin/workflow-runs` | 列表每行各查一次步骤（N+1） | 仅 1 条 run 时 19–21ms，条数越多越慢 | `WorkflowRunStepMapper.listByRunIds` 批量取步骤并按 runId 分组 | 1 次查询 |
| `PATCH /api/v1/sessions/{id}/branch` | 30–45ms | 单次更新 + 审计 | —（正常写操作） | — |
| `POST /api/v1/sessions/{id}/merge` | 69–71ms | 合并标记 + 产物复制 + cherry-pick + 审计 | —（多步写操作，正常） | — |
| `GET /api/v1/admin/runs/{id}/trace` / `steps` | 33 / 23ms（模块迁移后路径不变） | 见第一轮审计索引优化 | 已含 | — |
| `POST /api/v1/admin/workflows/{id}/run`（`sourceSessionId`） | 69–78ms | 建 run + 逐步写步骤 + 异步提交 | — | — |
| Agent 头像字段（`GET /agents`、`/agent-profiles`、`POST/PATCH /agent-profiles`） | 列表 20–24ms，创建 62–75ms | 仅新增 JSON 字段，无额外查询 | — | — |

验证：`SessionCollaborationIntegrationTest`、`WorkflowIntegrationTest`、`TraceIntegrationTest`、`AdminApiIntegrationTest`、`ModularityTest`、`ArchitectureGuardTest` 共 20 个用例通过；线上已部署新版本（后端 jar + web/admin 前端静态资源，均保留备份），Flyway 以 out-of-order 方式补应用 `20261228170000/180000/200000` 三个迁移，健康检查 200、HTTPS 登录与页面正常。测试产生的 workflow_runs 残留已清理。

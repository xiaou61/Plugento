# 升级、备份、恢复与回滚 Runbook（0.0.2-rc.1）

> 状态：Active · 版本：`0.0.2-rc.1` · 更新：2026-12-31
>
> 关联：[ADR-0066 运维就绪](../adr/ADR-0066-ops-readiness.md)、[ADR-0063 多数据库与 RC 迁移归档](../adr/ADR-0063-multi-database-and-rc-migration-archive.md)、[ADR-0072 单后端实例部署承诺](../adr/ADR-0072-deployment-topology-single-instance.md)、[ADR-0067 契约冻结与弃用政策](../adr/ADR-0067-contract-freeze-and-deprecation-policy.md)、[testing-and-delivery.md](testing-and-delivery.md) §4.1/§4.3、[security-and-config.md](security-and-config.md) §5、[release-checklist-0.0.1.md](release-checklist-0.0.1.md)
>
> **脱敏红线**：本文件所有命令只使用环境变量名与 `<占位符>` 写法（表格中的占位符同样以反引号包裹）；真实数据库地址、账号、口令、Redis 连接串、服务器路径只存在服务器本机 `EnvironmentFile`（权限 600）或运维本机环境，不得复制进仓库、Issue、PR、截图或备份记录表。

## 0. 适用范围与前置约束

- 部署形态：**0.0.1 单后端实例**（ADR-0072）。本 runbook 面向单实例停机升级/回滚；nginx 只反代一个 upstream，升级期间页面与 SSE 短暂断开属预期。
- 升级路径：**逐 RC 升级**（ADR-0063）。当前 `0.0.1-rc.5` → `0.0.2-rc.1` 是本轮演练路径；**禁止跨 RC 跳级**（如 rc.3 直接升 rc.5），跳级会被 `baseline_rc4` 拦截（见 §2.6）。
- 迁移规则：已发布迁移只增不改；禁止修改已应用迁移的内容/校验和；破坏性清理必须走 [deprecation-policy.md](../api/deprecation-policy.md) 的弃用窗口。
- 备份/恢复演练只在**独立测试库**（库名以 `_test` / `_e2e` 结尾）执行，绝不在业务库上做恢复演练。
- 本文件中的命令为通用模板；`<server>`、`<db>`、`<trace_db>`、`<backup-dir>`、`<timestamp>` 等均为占位符，执行前由运维在服务器本机替换。

## 1. 升级前检查清单（0.0.1-rc.5 → 0.0.2-rc.1）

- [ ] 确认当前线上版本与健康状态：`/actuator/health` 为 `UP`，`/actuator/health/readiness` 为 `UP`。
- [ ] 记录当前 Flyway 历史（只读）：`SELECT installed_rank, version, description, type, success, installed_on FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 20;`
- [ ] 确认升级包：`plugento-app-<version>.jar`、`apps/web/dist`、`apps/admin/dist`（及选装 `plugento-gateway-linux-amd64`、`plugento-mcp-gateway-linux-amd64`、`plugento-mock-mcp-linux-amd64`）均与 `SHA256SUMS` 一致。
- [ ] 确认服务器 `EnvironmentFile`（600）包含 `PLUGENTO_SECRET_KEY`（非空、≥32 字符随机值）、业务库与 Trace 库连接、`PLUGENTO_AUTH_COOKIE_SECURE` 等生产变量；**不要**在生产设置 `PLUGENTO_ALLOW_EMPTY_SECRET_KEY=true`。
- [ ] 检查新增环境变量：`PLUGENTO_ALLOW_EMPTY_SECRET_KEY`（默认 `false`）、`PLUGENTO_SHUTDOWN_TIMEOUT`（默认 `30s`）按需补齐；其余新增变量（如 `PLUGENTO_TRACE_OTLP_API_KEY`、网关变量）与 [security-and-config.md](security-and-config.md) §5 核对。
- [ ] 确认 Redis 与网关数据备份策略（见 §3.3）以及磁盘剩余空间（至少容纳两份数据库 dump、上一版 jar/dist 归档与新解压产物）。
- [ ] 记录上一版部署产物位置（jar、前端 dist、网关二进制、`plugins/` 与 `data/` 目录），确保可快速回滚。
- [ ] 通知变更窗口：升级将断开 SSE 与在途页面请求（最多等待 `PLUGENTO_SHUTDOWN_TIMEOUT`，默认 30s）；后台定时任务可能延迟一个调度周期。

### 1.1 0.0.2-rc.1 相对 0.0.1-rc.5 的迁移概览

仓库演化以 `db/migration/mysql/`（活跃）与 `db/archive/`（按 RC 归档）为准：

- **rc.1–rc.3**：已归档到 `db/archive/rc.{1,2,3}/mysql/`，全量 schema 由 `V20261224000000__baseline_rc3.sql` 提供（ADR-0063）。
- **rc.4**：8 个增量（当前仍在活跃目录，发布 rc.5 时由 `scripts/archive-rc.sh generate rc.4 --version <ts>` 归档进 `baseline_rc4` 并移入 `db/archive/rc.4/mysql/`）：
  - `V20261227120000__workflow_orchestration.sql`
  - `V20261228090000__rc4_extended_modules.sql`
  - `V20261228170000__session_branches.sql`
  - `V20261228180000__branch_quota_and_workflow_source.sql`
  - `V20261228200000__agent_avatar_style.sql`
  - `V20261228230000__audit_log_target_index.sql`
  - `V20261229100000__prompt_template_library.sql`
  - `V20261229120000__knowledge_v2.sql`
- **rc.5**：8 个活跃增量（全部为新增表/列/索引，无 `DROP`/`RENAME`/`CHANGE COLUMN`，旧版本代码可忽略新增结构）：
  - `V20261231100000__knowledge_org_p0.sql`
  - `V20261231120000__knowledge_wiki.sql`
  - `V20261231140000__personal_access_tokens.sql`
  - `V20261231160000__outbound_webhooks.sql`
  - `V20261231180000__workflow_approval_state.sql`
  - `V20261231200000__workflow_step_retry_timeout.sql`
  - `V20261231220000__workflow_versions.sql`
  - `V20261231240000__scheduled_task_push.sql`
- **0.0.2-rc.1**：7 个活跃增量（全部为新增表/列/索引，无 `DROP`/`RENAME`，旧版本代码可忽略新增结构）：`V20270102000000__run_anomalies.sql`、`V20270103000000__background_jobs.sql`、`V20270104000000__guardrail_policies.sql`、`V20270105000000__cost_governance.sql`、`V20270106000000__performance_ttft.sql`、`V20270107000000__eval_v2.sql`、`V20270108000000__agent_versions.sql`。
- **执行前核对**：`ls backend/plugento-app/src/main/resources/db/migration/mysql/`（以实际构建产物/发布提交为准）；0.0.2-rc.1 活跃目录为 `baseline_rc4` + rc.5 11 个增量 + 0.0.2-rc.1 7 个增量（两方言 19 个版本、96 张表等价），`MigrationVersionFormatTest` 必须通过。

## 2. 0.0.1-rc.5 → 0.0.2-rc.1 升级演练步骤

### 2.1 停止写入并备份

演练时可在 `_test` 环境按此顺序；生产升级在变更窗口执行：

1. 停止服务（graceful shutdown）：`systemctl stop plugento.service`，观察日志出现停机等待/线程退出，确认服务 `inactive`；若超过 `PLUGENTO_SHUTDOWN_TIMEOUT` 未退出，再确认进程状态（不要 `kill -9` 除非确认已无在途写入）。
2. 立即做升级前备份（见 §3.1 与 §3.2），脚本结束后检查退出码、dump 文件大小、`sha256sum` 与备份目录权限（仅运维可读）。
3. 备份应用侧数据：上一版 jar、前端 dist、可选网关二进制、`plugins/` 与 `data/`（`files`、`artifacts`、`extensions`、`knowledge`、`external-workspaces` 等配置目录）打包含时间戳归档；备份服务器 `EnvironmentFile`（就地权限保护，不复制进仓库）。

### 2.2 部署新版本

1. 解压/上传 0.0.2-rc.1 构建产物：新 jar 放部署目录（保留上一版 jar，命名带版本号）；前端 `apps/web/dist` 与 `apps/admin/dist` 替换（先保留旧目录备份）；如需升级 Go 网关则替换二进制并重启对应 unit（网关数据目录单独备份）。
2. 确认文件权限：jar 可读、`EnvironmentFile` 保持 `600`、数据目录属主正确。
3. 启动：`systemctl start plugento.service`，实时查看日志（`journalctl -u plugento.service -f`）。

### 2.3 启动阶段校验（日志与探针）

- 启动日志应出现 `启动配置校验` 相关提示：`PLUGENTO_SECRET_KEY` 缺失会在 `StartupConfigValidator` 抛错并终止启动；密钥不足 16 字符仅 WARN；单实例拓扑 INFO 或配置 Redis 时 WARN（ADR-0072）。
- 数据库不可达：DataSource / Flyway 启动阶段直接失败（fail-fast），修好连接后重启，不要绕过校验。
- `/actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness` 均返回 `UP`（免登录，`show-details=never` 不泄露依赖细节）。
- Flyway 日志核对：
  - **首次升级 rc.4 库**：若该库是 rc.4 tag 构建（历史为 rc.1–rc.4 的 38 条逐条迁移），升级到 rc.5 的基线布局后，日志会出现旧版本归档迁移 `MISSING` 与 `baseline_rc*` 的 `IGNORED`（由 `spring.flyway.ignore-migration-patterns: '*:missing'`、`'*:ignored'` 放行，属正常）；随后按序执行 rc.5 新增迁移（若 rc.5 发布已归档 rc.4，则执行 rc.5 的 8 个增量）。
  - **若 rc.4 库已运行过基线布局**（`baseline_rc3` + rc.4 增量）：归档后 rc.4 增量变为 `MISSING`、`baseline_rc4` 为 `IGNORED`，行为相同。
  - 出现 `Validate failed`、`Detected applied migration not resolved locally`（非 MB/IGNORED 类别）、`FlywayException` 或迁移 SQL 报错时**立即停止升级**，按 §4 回滚应用并排查；不要手工改 `flyway_schema_history`。
  - 校验记录：`SELECT version, description, type, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 12;` 最新记录应为 rc.5 活跃迁移版本且 `success=1`。

### 2.4 表结构与数据校验

- 结构：抽查 rc.5 新增对象存在（`personal_access_tokens`、`outbound_webhooks`、`outbound_webhook_deliveries`、`workflow_definition_versions`、`push_deliveries`、`knowledge_wiki_pages`、`knowledge_wiki_page_revisions`、`knowledge_chunk_revisions`、`workflow_run_steps.approval_json` / `timeout_seconds` / `max_retries`、`scheduled_tasks` 推送列等；以实际迁移文件为准）：`SHOW TABLES LIKE ...` / `SHOW COLUMNS FROM ...` 或 `information_schema`。
- 数据：核心表行数对比升级前后（`workspaces`、`users`、`memberships`、`sessions`、`messages`、`runs`、`audit_logs`、`knowledge_bases`、`knowledge_documents`、`workflow_definitions` 等）无丢失；旧数据可被新版本读取。
- 若 Trace 库独立，核对 Trace 连接配置与 `trace_*` 表可写（重启后新 Run 的 trace 异步落库）。
- 校验旧迁移内容未变：`git diff` 或发布包校验和比对；`MigrationVersionFormatTest` 在 CI 通过。

### 2.5 核心接口与页面自测

| 范围 | 步骤 | 通过标准 |
| --- | --- | --- |
| 健康与版本 | `GET /actuator/health`、`/actuator/health/readiness`、`GET /api/v1/capabilities` | 200、UP、能力清单按当前 `features.*` 返回 |
| 认证 | 管理员登录 `POST /api/v1/auth/login` → `GET /api/v1/auth/me` | 200、Cookie 属性正确（HttpOnly/SameSite/Secure 视环境） |
| 会话与 Run | 新建会话 → 发起 Run（或沿用 `frontend/e2e/smoke.mjs` 的 `E2E_RUN_FLOW=1`）→ SSE/终态 | Run 到达 `COMPLETED`（需可用模型），消息/审计/用量可查 |
| 知识库 | `GET /api/v1/knowledge/bases`（开关启用时）、管理端知识库页可打开 | 200 或按开关预期 404；页面无报错 |
| 工作流 | 管理端「工作流编排」页可打开；已启用的工作流可查看/触发 | 无 500；既有定义/运行记录可见 |
| 管理端核心页 | 登录、Agent 市场、操作日志、系统设置 | 页面渲染正常，列表分页与筛选可用 |
| 审计 | 登录/写操作后有新审计记录 | `audit_logs` 新增成功，敏感字段已脱敏 |
| 外部集成（如启用） | OIDC/企微/钉钉飞书/ACP/OpenSandbox 按 [external-acceptance-rc5.md](external-acceptance-rc5.md) 抽检 | 对应验收项通过（未启用可跳过） |

可复用脚本：`node frontend/e2e/smoke.mjs`（`E2E_RUN_FLOW=1` 可选）、`cd frontend/e2e && pnpm test`（需安装 Playwright）；测试数据按 [frontend/e2e/README.md](../../frontend/e2e/README.md) 清理。

### 2.6 预期行为验证：missing / ignored / 跳级拦截 / devdata 幂等

- **missing / ignored**：rc.4 老库升级到 rc.5 时，被归档的旧增量出现在 Flyway `missing` 列表、基线出现在 `ignored` 列表；`ignore-migration-patterns` 允许这两类，**不出现校验失败**，且新迁移正常执行。若出现其他 `MISSING`（例如 rc.5 增量文件缺失）或 `CHECKSUM_MISMATCH`，说明发布包不完整/迁移被改动，立即中止。
- **跨 RC 跳级会被基线拦截**（ADR-0063）：在独立 `_test` 环境模拟一个停在 rc.3 的库（已应用到 `V20261224220000` 等 rc.3 末版本），直接部署 rc.5（含 `baseline_rc4`，其版本号落在 `20261224220000` 与 `20261227120000` 之间）并启动。Flyway 会把 `baseline_rc4` 当作新迁移尝试执行，因表已存在导致启动失败（表已存在/`FlywayException`），从而显式阻止跳级；此时**不要**手工 `repair` 或跳过基线，应按 §4 先补跑 rc.4 版本（逐 RC 升级）再升 rc.5。演练记录中记录实际拦截日志片段（脱敏）。
- **devdata 幂等**（仅 `test` / `dev` profile 加载，生产不加载）：`db/devdata/V20261231000000__seed_dev.sql` 使用 `INSERT IGNORE`，在已有种子行（`workspaces id=1`、`users id=1`、`memberships id=1`）的旧测试库上重复启动/重跑不报错；验证方法：用 `test` profile 启动一次旧库、再启动一次，确认无 duplicate key 报错且种子仅一份。生产环境不要手工加载 devdata。

### 2.7 升级完成记录

记录到发布说明 / 变更单：执行时间、环境类型（隔离/预发/生产）、执行人、备份文件大小与 sha256、Flyway 迁移列表、健康检查与冒烟结果、耗时、异常与处理。**只记录脱敏摘要，不写真实地址/凭据/连接串。**

## 3. 备份与恢复

### 3.1 MySQL 业务库与 Trace 库

- **备份命令模板**（在服务器本机执行，凭据只从服务器本机 `my.cnf`/`EnvironmentFile` 读取，不要把密码写进命令行或脚本参数；示例用 `--defaults-extra-file` 占位，文件权限 600，不提交）：

  ```bash
  # 占位：$BACKUP_DIR 为服务器本机备份目录，$BUSINESS_DB / $TRACE_DB 为库名
  TS=$(date +%Y%m%d%H%M%S)
  mysqldump --defaults-extra-file="$MYSQL_CNF" \
    --single-transaction --routines --triggers --set-gtid-purged=OFF \
    "$BUSINESS_DB" > "$BACKUP_DIR/business-$TS.sql"
  # 若 PLUGENTO_TRACE_DB_URL 指向独立 Trace 库，再单独导出（否则 Trace 表在业务库内，同一 dump 已覆盖）
  mysqldump --defaults-extra-file="$MYSQL_CNF" \
    --single-transaction --routines --triggers --set-gtid-purged=OFF \
    "$TRACE_DB" > "$BACKUP_DIR/trace-$TS.sql"
  sha256sum "$BACKUP_DIR"/business-$TS.sql "$BACKUP_DIR"/trace-$TS.sql > "$BACKUP_DIR/SHA256SUM-$TS.txt"
  ls -lh "$BACKUP_DIR"/*$TS*
  ```

  说明：`--single-transaction` 保证 InnoDB 一致性快照（不锁业务写入；仍建议在停机窗口执行以保持应用与备份一致）；`--routines --triggers` 与 `--set-gtid-purged=OFF`（非 GTID 环境可省）按服务器 MySQL 版本调整；备份文件权限收紧为仅运维可读（如 `chmod 600`），保留周期按合规要求执行。
- **Trace 库**：若 `PLUGENTO_TRACE_DB_URL` 未单独配置则回退业务库（同一 dump 已包含 `trace_*` 表）；独立时需单独备份/恢复，并确认 trace 连接池 `PLUGENTO_TRACE_POOL_SIZE`（默认 5）与表结构存在。
- **恢复命令模板**（只对 `_test`/`_e2e` 独立库执行；导入前确认目标库为空或已备份）：

  ```bash
  mysql --defaults-extra-file="$MYSQL_CNF" "$RESTORE_DB" < "$BACKUP_DIR/business-$TS.sql"
  # 独立 Trace 库时：
  mysql --defaults-extra-file="$MYSQL_CNF" "$RESTORE_TRACE_DB" < "$BACKUP_DIR/trace-$TS.sql"
  ```

  恢复后核对表数量/关键表行数与 dump 一致；以同一版本应用启动并完成 §2.5 冒烟，记录恢复耗时与结果。

### 3.2 应用与文件数据

- 备份：部署目录下上一版 jar、前端 `dist`、网关二进制、`plugins/`（用户上传/安装的插件）、`data/`（`files`、`artifacts`、`extensions`、`knowledge`、`external-workspaces`、网关 SQLite `gateway.db` / `mcp-gateway.db` 等）打包含时间戳的 tar 归档并记录 sha256。
- 恢复：先停服务 → 解包覆盖对应目录 → 启动 → 健康检查与核心页面冒烟。注意 `files/`、`artifacts/` 与数据库记录需保持同一备份时间点，避免记录引用缺失文件。

### 3.3 Redis 与网关数据角色说明

| 组件 / 变量 | 用途 | 是否业务数据真源 | 备份/恢复建议 |
| --- | --- | --- | --- |
| Trace MySQL 表（`trace_*`） | 运行追踪与 span/事件 | Trace 真源（不参与业务主流程） | 随 Trace 库备份；允许按保留策略清理 |
| `PLUGENTO_TRACE_REDIS_URL` + stream key `plugento:trace:events` | Trace 异步入队/消费 Streams | 否（有界队列/临时缓冲） | 无需强一致恢复；Redis 丢失时队列中未消费 trace 可能丢失，业务状态、Run 结果与审计不受影响；需要追踪连续性时可保留 RDB/AOF 快照 |
| `PLUGENTO_CLUSTER_REDIS_URL` | 可选：会话事件 Pub/Sub 广播与分布式会话锁 | 否（运行时状态） | 无需备份；重启后自动重建连接；丢失仅影响瞬时广播/锁，单实例部署本就不依赖 |
| `PLUGENTO_MCP_GATEWAY_REDIS_URL`（MCP 网关多实例模式） | 共享 Server 配置、凭据密文、日志、限流/熔断状态 | 是（该网关模式下的配置真源） | 启用 Redis 模式时按 Redis 持久化要求做 RDB/AOF 备份并验证恢复；单实例 SQLite 模式备份 `PLUGENTO_MCP_GATEWAY_DATA_DIR/mcp-gateway.db` |
| `PLUGENTO_GATEWAY_DATA_DIR/gateway.db`（模型路由网关） | Provider/Key 密文、路由、客户端 Key、请求日志（SQLite） | 是（模型路由网关配置与日志） | 停网关后复制/打包 `gateway.db`（或 SQLite 在线备份）；恢复后校验 `/healthz` 与管理页 |
| 会话 / Run / 消息 / 审计 / 知识库 / 工作流 | MySQL 表 | 是 | 随业务库备份，§3.1 |

> MCP 网关 Redis 故障时限流/熔断按放行处理并记录日志，配置/日志读写报错（不静默回退 SQLite），见 [security-and-config.md](security-and-config.md) §5.5；恢复时如选择 Degraded/只读口径需在变更单记录。

### 3.4 恢复演练步骤（独立测试库）

1. 准备独立库（库名以 `_test` 结尾），从最近一次备份导入业务库（及独立 Trace 库）。
2. 使用**同版本**应用包（与备份时版本一致）指向测试库启动；确认不触发新迁移（`flyway_schema_history` 已到最新且校验通过）。
3. 健康检查 `/actuator/health`、`/actuator/health/readiness` UP；登录后冒烟会话列表、最近会话详情、审计日志、知识库/工作流（启用时）。
4. 记录恢复耗时（导入耗时 + 启动耗时）、表/行数核对结果、异常与结论；测试库使用后按测试库约定清理，不触碰生产库。
5. 将结果写入 §7 记录模板（状态如实标注「已执行/待执行」）；本文件当前**未在真实环境执行过恢复演练**，首次执行后补记录并更新状态。

## 4. 应用回滚与迁移兼容性检查

### 4.1 回滚步骤

1. 停止服务（graceful shutdown）；确认无在途写入。
2. 恢复上一版 jar、前端 dist、网关二进制、必要时恢复 `plugins/`/`data/` 归档；保持数据库不动（迁移只增不回滚）。
3. 启动并确认健康探针 `UP`、日志无 Flyway 校验错误（旧版本会看到更高版本的 rc.5 迁移：Flyway `flyway_schema_history` 中未来版本记录对旧版本可能表现为 `future`；旧版本的 `ignore-migration-patterns` 需包含 `*:missing`/`*:ignored`，如旧版本尚未包含对应配置需按旧版本发布说明处理/在测试库演练确认；若旧版本启动时因未知迁移失败，应使用 `flyway` 兼容策略或按发布说明回滚到备份库，禁止手工删 `flyway_schema_history` 行）。
4. 冒烟核心接口与页面；确认业务恢复到上一版行为。

### 4.2 回滚前迁移兼容性检查清单

- [ ] rc.5 迁移是否全部为**只增**（新增表/列/索引，可为空或带默认）？已知 rc.5 8 个增量均无破坏性 DDL；若发布包改动过迁移，以实际 SQL 复核为准。
- [ ] 旧版本代码读取同一业务库是否安全（新增 `NULL` 列可忽略、无 `NOT NULL` 无默认列阻塞旧写入、无枚举值被旧代码误判）？
- [ ] Trace 库：旧版本能否读取新增表/列（Trace 写入只会被忽略或按旧结构写入）？`trace_*` 表结构未被破坏性修改。
- [ ] 旧版本是否容忍新版本写入的新状态/新事件（如 `workflow_runs` 新列、`personal_access_tokens`、`outbound_webhooks` 等旧代码不读取即可）？
- [ ] 若 rc.5 之后存在新数据（如 PAT/出站 Webhook/工作流版本），回滚后这些新功能不可用但数据保留；需在变更单说明数据仍留存、再次升级可恢复读取。
- [ ] 回滚后健康检查、登录、会话/知识库/工作流关键接口冒烟通过；失败则不继续，按备份回退数据库（先确认数据丢失窗口并获批准）。
- [ ] 回滚脚本/命令与耗时记录到变更单；不在生产库直接做恢复试验。

## 5. 启动失败排查

| 现象 | 原因与排查 | 处理 |
| --- | --- | --- |
| 启动即退出，日志含 `启动配置校验失败：未配置 PLUGENTO_SECRET_KEY` | 服务器未设置 `PLUGENTO_SECRET_KEY` 且 `allow-empty-secret-key=false`（ADR-0066） | 在 `EnvironmentFile`（600）配置强随机密钥后重启；不要在生产设 `PLUGENTO_ALLOW_EMPTY_SECRET_KEY=true` |
| 启动即退出，JDBC/Flyway 连接超时 | 数据库不可达/凭据错误/网络策略变更 | 核对 `PLUGENTO_DB_URL`、账号口令、白名单；修复后重启；不绕过校验 |
| Flyway `Detected applied migration not resolved locally` / `Validate failed` | 发布包缺迁移或迁移内容被改（校验和不一致） | 停止升级，核对发布包与已应用迁移校验和；不要手工改 `flyway_schema_history`；回滚应用 |
| 表已存在 / `baseline_rc4` 执行失败 | 跨 RC 跳级（rc.3 直接升 rc.5）或库停在更早 RC | 按 ADR-0063 逐 RC 升级，先在测试库演练；不要 `repair`/跳过 |
| `/actuator/health/readiness` 非 UP | 依赖（DB/Redis/worker）未就绪或启动中 | 查看启动日志与依赖健康；确认端口/凭据；必要时回滚上一版 |
| 端口占用/旧进程未退出 | 上一进程未退出或 systemd unit 冲突 | 检查 `systemctl status`、端口监听与进程；确认优雅停机后再启动 |
| 页面 404/白屏（`/chat/*`、`/admin/*` 刷新） | nginx 未把前端深层路由回退到 `index.html`，或 dist 未替换 | 核对 nginx `location /`、`/admin/` 回退规则与前端产物目录 |
| SSE 不工作/代理断开 | nginx 缓冲未关闭或 `proxy_read_timeout` 过短 | 关闭 `proxy_buffering`、设置足够 `proxy_read_timeout`（Run/会话 SSE、网关流） |

## 6. 运维就绪基线（启动、停机、探针、容量与告警）

### 6.1 启动配置校验（fail-fast）

- `StartupConfigValidator`：`plugento.security.secret-key` 为空且 `allow-empty-secret-key=false`（默认）→ 启动失败；`dev` profile 显式放行空密钥并 WARN；密钥不足 16 字符 WARN（ADR-0066）。
- 数据库不可达由 DataSource/Flyway 在启动阶段失败；不提供静默降级。
- `StartupConfigValidator` 打印部署拓扑提示：未配置 `PLUGENTO_CLUSTER_REDIS_URL` 打 INFO「单后端实例模式」；配置后打 WARN 说明仅会话广播与会话锁跨实例共享，其余进程内状态多实例不保证一致（ADR-0072）。运维可据此在启动日志确认拓扑。

### 6.2 优雅停机（SSE / 在途 Run / 后台线程）

- `server.shutdown=graceful` + `spring.lifecycle.timeout-per-shutdown-phase=${PLUGENTO_SHUTDOWN_TIMEOUT:30s}`：SIGTERM 后停止接收新请求，最多等待在途 HTTP/SSE 该时长。SSE 长连接超时后断开，客户端按重连/回放逻辑（`afterSeq`/`afterId`）续订；Run、会话、文档、索引/同步状态落库。
- Run 在虚拟线程执行（`builtin-executor-virtual`），重试/LLM 调用可能仍在进行；停机期间在途 Run 若未完成，重启后 `ChatService` 启动恢复逻辑将遗留 `RUNNING` 置 `INTERRUPTED`（见 `SessionJournalIntegrationTest` 覆盖），由用户重试/重新生成。
- 后台 daemon 线程：TraceWorker（`plugento-trace-worker`）、审计保留清理（`plugento-audit-log-retention`）、Trace 保留清理、知识索引/同步 worker、定时任务轮询、出站 Webhook 轮询、工作流 `workflow-stale-reaper` 等随 JVM 退出停止；不阻塞停机；重启后按数据库认领/轮询继续未完成任务。
- 单实例约束下进程内状态（`SessionEventHub`/`RunEventHub`、`ConfirmationGate`、本地会话锁、工具披露集、限流计数、实时指标）停机即清空；重启后待确认 Run 需重新发起或取消（与既有行为一致）。

### 6.3 健康 / 就绪探针

- `/actuator/health`（聚合）、`/actuator/health/liveness`（进程存活）、`/actuator/health/readiness`（就绪）；`management.endpoint.health.show-details=never`，仅暴露 `health,info`；免登录，nginx 只需反代 `/actuator/health` 前缀（或按需放行子路径）。
- 容器/进程编排建议：liveness 检查 `/actuator/health/liveness`，readiness 检查 `/actuator/health/readiness`；部署后验收检查 `/actuator/health` 为 UP。
- `/v1/traces`（OTLP）与 `/api/v1/**` 认证机制独立；gRPC 4317 需安全组放行且生产必须配置 `PLUGENTO_TRACE_OTLP_API_KEY`。

### 6.4 连接池、队列、限流、背压默认值与告警信号

| 维度 | 默认值 / 配置 | 行为与告警/排查信号 |
| --- | --- | --- |
| 业务 MySQL 连接池 | Spring Boot Hikari 默认（未在 `application.yml` 显式覆盖，通常最大 10） | 连接等待/耗尽会影响登录与会话接口；结合 MySQL 连接数监控与 Hikari 日志排查；压测评估容量 |
| Trace 连接池 | `PLUGENTO_TRACE_POOL_SIZE=5`（独立 `HikariDataSource`） | Trace 写入不打满业务连接池（ADR-0058）；独立库/表可用时写入，不可用则 worker 等待重试并打 WARN |
| Trace 有界队列 | `PLUGENTO_TRACE_QUEUE_CAPACITY=10000`；`BATCH_SIZE=200`；`FLUSH_INTERVAL_MS=200`；`POLL_TIMEOUT_MS=200`；`PENDING_RECLAIM_INTERVAL_MS=30000`；`MAX_WRITE_RETRIES` 默认 3（Redis Streams 模式） | 队列满时 `TraceRecorderImpl` 计数 `dropped` 丢弃普通 trace（不阻塞 Run 热路径），`sampledOut` 为采样丢弃；`TraceWorker` 连续失败达上限 `log.error("Trace 批量写入连续失败 ... 丢弃本批 ... 条消息")`，重试中 `log.warn("Trace 批量写入失败，1s 后重试")`；`GET /api/v1/admin/observability/overview` 的 `pipeline`（`enqueued/dropped/sampledOut/written/failedBatches/storeAvailable`）与日志告警结合监控；Run 状态/错误/人工确认/汇总事件永不被采样或丢弃 |
| SSE 订阅 | `RunEventHub` 每 Run 内存缓冲 + 每订阅者有序队列；已完成 Run 保留 `MAX_FINISHED_RUNS=200` / `FINISHED_TTL_MILLIS=10min`；`SessionEventHub` 每订阅者独立队列，慢订阅不阻塞广播；会话 SSE 每 15s `: ping` | SSE 长连接每连接占用线程/内存；nginx 关闭缓冲并延长 `proxy_read_timeout`；客户端断开/移除成员/删除会话以 `closed` 帧结束；订阅者积压/内存随长连接与服务端事件增长，压测验证容量（ADR-0072） |
| 虚拟线程并发 Run | 每 Run 独立虚拟线程（`builtin-executor-virtual`）；替代 `builtin-executor-platform` 固定 8 平台线程（槽位可切换） | 并发受 MySQL 连接池、模型供应商限流、Token 配额与 JVM 内存约束；大量并发排队/`QUEUED` 为正常背压表现 |
| Webhook 公开入口限流 | `PLUGENTO_WEBHOOK_RATE_LIMIT_PER_MINUTE=60`（默认），单触发器可覆盖 `0~600`；单实例内存固定窗口 | 超限返回 429；计数不跨实例；日志/审计记录 `webhook-trigger.fire`（无 token 明文） |
| Agent Token 配额 | `agent_profiles.quota` 多窗口（共享 5h/周/月、用户 5h/周/月） | 超限新 Run/重生成/排队启动返回 429，已在运行允许完成；`AgentTokenQuotaIntegrationTest` 覆盖 |
| 知识库 MCP 令牌限流 | 令牌 `rateLimitPerMinute`（0=不限，上限 600）；检索日志保留 30 天 | 超限 `/api/v1/mcp` 返回 429 `{"error":"请求过于频繁，请稍后再试"}` |
| MCP 网关 | 每 Server `PLUGENTO_MCP_GATEWAY_RATE_LIMIT_PER_MINUTE=120`（0 关闭）→ 429；熔断 `FAILURE_THRESHOLD=5`、`COOLDOWN_SECONDS=30`；后台健康探测 `HEALTH_INTERVAL_SECONDS=60`；请求超时 `REQUEST_TIMEOUT_SECONDS=120`；空闲回收 `IDLE_SECONDS=600` | Redis 共享状态模式故障时限流/熔断按放行处理并记录日志；配置/日志读写报错；不静默回退 SQLite |
| 模型路由网关 | `PLUGENTO_GATEWAY_REQUIRE_CLIENT_KEY` 生产建议 true；流式代理关闭缓冲；`/healthz` 探针 | 429/401/403/404/5xx 状态与回退、Key 冷却见请求日志页；网关数据目录/Redis 按 §3.3 备份 |
| 出站 Webhook | 轮询 `PLUGENTO_OUTBOUND_WEBHOOK_POLL_INTERVAL_MS=5000`；投递最多 5 次（指数退避，上限 1h）；响应体不存储、错误截断 500 字符 | 失败投递状态可查（`outbound_webhook_deliveries`），`FAILED` 记录错误；SSRF 默认拒绝内网 |
| 主动推送 | `PLUGENTO_PUSH_MAX_ATTEMPTS=3`、`PLUGENTO_PUSH_RETRY_DELAY_MS=2000` | 投递记录 `push_deliveries` 可查/重投；失败保留 error |
| 定时任务 / 知识同步 | `PLUGENTO_SCHEDULED_TASKS_POLL_INTERVAL_MS=15000`；知识源同步按分钟配置（`syncIntervalMinutes`） | 轮询失败打 `log.warn("定时触发器轮询失败")`/`知识索引 worker 轮询失败`；多实例会重复执行（ADR-0072） |
| 审计日志写入 | 写接口 `@AuditAction` 拦截器；写入失败 `log.warn("记录操作日志失败")` 不影响业务请求 | 若出现审计写入失败日志，优先查 DB 连接/表锁/磁盘 |
| 集群 Redis 降级 | `PLUGENTO_CLUSTER_REDIS_URL` 非空但连接失败时打 `log.warn("连接集群 Redis 失败，降级为单实例会话事件广播")` | 单实例语义继续可用；需检查 Redis 网络/认证 |
| 运行指标 | 管理端「实时监控大盘」`GET /api/v1/admin/observability/overview?window=15`：active/waiting、llm/tool p95、pipeline 计数、`storeAvailable` | 关注 `waitingConfirmation` 堆积、Trace dropped/failedBatches 上升、storeAvailable=false；均为告警/排障参考信号（无内置告警系统，需运维按日志关键字 + 该接口自建采集） |

### 6.5 审计日志保留与脱敏复核

- 保留：`PLUGENTO_AUDIT_LOG_RETENTION_DAYS=0` 默认不清理；大于 0 时 `AuditLogRetentionScheduler` 按 `PLUGENTO_AUDIT_LOG_CLEANUP_INTERVAL_MINUTES`（默认 60，最小 1）删除过期 `audit_logs`；生产按合规要求配置（如 180/365）。审计导出（XLSX/CSV/JSON）留痕 `audit.export` 且仅输出已脱敏记录。
- 脱敏：`WebAuditSupport` 对敏感键（`password`、`token`、`secret`、`apiKey`、`authorization`、`cookie` 等，不区分大小写）递归替换 `******`；字符串截断 400、整体 JSON 截断 4000、列表最多 50 项；`AuditRequestCachingFilter` 仅缓存 JSON 且上限 64KB。
- 复核步骤（每次升级与安全回归时）：抽检登录/成员创建/LLM 配置/渠道配置/SSO/网关配置等审计详情，确认无明文口令/Token/密钥/连接串；抽检响应只含 `hasApiKey`/`configuredSecrets`；导出 CSV 单元格防公式注入；`AuditExportIntegrationTest`、`AdminApiIntegrationTest`、`SettingsIntegrationTest` 通过。发现明文立即按安全事件处理并修复脱敏键集合，必要时清理相关审计记录并记录处置。
- 审计写入失败不影响业务；若日志出现「记录操作日志失败」WARN 需排查数据库与锁，并在恢复后核对缺失区间。

## 7. 恢复/升级演练记录模板（不含真实地址与凭据）

> 状态：**待执行（0.0.2-rc.1 隔离环境）**。首次执行后按本表填写并保留在变更记录/发布说明；本仓库不写入真实服务器地址、库名、账号、口令、路径或连接串。下列占位符统一用反引号书写。

| 字段 | 填写内容 |
| --- | --- |
| 演练日期 / 执行人 | `<YYYY-MM-DD>` / `<name>` |
| 环境类型与库 | 隔离测试库 `<_test 库名占位，如 plugento_test>`（不写真实地址） |
| 起始版本 → 目标版本 | `0.0.1-rc.5` → `0.0.2-rc.1` |
| 升级前备份 | 业务库 dump 大小 `<MB>`、sha256 `<hash>`、Trace 库是否独立 `<yes/no>`、应用归档 `<size/hash>` |
| 升级耗时 | 停服 `<s>` / 启动 `<s>` / Flyway 迁移 `<s>` / 总耗时 `<min>` |
| Flyway 结果 | 执行迁移版本列表 `<...>`；missing/ignored 行为符合预期 `<yes/no>`；无校验错误 `<yes/no>` |
| 表结构/数据校验 | 新增表/列存在 `<yes/no>`；关键表行数无丢失 `<yes/no>`；差异说明 `<...>` |
| 核心接口/页面冒烟 | 健康 `<UP>`；登录 `/`；会话与 Run `<通过/受限>`；知识库 `<通过/跳过>`；工作流 `<通过/跳过>`；管理端核心页 `<通过>` |
| 跨 RC 跳级拦截验证 | rc.3 库直接启动 rc.5 被 `baseline_rc4` 拦截 `<yes/no>`；日志片段摘要 `<...>` |
| devdata 幂等验证（test profile） | 重复启动无 duplicate key `<yes/no>` |
| 恢复演练（独立测试库） | 导入耗时 `<s>`、启动耗时 `<s>`、冒烟结果 `<通过/失败>`、表/行数核对 `<一致/差异>` |
| 回滚演练（可选） | 上一版 jar 启动 `<成功/失败>`；兼容性检查项逐项 `<结果>`；耗时 `<min>` |
| 异常与跟进 | `<问题/Issue 链接/处理结果>` |
| 结论 | `<通过 / 有条件通过 / 失败>` |

## 8. 关联文档

- [testing-and-delivery.md](testing-and-delivery.md)：部署 Runbook、CI、发布检查表入口、安全回归清单
- [security-and-config.md](security-and-config.md)：环境变量默认值、功能开关矩阵、审计脱敏与安全回归清单 §6.1
- [audit-and-tracing.md](audit-and-tracing.md)：审计/追踪保留、OTLP、Trace 排障
- [external-acceptance-rc5.md](external-acceptance-rc5.md)：外部环境联调验收
- [release-checklist-0.0.1.md](release-checklist-0.0.1.md)：0.0.1 正式版发布检查表
- [deprecation-policy.md](../api/deprecation-policy.md)：契约冻结与弃用政策

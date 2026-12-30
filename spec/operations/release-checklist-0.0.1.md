# 0.0.1 正式版发布检查表（可执行清单）

> 状态：**进行中**（`0.0.1-rc.5` 已于 2026-12-30 发布，版本号、rc.4 迁移归档、语义图核对与发布均已完成；最终 `0.0.1` 版本 bump、rc.5 归档、打 tag 与创建 Release 待维护者执行）
>
> 版本口径：当前 `0.0.1-rc.5`（已发布）；下一版本 **`0.0.1` 正式版**。
>
> 关联：[ADR-0067 契约冻结与弃用政策](../adr/ADR-0067-contract-freeze-and-deprecation-policy.md)、[ADR-0063 多数据库与 RC 迁移归档](../adr/ADR-0063-multi-database-and-rc-migration-archive.md)、[deprecation-policy.md](../api/deprecation-policy.md)、[testing-and-delivery.md](testing-and-delivery.md) §5/§6、[upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md)、[external-acceptance-rc5.md](external-acceptance-rc5.md)、[security-and-config.md](security-and-config.md) §5.8/§6.1
>
> 脱敏红线：本清单与发布说明中不得出现真实服务器地址/端口、账号、口令、Token、API Key、私钥或数据库/Redis 连接串；只写环境变量名与占位符。

## 0. 发布前门禁（must pass）

- [ ] **版本号 bump（发版时执行，本次不改）**：
  - 后端：`backend/pom.xml` 及各子模块 `backend/plugento-*/pom.xml` 的 `<version>`（统一为 `0.0.1`）；
    ```bash
    # 发版时由维护者执行；执行后核对每个 pom 的 version
    grep -n "<version>0.0.1" backend/pom.xml backend/plugento-*/pom.xml
    ```
  - 前端：`frontend/apps/{web,admin,gateway}/package.json` 与 `frontend/packages/{app-kit,core,gateway-admin,plugin-ui,ui}/package.json` 的 `"version"`（统一为 `0.0.1`）；
  - 文档头与当前版本口径：`spec/README.md`、根 `README.md`、`AGENTS.md`、`CONTRIBUTING.md`、`spec/product/overview.md`、`docs/landing/index.html`（`softwareVersion`/可见文案/命令示例）、`docs/landing/public/llms.txt`、`docs/plugin-development.md`、`spec/operations/*.md` 等文档头；历史 ADR 正文中的旧版本号保留不改（历史事实）；
  - 核对：`grep -rn "0\\.0\\.1-rc\\." --exclude-dir=.git --exclude-dir=node_modules --exclude-dir=target .` 仅剩历史发布说明/ADR/迁移与旧版本说明中的合理引用。
- [ ] **契约冻结复核**：对照 [api.md](../api/api.md) §9、[deprecation-policy.md](../api/deprecation-policy.md) 与 ADR-0067 复核本版本无未走弃用流程的破坏性变更（字段/端点/事件/设置/表列/权限边界）；检查实验性功能（`features.intent`、`features.code-sandbox` 及子开关）标注与默认关闭状态；新增/变更项均已写入对应规格。
- [ ] **功能开关与模块矩阵复核**：对照 [security-and-config.md](security-and-config.md) §5.8 与 `PlatformSettingsService`/`application.yml` 核对所有 `features.*` 默认值、模块能力与开启前提（`GET /api/v1/admin/settings` 与 `GET /api/v1/capabilities` 实际返回一致）。
- [ ] **迁移归档（ADR-0063）**：
  1. 把 rc.4 的 8 个增量归档为 `baseline_rc4`：`scripts/archive-rc.sh generate rc.4 --version <ts>`（`<ts>` 必须落在 rc.3 末增量 `20261224220000` 之后、rc.4 首增量 `20261227120000` 之前，由脚本/维护者确认；生成后 rc.4 原始增量移入 `db/archive/rc.4/mysql/`）；
  2. `scripts/archive-rc.sh verify rc.4` 校验「重放归档增量 == 只跑基线」schema 一致；
  3. 活跃目录 `db/migration/mysql/` 只剩 `baseline_rc4` + rc.5 的 8 个增量（`V20261231100000` ～ `V20261231240000`，以发布分支实际为准）；
  4. `./scripts/test-db.sh mvn -B -pl plugento-app -am test -Dtest=MigrationVersionFormatTest` 通过；`db/devdata/V20261231000000__seed_dev.sql` 版本号仍位于基线之后并使用 `INSERT IGNORE` 幂等；
  5. 按 [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md) 在隔离环境完成 rc.4 → rc.5 升级演练与跨 RC 跳级拦截验证（记录结果；未执行为待办，不得伪造结果）。
- [ ] **语义图全量核对**（发版前必须）：`python scripts/validate-graph.py` 通过；逐节点复核自上次发版以来触及的 `codeSeeds`/`invariants`/`reaches`/`edges`，更新 `verifiedAt`；`python scripts/render-graph.py` 重新生成 `spec/architecture/semantic-graph.html`；把核对结果记入发布说明。
- [ ] **自动化验证**：CI 五个 job 全绿——`backend`、`gateway`、`mcp-gateway`、`docs`、`frontend`（`.github/workflows/ci.yml`；push `master` 与 PR 触发）；本地补跑关键检查（见 §1）。
- [ ] **安全回归清单**：按 [security-and-config.md](security-and-config.md) §6.1 逐项确认（认证/Cookie/CSRF、权限边界、SecretBox、上传与路径、SSRF、沙箱与前端 CSP/iframe、渠道回调、审计脱敏、依赖漏洞），并把复核记录写入发布说明或 PR。
- [ ] **依赖与供应链扫描**：确认 `.github/workflows/security-scan.yml` 最近一次每周扫描结果（`pnpm audit --prod --audit-level=high`、Go `govulncheck ./...`）与发版前 OWASP dependency-check 结果；高危/严重漏洞已修复或已记录影响范围与缓解措施。
- [ ] **外部环境验收记录**：按 [external-acceptance-rc5.md](external-acceptance-rc5.md) 如实填写各集成项状态（本地模拟已覆盖 / 真环境已验收 / 待真环境验收），未完成项写进发布说明「已知限制」。
- [ ] **压测与 SLO 记录**：隔离环境真多人压测（smoke/ramp/soak）与报告复核（[scripts/loadtest/README.md](../../scripts/loadtest/README.md)、[slo-baseline.md](../../scripts/loadtest/slo-baseline.md)）；如未执行，在发布说明如实标注「待真环境压测校准」。
- [ ] **E2E 发版前固定流程**：按 [frontend/e2e/README.md](../../frontend/e2e/README.md) 在隔离/预发环境执行 API smoke（含可选 `E2E_RUN_FLOW=1`）→ Playwright 套件 → 手工核心链路 → 清理测试数据 → 记录结果；缺陷另开 issue 并在发布前处理或列入已知问题。

## 1. 本地构建与验证命令（发版前补跑）

```bash
# 后端测试（真实 MySQL 测试库只放 backend/config/test-db.local.env）
./scripts/test-db.sh mvn -B -pl plugento-app -am test

# 后端打包（产出 backend/plugento-app/target/plugento-app-0.0.1.jar）
cd backend && mvn -B -DskipTests package

# 前端
cd frontend && pnpm install --frozen-lockfile && pnpm lint && pnpm format:check && pnpm test && pnpm -r typecheck && pnpm -r build && pnpm bundle:check

# Go 网关与 Mock MCP
cd gateway && go test ./...
cd mcp-gateway && go test ./...
cd tools/mock-oidc && go test ./...

# SDK / 脚本自检
cd sdk/plugin-sdk-ts && node --test test/plugin.test.mjs
cd sdk/plugin-sdk-python && python -m unittest test_plugin_init.py
node --test scripts/cli/plugento-cli.test.mjs
node --test scripts/intent-eval/eval.test.mjs
node --test docker/agent-runtime/plugento-acp-ws-bridge.test.mjs
node --check scripts/loadtest/k6-chat-flow.js   # 或按 k6 语法检查方式

# 文档站（官网 + 技术架构站 + 业务手册站）
cd docs && pnpm install --frozen-lockfile && pnpm build

# 语义图
python scripts/validate-graph.py
python scripts/render-graph.py
```

- 注：`node --check` 对 ESM k6 脚本可能需 `node --input-type=module --check < scripts/loadtest/k6-chat-flow.js`（以本机 Node 版本为准）；k6 真实运行需在隔离环境安装 k6。
- 后端测试会包含 `ModularityTest`、`ArchitectureGuardTest`、`ModuleRegistryTest`、`MigrationVersionFormatTest` 等固定守卫，失败即阻断发布。
- 检查无锁文件/半成品包：jar 大小合理、`target/` 无临时大文件；`git status` 确认未提交忽略文件（`.env.local`、`application-local.yml`、`.secrets/`、`test-db.local.env`、`.tmp-*` 等）。

## 2. 发布说明（Release Notes）

- [ ] 在 `.agent/notes/` 新增/更新版本发布说明（例如 `release-0.0.1.md`，沿用 `release-0.0.1-rc.4.md` 结构），内容包括：
  - 本版本亮点（相对上一个已发布版本）：rc.5 收口主题（运维闭环、E2E/压测与部署形态、契约冻结与安全门禁、外部验收、应用包导入导出/PAT/出站 Webhook/工作流审批增强等已合入内容逐项按实际发布分支核对）；
  - **兼容性与弃用**：引用 ADR-0067 与 [deprecation-policy.md](../api/deprecation-policy.md)，列出本版本弃用/移除项（当前台账无新增弃用；若有须逐项列替代方案/窗口/计划移除版本）；说明默认关闭实验性功能；
  - **升级步骤**：rc.4 → rc.5（或从 rc.5 → 0.0.1 的版本口径/迁移归档变化）按 [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md) 摘要；明确逐 RC 升级、禁止跳级；列出备份/回滚要求与新增环境变量；
  - **已知限制**：外部真实联调待验收项、压测/恢复演练待执行项（如实标注，不伪造结果）、单后端实例部署承诺（ADR-0072）等；
  - **验证记录**：CI 五个 job、安全回归清单、依赖扫描、语义图核对、E2E/升级演练结果摘要（不含真实地址/凭据）。
- [ ] 发布说明中链接更新后的文档站条目与 ADR-0067 / release checklist。

## 3. 构建发布产物与校验和

- [ ] 后端 jar：`cd backend && mvn -B -DskipTests package`，确认产物 `backend/plugento-app/target/plugento-app-0.0.1.jar`（版本号与 bump 后一致）。
- [ ] 前端产物（部署/归档用）：`cd frontend && pnpm -r build`，产出 `apps/web/dist`、`apps/admin/dist`，以及内嵌 Go 网关的 `gateway/internal/web/dist`（如网关前端有改动须重新构建并提交/随源码构建）。
- [ ] Linux amd64 Go 二进制交叉编译：
  ```bash
  cd gateway && GOOS=linux GOARCH=amd64 go build -trimpath -ldflags "-s -w" -o dist/plugento-gateway-linux-amd64 ./cmd/plugento-gateway
  cd ../mcp-gateway && GOOS=linux GOARCH=amd64 go build -trimpath -ldflags "-s -w" -o dist/plugento-mcp-gateway-linux-amd64 ./cmd/plugento-mcp-gateway
  GOOS=linux GOARCH=amd64 go build -trimpath -ldflags "-s -w" -o dist/plugento-mock-mcp-linux-amd64 ./cmd/plugento-mock-mcp
  ```
- [ ] 生成 `SHA256SUMS`（覆盖 jar 与 3 个网关二进制；不要把真实配置/环境文件打入发布物）：
  ```bash
  sha256sum backend/plugento-app/target/plugento-app-0.0.1.jar \
    gateway/dist/plugento-gateway-linux-amd64 \
    mcp-gateway/dist/plugento-mcp-gateway-linux-amd64 \
    mcp-gateway/dist/plugento-mock-mcp-linux-amd64 > SHA256SUMS
  ```
- [ ] 核对发布附件清单：`plugento-app-0.0.1.jar`、`plugento-gateway-linux-amd64`、`plugento-mcp-gateway-linux-amd64`、`plugento-mock-mcp-linux-amd64`、`SHA256SUMS`；前端 dist 仍按部署 runbook 由部署脚本/运维同步（如需要随 Release 提供可在发布说明注明构建来源与校验和，但不得包含任何环境配置）。

## 4. Git 标签与 GitHub Release

- [ ] 由用户在 `master` 发布提交上打 tag（如 `v0.0.1`，遵循既有 `v0.0.1-rc.N` 命名）；**不要 force push**，不要改已发布 tag/迁移。
- [ ] 创建 GitHub Release：标题、发布说明（与 `.agent/notes/` 内容一致但不含内部敏感信息）、上传 §3 全部附件与 `SHA256SUMS`；确认 Release 页面可见、附件可下载且校验和一致。
- [ ] 确认 `master` 上 CI 五个 job 全绿（推送 tag/Release 后观察 Actions）。

## 5. 文档站部署与线上验证

- [ ] `.github/workflows/docs.yml` 在 `master` 推送 `docs/**`、`spec/**` 等路径后构建并部署 GitHub Pages：确认官网、技术架构站（直出 `spec/`，含新增 `operations/*` 页面与侧栏、`api/deprecation-policy`）、业务手册站与演示副本均发布成功。
- [ ] 文档站冒烟：访问技术架构站新页面（升级 runbook / 发布检查表 / 外部验收 / 弃用政策）无 404/死链；官网版本文案与 `llms.txt` 已更新为 `0.0.1`（或当前发版版本）。
- [ ] 如本次同时部署线上实例（由运维授权执行）：按 [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md) §2 完成升级、健康检查与核心页面冒烟，清理测试数据，记录结果到变更单/发布说明（不写真实地址与凭据）。

## 6. 发布后

- [ ] 观察线上日志/健康探针/监控大盘 24h：无启动校验错误、无持续 5xx、无 Trace 队列持续丢弃/失败批次增长、无审计写入失败 WARN 激增。
- [ ] 核对新版本审计/用量/运行记录正常；回滚预案与上一版产物保留可查。
- [ ] 把本次实际执行记录（时间、环境、结果、遗留问题）补入 `.agent/notes/` 发布说明与 [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md) §7 模板对应记录（脱敏）。

## 7. 关联入口

- [testing-and-delivery.md](testing-and-delivery.md)：测试分层、CI、部署 runbook、质量门禁
- [security-and-config.md](security-and-config.md)：功能开关矩阵 §5.8、安全回归清单 §6.1
- [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md)：升级/备份/恢复/回滚执行手册
- [external-acceptance-rc5.md](external-acceptance-rc5.md)：外部环境验收与结果模板
- [scripts/loadtest/README.md](../../scripts/loadtest/README.md) 与 [slo-baseline.md](../../scripts/loadtest/slo-baseline.md)：压测与 SLO
- [frontend/e2e/README.md](../../frontend/e2e/README.md)：发版前 E2E 固定执行流程
- [deprecation-policy.md](../api/deprecation-policy.md)：契约冻结与弃用操作手册

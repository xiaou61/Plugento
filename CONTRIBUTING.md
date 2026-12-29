# 贡献指南 · Plugento

本文件说明 Plugento 的协作流程。架构约定、`spec/` 同步规则与测试命令以 [AGENTS.md](AGENTS.md) 和 [spec/README.md](spec/README.md) 为准，本文只约定 **Issue / 分支 / PR / 合并** 的轻量流程。

## 1. 流程总览（按改动大小分级）

```text
大功能 / 大重构 / 需要讨论的 bug：
  Issue → 从最新 master 切分支 → 开发 + 测试 + spec 同步 → PR（Closes #N）→ CI 五 job 全绿 → 维护者审阅合并

小 bug / 文案 / 样式 / 小修：
  直接从最新 master 切分支 → 开发 + 测试（+ spec 同步）→ PR（描述写清问题即可，不强制开 Issue）→ CI 五 job 全绿 → 维护者审阅合并
```

- **不强制「一个 bug 一个 Issue」**：小修可以直接提 PR，多个相关小修可以合在一个 PR 里；PR 描述写清问题与验证即可。
- **大功能 / 大重构才需要先开 Issue**，用于对齐范围与验收；一个主题一个 PR。
- 不直接向 `master` 提交（仓库初始化/紧急例外由维护者明确说明）。

## 2. 什么时候开 Issue

需要开 Issue：

- 新功能 / 较大体验改进（用 **✨ 功能需求** 模板）
- 大重构、技术债、跨模块工程任务（用 **🔧 任务 / 技术债** 模板）
- 需要讨论、暂不确定原因或范围较大的 Bug（用 **🐛 Bug 报告** 模板）
- 大方向可开一个主题 Issue，正文用清单列清范围与验收即可（不强制拆很多子 Issue）

不需要开 Issue：

- 明确的普通 Bug 修复、文案/样式调整、小范围重构：直接切分支提 PR 即可。
- 如果 PR 顺带解决了一个已有 Issue，写 `Closes #N` 自动关闭；没有 Issue 就不写。

Issue 约定：

- 标题前缀：`[Bug] ` / `[Feature] ` / `[Task] `；按需指定 milestone（如 `0.0.1-rc.5`）。
- 公开仓库脱敏红线：Issue / PR / 截图不得写入真实服务器地址、账号、口令、Token、API Key、私钥或连接串。

## 3. 分支与开发

从最新 `master` 切分支，命名 `<type>/<短描述>`（有 Issue 时可带编号，如 `fix/94-pg-baseline`）：

- `fix/...`（Bug 修复）
- `feat/...`（新功能 / 增强）
- `docs/...`（文档 / 流程）
- `chore/...`（工程任务）

开发约定：

1. 先读 [spec/README.md](spec/README.md) 与相关 `spec/` 文档；有架构/数据模型/接口/安全取舍的先写或更新 ADR。
2. 代码与 `spec/` 同一提交更新；提交信息使用 `fix:` / `feat:` / `docs:` / `style:` / `refactor:` / `chore:`。
3. 本地验证（按 [AGENTS.md](AGENTS.md) §3）：
   - 后端：`./scripts/test-db.sh mvn -B -pl plugento-app -am test`（至少受影响测试 + `ModularityTest` + `MigrationVersionFormatTest`）
   - 前端：`cd frontend && pnpm -r build`、`pnpm lint`、`pnpm test`、`pnpm format:check`
   - 网关：`cd gateway && go test ./...`、`cd mcp-gateway && go test ./...`
   - 文档：`cd docs && pnpm build`
4. 数据库迁移只增不改，文件名 `V<14位时间戳>__小写描述.sql`；按 [ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md) 放在 `db/migration/<dialect>/`，归档按 RC 规则处理。
5. 不提交 `.tmp-*`、本地 `.env`、`backend/config/test-db.local.env` 等忽略文件。

## 4. 创建 PR

- 使用 `gh pr create` 或网页创建，目标分支 `master`，PR 正文使用 [PR 模板](.github/PULL_REQUEST_TEMPLATE.md)。
- 标题建议：`fix(<scope>): ...` / `feat(<scope>): ...` / `docs: ...`，与提交信息一致。
- **关联 Issue 是可选的**：大功能/大重构请写 `Closes #N`；小修没有 Issue 可留空，把问题与复现写进 PR 描述即可。
- 填清：改动说明、`spec/` 与 ADR 同步、验证命令与结果、风险与回滚、公开仓库脱敏确认。
- **CI 五个 job 必须全绿**：`backend`、`gateway`、`mcp-gateway`、`docs`、`frontend`；若修改文档触发 Docs 工作流，也需通过。
- PR 合并由维护者审阅后处理；评审意见在**同一分支**追加提交或 amend。合并后删除分支。

## 5. 合并与发布

- 合并到 `master` 后保持 CI 绿色；不为赶发布跳过门禁。
- 版本按 `0.0.1-rc.N` 迭代：**`0.0.1-rc.5` 是 `0.0.1` 正式版前最后一个 RC**，功能冻结后只修复阻塞级问题，然后发布 `0.0.1` 正式版。
- 发版时按 [ADR-0063](spec/adr/ADR-0063-multi-database-and-rc-migration-archive.md) 归档迁移（`scripts/archive-rc.sh generate/verify`）；发版前全量核对语义图（`python scripts/validate-graph.py` / `python scripts/render-graph.py`）。
- 发版、打 tag、创建 GitHub Release 由维护者执行（见 [spec/operations/testing-and-delivery.md](spec/operations/testing-and-delivery.md) §5）。

## 6. 当前版本口径

- 当前版本：`0.0.1-rc.4`（已发布，最新 Release `0.0.1-rc.4`）
- 下一版本：`0.0.1-rc.5` —— `0.0.1` 正式版前最后一个 RC（功能冻结 + 生产就绪）
- 正式版：`0.0.1`

## 相关文档

- [AGENTS.md](AGENTS.md) · AI Agent 与贡献者协作规则、工程约定、测试命令
- [spec/README.md](spec/README.md) · 设计规范真源与文档导航
- [spec/adr/README.md](spec/adr/README.md) · ADR 索引与模板
- [spec/operations/testing-and-delivery.md](spec/operations/testing-and-delivery.md) · 测试、CI 与交付 Runbook

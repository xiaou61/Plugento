## 关联 Issue

<!-- 大功能 / 大重构请填写 Closes #N；小修可留空，直接在下方写清问题与复现 -->

Closes #

## 变更类型

- [ ] fix（Bug 修复）
- [ ] feat（新功能 / 增强）
- [ ] docs / chore / refactor / style

## 改动说明

<!-- 改了什么、为什么这样改；一眼能看懂的要点列表 -->

## spec / ADR 同步

- [ ] 已同步对应 `spec/` 文档（接口 / 表 / 环境变量 / 页面 / 决策 / 实现日志）
- [ ] 有取舍的改动已新增或更新 ADR（`spec/adr/`）并更新 ADR 索引
- [ ] 触及语义图节点/共享点时已复核并更新 `spec/architecture/semantic-graph.yaml` 与重新生成离线 HTML
- [ ] 改动数据库迁移时已按 ADR-0063 归档规则处理（仅增不改、文件名 14 位时间戳、必要时 `scripts/archive-rc.sh verify`）

## 验证

- [ ] 后端受影响测试通过（`./scripts/test-db.sh mvn -B -pl plugento-app -am test ...`，结果见下）
- [ ] 前端 `pnpm -r build` / `pnpm lint` / `pnpm test` 通过（若改前端）
- [ ] `cd gateway && go test ./...`、`cd mcp-gateway && go test ./...` 通过（若改网关）
- [ ] 文档站与 SDK 检查通过（若涉及）
- [ ] CI 五个 job 全绿：backend / gateway / mcp-gateway / docs / frontend

验证命令与结果：

```text
（粘贴关键命令与通过结果）
```

## 风险与回滚

<!-- 影响面、兼容性、迁移风险，以及回滚方式（如有） -->

## 公开仓库红线

- [ ] 已确认代码、配置、文档、截图与提交信息中不含真实服务器地址/端口、账号、口令、Token、API Key、私钥或数据库/Redis 连接串

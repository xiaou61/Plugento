# ADR-0096 · Agent 版本化与发布门禁

- 状态：Accepted
- 日期：2026-12-31
- 相关：[Agent 与技能](../agents/agents-and-skills.md)、[API 约定](../api/api.md)、[数据模型](../architecture/data-model.md)、[前端 UX](../frontend/ux.md)、[ADR-0033](ADR-0033-multi-window-shared-user-token-quotas.md)、[ADR-0095](ADR-0095-eval-center-v2-feedback-and-benchmark.md)

## 背景

Agent 配置（系统提示词、模型、技能/插件/知识库组合、配额等）此前只有「当前草稿」一份状态：每次 PATCH 直接覆盖线上生效配置，无法回看历史、无法 diff 两版差异、无法回滚，也无法用评测结果作为上线前的门禁。企业场景需要「改配置 → 有版本记录 → 评测通过 → 发布 → 按会话灰度 → 出问题回滚」的闭环，同时不破坏既有的 Agent CRUD 接口与默认行为。

## 决策

1. **不可变版本快照 `agent_profile_versions`**：每次创建/更新/回滚生成一条只增不改的快照（JSON），记录 `version_no`（按 Agent 递增）、`change_note`、`created_by`、`created_at`。`AgentVersionSnapshots` 把 Agent 的可发布配置字段序列化为 JSON（name/icon/avatarStyleJson/description/category/runtimeKind/systemPrompt/promptTemplateId/promptVersionNo/promptVariablesJson/modelProfileId/skillKeysJson/pluginKeysJson/knowledgeBaseKeysJson/isDefault/enabled），并提供 `apply(row, snapshotJson)` 还原与字段级 `diff`（逐字段比较，输出截断到 500 字的 from/to 值）。
   - 创建 Agent / 安装模板：生成 v1 并自动设为已发布版本（`published_version_no=1`）。
   - 更新 Agent（含配额变更以外的配置变更）：自动生成新版本；若快照与最新版本完全一致则跳过（避免无意义版本）。
   - 历史数据（迁移前已存在的 Agent）：首次更新、查询版本、发布、灰度或回滚时自动补录 v1 基线快照（changeNote「初始版本（自动补录）」），零迁移成本。
   - 删除 Agent 时清理其版本快照。
2. **发布/灰度字段落在 `agent_profiles`**：新增 `published_version_no INT NULL`、`canary_version_no INT NULL`、`canary_percent INT NOT NULL DEFAULT 0`。发布只切换 `published_version_no` 指针（不复制配置，草稿继续编辑生成新版本）；`GET /api/v1/agent-profiles/{id}/release` 返回 `{agentId, publishedVersionNo, latestVersionNo, canaryVersionNo, canaryPercent}`。
3. **评测门禁发布**：`POST /api/v1/agent-profiles/{id}/publish` 请求体 `{versionNo?, gateDatasetId?}`：`versionNo` 缺省为最新版本；`gateDatasetId` 非空时要求（a）评测中心模块已启用，（b）评测集存在且 `agentProfileId` 等于当前 Agent，（c）该评测集最近一次运行（按 id 倒序）状态为 `COMPLETED` 且 `totalCases > 0` 且 `passedCases == totalCases`，否则 400 并给出明确原因。不传 `gateDatasetId` 时直接发布（兼容无评测场景）。门禁模型通过 `ObjectProvider<EvalApi>` 可选注入，内核不硬依赖 `plugento-eval`。
4. **按会话灰度**：`POST /api/v1/agent-profiles/{id}/canary` 请求体 `{versionNo?, percent}`（0~100，0 即关闭灰度并清空 `canary_version_no`；非法比例 400）。运行时 `ChatService.resolveAgentProfile` 在加载 Agent 后按会话 ID 稳定分桶 `session.id % 100 < canaryPercent`，命中时用 `canary_version_no` 的快照 `apply` 覆盖内存中的配置（提示词、模型、技能/插件/知识库组合等），同一会话稳定使用同一版本，无需重启即可生效/关闭。
5. **回滚 = 复制旧快照为新版本**：`POST /api/v1/agent-profiles/{id}/versions/{versionNo}/rollback` 用快照覆盖当前配置并生成一条新版本（changeNote「回滚至 vN」，同值不重复生成），不改动 `published_version_no`（回滚后可再发布或观察）；`isDefault=true` 时先清理同工作区其他默认标记。写入 `AuditChanges`。
6. **只读查询**：`GET /{id}/versions?page=&size=` 分页版本列表（含 `published`/`canary` 标记）；`GET /{id}/versions/{versionNo}` 快照详情（404 不存在）；`GET /{id}/versions/diff?from=&to=` 返回 `{fromVersionNo, toVersionNo, changes:[{field,fromValue,toValue}]}`。
7. **审计动作**：发布 `agent.publish`、灰度 `agent.canary.update`、回滚 `agent.rollback`（targetType=`agent`）；版本自动记录复用既有 `agent.create/update` 审计，不额外打点。
8. **管理端**：Agent 市场卡片新增「版本」按钮打开「版本与发布」抽屉（`AgentVersionDrawer`）：顶部展示已发布/最新/灰度状态与关闭灰度入口；版本历史表（版本号、已发布/灰度标记、变更说明、创建时间、发布/灰度/快照/回滚/对比最新）；版本对比选择器（from→to）展示字段级差异表；快照弹窗用 `JsonView` 查看 JSON；发布弹窗可选绑定当前 Agent 的评测集作为门禁；灰度弹窗设置版本与比例。

## 后果（正面 / 代价 / 约束）

- 正面：Agent 配置有完整版本历史、字段级 diff、一键回滚；发布前可用评测集兜底门禁；灰度按会话稳定生效；既有 Agent CRUD 接口与响应保持兼容（仅 additive 新端点与新表）；门禁对未启用评测模块的部署零影响。
- 代价：新建 `agent_profile_versions` 表 + `agent_profiles` 3 列（双侧迁移 `V20270108000000__agent_versions.sql`）；每次 Agent 更新多一次快照写入与一次最大值查询；`AgentProfileService` 新增 `AgentVersionMapper` 与 `ObjectProvider<EvalApi>` 依赖；`ChatService.resolveAgentProfile` 增加一次可选的灰度快照查询与反序列化（命中灰度时）。
- 约束：版本号按 Agent 递增（`max(version_no)+1`），并发更新同一 Agent 可能触发唯一键冲突并回滚事务（当前管理端单管理员编辑场景可接受，后续可加重试）；快照 JSON 仅覆盖可发布配置字段，不包含 Token 配额覆盖（配额仍在 `agent_token_quotas` 单独管理）；灰度以「会话」为粒度（非按请求），分桶用会话 ID 取模保证稳定但分布依赖 ID 连续性；门禁只校验最近一次评测运行，不保留历史门禁报告；回滚不自动切换已发布指针，需显式发布。

## 备选方案与否决原因

- **把版本存成 `agent_profiles` 历史行（软删除/多行同 key）**：会侵入所有 Agent 查询与默认 Agent 逻辑，复杂且易漏；独立版本快照表侵入最小。
- **发布时把配置写入 Agent 主表并将草稿另存**：需要拆分草稿/线上两套读取路径，运行时与前端都要区分；当前方案保持主表即草稿+运行时生效配置，发布只动版本指针，改动面小。
- **灰度按用户或按请求随机**：按用户需要额外身份映射，按请求随机导致同一会话上下文/提示词漂移；按会话取模简单且稳定。
- **门禁直接依赖 `plugento-eval` 类型**：会让 `plugento-kernel` 编译期依赖可选模块；通过 `ObjectProvider<EvalApi>`（kernel-api 已有端口）保持模块边界与 `ModularityTest` 通过。
- **回滚直接改 `published_version_no`**：会绕过评审/门禁；统一视为「新版本草稿」，再走发布流程。

## 实现记录（0.0.2-rc.1）

- 迁移：`V20270108000000__agent_versions.sql`（MySQL / PostgreSQL）：`agent_profiles` 增 `published_version_no/canary_version_no/canary_percent`；新建 `agent_profile_versions`（唯一键 `(agent_profile_id, version_no)`，索引 `(workspace_id, agent_profile_id)`）。
- 内核：`AgentVersionRow`/`AgentVersionMapper`；`AgentProfileRow`/`AgentProfileMapper` 扩展字段；`AgentVersionSnapshots`（serialize/apply/diff）；`AgentProfileService` 实现版本记录、列表/详情/diff、`publish`（评测门禁 `checkEvalGate`）、`setCanary`、`rollback`、`release`、删除清理；`AgentProfileApi` 新增 records 与方法；`ChatService.resolveAgentProfile` 灰度快照覆盖。
- 接口：`AgentProfileController` 新增 `GET /{id}/release`、`GET /{id}/versions`、`GET /{id}/versions/{versionNo}`、`GET /{id}/versions/diff`、`POST /{id}/publish`、`POST /{id}/canary`、`POST /{id}/versions/{versionNo}/rollback`；审计 `agent.publish`、`agent.canary.update`、`agent.rollback`。
- 管理端：`AgentVersionDrawer.tsx`（版本历史/对比/快照/发布/灰度/回滚）、`AgentsPage` 卡片「版本」按钮与抽屉挂载、`agents/api.ts` 与 `agents/types.ts` 扩展、`agents.css` 样式。
- 测试：`AgentVersioningIntegrationTest`（创建 v1 → 更新 v2 → diff → 未运行/未通过门禁 400 → 通过门禁发布 → 灰度设置/非法比例/关闭 → 回滚恢复配置并生成 v3 → 审计动作 → 删除清理版本）；`AgentVersionSnapshotsTest`（序列化/还原/diff 纯函数）。
- 文档：ADR-0096、`spec/agents/agents-and-skills.md`、`spec/api/api.md`、`spec/architecture/data-model.md`、`spec/frontend/ux.md`、`spec/product/overview.md`、`spec/operations/testing-and-delivery.md`、语义图节点 `domain.agent-versioning`。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentProfileService.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentVersionSnapshots.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/admin/AgentProfileApi.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/AgentProfileController.java`
- `frontend/apps/admin/src/features/agents/AgentVersionDrawer.tsx`

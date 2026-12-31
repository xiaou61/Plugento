# 接口版本与弃用政策（0.0.1 冻结）

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31
>
> 决策真源：[ADR-0067 契约冻结与弃用政策](../adr/ADR-0067-contract-freeze-and-deprecation-policy.md)。本文件是 ADR-0067 的可执行操作手册，与 [api.md](api.md) §9 保持同一口径；两者冲突时以 ADR-0067 与本文件为准并在同一提交修正。

## 1. 目的与适用范围

`0.0.1` 正式版之后，外部集成方、插件开发者与实施团队会依赖 Plugento 的接口、SDK、配置与数据模型。本政策回答四件事：

1. 哪些面属于「对外契约」，修改时必须走兼容流程；
2. 什么算兼容变更、什么算破坏性变更；
3. 破坏性变更如何声明弃用、保留兼容窗口、标注在规格与发布说明中；
4. 版本号如何随变更类型递增，发版前如何检查。

适用对象是仓库内所有对外可见面；**内部实现不承诺兼容**（模块内部 Java 包/类、前端内部组件与样式 token、`spec/` 文档措辞、Go 网关内部实现、默认关闭实验性功能的内部行为），但契约面一经对外暴露即受本政策约束。

## 2. 0.0.1 冻结的对外契约面

| 契约面 | 冻结内容 | 规格入口 |
| --- | --- | --- |
| REST API | `/api/v1/**` 路径、HTTP 方法、请求/响应字段名与类型、错误体 `{error}`、统一分页 `PageResult{items,total,page,size}` 与 `PageQuery` 默认值（`page=1,size=10,size≤100`）、认证与权限语义（401/403/404 边界） | [api.md](api.md)、[openapi.yaml](openapi.yaml) |
| SSE 事件 | Run SSE 事件名与 payload（`run.started`、`message.delta`、`message.done`、`thought.delta`、`plan.updated`、`tool.started`、`tool.finished`、`notice`、`confirmation.required`、`artifact.created`、`error`、`run.finished` 等）、会话级 SSE（`session.event`、`presence.updated`、`closed`）、知识库问答 SSE（`delta`/`citations`/`done`/`error`）；只允许新增可选事件或可选字段 | [api.md](api.md) §1/§3 |
| MCP 端点 | `POST /api/v1/mcp` JSON-RPC 方法、工具名/参数/返回文本约定、访问令牌前缀 `pkb_` 与限流语义 | [api.md](api.md) §4.2.2 |
| 插件与扩展 | 插件 manifest 字段、`contractVersion`、14 个槽位契约、插件 SDK 公共 API（Java/Python/TS）、`PLUGENTO_CONFIG_<key>` 注入与 `PLUGENTO_ARTIFACT_DIR` 约定、信任等级语义 | [extensions-and-slots.md](../extensions/extensions-and-slots.md)、`docs/plugin-development.md` |
| 数据模型与迁移 | 表/列/索引语义、状态机枚举值、迁移文件名规则（`V<14位时间戳>__desc.sql`）与逐 RC 升级策略；迁移只增不改，删除/重命名列走弃用窗口 | [data-model.md](../architecture/data-model.md)、[ADR-0063](../adr/ADR-0063-multi-database-and-rc-migration-archive.md) |
| 配置 | 环境变量名与语义、平台设置白名单 key/类型/范围/默认值（`GET /api/v1/admin/settings` 返回项） | [security-and-config.md](../operations/security-and-config.md) §5、[api.md](api.md) 平台运行设置 |
| 审计 | `@AuditAction` 动作名与审计结构（`audit_logs` 字段、敏感字段脱敏约定、导出格式列集） | [api.md](api.md) §7、[audit-and-tracing.md](../operations/audit-and-tracing.md) |

> 公开分享链接、PAT、出站 Webhook 签名头、企业渠道回调路径/验签约定同样按契约面管理：路径、签名算法、头名称与密钥前缀不可静默变更。

## 3. 变更分类

| 类型 | 示例 | 是否兼容 | 要求 |
| --- | --- | --- | --- |
| 新增可选请求字段（缺省保持旧行为） | `GET /sessions?page=&size=` 新增强过滤参数；`POST /runs` 新增可选 `mentions` | 兼容 | 同一提交更新 `spec/` 与测试；旧客户端不传时行为不变 |
| 新增响应字段 | `SessionView` 新增 `branchStatus` | 兼容 | 客户端必须忽略未知字段；文档补充字段说明 |
| 新增端点 / 可选 SSE 事件 / 新增可选查询参数 | 新增 `POST /sessions/{id}/fork` | 兼容 | 写接口需 `@AuditAction` 与测试 |
| 新增平台设置 key（默认关闭 / 不改变旧行为） | `tools.progressive`、`intent.clarify` | 兼容 | 同步 `PlatformSettingsService` 白名单、`GET /admin/settings`、规格与默认值 |
| 新增数据库列/表/索引（可空或带默认） | `ALTER TABLE ... ADD COLUMN ... NULL` | 兼容 | 迁移只增不改；旧代码可忽略新列 |
| 新增环境变量 | `PLUGENTO_KNOWLEDGE_RERANK_URL` | 兼容 | 同步 `application.yml`、`.env.example`、`security-and-config.md` |
| 修改已有字段含义/类型、重命名或删除字段/端点/事件 | 把 `status` 枚举值改名；删除 `messages` 字段 | **破坏性** | 需新 ADR + 弃用窗口 + 兼容层/迁移；禁止静默修改 |
| 修改默认值导致行为变化 | 默认开启某可选模块；`PageQuery` 默认 size 变化 | **破坏性** | 同上；新增能力默认保持关闭/旧行为 |
| 修改权限边界 | 原本 401 改 403；非成员从 404 改 200 | **破坏性** | 同上；安全收紧需在 ADR 说明影响与迁移 |
| 删除/重命名数据库列或表 | 直接丢弃旧列 | **破坏性** | 先新增列/双写，旧列走弃用窗口后再于 major/minor+ADR 删除 |
| 修改插件 manifest 必填项或槽位契约 | 更换 `contractVersion` 语义、删除槽位方法 | **破坏性** | 同上；旧插件/旧插件包需能加载或明确拒绝并提示 |

判定不确定时按「破坏性」处理（保守原则）；PR 描述中写明变更分类与对应 ADR 编号。

## 4. 弃用流程（破坏性变更）

### 4.1 声明与 ADR

1. 在 `spec/adr/` 新增 ADR（或使用已有决策 ADR 的兼容章节），写清：被弃用的契约面、替代方案、兼容窗口起止版本、数据/迁移方案、回滚策略、安全或数据正确性理由（如适用）。
2. 在对应规格中按统一格式标注：

   ```text
   Deprecated since 0.0.x，替代方案：<新字段/端点/事件/设置>，计划移除版本：0.2.0
   ```

   - 位置：受影响的 `spec/api/api.md` 接口行（或 `security-and-config.md` 环境变量行 / `extensions-and-slots.md` manifest 字段 / `data-model.md` 列注释）；
   - 同一变更若跨多个文档，每处都标注并指向同一 ADR。
3. 在发布说明（Release Notes / 发布 PR 正文）中单列「弃用与兼容」小节，写明迁移步骤和示例。

### 4.2 兼容窗口

- `0.0.1` 正式版之后，破坏性变更**至少保留一个 minor 版本的弃用窗口**：例如在 `0.0.x` 标注弃用，最早可在 `0.2.0` 移除（窗口至少跨一个 minor 发布周期；若首个弃用版本是 `0.1.0`，则最早 `0.2.0` 移除）。
- 窗口内旧字段/端点/事件/设置/表列必须保持可用，允许内部转调新实现（旧入口写适配层转发到新逻辑并返回旧形状）。
- API 过渡期可以在响应中保留旧字段，不要求新增专用响应头；但建议在 `spec/api/api.md` 与管理员文档中说明旧字段的读取方式。
- 安全漏洞或数据正确性紧急修复需要缩短窗口时，必须在 ADR 与发布说明中写明理由、影响范围、替代迁移路径与备份要求；仍不得「静默删除」。

### 4.3 实现约定

| 契约面 | 窗口内兼容做法 | 移除时同步更新 |
| --- | --- | --- |
| REST 字段/端点 | 新端点/新字段上线；旧入口保留并内部转发；旧字段可继续返回（必要时由新字段派生） | `api.md`、`openapi.yaml`、DTO、测试（保留旧断言在移除提交中替换）、发布说明 |
| SSE 事件 | 旧事件名在窗口内继续发出（可与新事件同时发出或提供兼容字段）；前端/CLI/文档优先消费新事件 | `api.md` SSE 事件表、前端与 CLI、集成测试 |
| 平台设置 key | 白名单保留旧 key；读取旧 key 映射为新 key 语义；`GET /admin/settings` 保留返回并在规格标注弃用 | `PlatformSettingsService`、`api.md`、`security-and-config.md` §5.8、`SettingsIntegrationTest` |
| 环境变量 | 旧变量名保持生效（内部映射新变量）；日志启动提示新变量名 | `application.yml`、`.env.example`、`security-and-config.md`、部署 runbook |
| 数据库列/表 | 先加新列/新表并双写或回填，旧列保留只读或可空；迁移只增（先不改旧列语义）；清理迁移必须新增且经备份/兼容检查 | `data-model.md`、迁移文件、回填脚本、升级 runbook、`MigrationVersionFormatTest` |
| 插件 manifest / SDK | 旧字段/方法保留并标注 deprecated（Java `@Deprecated`、TS JSDoc `@deprecated`、Python docstring），新字段默认缺省兼容旧插件 | `extensions-and-slots.md`、三套 SDK、SDK 测试、示例插件 |
| 审计动作名 | 旧动作名保留；新动作以新名写入，必要时对旧动作名别名查询；导出列结构不变 | `api.md` §7 动作清单、`AuditExportIntegrationTest` |

### 4.4 移除条件（清单）

移除前必须全部满足：

- [ ] 兼容窗口已满（至少一个 minor 版本），且发布说明已提前公告；
- [ ] 新 ADR 或原 ADR 的移除记录已更新，规格中的 `Deprecated since ...` 标注改为移除说明或在变更公告中指向迁移文档；
- [ ] `spec/`（api / data-model / security-and-config / extensions 等）与 `openapi.yaml` 同提交更新；
- [ ] 兼容层、旧字段、旧设置 key、旧环境变量、旧列/表与对应测试同步清理，新增/更新测试覆盖新契约；
- [ ] 数据库迁移只增、具备备份与回滚检查（见 [upgrade-backup-restore-runbook.md](../operations/upgrade-backup-restore-runbook.md)）；
- [ ] 发布说明列出移除项、影响范围、迁移步骤与已知不兼容点；
- [ ] 安全回归清单（[security-and-config.md](../operations/security-and-config.md) §6.1）中受影响项复核通过。

## 5. 版本号与发布规则（0.0.1 之后）

版本号语义按 `MAJOR.MINOR.PATCH`：

| 变更类型 | 版本位 | 示例 | 说明 |
| --- | --- | --- | --- |
| 兼容修复、文档、无行为变化的内部调整 | PATCH | `0.0.1` → `0.0.2` | 只含兼容修复与安全补丁；不得含破坏性变更 |
| 兼容新功能、新可选字段/端点/事件/设置、兼容弃用 | MINOR | `0.0.1` → `0.1.0` | 可含兼容新功能与弃用标注；破坏性变更至少提升到 MINOR 并附 ADR、弃用记录与迁移说明 |
| 对外契约稳定承诺 | MAJOR | `0.x.y` → `1.0.0` | 达到稳定承诺前不承诺跨 major 兼容；`1.0.0` 后才可按 SemVer 语义做 major 破坏性升级 |
| 破坏性变更 | MINOR（0.x 阶段）或 MAJOR（1.x 起） | 弃用窗口结束后移除 | 必须具备 ADR + 弃用窗口记录 + 迁移说明；未走 ADR/弃用流程的 PR 不予合并 |

- 版本号同步位置与发版操作以 [release-checklist-0.0.1.md](../operations/release-checklist-0.0.1.md) 与 [testing-and-delivery.md](../operations/testing-and-delivery.md) §5.1 为准。
- 预发布版本按 `0.0.1-rc.N` 迭代并在 Release 中标注；RC 版本间仍建议尽量遵循兼容原则，但不承诺对外长期稳定，`0.0.1` 正式版起才冻结。
- 单个版本一个主题一个 PR；破坏性变更 PR 标题或描述中必须写明 `BREAKING CHANGE` 与 ADR 链接。

## 6. 实验性功能

- 默认关闭并标注实验性的功能（当前包括 `features.intent`、`features.code-sandbox` 及其子开关 `intent.clarify`/`intent.shadow`/`intent.fastPath`/`intent.embeddingRoute`、`knowledge.queryRewrite`、`knowledge.rerank`）**可在 minor 版本调整行为**，但必须：
  1. 在规格与发布说明明确标注「实验性/可能调整」；
  2. 不得影响未开启该功能的环境（关闭时零行为变化）；
  3. 其对外接口形态（`/api/v1/**`、SSE、设置 key 等）仍遵循本政策的兼容/弃用规则；仅内部行为与提示词细节可调整。
- 实验性功能转为稳定时，在规格中移除实验性标注并在发布说明公告；稳定后按本政策完整约束。
- 默认开启的稳定功能（如 `features.observability`）若改为默认关闭或调整默认行为，属于破坏性变更，需 ADR + 弃用流程。

## 7. 当前弃用台账

| 项 | 位置 | 状态 | 说明 |
| --- | --- | --- | --- |
| `intent.minConfidence` | 平台设置 | 0.0.1 前已移除（不在 0.0.1 冻结面） | 随意图信号层 v1 前置分类路径废弃并移出白名单，历史 `workspace_settings` 行不再读取；0.0.1 起无此 key |
| `refresh_tokens` 表 / JWT `/api/v1/auth/refresh` / `PLUGENTO_AUTH_SECRET` | 认证 | 0.0.1 前已移除（不在 0.0.1 冻结面） | 已由不透明会话 Cookie（ADR-0017）取代；`/api/v1/auth/refresh` 返回 401；新安装不再创建 `refresh_tokens` |
| 0.0.1 正式版之后新增 | — | 暂无 | 发生弃用时在此登记：发布日期、弃用版本、计划移除版本、替代方案、对应 ADR |

## 8. PR 自查（契约变更）

- [ ] 本次变更是否触及 §2 冻结面？若否，可直接走兼容流程。
- [ ] 属于 §3 哪一行？破坏性变更是否已新增 ADR 并在对应规格用统一格式标注 `Deprecated since ...`？
- [ ] 旧契约在兼容窗口内是否仍可用？兼容层/映射/双写测试是否到位？
- [ ] `spec/api/api.md`、`openapi.yaml`、`security-and-config.md`、`data-model.md`、`extensions-and-slots.md` 是否同提交更新？
- [ ] 发布说明是否包含「兼容性/弃用/迁移」说明？
- [ ] 涉及迁移/回滚时，是否更新升级 runbook 与恢复演练清单？

## 9. 参考

- [ADR-0067 · 0.0.1 对外契约冻结与弃用政策](../adr/ADR-0067-contract-freeze-and-deprecation-policy.md)
- [ADR-0063 · 多数据库方言支持与按 RC 归档迁移](../adr/ADR-0063-multi-database-and-rc-migration-archive.md)
- [api.md](api.md) §9 契约冻结与弃用政策
- [testing-and-delivery.md](../operations/testing-and-delivery.md) §5 版本与发布、§5.1 0.0.1 正式版发布检查表
- [release-checklist-0.0.1.md](../operations/release-checklist-0.0.1.md)

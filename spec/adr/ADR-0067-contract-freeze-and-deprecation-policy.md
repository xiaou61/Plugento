# ADR-0067 · 0.0.1 对外契约冻结与弃用政策

- 状态：Accepted（2026-12-29 落地，目标版本 `0.0.1-rc.5` / `0.0.1`）
- 日期：2026-12-29
- 相关：[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[extensions](../extensions/extensions-and-slots.md)、[ADR-0063](ADR-0063-multi-database-and-rc-migration-archive.md)

## 背景

`0.0.1` 正式版之后，外部集成方、插件开发者与实施团队会依赖 Plugento 的接口、SDK、配置与数据模型。rc.1–rc.4 期间接口和表结构随功能快速演进；进入 rc.5 后需要明确哪些属于对外契约、如何做兼容变更、如何弃用以及何时允许破坏性变更，避免正式版后出现无提示的 breaking change。

## 决策

### 1. 0.0.1 冻结的对外契约面

以下内容自 `0.0.1` 起视为对外契约，修改需遵循本 ADR 的兼容/弃用流程：

1. **REST API `/api/v1/**`**：路径、HTTP 方法、请求/响应字段名与类型、错误体 `{error}`、统一分页 `PageResult{items,total,page,size}` 与 `PageQuery` 默认值（1/10，size ≤100）、认证与权限语义（401/403/404 边界）。
2. **SSE 事件**：Run SSE 事件名与 payload（`run.started`、`message.delta`、`message.done`、`thought.delta`、`plan.updated`、`tool.started`、`tool.finished`、`notice`、`confirmation.required`、`artifact.created`、`error`、`run.finished` 等）、会话级 SSE 与知识库问答 SSE 的事件名与结构；只允许新增可选事件/字段。
3. **MCP 端点**：`POST /api/v1/mcp` JSON-RPC 方法、工具名/参数/返回文本约定与访问令牌前缀 `pkb_`。
4. **插件与扩展**：插件 manifest 字段、`contractVersion`、槽位契约（14 个槽位）、插件 SDK 公共 API（Java / Python / TS）、`PLUGENTO_CONFIG_<key>` 注入与 `PLUGENTO_ARTIFACT_DIR` 约定、信任等级语义。
5. **数据模型与迁移**：表/列/索引语义、状态机枚举值、迁移文件名规则与逐 RC 升级策略（ADR-0063）；迁移只增不改，删除/重命名列需走弃用窗口。
6. **配置**：环境变量名与语义、平台设置白名单 key/类型/范围/默认值（`GET /api/v1/admin/settings` 返回项）。
7. **审计**：`@AuditAction` 动作名与审计结构（`audit_logs` 字段与脱敏约定）。

不冻结（内部实现）：模块内部 Java 包/类、前端内部组件与样式 token、`spec/` 文档措辞、Go 网关内部实现细节、默认关闭的实验性功能内部行为（但对外接口形态仍应遵循本政策）。

### 2. 兼容变更与破坏性变更判定

| 变更类型 | 判定 | 要求 |
| --- | --- | --- |
| 新增可选请求字段（缺省保持旧行为）、新增响应字段、新增端点、新增可选 SSE 事件、新增平台设置 key（默认关闭/不改变旧行为）、新增数据库列/表/索引 | 兼容 | 同一提交更新 `spec/` 与测试 |
| 修改已有字段含义/类型、重命名或删除字段/端点/事件、修改默认值导致行为变化、修改权限边界、删除/重命名数据库列、修改插件 manifest 必填项或槽位契约 | 破坏性 | 需新 ADR + 弃用窗口 + 迁移/兼容层；禁止静默修改 |

### 3. 弃用政策

- **标注**：弃用项先在 `spec/api/api.md`（或对应规格）标注「Deprecated since 0.0.x，替代方案 X，计划移除版本 Y」，并在发布说明中列出；API 响应可在过渡期保留旧字段，不要求新增响应头。
- **兼容窗口**：`0.0.1` 正式版后，破坏性变更至少保留一个 minor 版本的弃用窗口（例如在 `0.0.x` 标注，最早 `0.2.0` 移除；若为安全或数据正确性紧急修复可缩短，但需在 ADR 与发布说明说明理由）。
- **移除条件**：旧字段/端点/表列在窗口内保持可用（可内部转调新实现）；移除时同步更新规格、测试、迁移与发布说明。
- **实验性功能**：默认关闭且标注为实验性的功能（如 `features.intent`、`features.code-sandbox`）可在 minor 版本调整行为，但需在规格与发布说明明确标注，且不得影响未开启该功能的环境。

### 4. 版本与发布规则（0.0.1 之后）

- 版本号继续遵循 `0.0.x` / `0.x.0` 语义：补丁版本只含兼容修复；minor 版本可含兼容新功能；破坏性变更至少提升 minor 并附 ADR、弃用记录与迁移说明；`1.0.0` 表示对外契约达到稳定承诺。
- 每个版本发布前按 [testing-and-delivery.md](../operations/testing-and-delivery.md) 的「0.0.1 正式版发布检查表」执行：版本号 bump（`backend/pom.xml`、前端 `package.json`、文档头与根 README）、迁移归档（ADR-0063）、语义图全量核对与 HTML 重生成、CI 五 job 全绿、发布说明、附件构建与 SHA256、GitHub Release、文档站部署。
- 破坏性变更未走 ADR/弃用流程的 PR 不予合并。

## 后果

- 正面：外部集成方和插件开发者有稳定的契约边界与迁移预期；兼容变更可以快速迭代，破坏性变更必须显式决策与公告；发布检查表固定了 0.0.1 收口动作。
- 代价：破坏性清理需要额外兼容窗口与迁移成本；`spec/` 需要持续维护弃用标注与契约清单。
- 约束：实验性功能默认关闭；内部实现不承诺兼容；契约变更必须与 `spec/` 同提交。

## 备选方案与否决原因

- 不设冻结清单、按需修改：正式版后外部集成方无法判断兼容性，容易造成隐式破坏。
- 所有变更都要求大版本升级：迭代成本过高，不符合 0.0.x 阶段节奏；改为兼容变更直接走、破坏性变更走弃用窗口 + ADR。

## 参考

- [ADR-0063 多数据库与 RC 迁移归档](ADR-0063-multi-database-and-rc-migration-archive.md)
- [api.md](../api/api.md)
- [testing-and-delivery.md](../operations/testing-and-delivery.md)

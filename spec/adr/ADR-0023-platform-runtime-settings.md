# ADR-0023 · 平台运行设置（管理台可配开关与参数）

- 状态：Accepted
- 日期：2026-12-22
- 相关：[api/api.md](../api/api.md)、[architecture/overview.md](../architecture/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0011](ADR-0011-agent-execution-port-and-module-registry.md)

## 背景

rc.2 新增的知识库/记忆与企业微信渠道模块用 `@ConditionalOnProperty`（`PLUGENTO_KNOWLEDGE_ENABLED`、`PLUGENTO_WECOM_CHANNEL_ENABLED`）在启动时决定 Bean 是否存在，检索/摘要/限流/确认超时等参数则写死在代码或环境变量里；管理员改开关或参数必须改环境变量并重启，且启动开关无法按工作区控制。需要把业务开关与运行参数收进管理台，同时保留部署级基础设施项由环境变量控制。

## 决策

1. **复用 `workspace_settings` 表**：按 `(workspace_id, setting_key)` 存标量 JSON 值，不新建表、不做进程内缓存（每次按工作区直读，配置行很少，保证多实例即时一致）。
2. **白名单设置定义**：`plugento-kernel-api` 新增 `PlatformSettingsApi`（`isFeatureEnabled/getBoolean/getInt/getSettings/updateSettings/resetSettings` 与分组视图 DTO）；`plugento-kernel` 的 `PlatformSettingsService` 在代码中维护 key、类型（bool/int）、范围、默认值、分组与中文说明。默认值按「环境变量（Spring 属性）> 代码默认」解析；当前值按「管理端覆盖 > 环境变量默认 > 代码默认」解析。写入校验类型/范围/交叉字段（`chunkOverlap < chunkMaxChars`、`keepRecent < summaryThreshold`），非法返回 400 且不部分写入；值等于默认值时删除覆盖行。
3. **管理接口与审计**：`GET/PUT /api/v1/admin/settings`、`POST /api/v1/admin/settings/reset`（仅 ADMIN），写接口带 `@AuditAction("settings.update")`，服务层通过 `AuditChanges` 记录 before/after；机密（Embedding Key、企业微信回调 Token/EncodingAESKey、SSO secret）不进通用设置，仍在各模块配置中加密保存。
4. **运行时模块开关**：知识库/记忆与企业微信渠道模块的 Bean、Mapper、`PlatformModule` 改为常驻装配，去掉 `@ConditionalOnProperty`；`ModuleDescriptor` 增加可选 `featureKey`（`features.knowledge`、`features.wecom-channel`）。`GET /api/v1/capabilities` 按当前工作区开关过滤（`ModuleCatalog.viewFor(workspaceId)`）；对应 Controller 入口检查开关，关闭时统一 404；`ContextAugmenter` 跳过注入；企业微信回调与通知停止处理；过期确认扫描仍清理存量确认单但不外发通知；关闭不删除数据，重新打开无需重启。
5. **参数接入**：知识库检索/注入/分块/文档上限、记忆摘要阈值/保留条数/注入上限/自动摘要、Webhook 每分钟限流、企业微信确认超时均改为按工作区读设置；`PLUGENTO_*` 环境变量仅保留为默认值或部署级项（如知识文档目录、过期扫描间隔）。Agent 级知识库绑定存 `agent_profiles.knowledge_base_keys_json`（`NULL`=全部启用、`[]`=不使用、数组=指定），知识检索按当前 Agent 过滤；Webhook 触发器可用 `webhook_triggers.rate_limit_per_minute` 覆盖平台默认限流（`NULL`=跟随平台设置、0=关闭、0~600）。
6. **边界**：外部 Agent 底座、模型路由网关、MCP 网关仍由部署级环境变量控制 Bean/独立进程装配（管理端不提供运行时开关）；管理端「系统设置」页展示 `featureKey` 对应的两个模块开关与全部运行参数。

## 后果

- 正面：开关与参数可在管理台修改并即时生效，无需重启；按工作区隔离；多实例一致性由直读数据库保证；审计可追溯每次修改；关闭开关可安全停用并保留数据。
- 代价：知识库/记忆与企业微信渠道 Bean 始终装配（启动时注册 Mapper 与定时扫描，空表时开销很小）；每次 Run/回调读取设置会多几次小查询；环境变量语义从「启动开关」变为「默认值」，需在文档与 `.env.example` 中注明。
- 约束：新增可配参数必须先加入白名单定义，不能存任意 key；跨字段约束写入时校验；密钥类配置不能放入通用设置。

## 备选方案与否决原因

- **新建 `platform_settings` 表**：需要额外迁移与表归属，现有 `workspace_settings` 结构已满足且按工作区预留，否决。
- **继续用环境变量/配置文件**：需要重启且无法按工作区控制，否决。
- **引入配置中心（Spring Cloud Config 等）**：对当前单体 + 少量参数过重，且缺少管理端中文表单与审计，否决。

## 参考

- [spec/architecture/data-model.md](../architecture/data-model.md)（`workspace_settings`）
- [spec/api/api.md](../api/api.md)（平台设置接口与 key 清单）
- [spec/frontend/ux.md](../frontend/ux.md)（系统设置页）

# ADR-0031 · 插件运行隔离可配置与槽位绑定按工作区生效

- 状态：Accepted（取代 ADR-0018 中「槽位绑定全局生效且重启恢复默认」的边界说明；补充 ADR-0008 配置注入的隔离语义）
- 日期：2026-12-23
- 相关：[extensions/extensions-and-slots.md](../extensions/extensions-and-slots.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0018](ADR-0018-slot-binding-page-scope-groups.md)、[ADR-0008](ADR-0008-extension-config-env-injection.md)

## 背景

扩展配置按 `extension_installations`（`workspace_id + extension_id`）保存，但原实现的 `ExtensionConfigResolver` 把所有工作区的启用配置合并后按最近更新取值，`McpToolProvider` 也只有一个全局会话；多工作区下 A 工作区调用插件实际可能注入 B 工作区的配置和密钥。槽位绑定同样只有全局内存态 `SlotRegistry`，按 workspace 落库但不回读、重启恢复默认。OCR 审查将两项标记为跨工作区隔离问题。

## 决策

1. **插件级运行隔离配置**：每个插件在管理端「插件管理 → 插件设置」中可选择 `WORKSPACE`（按工作区隔离，默认）或 `GLOBAL`（全局共享），存储在 `extension_runtime_settings`（按 `extension_id` 全局唯一），修改接口 `PUT /api/v1/extensions/{extensionId}/runtime-isolation`，审计 `extension.runtime-isolation`。
2. **配置与隔离语义一致**：`WORKSPACE` 模式读取该工作区安装的 `extension_configs`；`GLOBAL` 模式只读写 `extension_global_configs` 一份全局配置，与工作区无关。`ExtensionConfigProvider` 提供 `configEnv(extensionId, workspaceId)` 与 `workspaceIsolated(extensionId)`；无工作区上下文时只返回 manifest 默认值，避免工具元数据探测带入任意工作区密钥。
3. **插件会话按隔离维度分区**：`McpToolProvider` 维护 `(workspaceId)` 会话池（全局模式归并为 key `0`），`invoke(toolName,args,ToolInvocationContext)` 取上下文工作区；`ToolProvider.listTools(Long workspaceId)` 与 `ToolRegistry` 透传工作区。保存配置、切换隔离模式、停用/卸载时通过 `resetProvider` 关闭对应插件的全部旧会话。
4. **槽位绑定按工作区生效并持久化**：`SlotRegistry` 增加工作区覆盖表（未绑定时回落全局默认实现），`SlotAdminApi.list(workspaceId)` / `get(..., workspaceId)` 按工作区解析；`SlotAdminService.bind` 先写库并在事务 afterCommit 后更新内存；启动时 `SlotBindingLoader` 读取 `capability_bindings` 恢复工作区绑定。

## 后果

- 正面：多工作区下插件配置/密钥不再串用；需要共享无状态插件时可显式选择 `GLOBAL` 减少进程数；槽位切换只影响目标工作区且重启不丢失。
- 代价：`WORKSPACE` 模式按工作区数量增加插件子进程/连接，需依赖懒启动与后续空闲回收；新增数据库迁移 `V20261223120000__extension_runtime_isolation.sql`；`ExtensionView`/`SlotAdminApi` 契约变更。
- 约束：`GLOBAL` 模式下各工作区原有配置保留但不生效，切回 `WORKSPACE` 可恢复；工具元数据在无工作区上下文时不能读取工作区密钥。

## 备选方案与否决原因

- 全部插件一律按工作区隔离：实现简单但无配置、无状态的插件会被重复拉起，资源开销大；改为插件级可配置。
- 继续全局共享并在保存配置时拒绝多工作区不同配置：不能解决已有数据与跨工作区密钥隔离需求，且无法让有状态插件安全的按租户运行，否决。

## 参考

- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/extension/ExtensionConfigResolver.java`
- `backend/plugento-builtin-mcp/src/main/java/io/github/xiaou61/plugento/builtin/mcp/McpToolProvider.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/slot/SlotRegistry.java`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/SlotAdminService.java`

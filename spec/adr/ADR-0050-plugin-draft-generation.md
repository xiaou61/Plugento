# ADR-0050 · 插件草稿生成（受控模板 → zip 校验 → 现有安装链路）

- 状态：Accepted（2026-12-28 落地，目标版本 `0.0.1-rc.4`）
- 日期：2026-12-28
- 相关：[extensions/extensions-and-slots.md](../extensions/extensions-and-slots.md)、[api/api.md](../api/api.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0019](ADR-0019-plugin-page-tool-plugins-only.md)

## 背景

R4-13 目标是在不热改宿主的前提下，让实施人员用受控模板快速产出 MCP 工具插件草稿并走现有安装/确认/审计链路。首期不做 LLM 代码生成与远程插件市场。

## 决策

1. 在 kernel-api 增加 `PluginDraftApi`（`DraftInput`/`DraftPreview`），实现 `PluginDraftService` 位于 `plugento-app` 安装装配层，复用 `ExtensionManager` 与 `ExtensionInstallApi.installZip`。
2. 生成器只接受受控输入：插件 id/名称/版本/可信等级（community 或 verified）、工具名/说明、JSON Schema 入参（须 `type=object`）、返回文本模板（支持 `{字段}` 占位符）与只读标记；生成 `plugin.json`、自包含 Python MCP stdio `server.py`（仅标准库 + 模板替换）与 `README.md` 三个文件并打包 zip。
3. 提供 `POST /api/v1/extensions/drafts/preview`（返回 manifest 与 server.py 文本供人工检查）和 `POST /api/v1/extensions/drafts/install`（生成 zip 并调用 `installZip`，走同一套清单校验、版本归档、工具注册与 `@AuditAction` 审计）；拒绝已存在的插件 id 与非法 schema/工具名。
4. 默认可信等级 community（所有工具经人工确认）；生成内容不执行任意用户代码，不自动修改宿主代码或数据库结构。

## 后果

- 正面：实施人员可在管理端快速生成、预览、安装简单工具插件；安全边界与手工 zip 安装一致（≤20MB、zip-slip 防护、清单校验、版本回滚）。
- 代价：模板仅支持单个“模板渲染型”只读/写工具，不能生成复杂业务逻辑；草稿仍需人工审阅 `server.py` 后再启用。

## 参考

- 实现：`backend/plugento-kernel-api/.../PluginDraftApi.java`、`backend/plugento-app/.../PluginDraftService.java`、`backend/plugento-web/.../PluginDraftController.java`、`frontend/apps/admin/src/features/extensions/ExtensionsPage.tsx`
- 测试：`PluginDraftIntegrationTest`

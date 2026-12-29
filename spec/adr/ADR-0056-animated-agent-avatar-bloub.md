# ADR-0056 · Agent 动效头像（Bloub WebGL 2，外观可配置）

- 状态：Accepted（2026-12-28 落地：外观按 Agent 可配置并持久化；2026-12-29 修订：全部展示位改为动效头像，上下文丢失不再永久降级）
- 日期：2026-12-28
- 相关：[frontend/ux.md](../frontend/ux.md)、[agents-and-skills.md](../agents/agents-and-skills.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)、[ADR-0053](ADR-0053-workbench-white-blue-and-theme-customization.md)

## 背景

Agent 原先只有静态 `icon`（上传图片或 emoji，`AgentIcon` 渲染），没有运行状态。开源组件库 [Bloub](https://github.com/meowsora/bloub)（MIT，v3.0）提供 WebGL 2 实时渲染的 Agent 动效头像，内置 `idle / listen / think / work / speak / sleep` 状态，外观可按形状、颜色、材质、表情配置。先做单实例验证风格，再把外观做成每个 Agent 可配置。

## 决策

1. **封装在 `@plugento/ui` 子路径 `@plugento/ui/avatar`**：新增 `AnimatedAgentAvatar`（业务应用仍只从 `@plugento/ui` 系列导入）。`state` 只暴露 `idle / think / work / speak`；`avatar` 传外观配置（`shape / color / material / expression`），`size` 默认 40；子路径同时导出白名单常量、`DEFAULT_AGENT_AVATAR`（circle / blue / flat / natural）与 `resolveAgentAvatarLook`（缺失或非法字段回退默认），供管理端选择器复用。
2. **重依赖懒加载**：Bloub 画布（`BloubAvatarCanvas`）只经 `React.lazy` 动态加载，不进入首屏 JS；子路径导出沿用 `@plugento/ui/markdown` 的既有做法。管理端因向导预览也会懒加载出同一分包（约 33 KB gzip），管理端含懒加载合计预算相应上调到 1100 KB（首屏预算不变）。
3. **必须降级**：`onRenderStatus` 为 `unavailable` / `error`（无 WebGL 2、渲染错误）、分包加载失败或渲染异常（错误边界）、`prefers-reduced-motion: reduce` 时退回静态 `AgentIcon`（同 `icon` / `size`）；`lost`（上下文丢失）由 Bloub 自动恢复（恢复后重新 `ready`），不永久降级。
4. **外观持久化到 Agent**：`agent_profiles` 新增 `avatar_style_json`（JSON，NULL=默认外观，迁移 `V20261228200000__agent_avatar_style.sql`）；`AgentProfileView` / `AgentProfileInput` / `AgentCatalogItem` 增加 `avatar{shape,color,material,expression}`。保存时白名单校验（与 `avatarPresets.ts` 一致）、缺省字段补默认、非法值 400；PATCH 不传 `avatar` 保持原值，传对象整体替换；读取时 NULL 或脏数据回退默认外观。
5. **管理端配置**：Agent 向导「基本信息」新增「动效头像外观」字段（`AgentAvatarStyleField`：形状 / 颜色 / 材质 / 表情下拉 + 64px 实时预览 + 恢复默认），随表单保存；Agent 市场卡片、模板卡片与向导确认摘要同样以 `AnimatedAgentAvatar` 展示（Agent 卡片取 `avatar`，模板用默认外观）。
6. **全部展示位改用动效头像（2026-12-29 修订）**：工作台聊天页顶栏 40px（状态映射：空闲 `idle`、工具执行中 `work`、流式输出 `speak`、其余忙态 `think`，外观取当前 Agent 的 `avatar`）、聊天页空态 44px（idle，同样取当前 Agent 的 `avatar`）、侧栏 Agent 列表 26px（取该 Agent 的 `avatar`）与「其他对话」「共享给我的」分组 26px（非单 Agent，前者默认外观、后者固定 cloud/purple/smile 外观区分）；管理端 Agent 市场卡片 36px（取 `avatar`）、模板卡片 36px（默认外观）、向导确认摘要 44px（取表单 `avatar`）、外部运行底座列表 30px（默认外观）。`AgentIcon` 仅作为 `icon` 的静态降级回退保留。
7. **共享 WebGL 2 上下文**：Bloub 3.0 的 `connectDevice` 默认全页共享一个离屏 WebGL 2 上下文（`OffscreenCanvas` + 各头像画布 `bitmaprenderer` 接收 `ImageBitmap`），仅在不支持 OffscreenCanvas 位图传输的浏览器才退回每画布独立上下文；视图外与隐藏标签页的实例由 Bloub 的 `IntersectionObserver` / `visibilitychange` 自动暂停。因此列表多实例不会耗尽浏览器 WebGL 上下文，本 ADR 不自行维护渲染池。

## 后果

- 正面：所有 Agent 展示位统一为动效头像，外观与 Agent 配置一致；全页共享单个 WebGL 2 上下文、视口外暂停，多实例开销可控；不可用环境自动回退，不影响现有功能。
- 代价：新增前端依赖 `@meowsora/bloub-react`（含 core）并在工作台/管理端各产生一个懒加载 chunk；`pnpm-workspace.yaml` 为新发布包加入 `minimumReleaseAgeExclude`；管理端合计预算上调 100 KB（1000 → 1100 KB）；新增一列迁移。
- 约束：Bloub 是较新的个人开源项目，业务代码不得直接引用其类型/模块，只经 `AnimatedAgentAvatar` 与 `@plugento/ui/avatar` 的导出；升级依赖后需回归降级路径；白名单在三处保持同步（Bloub 预设、`AgentProfileService`、`avatarPresets.ts`）。

## 备选方案与否决原因

- 直接替换所有 `AgentIcon`（2026-12-28 暂缓、2026-12-29 采纳）：最初担心侧栏 26px 看不清、多实例耗尽 WebGL 上下文；实测 Bloub 3.0 全页共享单一上下文且视口外自动暂停，26px 与 36px 可辨认，故全部展示位替换。
- 自己写 CSS/SVG 动效：可控但表现力弱；先用成熟开源方案验证风格，不行再退回轻量自绘。
- 每个 Agent 自由输入形状/颜色值（含自定义 hex）：需要额外校验与取色器，先用 Bloub 预设白名单覆盖常用外观，后续需要再扩展。
- 管理端不做实时预览：选形状/材质/表情只能盲选，配置体验差，因此接受管理端分包与预算上调。

## 参考

- 实现：`frontend/packages/ui/src/AnimatedAgentAvatar.tsx`、`avatarPresets.ts`、`BloubAvatarCanvas.tsx`、`packages/ui/package.json`（`./avatar` 导出）、`packages/ui/styles/base.css`、`frontend/packages/core/src/types.ts`（`AgentAvatarStyle`）、`apps/admin/src/features/agents/AgentAvatarStyleField.tsx`、`AgentWizardDrawer.tsx`、`AgentsPage.tsx`、`apps/admin/src/features/external/ExternalPage.tsx`、`apps/web/src/features/chat/ChatHeader.tsx`、`MessageList.tsx`、`chat.css`、`apps/web/src/features/sessions/SessionSidebar.tsx`、`apps/web/src/App.tsx`、`backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/AgentProfileService.java`、`backend/plugento-app/src/main/resources/db/migration/V20261228200000__agent_avatar_style.sql`
- 测试：`packages/ui/src/AnimatedAgentAvatar.test.tsx`、`BloubAvatarCanvas.test.tsx`、`backend/plugento-app/src/test/java/io/github/xiaou61/plugento/AdminApiIntegrationTest.java`

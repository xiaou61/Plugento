# ADR-0059 · 大厂设计规范落地：工作台 Fluent 2 模式 + 管理端 Carbon 表格模式

- 状态：Accepted（2026-12-28 落地；保留 ADR-0053 的白蓝默认、暖白预设与强调色定制，细化其字体、层级与操作布局）
- 日期：2026-12-28
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)、[ADR-0053](ADR-0053-workbench-white-blue-and-theme-customization.md)

## 背景

用户反馈工作台"平平无奇"：不是配色问题，而是所有元素视觉分量相同。对照代码确认了五个原因：

1. **字体没有性格也没有层级**：`theme.tsx` / `base.css` 把 `'Inter'` 写在第一位但项目从未加载 Inter 字体文件，Windows 上实际渲染微软雅黑；全站只有 12/14/16 三档字号，标题 14px 加粗。
2. **主次被抹平**：顶栏十来个操作全是同权重 ghost 文字按钮（清空上下文、压缩上下文、创建分支、成员、在线、分享、记忆、刷新纪要、办公/编码、就绪），"新会话"是白底描边；破坏性的"清空上下文"与"分享"视觉相同。
3. **颜色没有分工**：画布 `#fff` 与侧栏 `#f5f7fb` 几乎无差，所有面板靠同一根 1px 边框；蓝色同时用于主按钮、选中底、标签、边框、焦点环、头像。
4. **首屏空态是死的**：黑底 P + 一句话占满整屏，没有任何可点内容；动效头像只在顶栏出现。
5. **细节不统一**：侧栏黑色 P 与登录页/favicon 蓝渐变 P 不一致；标题写 `Agents` 其余全中文；圆角 4/8/10/14/24 混用。

参考的大厂设计规范：Microsoft Fluent 2（桌面生产力工具：命令栏 + 溢出菜单 + 中性底 + 单一强调色）、IBM Carbon（后台表格、批量操作条、排序筛选）。Apple HIG 与 Material 3 的招牌组件（底部搜索栏、右下角 FAB）是移动端范式，桌面工作台不照搬。

## 决策

1. **字体（@plugento/ui 自托管）**：`@plugento/ui` 直接依赖 `@fontsource/ibm-plex-sans`（400/500/600）、`@fontsource/ibm-plex-mono`（400/500）、`@fontsource/ibm-plex-sans-sc`（400/600），在 `base.css` 顶部 `@import`；字体栈为 `IBM Plex Sans → IBM Plex Sans SC → PingFang SC → HarmonyOS Sans SC → Microsoft YaHei UI → Microsoft YaHei → Segoe UI → system-ui`。新增 `--pl-font-mono`（IBM Plex Mono）用于代码、ID、数字。标题真正拉开：欢迎/空态标题 24px，面板标题 16px，正文 14px，辅助 12px。移除 `'Inter'` 首位。
2. **圆角与表面**：圆角收敛为 `xs 4 / sm 6 / base 8 / lg 12 / xl 24（登录壳）/ pill 999`；工作台只保留两级表面（画布 `--wb-bg` + 侧栏 `--wb-sidebar`），强调色只用于主操作、选中态、焦点；卡片去阴影只留边框，阴影只给悬浮元素（输入卡、弹层）。
3. **工作台按 Fluent 2 重排**（配色仍为白蓝默认 + 暖白预设 + 强调色定制，见 ADR-0053）：
   - **侧栏**：新会话改为实心强调色主按钮；品牌 mark 统一为登录页同款蓝渐变 P；`Agents` 改「智能体」；搜索框带 `⌘K`/`Ctrl+K` 聚焦提示；移除顶部「退出」按钮，用户区改为用户菜单（主题定制 + 退出登录）。
   - **顶栏**：运行状态 Badge 移到标题旁（仍显示"运行中/就绪"）；「分享」保留为可见次操作；分支的「返回主线 / 采纳到主线」保持可见；清空上下文、压缩上下文、创建分支、记忆、刷新纪要收进 `⋯` 菜单（复用 Popover + 按钮列表，不引入 Menu 依赖），清空上下文改用 `Modal.confirm` 确认；办公/编码模式移到输入区。
   - **空态**：动效头像 `AnimatedAgentAvatar`（idle）+ 标题 + 说明 + 4 个可点击开场提示，点击后填入输入框（不自动发送）。
   - **输入区**：上传、@ 改为图标按钮；技能标签、办公/编码、对 Agent/对成员与发送按钮收在同一底部行；常驻提示语改为 Tooltip；发送按钮实心强调色。
4. **管理端按 Carbon DataTable 补**：
   - `apps/admin/src/shared/ui.tsx` 新增 `BulkActionBar`：选中行后出现在表格上方，显示「已选 N 项」+ 批量操作 + 「取消选择」；`PagedTable` 继续透传 `rowSelection`，并默认 `tableAlertRender={false}` 关闭 ProTable 自带批量提示条，避免双条重复。
   - 首批接入成员（批量移除）、Webhook 触发器（批量启用/停用/删除）、定时任务（批量启用/停用/删除），逐项调用现有单条接口并汇总成功/失败数；后续列表页按同一组件接入。
   - 页头只放一个主操作，次要操作收进下拉菜单；列排序依赖后端列表接口支持，本次不启用（避免前端假排序）。
5. **主题定制不变**（ADR-0053）：白蓝（默认）/ 暖白预设 + 自定义强调色，`localStorage` 持久化，首屏内联脚本应用；主题浮层改为在用户菜单内展示（懒加载不变）。

## 后果

- 正面：字体、层级、主次操作与空态有明确规则；工作台首屏不再是一排同权重按钮；管理端有了统一的批量操作模式；所有应用（工作台/管理端/登录页/网关管理）共享同一套 IBM Plex 字体与圆角刻度。
- 代价：工作台首屏 JS gzip 增加约 2 KB（空态开场提示 + 顶栏「⋯」溢出菜单），首屏与入口单 chunk 预算由 480 KB 调到 490 KB（`frontend/scripts/check-bundle-budget.mjs`、`spec/operations/testing-and-delivery.md`）；新增 3 个字体包；构建产物包含 IBM Plex Sans SC 两个权重各约 0.9MB 的 woff2（`font-display: swap`，不进入 JS 首屏预算，浏览器按 unicode-range 只下载用到的子集）；`@fontsource` 全量子集文件会复制进 dist（不影响首屏加载）。
- 约束：工作台颜色继续用 `--wb-*`，全局令牌用 `--pl-*`；业务应用不得直接依赖 `@fontsource/*`；工作台新增操作默认进 `⋯` 菜单，除非是当前场景唯一主操作或破坏性需确认的操作。

## 备选方案与否决原因

- 抄 Apple HIG / Material 3 的招牌组件（底部搜索栏、FAB）：移动端范式，放到桌面工作台与后台管理会违和。
- 只换配色（如再切暖白/换主色）：上一轮已证明换配色不能解决层级与分量问题。
- 引入另一套 UI 框架（shadcn/Tailwind 等）：与 AntD 6 / Ant Design X 形成两套体系，违背 ADR-0003 与 `@plugento/ui` 唯一入口约定。
- 中文也用系统字体、只换拉丁字体：Windows 上中文仍是微软雅黑，气质提升有限，故选 IBM Plex Sans SC。

## 参考

- 实现：`frontend/packages/ui/styles/base.css`、`frontend/packages/ui/src/theme.tsx`、`frontend/packages/ui/src/index.tsx`、`frontend/apps/web/src/layout/workbench.css`、`frontend/apps/web/src/features/sessions/{SessionSidebar.tsx,sessions.css}`、`frontend/apps/web/src/features/chat/{ChatHeader.tsx,Composer.tsx,MessageList.tsx,chat.css}`、`frontend/apps/web/src/shared/theme/UserMenuPanel.tsx`、`frontend/apps/admin/src/shared/{ui.tsx,ui.css}`、管理端成员/Webhook/定时任务页
- 测试：`frontend/apps/web/src/App.test.tsx`、`frontend/apps/web/src/SessionTimeline.test.tsx`

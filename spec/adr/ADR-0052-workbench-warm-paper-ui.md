# ADR-0052 · 工作台视觉改版：暖白纸感 + 墨色极简（Claude / OpenDesign 风格）

- 状态：Superseded by ADR-0053（2026-12-28 默认配色回归白蓝，暖白收为可选主题；布局改版保留）
- 日期：2026-12-28
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)

## 背景

ADR-0003 确立了白蓝简约企业风，但工作台（`apps/web`）在实际使用中暴露出明显问题：侧栏蓝色渐变 Agent 卡片与高饱和「新会话」按钮过重，空态是带边框和阴影的盒子，右侧「产出文件」在空会话时仍占一整列，顶栏一排文字按钮与底部多行控件堆叠，整体显得拥挤、陈旧。用户明确要求换成类似 Claude / OpenDesign 的好看界面，并询问可参考的开源设计。

## 决策

1. **工作台独立采用「暖白纸感 + 墨色极简」视觉**：暖白画布 `#faf9f6`、暖灰侧栏 `#f4f2ed`、暖灰细边框 `#e6e2d8`、墨色正文 `#1f1e1c`、单一陶土色强调 `#c2603f`；不使用毛玻璃、渐变文字或大面积蓝底卡片。管理端、路由网关管理页、登录页仍保持 ADR-0003 的白蓝企业风。
2. **左侧栏去卡片化**：品牌与退出收为一行；「新会话」改为白底细边框按钮；Agent 分组改为扁平行（图标 + 名称 + 对话数 + 悬停操作），当前 Agent 暖灰浅底；会话行缩进展示，当前会话白底轻浮起、陶土色圆点。
3. **顶栏降噪**：会话标题与 Agent 信息两行紧凑展示；上下文/成员/分享/记忆/纪要等操作改为低对比 ghost 文字按钮；办公/编码模式与状态徽标保持可见。
4. **主区去盒子**：空态改为居中品牌 mark + 标题 + 说明，不再使用带边框的 Welcome 卡片；助手消息去掉气泡边框直接排版 Markdown，用户消息使用浅暖灰气泡；工具卡片、澄清卡、确认卡改为低对比暖色。
5. **输入区整合为悬浮输入卡**：`Sender` 与上传、`@`、技能标签、发送目标（对 Agent / 对成员）收进同一张白底圆角卡片，发送按钮为陶土色圆形按钮；技能标签改为胶囊 chip。
6. **右侧产出区按需出现**：仅当会话存在产出文件、交互产物或知识引用时才渲染右侧面板与拖拽分隔条，空态不再占列。
7. **实现边界**：改动限定在 `apps/web` 的 CSS 与少量 JSX 结构，所有覆盖样式作用域收在 `.plugento-web-shell` 内；`@plugento/ui` 的主题 token 与 `base.css` 不动，管理端不受影响；不引入新的前端依赖。

## 后果

- 正面：工作台观感与主流 AI 对话产品（Claude / OpenDesign 等）一致，信息密度下降、空态与空会话更干净；管理端视觉不受影响，回滚只需回退 `apps/web` 样式与结构改动。
- 代价：工作台与管理端视觉语言不再统一（暖白 vs 白蓝）；工作台新增一套以 `--wb-*` 命名的局部 CSS 变量，后续调整需同时维护两套主题。
- 约束：工作台新 UI 变更继续限定在 `.plugento-web-shell` 作用域；若未来要把暖白风格扩展到管理端，需另开 ADR。

## 备选方案与否决原因

- 引入现成开源聊天 UI 组件库（如 assistant-ui / LobeChat / Open WebUI / LibreChat / Cherry Studio 的组件或整站模板）：能快速获得成熟布局，但会引入额外依赖与主题体系，且需要重写现有会话/Run/时间线/扩展插槽接线，改动面过大；本次只借鉴其布局与配色语言，继续基于 `@plugento/ui` 自绘。
- 继续在现有白蓝主题上做局部美化：无法解决渐变卡片、空态盒子与右侧空列占位等结构性问题，用户已明确否决当前观感。

## 参考

- 开源参考（仅设计语言借鉴，未引入依赖）：assistant-ui、LobeChat、Open WebUI、LibreChat、Cherry Studio
- 实现：`frontend/apps/web/src/layout/workbench.css`、`features/sessions/sessions.css`、`features/chat/chat.css`、`SessionSidebar.tsx`、`ChatHeader.tsx`、`Composer.tsx`、`MessageList.tsx`、`ArtifactsPanel.tsx`、`App.tsx`
- 测试：`apps/web/src/App.test.tsx`、`SessionTimeline.test.tsx`

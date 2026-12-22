# ADR-0029 · Agent 输出 Markdown 渲染采用 @ant-design/x-markdown

- 状态：Accepted
- 日期：2026-12-22（P0 落地区间当日补充 P1：CJK 强调、公式与 Mermaid 懒加载、流式动效、消息复制；P2：行内引用、查看原文、长会话优化、重新生成与反馈）
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)、[testing-and-delivery.md](../operations/testing-and-delivery.md)

## 背景

工作台助手消息与流式气泡此前把 `content` 直接交给 `Bubble` 纯文本显示：标题 `###`、加粗 `**`、表格竖线、代码围栏都原样暴露，代码不可高亮/复制，表格不可读。Agent 输出是 token 级增量到达、可能不完整、且可能被提示注入（不可信）的 Markdown；调研与边界清单见 `.agent/topics/agent-output-rendering.md`。

## 决策

1. **组件与导出路径**：采用 `@ant-design/x-markdown`（2.10.x，与已装的 `@ant-design/x@2.10.0` 同版本线），在 `@plugento/ui` 封装为 `MarkdownContent`（`packages/ui/src/MarkdownContent.tsx`），**通过 `@plugento/ui/markdown` 子路径导出**，不放进 `@plugento/ui` 入口（避免管理端打入 x-markdown/KaTeX/Mermaid 及其懒加载 chunk）；业务应用仍只从 `@plugento/ui`（含该受控子路径）导入，不引入 Tailwind。
2. **流式**：`streaming` 传对象 `{ hasNextChunk, incremental: true, incompleteMarkdown: 'complete', enableAnimation: true, animationConfig: { fadeDuration: 160, easing: 'ease-out' }, tail: true }`；不开 `typewriter`；`prefers-reduced-motion` 下由 `.plugento-md * { animation: none !important }` 关闭淡入动画；流式与终态使用同一组件，结束后 `streaming=false` 按最终原文一次性渲染。
3. **CJK 强调**：引入 `marked-cjk-friendly@0.1.4` 并移植 ant-design/x#2102 的安全 tokenizer 包装（仅当内建 tokenizer 与扩展结果不同 且 定界符紧邻 CJK 时采用扩展结果，纯英文不变、出错回退内建），解决 `**中文（括注）。**后文` 不加粗与流式「先粗后不粗」；等 XMarkdown 发布内置 `cjkFriendly` 后可移除。
4. **代码块与 Mermaid**：自绘头部（语言名 + 复制按钮，围栏未闭合即 `streamStatus === 'loading'` 时显示「生成中」并禁用复制）；流式期代码区贴底跟随、用户上滚即取消；限高 360px 内部滚动；语法高亮用 `refractor` 按需注册 25 种常用语言（未知语言、超过 5 万字符的块回退纯文本）。`mermaid` 围栏闭合后才动态 `import('./renderMermaid')`（`mermaid@11.17.2`，`securityLevel: 'strict'`、`suppressErrorRendering: true`、白蓝 `themeVariables`）渲染 SVG；流式期只显示代码，渲染失败回退源码并提示「图表渲染失败，显示源码」。
5. **公式**：仅当内容可能含数学（`$`、`\(`、`\[`）时动态 `import('@ant-design/x-markdown/plugins/Latex')`（KaTeX，`replaceAlignStart` 默认开启，货币 `$5` 按插件规则不误判）；未加载期间按原文显示。
6. **表格与样式**：表格包横向/纵向滚动容器（限高 360px、表头吸顶）；白蓝排版、代码 token 配色、尾光标（主色）与占位样式集中在 `packages/ui/styles/base.css` 的 `.plugento-md`。
7. **安全默认值**：`escapeRawHtml` 转义所有原始 HTML；链接仅放行 `http(s)`、`mailto` 与相对地址，外链 `target="_blank" rel="noopener noreferrer"`；图片默认只加载同源/相对/`blob:`，外链与 `data:` 显示「图片已隐藏」占位。
8. **工作台接入**：助手消息与实时流式气泡用 `MarkdownContent`；非流式助手消息悬停操作含「复制」（复制原始 Markdown）「查看原文/查看渲染」（在渲染视图与原始 Markdown 之间切换，`pre.plugento-msg-source`）「从此分叉」；消息区仅在用户贴底（距底 ≤48px）时跟随新内容，上滚后停止跟随并显示「回到底部」按钮。
9. **体积预算**：`check-bundle-budget.mjs` 改为按 `dist/index.html` 的入口脚本与 modulepreload 统计首屏 JS，并校验全部 `.js` 的单 chunk 与合计（含懒加载）：管理端首屏/合计 ≤950 KB、单 chunk ≤420 KB；工作台首屏 ≤480 KB、单 chunk ≤480 KB、含懒加载合计 ≤1600 KB（KaTeX 与 Mermaid 懒加载 chunk 仅在出现公式/图表时下载）。
10. **行内引用与长会话（P2）**：
    - 行内引用：`markdownCitationExtension`（marked 行内扩展）把 `[n]` 转为自定义标签 `cite-ref`，`MarkdownContent` 新增 `citationRanks` + `onCitationClick`，仅当序号命中传入引用且提供回调时渲染为可点击角标（`.plugento-md-cite`），未命中/未传保持原文；不匹配 `[n](...)` 链接与引用链接，代码块/行内代码由 marked 先行消费不受影响；`SessionTimeline` 把每条助手消息的运行引用 `rankNo` 与 `onOpenCitation(runId, rank)` 传入，底部引用标签保留。
    - 长会话：`MessageList` 的 `timelineItems` 按 `events/messages/liveRunId` 做 `useMemo`（流式增量不重复解析历史事件）；`TimelineView` 拆出 `memo` 化的行组件（`UserRow`/`AssistantRow`/…），回调经 ref 读取、`common` 对象稳定，历史行在流式更新时不重渲染；`.plugento-timeline-row` 使用 `content-visibility: auto` + `contain-intrinsic-size: auto 56px`，视口外行跳过渲染布局（浏览器接管滚动锚定）。
    - 思考/工具/引用与消息 part 的持久化回放已由 ADR-0030 的 `session_events` 时间线覆盖，不另建表。
11. **重新生成与反馈（P2 补齐）**：
    - 重新生成：`POST /api/v1/sessions/{sessionId}/regenerate` 只重跑会话最后一条用户提问——要求会话空闲（否则 400）、存在非空 `USER_MESSAGE`（否则 400）；复用 rewind 语义清理该提问之后的助手/思考/工具/通知事件与消息（被删事件所属 Run 的反馈一并清理）并重置外部底座绑定，保留用户消息与 `USER_MESSAGE` 事件（不新增），复用原 Run 的 `skill_key` 与上传附件（`files.run_id` 转到新 Run），发起新 Run 并返回 `RunView`；审计 `run.regenerate`（targetId=runId）。工作台上「重新生成」只挂在「最后一条用户消息之后的那条助手消息」上；若最新一轮没有助手回复（失败且无部分回答），挂在最后一条用户消息上，避免误挂到上一轮助手消息。
    - 反馈：新增 `run_feedback`（迁移 `V20261222210000__run_feedback.sql`，唯一键 `(run_id, user_id)`，rating `UP/DOWN`）与 `GET/PUT/DELETE /api/v1/runs/{runId}/feedback`（PUT 幂等覆盖、DELETE 清除，取值非法 400，非本人 Run 404）；写接口审计 `run.feedback` / `run.feedback.clear`；`SessionDetail.feedbackByRun` 回显当前用户各 Run 反馈；工作台助手消息悬停操作提供「有帮助 / 没帮助」（再次点击取消）。rewind / regenerate 会删除被移除事件所属 Run 的反馈，删除会话时清理该会话 Run 的反馈。
    - 管理端反馈统计：`GET /api/v1/admin/runs/feedback-summary`（当前工作区 UP/DOWN 计数与好评率）与 `RunAdminView.feedback`；管理端「运行记录」页顶部展示「有帮助 / 没帮助 / 好评率」统计卡，运行列表新增「反馈」列，运行详情基本信息展示反馈。
    - 页内查找仍由浏览器原生查找承担，未自研查找条。

## 后果（正面 / 代价 / 约束）

- 正面：助手输出恢复标题/列表/表格/代码/数学公式/Mermaid 图表结构；流式容错、CJK 强调、安全默认值、代码块交互统一收敛在组件库；沿用 Ant Design X 体系，无第二套样式方案。
- 代价：工作台首屏 JS gzip 约 439 KB / 480 KB（原 353 KB），含懒加载合计约 1369 KB / 1600 KB（KaTeX 约 76 KB 与 Mermaid 相关 chunk 约 0.9 MB，仅在内容出现公式/图表时按需下载）；管理端保持约 753 KB / 950 KB（首屏 272 KB，入口不含 Markdown 依赖）。
- 约束：新增高亮语言需同步更新 `MarkdownContent` 的 refractor 注册表与 `PRISM_LANGUAGE` 映射；`MarkdownContent` 只通过 `@plugento/ui/markdown` 导入，其余组件仍从 `@plugento/ui` 导入；流式与终态必须走同一组件，避免样式跳变；`@ant-design/x-markdown` 发版带 `cjkFriendly` 后移除本地 CJK 包装并重新验收测试。

## 备选方案与否决原因

- **Streamdown 2.8.3（Vercel）**：`remend` 流式容错、CJK 插件、`rehype-harden` 图片/链接限制、Mermaid 围栏闭合门控更完善，但强依赖 Tailwind CSS，与 ADR-0003 的白蓝主题和「样式 token 集中、业务不直接写样式」冲突 → 否决，保留为能力基准与 Plan B。
- **自研 `react-markdown` + 预处理**：不完整语法修复、分块 memo、安全策略等边界值多，重复造轮子 → 否决。
- **直接用 `@ant-design/x` 的 `CodeHighlighter` / `Mermaid` 组件**：`CodeHighlighter` 的 `import(\`react-syntax-highlighter/.../${lang}\`)` 动态模板在 Vite 下展开为全部约 300 个 Prism 语言 chunk，实测工作台 gzip 1000.7 KB、管理端 1358.1 KB；`Mermaid` 静态 `import mermaid`，会随 `@ant-design/x` 主依赖进入首屏或在管理端被重复打入；改为 refractor 按需语言 + 自行动态 `import('mermaid')` 后，工作台首屏 439 KB、管理端 752.9 KB。
- **`MarkdownContent` 从 `@plugento/ui` 入口导出**：管理端仅因入口重导出就会把 x-markdown 与 Mermaid/KaTeX 懒加载 chunk 打进 `apps/admin/dist`（实测合计 1741 KB 超预算）→ 改为 `@plugento/ui/markdown` 子路径导出。

## 参考

- `@ant-design/x-markdown` 文档：https://x.ant.design/x-markdowns/introduce
- `marked-cjk-friendly`：https://www.npmjs.com/package/marked-cjk-friendly ；上游实现 ant-design/x#2102（`cjkFriendly`）
- 调研：`.agent/topics/agent-output-rendering.md`
- 测试：`frontend/packages/ui/src/MarkdownContent.test.tsx`

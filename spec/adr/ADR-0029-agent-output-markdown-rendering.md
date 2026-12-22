# ADR-0029 · Agent 输出 Markdown 渲染采用 @ant-design/x-markdown

- 状态：Accepted
- 日期：2026-12-22
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)

## 背景

工作台助手消息与流式气泡此前把 `content` 直接交给 `Bubble` 纯文本显示：标题 `###`、加粗 `**`、表格竖线、代码围栏都原样暴露，代码不可高亮/复制，表格不可读。Agent 输出是 token 级增量到达、可能不完整、且可能被提示注入（不可信）的 Markdown；调研与边界清单见 `.agent/topics/agent-output-rendering.md`。

## 决策

1. **组件**：采用 `@ant-design/x-markdown`（2.10.x，与已装的 `@ant-design/x@2.10.0` 同版本线），在 `@plugento/ui` 封装为 `MarkdownContent` 受控导出（`packages/ui/src/MarkdownContent.tsx`），业务应用只从 `@plugento/ui` 导入，不引入 Tailwind。
2. **流式**：`streaming` 传对象 `{ hasNextChunk, incremental: true, incompleteMarkdown: 'complete' }`，不开 `typewriter` 与 `tail` 动效；流式与终态使用同一组件，结束后 `streaming=false` 按最终原文一次性渲染。
3. **代码块**：自绘头部（语言名 + 复制按钮，围栏未闭合即 `streamStatus === 'loading'` 时显示「生成中」并禁用复制）；语法高亮使用 `refractor`（Prism）**按需注册常用语言**（bash/c/cpp/csharp/css/diff/docker/go/java/javascript/jsx/json/kotlin/markdown/markup/php/powershell/python/ruby/rust/sql/swift/tsx/typescript/yaml），未知语言与超过 5 万字符的代码块回退纯文本；代码块限高 360px 内部滚动。
4. **安全默认值**：`escapeRawHtml` 转义所有原始 HTML；链接仅放行 `http(s)`、`mailto` 与相对地址，外链 `target="_blank" rel="noopener noreferrer"`；图片默认只加载同源/相对/`blob:`，外链与 `data:` 显示「图片已隐藏」占位；表格包横向滚动容器。
5. **样式**：白蓝排版、代码 token 配色、占位样式集中在 `packages/ui/styles/base.css` 的 `.plugento-md`。
6. **滚动**：消息区仅在用户贴底（距底 ≤48px）时跟随新内容；上滚后停止跟随并显示「回到底部」按钮；打开/切换会话回到顶部并恢复贴底。
7. **本期范围**：仅 P0（Markdown 基础、流式容错、代码高亮/复制、表格、安全默认值、滚动）。公式（KaTeX）、Mermaid（需围栏闭合后再渲染 + 懒加载）、CJK 加粗修复、消息 part 化（思考/工具/引用持久化）留待后续，见调研文档 P1/P2。

## 后果（正面 / 代价 / 约束）

- 正面：助手输出恢复标题/列表/表格/代码/链接结构；流式容错、安全默认值、代码块交互统一收敛在组件库；沿用 Ant Design X 体系，无第二套样式方案。
- 代价：工作台 JS gzip 合计由约 353 KB 增至约 435 KB（预算 469 KB，余量约 34 KB）；管理端因 `@plugento/ui` 入口二次导出也增加约 35 KB（788/928 KB）。后续公式、Mermaid 必须懒加载或调整预算。
- 约束：新增高亮语言需同步更新 `MarkdownContent` 的 refractor 注册表与 `PRISM_LANGUAGE` 映射；中文标点加粗依赖 `@ant-design/x-markdown` 的 `cjkFriendly`（PR #2102 已合入 main、尚未进入 2.10.0 发布版），发版前可用 `config` 传 marked 扩展，发版后升级即可；流式与终态必须走同一组件，避免样式跳变。

## 备选方案与否决原因

- **Streamdown 2.8.3（Vercel）**：`remend` 流式容错、CJK 插件、`rehype-harden` 图片/链接限制、Mermaid 栅栏闭合门控更完善，但强依赖 Tailwind CSS，与 ADR-0003 的白蓝主题和「样式 token 集中、业务不直接写样式」冲突 → 否决，保留为能力基准与 Plan B。
- **自研 `react-markdown` + 预处理**：不完整语法修复、分块 memo、安全策略等边界值多，重复造轮子 → 否决。
- **直接用 `@ant-design/x` 的 `CodeHighlighter`**：其 `import(\`react-syntax-highlighter/.../${lang}\`)` 动态模板在 Vite 下被展开为全部约 300 个 Prism 语言 chunk，实测工作台 gzip 1000.7 KB、管理端 1358.1 KB，远超预算 → 改为按需注册 refractor 语言后工作台 434.8 KB、管理端 788.0 KB。

## 参考

- `@ant-design/x-markdown` 文档：https://x.ant.design/x-markdowns/introduce
- 调研：`.agent/topics/agent-output-rendering.md`
- 测试：`frontend/packages/ui/src/MarkdownContent.test.tsx`

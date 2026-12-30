# ADR-0079 · 官网改用自定义 Vite + Three.js 单页站

- 状态：Accepted（视觉与实现由 [ADR-0080](ADR-0080-official-site-white-blue-redesign.md) 修订：改回白蓝风格，磁吸微内核 + 界面剧场 + 动效 Bento，移除 Three.js / WebGL 场景）
- 日期：2026-12-30
- 相关：[ADR-0076](ADR-0076-official-site-and-seo-geo.md)（修订其落地页实现方式；SEO / GEO 基线与发布路径沿用）、[ADR-0022](ADR-0022-dual-vitepress-docs-sites.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)

## 背景

ADR-0076 用第三个 VitePress 站点做官网落地页，解决了「有没有第一落点」的问题，但页面仍是文档站版式：没有动效与 3D 表现，第一印象偏文档而非产品官网。维护者要求官网像真正的产品官网——有 3D 视觉、有动效、整体重新设计，并且不再使用 VitePress。

## 决策

`docs/landing` 从 VitePress 站点替换为自定义静态单页站（Vite + TypeScript + Three.js），仍由 `docs.yml` 与两个文档站一起发布到 GitHub Pages：

- **视觉**：深空蓝底 + 光核视觉；Hero 为 Three.js WebGL 场景——中心光核（微内核）+ 3 条倾斜轨道上的 14 个槽位节点，节点连线向内核回传光点；指针视差、悬停节点显示槽位名（EN / 中文）、滚动推近；`prefers-reduced-motion` 时只渲染静态一帧，WebGL 不可用时隐藏画布并用 CSS 光晕兜底。
- **内容结构**（全部为 `index.html` 静态 HTML，JS 只做增强，无 JS 也可读可抓取）：Hero（定位、3 个 CTA、4 条关键事实）→ 能力关键词跑马灯 → 受控调用五步链 + 可交互确认卡演示（同意执行 / 拒绝 / 重置，逐步勾选并回显结果）→ 工作台截图（指针 3D 倾斜与高光、3 条卖点、2 张辅助截图）→ 14 个可替换槽位浏览器（点击 / 方向键切换）→ 场景列表 → 分层架构图 → 快速开始终端（进入视口逐行浮现 + 复制）→ 文档入口 → FAQ（原生 `details`）→ 页脚 CTA。
- **SEO / GEO**：沿用 ADR-0076 的基线与路径（`/Plugento/` 官网、`/Plugento/docs/` 架构站、`/Plugento/manual/` 手册、`/Plugento/demo/` 演示副本）；官网在 `index.html` 静态内置 description、canonical、OG / Twitter 卡片与 JSON-LD（Organization / WebSite / SoftwareApplication / FAQPage），`public/` 提供 `sitemap.xml`、`robots.txt`、`llms.txt`、深色版 `og.png` 与截图；两个 VitePress 文档站继续共用 `docs/seo.mts`。
- **构建与依赖**：`docs/landing` 仍是 `docs` pnpm workspace 成员，构建改为 `vite build`（产物 `dist/`，`docs.yml` 合并路径同步为 `docs/landing/dist/`）；新增依赖 `three`（含 `@types/three`）、`vite`、`typescript` 与自托管字体 `@fontsource-variable/space-grotesk`、`@fontsource-variable/jetbrains-mono`（woff2，不依赖外网字体）。
- **性能**：Three.js 场景通过 `import('./scene')` 动态加载（独立 chunk，约 139 KB gzip），首屏文本与 CSS 不依赖 3D；场景在画布离开视口或页面隐藏时停止渲染，DPR 上限 2。
- **无障碍**：跳过正文链接、真实按钮与 `aria-selected` / `role=tablist` 槽位浏览器、`aria-expanded` 移动端菜单、可见的 `:focus-visible` 焦点环、`prefers-reduced-motion` 下关闭非必要动效。

## 后果

正面：

- 官网具备产品官网级别的第一印象（3D 场景、动效、可交互演示），与文档站分工清晰；
- 静态 HTML 内容完整可抓取，SEO / GEO 基线与发布路径不变；
- 两个文档站继续使用 VitePress，零改动。

代价 / 约束：

- `docs/landing` 不再与两个文档站共用 VitePress / `docs/seo.mts`：官网的 description、OG、JSON-LD 与 FAQ 写在 `index.html`（FAQ 文案与 JSON-LD 两份需同步维护），sitemap 为 `public/sitemap.xml`，改版本号或域名时需一并更新；
- 新增 Three.js 与两个字体包依赖（随 `docs/pnpm-lock.yaml` 锁定）；`ci.yml` 的 `docs` job 仍只做 `pnpm install --frozen-lockfile && pnpm build` 验证可构建，不含视觉回归；
- 低端设备或远程桌面下 3D 场景可能降帧，已通过视口暂停、DPR 上限与 reduced-motion 静态帧缓解。

## 备选方案与否决原因

- **继续用 VitePress 默认主题 + 少量 CSS**：版式仍是文档风，难以承载 3D 与动效，维护者已明确否决。
- **Astro / Next.js 等多页框架**：官网只有一页，Vite 单页已足够；两个文档站继续 VitePress，不为一页引入整站框架。
- **外部托管建站（Framer 等）**：脱离仓库与现有 Pages 工作流，内容无法随 `spec/` / 代码同步，且引入外部服务依赖。
- **纯 CSS 3D 而非 WebGL**：表现力不足，无法做 14 节点轨道与悬停拾取。

## 参考

- [Three.js 文档](https://threejs.org/)
- [Vite 文档](https://vite.dev/)
- [Fontsource（自托管字体）](https://fontsource.org/)

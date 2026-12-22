# ADR-0022 · 双 VitePress 文档站

- 状态：Accepted
- 日期：2026-12-22
- 相关：[spec 元仓库](../README.md)、[产品总览](../product/overview.md)、[前端与用户体验](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)

## 背景

`spec/` 已沉淀完整的设计、契约与决策，但面向两类读者仍缺可直接阅读的对外文档：

- 开发者与架构评审需要一个按主题组织的**技术架构站**，且不应与 `spec/` 形成两份会漂移的文档；
- 业务人员与管理员需要按角色组织的**业务使用手册**（工作台、确认、管理端配置、完整场景），而不是规格文档。

## 决策

在 `docs/` 下用 pnpm workspace 承载两个独立 VitePress 1.6 站点，一起发布到 GitHub Pages：

- **技术架构站**（`docs/architecture`，base `/Plugento/`）：`srcDir` 直接指向 `spec/`，`rewrites` 把 `README.md` 映射为首页，`transformPageData` 为首页注入 hero/features；`spec/` 改动自动进站，不维护第二份架构文档。spec 中指向仓库其他目录的链接（`AGENTS.md`、`docs/plugin-development.md`、`.agent/` 等）通过 `ignoreDeadLinks` 忽略。因为 `spec/` 在文档工程之外，配置里把 markdown 编译生成的 `vue` / `vue/server-renderer` 导入显式别名到 docs 依赖树中的同一份 Vue。
- **业务使用手册站**（`docs/manual`，base `/Plugento/manual/`）：新写面向业务人员与管理员的章节（开始使用、工作台、场景示例、管理端各页面、常见问题），配图复用 `demo/rc1-walkthrough/images/` 的脱敏截图。
- 两站共用白蓝主色 `#2563eb`（对齐 ADR-0003），使用 VitePress 默认主题 + 内置本地搜索，不引入 Mermaid（复用 spec 既有 SVG 图）、评论、统计或多语言。
- 部署：`.github/workflows/docs.yml` 在 master 推送 `docs/**`、`spec/**` 时构建两站并合并为同一个 Pages 产物（架构站在根、手册站在 `/manual/`）；`ci.yml` 增加 `docs` job 在 PR 上验证两站可构建。
- `spec/architecture/**`、`spec/adr/**` 等仍按原规则同步，架构站自动跟随；业务手册有对应改动的页面在同一提交里同步。

## 后果

正面：

- 架构站零重复维护，`spec/` 更新即上线；
- 手册按角色组织，业务人员与管理员能独立上手；两站纯静态，无后端依赖。

代价 / 约束：

- 架构站会公开展示 `spec/` 里面向内部维护者的表述，跨出 spec 的链接在站内不可点（需回仓库查看）；
- `docs/architecture/.vitepress/config.mts` 需维护导航与侧边栏（新增 spec 文档或 ADR 时同步条目）；
- 手册截图来自 rc.1 演示环境，界面改版后需重新截图替换；
- GitHub Pages 发布需在仓库 Settings → Pages 把 Source 设为 GitHub Actions。

## 备选方案与否决原因

- **一个 VitePress 站内分两个目录**：受众不同，首页、导航与部署路径应分开，两个独立工程更简单。
- **技术架构站另写一份对外文档**：与 `spec/` 形成两份内容，长期必然漂移；直接渲染 `spec/` 更轻。
- **引入 Mermaid / 评论 / 统计 / 多语言**：当前不需要，复用 spec 既有 SVG 图即可。

## 参考

- [VitePress 文档](https://vitepress.dev/)

# ADR-0076 · 官网落地页与 SEO / GEO 基线

- 状态：Accepted（落地页实现方式由 [ADR-0079](ADR-0079-official-site-custom-vite-three.md) 修订：改用自定义 Vite + Three.js 单页站；SEO / GEO 基线与发布路径沿用）
- 日期：2026-12-30
- 相关：[ADR-0022](ADR-0022-dual-vitepress-docs-sites.md)（修订其站点路径布局）、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)、[spec 元仓库](../README.md)

## 背景

仓库已有两个 VitePress 文档站（技术架构站直出 `spec/`、业务使用手册）与一份很长的 README，但缺少面向首次访客的第一落点：没有一页在几分钟内讲清「Plugento 是什么、长什么样、怎么装、去哪读」，两个文档站首页都是文档口吻。同时站点没有任何搜索引擎 / 生成式引擎（AI 搜索）优化配置：没有自定义域名，没有 sitemap、robots.txt、OG 卡片、canonical、JSON-LD、llms.txt；`demo/rc1-walkthrough` 演示副本只在仓库里、未被索引。

## 决策

在 `docs/landing` 新增第三个 VitePress 1.6 站点作为官网落地页，与两个文档站一起由 `.github/workflows/docs.yml` 发布到 GitHub Pages，站点路径调整为：

- `/Plugento/`：官网落地页（定位、核心能力、界面预览、场景、架构速览、快速开始、文档入口、FAQ、开源许可）
- `/Plugento/docs/`：技术架构站（base 由 `/Plugento/` 改为 `/Plugento/docs/`）
- `/Plugento/manual/`：业务使用手册（不变）
- `/Plugento/demo/`：演示副本 `demo/rc1-walkthrough` 原样发布

SEO / GEO 基线：

- 新增 `docs/seo.mts`，三个站点共用：每页从 markdown 首段推导 `meta description`（frontmatter `description` 优先）、`canonical`、`og:*` / `twitter:*` 卡片（`og.png` 1200×630）、JSON-LD（官网：Organization / WebSite / SoftwareApplication / FAQPage；文档与手册页：TechArticle）、VitePress `sitemap`（含 base 路径）。
- 站点根发布 `robots.txt`（放行全部爬虫并声明三个 sitemap）与 `llms.txt`（产品定义句、官方链接、关键事实、文档索引）。
- 三个站点启用 `lastUpdated: true` 并统一 favicon / OG 图；架构站 `srcDir` 指向 `spec/` 没有自己的 public 目录，图标与 OG 图由工作流从 `docs/landing/public/` 拷入。
- 官网 FAQ 数据在 `docs/landing/faq.mts` 同时驱动页面渲染（`FaqList.vue`）与 `FAQPage` JSON-LD，避免两份漂移。
- 一句话产品定义沿用 `spec/product/overview.md` 与根 README 的口径；自定义域名、英文首页、对比页、GitHub 仓库 About/Topics 与站长平台提交作为后续。

## 后果

正面：

- 首次访问有统一落点；三个站点具备可被搜索引擎与 AI 引擎抓取、引用的基础元数据；
- 演示副本零额外维护即可被索引；
- 路径布局按自定义域名根路径规划，日后绑定域名只需改 `docs/seo.mts` 的 `ORIGIN` 与三个站点的 base。

代价 / 约束：

- 架构站原 `/Plugento/` 链接迁移到 `/Plugento/docs/`（README、AGENTS.md、spec/README.md、手册配置与首页已同步）；外链旧地址会 404（尚无自定义域名与重定向能力）。
- 官网是第三份对外文案：改产品定位 / 能力 / 版本时需与 `spec/product/overview.md`、README 同步；`docs/landing/faq.mts` 与 `docs/landing/public/llms.txt` 写有版本号 `0.0.1-rc.4`，发版时同步。
- 每页 description 由 `transformPageData` 在构建期读取源文件首段推导；浅克隆（无 git 历史）下 `lastUpdated` 与 sitemap lastmod 为空（`docs.yml` 已设 `fetch-depth: 0`，`ci.yml` 的 docs job 不要求）。
- 自定义域名、英文版、对比页、GSC / Bing / 百度站长提交与 AI 引用监测不在本次变更内。

## 备选方案与否决原因

- **新建独立官网仓库 / 引入 Astro 等框架**：v1 只需单页落地页 + 共享 SEO 元数据，复用现有 docs pnpm workspace 与 VitePress 发布链路最小；设计自由度不足时再升级。
- **把落地页放进技术架构站首页**：架构站直出 `spec/`，首页保持 spec 真源口吻；且官网与架构站受众不同。
- **先买自定义域名再发布**：域名购买与实名只能由仓库维护者本人操作；当前布局已按自定义域名根路径规划。

## 参考

- [VitePress 文档（sitemap / transformHead）](https://vitepress.dev/)
- [llms.txt 约定](https://llmstxt.org/)
- [schema.org SoftwareApplication](https://schema.org/SoftwareApplication)

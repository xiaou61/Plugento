import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { defineConfig } from 'vitepress'
import { DOCS_SITE, HOME_SITE, MANUAL_SITE, PRODUCT_NAME, REPO, seoHooks } from '../../seo.mts'

// spec/ 在文档工程之外，markdown 编译出的 vue / vue/server-renderer 导入从 spec/ 出发解析不到依赖，
// 显式指到 docs 依赖树里的 vue（与 VitePress 主题共用同一份）
const vpRequire = createRequire(createRequire(import.meta.url).resolve('vitepress/package.json'))
const vueDir = dirname(vpRequire.resolve('vue/package.json'))

const BASE = '/Plugento/docs/'
const HOMEPAGE_DESC = 'Plugento 技术架构文档：直接渲染 spec/ 真源，覆盖插件化企业 Agent 工作台底座的定位、架构、数据模型、API、扩展与 ADR 决策记录。'

// 侧边栏与导航的 ADR 条目（标题取自文件 H1，改 ADR 标题时同步这里）
const adrs: [string, string, string][] = [
  ['ADR-0001', '微内核 + 14 槽位 + 多语言 SDK', 'ADR-0001-microkernel-slots-and-sdks'],
  ['ADR-0002', '多 Agent、技能组合与市场', 'ADR-0002-multi-agent-and-marketplace'],
  ['ADR-0003', '简约白蓝企业 UI 与自维护组件库', 'ADR-0003-clean-white-blue-enterprise-ui'],
  ['ADR-0004', '统一分页与管理员操作审计中心', 'ADR-0004-pagination-and-audit-center'],
  ['ADR-0005', 'Agent 运行追踪 MVP', 'ADR-0005-agent-run-tracing-mvp'],
  ['ADR-0006', 'OTLP Protobuf/gRPC、采样与 Trace 详情 UI', 'ADR-0006-otlp-protobuf-grpc-sampling-trace-ui'],
  ['ADR-0007', 'JWT 增加随机 jti', 'ADR-0007-jwt-jti'],
  ['ADR-0008', '扩展配置加密存储与环境变量注入', 'ADR-0008-extension-config-env-injection'],
  ['ADR-0009', '建立 spec/ 元仓库作为设计真源', 'ADR-0009-spec-meta-repo'],
  ['ADR-0010', '外部 Agent 独立成可选模块', 'ADR-0010-external-agents-runtime-and-sandbox'],
  ['ADR-0011', '泛化 Agent 执行端口与模块注册表', 'ADR-0011-agent-execution-port-and-module-registry'],
  ['ADR-0012', 'runtime_kind 选择运行底座（Docker 沙箱）', 'ADR-0012-agent-runtime-base-docker-sandbox'],
  ['ADR-0013', '模型列表弹窗选择与内置外部底座统一镜像', 'ADR-0013-model-picker-and-agent-runtime-image'],
  ['ADR-0014', '模型配置保持简单，高级路由作为插件', 'ADR-0014-model-config-context-window-and-routing-plugin'],
  ['ADR-0015', '模型路由网关 MVP', 'ADR-0015-model-routing-gateway-mvp'],
  ['ADR-0016', '网关管理页无感嵌入管理端', 'ADR-0016-embedded-gateway-admin-via-backend-proxy'],
  ['ADR-0017', '服务端不透明会话 + HttpOnly Cookie', 'ADR-0017-opaque-session-cookie-auth'],
  ['ADR-0018', '槽位绑定页按作用域分组并移除拖拽', 'ADR-0018-slot-binding-page-scope-groups'],
  ['ADR-0019', '插件管理页只展示工具插件并卡片化', 'ADR-0019-plugin-page-tool-plugins-only'],
  ['ADR-0020', 'MCP 网关接入下的插件契约', 'ADR-0020-mcp-gateway-plugin-contract'],
  ['ADR-0021', 'MCP 网关多实例共享状态采用可选 Redis 模式', 'ADR-0021-mcp-gateway-redis-shared-state'],
  ['ADR-0022', '双 VitePress 文档站', 'ADR-0022-dual-vitepress-docs-sites'],
  ['ADR-0023', '平台运行设置（管理台可配开关与参数）', 'ADR-0023-platform-runtime-settings'],
  ['ADR-0024', '企业身份联合与企业微信双向渠道', 'ADR-0024-enterprise-sso-and-wecom-channel'],
  ['ADR-0025', '知识库、引用溯源与长期记忆', 'ADR-0025-knowledge-base-and-memory'],
  ['ADR-0026', '统一上下文预算与模块内置工具', 'ADR-0026-context-budget-and-module-tools'],
  ['ADR-0027', '前端模块化架构（路由壳 + feature 切片 + app-kit）', 'ADR-0027-frontend-modular-architecture'],
  ['ADR-0028', '外部 Agent ACP 会话恢复与多轮记忆', 'ADR-0028-external-agent-acp-session-resume'],
  ['ADR-0029', 'Agent 输出 Markdown 渲染采用 @ant-design/x-markdown', 'ADR-0029-agent-output-markdown-rendering'],
  ['ADR-0030', '会话事件流（journal）、单会话串行排队与上下文生命周期', 'ADR-0030-session-journal-and-context-lifecycle'],
  ['ADR-0031', '插件运行隔离可配置与槽位绑定按工作区生效', 'ADR-0031-plugin-runtime-isolation-and-workspace-slots'],
  ['ADR-0032', '每 Agent 月 Token 限额（单位 M）', 'ADR-0032-agent-monthly-token-quota'],
  ['ADR-0033', '每 Agent 多窗口共享/用户 Token 配额与单用户覆盖', 'ADR-0033-multi-window-shared-user-token-quotas'],
  ['ADR-0034', '团队协作会话（角色共享、委托身份与 Chat mode）', 'ADR-0034-team-collaboration-sessions'],
  ['ADR-0035', '工具与文档渐进披露', 'ADR-0035-progressive-tool-and-doc-disclosure'],
  ['ADR-0036', '沙箱后端可插拔与代码执行可选模块', 'ADR-0036-sandbox-backend-and-code-execution'],
  ['ADR-0037', '会话协作增强：站内通知、编辑撤回、公开分享、跨工作区与通用 ACL', 'ADR-0037-session-collaboration-enhancements'],
  ['ADR-0038', '多实例会话广播与分布式会话锁', 'ADR-0038-cluster-session-broadcast-and-lock'],
  ['ADR-0039', '交互式沙箱 HTML 产物', 'ADR-0039-interactive-sandbox-html-widget'],
  ['ADR-0040', '知识库 Phase 3', 'ADR-0040-knowledge-phase3'],
  ['ADR-0041', '前端扩展点 2.0（受控插槽注册表）', 'ADR-0041-frontend-extension-points-2'],
  ['ADR-0042', 'MCP 网关 OpenAPI 源', 'ADR-0042-mcp-gateway-openapi-source'],
  ['ADR-0043', '意图与澄清信号层 v1（已被 ADR-0044 取代）', 'ADR-0043-intent-signal-and-clarification'],
  ['ADR-0044', '意图与澄清 v2：内联澄清工具 + 影子信号', 'ADR-0044-intent-clarification-v2-inline-clarify'],
]

const seo = seoHooks({
  base: BASE,
  description: 'Plugento —— 插件化企业 Agent 工作台底座的架构、契约与决策记录',
  jsonLd(pageData, { url, description }) {
    if (pageData.relativePath === 'README.md' || pageData.relativePath === 'index.md') {
      return {
        '@context': 'https://schema.org',
        '@graph': [
          { '@type': 'Organization', '@id': `${HOME_SITE}#org`, name: PRODUCT_NAME, url: HOME_SITE, sameAs: [REPO] },
          { '@type': 'WebSite', name: 'Plugento 技术架构文档', url, description, inLanguage: 'zh-CN', publisher: { '@id': `${HOME_SITE}#org` } },
        ],
      }
    }
    return {
      '@context': 'https://schema.org',
      '@type': 'TechArticle',
      headline: pageData.title,
      description,
      url,
      inLanguage: 'zh-CN',
      isPartOf: { '@type': 'WebSite', name: 'Plugento 技术架构文档', url: DOCS_SITE },
      author: { '@type': 'Organization', name: PRODUCT_NAME, url: REPO },
    }
  },
})

export default defineConfig({
  ...seo,
  lang: 'zh-CN',
  title: 'Plugento 技术架构',
  description: 'Plugento —— 插件化企业 Agent 工作台底座的架构、契约与决策记录',
  base: BASE,
  lastUpdated: true,
  // 直接以 spec/ 为内容源，spec 改动自动进站，不再维护第二份架构文档
  srcDir: '../../spec',
  rewrites: { 'README.md': 'index.md' },
  // spec 中指向仓库其他目录的链接（AGENTS.md、docs/plugin-development.md 等）不在站内，统一忽略
  ignoreDeadLinks: true,
  vite: {
    resolve: {
      alias: [
        { find: /^vue\/server-renderer$/, replacement: join(vueDir, 'server-renderer/index.mjs') },
        { find: /^vue$/, replacement: join(vueDir, 'dist/vue.runtime.esm-bundler.js') },
      ],
    },
  },
  transformPageData(pageData, ctx) {
    if (pageData.relativePath === 'README.md' || pageData.relativePath === 'index.md') {
      pageData.frontmatter = {
        ...pageData.frontmatter,
        title: 'Plugento 技术架构文档',
        description: HOMEPAGE_DESC,
        layout: 'home',
        hero: {
          name: 'Plugento',
          text: '技术架构与设计规范',
          tagline: '插件化企业 Agent 工作台底座：微内核 + 14 个可替换槽位。本站直接渲染 spec/ 真源，随代码同步。',
          actions: [
            { theme: 'brand', text: '开始阅读', link: '/product/overview' },
            { theme: 'alt', text: '架构总览', link: '/architecture/overview' },
            { theme: 'alt', text: '业务使用手册', link: MANUAL_SITE },
          ],
        },
        features: [
          { title: '微内核 + 14 个槽位', details: 'Harness、模型、工具、上下文、策略、存储、渠道、执行器、身份、扩展来源、遥测、UI 等能力都有契约与默认实现。' },
          { title: '受控工具调用', details: '所有工具经 ToolGateway：策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送。' },
          { title: '插件化接入', details: '插件清单与 zip 生命周期、版本回滚、多语言 SDK，以及独立的 MCP 网关与模型路由网关。' },
          { title: '可审计、可追踪', details: '操作审计与运行追踪分离：审计强一致不采样，Trace 异步入队、分级采样并支持 OTLP 接入。' },
        ],
      }
      // 首页不沿用 spec/README.md 的 H1 作为 <title>
      return { ...seo.transformPageData(pageData, ctx), title: 'Plugento 技术架构文档', titleTemplate: false }
    }
    return seo.transformPageData(pageData, ctx)
  },
  themeConfig: {
    nav: [
      { text: '产品', link: '/product/overview', activeMatch: '/product/' },
      { text: '架构', link: '/architecture/overview', activeMatch: '/architecture/' },
      { text: '接口', link: '/api/api', activeMatch: '/api/' },
      { text: '扩展与插件', link: '/extensions/extensions-and-slots', activeMatch: '/extensions/' },
      { text: '运维', link: '/operations/audit-and-tracing', activeMatch: '/operations/' },
      { text: 'ADR', link: '/adr/README', activeMatch: '/adr/' },
      { text: '使用手册', link: MANUAL_SITE },
      { text: '官网', link: HOME_SITE },
      { text: 'GitHub', link: REPO },
    ],
    sidebar: [
      {
        text: '产品',
        items: [
          { text: '产品总览', link: '/product/overview' },
          { text: '术语表', link: '/product/glossary' },
        ],
      },
      {
        text: '架构',
        items: [
          { text: '总体架构', link: '/architecture/overview' },
          { text: '数据模型', link: '/architecture/data-model' },
        ],
      },
      {
        text: '接口',
        items: [
          { text: 'REST / SSE / OTLP 接口', link: '/api/api' },
          { text: '契约冻结与弃用政策', link: '/api/deprecation-policy' },
        ],
      },
      {
        text: '前端',
        items: [{ text: '前端与用户体验', link: '/frontend/ux' }],
      },
      {
        text: 'Agent 与技能',
        items: [{ text: '多 Agent、技能与市场', link: '/agents/agents-and-skills' }],
      },
      {
        text: '扩展与插件',
        items: [
          { text: '扩展、插件与槽位', link: '/extensions/extensions-and-slots' },
          { text: 'MCP 网关插件规范', link: '/extensions/mcp-gateway-plugin-spec' },
        ],
      },
      {
        text: '运维',
        items: [
          { text: '审计与运行追踪', link: '/operations/audit-and-tracing' },
          { text: '安全与配置', link: '/operations/security-and-config' },
          { text: '测试与交付', link: '/operations/testing-and-delivery' },
          { text: '升级 / 备份 / 恢复 Runbook', link: '/operations/upgrade-backup-restore-runbook' },
          { text: 'rc.5 外部环境验收', link: '/operations/external-acceptance-rc5' },
          { text: '0.0.1 发布检查表', link: '/operations/release-checklist-0.0.1' },
        ],
      },
      {
        text: '架构决策记录（ADR）',
        collapsed: true,
        items: [
          { text: 'ADR 索引与模板', link: '/adr/README' },
          ...adrs.map(([id, title, file]) => ({ text: `${id} · ${title}`, link: `/adr/${file}` })),
        ],
      },
    ],
    outline: { level: [2, 3], label: '本页目录' },
    docFooter: { prev: '上一篇', next: '下一篇' },
    returnToTopLabel: '回到顶部',
    sidebarMenuLabel: '菜单',
    darkModeSwitchLabel: '外观',
    lightModeSwitchTitle: '切换到浅色模式',
    darkModeSwitchTitle: '切换到深色模式',
    search: {
      provider: 'local',
      options: {
        translations: {
          button: { buttonText: '搜索文档', buttonAriaLabel: '搜索文档' },
          modal: {
            displayDetails: '显示详细信息',
            resetButtonTitle: '清除查询条件',
            backButtonTitle: '关闭搜索',
            noResultsText: '没有找到相关结果',
            footer: { selectText: '选择', navigateText: '切换', closeText: '关闭' },
          },
        },
      },
    },
    footer: { message: '基于 MIT 许可发布', copyright: 'Copyright © 2026 Plugento' },
  },
})

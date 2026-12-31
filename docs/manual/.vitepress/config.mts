import { defineConfig } from 'vitepress'
import { DOCS_SITE, HOME_SITE, MANUAL_SITE, PRODUCT_NAME, REPO, seoHooks } from '../../seo.mts'

const seo = seoHooks({
  base: '/Plugento/manual/',
  description: 'Plugento 业务人员与管理员的日常使用手册：工作台、Agent、插件、确认与审计',
  jsonLd(pageData, { url, description }) {
    if (pageData.relativePath === 'index.md') {
      return {
        '@context': 'https://schema.org',
        '@graph': [
          { '@type': 'Organization', '@id': `${HOME_SITE}#org`, name: PRODUCT_NAME, url: HOME_SITE, sameAs: [REPO] },
          { '@type': 'WebSite', name: 'Plugento 业务使用手册', url, description, inLanguage: 'zh-CN', publisher: { '@id': `${HOME_SITE}#org` } },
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
      isPartOf: { '@type': 'WebSite', name: 'Plugento 业务使用手册', url: MANUAL_SITE },
      author: { '@type': 'Organization', name: PRODUCT_NAME, url: REPO },
    }
  },
})

export default defineConfig({
  ...seo,
  lang: 'zh-CN',
  title: 'Plugento 业务使用手册',
  description: 'Plugento 业务人员与管理员的日常使用手册：工作台、Agent、插件、确认与审计',
  base: '/Plugento/manual/',
  lastUpdated: true,
  themeConfig: {
    nav: [
      { text: '开始使用', link: '/guide/getting-started', activeMatch: '/guide/getting-started' },
      { text: '工作台', link: '/guide/workbench', activeMatch: '/guide/(workbench|team-collaboration|runtime-capabilities)' },
      { text: '管理端', link: '/guide/admin/members', activeMatch: '/guide/admin/' },
      { text: '场景示例', link: '/guide/scenario-reconciliation', activeMatch: '/guide/scenario' },
      { text: '常见问题', link: '/faq', activeMatch: '/faq' },
      { text: '技术架构', link: DOCS_SITE },
      { text: '官网', link: HOME_SITE },
      { text: 'GitHub', link: REPO },
    ],
    sidebar: [
      {
        text: '开始',
        items: [{ text: '开始使用', link: '/guide/getting-started' }],
      },
      {
        text: '业务人员 · 工作台',
        items: [
          { text: '工作台使用指南', link: '/guide/workbench' },
          { text: '团队协作会话', link: '/guide/team-collaboration' },
          { text: '渐进披露与代码执行（可选）', link: '/guide/runtime-capabilities' },
          { text: '场景示例：月末供应商对账', link: '/guide/scenario-reconciliation' },
        ],
      },
      {
        text: '管理员 · 管理端',
        items: [
          { text: '成员管理', link: '/guide/admin/members' },
          { text: '企业接入（SSO 与企业微信）', link: '/guide/admin/access' },
          { text: '访问控制与跨工作区协作', link: '/guide/admin/access-control' },
          { text: '模型配置', link: '/guide/admin/models' },
          { text: '插件管理', link: '/guide/admin/extensions' },
          { text: 'Agent 市场与技能市场', link: '/guide/admin/agents-and-skills' },
          { text: '槽位绑定', link: '/guide/admin/slots' },
          { text: '定时任务与 Webhook 触发器', link: '/guide/admin/scheduled-tasks' },
          { text: '后台任务中心', link: '/guide/admin/job-center' },
          { text: '工作流编排（可选能力）', link: '/guide/admin/workflow' },
          { text: '知识库（可选能力）', link: '/guide/admin/knowledge' },
          { text: '运行记录、用量与操作日志', link: '/guide/admin/observability' },
          { text: '安全护栏与 DLP', link: '/guide/admin/guardrails' },
          { text: '成本与配额治理', link: '/guide/admin/cost' },
          { text: '性能与 SLO 面板', link: '/guide/admin/performance' },
          { text: '工作区容量与背压', link: '/guide/admin/capacity' },
          { text: '模型路由网关（可选）', link: '/guide/admin/model-gateway' },
          { text: 'MCP 网关（可选）', link: '/guide/admin/mcp-gateway' },
          { text: '运行底座（可选）', link: '/guide/admin/external-runtime' },
        ],
      },
      {
        text: '其他',
        items: [{ text: '常见问题', link: '/faq' }],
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
          button: { buttonText: '搜索手册', buttonAriaLabel: '搜索手册' },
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

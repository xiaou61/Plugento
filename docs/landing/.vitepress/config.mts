import { defineConfig } from 'vitepress'
import { DEMO_SITE, DOCS_SITE, HOME_SITE, MANUAL_SITE, PRODUCT_DESC, REPO, seoHooks } from '../../seo.mts'
import { faqs } from '../faq.mts'

const BASE = '/Plugento/'
const PLUGIN_GUIDE = `${REPO}/blob/master/docs/plugin-development.md`

const seo = seoHooks({
  base: BASE,
  description: PRODUCT_DESC,
  jsonLd(pageData, { url, description }) {
    if (pageData.relativePath !== 'index.md') return null
    return {
      '@context': 'https://schema.org',
      '@graph': [
        {
          '@type': 'Organization',
          '@id': `${HOME_SITE}#org`,
          name: 'Plugento',
          url: HOME_SITE,
          sameAs: [REPO],
          description: PRODUCT_DESC,
        },
        {
          '@type': 'WebSite',
          '@id': `${HOME_SITE}#website`,
          url,
          name: 'Plugento',
          description,
          inLanguage: 'zh-CN',
          publisher: { '@id': `${HOME_SITE}#org` },
        },
        {
          '@type': 'SoftwareApplication',
          name: 'Plugento',
          applicationCategory: 'BusinessApplication',
          operatingSystem: 'Linux, Docker, Windows',
          description,
          url,
          codeRepository: REPO,
          license: 'https://opensource.org/licenses/MIT',
          softwareVersion: '0.0.1-rc.4',
          programmingLanguage: ['Java', 'TypeScript', 'Go'],
          offers: { '@type': 'Offer', price: '0', priceCurrency: 'CNY' },
        },
        {
          '@type': 'FAQPage',
          mainEntity: faqs.map((f) => ({
            '@type': 'Question',
            name: f.q,
            acceptedAnswer: { '@type': 'Answer', text: f.a },
          })),
        },
      ],
    }
  },
})

export default defineConfig({
  ...seo,
  lang: 'zh-CN',
  // 导航栏显示短名；首页完整标题由 index.md frontmatter title 提供
  title: 'Plugento',
  titleTemplate: false,
  description: PRODUCT_DESC,
  base: BASE,
  lastUpdated: true,
  themeConfig: {
    nav: [
      { text: '技术架构', link: DOCS_SITE },
      { text: '业务手册', link: MANUAL_SITE },
      { text: '演示副本', link: DEMO_SITE },
      { text: '插件开发指南', link: PLUGIN_GUIDE },
      { text: 'GitHub', link: REPO },
    ],
    socialLinks: [{ icon: 'github', link: REPO }],
    footer: {
      message: '基于 MIT 许可发布 · 把企业已有系统接成插件，让业务人员用一句话把活干完',
      copyright: 'Copyright © 2026 Plugento',
    },
  },
})

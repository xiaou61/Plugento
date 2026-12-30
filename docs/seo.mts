// 技术架构站与业务手册站共用的 SEO/GEO 元数据：OG / canonical / 每页 description / JSON-LD / sitemap。
// 官网（docs/landing）是自定义 Vite + Three.js 单页站：meta 与 JSON-LD 静态写在 index.html，sitemap 在 public/sitemap.xml。
// 改用自定义域名时需同步改 ORIGIN、两个 VitePress 站 base 与官网 index.html / public 中的绝对地址。
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

export const ORIGIN = 'https://xiaou61.github.io'
export const BASE_ROOT = '/Plugento/'
export const HOME_SITE = ORIGIN + BASE_ROOT
export const DOCS_SITE = HOME_SITE + 'docs/'
export const MANUAL_SITE = HOME_SITE + 'manual/'
export const DEMO_SITE = HOME_SITE + 'demo/'
export const REPO = 'https://github.com/xiaou61/Plugento'

export const PRODUCT_NAME = 'Plugento'
export const PRODUCT_DESC =
  'Plugento 是面向传统企业的插件化 Agent 工作台底座：微内核 + 14 个可替换槽位，把 Excel、OA、ERP、IM 等企业已有系统接成插件，让业务人员用一句话完成跨系统任务；所有工具调用经策略判定、人工确认、产物登记与审计。'

type HeadEntry = [string, Record<string, string>, string?]

interface SeoOptions {
  base: string
  description: string
  /** 返回页面级 JSON-LD；null 表示该页不加 */
  jsonLd?: (pageData: any, info: { url: string; description: string }) => object | null
}

function stripMarkdown(md: string): string {
  const lines: string[] = []
  let inFence = false
  for (const raw of md.split('\n')) {
    const t = raw.trim()
    if (t.startsWith('```')) {
      inFence = !inFence
      continue
    }
    if (inFence || !t || /^(#|>|\||---|!\[|[-*+]\s|\d+\.\s|<\/?[a-z])/i.test(t)) continue
    lines.push(t)
  }
  return lines
    .join(' ')
    .replace(/<[^>]+>/g, '')
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/[`*_~]/g, '')
    .replace(/\{\{[^}]*\}\}/g, '')
    .replace(/\s+/g, ' ')
    .trim()
}

/** 取 markdown 首段作为每页 meta description（spec 页首行多为状态引用块，会跳过） */
export function excerpt(md: string, max = 120): string {
  const body = md.startsWith('---') ? md.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n?/, '') : md
  const text = stripMarkdown(body)
  return text.length > max ? text.slice(0, max - 1) + '…' : text
}

export function routePathOf(pageData: any, rewrites: any): string {
  const rel = rewrites?.map?.[pageData.relativePath] ?? pageData.relativePath
  return rel.replace(/(^|\/)index\.md$/, '$1').replace(/\.md$/, '')
}

export function seoHooks({ base, description: siteDesc, jsonLd }: SeoOptions) {
  const siteUrl = ORIGIN + base
  const ogImage = siteUrl + 'og.png'

  return {
    head: [
      ['link', { rel: 'icon', type: 'image/svg+xml', href: `${base}favicon.svg` }],
      ['link', { rel: 'alternate icon', href: `${base}favicon.ico` }],
      ['link', { rel: 'apple-touch-icon', href: `${base}apple-touch-icon.png` }],
      ['meta', { name: 'author', content: PRODUCT_NAME }],
      ['meta', { name: 'theme-color', content: '#2563eb' }],
    ] as HeadEntry[],

    sitemap: { hostname: siteUrl },

    // 返回 { description } 合并回 pageData：pageData.description 在 transformPageData 之前已由 frontmatter 推断
    transformPageData(pageData: any, ctx: any) {
      const fm = pageData.frontmatter ?? (pageData.frontmatter = {})
      if (!fm.description) {
        let desc = ''
        try {
          const srcDir = ctx?.siteConfig?.srcDir
          if (srcDir) desc = excerpt(readFileSync(join(srcDir, pageData.filePath ?? pageData.relativePath), 'utf-8'))
        } catch {
          // 读不到源文件时回退站点默认描述
        }
        fm.description = desc || siteDesc
      }
      return { description: fm.description }
    },

    transformHead(ctx: any) {
      const { pageData, siteConfig } = ctx
      const title: string = pageData.title || pageData.frontmatter.title || PRODUCT_NAME
      const desc: string = pageData.description || pageData.frontmatter.description || siteDesc
      const url = siteUrl + routePathOf(pageData, siteConfig.rewrites)
      const isHome = url === siteUrl
      const head: HeadEntry[] = [
        ['link', { rel: 'canonical', href: url }],
        ['meta', { property: 'og:type', content: isHome ? 'website' : 'article' }],
        ['meta', { property: 'og:site_name', content: 'Plugento' }],
        ['meta', { property: 'og:title', content: title }],
        ['meta', { property: 'og:description', content: desc }],
        ['meta', { property: 'og:url', content: url }],
        ['meta', { property: 'og:image', content: ogImage }],
        ['meta', { property: 'og:locale', content: 'zh_CN' }],
        ['meta', { name: 'twitter:card', content: 'summary_large_image' }],
        ['meta', { name: 'twitter:title', content: title }],
        ['meta', { name: 'twitter:description', content: desc }],
        ['meta', { name: 'twitter:image', content: ogImage }],
      ]
      const ld = jsonLd?.(pageData, { url, description: desc })
      if (ld) head.push(['script', { type: 'application/ld+json' }, JSON.stringify(ld)])
      return head
    },
  }
}

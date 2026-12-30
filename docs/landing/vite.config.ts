import { defineConfig } from 'vite'

// 官网为自定义静态单页站（Vite + 原生 HTML/CSS/TS，无框架），产物 dist/ 由 docs.yml 合并到 GitHub Pages 根路径 /Plugento/
export default defineConfig({
  base: '/Plugento/',
  build: {
    target: 'es2022',
    assetsInlineLimit: 4096,
  },
})

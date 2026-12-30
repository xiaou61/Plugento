#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

/**
 * 前端产物体积预算（gzip 后 JS 字节）：
 * - 首屏 JS：dist/index.html 入口脚本与 modulepreload 静态 chunk（首次打开即下载）；
 * - 单 chunk：任意 JS 文件（含懒加载）的上限，防止单个包失控；
 * - 合计：含懒加载 chunk 的总量；工作台的公式（KaTeX）与 Mermaid 渲染器按需懒加载、不占首屏，单列合计上限。
 * 超出即失败，防止依赖膨胀或路由拆分被悄悄打回单包。
 */
const budgets = [
  {
    app: 'admin',
    label: '管理端',
    maxInitialGzipBytes: 950_000,
    // Vite 8（Rolldown）把管理端共享 vendor 合并进入口 chunk：首屏 520 KB 仍低于 928 KB 上限，合计（含懒加载）反降至 982 KB，单 chunk 上限 420 KB → 540 KB
    maxChunkGzipBytes: 540_000,
    // 监控大盘按路由懒加载 ECharts 折线图（约 180 KB gzip）、Agent 向导懒加载 Bloub 动效头像（约 33 KB gzip），首屏预算不变
    maxTotalGzipBytes: 1_100_000,
  },
  {
    app: 'web',
    label: '工作台',
    // ADR-0059：空态开场提示 + 顶栏「⋯」溢出菜单增加约 2 KB gzip 首屏代码，首屏与入口单 chunk 预算 480 KB → 490 KB
    // ADR-0086：成员端「我的待审批」页按路由懒加载（ApprovalsPage ~59 KB gzip），首屏不变，合计上限 1600 KB → 1650 KB
    maxInitialGzipBytes: 490_000,
    maxChunkGzipBytes: 490_000,
    maxTotalGzipBytes: 1_650_000,
  },
];

let failed = false;
for (const budget of budgets) {
  const distDir = path.resolve('apps', budget.app, 'dist');
  const assetsDir = path.join(distDir, 'assets');
  const indexHtml = path.join(distDir, 'index.html');
  if (!fs.existsSync(assetsDir) || !fs.existsSync(indexHtml)) {
    console.error(`[bundle-budget] 缺少 ${assetsDir} 或 index.html，请先执行 pnpm -r build`);
    failed = true;
    continue;
  }
  const files = fs.readdirSync(assetsDir).filter((file) => file.endsWith('.js'));
  const sizes = files
    .map((file) => {
      const content = fs.readFileSync(path.join(assetsDir, file));
      return { file, gzipBytes: zlib.gzipSync(content).length };
    })
    .sort((a, b) => b.gzipBytes - a.gzipBytes);
  const byFile = new Map(sizes.map((item) => [item.file, item.gzipBytes]));
  const html = fs.readFileSync(indexHtml, 'utf8');
  const initialFiles = new Set(
    Array.from(html.matchAll(/(?:src|href)="[^"]*\/assets\/([^"]+\.js)"/g), (match) => match[1]),
  );
  const initialGzipBytes = Array.from(initialFiles).reduce((sum, file) => sum + (byFile.get(file) ?? 0), 0);
  const totalGzipBytes = sizes.reduce((sum, item) => sum + item.gzipBytes, 0);
  const largest = sizes[0] ?? { file: '(none)', gzipBytes: 0 };
  const kb = (bytes) => (bytes / 1024).toFixed(1);
  const initialLimit = (budget.maxInitialGzipBytes / 1024).toFixed(0);
  const totalLimit = (budget.maxTotalGzipBytes / 1024).toFixed(0);
  const chunkLimit = (budget.maxChunkGzipBytes / 1024).toFixed(0);
  const ok =
    initialGzipBytes <= budget.maxInitialGzipBytes &&
    totalGzipBytes <= budget.maxTotalGzipBytes &&
    largest.gzipBytes <= budget.maxChunkGzipBytes;
  console.log(
    `[bundle-budget] ${budget.label}(${budget.app}) ${ok ? 'OK' : 'OVER'} · 首屏 JS gzip ${kb(initialGzipBytes)}/${initialLimit} KB · 最大 chunk ${largest.file} ${kb(largest.gzipBytes)}/${chunkLimit} KB · 合计（含懒加载）${kb(totalGzipBytes)}/${totalLimit} KB`,
  );
  if (!ok) failed = true;
}

if (failed) {
  console.error('[bundle-budget] 前端产物体积超出预算，请检查新增依赖或代码拆分。');
  process.exit(1);
}

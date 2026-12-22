#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

/**
 * 前端产物体积预算（gzip 后 JS 字节）：
 * 构建后检查管理端 / 工作台的总体与单 chunk 体积，超出即失败，防止路由拆分被悄悄打回单包。
 */
const budgets = [
  { app: 'admin', label: '管理端', maxTotalGzipBytes: 950_000, maxChunkGzipBytes: 420_000 },
  { app: 'web', label: '工作台', maxTotalGzipBytes: 480_000, maxChunkGzipBytes: 480_000 },
];

let failed = false;
for (const budget of budgets) {
  const assetsDir = path.resolve('apps', budget.app, 'dist', 'assets');
  if (!fs.existsSync(assetsDir)) {
    console.error(`[bundle-budget] 缺少 ${assetsDir}，请先执行 pnpm -r build`);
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
  const totalGzipBytes = sizes.reduce((sum, item) => sum + item.gzipBytes, 0);
  const largest = sizes[0] ?? { file: '(none)', gzipBytes: 0 };
  const totalKb = (totalGzipBytes / 1024).toFixed(1);
  const largestKb = (largest.gzipBytes / 1024).toFixed(1);
  const totalLimit = (budget.maxTotalGzipBytes / 1024).toFixed(0);
  const chunkLimit = (budget.maxChunkGzipBytes / 1024).toFixed(0);
  const ok = totalGzipBytes <= budget.maxTotalGzipBytes && largest.gzipBytes <= budget.maxChunkGzipBytes;
  console.log(
    `[bundle-budget] ${budget.label}(${budget.app}) ${ok ? 'OK' : 'OVER'} · JS gzip 合计 ${totalKb}/${totalLimit} KB · 最大 chunk ${largest.file} ${largestKb}/${chunkLimit} KB`,
  );
  if (!ok) failed = true;
}

if (failed) {
  console.error('[bundle-budget] 前端产物体积超出预算，请检查新增依赖或代码拆分。');
  process.exit(1);
}

#!/usr/bin/env node
// SLO 发版门禁（ADR-0078 / ADR-0094）：读取 k6 --summary-export 的 JSON，按 SLO v1 阈值判定通过/失败。
//
// 用法：
//   k6 run scripts/loadtest/k6-chat-flow.js --summary-export reports/smoke.json ...
//   node scripts/loadtest/check-slo.mjs reports/smoke.json
//
// 阈值（与 scripts/loadtest/slo-baseline.md 一致，可用环境变量覆盖）：
//   SLO_CHECKS_RATE            默认 0.99   （checks rate ≥）
//   SLO_FLOW_FAIL_RATE         默认 0.01   （chat_flow_fail_rate rate <）
//   SLO_RUN_START_P95_MS       默认 2000   （run_start_duration p95 <）
//   SLO_RUN_TERMINAL_P95_MS    默认 30000  （run_terminal_duration p95 <，存在该指标时校验）
// 退出码：0 通过（含指标缺失但非核心场景的警告）；1 存在阈值违规或无法读取报告。

import { readFileSync } from 'node:fs';

const args = process.argv.slice(2);
if (args.length === 0 || args.includes('-h') || args.includes('--help')) {
  console.error('用法：node scripts/loadtest/check-slo.mjs <k6-summary-export.json>');
  process.exit(args.includes('-h') || args.includes('--help') ? 0 : 1);
}

let summary;
try {
  summary = JSON.parse(readFileSync(args[0], 'utf8'));
} catch (e) {
  console.error(`无法读取 k6 summary JSON：${args[0]}（${e.message}）`);
  process.exit(1);
}
if (summary && summary.root_group && !summary.metrics) {
  summary = summary.root_group;
}
const metrics = summary?.metrics ?? {};
const num = (name, fallback) => {
  const raw = process.env[name];
  if (raw === undefined || raw === '') return fallback;
  const parsed = Number(raw);
  if (!Number.isFinite(parsed)) {
    console.error(`环境变量 ${name}=${raw} 不是数字`);
    process.exit(1);
  }
  return parsed;
};

const checks = [
  {
    metric: 'checks',
    kind: 'rate',
    op: '>=',
    limit: num('SLO_CHECKS_RATE', 0.99),
    required: true,
    label: 'checks rate',
  },
  {
    metric: 'chat_flow_fail_rate',
    kind: 'rate',
    op: '<',
    limit: num('SLO_FLOW_FAIL_RATE', 0.01),
    required: true,
    label: 'chat_flow_fail_rate',
  },
  {
    metric: 'run_start_duration',
    kind: 'p95',
    op: '<',
    limit: num('SLO_RUN_START_P95_MS', 2000),
    required: true,
    label: 'run_start_duration p95 (ms)',
  },
  {
    metric: 'run_terminal_duration',
    kind: 'p95',
    op: '<',
    limit: num('SLO_RUN_TERMINAL_P95_MS', 30000),
    required: false,
    label: 'run_terminal_duration p95 (ms)',
  },
];

let failed = 0;
for (const check of checks) {
  const metric = metrics[check.metric];
  const values = metric?.values ?? metric?.value ?? null;
  let actual = null;
  if (typeof values === 'number') {
    actual = values;
  } else if (values && typeof values === 'object') {
    actual = check.kind === 'rate' ? values.rate : values['p(95)'];
  }
  if (actual === null || actual === undefined || !Number.isFinite(Number(actual))) {
    if (check.required) {
      console.error(`FAIL  ${check.label}: 报告中缺少指标 ${check.metric}`);
      failed++;
    } else {
      console.warn(`SKIP  ${check.label}: 报告中缺少指标 ${check.metric}（非 chat 场景除外）`);
    }
    continue;
  }
  const value = Number(actual);
  const ok = check.op === '>=' ? value >= check.limit : value < check.limit;
  const line = `${ok ? 'PASS' : 'FAIL'}  ${check.label}: ${value} (要求 ${check.op} ${check.limit})`;
  if (ok) {
    console.log(line);
  } else {
    console.error(line);
    failed++;
  }
}

if (failed > 0) {
  console.error(`SLO 门禁失败：${failed} 项阈值违规`);
  process.exit(1);
}
console.log('SLO 门禁通过');

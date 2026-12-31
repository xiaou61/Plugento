#!/usr/bin/env node
// 容量与拐点报告（ADR-0098）：读取多个 k6 --summary-export JSON（smoke/ramp/soak），
// 汇总每阶段 VUs、吞吐、check 通过率、流程失败率、run_start P50/P95/P99 与终态 P95，
// 按 SLO 阈值识别首个违规阶段作为「拐点」，输出 Markdown 报告（--json 输出 JSON）。
//
// 用法：
//   node scripts/loadtest/analyze-capacity.mjs reports/smoke.json reports/ramp-50.json reports/ramp-100.json \
//     [--out reports/capacity-report.md] [--strict] [--json]
//
// 阈值可用环境变量覆盖（与 check-slo.mjs / slo-baseline.md 一致）：
//   CAPACITY_CHECKS_RATE_MIN      默认 0.99
//   CAPACITY_FLOW_FAIL_RATE_MAX   默认 0.01
//   CAPACITY_START_P95_MAX_MS     默认 2000
//   CAPACITY_TERMINAL_P95_MAX_MS  默认 30000
//   CAPACITY_HTTP_FAIL_RATE_MAX   默认 0.01
// 退出码：0 正常产出报告（默认）；--strict 时存在拐点或读取失败返回 1。

import { readFileSync, writeFileSync } from 'node:fs';
import { basename } from 'node:path';
import { pathToFileURL } from 'node:url';

const DEFAULT_LIMITS = {
  checksRateMin: 0.99,
  flowFailRateMax: 0.01,
  startP95MaxMs: 2000,
  terminalP95MaxMs: 30000,
  httpFailRateMax: 0.01,
};

function envNumber(env, name, fallback) {
  const raw = env?.[name];
  if (raw === undefined || raw === '') return fallback;
  const parsed = Number(raw);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function limitsFromEnv(env = process.env) {
  return {
    checksRateMin: envNumber(env, 'CAPACITY_CHECKS_RATE_MIN', DEFAULT_LIMITS.checksRateMin),
    flowFailRateMax: envNumber(env, 'CAPACITY_FLOW_FAIL_RATE_MAX', DEFAULT_LIMITS.flowFailRateMax),
    startP95MaxMs: envNumber(env, 'CAPACITY_START_P95_MAX_MS', DEFAULT_LIMITS.startP95MaxMs),
    terminalP95MaxMs: envNumber(env, 'CAPACITY_TERMINAL_P95_MAX_MS', DEFAULT_LIMITS.terminalP95MaxMs),
    httpFailRateMax: envNumber(env, 'CAPACITY_HTTP_FAIL_RATE_MAX', DEFAULT_LIMITS.httpFailRateMax),
  };
}

function metric(summary, name) {
  const m = summary?.metrics?.[name];
  return m && typeof m === 'object' ? m : null;
}

function metricValue(summary, name, keys) {
  const m = metric(summary, name);
  if (!m) return null;
  const values = m.values ?? {};
  for (const key of keys) {
    const value = values[key];
    if (typeof value === 'number' && Number.isFinite(value)) return value;
  }
  return null;
}

function round(value, digits = 1) {
  if (value == null || !Number.isFinite(value)) return null;
  const factor = 10 ** digits;
  return Math.round(value * factor) / factor;
}

/** 解析单个 k6 summary JSON（兼容 summary-export 的顶层与 root_group 包装）。 */
export function parseSummary(filePath, summary) {
  if (summary && summary.root_group && !summary.metrics) {
    summary = summary.root_group;
  }
  const metrics = summary?.metrics ?? {};
  const name = basename(filePath).replace(/\.json$/i, '');
  const vus =
    metricValue(summary, 'vus', ['max', 'value']) ??
    metricValue(summary, 'vus_max', ['max', 'value']) ??
    null;
  const iterations = metricValue(summary, 'iterations', ['count', 'value']);
  const httpReqs = metricValue(summary, 'http_reqs', ['count', 'value']);
  const testDurationMs = summary?.state?.testRunDurationMs ?? null;
  const httpRate = httpReqs != null && testDurationMs ? (httpReqs / testDurationMs) * 1000 : null;
  const runStart = metrics.run_start_duration?.values ?? null;
  const runTerminal = metrics.run_terminal_duration?.values ?? null;
  const checks = metrics.checks?.values ?? null;
  const flowFail = metrics.chat_flow_fail_rate?.values ?? null;
  const httpFailed = metrics.http_req_failed?.values ?? null;
  const dropped = metrics.dropped_iterations?.values ?? null;
  return {
    file: filePath,
    name,
    vus,
    durationMs: testDurationMs,
    iterations,
    httpRate: round(httpRate),
    checksRate: round(checks?.rate, 4),
    flowFailRate: round(flowFail?.rate, 4),
    startP50Ms: round(runStart?.med),
    startP95Ms: round(runStart?.['p(95)']),
    startP99Ms: round(runStart?.['p(99)']),
    terminalP50Ms: round(runTerminal?.med),
    terminalP95Ms: round(runTerminal?.['p(95)']),
    terminalP99Ms: round(runTerminal?.['p(99)']),
    httpFailRate: round(httpFailed?.rate, 4),
    droppedIterations: dropped?.count ?? null,
    hasFlow: Boolean(runStart || runTerminal || checks),
  };
}

/** 按 VU 升序排列阶段（无 VUs 时按文件名）。 */
export function sortStages(stages) {
  return [...stages].sort((a, b) => {
    if (a.vus != null && b.vus != null && a.vus !== b.vus) return a.vus - b.vus;
    if (a.vus != null && b.vus == null) return -1;
    if (a.vus == null && b.vus != null) return 1;
    return a.name.localeCompare(b.name);
  });
}

/** 判定单阶段是否违规或饱和，返回原因列表。 */
export function stageViolations(stage, limits = DEFAULT_LIMITS) {
  const reasons = [];
  if (stage.checksRate != null && stage.checksRate < limits.checksRateMin) {
    reasons.push(`checks 通过率 ${stage.checksRate} < ${limits.checksRateMin}`);
  }
  if (stage.flowFailRate != null && stage.flowFailRate >= limits.flowFailRateMax) {
    reasons.push(`流程失败率 ${stage.flowFailRate} >= ${limits.flowFailRateMax}`);
  }
  if (stage.startP95Ms != null && stage.startP95Ms >= limits.startP95MaxMs) {
    reasons.push(`run_start P95 ${stage.startP95Ms}ms >= ${limits.startP95MaxMs}ms`);
  }
  if (stage.terminalP95Ms != null && stage.terminalP95Ms >= limits.terminalP95MaxMs) {
    reasons.push(`run_terminal P95 ${stage.terminalP95Ms}ms >= ${limits.terminalP95MaxMs}ms`);
  }
  if (stage.httpFailRate != null && stage.httpFailRate >= limits.httpFailRateMax) {
    reasons.push(`HTTP 失败率 ${stage.httpFailRate} >= ${limits.httpFailRateMax}`);
  }
  if (stage.droppedIterations != null && stage.droppedIterations > 0) {
    reasons.push(`dropped_iterations=${stage.droppedIterations}`);
  }
  return reasons;
}

/** 生成容量与拐点分析：首个违规阶段即拐点；提供其余阶段安全上界参考。 */
export function analyze(stages, limits = DEFAULT_LIMITS) {
  const sorted = sortStages(stages);
  const rows = sorted.map((stage) => ({
    ...stage,
    violations: stageViolations(stage, limits),
  }));
  const kneeIndex = rows.findIndex((row) => row.violations.length > 0);
  const knee = kneeIndex >= 0 ? rows[kneeIndex] : null;
  const safeMaxVus = kneeIndex > 0 ? rows[kneeIndex - 1].vus : kneeIndex < 0 ? rows[rows.length - 1]?.vus ?? null : null;
  const soak = rows.find((row) => /soak/i.test(row.name)) ?? null;
  return {
    generatedAt: new Date().toISOString(),
    limits,
    stages: rows,
    knee: knee
      ? { name: knee.name, vus: knee.vus, reasons: knee.violations }
      : null,
    safeMaxVus,
    soak,
  };
}

function cell(value, suffix = '') {
  if (value == null) return '—';
  return `${value}${suffix}`;
}

/** 渲染 Markdown 报告（供粘贴到 slo-baseline.md / Issue / 发布检查表）。 */
export function renderMarkdown(report) {
  const lines = [];
  lines.push('# 容量与拐点报告（ADR-0098）');
  lines.push('');
  lines.push(`生成时间：${report.generatedAt}`);
  lines.push('');
  lines.push(
    `阈值：checks ≥ ${report.limits.checksRateMin}，流程失败率 < ${report.limits.flowFailRateMax}，` +
      `run_start P95 < ${report.limits.startP95MaxMs}ms，run_terminal P95 < ${report.limits.terminalP95MaxMs}ms，` +
      `HTTP 失败率 < ${report.limits.httpFailRateMax}`,
  );
  lines.push('');
  lines.push('| 阶段 | VUs | 迭代数 | 吞吐 req/s | checks 通过率 | 流程失败率 | run_start P50/P95/P99 (ms) | run_terminal P95 (ms) | HTTP 失败率 | 结论 |');
  lines.push('| --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- |');
  for (const row of report.stages) {
    const verdict = row.violations.length === 0 ? '通过' : `违规：${row.violations.join('；')}`;
    lines.push(
      `| ${row.name} | ${cell(row.vus)} | ${cell(row.iterations)} | ${cell(row.httpRate)} | ` +
        `${cell(row.checksRate)} | ${cell(row.flowFailRate)} | ` +
        `${cell(row.startP50Ms)} / ${cell(row.startP95Ms)} / ${cell(row.startP99Ms)} | ` +
        `${cell(row.terminalP95Ms)} | ${cell(row.httpFailRate)} | ${verdict} |`,
    );
  }
  lines.push('');
  if (report.knee) {
    lines.push(
      `**拐点阶段：${report.knee.name}（VUs=${report.knee.vus ?? '—'}）** —— ${report.knee.reasons.join('；')}。` +
        `建议容量上界：${report.safeMaxVus != null ? `${report.safeMaxVus} VUs` : '需从最低档重新评估'}。`,
    );
  } else if (report.stages.length > 0) {
    lines.push(`**未发现拐点**：全部阶段满足阈值；当前最高验证档位 ${report.safeMaxVus ?? '—'} VUs。`);
  } else {
    lines.push('未读取到阶段数据。');
  }
  if (report.soak) {
    lines.push('');
    const soak = report.soak;
    lines.push(
      `Soak 稳定性：${soak.name}（VUs=${soak.vus ?? '—'}）流程失败率 ${cell(soak.flowFailRate)}、` +
        `run_start P95 ${cell(soak.startP95Ms, 'ms')}、违规 ${soak.violations.length === 0 ? '无' : soak.violations.join('；')}。` +
        ' 仍需结合执行机内存/GC/连接池监控确认长稳。',
    );
  }
  lines.push('');
  lines.push('> 本报告仅汇总 k6 summary 指标；真实多人隔离环境的拐点结论由运维在执行后按报告模板补入 `slo-baseline.md`。');
  return lines.join('\n');
}

function main(argv) {
  const files = [];
  let outPath = null;
  let strict = false;
  let json = false;
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--out') {
      outPath = argv[++i] ?? null;
    } else if (arg === '--strict') {
      strict = true;
    } else if (arg === '--json') {
      json = true;
    } else if (arg === '-h' || arg === '--help') {
      console.error(
        '用法：node scripts/loadtest/analyze-capacity.mjs <k6-summary.json>... [--out report.md] [--strict] [--json]',
      );
      return 0;
    } else if (arg.startsWith('-')) {
      console.error(`未知参数：${arg}`);
      return 1;
    } else {
      files.push(arg);
    }
  }
  if (files.length === 0) {
    console.error('至少提供一个 k6 summary JSON 文件');
    return 1;
  }
  const stages = [];
  for (const file of files) {
    try {
      stages.push(parseSummary(file, JSON.parse(readFileSync(file, 'utf8'))));
    } catch (e) {
      console.error(`无法读取 k6 summary JSON：${file}（${e.message}）`);
      return 1;
    }
  }
  const report = analyze(stages, limitsFromEnv(process.env));
  const output = json ? JSON.stringify(report, null, 2) : renderMarkdown(report);
  if (outPath) {
    writeFileSync(outPath, `${output}\n`, 'utf8');
    console.error(`已生成容量报告：${outPath}`);
  } else {
    console.log(output);
  }
  if (strict && report.knee) {
    return 1;
  }
  return 0;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exit(main(process.argv.slice(2)));
}

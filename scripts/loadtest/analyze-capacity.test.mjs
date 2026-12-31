import test from 'node:test';
import assert from 'node:assert/strict';
import { analyze, limitsFromEnv, parseSummary, renderMarkdown, stageViolations } from './analyze-capacity.mjs';

function summary({ vus, checksRate = 1, flowFailRate = 0, p95 = 300, p99 = 500, terminalP95 = 1200, httpFail = 0, dropped = 0 }) {
  return {
    state: { testRunDurationMs: 60000 },
    metrics: {
      vus: { values: { max: vus, value: vus } },
      iterations: { values: { count: vus * 10 } },
      http_reqs: { values: { count: vus * 50 } },
      checks: { values: { rate: checksRate } },
      chat_flow_fail_rate: { values: { rate: flowFailRate } },
      http_req_failed: { values: { rate: httpFail } },
      dropped_iterations: { values: { count: dropped } },
      run_start_duration: { values: { med: p95 / 2, 'p(95)': p95, 'p(99)': p99 } },
      run_terminal_duration: { values: { med: terminalP95 / 2, 'p(95)': terminalP95, 'p(99)': terminalP95 * 1.2 } },
    },
  };
}

test('parseSummary 提取 VUs、吞吐、分位数与通过率，并兼容 root_group 包装', () => {
  const parsed = parseSummary('reports/ramp-50.json', summary({ vus: 50, checksRate: 0.995, p95: 800 }));
  assert.equal(parsed.name, 'ramp-50');
  assert.equal(parsed.vus, 50);
  assert.equal(parsed.iterations, 500);
  assert.equal(parsed.httpRate, 41.7);
  assert.equal(parsed.startP95Ms, 800);
  assert.equal(parsed.checksRate, 0.995);
  assert.equal(parsed.hasFlow, true);

  const wrapped = parseSummary('smoke.json', { root_group: summary({ vus: 5 }) });
  assert.equal(wrapped.vus, 5);
  assert.equal(wrapped.name, 'smoke');
});

test('analyze 按 VU 排序并识别首个违规阶段为拐点', () => {
  const stages = [
    parseSummary('ramp-100.json', summary({ vus: 100, checksRate: 0.90, flowFailRate: 0.12, p95: 2600 })),
    parseSummary('smoke.json', summary({ vus: 5 })),
    parseSummary('ramp-50.json', summary({ vus: 50, checksRate: 0.995, p95: 900 })),
  ];
  const report = analyze(stages, limitsFromEnv({}));
  assert.deepEqual(report.stages.map((s) => s.name), ['smoke', 'ramp-50', 'ramp-100']);
  assert.ok(report.knee);
  assert.equal(report.knee.name, 'ramp-100');
  assert.equal(report.knee.vus, 100);
  assert.equal(report.safeMaxVus, 50);
  assert.ok(report.knee.reasons.some((r) => r.includes('checks')));
  assert.ok(report.knee.reasons.some((r) => r.includes('run_start P95')));
  assert.equal(report.stages[1].violations.length, 0);
});

test('未违规时 knee 为空，soak 阶段被单独识别', () => {
  const stages = [
    parseSummary('smoke.json', summary({ vus: 5 })),
    parseSummary('soak-30m.json', summary({ vus: 20, flowFailRate: 0.001, p95: 700 })),
  ];
  const report = analyze(stages, limitsFromEnv({}));
  assert.equal(report.knee, null);
  assert.equal(report.safeMaxVus, 20);
  assert.equal(report.soak.name, 'soak-30m');
  const md = renderMarkdown(report);
  assert.ok(md.includes('未发现拐点'));
  assert.ok(md.includes('Soak 稳定性'));
});

test('stageViolations：终态 P95、HTTP 失败率、dropped_iterations 与环境变量阈值覆盖', () => {
  const stage = parseSummary(
    'ramp-200.json',
    summary({ vus: 200, terminalP95: 31000, httpFail: 0.02, dropped: 3 }),
  );
  const reasons = stageViolations(stage, limitsFromEnv({}));
  assert.ok(reasons.some((r) => r.includes('run_terminal P95')));
  assert.ok(reasons.some((r) => r.includes('HTTP 失败率')));
  assert.ok(reasons.some((r) => r.includes('dropped_iterations')));
  const relaxed = limitsFromEnv({ CAPACITY_TERMINAL_P95_MAX_MS: '60000', CAPACITY_HTTP_FAIL_RATE_MAX: '0.5' });
  const relaxedReasons = stageViolations(stage, relaxed);
  assert.ok(!relaxedReasons.some((r) => r.includes('run_terminal P95')));
  assert.ok(!relaxedReasons.some((r) => r.includes('HTTP 失败率')));
});

test('renderMarkdown 包含阶段表、拐点与建议容量上界', () => {
  const report = analyze(
    [
      parseSummary('ramp-50.json', summary({ vus: 50 })),
      parseSummary('ramp-100.json', summary({ vus: 100, flowFailRate: 0.05 })),
    ],
    limitsFromEnv({}),
  );
  const md = renderMarkdown(report);
  assert.ok(md.includes('| ramp-50 | 50 |'));
  assert.ok(md.includes('拐点阶段：ramp-100（VUs=100）'));
  assert.ok(md.includes('建议容量上界：50 VUs'));
});

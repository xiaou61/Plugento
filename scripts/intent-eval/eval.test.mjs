// 意图与澄清评测脚本自检（不调用模型）：node --test scripts/intent-eval/eval.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  evaluate,
  evaluateTool,
  formatSummary,
  formatToolSummary,
  suggestThreshold,
  validateAskUserQuestion,
} from './eval.mjs';

const samples = [
  {
    id: 'a',
    category: '缺关键信息',
    input: '帮我核对一下对账差异',
    expect: { clarifyExpected: true, options: ['月份'], intentKeywords: ['对账'], referenceQuestion: '哪个月份？' },
  },
  {
    id: 'b',
    category: '明确指令',
    input: '把上月对账差异导出为 Excel',
    expect: { clarifyExpected: false, options: [], intentKeywords: ['导出', 'Excel'], referenceQuestion: '' },
  },
  {
    id: 'c',
    category: '闲聊',
    input: '你好',
    expect: { clarifyExpected: false, options: [], intentKeywords: [], referenceQuestion: '' },
  },
];

const askArgs = JSON.stringify({
  questions: [
    {
      header: '对账月份',
      question: '请问要对账哪个月份？',
      options: [{ label: '上月' }, { label: '本月' }],
    },
  ],
});

test('tool 模式：有效提问计入 recall，非法参数与请求错误分别统计', () => {
  const predictions = new Map([
    ['a', { toolCalls: [{ name: 'ask_user_question', arguments: askArgs }], latencyMs: 1200, error: '' }],
    ['b', { toolCalls: [], latencyMs: 800, error: '' }],
    ['c', { toolCalls: [{ name: 'ask_user_question', arguments: 'not-json' }], latencyMs: 500, error: '' }],
  ]);
  const result = evaluateTool(samples, predictions, { maxQuestions: 1 });
  assert.equal(result.summary.clarify.expectedAsk, 1);
  assert.equal(result.summary.clarify.asked, 1);
  assert.equal(result.summary.clarify.recall, 1);
  assert.equal(result.summary.clarify.falseAskRate, 0);
  assert.equal(result.summary.questions.avgQuestionsPerAsk, 1);
  assert.equal(result.summary.extraModelCalls, 0);
  assert.equal(result.summary.coverage.samples, 1);
  assert.equal(result.summary.coverage.hits, 1);
  assert.equal(result.summary.failures.parseFailures, 1);
  assert.equal(result.summary.failures.validationFailures, 0);
  assert.equal(result.summary.failures.requestErrors, 0);
  assert.equal(result.summary.latency.avgMs, 833);
  assert.ok(result.failures.some((failure) => failure.type === 'parse_error'));
  assert.match(formatToolSummary(result), /应问提问率 recall: 1\.000 \(1\/1\)/);
});

test('tool 模式：字段校验与 maxQuestions 上限按平台规则判定', () => {
  assert.equal(validateAskUserQuestion(askArgs, 1).ok, true);
  assert.equal(validateAskUserQuestion(askArgs, 0).ok, false);
  assert.equal(validateAskUserQuestion('{"questions":[]}', 1).ok, false);
  assert.equal(
    validateAskUserQuestion(
      '{"questions":[{"question":"问一"},{"question":"问二"}]}',
      1,
    ).ok,
    false,
  );
  assert.equal(
    validateAskUserQuestion(
      '{"questions":[{"question":"问一","options":[{"label":"唯一选项"}]}]}',
      1,
    ).ok,
    false,
  );
  assert.equal(validateAskUserQuestion('{"questions":[{"question":"问一","header":"超过十二个字的标题会被拒绝"}]}', 1).ok, false);

  const predictions = new Map([
    ['a', { toolCalls: [{ name: 'ask_user_question', arguments: '{"questions":[]}' }], latencyMs: 10, error: '' }],
    ['b', { toolCalls: [], latencyMs: 10, error: 'HTTP 503' }],
    ['c', { toolCalls: [], latencyMs: 10, error: '' }],
  ]);
  const result = evaluateTool(samples, predictions, { maxQuestions: 1 });
  assert.equal(result.summary.clarify.asked, 0);
  assert.equal(result.summary.clarify.recall, 0);
  assert.equal(result.summary.failures.validationFailures, 1);
  assert.equal(result.summary.failures.requestErrors, 1);
  assert.equal(result.failures.some((failure) => failure.type === 'request_error'), true);
  assert.equal(result.failures.some((failure) => failure.type === 'missed_clarify'), true);
});

test('signal 模式：保留 v1 指标并给出阈值校准建议', () => {
  const predictions = new Map([
    [
      'a',
      {
        output: '{"intent":"核对对账差异","confidence":40,"ambiguous":true,"missing":["月份"],"clarifyQuestion":"哪个月份？"}',
        latencyMs: 1200,
        error: '',
      },
    ],
    [
      'b',
      {
        output: '{"intent":"导出上月对账差异","confidence":85,"ambiguous":false,"missing":[],"clarifyQuestion":""}',
        latencyMs: 800,
        error: '',
      },
    ],
    ['c', { output: '不是 JSON', latencyMs: 500, error: '' }],
  ]);
  const result = evaluate(samples, predictions, { minConfidence: 60 });
  assert.equal(result.summary.clarify.recall, 1);
  assert.equal(result.summary.clarify.falseAskRate, 0);
  assert.equal(result.summary.intentKeywords.hitRate, 1);
  assert.equal(result.summary.failures.parseFailureRate, 0.3333);
  assert.equal(result.summary.latency.avgMs, 833);
  const suggested = result.summary.calibration.suggestedThreshold;
  assert.ok(suggested);
  assert.equal(typeof suggested.threshold, 'number');
  assert.equal(suggested.accuracy, 1);
  assert.equal(suggestThreshold(samples, predictions).evaluated, 2);
  assert.match(formatSummary(result), /建议阈值（校准扫描）/);
});

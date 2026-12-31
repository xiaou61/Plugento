import { useEffect, useState } from 'react';
import { App as AntApp, Button, Flex, ReloadOutlined, Select, Table, Tag, Typography } from '@plugento/ui';
import { errorText, formatNumber } from '../../shared/format';
import { ListPanel } from '../../shared/ui';
import { useAdminRefreshToken } from '../../shared/hooks';
import { performanceApi } from './api';
import type { AgentPerf, ModelPerf, PerformanceOverviewView, SloThreshold } from './types';
import './perf.css';

const WINDOW_OPTIONS = [
  { value: 15, label: '最近 15 分钟' },
  { value: 60, label: '最近 1 小时' },
  { value: 360, label: '最近 6 小时' },
  { value: 1440, label: '最近 24 小时' },
];

function ms(value: number | null | undefined): string {
  if (value == null || Number.isNaN(value)) return '—';
  if (value < 1000) return `${Math.round(value)} ms`;
  if (value < 60_000) return `${(value / 1000).toFixed(1)} s`;
  return `${(value / 60_000).toFixed(1)} min`;
}

function num(value: number | null | undefined): string {
  return formatNumber(Math.round(value ?? 0));
}

export default function PerformancePage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [windowMinutes, setWindowMinutes] = useState(60);
  const [reloadKey, setReloadKey] = useState(0);
  const [data, setData] = useState<PerformanceOverviewView | null>(null);
  const [loading, setLoading] = useState(false);

  async function load(silent = false) {
    if (!silent) setLoading(true);
    try {
      const view = await performanceApi.overview(windowMinutes);
      setData(view);
    } catch (e) {
      if (!silent) message.error(errorText(e, '加载性能指标失败'));
    } finally {
      if (!silent) setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void load(true);
    }, 5000);
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [windowMinutes, refreshToken, reloadKey]);

  const runs = data?.runs;
  const breakdown = data?.breakdown;

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div className="plugento-perf-filters">
        <Select
          style={{ width: 150 }}
          value={windowMinutes}
          options={WINDOW_OPTIONS}
          onChange={(value) => setWindowMinutes(Number(value))}
          aria-label="统计窗口"
        />
        <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => setReloadKey((key) => key + 1)}>
          刷新
        </Button>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          每 5 秒自动刷新 · 样本上限 2000 条 · 阈值来自 plugento.observability.slo（默认对齐 SLO v1）
        </Typography.Text>
      </div>

      <div className="plugento-perf-summary">
        <div className="plugento-perf-card">
          <span className="plugento-perf-label">Run 样本 / 成功率</span>
          <span className="plugento-perf-value">
            {num(runs?.samples)} <span className="plugento-perf-hint">/ {runs?.successRate ?? 0}%</span>
          </span>
          <span className="plugento-perf-hint">失败率 {runs?.failureRatePercent ?? 0}%</span>
        </div>
        <div className="plugento-perf-card">
          <span className="plugento-perf-label">Run 耗时 P50 / P95 / P99</span>
          <span className="plugento-perf-value">{ms(runs?.durationMs?.p95)}</span>
          <span className="plugento-perf-hint">
            P50 {ms(runs?.durationMs?.p50)} · P99 {ms(runs?.durationMs?.p99)}
          </span>
        </div>
        <div className="plugento-perf-card">
          <span className="plugento-perf-label">首 Token 延迟（TTFT）P95</span>
          <span className="plugento-perf-value">{ms(runs?.ttftMs?.p95)}</span>
          <span className="plugento-perf-hint">
            P50 {ms(runs?.ttftMs?.p50)} · 样本 {num(runs?.ttftMs?.samples)}
          </span>
        </div>
        <div className="plugento-perf-card">
          <span className="plugento-perf-label">单次平均 Prompt / Cached</span>
          <span className="plugento-perf-value">
            {num(runs?.avgPromptTokens)} <span className="plugento-perf-hint">/ {num(runs?.avgCachedTokens)}</span>
          </span>
          <span className="plugento-perf-hint">
            Completion 平均 {num(runs?.avgCompletionTokens)} · 前缀缓存命中率 {runs?.cacheHitRatePercent ?? 0}%
          </span>
        </div>
        <div className="plugento-perf-card">
          <span className="plugento-perf-label">LLM / 工具耗时分解（每次 Run 平均）</span>
          <span className="plugento-perf-value">
            {ms(breakdown?.avgLlmMs)} <span className="plugento-perf-hint">/ {ms(breakdown?.avgToolMs)}</span>
          </span>
          <span className="plugento-perf-hint">
            {breakdown?.traceAvailable
              ? `LLM ${breakdown.llmSharePercent}% · 工具 ${breakdown.toolSharePercent}%`
              : 'Trace 存储不可用'}
          </span>
        </div>
      </div>

      <ListPanel
        title="SLO 判定"
        hint={data?.sloBreached ? '存在超过阈值的 SLO 项，请关注红色卡片' : '当前窗口内 SLO 全部达标或样本不足'}
      >
        <div className="plugento-perf-slos">
          {(data?.slos ?? []).map((item: SloThreshold) => (
            <div key={item.key} className={`plugento-perf-slo${item.breached ? ' is-breach' : ''}`}>
              <div className="plugento-perf-slo-title">
                <span>{item.label}</span>
                <Tag color={item.breached ? 'red' : 'green'}>{item.breached ? '超阈值' : '达标'}</Tag>
              </div>
              <div className="plugento-perf-slo-value">
                {item.unit === 'ms' ? ms(item.actual) : `${item.actual}${item.unit === '%' ? '%' : ` ${item.unit}`}`}
              </div>
              <span className="plugento-perf-hint">
                阈值：
                {item.unit === 'ms' ? ms(item.target) : `${item.target}${item.unit === '%' ? '%' : ` ${item.unit}`}`}
              </span>
            </div>
          ))}
        </div>
      </ListPanel>

      <ListPanel title="按模型" hint="每次模型调用耗时分位数（usage_records.latency_ms）与 TTFT / 缓存 token 均值">
        <Table<ModelPerf>
          rowKey="model"
          size="small"
          pagination={false}
          dataSource={data?.models ?? []}
          columns={[
            { title: '模型', dataIndex: 'model', ellipsis: true },
            { title: '请求数', dataIndex: 'requests', width: 90, align: 'right', render: (_, r) => num(r.requests) },
            { title: 'P50', width: 100, align: 'right', render: (_, r) => ms(r.latencyMs.p50) },
            { title: 'P95', width: 100, align: 'right', render: (_, r) => ms(r.latencyMs.p95) },
            { title: 'P99', width: 100, align: 'right', render: (_, r) => ms(r.latencyMs.p99) },
            { title: '平均 TTFT', width: 110, align: 'right', render: (_, r) => ms(r.avgTtftMs) },
            { title: 'Prompt', width: 100, align: 'right', render: (_, r) => num(r.avgPromptTokens) },
            { title: 'Cached', width: 100, align: 'right', render: (_, r) => num(r.avgCachedTokens) },
            {
              title: '缓存命中率',
              width: 110,
              align: 'right',
              render: (_, r) => `${r.cacheHitRatePercent ?? 0}%`,
            },
          ]}
        />
      </ListPanel>

      <ListPanel
        title="按 Agent"
        hint="Run 耗时分位数（runs.started_at/finished_at）与模型调用的 TTFT / Prompt / Cached 均值"
      >
        <Table<AgentPerf>
          rowKey={(r) => `${r.agentProfileId ?? 'none'}`}
          size="small"
          pagination={false}
          dataSource={data?.agents ?? []}
          columns={[
            { title: 'Agent', dataIndex: 'name', ellipsis: true },
            { title: 'Run 数', dataIndex: 'runs', width: 90, align: 'right', render: (_, r) => num(r.runs) },
            { title: '成功率', width: 90, align: 'right', render: (_, r) => `${r.successRate}%` },
            { title: 'P50', width: 100, align: 'right', render: (_, r) => ms(r.durationMs.p50) },
            { title: 'P95', width: 100, align: 'right', render: (_, r) => ms(r.durationMs.p95) },
            { title: 'P99', width: 100, align: 'right', render: (_, r) => ms(r.durationMs.p99) },
            { title: '平均 TTFT', width: 110, align: 'right', render: (_, r) => ms(r.avgTtftMs) },
            { title: 'Prompt 均值', width: 120, align: 'right', render: (_, r) => num(r.avgPromptTokens) },
            { title: 'Cached 均值', width: 120, align: 'right', render: (_, r) => num(r.avgCachedTokens) },
          ]}
        />
      </ListPanel>
    </Flex>
  );
}

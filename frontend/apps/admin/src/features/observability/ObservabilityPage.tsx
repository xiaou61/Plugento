import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import type { EChartsCoreOption } from 'echarts/core';
import * as echarts from 'echarts/core';
import { LineChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import {
  ApiOutlined,
  App as AntApp,
  BarChartOutlined,
  Button,
  CheckOutlined,
  ClockCircleOutlined,
  Empty,
  Flex,
  ReloadOutlined,
  RobotOutlined,
  Segmented,
  Spin,
  ThunderboltOutlined,
  Typography,
} from '@plugento/ui';
import { errorText, formatNumber } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { observabilityApi } from './api';
import type { ObservabilityOverviewView, ObservabilitySeriesPoint } from './types';
import './observability.css';

echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

const REFRESH_MS = 3000;
const WINDOW_OPTIONS = [
  { label: '5 分钟', value: 5 },
  { label: '15 分钟', value: 15 },
  { label: '60 分钟', value: 60 },
];
const EMPTY_SERIES: ObservabilitySeriesPoint[] = [];
const AXIS_COLOR = '#64748b';
const GRID_LINE = 'rgba(148, 163, 184, 0.12)';
const TOOLTIP_BASE = {
  trigger: 'axis',
  backgroundColor: 'rgba(8, 18, 40, 0.94)',
  borderColor: 'rgba(96, 165, 250, 0.35)',
  borderWidth: 1,
  textStyle: { color: '#e2e8f0', fontSize: 12 },
  axisPointer: { type: 'line', lineStyle: { color: 'rgba(148, 163, 184, 0.35)' } },
};
const RUN_STATUS: Record<string, { label: string; tone: string }> = {
  COMPLETED: { label: '完成', tone: 'ok' },
  FAILED: { label: '失败', tone: 'bad' },
  RUNNING: { label: '运行中', tone: 'run' },
  WAITING_CONFIRMATION: { label: '待确认', tone: 'warn' },
  CANCELLED: { label: '已取消', tone: 'muted' },
};

function formatMs(value: number): string {
  if (!value) return '0 ms';
  if (value < 1000) return `${Math.round(value)} ms`;
  if (value < 60_000) return `${(value / 1000).toFixed(1)} s`;
  return `${(value / 60_000).toFixed(1)} min`;
}

function formatCompact(value: number): string {
  if (value >= 100_000_000) return `${(value / 100_000_000).toFixed(1)} 亿`;
  if (value >= 10_000) return `${(value / 10_000).toFixed(1)} 万`;
  return formatNumber(value);
}

function formatMinute(minute: number): string {
  const date = new Date(minute);
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
}

function diffMs(start?: string | null, end?: string | null): number {
  if (!start || !end) return 0;
  const a = new Date(start).getTime();
  const b = new Date(end).getTime();
  return Number.isFinite(a) && Number.isFinite(b) ? Math.max(0, b - a) : 0;
}

function EChart({ option, height, label }: { option: EChartsCoreOption; height: number; label: string }) {
  const hostRef = useRef<HTMLDivElement>(null);
  const chartRef = useRef<echarts.ECharts | null>(null);

  useEffect(() => {
    const host = hostRef.current;
    if (!host) return;
    const chart = echarts.init(host);
    chartRef.current = chart;
    const observer = new ResizeObserver(() => chart.resize());
    observer.observe(host);
    return () => {
      observer.disconnect();
      chart.dispose();
      chartRef.current = null;
    };
  }, []);

  useEffect(() => {
    chartRef.current?.setOption(option, { notMerge: true });
  }, [option]);

  return <div ref={hostRef} className="plugento-obs-chart" style={{ height }} role="img" aria-label={label} />;
}

export default function ObservabilityPage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const refreshToken = useAdminRefreshToken();
  const [windowMinutes, setWindowMinutes] = useState(15);
  const [data, setData] = useState<ObservabilityOverviewView | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [updatedAt, setUpdatedAt] = useState<Date | null>(null);
  const [manualTick, setManualTick] = useState(0);

  useEffect(() => {
    let alive = true;
    async function load(silent: boolean) {
      if (!silent) setLoading(true);
      try {
        const overview = await observabilityApi.overview(windowMinutes);
        if (!alive) return;
        setData(overview);
        setError(null);
        setUpdatedAt(new Date());
      } catch (e) {
        if (!alive) return;
        const text = errorText(e, '加载监控指标失败');
        setError(text);
        if (!silent) message.error(text);
      } finally {
        if (alive) setLoading(false);
      }
    }
    void load(data == null);
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void load(true);
    }, REFRESH_MS);
    return () => {
      alive = false;
      window.clearInterval(timer);
    };
    // data 只用于首次是否显示整页加载态，不应触发重新轮询
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [windowMinutes, refreshToken, manualTick, message]);

  const series = data?.series ?? EMPTY_SERIES;
  const summary = data?.summary;
  const pipeline = data?.pipeline;
  const recentRuns = data?.recentRuns ?? [];
  const topTools = data?.topTools ?? [];
  const byAgent = data?.byAgent ?? [];

  const runOption = useMemo<EChartsCoreOption>(
    () => ({
      tooltip: TOOLTIP_BASE,
      legend: {
        data: ['完成', '失败', '取消'],
        right: 0,
        top: 0,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: '#94a3b8', fontSize: 11 },
      },
      grid: { left: 4, right: 8, top: 30, bottom: 2, containLabel: true },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: series.map((point) => formatMinute(point.minute)),
        axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.2)' } },
        axisTick: { show: false },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: GRID_LINE, type: 'dashed' } },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      series: [
        {
          name: '完成',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#60a5fa' },
          areaStyle: {
            color: {
              type: 'linear',
              x: 0,
              y: 0,
              x2: 0,
              y2: 1,
              colorStops: [
                { offset: 0, color: 'rgba(96, 165, 250, 0.26)' },
                { offset: 1, color: 'rgba(96, 165, 250, 0)' },
              ],
            },
          },
          data: series.map((point) => point.completed),
        },
        {
          name: '失败',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#f87171' },
          data: series.map((point) => point.failed),
        },
        {
          name: '取消',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#fbbf24' },
          data: series.map((point) => point.cancelled),
        },
      ],
    }),
    [series],
  );

  const tokenOption = useMemo<EChartsCoreOption>(
    () => ({
      tooltip: TOOLTIP_BASE,
      legend: {
        data: ['Prompt', 'Completion'],
        right: 0,
        top: 0,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: '#94a3b8', fontSize: 11 },
      },
      grid: { left: 4, right: 8, top: 30, bottom: 2, containLabel: true },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: series.map((point) => formatMinute(point.minute)),
        axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.2)' } },
        axisTick: { show: false },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: GRID_LINE, type: 'dashed' } },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      series: [
        {
          name: 'Prompt',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#22d3ee' },
          areaStyle: {
            color: {
              type: 'linear',
              x: 0,
              y: 0,
              x2: 0,
              y2: 1,
              colorStops: [
                { offset: 0, color: 'rgba(34, 211, 238, 0.28)' },
                { offset: 1, color: 'rgba(34, 211, 238, 0)' },
              ],
            },
          },
          data: series.map((point) => point.promptTokens),
        },
        {
          name: 'Completion',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#a78bfa' },
          areaStyle: {
            color: {
              type: 'linear',
              x: 0,
              y: 0,
              x2: 0,
              y2: 1,
              colorStops: [
                { offset: 0, color: 'rgba(167, 139, 250, 0.22)' },
                { offset: 1, color: 'rgba(167, 139, 250, 0)' },
              ],
            },
          },
          data: series.map((point) => point.completionTokens),
        },
      ],
    }),
    [series],
  );

  const callOption = useMemo<EChartsCoreOption>(
    () => ({
      tooltip: TOOLTIP_BASE,
      legend: {
        data: ['LLM 调用', '工具调用', '错误'],
        right: 0,
        top: 0,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: '#94a3b8', fontSize: 11 },
      },
      grid: { left: 4, right: 8, top: 30, bottom: 2, containLabel: true },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: series.map((point) => formatMinute(point.minute)),
        axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.2)' } },
        axisTick: { show: false },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: GRID_LINE, type: 'dashed' } },
        axisLabel: { color: AXIS_COLOR, fontSize: 11 },
      },
      series: [
        {
          name: 'LLM 调用',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#60a5fa' },
          data: series.map((point) => point.llmCalls),
        },
        {
          name: '工具调用',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#2dd4bf' },
          data: series.map((point) => point.toolCalls),
        },
        {
          name: '错误',
          type: 'line',
          smooth: true,
          symbol: 'none',
          lineStyle: { width: 2, color: '#fb7185', type: 'dashed' },
          data: series.map((point) => point.llmErrors + point.toolErrors),
        },
      ],
    }),
    [series],
  );

  const pipelineOk =
    pipeline &&
    pipeline.traceEnabled &&
    pipeline.storeAvailable &&
    pipeline.dropped === 0 &&
    pipeline.failedBatches === 0;
  const pipelineLabel = !pipeline
    ? '—'
    : !pipeline.traceEnabled
      ? '采集已关闭'
      : !pipeline.storeAvailable
        ? '存储不可用'
        : pipelineOk
          ? '管道正常'
          : '管道降级';

  const kpis = summary
    ? [
        {
          key: 'active',
          label: '活跃 Run',
          value: formatNumber(summary.activeRuns),
          hint: `等待确认 ${formatNumber(summary.waitingConfirmation)}`,
          icon: <ThunderboltOutlined />,
          tone: 'blue',
        },
        {
          key: 'success',
          label: '成功率',
          value: summary.totalRuns === 0 ? '—' : `${summary.successRate}%`,
          hint: `完成 ${summary.completedRuns} · 失败 ${summary.failedRuns} · 取消 ${summary.cancelledRuns}`,
          icon: <CheckOutlined />,
          tone: 'green',
        },
        {
          key: 'latency',
          label: '平均耗时',
          value: formatMs(summary.avgDurationMs),
          hint: `P95 ${formatMs(summary.p95DurationMs)}`,
          icon: <ClockCircleOutlined />,
          tone: 'cyan',
        },
        {
          key: 'tokens',
          label: 'Token 消耗',
          value: formatCompact(summary.promptTokens + summary.completionTokens),
          hint: `输入 ${formatCompact(summary.promptTokens)} · 输出 ${formatCompact(summary.completionTokens)}`,
          icon: <BarChartOutlined />,
          tone: 'violet',
        },
        {
          key: 'llm',
          label: 'LLM 调用',
          value: formatNumber(summary.llmCalls),
          hint: `错误 ${formatNumber(summary.llmErrors)} · P95 ${formatMs(summary.p95LlmMs)}`,
          icon: <RobotOutlined />,
          tone: 'blue',
        },
        {
          key: 'tool',
          label: '工具调用',
          value: formatNumber(summary.toolCalls),
          hint: `错误 ${formatNumber(summary.toolErrors)} · P95 ${formatMs(summary.p95ToolMs)}`,
          icon: <ApiOutlined />,
          tone: 'amber',
        },
      ]
    : [];

  return (
    <div className="plugento-obs-screen">
      <div className="plugento-obs-head">
        <div className="plugento-obs-head-main">
          <div className="plugento-obs-title-row">
            <span className="plugento-obs-live-dot" aria-hidden="true" />
            <Typography.Title level={3} className="plugento-obs-title">
              Agent 实时监控
            </Typography.Title>
            <span className="plugento-obs-live-label">LIVE</span>
          </div>
          <div className="plugento-obs-subtitle">
            最近 {windowMinutes} 分钟 · 每 3 秒自动刷新 · 最近更新{' '}
            {updatedAt ? updatedAt.toLocaleTimeString('zh-CN', { hour12: false }) : '—'}
          </div>
        </div>
        <Flex align="center" gap={8} className="plugento-obs-actions">
          <Segmented
            options={WINDOW_OPTIONS}
            value={windowMinutes}
            onChange={(value) => setWindowMinutes(Number(value))}
            className="plugento-obs-segmented"
          />
          <Button
            size="small"
            icon={<ReloadOutlined />}
            onClick={() => setManualTick((tick) => tick + 1)}
            className="plugento-obs-refresh"
          >
            刷新
          </Button>
          <Button size="small" onClick={() => navigate('/runs')} className="plugento-obs-refresh">
            运行记录
          </Button>
        </Flex>
      </div>

      {!data ? (
        <div className="plugento-obs-state">
          {loading ? (
            <Spin />
          ) : (
            <>
              <Empty description={error ?? '暂无监控数据'} />
              <Button size="small" onClick={() => setManualTick((tick) => tick + 1)}>
                重新加载
              </Button>
            </>
          )}
        </div>
      ) : (
        <Flex vertical gap={14}>
          {error && (
            <div className="plugento-obs-warn">
              <span>刷新失败：{error}（保留上一次数据）</span>
            </div>
          )}

          <div className="plugento-obs-kpis">
            {kpis.map((kpi) => (
              <div key={kpi.key} className="plugento-obs-kpi" data-tone={kpi.tone}>
                <div className="plugento-obs-kpi-head">
                  <span className="plugento-obs-kpi-icon">{kpi.icon}</span>
                  <span className="plugento-obs-kpi-label">{kpi.label}</span>
                </div>
                <div className="plugento-obs-kpi-value">{kpi.value}</div>
                <div className="plugento-obs-kpi-hint">{kpi.hint}</div>
              </div>
            ))}
          </div>

          <div className="plugento-obs-grid">
            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">运行趋势</span>
                <span className="plugento-obs-panel-sub">按分钟统计 Run 完成 / 失败 / 取消</span>
              </div>
              <EChart option={runOption} height={230} label="运行趋势图" />
            </section>
            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">Token 消耗趋势</span>
                <span className="plugento-obs-panel-sub">Prompt 与 Completion 按分钟累计</span>
              </div>
              <EChart option={tokenOption} height={230} label="Token 消耗趋势图" />
            </section>
            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">模型与工具调用</span>
                <span className="plugento-obs-panel-sub">调用次数与错误趋势</span>
              </div>
              <EChart option={callOption} height={230} label="模型与工具调用趋势图" />
            </section>
            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">工具调用 Top</span>
                <span className="plugento-obs-panel-sub">按调用次数排序，红色表示有失败</span>
              </div>
              {topTools.length === 0 ? (
                <div className="plugento-obs-empty-chart">
                  <Empty description="窗口内暂无工具调用" image={Empty.PRESENTED_IMAGE_SIMPLE} />
                </div>
              ) : (
                <div className="plugento-obs-tool-list">
                  {topTools.map((tool) => {
                    const maxCalls = Math.max(...topTools.map((item) => item.calls), 1);
                    return (
                      <div
                        key={tool.toolName}
                        className="plugento-obs-tool-row"
                        title={`${tool.toolName}：调用 ${tool.calls} 次，失败 ${tool.errors} 次，平均 ${formatMs(tool.avgDurationMs)}`}
                      >
                        <span className="plugento-obs-tool-name">{tool.toolName}</span>
                        <div className="plugento-obs-tool-track">
                          <div
                            className={`plugento-obs-tool-bar${tool.errors > 0 ? ' is-error' : ''}`}
                            style={{ width: `${Math.max(4, (tool.calls / maxCalls) * 100)}%` }}
                          />
                        </div>
                        <span className="plugento-obs-tool-meta">
                          {formatNumber(tool.calls)} 次{tool.errors > 0 ? ` · 失败 ${formatNumber(tool.errors)}` : ''}
                        </span>
                      </div>
                    );
                  })}
                </div>
              )}
            </section>
          </div>

          <section className="plugento-obs-panel">
            <div className="plugento-obs-panel-head">
              <span className="plugento-obs-panel-title">按 Agent 分组</span>
              <span className="plugento-obs-panel-sub">单次 Prompt Token、平均耗时与异常命中占比（ADR-0089）</span>
            </div>
            {byAgent.length === 0 ? (
              <div className="plugento-obs-empty-chart">
                <Empty description="窗口内暂无 Agent 运行" image={Empty.PRESENTED_IMAGE_SIMPLE} />
              </div>
            ) : (
              <div className="plugento-obs-table-wrap">
                <table className="plugento-obs-table">
                  <thead>
                    <tr>
                      <th>Agent</th>
                      <th>Run</th>
                      <th>成功率</th>
                      <th>单次 Prompt Token</th>
                      <th>平均耗时</th>
                      <th>异常数</th>
                      <th>异常占比</th>
                    </tr>
                  </thead>
                  <tbody>
                    {byAgent.map((agent) => (
                      <tr key={agent.agentProfileId ?? 'none'}>
                        <td>{agent.name}</td>
                        <td>{formatNumber(agent.runs)}</td>
                        <td>{agent.successRate}%</td>
                        <td>{formatCompact(Math.round(agent.avgPromptTokens))}</td>
                        <td>{formatMs(agent.avgDurationMs)}</td>
                        <td>{formatNumber(agent.anomalies)}</td>
                        <td>{agent.anomalyRate}%</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          <div className="plugento-obs-bottom">
            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">最近运行</span>
                <span className="plugento-obs-panel-sub">点击查看运行追踪详情</span>
              </div>
              {recentRuns.length === 0 ? (
                <div className="plugento-obs-empty-chart">
                  <Empty description="暂无运行记录" image={Empty.PRESENTED_IMAGE_SIMPLE} />
                </div>
              ) : (
                <div className="plugento-obs-table-wrap">
                  <table className="plugento-obs-table">
                    <thead>
                      <tr>
                        <th>Run</th>
                        <th>状态</th>
                        <th>耗时</th>
                        <th>Tokens</th>
                        <th>开始时间</th>
                        <th>错误</th>
                      </tr>
                    </thead>
                    <tbody>
                      {recentRuns.map((run) => {
                        const status = RUN_STATUS[run.status] ?? { label: run.status, tone: 'muted' };
                        const tokens = (run.promptTokens ?? 0) + (run.completionTokens ?? 0);
                        return (
                          <tr key={run.id} onClick={() => navigate(`/runs?runId=${run.id}`)}>
                            <td className="plugento-obs-run-id">#{run.id}</td>
                            <td>
                              <span className={`plugento-obs-status is-${status.tone}`}>{status.label}</span>
                            </td>
                            <td>{run.finishedAt ? formatMs(diffMs(run.startedAt, run.finishedAt)) : '—'}</td>
                            <td>{formatNumber(tokens)}</td>
                            <td>
                              {run.startedAt
                                ? new Date(run.startedAt).toLocaleTimeString('zh-CN', { hour12: false })
                                : '—'}
                            </td>
                            <td className="plugento-obs-run-error" title={run.errorMessage ?? ''}>
                              {run.errorMessage || '—'}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </section>

            <section className="plugento-obs-panel">
              <div className="plugento-obs-panel-head">
                <span className="plugento-obs-panel-title">追踪管线</span>
                <span className={`plugento-obs-pipe-badge ${pipelineOk ? 'is-ok' : 'is-warn'}`}>{pipelineLabel}</span>
              </div>
              {pipeline && (
                <div className="plugento-obs-pipe-grid">
                  <div>
                    <span>传输队列</span>
                    <strong>{pipeline.transport === 'redis-stream' ? 'Redis Streams' : '内存队列'}</strong>
                  </div>
                  <div>
                    <span>采样</span>
                    <strong>{pipeline.samplingEnabled ? `${Math.round(pipeline.samplingRate * 100)}%` : '关闭'}</strong>
                  </div>
                  <div>
                    <span>已入队</span>
                    <strong>{formatNumber(pipeline.enqueued)}</strong>
                  </div>
                  <div>
                    <span>已写入</span>
                    <strong>{formatNumber(pipeline.written)}</strong>
                  </div>
                  <div className={pipeline.dropped > 0 ? 'is-bad' : undefined}>
                    <span>丢弃</span>
                    <strong>{formatNumber(pipeline.dropped)}</strong>
                  </div>
                  <div>
                    <span>采样丢弃</span>
                    <strong>{formatNumber(pipeline.sampledOut)}</strong>
                  </div>
                  <div className={pipeline.failedBatches > 0 ? 'is-bad' : undefined}>
                    <span>写入失败批次</span>
                    <strong>{formatNumber(pipeline.failedBatches)}</strong>
                  </div>
                  <div>
                    <span>Trace 存储</span>
                    <strong>{pipeline.storeAvailable ? '可用' : '不可用'}</strong>
                  </div>
                </div>
              )}
              <div className="plugento-obs-pipe-note">
                指标来自采集侧内存分钟桶（不受采样影响），重启后重新累计；Trace 明细仍按 7/30/90 天分级保留。
              </div>
            </section>
          </div>
        </Flex>
      )}
    </div>
  );
}

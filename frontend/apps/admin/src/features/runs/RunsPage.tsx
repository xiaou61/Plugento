import { useCallback, useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useCapabilities } from '@plugento/app-kit';
import {
  App as AntApp,
  Button,
  Descriptions,
  DislikeOutlined,
  Drawer,
  Empty,
  Flex,
  LikeOutlined,
  List,
  JsonView,
  PagedTable,
  Space,
  Spin,
  StarOutlined,
  Switch,
  Tabs,
  Tag,
  Timeline,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatNumber, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { AuditLogView } from '../../shared/types';
import { AuditLogDetailDrawer, ListPanel } from '../../shared/ui';
import AnomalyEvalModal from './AnomalyEvalModal';
import { runsApi } from './api';
import type { RunAdminView, RunAnomalyView, RunFeedbackSummaryView, RunStepView, RunTraceView } from './types';
import './runs.css';

function diffMs(start?: string | null, end?: string | null): number {
  if (!start || !end) return 0;
  const a = new Date(start).getTime();
  const b = new Date(end).getTime();
  if (Number.isNaN(a) || Number.isNaN(b)) return 0;
  return Math.max(0, b - a);
}

function computeWaterfall(run: RunAdminView, steps: RunStepView[]) {
  const starts = steps
    .map((step) => (step.startedAt ? new Date(step.startedAt).getTime() : NaN))
    .filter((value) => Number.isFinite(value));
  const ends = steps
    .map((step) => (step.finishedAt ? new Date(step.finishedAt).getTime() : NaN))
    .filter((value) => Number.isFinite(value));
  const rawStart = run.startedAt ? new Date(run.startedAt).getTime() : NaN;
  const rawEnd = run.finishedAt ? new Date(run.finishedAt).getTime() : NaN;
  const start = Number.isFinite(rawStart) ? rawStart : starts.length > 0 ? Math.min(...starts) : Date.now();
  const end = Number.isFinite(rawEnd) ? rawEnd : ends.length > 0 ? Math.max(...ends) : start + 1;
  return { start, total: Math.max(1, end - start) };
}

const RULE_LABEL: Record<string, string> = {
  FALSE_SUCCESS: '误报成功',
  MISSING_ENTITY_ARG: '漏传标识参数',
  COST_DRIFT: '成本漂移',
};

function severityColor(severity: string): string {
  if (severity === 'HIGH') return 'red';
  if (severity === 'WARN') return 'orange';
  return 'blue';
}

export default function RunsPage() {
  const { message } = AntApp.useApp();
  const { capabilities } = useCapabilities();
  const canTrace = capabilities.has('observability');
  const canEval = capabilities.has('eval');
  const refreshToken = useAdminRefreshToken();
  const [searchParams] = useSearchParams();
  const [runDetailOpen, setRunDetailOpen] = useState(false);
  const [runDetailLoading, setRunDetailLoading] = useState(false);
  const [runDetailId, setRunDetailId] = useState<number | null>(null);
  const [runTrace, setRunTrace] = useState<RunTraceView | null>(null);
  const [auditDetail, setAuditDetail] = useState<AuditLogView | null>(null);
  const [feedbackSummary, setFeedbackSummary] = useState<RunFeedbackSummaryView | null>(null);
  const [anomalyMap, setAnomalyMap] = useState<Record<number, RunAnomalyView[]>>({});
  const [anomaliesOnly, setAnomaliesOnly] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [anomalyRefresh, setAnomalyRefresh] = useState(0);
  const [evalAnomaly, setEvalAnomaly] = useState<RunAnomalyView | null>(null);
  const traceRequestRef = useRef(0);

  useEffect(() => {
    let alive = true;
    runsApi
      .feedbackSummary()
      .then((summary) => {
        if (alive) setFeedbackSummary(summary);
      })
      .catch(() => {
        if (alive) setFeedbackSummary(null);
      });
    return () => {
      alive = false;
    };
  }, [refreshToken]);

  const loadRunTrace = useCallback(
    async (runId: number) => {
      const requestId = ++traceRequestRef.current;
      setRunDetailId(runId);
      setRunTrace(null);
      setRunDetailOpen(true);
      setRunDetailLoading(true);
      try {
        const trace = await runsApi.trace(runId);
        if (traceRequestRef.current === requestId) setRunTrace(trace);
      } catch (e) {
        if (traceRequestRef.current === requestId) message.error(errorText(e, '加载运行追踪失败'));
      } finally {
        if (traceRequestRef.current === requestId) setRunDetailLoading(false);
      }
    },
    [message],
  );

  const scanAnomalies = useCallback(async () => {
    setScanning(true);
    try {
      const result = await runsApi.scanAnomalies(60);
      message.success(`扫描完成：扫描 ${result.scanned} 个 Run，命中 ${result.flagged} 个异常`);
      setAnomalyRefresh((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '扫描运行异常失败'));
    } finally {
      setScanning(false);
    }
  }, [message]);

  const loadRunsWithAnomalies = useCallback(
    async (params: Record<string, unknown>) => {
      const page = await fetchPaged<RunAdminView>('/api/v1/admin/runs', params, [], (msg) => message.error(msg));
      if (canTrace && page.data.length > 0) {
        try {
          const anomalies = await runsApi.anomaliesByRunIds(page.data.map((run) => run.id));
          const map: Record<number, RunAnomalyView[]> = {};
          for (const anomaly of anomalies) {
            (map[anomaly.runId] ??= []).push(anomaly);
          }
          setAnomalyMap(map);
        } catch {
          setAnomalyMap({});
        }
      } else if (!anomaliesOnly) {
        setAnomalyMap({});
      }
      return page;
    },
    [canTrace, anomaliesOnly, message],
  );

  const rawRunId = searchParams.get('runId');
  useEffect(() => {
    if (!canTrace || !rawRunId) return;
    const runId = Number(rawRunId);
    if (Number.isFinite(runId) && runId > 0) void loadRunTrace(runId);
  }, [canTrace, rawRunId, loadRunTrace]);

  const runColumns: ProColumns<RunAdminView>[] = [
    { title: 'Run', dataIndex: 'id', width: 80 },
    { title: '会话', dataIndex: 'sessionId', width: 80 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 180,
      render: (_, record) => {
        const anomalies = anomalyMap[record.id] ?? [];
        const top =
          anomalies.find((item) => item.severity === 'HIGH') ?? anomalies.find((item) => item.severity === 'WARN');
        return (
          <Space size={4} wrap>
            <Tag color={record.status === 'COMPLETED' ? 'green' : record.status === 'FAILED' ? 'red' : 'blue'}>
              {record.status}
            </Tag>
            {top && (
              <Tag color={severityColor(top.severity)} title={top.summary}>
                {RULE_LABEL[top.rule] ?? '异常'}
              </Tag>
            )}
          </Space>
        );
      },
    },
    {
      title: '反馈',
      dataIndex: 'feedback',
      width: 96,
      render: (_, record) =>
        record.feedback === 'UP' ? (
          <Tag color="green">有帮助</Tag>
        ) : record.feedback === 'DOWN' ? (
          <Tag color="red">没帮助</Tag>
        ) : (
          '—'
        ),
    },
    {
      title: 'Prompt tokens',
      dataIndex: 'promptTokens',
      width: 130,
      align: 'right',
      render: (_, record) => (record.promptTokens == null ? '—' : formatNumber(record.promptTokens)),
    },
    {
      title: 'Completion tokens',
      dataIndex: 'completionTokens',
      width: 160,
      align: 'right',
      render: (_, record) => (record.completionTokens == null ? '—' : formatNumber(record.completionTokens)),
    },
    { title: '开始时间', dataIndex: 'startedAt', width: 190, render: (_, record) => formatTime(record.startedAt) },
    {
      title: '错误',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) => (
        <Typography.Text
          type={record.errorMessage ? 'danger' : undefined}
          ellipsis={{ tooltip: true }}
          style={{ maxWidth: 260 }}
        >
          {record.errorMessage ?? ''}
        </Typography.Text>
      ),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 80,
      render: (_, record) =>
        canTrace ? (
          <Button size="small" type="link" onClick={() => void loadRunTrace(record.id)}>
            详情
          </Button>
        ) : (
          '—'
        ),
    },
  ];

  const anomalyColumns: ProColumns<RunAnomalyView>[] = [
    { title: 'Run', dataIndex: 'runId', width: 80 },
    {
      title: '严重度',
      dataIndex: 'severity',
      width: 86,
      render: (_, record) => <Tag color={severityColor(record.severity)}>{record.severity}</Tag>,
    },
    {
      title: '规则',
      dataIndex: 'rule',
      width: 140,
      render: (_, record) => RULE_LABEL[record.rule] ?? record.rule,
    },
    { title: '摘要', dataIndex: 'summary', ellipsis: true },
    {
      title: 'Prompt tokens',
      dataIndex: 'promptTokens',
      width: 130,
      align: 'right',
      render: (_, record) => (record.promptTokens == null ? '—' : formatNumber(record.promptTokens)),
    },
    { title: '检出时间', dataIndex: 'detectedAt', width: 190, render: (_, record) => formatTime(record.detectedAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 140,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => void loadRunTrace(record.runId)}>
            详情
          </Button>
          {canEval && record.rule !== 'COST_DRIFT' && (
            <Button size="small" type="link" onClick={() => setEvalAnomaly(record)}>
              生成用例
            </Button>
          )}
        </Space>
      ),
    },
  ];

  const waterfall = runTrace ? computeWaterfall(runTrace.run, runTrace.steps) : null;

  return (
    <>
      <Flex vertical gap="var(--pl-space-16)">
        <div className="plugento-feedback-stats">
          <div className="plugento-feedback-stat">
            <span className="plugento-feedback-stat-icon is-up">
              <LikeOutlined />
            </span>
            <div className="plugento-feedback-stat-body">
              <span className="plugento-feedback-stat-label">有帮助</span>
              <span className="plugento-feedback-stat-value">{formatNumber(feedbackSummary?.up ?? 0)}</span>
            </div>
          </div>
          <div className="plugento-feedback-stat">
            <span className="plugento-feedback-stat-icon is-down">
              <DislikeOutlined />
            </span>
            <div className="plugento-feedback-stat-body">
              <span className="plugento-feedback-stat-label">没帮助</span>
              <span className="plugento-feedback-stat-value">{formatNumber(feedbackSummary?.down ?? 0)}</span>
            </div>
          </div>
          <div className="plugento-feedback-stat">
            <span className="plugento-feedback-stat-icon is-rate">
              <StarOutlined />
            </span>
            <div className="plugento-feedback-stat-body">
              <span className="plugento-feedback-stat-label">
                好评率（共 {formatNumber(feedbackSummary?.total ?? 0)} 条反馈）
              </span>
              <span className="plugento-feedback-stat-value">
                {feedbackSummary?.upRate ?? 0}
                <span className="plugento-feedback-stat-unit">%</span>
              </span>
            </div>
          </div>
        </div>
        <ListPanel
          title={anomaliesOnly ? '异常运行列表' : '运行列表'}
          hint={
            anomaliesOnly
              ? '展示最近 24 小时命中的运行异常；点击「详情」查看证据并生成评测用例'
              : '点击「详情」查看步骤瀑布、事件、异常与关联审计日志'
          }
          extra={
            canTrace ? (
              <Space size={12}>
                <Button size="small" loading={scanning} onClick={() => void scanAnomalies()}>
                  扫描异常
                </Button>
                <Space size={6}>
                  <Switch size="small" checked={anomaliesOnly} onChange={setAnomaliesOnly} aria-label="仅看异常" />
                  <span>仅看异常</span>
                </Space>
              </Space>
            ) : undefined
          }
        >
          {anomaliesOnly ? (
            <PagedTable<RunAnomalyView>
              rowKey="id"
              columns={anomalyColumns}
              search={false}
              options={false}
              params={{ refreshToken, anomalyRefresh, windowHours: 24 }}
              request={(params) =>
                fetchPaged<RunAnomalyView>('/api/v1/admin/observability/anomalies', params, ['windowHours'], (msg) =>
                  message.error(msg),
                )
              }
              scroll={{ x: 1080 }}
            />
          ) : (
            <PagedTable<RunAdminView>
              rowKey="id"
              columns={runColumns}
              search={false}
              options={false}
              params={{ refreshToken, anomalyRefresh }}
              request={(params) => loadRunsWithAnomalies(params as Record<string, unknown>)}
              scroll={{ x: 1080 }}
            />
          )}
        </ListPanel>
      </Flex>

      <Drawer
        open={runDetailOpen}
        title={`运行详情：Run #${runDetailId ?? ''}`}
        width={820}
        onClose={() => setRunDetailOpen(false)}
      >
        {runDetailLoading ? (
          <Flex justify="center" style={{ padding: 'var(--pl-space-32)' }}>
            <Spin />
          </Flex>
        ) : runTrace ? (
          <Flex vertical gap="var(--pl-space-16)">
            <Descriptions column={2} size="small" bordered>
              <Descriptions.Item label="状态">
                <Tag
                  color={
                    runTrace.run.status === 'COMPLETED' ? 'green' : runTrace.run.status === 'FAILED' ? 'red' : 'blue'
                  }
                >
                  {runTrace.run.status}
                </Tag>
              </Descriptions.Item>
              <Descriptions.Item label="会话">#{runTrace.run.sessionId}</Descriptions.Item>
              <Descriptions.Item label="反馈">
                {runTrace.run.feedback === 'UP' ? (
                  <Tag color="green">有帮助</Tag>
                ) : runTrace.run.feedback === 'DOWN' ? (
                  <Tag color="red">没帮助</Tag>
                ) : (
                  '—'
                )}
              </Descriptions.Item>
              <Descriptions.Item label="Prompt tokens">{runTrace.run.promptTokens ?? '—'}</Descriptions.Item>
              <Descriptions.Item label="Completion tokens">{runTrace.run.completionTokens ?? '—'}</Descriptions.Item>
              <Descriptions.Item label="开始时间">{formatTime(runTrace.run.startedAt)}</Descriptions.Item>
              <Descriptions.Item label="结束时间">{formatTime(runTrace.run.finishedAt)}</Descriptions.Item>
              <Descriptions.Item label="Trace ID" span={2}>
                <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {runTrace.traceId}
                </Typography.Text>
              </Descriptions.Item>
              {runTrace.run.errorMessage && (
                <Descriptions.Item label="错误" span={2}>
                  <Typography.Text type="danger">{runTrace.run.errorMessage}</Typography.Text>
                </Descriptions.Item>
              )}
            </Descriptions>
            <Tabs
              items={[
                {
                  key: 'steps',
                  label: `步骤 (${runTrace.steps.length})`,
                  children:
                    runTrace.steps.length === 0 ? (
                      <Empty description="暂无步骤明细（可能被采样或为历史数据）" />
                    ) : (
                      <Flex vertical gap="var(--pl-space-16)">
                        <div className="plugento-waterfall">
                          {runTrace.steps.map((step) => {
                            const startMs = step.startedAt ? new Date(step.startedAt).getTime() : NaN;
                            const offset =
                              waterfall && Number.isFinite(startMs)
                                ? Math.max(0, Math.min(waterfall.total, startMs - waterfall.start))
                                : 0;
                            const leftPct = waterfall ? Math.min(98, (offset / waterfall.total) * 100) : 0;
                            const durationMs = diffMs(step.startedAt, step.finishedAt);
                            const rawWidth = waterfall ? (durationMs / waterfall.total) * 100 : 2;
                            const widthPct = Math.max(2, Math.min(rawWidth, 100 - leftPct));
                            const color =
                              step.status === 'SUCCESS'
                                ? 'var(--pl-primary)'
                                : step.status === 'FAILED'
                                  ? 'var(--pl-error)'
                                  : 'var(--pl-warning)';
                            return (
                              <div key={step.id} className="plugento-waterfall-row">
                                <div className="plugento-waterfall-label">
                                  #{step.seq} {step.type}
                                  {step.toolName ? ` · ${step.toolName}` : ''}
                                </div>
                                <div className="plugento-waterfall-track">
                                  <div
                                    className="plugento-waterfall-bar"
                                    style={{ left: `${leftPct}%`, width: `${widthPct}%`, background: color }}
                                  />
                                </div>
                                <div className="plugento-waterfall-ms">{durationMs} ms</div>
                              </div>
                            );
                          })}
                        </div>
                        <Timeline
                          items={runTrace.steps.map((step) => ({
                            color: step.status === 'SUCCESS' ? 'green' : step.status === 'FAILED' ? 'red' : 'blue',
                            children: (
                              <Flex vertical gap="var(--pl-space-4)">
                                <Space wrap>
                                  <Typography.Text strong>
                                    #{step.seq} {step.type}
                                  </Typography.Text>
                                  {step.toolName && <Typography.Text code>{step.toolName}</Typography.Text>}
                                  <Tag
                                    color={
                                      step.status === 'SUCCESS' ? 'green' : step.status === 'FAILED' ? 'red' : 'default'
                                    }
                                  >
                                    {step.status}
                                  </Tag>
                                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                                    {formatTime(step.startedAt)} → {formatTime(step.finishedAt)}
                                  </Typography.Text>
                                </Space>
                                {step.errorMessage && (
                                  <Typography.Text type="danger">{step.errorMessage}</Typography.Text>
                                )}
                                {step.requestJson && <JsonView value={step.requestJson} maxHeight={220} />}
                                {step.responseJson && <JsonView value={step.responseJson} maxHeight={220} />}
                              </Flex>
                            ),
                          }))}
                        />
                      </Flex>
                    ),
                },
                {
                  key: 'events',
                  label: `事件 (${runTrace.events.length})`,
                  children:
                    runTrace.events.length === 0 ? (
                      <Empty description="暂无追踪事件" />
                    ) : (
                      <Timeline
                        items={runTrace.events.map((event) => ({
                          color: event.status === 'FAILED' ? 'red' : event.status === 'COMPLETED' ? 'green' : 'blue',
                          children: (
                            <Flex vertical gap="var(--pl-space-4)">
                              <Space wrap>
                                <Tag color="blue">{event.type}</Tag>
                                {event.status && <Tag>{event.status}</Tag>}
                                {event.name && <Typography.Text strong>{event.name}</Typography.Text>}
                                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                                  {formatTime(event.createdAt)}
                                </Typography.Text>
                              </Space>
                              {event.payloadJson && <JsonView value={event.payloadJson} maxHeight={200} />}
                            </Flex>
                          ),
                        }))}
                      />
                    ),
                },
                {
                  key: 'anomalies',
                  label: `异常 (${runTrace.anomalies?.length ?? 0})`,
                  children:
                    (runTrace.anomalies?.length ?? 0) === 0 ? (
                      <Empty description="未发现异常" />
                    ) : (
                      <Flex vertical gap="var(--pl-space-12)">
                        {runTrace.anomalies.map((anomaly) => (
                          <div key={anomaly.id} className="plugento-anomaly-card">
                            <Flex align="center" gap={8} wrap>
                              <Tag color={severityColor(anomaly.severity)}>{anomaly.severity}</Tag>
                              <Tag color="geekblue">{RULE_LABEL[anomaly.rule] ?? anomaly.rule}</Tag>
                              <Typography.Text strong>{anomaly.summary}</Typography.Text>
                              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                                {formatTime(anomaly.detectedAt)}
                              </Typography.Text>
                              {canEval && anomaly.rule !== 'COST_DRIFT' && (
                                <Button size="small" type="link" onClick={() => setEvalAnomaly(anomaly)}>
                                  生成评测用例
                                </Button>
                              )}
                            </Flex>
                            {anomaly.evidenceJson && <JsonView value={anomaly.evidenceJson} maxHeight={180} />}
                          </div>
                        ))}
                      </Flex>
                    ),
                },
                {
                  key: 'audit',
                  label: `审计日志 (${runTrace.auditLogs.length})`,
                  children:
                    runTrace.auditLogs.length === 0 ? (
                      <Empty description="暂无关联操作日志" />
                    ) : (
                      <List
                        dataSource={runTrace.auditLogs}
                        renderItem={(log) => (
                          <List.Item
                            actions={[
                              <Button
                                key="audit-detail"
                                size="small"
                                type="link"
                                onClick={() => {
                                  setRunDetailOpen(false);
                                  setAuditDetail(log);
                                }}
                              >
                                操作详情
                              </Button>,
                            ]}
                          >
                            <List.Item.Meta
                              title={
                                <Space wrap>
                                  <Tag color={log.success ? 'green' : 'red'}>{log.success ? '成功' : '失败'}</Tag>
                                  <Typography.Text>{log.description}</Typography.Text>
                                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                                    {formatTime(log.createdAt)}
                                  </Typography.Text>
                                </Space>
                              }
                              description={
                                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                                  {log.action} · {log.httpMethod} {log.path} ·{' '}
                                  {log.actorDisplayName || log.actorUsername || '—'}
                                </Typography.Text>
                              }
                            />
                          </List.Item>
                        )}
                      />
                    ),
                },
              ]}
            />
          </Flex>
        ) : (
          <Empty description="暂无运行追踪数据" />
        )}
      </Drawer>

      <AuditLogDetailDrawer
        log={auditDetail}
        onClose={() => setAuditDetail(null)}
        onViewRun={(runId) => {
          setAuditDetail(null);
          void loadRunTrace(runId);
        }}
      />
      <AnomalyEvalModal anomaly={evalAnomaly} onClose={() => setEvalAnomaly(null)} />
    </>
  );
}

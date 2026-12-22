import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  App as AntApp,
  Button,
  Descriptions,
  Drawer,
  Empty,
  Flex,
  List,
  PagedTable,
  Space,
  Spin,
  Tabs,
  Tag,
  Timeline,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatNumber, formatTime, prettyJson } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { AuditLogView } from '../../shared/types';
import { AuditLogDetailDrawer, ListPanel } from '../../shared/ui';
import { runsApi } from './api';
import type { RunAdminView, RunStepView, RunTraceView } from './types';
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

export default function RunsPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [searchParams] = useSearchParams();
  const [runDetailOpen, setRunDetailOpen] = useState(false);
  const [runDetailLoading, setRunDetailLoading] = useState(false);
  const [runDetailId, setRunDetailId] = useState<number | null>(null);
  const [runTrace, setRunTrace] = useState<RunTraceView | null>(null);
  const [auditDetail, setAuditDetail] = useState<AuditLogView | null>(null);

  const loadRunTrace = useCallback(
    async (runId: number) => {
      setRunDetailId(runId);
      setRunTrace(null);
      setRunDetailOpen(true);
      setRunDetailLoading(true);
      try {
        setRunTrace(await runsApi.trace(runId));
      } catch (e) {
        message.error(errorText(e, '加载运行追踪失败'));
      } finally {
        setRunDetailLoading(false);
      }
    },
    [message],
  );

  const rawRunId = searchParams.get('runId');
  useEffect(() => {
    if (!rawRunId) return;
    const runId = Number(rawRunId);
    if (Number.isFinite(runId) && runId > 0) void loadRunTrace(runId);
  }, [rawRunId, loadRunTrace]);

  const runColumns: ProColumns<RunAdminView>[] = [
    { title: 'Run', dataIndex: 'id', width: 80 },
    { title: '会话', dataIndex: 'sessionId', width: 80 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 130,
      render: (_, record) => (
        <Tag color={record.status === 'COMPLETED' ? 'green' : record.status === 'FAILED' ? 'red' : 'blue'}>
          {record.status}
        </Tag>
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
      render: (_, record) => (
        <Button size="small" type="link" onClick={() => void loadRunTrace(record.id)}>
          详情
        </Button>
      ),
    },
  ];

  const waterfall = runTrace ? computeWaterfall(runTrace.run, runTrace.steps) : null;

  return (
    <>
      <ListPanel title="运行列表" hint="点击「详情」查看步骤瀑布、事件与关联审计日志">
        <PagedTable<RunAdminView>
          rowKey="id"
          columns={runColumns}
          search={false}
          options={false}
          params={{ refreshToken }}
          request={(params) => fetchPaged<RunAdminView>('/api/v1/admin/runs', params, [], (msg) => message.error(msg))}
          scroll={{ x: 980 }}
        />
      </ListPanel>

      <Drawer
        open={runDetailOpen}
        title={`运行详情：Run #${runDetailId ?? ''}`}
        width={820}
        onClose={() => setRunDetailOpen(false)}
      >
        {runDetailLoading ? (
          <Flex justify="center" style={{ padding: 32 }}>
            <Spin />
          </Flex>
        ) : runTrace ? (
          <Flex vertical gap={16}>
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
              <Descriptions.Item label="Prompt tokens">{runTrace.run.promptTokens ?? '—'}</Descriptions.Item>
              <Descriptions.Item label="Completion tokens">{runTrace.run.completionTokens ?? '—'}</Descriptions.Item>
              <Descriptions.Item label="开始时间">{formatTime(runTrace.run.startedAt)}</Descriptions.Item>
              <Descriptions.Item label="结束时间">{formatTime(runTrace.run.finishedAt)}</Descriptions.Item>
              <Descriptions.Item label="Trace ID" span={2}>
                <Typography.Text code style={{ fontSize: 12 }}>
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
                      <Flex vertical gap={16}>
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
                              step.status === 'SUCCESS' ? '#2563eb' : step.status === 'FAILED' ? '#dc2626' : '#d97706';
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
                              <Flex vertical gap={4}>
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
                                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                                    {formatTime(step.startedAt)} → {formatTime(step.finishedAt)}
                                  </Typography.Text>
                                </Space>
                                {step.errorMessage && (
                                  <Typography.Text type="danger">{step.errorMessage}</Typography.Text>
                                )}
                                {step.requestJson && (
                                  <pre className="plugento-log-view" style={{ maxHeight: 160 }}>
                                    {prettyJson(step.requestJson)}
                                  </pre>
                                )}
                                {step.responseJson && (
                                  <pre className="plugento-log-view" style={{ maxHeight: 160 }}>
                                    {prettyJson(step.responseJson)}
                                  </pre>
                                )}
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
                            <Flex vertical gap={4}>
                              <Space wrap>
                                <Tag color="blue">{event.type}</Tag>
                                {event.status && <Tag>{event.status}</Tag>}
                                {event.name && <Typography.Text strong>{event.name}</Typography.Text>}
                                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                                  {formatTime(event.createdAt)}
                                </Typography.Text>
                              </Space>
                              {event.payloadJson && (
                                <pre className="plugento-log-view" style={{ maxHeight: 140 }}>
                                  {prettyJson(event.payloadJson)}
                                </pre>
                              )}
                            </Flex>
                          ),
                        }))}
                      />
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
                                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                                    {formatTime(log.createdAt)}
                                  </Typography.Text>
                                </Space>
                              }
                              description={
                                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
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
    </>
  );
}

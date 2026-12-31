import { useCallback, useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Flex,
  PagedTable,
  Popconfirm,
  ReloadOutlined,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatNumber, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { jobsApi } from './api';
import type { BackgroundJobSummary, BackgroundJobView } from './types';
import './jobs.css';

const SOURCE_META: Record<string, { label: string; color: string }> = {
  job: { label: '系统任务', color: 'geekblue' },
  scheduled: { label: '定时任务', color: 'cyan' },
  outbound: { label: '出站 Webhook', color: 'purple' },
  push: { label: '推送投递', color: 'magenta' },
  eval: { label: '评测运行', color: 'blue' },
  workflow: { label: '工作流', color: 'gold' },
};

const STATUS_META: Record<string, { label: string; color: string }> = {
  PENDING: { label: '待执行', color: 'blue' },
  RUNNING: { label: '执行中', color: 'processing' },
  SUCCEEDED: { label: '成功', color: 'green' },
  FAILED: { label: '失败', color: 'orange' },
  DEAD: { label: '死信', color: 'red' },
  CANCELLED: { label: '已取消', color: 'default' },
  WAITING: { label: '待审批', color: 'gold' },
  SCHEDULED: { label: '已排程', color: 'cyan' },
  DISABLED: { label: '已停用', color: 'default' },
};

const SOURCE_OPTIONS = [
  { value: '', label: '全部来源' },
  { value: 'job', label: '系统任务' },
  { value: 'scheduled', label: '定时任务' },
  { value: 'outbound', label: '出站 Webhook' },
  { value: 'push', label: '推送投递' },
  { value: 'eval', label: '评测运行' },
  { value: 'workflow', label: '工作流运行' },
];

const STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'PENDING', label: '待执行' },
  { value: 'RUNNING', label: '执行中' },
  { value: 'SUCCEEDED', label: '成功' },
  { value: 'FAILED', label: '失败' },
  { value: 'DEAD', label: '死信' },
  { value: 'SCHEDULED', label: '已排程' },
  { value: 'WAITING', label: '待审批' },
  { value: 'CANCELLED', label: '已取消' },
  { value: 'DISABLED', label: '已停用' },
];

function retryLabel(record: BackgroundJobView): string {
  if (record.source === 'scheduled') return '立即执行';
  if (record.source === 'push' || record.source === 'eval' || record.source === 'workflow') return '重跑';
  return '重试';
}

export default function JobCenterPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [source, setSource] = useState('');
  const [status, setStatus] = useState('');
  const [reloadKey, setReloadKey] = useState(0);
  const [summary, setSummary] = useState<BackgroundJobSummary | null>(null);
  const [retrying, setRetrying] = useState<string | null>(null);

  const reload = useCallback(() => setReloadKey((key) => key + 1), []);

  useEffect(() => {
    let alive = true;
    jobsApi
      .summary()
      .then((data) => {
        if (alive) setSummary(data);
      })
      .catch(() => {
        if (alive) setSummary(null);
      });
    return () => {
      alive = false;
    };
  }, [refreshToken, reloadKey]);

  useEffect(() => {
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') setReloadKey((key) => key + 1);
    }, 8000);
    return () => window.clearInterval(timer);
  }, []);

  async function retry(record: BackgroundJobView) {
    setRetrying(record.key);
    try {
      const result = await jobsApi.retry(record.source, record.sourceId);
      message.success(`${retryLabel(record)}已提交：${result.key}`);
      reload();
    } catch (e) {
      message.error(errorText(e, '重试任务失败'));
    } finally {
      setRetrying(null);
    }
  }

  const columns: ProColumns<BackgroundJobView>[] = [
    {
      title: '来源',
      dataIndex: 'source',
      width: 120,
      render: (_, record) => {
        const meta = SOURCE_META[record.source] ?? { label: record.source, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '任务',
      dataIndex: 'name',
      ellipsis: true,
      render: (_, record) => (
        <Flex vertical gap={2}>
          <Typography.Text strong ellipsis={{ tooltip: record.name }}>
            {record.name}
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            {record.jobType} · #{record.sourceId}
          </Typography.Text>
        </Flex>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (_, record) => {
        const meta = STATUS_META[record.status] ?? { label: record.status, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '尝试',
      dataIndex: 'attempts',
      width: 84,
      align: 'right',
      render: (_, record) => `${record.attempts}/${record.maxAttempts}`,
    },
    {
      title: '幂等键',
      dataIndex: 'idempotencyKey',
      width: 160,
      ellipsis: true,
      render: (_, record) => record.idempotencyKey || '—',
    },
    {
      title: '最近错误',
      dataIndex: 'lastError',
      ellipsis: true,
      render: (_, record) =>
        record.lastError ? (
          <Tooltip title={record.lastError}>
            <Typography.Text type="danger" ellipsis style={{ maxWidth: 260 }}>
              {record.lastError}
            </Typography.Text>
          </Tooltip>
        ) : (
          '—'
        ),
    },
    {
      title: '下次重试 / 排程',
      dataIndex: 'nextRetryAt',
      width: 180,
      render: (_, record) => (record.nextRetryAt ? formatTime(record.nextRetryAt) : '—'),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: (_, record) => formatTime(record.updatedAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 110,
      render: (_, record) =>
        record.retryable ? (
          <Popconfirm
            title={`确认${retryLabel(record)}这个任务？将按任务类型立即重新执行或重新投递`}
            onConfirm={() => void retry(record)}
          >
            <Button size="small" type="link" loading={retrying === record.key}>
              {retryLabel(record)}
            </Button>
          </Popconfirm>
        ) : (
          '—'
        ),
    },
  ];

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div className="plugento-job-summary">
        <div className="plugento-job-summary-card">
          <span className="plugento-job-summary-label">任务总数（最近窗口）</span>
          <span className="plugento-job-summary-value">{formatNumber(summary?.total ?? 0)}</span>
        </div>
        <div className="plugento-job-summary-card">
          <span className="plugento-job-summary-label">待执行</span>
          <span className="plugento-job-summary-value">{formatNumber(summary?.pending ?? 0)}</span>
        </div>
        <div className="plugento-job-summary-card">
          <span className="plugento-job-summary-label">执行中</span>
          <span className="plugento-job-summary-value">{formatNumber(summary?.running ?? 0)}</span>
        </div>
        <div className="plugento-job-summary-card is-failed">
          <span className="plugento-job-summary-label">失败待重试</span>
          <span className="plugento-job-summary-value">{formatNumber(summary?.failed ?? 0)}</span>
        </div>
        <div className="plugento-job-summary-card is-dead">
          <span className="plugento-job-summary-label">死信</span>
          <span className="plugento-job-summary-value">{formatNumber(summary?.dead ?? 0)}</span>
        </div>
        <div className="plugento-job-summary-card">
          <span className="plugento-job-summary-label">成功 / 已排程</span>
          <span className="plugento-job-summary-value">
            {formatNumber(summary?.succeeded ?? 0)}
            <span className="plugento-job-summary-label"> / {formatNumber(summary?.scheduled ?? 0)}</span>
          </span>
        </div>
      </div>

      <ListPanel
        title="后台任务"
        hint="聚合系统任务台账、定时任务、出站 Webhook、推送投递、评测与工作流运行；每 8 秒自动刷新，仅失败/死信可重试"
        filters={
          <div className="plugento-job-filters">
            <Select
              style={{ width: 160 }}
              value={source}
              options={SOURCE_OPTIONS}
              onChange={(value) => setSource(value)}
              aria-label="按来源筛选"
            />
            <Select
              style={{ width: 140 }}
              value={status}
              options={STATUS_OPTIONS}
              onChange={(value) => setStatus(value)}
              aria-label="按状态筛选"
            />
            <Button size="small" icon={<ReloadOutlined />} onClick={reload}>
              刷新
            </Button>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              各来源展示最近 200 条记录
            </Typography.Text>
          </div>
        }
      >
        <PagedTable<BackgroundJobView>
          rowKey="key"
          columns={columns}
          search={false}
          options={false}
          params={{ refreshToken, reloadKey, source, status }}
          request={(params) =>
            fetchPaged<BackgroundJobView>('/api/v1/admin/jobs', params, ['source', 'status'], (msg) =>
              message.error(msg),
            )
          }
          scroll={{ x: 1280 }}
        />
      </ListPanel>
    </Flex>
  );
}

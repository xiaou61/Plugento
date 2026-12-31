import { useEffect, useState } from 'react';
import {
  App as AntApp,
  BarChartOutlined,
  ClockCircleOutlined,
  FileTextOutlined,
  Flex,
  PagedTable,
  Tag,
  ThunderboltOutlined,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatNumber, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { usageApi } from './api';
import type { UsageRecordView, UsageSummary } from './types';
import './usage.css';

export default function UsagePage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [usageSummary, setUsageSummary] = useState<UsageSummary | null>(null);

  useEffect(() => {
    let active = true;
    usageApi
      .summary()
      .then((summary) => {
        if (active) setUsageSummary(summary);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载用量统计失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, message]);

  const usageColumns: ProColumns<UsageRecordView>[] = [
    { title: '时间', dataIndex: 'createdAt', width: 190, render: (_, record) => formatTime(record.createdAt) },
    { title: '模型', dataIndex: 'model', width: 180, ellipsis: true, render: (_, record) => <Tag>{record.model}</Tag> },
    { title: 'Run', dataIndex: 'runId', width: 90, render: (_, record) => record.runId ?? '—' },
    {
      title: 'Prompt tokens',
      dataIndex: 'promptTokens',
      width: 140,
      align: 'right',
      render: (_, record) => formatNumber(record.promptTokens),
    },
    {
      title: 'Completion tokens',
      dataIndex: 'completionTokens',
      width: 170,
      align: 'right',
      render: (_, record) => formatNumber(record.completionTokens),
    },
    {
      title: 'Cached tokens',
      dataIndex: 'cachedTokens',
      width: 140,
      align: 'right',
      render: (_, record) => formatNumber(record.cachedTokens),
    },
    {
      title: '总 tokens',
      dataIndex: 'total',
      width: 120,
      align: 'right',
      render: (_, record) => formatNumber(record.promptTokens + record.completionTokens),
    },
    {
      title: '费用',
      dataIndex: 'costAmount',
      width: 120,
      align: 'right',
      render: (_, record) =>
        record.costAmount == null ? '—' : `${Number(record.costAmount).toFixed(4)} ${record.currency ?? ''}`.trim(),
    },
    {
      title: 'TTFT (ms)',
      dataIndex: 'ttftMs',
      width: 110,
      align: 'right',
      render: (_, record) => (record.ttftMs == null ? '—' : formatNumber(record.ttftMs)),
    },
    { title: '耗时 (ms)', dataIndex: 'latencyMs', width: 110, align: 'right' },
  ];

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div className="plugento-stat-grid">
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <ThunderboltOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">模型调用次数</span>
            <span className="plugento-stat-value">{formatNumber(usageSummary?.requests)}</span>
          </div>
        </div>
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <FileTextOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">Prompt Tokens</span>
            <span className="plugento-stat-value">{formatNumber(usageSummary?.promptTokens)}</span>
          </div>
        </div>
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <BarChartOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">Completion Tokens</span>
            <span className="plugento-stat-value">{formatNumber(usageSummary?.completionTokens)}</span>
          </div>
        </div>
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <ClockCircleOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">缓存 Token</span>
            <span className="plugento-stat-value">{formatNumber(usageSummary?.cachedTokens)}</span>
          </div>
        </div>
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <ClockCircleOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">估算费用</span>
            <span className="plugento-stat-value">{Number(usageSummary?.totalCost ?? 0).toFixed(4)}</span>
          </div>
        </div>
        <div className="plugento-stat-card">
          <span className="plugento-stat-icon">
            <ClockCircleOutlined />
          </span>
          <div className="plugento-stat-body">
            <span className="plugento-stat-label">平均耗时</span>
            <span className="plugento-stat-value">
              {formatNumber(Math.round(usageSummary?.avgLatencyMs ?? 0))}
              <span className="plugento-stat-unit">ms</span>
            </span>
          </div>
        </div>
      </div>
      <ListPanel title="用量明细" hint="每次模型调用记录，按时间倒序">
        <PagedTable<UsageRecordView>
          rowKey="id"
          columns={usageColumns}
          search={false}
          options={false}
          params={{ refreshToken }}
          request={(params) =>
            fetchPaged<UsageRecordView>('/api/v1/admin/usage', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 1240 }}
        />
      </ListPanel>
    </Flex>
  );
}

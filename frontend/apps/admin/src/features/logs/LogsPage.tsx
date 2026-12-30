import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  App as AntApp,
  Button,
  Input,
  PagedTable,
  Select,
  Space,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { AuditLogView } from '../../shared/types';
import { AuditLogDetailDrawer, ListPanel } from '../../shared/ui';
import { AUDIT_ACTION_OPTIONS } from './constants';
import type { LogFilters } from './types';

export default function LogsPage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const refreshToken = useAdminRefreshToken();
  const [logFilters, setLogFilters] = useState<LogFilters>({});
  const [auditDetail, setAuditDetail] = useState<AuditLogView | null>(null);
  const [exportFormat, setExportFormat] = useState<'xlsx' | 'csv' | 'json'>('xlsx');
  const [exporting, setExporting] = useState(false);

  async function exportLogs() {
    const params = new URLSearchParams({ format: exportFormat });
    if (logFilters.keyword) params.set('keyword', logFilters.keyword);
    if (logFilters.action) params.set('action', logFilters.action);
    if (logFilters.success) params.set('success', logFilters.success);
    setExporting(true);
    try {
      const response = await fetch(`/api/v1/admin/audit-logs/export?${params.toString()}`, {
        credentials: 'same-origin',
      });
      if (!response.ok) {
        let detail = '';
        try {
          detail = ((await response.json()) as { error?: string }).error ?? '';
        } catch {
          detail = '';
        }
        throw new Error(detail || `导出失败（HTTP ${response.status}）`);
      }
      const blob = await response.blob();
      const disposition = response.headers.get('Content-Disposition') ?? '';
      const match = /filename="?([^";]+)"?/i.exec(disposition);
      const filename = match ? match[1] : `audit-logs.${exportFormat}`;
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = filename;
      document.body.appendChild(link);
      link.click();
      link.remove();
      URL.revokeObjectURL(url);
      message.success(`已导出 ${exportFormat.toUpperCase()}`);
    } catch (error) {
      message.error(error instanceof Error ? error.message : '导出失败');
    } finally {
      setExporting(false);
    }
  }

  const logColumns: ProColumns<AuditLogView>[] = [
    {
      title: '时间',
      dataIndex: 'createdAt',
      width: 165,
      render: (_, record) => (
        <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>{formatTime(record.createdAt)}</Typography.Text>
      ),
    },
    {
      title: '操作人',
      dataIndex: 'actorUsername',
      width: 130,
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Typography.Text>{record.actorDisplayName || record.actorUsername || '—'}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            {record.actorUsername ?? `#${record.actorId ?? '-'}`} · {record.actorRole ?? '—'}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '操作',
      dataIndex: 'description',
      render: (_, record) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{record.description}</Typography.Text>
          <Tag style={{ width: 'fit-content', marginInlineEnd: 0 }}>{record.action}</Tag>
        </Space>
      ),
    },
    {
      title: '目标',
      dataIndex: 'targetType',
      width: 130,
      ellipsis: true,
      render: (_, record) =>
        record.targetType ? (
          <Typography.Text code>
            {record.targetType}
            {record.targetId ? ` #${record.targetId}` : ''}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '请求',
      dataIndex: 'path',
      width: 230,
      render: (_, record) => (
        <Typography.Text
          code
          ellipsis={{ tooltip: `${record.httpMethod ?? ''} ${record.path ?? ''}` }}
          style={{ display: 'inline-block', verticalAlign: 'bottom', maxWidth: 220, fontSize: 'var(--pl-font-sm)' }}
        >
          {record.httpMethod} {record.path}
        </Typography.Text>
      ),
    },
    {
      title: '结果',
      dataIndex: 'success',
      width: 105,
      render: (_, record) => (
        <Tag color={record.success ? 'green' : 'red'}>
          {record.success ? '成功' : '失败'}
          {record.statusCode ? ` ${record.statusCode}` : ''}
        </Tag>
      ),
    },
    { title: 'IP', dataIndex: 'ip', width: 125, ellipsis: true, render: (_, record) => record.ip ?? '—' },
    {
      title: '错误信息',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) =>
        record.errorMessage ? (
          <Typography.Text type="danger" ellipsis={{ tooltip: record.errorMessage }} style={{ maxWidth: 200 }}>
            {record.errorMessage}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '详情',
      valueType: 'option',
      width: 68,
      render: (_, record) => (
        <Button size="small" type="link" onClick={() => setAuditDetail(record)}>
          查看
        </Button>
      ),
    },
  ];

  return (
    <>
      <ListPanel
        title="日志列表"
        hint="登录、令牌刷新、退出与全部管理写操作统一记录，敏感字段自动脱敏"
        filters={
          <>
            <Input.Search
              allowClear
              placeholder="搜索操作人 / 描述 / 路径 / 目标"
              style={{ width: 320 }}
              onSearch={(value) => setLogFilters((prev) => ({ ...prev, keyword: value.trim() || undefined }))}
            />
            <Select
              allowClear
              placeholder="操作类型"
              style={{ width: 190 }}
              value={logFilters.action}
              onChange={(value: string | undefined) =>
                setLogFilters((prev) => ({ ...prev, action: value || undefined }))
              }
              options={AUDIT_ACTION_OPTIONS}
            />
            <Select
              allowClear
              placeholder="执行结果"
              style={{ width: 130 }}
              value={logFilters.success}
              onChange={(value: string | undefined) =>
                setLogFilters((prev) => ({ ...prev, success: value || undefined }))
              }
              options={[
                { value: 'true', label: '成功' },
                { value: 'false', label: '失败' },
              ]}
            />
            <Button onClick={() => setLogFilters({})}>重置筛选</Button>
            <Select
              style={{ width: 96 }}
              value={exportFormat}
              onChange={(value: 'xlsx' | 'csv' | 'json') => setExportFormat(value)}
              options={[
                { value: 'xlsx', label: 'XLSX' },
                { value: 'csv', label: 'CSV' },
                { value: 'json', label: 'JSON' },
              ]}
            />
            <Button loading={exporting} onClick={() => void exportLogs()}>
              导出（当前筛选）
            </Button>
          </>
        }
      >
        <PagedTable<AuditLogView>
          rowKey="id"
          columns={logColumns}
          search={false}
          options={false}
          params={{ ...logFilters, refreshToken }}
          request={(params) =>
            fetchPaged<AuditLogView>('/api/v1/admin/audit-logs', params, ['keyword', 'action', 'success'], (msg) =>
              message.error(msg),
            )
          }
          scroll={{ x: 1240 }}
        />
      </ListPanel>

      <AuditLogDetailDrawer
        log={auditDetail}
        onClose={() => setAuditDetail(null)}
        onViewRun={(runId) => {
          setAuditDetail(null);
          navigate(`/runs?runId=${runId}`);
        }}
      />
    </>
  );
}

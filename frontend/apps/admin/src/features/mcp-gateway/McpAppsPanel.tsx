import { useEffect, useState } from 'react';
import { apiRequest } from '@plugento/core';
import {
  Alert,
  App as AntApp,
  Button,
  Card,
  Drawer,
  Flex,
  PagedTable,
  Select,
  Space,
  Switch,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';

type UiResourceView = {
  id: number;
  serverRef: string;
  resourceUri: string;
  name: string;
  mimeType: string;
  sizeBytes: number;
  sha256: string;
  enabled: boolean;
  fetchedAt: string;
  updatedAt: string;
};

type UiResourceContent = { resource: UiResourceView; html: string };

type RefreshResult = {
  serverRef: string;
  discovered: number;
  fetched: number;
  errors: string[];
  items: UiResourceView[];
};

type PageData<T> = { items: T[]; total: number; page: number; size: number };

type ServerOption = { ref: string; name: string };

/** 管理端 MCP Apps UI 资源审查（ADR-0101）：按 Server 拉取并缓存 ui:// 资源，预览 HTML、启用/禁用。 */
export function McpAppsPanel({ token }: { token: string | null }) {
  const { message } = AntApp.useApp();
  const [reloadKey, setReloadKey] = useState(0);
  const [servers, setServers] = useState<ServerOption[]>([]);
  const [serverRef, setServerRef] = useState<string | undefined>(undefined);
  const [refreshing, setRefreshing] = useState(false);
  const [refreshResult, setRefreshResult] = useState<RefreshResult | null>(null);
  const [preview, setPreview] = useState<UiResourceContent | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [togglingId, setTogglingId] = useState<number | null>(null);

  useEffect(() => {
    if (!token) return;
    let cancelled = false;
    apiRequest<{ items: ServerOption[]; total: number }>('/api/v1/admin/mcp-gateway/servers', token)
      .then((data) => {
        if (cancelled) return;
        const items = Array.isArray(data.items) ? data.items : [];
        setServers(items.map((item) => ({ ref: item.ref, name: item.name })));
        if (items.length > 0) setServerRef((prev) => prev ?? items[0].ref);
      })
      .catch(() => {
        // MCP 网关未启用或无权限时仍可查看已缓存资源
      });
    return () => {
      cancelled = true;
    };
  }, [token]);

  async function refreshResources() {
    if (!token || !serverRef) {
      message.warning('请先选择 MCP Server');
      return;
    }
    setRefreshing(true);
    try {
      const result = await apiRequest<RefreshResult>('/api/v1/admin/mcp-apps/resources/refresh', token, {
        method: 'POST',
        body: JSON.stringify({ serverRef }),
      });
      setRefreshResult(result);
      message.success(`已刷新 ${result.serverRef}：发现 ${result.discovered} 个 UI 资源，拉取 ${result.fetched} 个`);
      setReloadKey((key) => key + 1);
    } catch (error) {
      message.error(error instanceof Error ? error.message : '刷新 UI 资源失败');
    } finally {
      setRefreshing(false);
    }
  }

  async function openPreview(row: UiResourceView) {
    if (!token) return;
    setPreviewLoading(true);
    try {
      const content = await apiRequest<UiResourceContent>(`/api/v1/admin/mcp-apps/resources/${row.id}`, token);
      setPreview(content);
    } catch (error) {
      message.error(error instanceof Error ? error.message : '加载 UI 资源失败');
    } finally {
      setPreviewLoading(false);
    }
  }

  async function toggleEnabled(row: UiResourceView, enabled: boolean) {
    if (!token) return;
    setTogglingId(row.id);
    try {
      await apiRequest<UiResourceView>(`/api/v1/admin/mcp-apps/resources/${row.id}`, token, {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      });
      message.success(enabled ? '已启用该 UI 资源' : '已禁用该 UI 资源，工作台将不再渲染');
      setReloadKey((key) => key + 1);
    } catch (error) {
      message.error(error instanceof Error ? error.message : '更新 UI 资源状态失败');
    } finally {
      setTogglingId(null);
    }
  }

  const columns: ProColumns<UiResourceView>[] = [
    {
      title: 'Server',
      dataIndex: 'serverRef',
      width: 140,
      ellipsis: true,
    },
    {
      title: 'UI 资源',
      dataIndex: 'resourceUri',
      width: 240,
      ellipsis: true,
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Typography.Text strong>{row.name}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {row.resourceUri}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '类型 / 大小',
      dataIndex: 'mimeType',
      width: 180,
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Typography.Text>{row.mimeType}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {(row.sizeBytes / 1024).toFixed(1)} KB · {row.sha256.slice(0, 10)}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 120,
      render: (_, row) => (
        <Space size={8}>
          <Switch
            checked={row.enabled}
            loading={togglingId === row.id}
            onChange={(checked) => void toggleEnabled(row, checked)}
          />
          <Tag color={row.enabled ? 'green' : 'default'}>{row.enabled ? '已启用' : '已禁用'}</Tag>
        </Space>
      ),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 180,
    },
    {
      title: '操作',
      valueType: 'option',
      width: 100,
      render: (_, row) => (
        <Button type="link" size="small" loading={previewLoading} onClick={() => void openPreview(row)}>
          审查 HTML
        </Button>
      ),
    },
  ];

  return (
    <Card
      style={{ marginTop: 16 }}
      title="MCP Apps · UI 资源审查"
      extra={
        <Space>
          <Select
            style={{ width: 220 }}
            placeholder="选择 MCP Server"
            value={serverRef}
            allowClear
            options={servers.map((server) => ({ label: `${server.name}（${server.ref}）`, value: server.ref }))}
            onChange={(value) => setServerRef(value)}
          />
          <Button type="primary" loading={refreshing} disabled={!serverRef} onClick={() => void refreshResources()}>
            拉取 / 刷新 UI 资源
          </Button>
        </Space>
      }
    >
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 12 }}
        message="UI 资源（ui://）来自外部 MCP Server，按不可信内容处理：在工作台沙箱 iframe 中运行（CSP 禁外连、无同源权限），工具调用需用户确认。禁用后工作台不再渲染该资源，UI 发起的工具调用也会被拒绝。"
      />
      {refreshResult && (
        <Alert
          type={refreshResult.errors.length > 0 ? 'warning' : 'success'}
          showIcon
          closable
          onClose={() => setRefreshResult(null)}
          style={{ marginBottom: 12 }}
          message={`${refreshResult.serverRef}：发现 ${refreshResult.discovered} 个 ui:// 资源，成功拉取 ${refreshResult.fetched} 个`}
          description={refreshResult.errors.length > 0 ? refreshResult.errors.join('；') : undefined}
        />
      )}
      <PagedTable<UiResourceView>
        rowKey="id"
        columns={columns}
        search={false}
        options={false}
        params={{ reloadKey }}
        request={async (params) => {
          if (!token) return { data: [], total: 0, success: false };
          try {
            const page = params.current ?? 1;
            const size = params.pageSize ?? 10;
            const data = await apiRequest<PageData<UiResourceView>>(
              `/api/v1/admin/mcp-apps/resources?page=${page}&size=${size}`,
              token,
            );
            return { data: data.items, total: data.total, success: true };
          } catch (error) {
            message.error(error instanceof Error ? error.message : '加载 UI 资源失败');
            return { data: [], total: 0, success: false };
          }
        }}
        scroll={{ x: 980 }}
      />
      <Drawer
        open={preview !== null}
        title={preview ? `审查 UI 资源：${preview.resource.name}` : '审查 UI 资源'}
        width={720}
        onClose={() => setPreview(null)}
      >
        {preview && (
          <Flex vertical gap={12}>
            <Flex gap={8} wrap>
              <Tag color="blue">{preview.resource.serverRef}</Tag>
              <Tag>{preview.resource.resourceUri}</Tag>
              <Tag color={preview.resource.enabled ? 'green' : 'red'}>
                {preview.resource.enabled ? '已启用' : '已禁用'}
              </Tag>
            </Flex>
            <Typography.Text type="secondary">
              {preview.resource.mimeType} · {(preview.resource.sizeBytes / 1024).toFixed(1)} KB · sha256{' '}
              {preview.resource.sha256}
            </Typography.Text>
            <Alert
              type="warning"
              showIcon
              message="以下为外部 Server 提供的原始 HTML（按文本展示，不在管理端执行）。请确认无可疑外链、表单外跳或诱导性内容。"
            />
            <pre
              style={{
                margin: 0,
                padding: 12,
                maxHeight: '60vh',
                overflow: 'auto',
                background: 'var(--pl-surface-subtle, #f8fafc)',
                borderRadius: 8,
                fontSize: 12,
                whiteSpace: 'pre-wrap',
                wordBreak: 'break-all',
              }}
            >
              {preview.html}
            </pre>
          </Flex>
        )}
      </Drawer>
    </Card>
  );
}

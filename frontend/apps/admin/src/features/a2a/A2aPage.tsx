import { useEffect, useMemo, useState } from 'react';
import {
  App as AntApp,
  Button,
  Flex,
  Input,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ReloadOutlined,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { a2aApi } from './api';
import type { A2aTaskSummaryView, ExposedTargetView, RemoteAgentForm, RemoteAgentView } from './types';

const TRUST_OPTIONS = [
  { value: 'verified', label: 'verified · 受信（管理员确认）' },
  { value: 'community', label: 'community · 社区/第三方' },
];

const AUTH_OPTIONS = [
  { value: 'NONE', label: 'NONE · 无认证' },
  { value: 'BEARER', label: 'BEARER · Authorization: Bearer' },
  { value: 'HEADER', label: 'HEADER · 自定义请求头' },
];

const EMPTY_FORM: RemoteAgentForm = {
  name: '',
  agentCardUrl: '',
  trustLevel: 'community',
  authType: 'NONE',
  authToken: '',
  authHeaderName: '',
  enabled: true,
};

function stateColor(state: string): string {
  switch (state) {
    case 'TASK_STATE_COMPLETED':
      return 'green';
    case 'TASK_STATE_FAILED':
    case 'TASK_STATE_CANCELED':
    case 'TASK_STATE_REJECTED':
      return 'red';
    case 'TASK_STATE_INPUT_REQUIRED':
    case 'TASK_STATE_AUTH_REQUIRED':
      return 'gold';
    case 'TASK_STATE_WORKING':
      return 'blue';
    default:
      return 'default';
  }
}

export default function A2aPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);
  const [targets, setTargets] = useState<ExposedTargetView[]>([]);
  const [remoteAgents, setRemoteAgents] = useState<RemoteAgentView[]>([]);
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<RemoteAgentView | null>(null);
  const [form, setForm] = useState<RemoteAgentForm>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);

  const origin = useMemo(() => (typeof window === 'undefined' ? '' : window.location.origin), []);
  const wellKnownUrl = `${origin}/.well-known/agent-card.json`;
  const jwksUrl = `${origin}/api/v1/a2a/jwks.json`;

  useEffect(() => {
    let active = true;
    Promise.all([a2aApi.exposedTargets(), a2aApi.listRemoteAgents()])
      .then(([targetList, page]) => {
        if (!active) return;
        setTargets(targetList ?? []);
        setRemoteAgents(page.items ?? []);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载 A2A 配置失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, reloadKey, message]);

  function openCreate() {
    setEditing(null);
    setForm(EMPTY_FORM);
    setModalOpen(true);
  }

  function openEdit(item: RemoteAgentView) {
    setEditing(item);
    setForm({
      name: item.name,
      agentCardUrl: item.agentCardUrl,
      trustLevel: item.trustLevel,
      authType: item.authType,
      authToken: '',
      authHeaderName: item.authHeaderName ?? '',
      enabled: item.enabled,
    });
    setModalOpen(true);
  }

  async function submit() {
    if (!form.agentCardUrl.trim()) {
      message.error('请输入 Agent Card URL');
      return;
    }
    if (form.authType === 'HEADER' && !form.authHeaderName?.trim()) {
      message.error('自定义请求头认证需要填写请求头名称');
      return;
    }
    if (!editing && form.authType !== 'NONE' && !form.authToken?.trim()) {
      message.error('启用认证时必须填写凭据');
      return;
    }
    setSaving(true);
    try {
      if (editing) {
        await a2aApi.updateRemoteAgent(editing.id, form);
        message.success('远程 A2A Agent 已更新');
      } else {
        await a2aApi.createRemoteAgent(form);
        message.success('远程 A2A Agent 已登记');
      }
      setModalOpen(false);
      reload();
    } catch (e) {
      message.error(errorText(e, '保存失败'));
    } finally {
      setSaving(false);
    }
  }

  async function refreshAgent(item: RemoteAgentView) {
    try {
      await a2aApi.refreshRemoteAgent(item.id);
      message.success('Agent Card 已刷新');
      reload();
    } catch (e) {
      message.error(errorText(e, '刷新 Agent Card 失败'));
    }
  }

  async function toggleEnabled(item: RemoteAgentView, enabled: boolean) {
    try {
      await a2aApi.setRemoteAgentEnabled(item.id, enabled);
      message.success(enabled ? '已启用' : '已停用');
      reload();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    }
  }

  async function removeAgent(item: RemoteAgentView) {
    try {
      await a2aApi.removeRemoteAgent(item.id);
      message.success('远程 A2A Agent 已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const taskColumns: ProColumns<A2aTaskSummaryView>[] = [
    {
      title: '任务 ID',
      dataIndex: 'taskId',
      width: 300,
      render: (_, record) => (
        <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
          {record.taskId}
        </Typography.Text>
      ),
    },
    {
      title: '目标',
      dataIndex: 'targetKey',
      width: 140,
      render: (_, record) => (
        <Tag color={record.targetType === 'WORKFLOW' ? 'geekblue' : 'blue'}>{record.targetKey}</Tag>
      ),
    },
    {
      title: '状态',
      dataIndex: 'state',
      width: 200,
      render: (_, record) => <Tag color={stateColor(record.state)}>{record.state.replace('TASK_STATE_', '')}</Tag>,
    },
    {
      title: '底层运行',
      dataIndex: 'runId',
      width: 150,
      render: (_, record) =>
        record.runId ? `Run #${record.runId}` : record.workflowRunId ? `工作流运行 #${record.workflowRunId}` : '—',
    },
    {
      title: '上下文',
      dataIndex: 'contextId',
      width: 180,
      ellipsis: true,
      render: (_, record) => <Typography.Text code>{record.contextId}</Typography.Text>,
    },
    {
      title: '错误',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) =>
        record.errorMessage ? (
          <Typography.Text type="danger" style={{ fontSize: 'var(--pl-font-sm)' }}>
            {record.errorMessage}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 170, render: (_, record) => formatTime(record.updatedAt) },
  ];

  return (
    <>
      <ListPanel
        title="出站 A2A Server"
        hint="把工作区启用中的 Agent 与工作流暴露为 A2A v1.0 Server（HTTP+JSON + Streaming SSE）；调用方使用开放平台 OAuth2 应用凭证（scope 需含 a2a）并携带 A2A-Version: 1.0 请求头"
        extra={
          <Button icon={<ReloadOutlined />} onClick={reload}>
            刷新
          </Button>
        }
      >
        <Flex vertical gap="var(--pl-space-8)" style={{ marginBottom: 'var(--pl-space-12)' }}>
          <Flex align="center" gap="var(--pl-space-8)" wrap>
            <Typography.Text strong>Agent Card（默认目标）</Typography.Text>
            <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
              {wellKnownUrl}
            </Typography.Text>
          </Flex>
          <Flex align="center" gap="var(--pl-space-8)" wrap>
            <Typography.Text strong>签名公钥 JWKS</Typography.Text>
            <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
              {jwksUrl}
            </Typography.Text>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              配置 PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY 后 Agent Card 带 RS256 JWS 签名
            </Typography.Text>
          </Flex>
        </Flex>
        <Table<ExposedTargetView>
          rowKey="targetKey"
          dataSource={targets}
          pagination={false}
          scroll={{ x: 900 }}
          locale={{ emptyText: '暂无可暴露的 Agent 或工作流（请先启用至少一个 Agent）' }}
          columns={[
            {
              title: '类型',
              dataIndex: 'targetType',
              width: 110,
              render: (_, record) => (
                <Tag color={record.targetType === 'WORKFLOW' ? 'geekblue' : 'blue'}>{record.targetType}</Tag>
              ),
            },
            { title: '名称', dataIndex: 'name', width: 200, ellipsis: true },
            {
              title: 'Target Key（tenant）',
              dataIndex: 'targetKey',
              width: 160,
              render: (_, record) => <Typography.Text code>{record.targetKey}</Typography.Text>,
            },
            {
              title: 'Agent Card 地址',
              dataIndex: 'agentCardPath',
              render: (_, record) => (
                <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {`${origin}${record.agentCardPath}`}
                </Typography.Text>
              ),
            },
            {
              title: '默认',
              dataIndex: 'isDefault',
              width: 80,
              render: (_, record) => (record.isDefault ? <Tag color="green">默认</Tag> : '—'),
            },
          ]}
        />
      </ListPanel>

      <ListPanel
        title="入站远程 A2A Agent"
        hint="登记外部 A2A v1.0 Agent（Agent Card URL + 凭据加密保存 + 信任等级），供工作流「A2A Agent」步骤调用；仅支持 HTTP+JSON 1.0 接口与 RS256/ES256 卡片签名校验"
        extra={
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
            登记远程 Agent
          </Button>
        }
      >
        <Table<RemoteAgentView>
          rowKey="id"
          dataSource={remoteAgents}
          pagination={false}
          scroll={{ x: 1180 }}
          locale={{ emptyText: '暂无已登记的远程 A2A Agent' }}
          columns={[
            { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
            {
              title: 'Agent Card URL',
              dataIndex: 'agentCardUrl',
              width: 240,
              ellipsis: true,
              render: (_, record) => (
                <Typography.Text
                  code
                  copyable={{ text: record.agentCardUrl }}
                  style={{ fontSize: 'var(--pl-font-sm)' }}
                >
                  {record.agentCardUrl}
                </Typography.Text>
              ),
            },
            {
              title: '接口',
              dataIndex: 'endpointUrl',
              width: 230,
              ellipsis: true,
              render: (_, record) => (
                <Flex vertical gap="var(--pl-space-4)">
                  <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }} ellipsis={{ tooltip: record.endpointUrl }}>
                    {record.endpointUrl}
                  </Typography.Text>
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {record.protocolBinding} {record.protocolVersion}
                    {record.tenant ? ` · tenant ${record.tenant}` : ''}
                  </Typography.Text>
                </Flex>
              ),
            },
            {
              title: '信任等级',
              dataIndex: 'trustLevel',
              width: 110,
              render: (_, record) => (
                <Tag color={record.trustLevel === 'verified' ? 'green' : 'default'}>{record.trustLevel}</Tag>
              ),
            },
            {
              title: '认证',
              dataIndex: 'authType',
              width: 130,
              render: (_, record) => (
                <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {record.authType}
                  {record.authType !== 'NONE' ? (record.hasCredential ? ' · 已配置' : ' · 未配置') : ''}
                </Typography.Text>
              ),
            },
            {
              title: '卡片签名',
              dataIndex: 'cardSigned',
              width: 110,
              render: (_, record) =>
                record.cardSigned ? (
                  <Tag color={record.signatureVerified ? 'green' : 'red'}>
                    {record.signatureVerified ? '已验证' : '未通过'}
                  </Tag>
                ) : (
                  <Tag>未签名</Tag>
                ),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 90,
              render: (_, record) => (
                <Switch
                  checked={record.enabled}
                  onChange={(checked) => void toggleEnabled(record, checked)}
                  aria-label={`${record.name} 启用开关`}
                />
              ),
            },
            {
              title: '最近检查 / 错误',
              dataIndex: 'lastCheckedAt',
              width: 200,
              render: (_, record) => (
                <Flex vertical gap="var(--pl-space-4)">
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {record.lastCheckedAt ? formatTime(record.lastCheckedAt) : '未检查'}
                  </Typography.Text>
                  {record.lastError && (
                    <Typography.Text type="danger" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      {record.lastError}
                    </Typography.Text>
                  )}
                </Flex>
              ),
            },
            {
              title: '操作',
              key: 'actions',
              width: 220,
              fixed: 'right',
              render: (_, record) => (
                <Space size="small">
                  <Button size="small" type="link" onClick={() => void refreshAgent(record)}>
                    刷新卡片
                  </Button>
                  <Button size="small" type="link" onClick={() => openEdit(record)}>
                    编辑
                  </Button>
                  <Popconfirm title="删除该远程 A2A Agent？" onConfirm={() => void removeAgent(record)}>
                    <Button size="small" type="link" danger>
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </ListPanel>

      <ListPanel
        title="A2A 任务"
        hint="出站 A2A 任务映射：agent-{id} → 普通 Run，workflow-{id} → 工作流运行；任务状态与 Run/工作流运行同源"
      >
        <PagedTable<A2aTaskSummaryView>
          rowKey="taskId"
          columns={taskColumns}
          search={false}
          options={false}
          params={{ refreshToken, reload: reloadKey }}
          request={(params) =>
            fetchPaged<A2aTaskSummaryView>('/api/v1/admin/a2a/tasks', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 1150 }}
        />
      </ListPanel>

      <Modal
        open={modalOpen}
        title={editing ? `编辑远程 A2A Agent：${editing.name}` : '登记远程 A2A Agent'}
        okText="保存"
        cancelText="取消"
        confirmLoading={saving}
        onOk={() => void submit()}
        onCancel={() => setModalOpen(false)}
        destroyOnHidden
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Input
            placeholder="名称（留空使用 Agent Card 中的 name）"
            value={form.name ?? ''}
            onChange={(e) => setForm((prev) => ({ ...prev, name: e.target.value }))}
            aria-label="远程 Agent 名称"
          />
          <Input
            placeholder="Agent Card URL，例如 https://peer.example.com/.well-known/agent-card.json"
            value={form.agentCardUrl}
            onChange={(e) => setForm((prev) => ({ ...prev, agentCardUrl: e.target.value }))}
            aria-label="Agent Card URL"
          />
          <Flex gap="var(--pl-space-8)" wrap>
            <Select
              style={{ width: 240 }}
              value={form.trustLevel}
              options={TRUST_OPTIONS}
              aria-label="信任等级"
              onChange={(value: string) => setForm((prev) => ({ ...prev, trustLevel: value }))}
            />
            <Select
              style={{ width: 260 }}
              value={form.authType}
              options={AUTH_OPTIONS}
              aria-label="认证类型"
              onChange={(value: string) => setForm((prev) => ({ ...prev, authType: value }))}
            />
          </Flex>
          {form.authType === 'HEADER' && (
            <Input
              placeholder="自定义认证请求头名（字母数字与连字符，如 X-Api-Key）"
              value={form.authHeaderName ?? ''}
              onChange={(e) => setForm((prev) => ({ ...prev, authHeaderName: e.target.value }))}
              aria-label="认证请求头名"
            />
          )}
          {form.authType !== 'NONE' && (
            <Input.Password
              placeholder={editing ? '凭据（留空保持原凭据）' : '凭据（加密保存，只写不回显）'}
              value={form.authToken ?? ''}
              onChange={(e) => setForm((prev) => ({ ...prev, authToken: e.target.value }))}
              aria-label="远程 Agent 凭据"
            />
          )}
          <Flex align="center" gap="var(--pl-space-8)">
            <Typography.Text>启用</Typography.Text>
            <Switch
              checked={form.enabled}
              onChange={(checked) => setForm((prev) => ({ ...prev, enabled: checked }))}
              aria-label="远程 Agent 启用"
            />
          </Flex>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            保存时服务端会拉取并校验 Agent Card（仅 HTTP+JSON 1.0 接口；带 signatures 时强制按 jku 拉取 JWKS 验签）；
            凭据用 SecretBox 加密保存，审计与列表不回显明文
          </Typography.Text>
        </Flex>
      </Modal>
    </>
  );
}

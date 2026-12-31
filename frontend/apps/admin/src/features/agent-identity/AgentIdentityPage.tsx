import { useEffect, useMemo, useState } from 'react';
import {
  App as AntApp,
  Button,
  Flex,
  Form,
  Input,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  Select,
  Space,
  Switch,
  Tabs,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { agentIdentityApi } from './api';
import type {
  AgentAuthPolicyForm,
  AgentAuthPolicyView,
  AgentAuthProposalView,
  AgentIdentityForm,
  AgentIdentityView,
  AgentOption,
} from './types';

const STATUS_META: Record<string, { label: string; color: string }> = {
  ACTIVE: { label: 'ACTIVE', color: 'green' },
  RETIRED: { label: '已轮换', color: 'default' },
  REVOKED: { label: '已撤销', color: 'red' },
};

const PROPOSAL_STATUS_META: Record<string, { label: string; color: string }> = {
  PENDING: { label: '待确认', color: 'gold' },
  APPROVED: { label: '已批准', color: 'blue' },
  CONSUMED: { label: '已消费', color: 'green' },
  DENIED: { label: '已拒绝', color: 'red' },
  EXPIRED: { label: '已过期', color: 'default' },
  CANCELLED: { label: '已取消', color: 'default' },
};

const PROPOSAL_STATUS_OPTIONS = [
  { value: 'PENDING', label: 'PENDING（待确认）' },
  { value: 'APPROVED', label: 'APPROVED（已批准）' },
  { value: 'CONSUMED', label: 'CONSUMED（已消费）' },
  { value: 'DENIED', label: 'DENIED（已拒绝）' },
  { value: 'EXPIRED', label: 'EXPIRED（已过期）' },
  { value: 'CANCELLED', label: 'CANCELLED（已取消）' },
];

function statusTag(status: string, meta: Record<string, { label: string; color: string }>) {
  const item = meta[status] ?? { label: status, color: 'default' };
  return <Tag color={item.color}>{item.label}</Tag>;
}

function delegationText(json: string): string {
  try {
    const parsed = JSON.parse(json || '{}') as {
      human?: { userId?: number };
      session?: { sessionId?: number };
      agent?: { agentProfileId?: number };
      tool?: { name?: string };
    };
    const human = parsed.human?.userId ?? '-';
    const session = parsed.session?.sessionId ?? '-';
    const agent = parsed.agent?.agentProfileId ?? '-';
    const tool = parsed.tool?.name ?? '-';
    return `人 #${human} → 会话 #${session} → Agent #${agent} → 工具 ${tool}`;
  } catch {
    return json || '—';
  }
}

export default function AgentIdentityPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [activeTab, setActiveTab] = useState('identities');
  const [agents, setAgents] = useState<AgentOption[]>([]);

  const [identityReload, setIdentityReload] = useState(0);
  const [identityModalOpen, setIdentityModalOpen] = useState(false);
  const [identitySaving, setIdentitySaving] = useState(false);
  const [identityForm] = Form.useForm<AgentIdentityForm>();
  const subjectType = Form.useWatch('subjectType', identityForm);

  const [policyReload, setPolicyReload] = useState(0);
  const [policyModalOpen, setPolicyModalOpen] = useState(false);
  const [policySaving, setPolicySaving] = useState(false);
  const [editingPolicy, setEditingPolicy] = useState<AgentAuthPolicyView | null>(null);
  const [policyForm] = Form.useForm<AgentAuthPolicyForm>();

  const [proposalReload, setProposalReload] = useState(0);
  const [statusFilter, setStatusFilter] = useState<string | undefined>(undefined);

  useEffect(() => {
    agentIdentityApi
      .listAgents()
      .then((result) => setAgents(result.items ?? []))
      .catch(() => setAgents([]));
  }, []);

  const agentOptions = useMemo(
    () => agents.map((agent) => ({ value: agent.id, label: `#${agent.id} ${agent.name}` })),
    [agents],
  );
  const agentNameById = useMemo(() => new Map(agents.map((agent) => [agent.id, agent.name])), [agents]);

  function openIdentityModal() {
    identityForm.setFieldsValue({ subjectType: 'AGENT', agentId: undefined, name: '' });
    setIdentityModalOpen(true);
  }

  async function submitIdentity() {
    try {
      const values = await identityForm.validateFields();
      setIdentitySaving(true);
      await agentIdentityApi.ensure({
        subjectType: values.subjectType,
        agentId: values.subjectType === 'AGENT' ? values.agentId : 0,
        name: values.subjectType === 'EXTERNAL_TOOL' ? values.name?.trim() : undefined,
      });
      message.success('已生成（或复用）工作负载身份');
      setIdentityModalOpen(false);
      setIdentityReload((key) => key + 1);
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '生成身份失败'));
    } finally {
      setIdentitySaving(false);
    }
  }

  async function rotateIdentity(record: AgentIdentityView) {
    try {
      await agentIdentityApi.rotate(record.id);
      message.success('密钥已轮换：新密钥生效，旧公钥保留在 JWKS 保留期内');
      setIdentityReload((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '轮换密钥失败'));
    }
  }

  async function revokeIdentity(record: AgentIdentityView) {
    try {
      await agentIdentityApi.revoke(record.id);
      message.success('身份已撤销，公钥已从 JWKS 移除');
      setIdentityReload((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '撤销身份失败'));
    }
  }

  function openPolicyModal(record?: AgentAuthPolicyView) {
    if (record) {
      setEditingPolicy(record);
      policyForm.setFieldsValue({
        name: record.name,
        toolPattern: record.toolPattern,
        agentProfileId: record.agentProfileId,
        enabled: record.enabled,
      });
    } else {
      setEditingPolicy(null);
      policyForm.setFieldsValue({ name: '', toolPattern: '', agentProfileId: 0, enabled: true });
    }
    setPolicyModalOpen(true);
  }

  async function submitPolicy() {
    try {
      const values = await policyForm.validateFields();
      setPolicySaving(true);
      if (editingPolicy) {
        await agentIdentityApi.updatePolicy(editingPolicy.id, values);
        message.success('策略已更新');
      } else {
        await agentIdentityApi.createPolicy(values);
        message.success('策略已创建');
      }
      setPolicyModalOpen(false);
      setPolicyReload((key) => key + 1);
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '保存策略失败'));
    } finally {
      setPolicySaving(false);
    }
  }

  async function removePolicy(record: AgentAuthPolicyView) {
    try {
      await agentIdentityApi.removePolicy(record.id);
      message.success('策略已删除');
      setPolicyReload((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '删除策略失败'));
    }
  }

  const identityColumns: ProColumns<AgentIdentityView>[] = [
    {
      title: '主体',
      dataIndex: 'subjectName',
      width: 220,
      ellipsis: true,
      render: (_, record) =>
        record.subjectType === 'EXTERNAL_TOOL'
          ? `外部工具：${record.subjectName}`
          : `Agent #${record.subjectId} ${record.subjectName}`,
    },
    {
      title: '密钥 ID（kid）',
      dataIndex: 'kid',
      width: 220,
      render: (_, record) => (
        <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
          {record.kid}
        </Typography.Text>
      ),
    },
    { title: '算法', dataIndex: 'algorithm', width: 90 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (_, record) => statusTag(record.status, STATUS_META),
    },
    {
      title: '最近使用',
      dataIndex: 'lastUsedAt',
      width: 170,
      render: (_, record) => formatTime(record.lastUsedAt),
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (_, record) => formatTime(record.createdAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 140,
      render: (_, record) => (
        <Space size={4}>
          <Popconfirm
            title="轮换该身份？旧密钥标记为已轮换，保留期内仍发布在 JWKS 供验签切换"
            onConfirm={() => void rotateIdentity(record)}
            disabled={record.status === 'REVOKED'}
          >
            <Button size="small" type="link" disabled={record.status === 'REVOKED'}>
              轮换
            </Button>
          </Popconfirm>
          <Popconfirm
            title="撤销该身份？公钥立即从 JWKS 移除，不可恢复"
            onConfirm={() => void revokeIdentity(record)}
            disabled={record.status === 'REVOKED'}
          >
            <Button size="small" danger type="link" disabled={record.status === 'REVOKED'}>
              撤销
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const policyColumns: ProColumns<AgentAuthPolicyView>[] = [
    { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
    {
      title: '工具匹配模式',
      dataIndex: 'toolPattern',
      ellipsis: true,
      render: (_, record) => (
        <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
          {record.toolPattern}
        </Typography.Text>
      ),
    },
    {
      title: '适用 Agent',
      dataIndex: 'agentProfileId',
      width: 180,
      render: (_, record) =>
        record.agentProfileId > 0
          ? `#${record.agentProfileId} ${agentNameById.get(record.agentProfileId) ?? ''}`
          : '所有 Agent',
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      width: 80,
      render: (_, record) => <Tag color={record.enabled ? 'green' : 'default'}>{record.enabled ? '启用' : '停用'}</Tag>,
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 170,
      render: (_, record) => formatTime(record.updatedAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => openPolicyModal(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除这条按次授权策略？" onConfirm={() => void removePolicy(record)}>
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const proposalColumns: ProColumns<AgentAuthProposalView>[] = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '工具', dataIndex: 'toolName', width: 180, ellipsis: true },
    { title: '操作摘要', dataIndex: 'operationSummary', width: 220, ellipsis: true },
    {
      title: '参数摘要',
      dataIndex: 'argumentsSummary',
      width: 220,
      ellipsis: true,
      render: (_, record) => (
        <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
          {record.argumentsSummary}
        </Typography.Text>
      ),
    },
    {
      title: '委托链（人 → 会话 → Agent → 工具）',
      dataIndex: 'delegationJson',
      width: 300,
      ellipsis: true,
      render: (_, record) => delegationText(record.delegationJson),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (_, record) => statusTag(record.status, PROPOSAL_STATUS_META),
    },
    {
      title: '一次性令牌',
      dataIndex: 'tokenPrefix',
      width: 160,
      render: (_, record) =>
        record.tokenPrefix ? (
          <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
            {record.tokenPrefix}…
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (_, record) => formatTime(record.createdAt),
    },
    {
      title: '决定 / 消费时间',
      dataIndex: 'consumedAt',
      width: 170,
      render: (_, record) => formatTime(record.consumedAt ?? record.decidedAt),
    },
  ];

  return (
    <>
      <Tabs
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[
          {
            key: 'identities',
            label: '工作负载身份',
            children: (
              <Flex vertical gap="var(--pl-space-16)">
                <ListPanel
                  title="Agent 工作负载身份"
                  hint="每个 Agent 生成 ES256 密钥对：私钥由 SecretBox 托管，公钥经 /.well-known/agent-jwks.json 发布；开启出站签名后 MCP 网关请求附带 HTTP Message Signatures 与委托链头"
                  extra={
                    <Button type="primary" icon={<PlusOutlined />} onClick={openIdentityModal}>
                      生成身份
                    </Button>
                  }
                >
                  <PagedTable<AgentIdentityView>
                    rowKey="id"
                    columns={identityColumns}
                    search={false}
                    options={false}
                    params={{ refreshToken, reloadKey: identityReload }}
                    request={(params) =>
                      fetchPaged<AgentIdentityView>('/api/v1/admin/agent-identities', params, [], (msg) =>
                        message.error(msg),
                      )
                    }
                    scroll={{ x: 1180 }}
                  />
                </ListPanel>
                <Typography.Text type="secondary">
                  元数据：<Typography.Text code>/.well-known/agent-identity.json</Typography.Text>、公钥集：
                  <Typography.Text code>/.well-known/agent-jwks.json</Typography.Text>；出站签名开关{' '}
                  <Typography.Text code>agentIdentity.signOutbound</Typography.Text> 在「系统设置 → Agent
                  身份与按次授权」中配置（默认关闭，签名失败自动回退现有认证）。
                </Typography.Text>
              </Flex>
            ),
          },
          {
            key: 'policies',
            label: '按次授权策略',
            children: (
              <Flex vertical gap="var(--pl-space-16)">
                <ListPanel
                  title="按次授权策略"
                  hint="命中策略的工具调用先生成「操作 + 参数摘要」提案，用户在工作台或 IM 确认后签发一次性授权令牌（aat_ 前缀，仅存哈希）；工具匹配模式支持 * 通配（如 mcp__*）"
                  extra={
                    <Button type="primary" icon={<PlusOutlined />} onClick={() => openPolicyModal()}>
                      新建策略
                    </Button>
                  }
                >
                  <PagedTable<AgentAuthPolicyView>
                    rowKey="id"
                    columns={policyColumns}
                    search={false}
                    options={false}
                    params={{ refreshToken, reloadKey: policyReload }}
                    request={(params) =>
                      fetchPaged<AgentAuthPolicyView>('/api/v1/admin/agent-identities/policies', params, [], (msg) =>
                        message.error(msg),
                      )
                    }
                    scroll={{ x: 980 }}
                  />
                </ListPanel>
                <Typography.Text type="secondary">
                  总开关 <Typography.Text code>agentIdentity.perCallEnabled</Typography.Text> 与提案确认超时{' '}
                  <Typography.Text code>agentIdentity.proposalTimeoutSeconds</Typography.Text> 在「系统设置 → Agent
                  身份与按次授权」中配置（默认关闭）。
                </Typography.Text>
              </Flex>
            ),
          },
          {
            key: 'proposals',
            label: '按次授权记录',
            children: (
              <ListPanel
                title="按次授权提案与委托链"
                hint="记录每次敏感工具调用的提案（操作 + 参数 SHA-256 摘要）、确认人、一次性令牌前缀与消费时间；委托链为 人 → 会话 → Agent → 工具"
                filters={
                  <Select
                    allowClear
                    placeholder="按状态筛选"
                    style={{ width: 220 }}
                    value={statusFilter}
                    options={PROPOSAL_STATUS_OPTIONS}
                    onChange={(value) => {
                      setStatusFilter(value);
                      setProposalReload((key) => key + 1);
                    }}
                  />
                }
              >
                <PagedTable<AgentAuthProposalView>
                  rowKey="id"
                  columns={proposalColumns}
                  search={false}
                  options={false}
                  params={{ refreshToken, reloadKey: proposalReload, status: statusFilter }}
                  request={(params) =>
                    fetchPaged<AgentAuthProposalView>(
                      '/api/v1/admin/agent-identities/proposals',
                      params,
                      ['status'],
                      (msg) => message.error(msg),
                    )
                  }
                  scroll={{ x: 1520 }}
                />
              </ListPanel>
            ),
          },
        ]}
      />

      <Modal
        open={identityModalOpen}
        title="生成 Agent 工作负载身份"
        okText="生成"
        cancelText="取消"
        confirmLoading={identitySaving}
        onOk={() => void submitIdentity()}
        onCancel={() => setIdentityModalOpen(false)}
        destroyOnHidden
        width={560}
      >
        <Form<AgentIdentityForm> form={identityForm} layout="vertical">
          <Form.Item name="subjectType" label="主体类型" rules={[{ required: true }]}>
            <Select
              options={[
                { value: 'AGENT', label: 'AGENT（Agent 配置）' },
                { value: 'EXTERNAL_TOOL', label: 'EXTERNAL_TOOL（外部工具调用）' },
              ]}
            />
          </Form.Item>
          {subjectType === 'EXTERNAL_TOOL' ? (
            <Form.Item
              name="name"
              label="外部工具名称"
              rules={[{ required: true, message: '请输入外部工具名称' }]}
              extra="用于区分外部工具调用的工作负载身份（最长 100 字符）"
            >
              <Input maxLength={100} />
            </Form.Item>
          ) : (
            <Form.Item
              name="agentId"
              label="Agent"
              rules={[{ required: true, message: '请选择 Agent' }]}
              extra="已有 ACTIVE 身份时直接返回现有密钥（幂等）；轮换请使用列表中的「轮换」操作"
            >
              <Select showSearch optionFilterProp="label" options={agentOptions} placeholder="选择 Agent" />
            </Form.Item>
          )}
        </Form>
      </Modal>

      <Modal
        open={policyModalOpen}
        title={editingPolicy ? `编辑策略：${editingPolicy.name}` : '新建按次授权策略'}
        okText="保存"
        cancelText="取消"
        confirmLoading={policySaving}
        onOk={() => void submitPolicy()}
        onCancel={() => setPolicyModalOpen(false)}
        destroyOnHidden
        width={620}
      >
        <Form<AgentAuthPolicyForm> form={policyForm} layout="vertical">
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入策略名称' }]}>
            <Input maxLength={100} />
          </Form.Item>
          <Form.Item
            name="toolPattern"
            label="工具匹配模式"
            rules={[{ required: true, message: '请输入工具匹配模式' }]}
            extra="精确工具名或 * 通配（如 mcp__*、excel__write）；仅允许字母、数字、下划线、点、冒号、短横线与 *，最长 200 字符"
          >
            <Input maxLength={200} placeholder="mcp__*" />
          </Form.Item>
          <Form.Item name="agentProfileId" label="适用 Agent" rules={[{ required: true }]}>
            <Select
              showSearch
              optionFilterProp="label"
              options={[{ value: 0, label: '所有 Agent' }, ...agentOptions]}
            />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}

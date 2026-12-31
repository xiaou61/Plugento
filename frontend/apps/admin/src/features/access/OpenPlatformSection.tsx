import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Badge,
  Button,
  Flex,
  Modal,
  ModalForm,
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
  ProFormSelect,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { openPlatformApi } from './openPlatformApi';
import type { ApiKeyForm, ApiKeyView, EmbedAppForm, EmbedAppView, OAuthClientForm, OAuthClientView } from './types';

const SCOPE_OPTIONS = [
  { value: 'chat', label: 'chat · 对话 / Agent / 会话 / Run' },
  { value: 'sessions', label: 'sessions · 会话管理' },
  { value: 'workflows', label: 'workflows · 工作流管理' },
  { value: 'knowledge', label: 'knowledge · 知识库 / 记忆' },
  { value: 'a2a', label: 'a2a · A2A 互操作协议端点' },
];

type CredentialModal = {
  title: string;
  hint: string;
  rows: { label: string; value: string }[];
};

type AgentOption = { id: number; name: string; enabled: boolean };

export default function OpenPlatformSection() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  const [clients, setClients] = useState<OAuthClientView[]>([]);
  const [apiKeys, setApiKeys] = useState<ApiKeyView[]>([]);
  const [embedApps, setEmbedApps] = useState<EmbedAppView[]>([]);
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [credentialModal, setCredentialModal] = useState<CredentialModal | null>(null);

  const [clientModalOpen, setClientModalOpen] = useState(false);
  const [editingClient, setEditingClient] = useState<OAuthClientView | null>(null);
  const [apiKeyModalOpen, setApiKeyModalOpen] = useState(false);
  const [editingApiKey, setEditingApiKey] = useState<ApiKeyView | null>(null);
  const [embedModalOpen, setEmbedModalOpen] = useState(false);
  const [editingEmbed, setEditingEmbed] = useState<EmbedAppView | null>(null);

  useEffect(() => {
    let active = true;
    Promise.all([
      openPlatformApi.listOAuthClients(),
      openPlatformApi.listApiKeys(),
      openPlatformApi.listEmbedApps(),
      openPlatformApi.listAgents(),
    ])
      .then(([clientPage, keyPage, embedPage, agentList]) => {
        if (!active) return;
        setClients(clientPage.items);
        setApiKeys(keyPage.items);
        setEmbedApps(embedPage.items);
        setAgents(agentList);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载开放平台配置失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, reloadKey, message]);

  const agentName = (id: number | null) => {
    if (!id) return '未绑定';
    return agents.find((agent) => agent.id === id)?.name ?? `#${id}`;
  };
  const agentOptions = agents.map((agent) => ({
    value: agent.id,
    label: `${agent.name}（#${agent.id}）${agent.enabled ? '' : ' · 已停用'}`,
  }));

  async function toggleEnabled(kind: 'oauth' | 'api-key' | 'embed', item: { id: number; enabled: boolean }) {
    try {
      if (kind === 'oauth') await openPlatformApi.setOAuthClientEnabled(item.id, !item.enabled);
      else if (kind === 'api-key') await openPlatformApi.setApiKeyEnabled(item.id, !item.enabled);
      else await openPlatformApi.setEmbedAppEnabled(item.id, !item.enabled);
      message.success(item.enabled ? '已停用' : '已启用');
      reload();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    }
  }

  async function removeClient(item: OAuthClientView) {
    try {
      await openPlatformApi.removeOAuthClient(item.id);
      message.success('OAuth 应用已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeApiKey(item: ApiKeyView) {
    try {
      await openPlatformApi.removeApiKey(item.id);
      message.success('API Key 已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeEmbed(item: EmbedAppView) {
    try {
      await openPlatformApi.removeEmbedApp(item.id);
      message.success('嵌入应用已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  function embedScript(publicKey: string) {
    return `<script src="${window.location.origin}/api/v1/public/embed/${publicKey}/widget.js" async></script>`;
  }

  return (
    <>
      <ListPanel
        title="OAuth 应用（client_credentials）"
        hint="外部系统以客户端凭证换取 Bearer 访问令牌（oat_），按 scope（chat / sessions / workflows / knowledge / a2a）最小权限授权；clientSecret 只在创建时显示一次"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingClient(null);
              setClientModalOpen(true);
            }}
          >
            新增 OAuth 应用
          </Button>
        }
      >
        <Table<OAuthClientView>
          rowKey="id"
          dataSource={clients}
          pagination={false}
          scroll={{ x: 980 }}
          columns={[
            { title: '名称', dataIndex: 'name', width: 170, ellipsis: true },
            {
              title: 'Client ID',
              dataIndex: 'clientId',
              width: 220,
              render: (_, record) => (
                <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {record.clientId}
                </Typography.Text>
              ),
            },
            {
              title: 'Secret 前缀',
              dataIndex: 'secretPrefix',
              width: 140,
              render: (_, record) => <Typography.Text code>{record.secretPrefix}…</Typography.Text>,
            },
            {
              title: 'Scopes',
              dataIndex: 'scopes',
              width: 220,
              render: (_, record) => (
                <Space size={4} wrap>
                  {record.scopes.map((scope) => (
                    <Tag key={scope} color="blue">
                      {scope}
                    </Tag>
                  ))}
                </Space>
              ),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 110,
              render: (_, record) => (
                <Space size={8}>
                  <Switch
                    size="small"
                    checked={record.enabled}
                    onChange={() => void toggleEnabled('oauth', record)}
                    aria-label="启用状态"
                  />
                  <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
                </Space>
              ),
            },
            {
              title: '最近使用',
              dataIndex: 'lastUsedAt',
              width: 160,
              render: (_, record) => (record.lastUsedAt ? formatTime(record.lastUsedAt) : '—'),
            },
            {
              title: '操作',
              width: 130,
              render: (_, record) => (
                <Space size={4}>
                  <Button
                    size="small"
                    type="link"
                    onClick={() => {
                      setEditingClient(record);
                      setClientModalOpen(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Popconfirm
                    title="确认删除这个 OAuth 应用？其访问令牌将立即失效。"
                    onConfirm={() => void removeClient(record)}
                  >
                    <Button size="small" danger type="link">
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
        title="应用级 API Key"
        hint="以 X-API-Key 头或 Authorization: Bearer 调用开放 API（pak_ 前缀），可绑定单个 Agent 并设置有效期；明文只在创建时显示一次"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingApiKey(null);
              setApiKeyModalOpen(true);
            }}
          >
            新增 API Key
          </Button>
        }
      >
        <Table<ApiKeyView>
          rowKey="id"
          dataSource={apiKeys}
          pagination={false}
          scroll={{ x: 1040 }}
          columns={[
            { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
            {
              title: 'Key 前缀',
              dataIndex: 'keyPrefix',
              width: 150,
              render: (_, record) => <Typography.Text code>{record.keyPrefix}…</Typography.Text>,
            },
            {
              title: '绑定 Agent',
              dataIndex: 'agentProfileId',
              width: 160,
              render: (_, record) => agentName(record.agentProfileId),
            },
            {
              title: 'Scopes',
              dataIndex: 'scopes',
              width: 200,
              render: (_, record) => (
                <Space size={4} wrap>
                  {record.scopes.map((scope) => (
                    <Tag key={scope} color="blue">
                      {scope}
                    </Tag>
                  ))}
                </Space>
              ),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 110,
              render: (_, record) => (
                <Space size={8}>
                  <Switch
                    size="small"
                    checked={record.enabled}
                    onChange={() => void toggleEnabled('api-key', record)}
                    aria-label="启用状态"
                  />
                  <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
                </Space>
              ),
            },
            {
              title: '有效期至',
              dataIndex: 'expiresAt',
              width: 160,
              render: (_, record) => (record.expiresAt ? formatTime(record.expiresAt) : '—'),
            },
            {
              title: '操作',
              width: 130,
              render: (_, record) => (
                <Space size={4}>
                  <Button
                    size="small"
                    type="link"
                    onClick={() => {
                      setEditingApiKey(record);
                      setApiKeyModalOpen(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Popconfirm
                    title="确认删除这个 API Key？删除后立即失效。"
                    onConfirm={() => void removeApiKey(record)}
                  >
                    <Button size="small" danger type="link">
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
        title="网页嵌入应用（Chat SDK）"
        hint="复制一段 script 嵌入任意网页：右下角浮窗聊天，访客以匿名会话与绑定 Agent 对话；allowedOrigins 为空表示仅同源，多个来源每行一个（如 https://example.com）"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingEmbed(null);
              setEmbedModalOpen(true);
            }}
          >
            新增嵌入应用
          </Button>
        }
      >
        <Table<EmbedAppView>
          rowKey="id"
          dataSource={embedApps}
          pagination={false}
          scroll={{ x: 1040 }}
          columns={[
            { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
            {
              title: 'Public Key',
              dataIndex: 'publicKey',
              width: 200,
              render: (_, record) => (
                <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {record.publicKey}
                </Typography.Text>
              ),
            },
            {
              title: '绑定 Agent',
              dataIndex: 'agentProfileId',
              width: 150,
              render: (_, record) => agentName(record.agentProfileId),
            },
            { title: '标题', dataIndex: 'title', width: 150, ellipsis: true },
            {
              title: '允许来源',
              dataIndex: 'allowedOrigins',
              width: 230,
              ellipsis: true,
              render: (_, record) => (record.allowedOrigins.length > 0 ? record.allowedOrigins.join('、') : '仅同源'),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 110,
              render: (_, record) => (
                <Space size={8}>
                  <Switch
                    size="small"
                    checked={record.enabled}
                    onChange={() => void toggleEnabled('embed', record)}
                    aria-label="启用状态"
                  />
                  <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
                </Space>
              ),
            },
            {
              title: '操作',
              width: 200,
              render: (_, record) => (
                <Space size={4}>
                  <Button
                    size="small"
                    type="link"
                    onClick={() =>
                      setCredentialModal({
                        title: '嵌入代码',
                        hint: '把以下代码放到目标网页 </body> 前即可出现右下角聊天入口。',
                        rows: [
                          { label: '嵌入脚本', value: embedScript(record.publicKey) },
                          {
                            label: '独立页面地址',
                            value: `${window.location.origin}/api/v1/public/embed/${record.publicKey}/page`,
                          },
                        ],
                      })
                    }
                  >
                    嵌入代码
                  </Button>
                  <Button
                    size="small"
                    type="link"
                    onClick={() => {
                      setEditingEmbed(record);
                      setEmbedModalOpen(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Popconfirm
                    title="确认删除这个嵌入应用？访客会话将一并清理。"
                    onConfirm={() => void removeEmbed(record)}
                  >
                    <Button size="small" danger type="link">
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </ListPanel>

      <ModalForm<OAuthClientForm>
        key={editingClient ? `oauth-${editingClient.id}` : 'oauth-new'}
        open={clientModalOpen}
        onOpenChange={(open) => {
          setClientModalOpen(open);
          if (!open) setEditingClient(null);
        }}
        title={editingClient ? `编辑 OAuth 应用：${editingClient.name}` : '新增 OAuth 应用'}
        width={560}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingClient
            ? { name: editingClient.name, scopes: editingClient.scopes, enabled: editingClient.enabled }
            : { scopes: ['chat'], enabled: true }
        }
        onFinish={async (values) => {
          try {
            if (editingClient) {
              await openPlatformApi.updateOAuthClient(editingClient.id, values);
              message.success('OAuth 应用已更新');
            } else {
              const created = await openPlatformApi.createOAuthClient(values);
              const tokenUrl = `${window.location.origin}/api/v1/oauth/token`;
              setCredentialModal({
                title: 'OAuth 应用已创建：clientSecret 仅显示一次',
                hint: `令牌端点：POST ${tokenUrl}（grant_type=client_credentials）。请立即保存 clientSecret，关闭后无法再次查看。`,
                rows: [
                  { label: 'Client ID', value: created.client.clientId },
                  { label: 'Client Secret', value: created.clientSecret },
                  { label: 'Scopes', value: created.client.scopes.join(' ') },
                ],
              });
            }
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
        <ProFormSelect
          name="scopes"
          label="Scopes（默认最小权限 chat；不允许 admin）"
          mode="multiple"
          options={SCOPE_OPTIONS}
          rules={[{ required: true, message: '请选择至少一个 scope' }]}
        />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      <ModalForm<ApiKeyForm>
        key={editingApiKey ? `api-key-${editingApiKey.id}` : 'api-key-new'}
        open={apiKeyModalOpen}
        onOpenChange={(open) => {
          setApiKeyModalOpen(open);
          if (!open) setEditingApiKey(null);
        }}
        title={editingApiKey ? `编辑 API Key：${editingApiKey.name}` : '新增 API Key'}
        width={560}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingApiKey
            ? {
                name: editingApiKey.name,
                scopes: editingApiKey.scopes,
                agentProfileId: editingApiKey.agentProfileId ?? 0,
                enabled: editingApiKey.enabled,
              }
            : { scopes: ['chat'], expiresInDays: 365, agentProfileId: 0, enabled: true }
        }
        onFinish={async (values) => {
          try {
            if (editingApiKey) {
              await openPlatformApi.updateApiKey(editingApiKey.id, values);
              message.success('API Key 已更新');
            } else {
              const created = await openPlatformApi.createApiKey(values);
              setCredentialModal({
                title: 'API Key 已创建：明文仅显示一次',
                hint: '调用时携带请求头 X-API-Key: <key> 或 Authorization: Bearer <key>；请立即保存。',
                rows: [
                  { label: 'API Key', value: created.apiKey },
                  { label: 'Scopes', value: created.key.scopes.join(' ') },
                ],
              });
            }
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
        <ProFormSelect
          name="agentProfileId"
          label="绑定 Agent（仅可对该 Agent 创建会话/发起 Run；0 表示不绑定）"
          options={[{ value: 0, label: '不绑定 Agent' }, ...agentOptions]}
        />
        <ProFormSelect
          name="scopes"
          label="Scopes"
          mode="multiple"
          options={SCOPE_OPTIONS}
          rules={[{ required: true, message: '请选择至少一个 scope' }]}
        />
        {!editingApiKey && (
          <ProFormDigit
            name="expiresInDays"
            label="有效期（天，1~3650）"
            min={1}
            max={3650}
            fieldProps={{ precision: 0 }}
            rules={[{ required: true, message: '请输入有效期天数' }]}
          />
        )}
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      <ModalForm<EmbedAppForm>
        key={editingEmbed ? `embed-${editingEmbed.id}` : 'embed-new'}
        open={embedModalOpen}
        onOpenChange={(open) => {
          setEmbedModalOpen(open);
          if (!open) setEditingEmbed(null);
        }}
        title={editingEmbed ? `编辑嵌入应用：${editingEmbed.name}` : '新增嵌入应用'}
        width={600}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingEmbed
            ? {
                name: editingEmbed.name,
                agentProfileId: editingEmbed.agentProfileId,
                title: editingEmbed.title,
                allowedOrigins: editingEmbed.allowedOrigins.join('\n'),
                enabled: editingEmbed.enabled,
              }
            : { enabled: true }
        }
        onFinish={async (values) => {
          try {
            if (editingEmbed) {
              await openPlatformApi.updateEmbedApp(editingEmbed.id, values);
              message.success('嵌入应用已更新');
              reload();
            } else {
              const created = await openPlatformApi.createEmbedApp(values);
              setCredentialModal({
                title: '嵌入应用已创建',
                hint: '复制以下脚本到目标网页；允许的来源为空时仅同源可调用公开对话接口。',
                rows: [
                  { label: 'Public Key', value: created.publicKey },
                  { label: '嵌入脚本', value: embedScript(created.publicKey) },
                ],
              });
              reload();
            }
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
        <ProFormSelect
          name="agentProfileId"
          label="绑定 Agent"
          showSearch
          options={agentOptions}
          rules={[{ required: true, message: '请选择 Agent' }]}
        />
        <ProFormText name="title" label="聊天窗口标题（留空使用 Agent 名称）" placeholder="例如：智能助手" />
        <ProFormTextArea
          name="allowedOrigins"
          label="允许的来源域名（每行一个，留空表示仅同源）"
          fieldProps={{ rows: 3 }}
          placeholder={'https://www.example.com\nhttps://app.example.com'}
        />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      {credentialModal && (
        <Modal
          open
          title={credentialModal.title}
          width={640}
          onCancel={() => setCredentialModal(null)}
          footer={
            <Button type="primary" onClick={() => setCredentialModal(null)}>
              我已保存
            </Button>
          }
        >
          <Flex vertical gap="var(--pl-space-12)">
            <Typography.Text type="secondary">{credentialModal.hint}</Typography.Text>
            {credentialModal.rows.map((row) => (
              <div key={row.label}>
                <Typography.Text strong>{row.label}</Typography.Text>
                <Typography.Paragraph copyable code style={{ wordBreak: 'break-all', marginTop: 4 }}>
                  {row.value}
                </Typography.Paragraph>
              </div>
            ))}
          </Flex>
        </Modal>
      )}
    </>
  );
}

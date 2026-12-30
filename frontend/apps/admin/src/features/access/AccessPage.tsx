import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import {
  App as AntApp,
  Badge,
  Button,
  Flex,
  ModalForm,
  PlusOutlined,
  Popconfirm,
  ProFormDependency,
  ProFormDigit,
  ProFormSelect,
  ProFormSwitch,
  ProFormText,
  Space,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { accessApi } from './api';
import OpenPlatformSection from './OpenPlatformSection';
import type {
  ImChannelForm,
  ImChannelView,
  SsoProviderForm,
  SsoProviderView,
  WeComChannelForm,
  WeComChannelView,
} from './types';

export default function AccessPage() {
  const { message } = AntApp.useApp();
  const { capabilities } = useCapabilities();
  const imEnabled = capabilities.has('im-channel');
  const refreshToken = useAdminRefreshToken();
  const [ssoProviders, setSsoProviders] = useState<SsoProviderView[]>([]);
  const [wecomChannels, setWecomChannels] = useState<WeComChannelView[]>([]);
  const [ssoModalOpen, setSsoModalOpen] = useState(false);
  const [editingSso, setEditingSso] = useState<SsoProviderView | null>(null);
  const [wecomModalOpen, setWecomModalOpen] = useState(false);
  const [editingWecomChannel, setEditingWecomChannel] = useState<WeComChannelView | null>(null);
  const [imChannels, setImChannels] = useState<ImChannelView[]>([]);
  const [imModalOpen, setImModalOpen] = useState(false);
  const [editingImChannel, setEditingImChannel] = useState<ImChannelView | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    Promise.all([
      accessApi.listProviders(),
      accessApi.listWecomChannels().catch(() => [] as WeComChannelView[]),
      accessApi.listImChannels().catch(() => [] as ImChannelView[]),
    ])
      .then(([providers, channels, ims]) => {
        if (!active) return;
        setSsoProviders(providers);
        setWecomChannels(channels);
        setImChannels(ims);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载企业接入配置失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, reloadKey, message]);

  async function removeProvider(id: number) {
    try {
      await accessApi.removeProvider(id);
      message.success('身份提供方已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeWecomChannel(id: number) {
    try {
      await accessApi.removeWecomChannel(id);
      message.success('企业微信渠道已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeImChannel(id: number) {
    try {
      await accessApi.removeImChannel(id);
      message.success('IM 渠道已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <ListPanel
        title="企业接入"
        hint="企业单点登录：OIDC（Authorization Code + PKCE）与企业微信网页授权；启用后登录页出现对应入口，首次登录可按配置自动开通 MEMBER 成员"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingSso(null);
              setSsoModalOpen(true);
            }}
          >
            新增身份提供方
          </Button>
        }
      >
        <Table<SsoProviderView>
          rowKey="id"
          dataSource={ssoProviders}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
            {
              title: 'Provider Key',
              dataIndex: 'key',
              width: 160,
              render: (_, record) => <Typography.Text code>{record.key}</Typography.Text>,
            },
            {
              title: '类型',
              dataIndex: 'kind',
              width: 110,
              render: (_, record) => (
                <Tag color={record.kind === 'wecom' ? 'green' : 'blue'}>
                  {record.kind === 'wecom' ? '企业微信' : 'OIDC'}
                </Tag>
              ),
            },
            {
              title: '配置',
              ellipsis: true,
              render: (_, record) =>
                record.kind === 'wecom'
                  ? `corpId ${String(record.config.corpId ?? '')} · agentId ${String(record.config.agentId ?? '')}`
                  : String(record.config.issuer ?? ''),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 90,
              render: (_, record) => (
                <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
              ),
            },
            {
              title: '回调路径',
              width: 250,
              render: (_, record) => (
                <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {`/api/v1/auth/sso/${record.key}/callback`}
                </Typography.Text>
              ),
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
                      setEditingSso(record);
                      setSsoModalOpen(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Popconfirm title="确认删除这个身份提供方？" onConfirm={() => void removeProvider(record.id)}>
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
        title="企业微信渠道"
        hint="自建应用接收消息回调 → 触发 Run → 互动卡片/文本确认 → 结果发回企业微信；回调 Token 与 EncodingAESKey 加密保存、只写不回显"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingWecomChannel(null);
              setWecomModalOpen(true);
            }}
          >
            新增企业微信渠道
          </Button>
        }
      >
        <Table<WeComChannelView>
          rowKey="id"
          dataSource={wecomChannels}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
            {
              title: 'Channel Key',
              dataIndex: 'channelKey',
              width: 150,
              render: (_, record) => <Typography.Text code>{record.channelKey}</Typography.Text>,
            },
            {
              title: '企业微信应用',
              width: 200,
              ellipsis: true,
              render: (_, record) => {
                const provider = ssoProviders.find((item) => item.id === record.providerId);
                return provider ? `${provider.name}（${provider.key}）` : `#${record.providerId}`;
              },
            },
            {
              title: '默认 Agent',
              dataIndex: 'defaultAgentProfileId',
              width: 110,
              render: (_, record) => (record.defaultAgentProfileId ? `#${record.defaultAgentProfileId}` : '工作区默认'),
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 90,
              render: (_, record) => (
                <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
              ),
            },
            {
              title: '回调路径',
              width: 280,
              render: (_, record) => (
                <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {`/api/v1/channels/wecom/${record.channelKey}/callback`}
                </Typography.Text>
              ),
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
                      setEditingWecomChannel(record);
                      setWecomModalOpen(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Popconfirm title="确认删除这个企业微信渠道？" onConfirm={() => void removeWecomChannel(record.id)}>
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

      {imEnabled && (
        <ListPanel
          title="钉钉 / 飞书渠道"
          hint="机器人回调验签/解密 → 触发 Run → 文本确认（回复同意/拒绝）与澄清编号问答；密钥加密保存、只写不回显"
          extra={
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => {
                setEditingImChannel(null);
                setImModalOpen(true);
              }}
            >
              新增钉钉/飞书渠道
            </Button>
          }
        >
          <Table<ImChannelView>
            rowKey="id"
            dataSource={imChannels}
            pagination={false}
            columns={[
              {
                title: '类型',
                dataIndex: 'channelType',
                width: 100,
                render: (_, record) => (
                  <Tag color={record.channelType === 'dingtalk' ? 'blue' : 'cyan'}>
                    {record.channelType === 'dingtalk' ? '钉钉' : '飞书'}
                  </Tag>
                ),
              },
              { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
              {
                title: 'Channel Key',
                dataIndex: 'channelKey',
                width: 150,
                render: (_, record) => <Typography.Text code>{record.channelKey}</Typography.Text>,
              },
              {
                title: '配置',
                width: 200,
                ellipsis: true,
                render: (_, record) => `${record.appId || '—'}${record.apiBaseUrl ? ` · ${record.apiBaseUrl}` : ''}`,
              },
              {
                title: '状态',
                dataIndex: 'enabled',
                width: 90,
                render: (_, record) => (
                  <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
                ),
              },
              {
                title: '回调路径',
                width: 300,
                render: (_, record) => (
                  <Typography.Text code copyable style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {`/api/v1/channels/${record.channelType}/${record.channelKey}/callback`}
                  </Typography.Text>
                ),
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
                        setEditingImChannel(record);
                        setImModalOpen(true);
                      }}
                    >
                      编辑
                    </Button>
                    <Popconfirm title="确认删除这个 IM 渠道？" onConfirm={() => void removeImChannel(record.id)}>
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
      )}

      <OpenPlatformSection />

      <ModalForm<SsoProviderForm>
        key={editingSso ? `sso-${editingSso.id}` : 'sso-new'}
        open={ssoModalOpen}
        onOpenChange={setSsoModalOpen}
        title={editingSso ? `编辑身份提供方：${editingSso.name}` : '新增身份提供方'}
        width={600}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingSso
            ? {
                key: editingSso.key,
                kind: editingSso.kind,
                name: editingSso.name,
                enabled: editingSso.enabled,
                issuer: String(editingSso.config.issuer ?? ''),
                clientId: String(editingSso.config.clientId ?? ''),
                scopes: String(editingSso.config.scopes ?? 'openid profile email'),
                allowedDomains: String(editingSso.config.allowedDomains ?? ''),
                corpId: String(editingSso.config.corpId ?? ''),
                agentId: String(editingSso.config.agentId ?? ''),
                apiBase: String(editingSso.config.apiBase ?? ''),
                authorizeEndpoint: String(editingSso.config.authorizeEndpoint ?? ''),
                autoProvision: editingSso.config.autoProvision !== false,
                secret: '',
              }
            : {
                kind: 'oidc',
                enabled: true,
                scopes: 'openid profile email',
                autoProvision: true,
              }
        }
        onFinish={async (values) => {
          try {
            if (editingSso) {
              await accessApi.updateProvider(editingSso.id, values);
              message.success('身份提供方已更新');
            } else {
              await accessApi.createProvider(values);
              message.success('身份提供方已新增');
            }
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText
          name="key"
          label="Provider Key（登录入口路径标识）"
          disabled={!!editingSso}
          placeholder="例如 corp-oidc / wecom"
          rules={[{ required: true, message: '请输入 Provider Key' }]}
        />
        <ProFormSelect
          name="kind"
          label="类型"
          disabled={!!editingSso}
          options={[
            { value: 'oidc', label: 'OIDC（OpenID Connect 标准）' },
            { value: 'wecom', label: '企业微信（网页授权登录）' },
          ]}
          rules={[{ required: true, message: '请选择类型' }]}
        />
        <ProFormText name="name" label="显示名称" rules={[{ required: true, message: '请输入显示名称' }]} />
        <ProFormDependency name={['kind']}>
          {({ kind }) =>
            kind === 'wecom' ? (
              <>
                <ProFormText name="corpId" label="企业 CorpID" rules={[{ required: true, message: '请输入 CorpID' }]} />
                <ProFormText
                  name="agentId"
                  label="应用 AgentId"
                  rules={[{ required: true, message: '请输入 AgentId' }]}
                />
                <ProFormText
                  name="apiBase"
                  label="API Base（可选，默认企业微信官方地址）"
                  placeholder="https://qyapi.weixin.qq.com"
                />
                <ProFormText
                  name="authorizeEndpoint"
                  label="授权端点（可选，默认企业微信 OAuth2 网页授权）"
                  placeholder="https://open.weixin.qq.com/connect/oauth2/authorize"
                />
              </>
            ) : (
              <>
                <ProFormText
                  name="issuer"
                  label="Issuer / Discovery 地址"
                  placeholder="https://idp.example.com/realms/corp"
                  rules={[{ required: true, message: '请输入 Issuer' }]}
                />
                <ProFormText
                  name="clientId"
                  label="Client ID"
                  rules={[{ required: true, message: '请输入 Client ID' }]}
                />
                <ProFormText name="scopes" label="Scopes" placeholder="openid profile email" />
              </>
            )
          }
        </ProFormDependency>
        <ProFormText
          name="allowedDomains"
          label="允许的邮箱域名（逗号分隔，可选）"
          placeholder="example.com,corp.example.com"
        />
        <ProFormText.Password
          name="secret"
          label="Client Secret / 企业微信应用 Secret"
          placeholder={editingSso?.hasSecret ? '已配置，留空保持不变' : '请输入密钥（只写不回显）'}
          rules={editingSso ? [] : [{ required: true, message: '请输入密钥' }]}
        />
        <ProFormSwitch name="autoProvision" label="首次登录自动开通 MEMBER 成员" />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      <ModalForm<WeComChannelForm>
        key={editingWecomChannel ? `wecom-${editingWecomChannel.id}` : 'wecom-new'}
        open={wecomModalOpen}
        onOpenChange={setWecomModalOpen}
        title={editingWecomChannel ? `编辑企业微信渠道：${editingWecomChannel.name}` : '新增企业微信渠道'}
        width={600}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingWecomChannel
            ? {
                channelKey: editingWecomChannel.channelKey,
                name: editingWecomChannel.name,
                providerId: editingWecomChannel.providerId,
                defaultAgentProfileId: editingWecomChannel.defaultAgentProfileId ?? undefined,
                enabled: editingWecomChannel.enabled,
                callbackToken: '',
                encodingAesKey: '',
              }
            : { enabled: true }
        }
        onFinish={async (values) => {
          try {
            if (editingWecomChannel) {
              await accessApi.updateWecomChannel(editingWecomChannel.id, values);
              message.success('企业微信渠道已更新');
            } else {
              await accessApi.createWecomChannel(values);
              message.success('企业微信渠道已新增');
            }
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText
          name="channelKey"
          label="Channel Key（回调路径标识）"
          disabled={!!editingWecomChannel}
          placeholder="例如 corp-wecom"
          rules={[{ required: true, message: '请输入 Channel Key' }]}
        />
        <ProFormText name="name" label="显示名称" rules={[{ required: true, message: '请输入显示名称' }]} />
        <ProFormSelect
          name="providerId"
          label="企业微信身份提供方（复用其 corpId / agentId / secret）"
          options={ssoProviders
            .filter((provider) => provider.kind === 'wecom')
            .map((provider) => ({ value: provider.id, label: `${provider.name}（${provider.key}）` }))}
          rules={[{ required: true, message: '请先在企业身份提供方中配置企业微信类型' }]}
        />
        <ProFormDigit name="defaultAgentProfileId" label="默认 Agent ID（可选，留空使用工作区默认 Agent）" min={1} />
        <ProFormText.Password
          name="callbackToken"
          label="回调 Token"
          placeholder={editingWecomChannel?.hasCallbackToken ? '已配置，留空保持不变' : '与企微后台接收消息配置一致'}
          rules={editingWecomChannel ? [] : [{ required: true, message: '请输入回调 Token' }]}
        />
        <ProFormText.Password
          name="encodingAesKey"
          label="EncodingAESKey（43 位）"
          placeholder={editingWecomChannel?.hasEncodingAesKey ? '已配置，留空保持不变' : '与企微后台接收消息配置一致'}
          rules={editingWecomChannel ? [] : [{ required: true, message: '请输入 EncodingAESKey' }]}
        />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      <ModalForm<ImChannelForm>
        key={editingImChannel ? `im-${editingImChannel.id}` : 'im-new'}
        open={imModalOpen}
        onOpenChange={setImModalOpen}
        title={editingImChannel ? `编辑 IM 渠道：${editingImChannel.name}` : '新增钉钉/飞书渠道'}
        width={600}
        modalProps={{ destroyOnHidden: true }}
        initialValues={
          editingImChannel
            ? {
                channelType: editingImChannel.channelType,
                channelKey: editingImChannel.channelKey,
                name: editingImChannel.name,
                defaultAgentProfileId: editingImChannel.defaultAgentProfileId ?? undefined,
                enabled: editingImChannel.enabled,
                appId: editingImChannel.appId,
                apiBaseUrl: editingImChannel.apiBaseUrl,
              }
            : { channelType: 'dingtalk', enabled: true }
        }
        onFinish={async (values) => {
          try {
            if (editingImChannel) {
              await accessApi.updateImChannel(editingImChannel.id, values);
              message.success('IM 渠道已更新');
            } else {
              await accessApi.createImChannel(values);
              message.success('IM 渠道已新增');
            }
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormSelect
          name="channelType"
          label="渠道类型"
          disabled={!!editingImChannel}
          options={[
            { value: 'dingtalk', label: '钉钉机器人' },
            { value: 'feishu', label: '飞书机器人' },
          ]}
          rules={[{ required: true, message: '请选择渠道类型' }]}
        />
        <ProFormText
          name="channelKey"
          label="Channel Key（回调路径标识）"
          disabled={!!editingImChannel}
          placeholder="例如 dt-assistant / fs-assistant"
          rules={[{ required: true, message: '请输入 Channel Key' }]}
        />
        <ProFormText name="name" label="显示名称" rules={[{ required: true, message: '请输入显示名称' }]} />
        <ProFormText name="appId" label="App ID（飞书必填）" />
        <ProFormText
          name="apiBaseUrl"
          label="API Base（可选，默认飞书官方地址）"
          placeholder="https://open.feishu.cn"
        />
        <ProFormDigit name="defaultAgentProfileId" label="默认 Agent ID（可选，留空使用工作区默认 Agent）" min={1} />
        <ProFormText.Password
          name="signingSecret"
          label="钉钉签名密钥（signingSecret）"
          placeholder={editingImChannel?.hasSecret ? '已配置，留空保持不变' : '钉钉机器人加签密钥'}
        />
        <ProFormText.Password
          name="appSecret"
          label="飞书 App Secret"
          placeholder={editingImChannel?.hasSecret ? '已配置，留空保持不变' : '飞书应用 App Secret'}
        />
        <ProFormText.Password
          name="verificationToken"
          label="飞书 Verification Token"
          placeholder={editingImChannel?.hasSecret ? '已配置，留空保持不变' : '飞书事件订阅 Verification Token'}
        />
        <ProFormText.Password
          name="encryptKey"
          label="飞书 Encrypt Key（可选，配置后回调加密与验签）"
          placeholder={editingImChannel?.hasSecret ? '已配置，留空保持不变' : '飞书事件订阅 Encrypt Key'}
        />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>
    </Flex>
  );
}

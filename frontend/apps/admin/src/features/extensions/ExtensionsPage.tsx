import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import {
  Alert,
  App as AntApp,
  ApiOutlined,
  AppstoreOutlined,
  Avatar,
  Badge,
  Button,
  Card,
  Col,
  Drawer,
  Empty,
  Flex,
  Form,
  Input,
  JsonView,
  List,
  Modal,
  Popconfirm,
  PlusOutlined,
  Row,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  Tooltip,
  Typography,
  Upload,
  UploadOutlined,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { ExtensionView } from '../../shared/types';
import { SectionHead } from '../../shared/ui';
import { extensionsApi } from './api';
import { TRUST_LEVEL_META } from './constants';
import type {
  ExtensionConfigView,
  ExtensionLogView,
  ExtensionVersionView,
  GatewayPluginForm,
  GatewayServerOption,
  PluginDraftInput,
  PluginDraftPreview,
} from './types';

export default function ExtensionsPage() {
  const { message } = AntApp.useApp();
  const { capabilities, refresh: refreshCapabilities } = useCapabilities();
  const mcpGatewayEnabled = capabilities.has('mcp-gateway');
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [pluginExtensions, setPluginExtensions] = useState<ExtensionView[] | null>(null);
  const [gatewayPluginOpen, setGatewayPluginOpen] = useState(false);
  const [gatewayPluginServers, setGatewayPluginServers] = useState<GatewayServerOption[] | null>(null);
  const [gatewayPluginSaving, setGatewayPluginSaving] = useState(false);
  const [gatewayPluginServerRef, setGatewayPluginServerRef] = useState('');
  const [gatewayPluginForm] = Form.useForm<GatewayPluginForm>();
  const [draftOpen, setDraftOpen] = useState(false);
  const [draftSaving, setDraftSaving] = useState(false);
  const [draftPreview, setDraftPreview] = useState<PluginDraftPreview | null>(null);
  const [draftForm] = Form.useForm<PluginDraftInput>();
  const [configExt, setConfigExt] = useState<ExtensionView | null>(null);
  const [configData, setConfigData] = useState<ExtensionConfigView | null>(null);
  const [configValues, setConfigValues] = useState<Record<string, string>>({});
  const [configIsolation, setConfigIsolation] = useState('WORKSPACE');
  const [configOpen, setConfigOpen] = useState(false);
  const [configSaving, setConfigSaving] = useState(false);
  const [logsExt, setLogsExt] = useState<ExtensionView | null>(null);
  const [logsData, setLogsData] = useState<ExtensionLogView | null>(null);
  const [logsOpen, setLogsOpen] = useState(false);
  const [versionsExt, setVersionsExt] = useState<ExtensionView | null>(null);
  const [versions, setVersions] = useState<ExtensionVersionView[]>([]);
  const [versionsOpen, setVersionsOpen] = useState(false);

  const reload = () => {
    setReloadKey((key) => key + 1);
    void refreshCapabilities();
  };

  useEffect(() => {
    let active = true;
    extensionsApi
      .list()
      .then((items) => {
        if (active) setPluginExtensions(items);
      })
      .catch((e) => {
        if (!active) return;
        setPluginExtensions([]);
        message.error(errorText(e, '加载插件失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, message]);

  async function toggleExtension(ext: ExtensionView) {
    try {
      await extensionsApi.setEnabled(ext.id, !ext.enabled);
      message.success(ext.enabled ? '插件已停用' : '插件已启用');
      reload();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    }
  }

  async function installExtension(file: File) {
    try {
      await extensionsApi.install(file);
      message.success('插件已安装');
      reload();
    } catch (e) {
      message.error(errorText(e, '安装失败'));
    }
  }

  async function uninstallExtension(ext: ExtensionView) {
    try {
      await extensionsApi.remove(ext.id);
      message.success('插件已卸载');
      reload();
    } catch (e) {
      message.error(errorText(e, '卸载失败'));
    }
  }

  function openDraftModal() {
    setDraftPreview(null);
    draftForm.resetFields();
    draftForm.setFieldsValue({
      version: '0.1.0',
      trustLevel: 'community',
      readOnly: false,
      inputSchema: '{"type":"object","properties":{"input":{"type":"string","description":"输入内容"}}}',
      responseTemplate: '已收到：{input}',
    });
    setDraftOpen(true);
  }

  async function validateDraft(): Promise<PluginDraftInput | null> {
    try {
      const values = await draftForm.validateFields();
      return {
        ...values,
        id: values.id.trim(),
        name: values.name.trim(),
        toolName: values.toolName.trim(),
        toolDescription: values.toolDescription.trim(),
      };
    } catch {
      return null;
    }
  }

  async function previewDraft() {
    const values = await validateDraft();
    if (!values) return;
    setDraftSaving(true);
    try {
      setDraftPreview(await extensionsApi.previewDraft(values));
    } catch (e) {
      message.error(errorText(e, '预览失败'));
    } finally {
      setDraftSaving(false);
    }
  }

  async function installDraft() {
    const values = await validateDraft();
    if (!values) return;
    setDraftSaving(true);
    try {
      await extensionsApi.createDraft(values);
      message.success('插件草稿已生成并安装');
      setDraftOpen(false);
      reload();
    } catch (e) {
      message.error(errorText(e, '安装失败'));
    } finally {
      setDraftSaving(false);
    }
  }

  async function openGatewayPluginModal() {
    setGatewayPluginServerRef('');
    setGatewayPluginServers(null);
    setGatewayPluginOpen(true);
    try {
      setGatewayPluginServers(await extensionsApi.loadMcpServers());
    } catch (e) {
      setGatewayPluginServers([]);
      message.error(errorText(e, '加载 MCP Server 列表失败'));
    }
  }

  async function submitGatewayPlugin() {
    let values: GatewayPluginForm;
    try {
      values = await gatewayPluginForm.validateFields();
    } catch {
      return;
    }
    setGatewayPluginSaving(true);
    try {
      await extensionsApi.createGatewayPlugin(values);
      message.success('已从 MCP 网关接入插件');
      setGatewayPluginOpen(false);
      reload();
    } catch (e) {
      message.error(errorText(e, '接入失败'));
    } finally {
      setGatewayPluginSaving(false);
    }
  }

  async function openExtensionConfig(ext: ExtensionView) {
    try {
      const data = await extensionsApi.loadConfig(ext.id);
      setConfigExt(ext);
      setConfigData(data);
      setConfigValues({ ...data.values });
      setConfigIsolation(ext.runtimeIsolation ?? 'WORKSPACE');
      setConfigOpen(true);
    } catch (e) {
      message.error(errorText(e, '加载插件配置失败'));
    }
  }

  async function saveExtensionConfig() {
    if (!configExt) return;
    setConfigSaving(true);
    try {
      const isolationChanged = configIsolation !== (configExt.runtimeIsolation ?? 'WORKSPACE');
      if (isolationChanged) {
        await extensionsApi.setRuntimeIsolation(configExt.id, configIsolation);
      }
      if (configData && configData.fields.length > 0) {
        setConfigData(await extensionsApi.saveConfig(configExt.id, configValues));
      }
      message.success('插件设置已保存');
      setConfigOpen(false);
      reload();
    } catch (e) {
      message.error(errorText(e, '保存插件设置失败'));
    } finally {
      setConfigSaving(false);
    }
  }

  async function openExtensionLogs(ext: ExtensionView) {
    try {
      const data = await extensionsApi.loadLogs(ext.id);
      setLogsExt(ext);
      setLogsData(data);
      setLogsOpen(true);
    } catch (e) {
      message.error(errorText(e, '加载插件日志失败'));
    }
  }

  async function openExtensionVersions(ext: ExtensionView) {
    try {
      const data = await extensionsApi.loadVersions(ext.id);
      setVersionsExt(ext);
      setVersions(data);
      setVersionsOpen(true);
    } catch (e) {
      message.error(errorText(e, '加载版本历史失败'));
    }
  }

  async function rollbackVersion(version: string) {
    if (!versionsExt) return;
    try {
      await extensionsApi.rollback(versionsExt.id, version);
      message.success(`已回滚到版本 ${version}`);
      setVersionsOpen(false);
      reload();
    } catch (e) {
      message.error(errorText(e, '回滚失败'));
    }
  }

  const gatewayPluginChosenServer =
    gatewayPluginServers?.find((server) => server.ref === gatewayPluginServerRef) ?? null;

  return (
    <>
      <section>
        <SectionHead
          title={
            <>
              已安装插件 <span className="plugento-count-pill">{pluginExtensions?.length ?? 0}</span>
            </>
          }
          hint="给 Agent 增加能力的工具包，启用后可在「Agent 市场」的技能组合中使用"
          extra={
            <Space>
              {mcpGatewayEnabled && (
                <Button icon={<ApiOutlined />} onClick={() => void openGatewayPluginModal()}>
                  从 MCP 网关接入
                </Button>
              )}
              <Button icon={<PlusOutlined />} onClick={openDraftModal}>
                生成插件草稿
              </Button>
              <Upload
                accept=".zip"
                showUploadList={false}
                beforeUpload={(file) => {
                  void installExtension(file);
                  return false;
                }}
              >
                <Button icon={<UploadOutlined />}>上传插件包 zip</Button>
              </Upload>
            </Space>
          }
        />
        {pluginExtensions === null ? (
          <Flex justify="center" style={{ padding: 'var(--pl-space-40)' }}>
            <Spin />
          </Flex>
        ) : pluginExtensions.length === 0 ? (
          <Card className="plugento-empty-card">
            <Empty description="还没有安装插件，上传插件包 zip 即可安装" />
          </Card>
        ) : (
          <Row gutter={[16, 16]} align="stretch">
            {pluginExtensions.map((ext) => {
              const trust = TRUST_LEVEL_META[ext.trustLevel] ?? { label: ext.trustLevel, color: 'default', hint: '' };
              return (
                <Col key={ext.id} xs={24} md={12} xl={8}>
                  <Card
                    size="small"
                    className="plugento-market-card"
                    title={
                      <Space size={10} className="plugento-market-title">
                        <Avatar
                          shape="square"
                          size={36}
                          style={{ background: 'var(--pl-primary-soft)', color: 'var(--pl-primary)', flex: '0 0 auto' }}
                          icon={<AppstoreOutlined />}
                        />
                        <span className="plugento-market-name" title={ext.name}>
                          {ext.name}
                        </span>
                      </Space>
                    }
                    extra={
                      <Space size={6}>
                        <Tag>v{ext.version}</Tag>
                        <Badge status={ext.enabled ? 'success' : 'default'} text={ext.enabled ? '已启用' : '已停用'} />
                      </Space>
                    }
                  >
                    <div className="plugento-market-body">
                      <div className="plugento-market-desc">{ext.description || '暂无说明'}</div>
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">接入方式</span>
                        {ext.serverRef ? <Tag color="purple">网关接入 · {ext.serverRef}</Tag> : <Tag>本地进程</Tag>}
                      </div>
                      {ext.serverRef && (
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">工具与别名</span>
                          <Space size={4} wrap>
                            {ext.mcpTools && ext.mcpTools.length > 0 ? (
                              ext.mcpTools.slice(0, 4).map((tool) => (
                                <Tag key={tool} color="geekblue">
                                  {tool}
                                </Tag>
                              ))
                            ) : (
                              <Tag>全部工具</Tag>
                            )}
                            {ext.mcpTools && ext.mcpTools.length > 4 && (
                              <Typography.Text type="secondary">等 {ext.mcpTools.length} 个</Typography.Text>
                            )}
                            {ext.toolAliases &&
                              Object.entries(ext.toolAliases).map(([tool, aliases]) => (
                                <Tooltip key={tool} title={`${tool}：${aliases.join('、')}`}>
                                  <Tag color="cyan">
                                    {tool} 别名 {aliases.length}
                                  </Tag>
                                </Tooltip>
                              ))}
                          </Space>
                        </div>
                      )}
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">运行隔离</span>
                        <Tag color={ext.runtimeIsolation === 'GLOBAL' ? 'orange' : 'blue'}>
                          {ext.runtimeIsolation === 'GLOBAL' ? '全局共享' : '按工作区隔离'}
                        </Tag>
                      </div>
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">可信等级</span>
                        <Tooltip title={trust.hint || undefined}>
                          <Tag color={trust.color}>{trust.label}</Tag>
                        </Tooltip>
                      </div>
                      <div className="plugento-market-footer">
                        <Space size={4} wrap>
                          <Button size="small" onClick={() => void openExtensionConfig(ext)}>
                            配置
                          </Button>
                          <Button size="small" onClick={() => void openExtensionLogs(ext)}>
                            日志
                          </Button>
                          <Button size="small" onClick={() => void openExtensionVersions(ext)}>
                            版本
                          </Button>
                          {ext.removable && (
                            <Popconfirm title="确认卸载这个插件？" onConfirm={() => void uninstallExtension(ext)}>
                              <Button size="small" danger type="link">
                                卸载
                              </Button>
                            </Popconfirm>
                          )}
                        </Space>
                        <Button
                          size="small"
                          type={ext.enabled ? 'default' : 'primary'}
                          danger={ext.enabled}
                          onClick={() => void toggleExtension(ext)}
                        >
                          {ext.enabled ? '停用' : '启用'}
                        </Button>
                      </div>
                    </div>
                  </Card>
                </Col>
              );
            })}
          </Row>
        )}
      </section>

      <Modal
        open={configOpen}
        title={`插件设置：${configExt?.name ?? configExt?.id ?? ''}`}
        okText="保存设置"
        cancelText="取消"
        confirmLoading={configSaving}
        onOk={() => void saveExtensionConfig()}
        onCancel={() => setConfigOpen(false)}
        destroyOnHidden
        width={560}
      >
        <Form layout="vertical" style={{ marginTop: 'var(--pl-space-12)' }}>
          <Form.Item
            label="运行隔离"
            extra={
              configIsolation === 'GLOBAL'
                ? '全局共享：所有工作区共用同一个插件进程，只使用一份全局配置（各工作区单独保存的配置不生效）'
                : '按工作区隔离：每个工作区使用自己的配置与独立插件进程，互不串用'
            }
          >
            <Select
              value={configIsolation}
              options={[
                { value: 'WORKSPACE', label: '按工作区隔离（推荐）' },
                { value: 'GLOBAL', label: '全局共享' },
              ]}
              onChange={(value) => setConfigIsolation(String(value))}
            />
          </Form.Item>
        </Form>
        {configData && configData.fields.length > 0 ? (
          <Form layout="vertical">
            {configData.fields.map((field) => (
              <Form.Item
                key={field.key}
                label={field.label}
                required={field.required}
                extra={field.description || (field.secret ? '密钥只写不回显，留空表示保持已配置的值不变' : undefined)}
              >
                {field.type === 'secret' ? (
                  <Input.Password
                    value={configValues[field.key] ?? ''}
                    placeholder={configData.configuredSecrets.includes(field.key) ? '已配置，留空保持不变' : '请输入'}
                    autoComplete="new-password"
                    onChange={(event) => setConfigValues((prev) => ({ ...prev, [field.key]: event.target.value }))}
                  />
                ) : field.type === 'select' ? (
                  <Select
                    value={configValues[field.key] ?? field.defaultValue ?? undefined}
                    options={field.options.map((option) => ({ value: option, label: option }))}
                    onChange={(value) => setConfigValues((prev) => ({ ...prev, [field.key]: String(value) }))}
                  />
                ) : field.type === 'boolean' ? (
                  <Select
                    value={configValues[field.key] ?? field.defaultValue ?? 'false'}
                    options={[
                      { value: 'true', label: '是' },
                      { value: 'false', label: '否' },
                    ]}
                    onChange={(value) => setConfigValues((prev) => ({ ...prev, [field.key]: String(value) }))}
                  />
                ) : (
                  <Input
                    type={field.type === 'number' ? 'number' : 'text'}
                    value={configValues[field.key] ?? ''}
                    placeholder={field.defaultValue ?? ''}
                    onChange={(event) => setConfigValues((prev) => ({ ...prev, [field.key]: event.target.value }))}
                  />
                )}
              </Form.Item>
            ))}
          </Form>
        ) : (
          <Alert type="info" showIcon message="该扩展未声明配置项" />
        )}
      </Modal>

      <Drawer
        open={logsOpen}
        title={`插件日志：${logsExt?.name ?? logsExt?.id ?? ''}`}
        width={760}
        onClose={() => setLogsOpen(false)}
      >
        {logsData && (
          <Flex vertical gap="var(--pl-space-12)">
            <Space wrap>
              <Badge status={logsData.enabled ? 'success' : 'default'} text={logsData.enabled ? '已启用' : '已停用'} />
              <Tag>运行状态：{logsData.runtimeState}</Tag>
              <Tag color={logsData.connected ? 'blue' : 'default'}>
                {logsData.connected ? '会话已连接' : '会话未启动'}
              </Tag>
              {logsData.lastError && <Typography.Text type="danger">{logsData.lastError}</Typography.Text>}
            </Space>
            {logsData.lines.length > 0 ? (
              <pre className="plugento-log-view">{logsData.lines.join('\n')}</pre>
            ) : (
              <Empty description="暂无插件日志（插件启动后的 stderr 会记录在这里）" />
            )}
          </Flex>
        )}
      </Drawer>

      <Modal
        open={versionsOpen}
        title={`版本历史：${versionsExt?.name ?? versionsExt?.id ?? ''}`}
        footer={null}
        width={720}
        onCancel={() => setVersionsOpen(false)}
        destroyOnHidden
      >
        <List
          dataSource={versions}
          locale={{ emptyText: '暂无版本记录（只有通过管理端 zip 安装的插件才有版本历史）' }}
          renderItem={(item) => (
            <List.Item
              actions={[
                <Button
                  key="rollback"
                  size="small"
                  disabled={item.active}
                  onClick={() => void rollbackVersion(item.version)}
                >
                  {item.active ? '当前版本' : '回滚到此版本'}
                </Button>,
              ]}
            >
              <List.Item.Meta
                title={
                  <Space>
                    <Typography.Text code>{item.version}</Typography.Text>
                    {item.active && <Tag color="green">当前</Tag>}
                  </Space>
                }
                description={`安装时间：${formatTime(item.installedAt)} · ${item.packagePath}`}
              />
            </List.Item>
          )}
        />
      </Modal>

      <Modal
        open={gatewayPluginOpen}
        title="从 MCP 网关接入插件"
        width={560}
        okText="接入"
        cancelText="取消"
        confirmLoading={gatewayPluginSaving}
        onOk={() => void submitGatewayPlugin()}
        onCancel={() => {
          if (!gatewayPluginSaving) setGatewayPluginOpen(false);
        }}
        destroyOnHidden
      >
        <Form<GatewayPluginForm>
          form={gatewayPluginForm}
          layout="vertical"
          initialValues={{ trustLevel: 'community', tools: [] }}
          onValuesChange={(changed) => {
            if ('serverRef' in changed) {
              const ref = changed.serverRef ?? '';
              setGatewayPluginServerRef(ref);
              const server = gatewayPluginServers?.find((item) => item.ref === ref);
              if (server && !gatewayPluginForm.getFieldValue('name')) {
                gatewayPluginForm.setFieldValue('name', server.name);
              }
            }
          }}
        >
          <Form.Item
            name="serverRef"
            label="MCP Server"
            rules={[{ required: true, message: '请选择已在网关登记的 MCP Server' }]}
            extra={
              gatewayPluginChosenServer
                ? `该 Server 协商到的 MCP 协议版本：${gatewayPluginChosenServer.protocolVersion || '未协商'}；先到「MCP 网关」页登记并刷新工具清单，此处仅生成插件接入清单，不复制凭据`
                : '先到「MCP 网关」页登记并刷新工具清单；此处仅生成插件接入清单，不复制凭据'
            }
          >
            <Select
              loading={gatewayPluginServers === null}
              placeholder="选择网关中的 MCP Server"
              options={(gatewayPluginServers ?? []).map((server) => ({
                value: server.ref,
                label: `${server.name}（${server.ref}）${server.protocolVersion ? ` · MCP ${server.protocolVersion}` : ''}${server.enabled ? '' : '（已停用）'}`,
                disabled: !server.enabled,
              }))}
            />
          </Form.Item>
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item
              name="id"
              label="插件 ID"
              style={{ flex: 1, minWidth: 180 }}
              rules={[
                { required: true, message: '请输入插件 ID' },
                { pattern: /^[a-z0-9][a-z0-9-]*$/, message: '仅支持小写字母、数字和连字符' },
              ]}
            >
              <Input placeholder="例如 excel-gateway" />
            </Form.Item>
            <Form.Item
              name="name"
              label="名称"
              style={{ flex: 1, minWidth: 180 }}
              rules={[{ required: true, message: '请输入插件名称' }]}
            >
              <Input placeholder="例如 Excel 表格（网关）" />
            </Form.Item>
          </Flex>
          <Form.Item
            name="tools"
            label="开放工具"
            extra={
              gatewayPluginChosenServer && gatewayPluginChosenServer.tools.length === 0
                ? '该 Server 尚未缓存工具清单，请先到「MCP 网关」页点击「刷新工具」'
                : '不选表示开放该 MCP Server 的全部工具；选择后仅暴露所选工具'
            }
          >
            <Select
              mode="multiple"
              allowClear
              optionFilterProp="label"
              placeholder="选择允许 Agent 调用的工具（可选）"
              options={(gatewayPluginChosenServer?.tools ?? []).map((tool) => ({
                value: tool.name,
                label: tool.name,
              }))}
            />
          </Form.Item>
          <Form.Item name="trustLevel" label="可信等级">
            <Select
              options={[
                { value: 'community', label: '社区（所有工具调用都需要确认）' },
                { value: 'verified', label: '已验证（只读工具自动执行，写操作需确认）' },
              ]}
            />
          </Form.Item>
          <Form.Item name="description" label="简介">
            <Input.TextArea rows={2} placeholder="一句话说明这个插件给 Agent 增加什么能力（可选）" />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        open={draftOpen}
        title="生成插件草稿"
        width={680}
        destroyOnHidden
        onCancel={() => setDraftOpen(false)}
        footer={[
          <Button key="cancel" onClick={() => setDraftOpen(false)}>
            取消
          </Button>,
          <Button key="preview" loading={draftSaving} onClick={() => void previewDraft()}>
            预览
          </Button>,
          <Button key="install" type="primary" loading={draftSaving} onClick={() => void installDraft()}>
            生成并安装
          </Button>,
        ]}
      >
        <Form form={draftForm} layout="vertical" style={{ marginTop: 'var(--pl-space-12)' }}>
          <Form.Item
            name="id"
            label="插件 ID（小写字母/数字/连字符）"
            rules={[{ required: true, message: '请输入插件 ID' }]}
          >
            <Input placeholder="例如 report-tools" />
          </Form.Item>
          <Form.Item name="name" label="插件名称" rules={[{ required: true, message: '请输入插件名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="description" label="插件说明">
            <Input />
          </Form.Item>
          <Row gutter={12}>
            <Col span={8}>
              <Form.Item name="version" label="版本">
                <Input />
              </Form.Item>
            </Col>
            <Col span={8}>
              <Form.Item name="trustLevel" label="可信等级">
                <Select
                  options={[
                    { value: 'community', label: 'community（所有工具需确认）' },
                    { value: 'verified', label: 'verified（只读工具免确认）' },
                  ]}
                />
              </Form.Item>
            </Col>
            <Col span={8}>
              <Form.Item name="readOnly" label="只读工具" valuePropName="checked">
                <Switch />
              </Form.Item>
            </Col>
          </Row>
          <Form.Item name="toolName" label="工具名" rules={[{ required: true, message: '请输入工具名' }]}>
            <Input placeholder="例如 greet" />
          </Form.Item>
          <Form.Item name="toolDescription" label="工具说明" rules={[{ required: true, message: '请输入工具说明' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="inputSchema" label="入参 JSON Schema">
            <Input.TextArea rows={3} />
          </Form.Item>
          <Form.Item name="responseTemplate" label="返回文本模板（支持 {字段名} 占位符）">
            <Input.TextArea rows={2} />
          </Form.Item>
        </Form>
        {draftPreview && (
          <Alert
            type="info"
            showIcon
            message="草稿预览（生成前已校验，仅展示 manifest 与 server.py）"
            description={
              <Flex vertical gap="var(--pl-space-8)">
                <JsonView value={draftPreview.manifestJson} maxHeight={180} />
                <JsonView value={draftPreview.serverPy} maxHeight={220} />
              </Flex>
            }
          />
        )}
      </Modal>
    </>
  );
}

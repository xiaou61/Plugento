import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Modal,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormDependency,
  ProFormDigit,
  ProFormSelect,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Space,
  Switch,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { BulkActionBar, ListPanel } from '../../shared/ui';
import { promptsApi } from '../prompts/api';
import type { PromptTemplateSummary } from '../prompts/types';
import { webhooksApi } from './api';
import type { WebhookTriggerForm, WebhookTriggerView } from './types';

export default function WebhooksPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [newWebhookToken, setNewWebhookToken] = useState<string | null>(null);
  const [selectedIds, setSelectedIds] = useState<number[]>([]);
  const [promptOptions, setPromptOptions] = useState<PromptTemplateSummary[]>([]);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    promptsApi
      .options()
      .then((items) => {
        if (active) setPromptOptions(items);
      })
      .catch(() => {
        if (active) setPromptOptions([]);
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken]);

  async function runBulk(action: (id: number) => Promise<unknown>, verb: string) {
    const results = await Promise.allSettled(selectedIds.map((id) => action(id)));
    const ok = results.filter((result) => result.status === 'fulfilled').length;
    const failed = results.length - ok;
    if (failed === 0) message.success(`已${verb} ${ok} 项`);
    else if (ok > 0) message.warning(`已${verb} ${ok} 项，${failed} 项失败`);
    else message.error(`${verb}失败`);
    setSelectedIds([]);
    reload();
  }

  async function toggleTrigger(trigger: WebhookTriggerView, enabled: boolean) {
    try {
      await webhooksApi.setEnabled(trigger.id, enabled);
      message.success(enabled ? 'Webhook 已启用' : 'Webhook 已停用');
      reload();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    }
  }

  async function deleteTrigger(id: number) {
    try {
      await webhooksApi.remove(id);
      message.success('Webhook 已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const promptFields = (
    <>
      <ProFormSelect
        name="promptTemplateId"
        label="提示词模板"
        allowClear
        showSearch
        options={promptOptions.map((template) => ({
          value: template.id,
          label: `${template.name}（${template.key} · 线上 v${template.publishedVersion ?? '-'}）`,
        }))}
        placeholder="不选则使用下方文本提示词"
      />
      <ProFormDependency name={['promptTemplateId']}>
        {({ promptTemplateId }) => {
          if (!promptTemplateId) {
            return (
              <ProFormTextArea name="prompt" label="提示词" rules={[{ required: true, message: '请输入提示词' }]} />
            );
          }
          const template = promptOptions.find((item) => item.id === promptTemplateId);
          return (
            <>
              {template?.variables.map((variable) => (
                <ProFormText
                  key={variable.name}
                  name={['promptVariables', variable.name]}
                  label={`变量：${variable.label || variable.name}`}
                  rules={
                    variable.required && !variable.defaultValue
                      ? [{ required: true, message: `请填写必填变量 ${variable.label || variable.name}` }]
                      : undefined
                  }
                  fieldProps={{
                    placeholder: variable.defaultValue
                      ? `默认：${variable.defaultValue}（留空使用默认值）`
                      : `输入 ${variable.name}`,
                  }}
                />
              ))}
              <Typography.Text type="secondary">
                已选提示词模板：触发时按模板线上版本渲染（跟随模板发布自动更新），事件 JSON 追加在末尾。
              </Typography.Text>
            </>
          );
        }}
      </ProFormDependency>
    </>
  );

  const webhookColumns: ProColumns<WebhookTriggerView>[] = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    {
      title: 'Token 前缀',
      dataIndex: 'tokenPrefix',
      width: 140,
      render: (_, record) => <Typography.Text code>{record.tokenPrefix}…</Typography.Text>,
    },
    { title: '会话', dataIndex: 'sessionId', width: 80 },
    {
      title: '限流',
      dataIndex: 'rateLimitPerMinute',
      width: 130,
      render: (_, record) =>
        record.rateLimitPerMinute == null ? (
          <Typography.Text type="secondary">跟随平台设置</Typography.Text>
        ) : (
          `${record.rateLimitPerMinute} 次/分`
        ),
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 90,
      render: (_, record) => (
        <Switch checked={record.enabled} onChange={(checked) => void toggleTrigger(record, checked)} />
      ),
    },
    {
      title: '最近触发',
      dataIndex: 'lastTriggeredAt',
      width: 190,
      render: (_, record) => formatTime(record.lastTriggeredAt),
    },
    { title: '最近错误', dataIndex: 'lastError', ellipsis: true, render: (_, record) => record.lastError || '—' },
    {
      title: '操作',
      valueType: 'option',
      width: 150,
      render: (_, record) => (
        <Space size={4}>
          <ModalForm<WebhookTriggerForm>
            title={`编辑 Webhook 触发器：${record.name}`}
            width={560}
            initialValues={{
              name: record.name,
              sessionId: record.sessionId,
              prompt: record.prompt,
              promptTemplateId: record.promptTemplateId ?? undefined,
              promptVariables: record.promptVariables ?? {},
              rateLimitPerMinute: record.rateLimitPerMinute,
              enabled: record.enabled,
            }}
            trigger={
              <Button size="small" type="link">
                编辑
              </Button>
            }
            onFinish={async (values) => {
              try {
                await webhooksApi.update(record.id, {
                  ...values,
                  promptTemplateId: values.promptTemplateId ?? 0,
                });
                message.success('Webhook 已更新');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '更新失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormDigit name="sessionId" label="会话 ID" rules={[{ required: true, message: '请输入会话 ID' }]} />
            {promptFields}
            <ProFormDigit
              name="rateLimitPerMinute"
              label="限流（次/分钟）"
              min={0}
              max={600}
              tooltip="留空跟随平台设置；0 表示关闭限流；范围 0~600"
              fieldProps={{ precision: 0 }}
            />
            <ProFormSwitch name="enabled" label="启用" />
          </ModalForm>
          <Popconfirm title="确认删除这个 Webhook 触发器？" onConfirm={() => void deleteTrigger(record.id)}>
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <>
      <ListPanel
        title="Webhook 触发器"
        hint="外部 POST /api/v1/triggers/webhook/{token} 触发绑定会话的 Run；token 仅创建时显示一次"
        extra={
          <ModalForm<WebhookTriggerForm>
            title="新建 Webhook 触发器"
            width={560}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新建 Webhook 触发器
              </Button>
            }
            onFinish={async (values) => {
              try {
                const result = await webhooksApi.create({ ...values, promptTemplateId: values.promptTemplateId ?? 0 });
                setNewWebhookToken(result.token);
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormDigit name="sessionId" label="会话 ID" rules={[{ required: true, message: '请输入会话 ID' }]} />
            {promptFields}
            <ProFormDigit
              name="rateLimitPerMinute"
              label="限流（次/分钟）"
              min={0}
              max={600}
              tooltip="留空跟随平台设置；0 表示关闭限流；范围 0~600"
              fieldProps={{ precision: 0 }}
            />
            <ProFormSwitch name="enabled" label="启用" initialValue />
          </ModalForm>
        }
      >
        <BulkActionBar count={selectedIds.length} onClear={() => setSelectedIds([])}>
          <Button size="small" onClick={() => void runBulk((id) => webhooksApi.setEnabled(id, true), '启用')}>
            批量启用
          </Button>
          <Button size="small" onClick={() => void runBulk((id) => webhooksApi.setEnabled(id, false), '停用')}>
            批量停用
          </Button>
          <Popconfirm
            title={`确认删除选中的 ${selectedIds.length} 个 Webhook 触发器？`}
            onConfirm={() => void runBulk((id) => webhooksApi.remove(id), '删除')}
          >
            <Button size="small" danger>
              批量删除
            </Button>
          </Popconfirm>
        </BulkActionBar>
        <PagedTable<WebhookTriggerView>
          rowKey="id"
          columns={webhookColumns}
          search={false}
          options={false}
          rowSelection={{
            selectedRowKeys: selectedIds,
            onChange: (keys) => setSelectedIds(keys.map(Number)),
          }}
          params={{ refreshToken, reload: reloadKey }}
          request={(params) =>
            fetchPaged<WebhookTriggerView>('/api/v1/admin/webhook-triggers', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 1100 }}
        />
      </ListPanel>

      {newWebhookToken && (
        <Modal
          open
          title="Webhook 已创建：请立即复制 token（仅显示一次）"
          footer={
            <Button type="primary" onClick={() => setNewWebhookToken(null)}>
              我已保存 token
            </Button>
          }
          onCancel={() => setNewWebhookToken(null)}
          width={560}
        >
          <Typography.Paragraph copyable code style={{ wordBreak: 'break-all' }}>
            {newWebhookToken}
          </Typography.Paragraph>
          <Typography.Text type="secondary">关闭后将无法再次查看，需删除重建才能获得新 token。</Typography.Text>
        </Modal>
      )}
    </>
  );
}

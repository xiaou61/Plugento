import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Drawer,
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
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { BulkActionBar, ListPanel } from '../../shared/ui';
import { promptsApi } from '../prompts/api';
import type { PromptTemplateSummary } from '../prompts/types';
import { pushDeliveriesApi, scheduledTasksApi } from './api';
import type { PushDeliveryView, ScheduledTaskForm, ScheduledTaskView } from './types';

export default function ScheduledPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [selectedIds, setSelectedIds] = useState<number[]>([]);
  const [promptOptions, setPromptOptions] = useState<PromptTemplateSummary[]>([]);
  const [pushOpen, setPushOpen] = useState(false);
  const [pushReload, setPushReload] = useState(0);
  const [pushFilter, setPushFilter] = useState<{ sourceType: string; sourceId: number; label: string } | null>(null);
  const [retrying, setRetrying] = useState<number | null>(null);
  const reload = () => setReloadKey((key) => key + 1);

  async function retryPush(id: number) {
    setRetrying(id);
    try {
      const result = await pushDeliveriesApi.retry(id);
      if (result.status === 'SUCCESS') {
        message.success('已重试推送并发送成功');
      } else {
        message.warning(`已重试推送，仍未成功：${result.lastError ?? result.status}`);
      }
      setPushReload((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '重试失败'));
    } finally {
      setRetrying(null);
    }
  }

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

  async function toggleTask(task: ScheduledTaskView, enabled: boolean) {
    try {
      await scheduledTasksApi.setEnabled(task.id, enabled);
      message.success(enabled ? '定时任务已启用' : '定时任务已停用');
      reload();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    }
  }

  async function deleteTask(id: number) {
    try {
      await scheduledTasksApi.remove(id);
      message.success('定时任务已删除');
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
                已选提示词模板：定时触发时按模板线上版本渲染（跟随模板发布自动更新）。
              </Typography.Text>
            </>
          );
        }}
      </ProFormDependency>
    </>
  );

  const pushColumns: ProColumns<PushDeliveryView>[] = [
    {
      title: '时间',
      dataIndex: 'createdAt',
      width: 160,
      render: (_, record) => (
        <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>{formatTime(record.createdAt)}</Typography.Text>
      ),
    },
    {
      title: '来源',
      dataIndex: 'sourceType',
      width: 130,
      render: (_, record) => (
        <Typography.Text code>
          {record.sourceType}
          {record.sourceId ? ` #${record.sourceId}` : ''}
        </Typography.Text>
      ),
    },
    {
      title: '渠道 / 目标',
      dataIndex: 'target',
      width: 170,
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Tag style={{ width: 'fit-content', marginInlineEnd: 0 }}>{record.channelType}</Tag>
          <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>{record.target}</Typography.Text>
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (_, record) => (
        <Tag color={record.status === 'SUCCESS' ? 'green' : record.status === 'FAILED' ? 'red' : 'gold'}>
          {record.status}
        </Tag>
      ),
    },
    { title: '尝试', dataIndex: 'attempts', width: 60 },
    {
      title: '最近错误',
      dataIndex: 'lastError',
      ellipsis: true,
      render: (_, record) =>
        record.lastError ? (
          <Typography.Text type="danger" ellipsis={{ tooltip: record.lastError }} style={{ maxWidth: 200 }}>
            {record.lastError}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 70,
      render: (_, record) => (
        <Button size="small" type="link" loading={retrying === record.id} onClick={() => void retryPush(record.id)}>
          重试
        </Button>
      ),
    },
  ];

  const scheduledColumns: ProColumns<ScheduledTaskView>[] = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    { title: '会话', dataIndex: 'sessionId', width: 80 },
    {
      title: 'Cron（UTC）',
      dataIndex: 'cronExpression',
      width: 150,
      render: (_, record) => <Typography.Text code>{record.cronExpression}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 90,
      render: (_, record) => (
        <Switch checked={record.enabled} onChange={(checked) => void toggleTask(record, checked)} />
      ),
    },
    { title: '下次执行', dataIndex: 'nextRunAt', width: 190, render: (_, record) => formatTime(record.nextRunAt) },
    { title: '上次执行', dataIndex: 'lastRunAt', width: 190, render: (_, record) => formatTime(record.lastRunAt) },
    { title: '最近错误', dataIndex: 'lastError', ellipsis: true, render: (_, record) => record.lastError || '—' },
    {
      title: '操作',
      valueType: 'option',
      width: 210,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type="link"
            onClick={() => {
              setPushFilter({ sourceType: 'scheduled-task', sourceId: record.id, label: record.name });
              setPushOpen(true);
            }}
          >
            推送记录
          </Button>
          <ModalForm<ScheduledTaskForm>
            title={`编辑定时任务：${record.name}`}
            width={560}
            initialValues={{
              name: record.name,
              sessionId: record.sessionId,
              cronExpression: record.cronExpression,
              prompt: record.prompt,
              promptTemplateId: record.promptTemplateId ?? undefined,
              promptVariables: record.promptVariables ?? {},
              pushChannelType: record.pushChannelType ?? undefined,
              pushChannelKey: record.pushChannelKey ?? undefined,
              pushTarget: record.pushTarget ?? undefined,
              enabled: record.enabled,
            }}
            trigger={
              <Button size="small" type="link">
                编辑
              </Button>
            }
            onFinish={async (values) => {
              try {
                await scheduledTasksApi.update(record.id, {
                  ...values,
                  promptTemplateId: values.promptTemplateId ?? 0,
                  pushChannelType: values.pushChannelType ?? '',
                  pushChannelKey: (values.pushChannelKey ?? '').trim(),
                  pushTarget: (values.pushTarget ?? '').trim(),
                });
                message.success('定时任务已更新');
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
            <ProFormText
              name="cronExpression"
              label="cron 表达式（UTC，6 段）"
              rules={[{ required: true, message: '请输入 cron 表达式' }]}
            />
            <ProFormSelect
              name="pushChannelType"
              label="结果推送渠道（可选，需同时填写 Key 与目标）"
              allowClear
              options={[
                { value: 'wecom', label: '企业微信' },
                { value: 'dingtalk', label: '钉钉' },
                { value: 'feishu', label: '飞书' },
                { value: 'email', label: '邮件（SMTP）' },
              ]}
            />
            <ProFormText
              name="pushChannelKey"
              label="推送渠道 Key"
              placeholder="渠道管理中的 channelKey（邮件推送可留空）"
            />
            <ProFormText
              name="pushTarget"
              label="推送目标"
              placeholder="企微成员 userid / 钉钉用户 / 飞书 open_id / 邮箱地址"
            />
            {promptFields}
            <ProFormSwitch name="enabled" label="启用" />
          </ModalForm>
          <Popconfirm title="确认删除这个定时任务？" onConfirm={() => void deleteTask(record.id)}>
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
        title="定时任务"
        hint="按 cron（UTC，6 段：秒 分 时 日 月 周）周期向会话发起 Run，可按任务配置结果推送到企业微信/钉钉/飞书"
        extra={
          <Space>
            <Button
              onClick={() => {
                setPushFilter(null);
                setPushOpen(true);
              }}
            >
              推送记录
            </Button>
            <ModalForm<ScheduledTaskForm>
              title="新建定时任务"
              width={560}
              trigger={
                <Button type="primary" icon={<PlusOutlined />}>
                  新建定时任务
                </Button>
              }
              onFinish={async (values) => {
                try {
                  await scheduledTasksApi.create({
                    ...values,
                    promptTemplateId: values.promptTemplateId ?? 0,
                    pushChannelType: values.pushChannelType ?? '',
                    pushChannelKey: (values.pushChannelKey ?? '').trim(),
                    pushTarget: (values.pushTarget ?? '').trim(),
                  });
                  message.success('定时任务已创建');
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
              <ProFormText
                name="cronExpression"
                label="cron 表达式（UTC，6 段）"
                initialValue="0 9 * * * *"
                rules={[{ required: true, message: '请输入 cron 表达式' }]}
              />
              <ProFormSelect
                name="pushChannelType"
                label="结果推送渠道（可选，需同时填写 Key 与目标）"
                allowClear
                options={[
                  { value: 'wecom', label: '企业微信' },
                  { value: 'dingtalk', label: '钉钉' },
                  { value: 'feishu', label: '飞书' },
                  { value: 'email', label: '邮件（SMTP）' },
                ]}
              />
              <ProFormText
                name="pushChannelKey"
                label="推送渠道 Key"
                placeholder="渠道管理中的 channelKey（邮件推送可留空）"
              />
              <ProFormText
                name="pushTarget"
                label="推送目标"
                placeholder="企微成员 userid / 钉钉用户 / 飞书 open_id / 邮箱地址"
              />
              {promptFields}
              <ProFormSwitch name="enabled" label="启用" initialValue />
            </ModalForm>
          </Space>
        }
      >
        <BulkActionBar count={selectedIds.length} onClear={() => setSelectedIds([])}>
          <Button size="small" onClick={() => void runBulk((id) => scheduledTasksApi.setEnabled(id, true), '启用')}>
            批量启用
          </Button>
          <Button size="small" onClick={() => void runBulk((id) => scheduledTasksApi.setEnabled(id, false), '停用')}>
            批量停用
          </Button>
          <Popconfirm
            title={`确认删除选中的 ${selectedIds.length} 个定时任务？`}
            onConfirm={() => void runBulk((id) => scheduledTasksApi.remove(id), '删除')}
          >
            <Button size="small" danger>
              批量删除
            </Button>
          </Popconfirm>
        </BulkActionBar>
        <PagedTable<ScheduledTaskView>
          rowKey="id"
          columns={scheduledColumns}
          search={false}
          options={false}
          rowSelection={{
            selectedRowKeys: selectedIds,
            onChange: (keys) => setSelectedIds(keys.map(Number)),
          }}
          params={{ refreshToken, reload: reloadKey }}
          request={(params) =>
            fetchPaged<ScheduledTaskView>('/api/v1/admin/scheduled-tasks', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 1050 }}
        />
      </ListPanel>
      <Drawer
        open={pushOpen}
        title={pushFilter ? `推送记录：${pushFilter.label}` : '主动推送投递记录'}
        width={880}
        onClose={() => setPushOpen(false)}
      >
        <PagedTable<PushDeliveryView>
          rowKey="id"
          columns={pushColumns}
          search={false}
          options={false}
          params={{
            refreshToken,
            reload: pushReload,
            sourceType: pushFilter?.sourceType,
            sourceId: pushFilter?.sourceId,
          }}
          request={(params) =>
            fetchPaged<PushDeliveryView>('/api/v1/admin/push-deliveries', params, ['sourceType', 'sourceId'], (msg) =>
              message.error(msg),
            )
          }
          scroll={{ x: 860 }}
        />
      </Drawer>
    </>
  );
}

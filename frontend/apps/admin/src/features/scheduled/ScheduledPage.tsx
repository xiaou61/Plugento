import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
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
import { scheduledTasksApi } from './api';
import type { ScheduledTaskForm, ScheduledTaskView } from './types';

export default function ScheduledPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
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
      width: 150,
      render: (_, record) => (
        <Space size={4}>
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
              ]}
            />
            <ProFormText name="pushChannelKey" label="推送渠道 Key" placeholder="渠道管理中的 channelKey" />
            <ProFormText name="pushTarget" label="推送目标" placeholder="企微成员 userid / 钉钉用户 / 飞书 open_id" />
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
    <ListPanel
      title="定时任务"
      hint="按 cron（UTC，6 段：秒 分 时 日 月 周）周期向会话发起 Run"
      extra={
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
            ]}
          />
          <ProFormText name="pushChannelKey" label="推送渠道 Key" placeholder="渠道管理中的 channelKey" />
          <ProFormText name="pushTarget" label="推送目标" placeholder="企微成员 userid / 钉钉用户 / 飞书 open_id" />
          {promptFields}
          <ProFormSwitch name="enabled" label="启用" initialValue />
        </ModalForm>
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
  );
}

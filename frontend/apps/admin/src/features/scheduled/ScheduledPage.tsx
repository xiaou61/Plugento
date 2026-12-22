import { useState } from 'react';
import {
  App as AntApp,
  Button,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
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
import { ListPanel } from '../../shared/ui';
import { scheduledTasksApi } from './api';
import type { ScheduledTaskForm, ScheduledTaskView } from './types';

export default function ScheduledPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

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
              enabled: record.enabled,
            }}
            trigger={
              <Button size="small" type="link">
                编辑
              </Button>
            }
            onFinish={async (values) => {
              try {
                await scheduledTasksApi.update(record.id, values);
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
            <ProFormTextArea name="prompt" label="提示词" rules={[{ required: true, message: '请输入提示词' }]} />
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
              await scheduledTasksApi.create(values);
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
          <ProFormTextArea name="prompt" label="提示词" rules={[{ required: true, message: '请输入提示词' }]} />
          <ProFormSwitch name="enabled" label="启用" initialValue />
        </ModalForm>
      }
    >
      <PagedTable<ScheduledTaskView>
        rowKey="id"
        columns={scheduledColumns}
        search={false}
        options={false}
        params={{ refreshToken, reload: reloadKey }}
        request={(params) =>
          fetchPaged<ScheduledTaskView>('/api/v1/admin/scheduled-tasks', params, [], (msg) => message.error(msg))
        }
        scroll={{ x: 1050 }}
      />
    </ListPanel>
  );
}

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
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { modelsApi } from './api';
import { LlmModelPickerField } from './LlmModelPickerField';
import type { LlmForm, LlmProfileView } from './types';

export default function ModelsPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  async function deleteLlm(id: number) {
    try {
      await modelsApi.remove(id);
      message.success('模型配置已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const llmColumns: ProColumns<LlmProfileView>[] = [
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    {
      title: 'Base URL',
      dataIndex: 'baseUrl',
      render: (_, record) => (
        <Typography.Text
          code
          ellipsis={{ tooltip: record.baseUrl }}
          style={{ maxWidth: 320, display: 'inline-block', verticalAlign: 'bottom', fontSize: 'var(--pl-font-sm)' }}
        >
          {record.baseUrl}
        </Typography.Text>
      ),
    },
    { title: '模型', dataIndex: 'model', width: 170, ellipsis: true },
    {
      title: '上下文窗口',
      dataIndex: 'contextWindow',
      width: 140,
      render: (_, record) => (
        <span>{record.contextWindow ? `${record.contextWindow.toLocaleString()} tokens` : '—'}</span>
      ),
    },
    {
      title: 'API Key',
      dataIndex: 'hasApiKey',
      width: 110,
      render: (_, record) => (
        <Tag color={record.hasApiKey ? 'green' : 'default'}>{record.hasApiKey ? '已配置' : '未配置'}</Tag>
      ),
    },
    {
      title: '默认',
      dataIndex: 'isDefault',
      width: 90,
      render: (_, record) => (record.isDefault ? <Tag color="blue">默认</Tag> : '—'),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 90,
      render: (_, record) => (
        <Popconfirm title="确认删除这个模型配置？" onConfirm={() => void deleteLlm(record.id)}>
          <Button size="small" danger type="link">
            删除
          </Button>
        </Popconfirm>
      ),
    },
  ];

  return (
    <ListPanel
      title="模型列表"
      hint="支持 OpenAI 兼容接口；API Key 只写不回显"
      extra={
        <ModalForm<LlmForm>
          title="新增模型"
          width={520}
          trigger={
            <Button type="primary" icon={<PlusOutlined />}>
              新增模型
            </Button>
          }
          onFinish={async (values) => {
            try {
              await modelsApi.create(values);
              message.success('模型已新增');
              reload();
              return true;
            } catch (e) {
              message.error(errorText(e, '创建失败'));
              return false;
            }
          }}
        >
          <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
          <ProFormText
            name="baseUrl"
            label="Base URL"
            placeholder="https://api.example.com/v1"
            rules={[{ required: true, message: '请输入 Base URL' }]}
          />
          <LlmModelPickerField />
          <ProFormDigit
            name="contextWindow"
            label="上下文窗口（tokens）"
            initialValue={128000}
            min={1024}
            max={10000000}
            fieldProps={{ precision: 0, style: { width: '100%' } }}
            rules={[{ required: true, message: '请输入上下文窗口' }]}
            extra="模型单次可接收的最大上下文 tokens，默认 128,000"
          />
          <ProFormText.Password name="apiKey" label="API Key" placeholder="只写不回显" />
          <ProFormSwitch name="isDefault" label="设为默认" />
        </ModalForm>
      }
    >
      <PagedTable<LlmProfileView>
        rowKey="id"
        columns={llmColumns}
        search={false}
        options={false}
        params={{ refreshToken, reload: reloadKey }}
        request={(params) =>
          fetchPaged<LlmProfileView>('/api/v1/llm-profiles', params, [], (msg) => message.error(msg))
        }
        scroll={{ x: 1100 }}
      />
    </ListPanel>
  );
}

import { useState } from 'react';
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
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { guardrailsApi } from './api';
import type { GuardrailPolicyForm, GuardrailPolicyView } from './types';

const KIND_OPTIONS = [
  { value: 'KEYWORD', label: 'KEYWORD（关键词，不区分大小写）' },
  { value: 'REGEX', label: 'REGEX（正则表达式）' },
];

const ACTION_OPTIONS = [
  { value: 'BLOCK', label: 'BLOCK（拦截并拒绝/中止）' },
  { value: 'REDACT', label: 'REDACT（替换为 ***）' },
];

const SCOPE_OPTIONS = [
  { value: 'ALL', label: 'ALL（输入 + 输出 + 工具输出）' },
  { value: 'INPUT', label: 'INPUT（用户输入）' },
  { value: 'OUTPUT', label: 'OUTPUT（模型输出）' },
  { value: 'TOOL', label: 'TOOL（工具输出）' },
];

const ACTION_META: Record<string, { label: string; color: string }> = {
  BLOCK: { label: '拦截', color: 'red' },
  REDACT: { label: '脱敏', color: 'orange' },
};

const SCOPE_LABEL: Record<string, string> = {
  ALL: '全部',
  INPUT: '输入',
  OUTPUT: '输出',
  TOOL: '工具输出',
};

export default function GuardrailPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [editing, setEditing] = useState<GuardrailPolicyView | null>(null);
  const [modalOpen, setModalOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm<GuardrailPolicyForm>();

  function reload() {
    setReloadKey((key) => key + 1);
  }

  function openCreate() {
    setEditing(null);
    form.setFieldsValue({
      name: '',
      kind: 'KEYWORD',
      pattern: '',
      action: 'BLOCK',
      scope: 'ALL',
      enabled: true,
    });
    setModalOpen(true);
  }

  function openEdit(record: GuardrailPolicyView) {
    setEditing(record);
    form.setFieldsValue({
      name: record.name,
      kind: record.kind,
      pattern: record.pattern,
      action: record.action,
      scope: record.scope,
      enabled: record.enabled,
    });
    setModalOpen(true);
  }

  async function submit() {
    try {
      const values = await form.validateFields();
      setSaving(true);
      if (editing) {
        await guardrailsApi.update(editing.id, values);
        message.success('策略已更新');
      } else {
        await guardrailsApi.create(values);
        message.success('策略已创建');
      }
      setModalOpen(false);
      reload();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '保存策略失败'));
    } finally {
      setSaving(false);
    }
  }

  async function remove(record: GuardrailPolicyView) {
    try {
      await guardrailsApi.remove(record.id);
      message.success('策略已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除策略失败'));
    }
  }

  const columns: ProColumns<GuardrailPolicyView>[] = [
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    {
      title: '类型',
      dataIndex: 'kind',
      width: 100,
      render: (_, record) => <Tag color={record.kind === 'REGEX' ? 'purple' : 'blue'}>{record.kind}</Tag>,
    },
    {
      title: '匹配内容',
      dataIndex: 'pattern',
      ellipsis: true,
      render: (_, record) => (
        <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
          {record.pattern}
        </Typography.Text>
      ),
    },
    {
      title: '动作',
      dataIndex: 'action',
      width: 90,
      render: (_, record) => {
        const meta = ACTION_META[record.action] ?? { label: record.action, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '作用域',
      dataIndex: 'scope',
      width: 100,
      render: (_, record) => <Tag>{SCOPE_LABEL[record.scope] ?? record.scope}</Tag>,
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
      width: 180,
      render: (_, record) => formatTime(record.updatedAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => openEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除这条安全护栏策略？" onConfirm={() => void remove(record)}>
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
      <Flex vertical gap="var(--pl-space-16)">
        <ListPanel
          title="安全护栏策略"
          hint="关键词/正则策略按作用域在输入、模型输出或工具输出上拦截或脱敏；命中记录 guardrail.hit 审计，不落原文"
          extra={
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新建策略
            </Button>
          }
        >
          <PagedTable<GuardrailPolicyView>
            rowKey="id"
            columns={columns}
            search={false}
            options={false}
            params={{ refreshToken, reloadKey }}
            request={(params) =>
              fetchPaged<GuardrailPolicyView>('/api/v1/admin/guardrails/policies', params, [], (msg) =>
                message.error(msg),
              )
            }
            scroll={{ x: 1080 }}
          />
        </ListPanel>
        <Typography.Text type="secondary">
          提示：总开关 <Typography.Text code>guardrails.enabled</Typography.Text>、PII 自动脱敏{' '}
          <Typography.Text code>guardrails.piiRedaction</Typography.Text> 与工具结果不可信边界{' '}
          <Typography.Text code>guardrails.untrustedBoundary</Typography.Text> 在「系统设置 → 安全护栏与
          DLP」中配置（默认关闭）。
        </Typography.Text>
      </Flex>

      <Modal
        open={modalOpen}
        title={editing ? `编辑策略：${editing.name}` : '新建安全护栏策略'}
        okText="保存"
        cancelText="取消"
        confirmLoading={saving}
        onOk={() => void submit()}
        onCancel={() => setModalOpen(false)}
        destroyOnHidden
        width={620}
      >
        <Form<GuardrailPolicyForm> form={form} layout="vertical">
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入策略名称' }]}>
            <Input maxLength={100} />
          </Form.Item>
          <Form.Item name="kind" label="类型" rules={[{ required: true }]}>
            <Select options={KIND_OPTIONS} />
          </Form.Item>
          <Form.Item
            name="pattern"
            label="匹配内容（关键词或正则）"
            rules={[{ required: true, message: '请输入关键词或正则表达式' }]}
            extra="KEYWORD 为不区分大小写的子串匹配；REGEX 由服务端校验正则合法性（最长 500 字符）"
          >
            <Input.TextArea rows={3} maxLength={500} showCount />
          </Form.Item>
          <Form.Item name="action" label="动作" rules={[{ required: true }]}>
            <Select options={ACTION_OPTIONS} />
          </Form.Item>
          <Form.Item name="scope" label="作用域" rules={[{ required: true }]}>
            <Select options={SCOPE_OPTIONS} />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}

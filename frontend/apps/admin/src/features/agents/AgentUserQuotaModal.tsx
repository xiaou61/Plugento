import { useEffect, useMemo, useState } from 'react';
import type { AgentUserQuota } from '@plugento/core';
import {
  App as AntApp,
  Button,
  Flex,
  Form,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  type TableProps,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { agentsApi } from './api';
import type { AgentProfileView } from './types';

type MemberOption = { id: number; username: string; displayName: string };

type OverrideForm = {
  userId?: number;
  fiveHourM?: number | null;
  weeklyM?: number | null;
  monthlyM?: number | null;
};

function money(value?: number | null) {
  return value != null && Number(value) > 0 ? `${Number(value)} M` : '不限';
}

function limitInput(value?: number | null) {
  return value != null && Number(value) > 0 ? Number(value) : undefined;
}

export function AgentUserQuotaModal({
  open,
  agent,
  onClose,
}: {
  open: boolean;
  agent: AgentProfileView | null;
  onClose: () => void;
}) {
  const { message } = AntApp.useApp();
  const [form] = Form.useForm<OverrideForm>();
  const [members, setMembers] = useState<MemberOption[]>([]);
  const [overrides, setOverrides] = useState<AgentUserQuota[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);

  const load = async (agentId: number) => {
    const [quotaList, memberList] = await Promise.all([agentsApi.listUserQuotas(agentId), agentsApi.members()]);
    setOverrides(quotaList);
    setMembers(memberList);
  };

  useEffect(() => {
    if (!open || !agent) return;
    let active = true;
    setLoading(true);
    load(agent.id)
      .catch((e) => {
        if (active) message.error(errorText(e, '加载用户额度失败'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    form.resetFields();
    return () => {
      active = false;
    };
  }, [open, agent, form, message]);

  const memberName = (userId: number) => {
    const found = members.find((member) => member.id === userId);
    return found ? `${found.displayName}（${found.username}）` : `用户 #${userId}`;
  };

  const memberOptions = useMemo(() => {
    const ids = new Set<number>(members.map((member) => member.id));
    const options = members.map((member) => ({
      value: member.id,
      label: `${member.displayName}（${member.username}）`,
    }));
    for (const override of overrides) {
      if (!ids.has(override.userId)) {
        options.push({ value: override.userId, label: `用户 #${override.userId}` });
      }
    }
    return options;
  }, [members, overrides]);

  async function save(values: OverrideForm) {
    if (!agent || !values.userId) {
      message.warning('请选择用户');
      return;
    }
    const input = {
      fiveHourM: Number(values.fiveHourM ?? 0),
      weeklyM: Number(values.weeklyM ?? 0),
      monthlyM: Number(values.monthlyM ?? 0),
    };
    if (input.fiveHourM <= 0 && input.weeklyM <= 0 && input.monthlyM <= 0) {
      message.warning('请至少填写一个窗口的额度；要清除覆盖请点列表中的删除');
      return;
    }
    setSaving(true);
    try {
      await agentsApi.saveUserQuota(agent.id, values.userId, input);
      message.success('用户额度覆盖已保存');
      form.resetFields();
      await load(agent.id);
    } catch (e) {
      message.error(errorText(e, '保存用户额度失败'));
    } finally {
      setSaving(false);
    }
  }

  async function remove(userId: number) {
    if (!agent) return;
    try {
      await agentsApi.deleteUserQuota(agent.id, userId);
      message.success('已清除该用户的额度覆盖');
      await load(agent.id);
    } catch (e) {
      message.error(errorText(e, '清除用户额度失败'));
    }
  }

  const columns: TableProps<AgentUserQuota>['columns'] = [
    {
      title: '用户',
      dataIndex: 'userId',
      render: (_, record) => memberName(record.userId),
    },
    {
      title: '5 小时（M）',
      dataIndex: 'fiveHourM',
      width: 110,
      align: 'right',
      render: (_, record) => (limitInput(record.fiveHourM) ? `${Number(record.fiveHourM)}` : '继承默认'),
    },
    {
      title: '周（M）',
      dataIndex: 'weeklyM',
      width: 100,
      align: 'right',
      render: (_, record) => (limitInput(record.weeklyM) ? `${Number(record.weeklyM)}` : '继承默认'),
    },
    {
      title: '月（M）',
      dataIndex: 'monthlyM',
      width: 100,
      align: 'right',
      render: (_, record) => (limitInput(record.monthlyM) ? `${Number(record.monthlyM)}` : '继承默认'),
    },
    {
      title: '操作',
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type="link"
            onClick={() =>
              form.setFieldsValue({
                userId: record.userId,
                fiveHourM: limitInput(record.fiveHourM),
                weeklyM: limitInput(record.weeklyM),
                monthlyM: limitInput(record.monthlyM),
              })
            }
          >
            编辑
          </Button>
          <Popconfirm title="清除该用户的额度覆盖？" onConfirm={() => void remove(record.userId)}>
            <Button size="small" type="link" danger>
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const quota = agent?.quota ?? {};
  return (
    <Modal
      open={open}
      title={`用户 Token 额度覆盖${agent ? ` · ${agent.name}` : ''}`}
      width={760}
      onCancel={onClose}
      footer={<Button onClick={onClose}>关闭</Button>}
      destroyOnHidden
    >
      <Typography.Paragraph type="secondary" className="plugento-agent-quota-hint">
        留空表示继承该 Agent 的每用户默认额度；单独设置后仅对所选用户生效，可高于或低于默认额度（用于提额或限额）。
        共享额度与用户额度同时生效，任一窗口用尽都会拒绝该用户的新 Run。
      </Typography.Paragraph>
      <div className="plugento-agent-quota-summary">
        当前用户默认额度：5 小时 <Tag>{money(quota.userFiveHourM)}</Tag> 周 <Tag>{money(quota.userWeeklyM)}</Tag> 月{' '}
        <Tag>{money(quota.userMonthlyM)}</Tag>
      </div>
      <Form<OverrideForm> form={form} layout="vertical" onFinish={(values) => void save(values)}>
        <Flex gap="var(--pl-space-12)" wrap align="flex-end">
          <Form.Item
            name="userId"
            label="用户"
            style={{ flex: '1 1 220px', marginBottom: 'var(--pl-space-12)' }}
            rules={[{ required: true, message: '请选择用户' }]}
          >
            <Select
              showSearch
              optionFilterProp="label"
              placeholder="选择要单独设置额度的用户"
              options={memberOptions}
            />
          </Form.Item>
          <Form.Item
            name="fiveHourM"
            label="5 小时（M）"
            style={{ flex: '0 1 130px', marginBottom: 'var(--pl-space-12)' }}
          >
            <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="继承默认" />
          </Form.Item>
          <Form.Item name="weeklyM" label="周（M）" style={{ flex: '0 1 130px', marginBottom: 'var(--pl-space-12)' }}>
            <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="继承默认" />
          </Form.Item>
          <Form.Item name="monthlyM" label="月（M）" style={{ flex: '0 1 130px', marginBottom: 'var(--pl-space-12)' }}>
            <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="继承默认" />
          </Form.Item>
          <Form.Item style={{ marginBottom: 'var(--pl-space-12)' }}>
            <Button type="primary" htmlType="submit" loading={saving}>
              保存覆盖
            </Button>
          </Form.Item>
        </Flex>
      </Form>
      <Table<AgentUserQuota>
        className="plugento-user-quota-table"
        rowKey="userId"
        size="small"
        loading={loading}
        columns={columns}
        dataSource={overrides}
        pagination={false}
        locale={{ emptyText: '暂无用户单独额度覆盖' }}
      />
    </Modal>
  );
}

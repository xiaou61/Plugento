import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Drawer,
  Flex,
  ModalForm,
  Popconfirm,
  ProFormDigit,
  ProFormSelect,
  ProFormText,
  ProFormTextArea,
  Space,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { api } from '@plugento/core';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { evalApi } from './api';
import type { EvalDatasetView, EvalExperimentView } from './types';

type AgentOption = { id: number; name: string; enabled: boolean };

function statusColor(status: string) {
  if (status === 'COMPLETED') return 'green';
  if (status === 'FAILED') return 'red';
  if (status === 'RUNNING') return 'blue';
  return 'default';
}

function percent(value: number | null | undefined) {
  return value == null ? '—' : `${(value * 100).toFixed(1)}%`;
}

function money(value: number | null | undefined) {
  return value == null ? '—' : Number(value).toFixed(4);
}

export function AbExperimentPanel() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [datasets, setDatasets] = useState<EvalDatasetView[]>([]);
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [experiments, setExperiments] = useState<EvalExperimentView[]>([]);
  const [detail, setDetail] = useState<EvalExperimentView | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    Promise.all([
      evalApi.listExperiments().catch(() => null),
      evalApi.listDatasets().catch(() => null),
      api.get<{ items: AgentOption[] }>('/api/v1/agent-profiles?page=1&size=100').catch(() => null),
    ]).then(([exp, ds, agentPage]) => {
      if (exp) setExperiments(exp.items ?? []);
      if (ds) setDatasets(ds.items ?? []);
      if (agentPage) setAgents(agentPage.items ?? []);
    });
  }, [refreshToken, reloadKey]);

  useEffect(() => {
    const timer = window.setInterval(() => setReloadKey((key) => key + 1), 4000);
    return () => window.clearInterval(timer);
  }, []);

  async function removeExperiment(id: number) {
    try {
      await evalApi.removeExperiment(id);
      message.success('实验已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function openDetail(id: number) {
    try {
      setDetail(await evalApi.getExperiment(id));
    } catch (e) {
      message.error(errorText(e, '加载实验详情失败'));
    }
  }

  return (
    <ListPanel
      title="A/B 实验"
      hint="同一评测集对比两个提示词 / 模型 / Agent 版本，输出胜率与成本差；临时克隆 Agent 在实验结束后自动清理（ADR-0106）"
      extra={
        <ModalForm
          title="新建 A/B 实验"
          width={640}
          trigger={<Button type="primary">新建实验</Button>}
          onFinish={async (values) => {
            try {
              const toVariant = (prefix: 'a' | 'b', defaultLabel: string) => {
                const variant: {
                  label: string;
                  agentProfileId?: number;
                  systemPrompt?: string;
                  modelProfileId?: number;
                } = { label: String(values[`${prefix}Label`] || defaultLabel) };
                if (values[`${prefix}AgentId`]) variant.agentProfileId = Number(values[`${prefix}AgentId`]);
                if (values[`${prefix}Prompt`]) variant.systemPrompt = String(values[`${prefix}Prompt`]);
                if (values[`${prefix}ModelId`]) variant.modelProfileId = Number(values[`${prefix}ModelId`]);
                return variant;
              };
              await evalApi.startExperiment({
                name: String(values.name),
                datasetId: Number(values.datasetId),
                variantA: toVariant('a', 'A'),
                variantB: toVariant('b', 'B'),
              });
              message.success('A/B 实验已启动');
              reload();
              return true;
            } catch (e) {
              message.error(errorText(e, '创建失败'));
              return false;
            }
          }}
        >
          <ProFormText name="name" label="实验名称" rules={[{ required: true, message: '请输入实验名称' }]} />
          <ProFormSelect
            name="datasetId"
            label="评测集"
            options={datasets.map((d) => ({ value: d.id, label: `${d.name}（${d.caseCount} 用例）` }))}
            rules={[{ required: true, message: '请选择评测集' }]}
          />
          <ProFormText name="aLabel" label="变体 A 名称" initialValue="A" />
          <ProFormSelect
            name="aAgentId"
            label="变体 A 基准 Agent（可选，默认评测集绑定 Agent）"
            allowClear
            options={agents.map((a) => ({ value: a.id, label: a.enabled ? a.name : `${a.name}（已停用）` }))}
          />
          <ProFormTextArea name="aPrompt" label="变体 A 系统提示词覆盖（可选）" fieldProps={{ rows: 2 }} />
          <ProFormDigit
            name="aModelId"
            label="变体 A 模型 Profile ID 覆盖（可选）"
            min={1}
            fieldProps={{ precision: 0 }}
          />
          <ProFormText name="bLabel" label="变体 B 名称" initialValue="B" />
          <ProFormSelect
            name="bAgentId"
            label="变体 B 基准 Agent（可选，默认评测集绑定 Agent）"
            allowClear
            options={agents.map((a) => ({ value: a.id, label: a.enabled ? a.name : `${a.name}（已停用）` }))}
          />
          <ProFormTextArea name="bPrompt" label="变体 B 系统提示词覆盖（可选）" fieldProps={{ rows: 2 }} />
          <ProFormDigit
            name="bModelId"
            label="变体 B 模型 Profile ID 覆盖（可选）"
            min={1}
            fieldProps={{ precision: 0 }}
          />
        </ModalForm>
      }
    >
      <Table<EvalExperimentView>
        rowKey="id"
        dataSource={experiments}
        pagination={false}
        columns={[
          { title: 'ID', dataIndex: 'id', width: 60 },
          { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
          { title: '评测集', dataIndex: 'datasetName', width: 150, ellipsis: true },
          {
            title: '状态',
            dataIndex: 'status',
            width: 100,
            render: (_, r) => <Tag color={statusColor(r.status)}>{r.status}</Tag>,
          },
          {
            title: '胜率（A / B / 平）',
            width: 200,
            render: (_, r) =>
              `${r.variantA.label} ${percent(r.winRateA)} · ${r.variantB.label} ${percent(r.winRateB)} · 平 ${r.ties}`,
          },
          {
            title: '成本差（A − B）',
            width: 140,
            render: (_, r) => money(r.costDiff),
          },
          { title: '创建时间', width: 160, render: (_, r) => formatTime(r.createdAt) },
          {
            title: '操作',
            width: 130,
            render: (_, r) => (
              <Space size={4}>
                <Button size="small" type="link" onClick={() => void openDetail(r.id)}>
                  详情
                </Button>
                <Popconfirm title="确认删除该 A/B 实验？" onConfirm={() => void removeExperiment(r.id)}>
                  <Button size="small" danger type="link">
                    删除
                  </Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]}
      />
      <Drawer
        open={detail != null}
        width={640}
        title={detail ? `A/B 实验 #${detail.id} · ${detail.name}` : 'A/B 实验'}
        onClose={() => setDetail(null)}
      >
        {detail && (
          <Flex vertical gap="var(--pl-space-12)">
            <Flex gap="var(--pl-space-8)" align="center">
              <Tag color={statusColor(detail.status)}>{detail.status}</Tag>
              <Typography.Text>
                共 {detail.totalCases} 用例：A 胜 {detail.winsA} / B 胜 {detail.winsB} / 平 {detail.ties}
              </Typography.Text>
            </Flex>
            <Typography.Text>
              变体 A（{detail.variantA.label}）：胜率 {percent(detail.winRateA)}，成本 {money(detail.costA)}，Run #
              {detail.runAId ?? '—'}
            </Typography.Text>
            <Typography.Text>
              变体 B（{detail.variantB.label}）：胜率 {percent(detail.winRateB)}，成本 {money(detail.costB)}，Run #
              {detail.runBId ?? '—'}
            </Typography.Text>
            <Typography.Text type="secondary">成本差（A − B）：{money(detail.costDiff)}</Typography.Text>
            {detail.errorMessage && <Typography.Text type="danger">{detail.errorMessage}</Typography.Text>}
            <Typography.Text type="secondary">
              创建 {formatTime(detail.createdAt)} · 完成 {formatTime(detail.finishedAt)}
            </Typography.Text>
          </Flex>
        )}
      </Drawer>
    </ListPanel>
  );
}

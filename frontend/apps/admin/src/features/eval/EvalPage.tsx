import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Drawer,
  Flex,
  ModalForm,
  PlusOutlined,
  Popconfirm,
  ProFormSelect,
  ProFormText,
  ProFormTextArea,
  Space,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { api, type PageResult } from '@plugento/core';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { evalApi } from './api';
import type {
  EvalCaseForm,
  EvalCaseView,
  EvalDatasetForm,
  EvalDatasetView,
  EvalRunSummary,
  EvalRunView,
} from './types';

type AgentOption = { id: number; name: string; enabled: boolean };
const ACTIVE = new Set(['PENDING', 'RUNNING']);

function statusColor(status: string) {
  if (status === 'COMPLETED') return 'green';
  if (status === 'FAILED') return 'red';
  if (status === 'RUNNING') return 'blue';
  return 'default';
}

export default function EvalPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [datasets, setDatasets] = useState<EvalDatasetView[]>([]);
  const [runs, setRuns] = useState<EvalRunSummary[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const [casesDataset, setCasesDataset] = useState<EvalDatasetView | null>(null);
  const [cases, setCases] = useState<EvalCaseView[]>([]);
  const [runDetail, setRunDetail] = useState<EvalRunView | null>(null);
  const [runOpen, setRunOpen] = useState(false);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    api
      .get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100')
      .then((page) => setAgents(page.items ?? []))
      .catch(() => setAgents([]));
  }, [refreshToken]);

  useEffect(() => {
    Promise.all([evalApi.listDatasets().catch(() => null), evalApi.listRuns().catch(() => null)]).then(([d, r]) => {
      if (d) setDatasets(d.items ?? []);
      if (r) setRuns(r.items ?? []);
    });
  }, [refreshToken, reloadKey]);

  useEffect(() => {
    const timer = window.setInterval(() => setReloadKey((key) => key + 1), 4000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!runOpen || !runDetail || !ACTIVE.has(runDetail.status)) return;
    const timer = window.setInterval(() => {
      evalApi
        .getRun(runDetail.id)
        .then((run) => setRunDetail(run))
        .catch(() => undefined);
    }, 1500);
    return () => window.clearInterval(timer);
  }, [runOpen, runDetail]);

  async function openCases(dataset: EvalDatasetView) {
    setCasesDataset(dataset);
    try {
      setCases(await evalApi.listCases(dataset.id));
    } catch (e) {
      setCases([]);
      message.error(errorText(e, '加载用例失败'));
    }
  }

  async function refreshCases() {
    if (!casesDataset) return;
    try {
      setCases(await evalApi.listCases(casesDataset.id));
      reload();
    } catch (e) {
      message.error(errorText(e, '刷新用例失败'));
    }
  }

  async function startRun(dataset: EvalDatasetView) {
    try {
      const run = await evalApi.startRun(dataset.id);
      message.success(`已启动评测运行 #${run.id}`);
      setRunDetail(run);
      setRunOpen(true);
      reload();
    } catch (e) {
      message.error(errorText(e, '启动评测失败'));
    }
  }

  async function openRun(runId: number) {
    try {
      setRunDetail(await evalApi.getRun(runId));
      setRunOpen(true);
    } catch (e) {
      message.error(errorText(e, '加载结果失败'));
    }
  }

  async function removeDataset(id: number) {
    try {
      await evalApi.removeDataset(id);
      message.success('评测集已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <ListPanel
        title="评测集"
        hint="为指定 Agent 建立回归用例（包含 / 精确 / 正则匹配），一键执行并统计通过率"
        extra={
          <ModalForm<EvalDatasetForm>
            title="新建评测集"
            width={480}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新建评测集
              </Button>
            }
            onFinish={async (values) => {
              try {
                await evalApi.createDataset({ ...values, agentProfileId: Number(values.agentProfileId) });
                message.success('评测集已创建');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormText name="description" label="说明（可选）" />
            <ProFormSelect
              name="agentProfileId"
              label="评测 Agent"
              options={agents.map((a) => ({ value: a.id, label: a.enabled ? a.name : `${a.name}（已停用）` }))}
              rules={[{ required: true, message: '请选择 Agent' }]}
            />
          </ModalForm>
        }
      >
        <Table<EvalDatasetView>
          rowKey="id"
          dataSource={datasets}
          pagination={false}
          columns={[
            { title: 'ID', dataIndex: 'id', width: 70 },
            { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
            { title: '说明', dataIndex: 'description', ellipsis: true, render: (_, r) => r.description || '—' },
            {
              title: 'Agent',
              width: 150,
              render: (_, r) => agents.find((a) => a.id === r.agentProfileId)?.name ?? `#${r.agentProfileId}`,
            },
            { title: '用例数', dataIndex: 'caseCount', width: 90 },
            {
              title: '操作',
              width: 220,
              render: (_, record) => (
                <Space size={4}>
                  <Button size="small" type="link" onClick={() => void openCases(record)}>
                    用例
                  </Button>
                  <Popconfirm
                    title="开始运行评测集？将为每条用例创建会话并调用 Agent"
                    onConfirm={() => void startRun(record)}
                  >
                    <Button size="small" type="link" disabled={record.caseCount === 0}>
                      运行评测
                    </Button>
                  </Popconfirm>
                  <Popconfirm title="确认删除这个评测集？" onConfirm={() => void removeDataset(record.id)}>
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

      <ListPanel title="评测运行" hint="显示最近 30 次评测运行；运行中自动刷新">
        <Table<EvalRunSummary>
          rowKey="id"
          dataSource={runs}
          pagination={false}
          columns={[
            { title: 'ID', dataIndex: 'id', width: 70 },
            { title: '评测集', dataIndex: 'datasetName', width: 180, ellipsis: true },
            {
              title: '状态',
              dataIndex: 'status',
              width: 110,
              render: (_, r) => <Tag color={statusColor(r.status)}>{r.status}</Tag>,
            },
            {
              title: '通过率',
              width: 140,
              render: (_, r) => `${r.passedCases} / ${r.totalCases}`,
            },
            {
              title: '平均耗时',
              width: 120,
              render: (_, r) => (r.avgLatencyMs == null ? '—' : `${r.avgLatencyMs} ms`),
            },
            { title: '创建时间', width: 170, render: (_, r) => formatTime(r.createdAt) },
            {
              title: '操作',
              width: 100,
              render: (_, r) => (
                <Button size="small" type="link" onClick={() => void openRun(r.id)}>
                  查看结果
                </Button>
              ),
            },
          ]}
        />
      </ListPanel>

      <Drawer
        open={!!casesDataset}
        width={760}
        title={casesDataset ? `评测用例 · ${casesDataset.name}` : '评测用例'}
        onClose={() => setCasesDataset(null)}
        extra={
          casesDataset && (
            <ModalForm<EvalCaseForm>
              title="新增评测用例"
              width={560}
              initialValues={{ matchMode: 'CONTAINS' }}
              trigger={
                <Button type="primary" icon={<PlusOutlined />}>
                  新增用例
                </Button>
              }
              onFinish={async (values) => {
                try {
                  await evalApi.createCase(casesDataset.id, values);
                  message.success('用例已新增');
                  await refreshCases();
                  return true;
                } catch (e) {
                  message.error(errorText(e, '新增失败'));
                  return false;
                }
              }}
            >
              <ProFormText name="name" label="用例名称（可选）" />
              <ProFormTextArea
                name="input"
                label="输入"
                fieldProps={{ rows: 2 }}
                rules={[{ required: true, message: '请输入输入' }]}
              />
              <ProFormTextArea
                name="expected"
                label="期望输出（包含/精确匹配文本，或正则）"
                fieldProps={{ rows: 2 }}
                rules={[{ required: true, message: '请输入期望输出' }]}
              />
              <ProFormSelect
                name="matchMode"
                label="匹配方式"
                options={[
                  { value: 'CONTAINS', label: '包含（忽略大小写）' },
                  { value: 'EXACT', label: '精确相等' },
                  { value: 'REGEX', label: '正则匹配' },
                ]}
              />
            </ModalForm>
          )
        }
      >
        <Table<EvalCaseView>
          rowKey="id"
          dataSource={cases}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name', width: 140, ellipsis: true },
            { title: '输入', dataIndex: 'input', ellipsis: true },
            { title: '期望', dataIndex: 'expected', ellipsis: true },
            { title: '匹配', dataIndex: 'matchMode', width: 100, render: (_, r) => <Tag>{r.matchMode}</Tag> },
            {
              title: '操作',
              width: 80,
              render: (_, record) =>
                casesDataset && (
                  <Popconfirm
                    title="确认删除该用例？"
                    onConfirm={async () => {
                      try {
                        await evalApi.removeCase(casesDataset.id, record.id);
                        message.success('用例已删除');
                        await refreshCases();
                      } catch (e) {
                        message.error(errorText(e, '删除失败'));
                      }
                    }}
                  >
                    <Button size="small" danger type="link">
                      删除
                    </Button>
                  </Popconfirm>
                ),
            },
          ]}
        />
      </Drawer>

      <Drawer
        open={runOpen}
        width={860}
        title={runDetail ? `评测运行 #${runDetail.id} · ${runDetail.datasetName}` : '评测结果'}
        onClose={() => setRunOpen(false)}
      >
        {runDetail && (
          <Flex vertical gap="var(--pl-space-12)">
            <Flex gap="var(--pl-space-8)" align="center" wrap>
              <Tag color={statusColor(runDetail.status)}>{runDetail.status}</Tag>
              <Typography.Text>
                通过 {runDetail.passedCases} / {runDetail.totalCases}
              </Typography.Text>
              {runDetail.avgLatencyMs != null && (
                <Typography.Text type="secondary">平均耗时 {runDetail.avgLatencyMs} ms</Typography.Text>
              )}
            </Flex>
            {runDetail.errorMessage && <Typography.Text type="danger">{runDetail.errorMessage}</Typography.Text>}
            <Table
              rowKey="caseId"
              dataSource={runDetail.results}
              pagination={false}
              columns={[
                { title: '用例', dataIndex: 'caseName', width: 130, ellipsis: true },
                {
                  title: '结果',
                  dataIndex: 'passed',
                  width: 80,
                  render: (_, r) => <Tag color={r.passed ? 'green' : 'red'}>{r.passed ? '通过' : '失败'}</Tag>,
                },
                { title: '期望', dataIndex: 'expected', ellipsis: true },
                { title: '实际输出', dataIndex: 'actual', ellipsis: true },
                { title: '耗时', dataIndex: 'latencyMs', width: 90, render: (_, r) => `${r.latencyMs} ms` },
                { title: '错误', dataIndex: 'errorMessage', ellipsis: true, render: (_, r) => r.errorMessage || '—' },
              ]}
            />
          </Flex>
        )}
      </Drawer>
    </Flex>
  );
}

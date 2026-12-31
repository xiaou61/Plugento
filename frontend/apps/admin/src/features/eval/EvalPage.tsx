import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  App as AntApp,
  Button,
  Drawer,
  Flex,
  Input,
  Modal,
  ModalForm,
  PlusOutlined,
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
import { api, type PageResult } from '@plugento/core';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { AbExperimentPanel } from './AbExperimentPanel';
import { evalApi } from './api';
import { OnlineSamplingPanel } from './OnlineSamplingPanel';
import type {
  EvalAnnotationView,
  EvalCaseForm,
  EvalCaseView,
  EvalDatasetForm,
  EvalDatasetView,
  EvalRunSummary,
  EvalRunView,
  EvalTrajectoryView,
} from './types';

type CaseFormValues = EvalCaseForm & {
  expectedToolsText?: string;
  followUpsText?: string;
  mockResponsesText?: string;
};

function percent(value: number | null | undefined) {
  return value == null ? '—' : `${(value * 100).toFixed(1)}%`;
}

function trajectorySummary(trajectory: EvalTrajectoryView | null) {
  if (!trajectory) return '—';
  const accuracy =
    trajectory.toolSelectionAccuracy == null ? '' : ` · 准确率 ${percent(trajectory.toolSelectionAccuracy)}`;
  const first = trajectory.firstSuccessStep == null ? '' : ` · 首次成功步 ${trajectory.firstSuccessStep}`;
  return `步骤 ${trajectory.steps}${accuracy}${first}${trajectory.trajectoryPassed ? '' : ' · 轨迹未达标'}`;
}

function parseCaseForm(values: CaseFormValues): EvalCaseForm {
  const expectedTools = (values.expectedToolsText ?? '')
    .split(/[,，\n]/)
    .map((item) => item.trim())
    .filter(Boolean);
  const followUps = (values.followUpsText ?? '')
    .split(/\n/)
    .map((item) => item.trim())
    .filter(Boolean);
  let mockResponses: Record<string, unknown> | undefined;
  const mockText = (values.mockResponsesText ?? '').trim();
  if (mockText) {
    const parsed = JSON.parse(mockText);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('模拟环境配置需为 JSON 对象');
    }
    mockResponses = parsed as Record<string, unknown>;
  }
  return {
    name: values.name,
    input: values.input,
    expected: values.expected,
    matchMode: values.matchMode,
    expectedTools: expectedTools.length ? expectedTools : undefined,
    followUps: followUps.length ? followUps : undefined,
    mockResponses,
  };
}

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
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const deepLinkHandled = useRef(false);
  const refreshToken = useAdminRefreshToken();
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [datasets, setDatasets] = useState<EvalDatasetView[]>([]);
  const [runs, setRuns] = useState<EvalRunSummary[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const [casesDataset, setCasesDataset] = useState<EvalDatasetView | null>(null);
  const [cases, setCases] = useState<EvalCaseView[]>([]);
  const [runDetail, setRunDetail] = useState<EvalRunView | null>(null);
  const [runOpen, setRunOpen] = useState(false);
  const [annotations, setAnnotations] = useState<EvalAnnotationView[]>([]);
  const [importOpen, setImportOpen] = useState(false);
  const [importText, setImportText] = useState('');
  const [importSaving, setImportSaving] = useState(false);
  const [datasetOpen, setDatasetOpen] = useState(false);
  const [datasetPresetAgent, setDatasetPresetAgent] = useState<number | null>(null);
  const reload = () => setReloadKey((key) => key + 1);

  // 治理中心「未绑评测」一键修复（ADR-0105）：/eval?agentId= 自动打开新建评测集弹窗并预选 Agent
  useEffect(() => {
    if (deepLinkHandled.current) return;
    const agentId = Number(searchParams.get('agentId') ?? 0);
    if (!agentId) return;
    deepLinkHandled.current = true;
    setDatasetPresetAgent(agentId);
    setDatasetOpen(true);
    navigate('/eval', { replace: true });
  }, [searchParams, navigate]);

  useEffect(() => {
    api
      .get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100')
      .then((page) => setAgents(page.items ?? []))
      .catch(() => setAgents([]));
  }, [refreshToken]);

  useEffect(() => {
    Promise.all([
      evalApi.listDatasets().catch(() => null),
      evalApi.listRuns().catch(() => null),
      evalApi.listAnnotations().catch(() => null),
    ]).then(([d, r, a]) => {
      if (d) setDatasets(d.items ?? []);
      if (r) setRuns(r.items ?? []);
      if (a) setAnnotations(a.items ?? []);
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

  async function exportDataset(dataset: EvalDatasetView) {
    try {
      const data = await evalApi.exportDataset(dataset.id);
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `eval-dataset-${dataset.id}.json`;
      link.click();
      URL.revokeObjectURL(url);
      message.success('已导出评测集 JSON');
    } catch (e) {
      message.error(errorText(e, '导出失败'));
    }
  }

  async function submitImport() {
    if (!casesDataset) return;
    try {
      const parsed = JSON.parse(importText);
      const list = Array.isArray(parsed) ? parsed : parsed?.cases;
      if (!Array.isArray(list)) throw new Error('JSON 需要是 [{...}] 或 { cases: [...] }');
      setImportSaving(true);
      const added = await evalApi.importCases(casesDataset.id, list);
      message.success(`已导入 ${added.length} 条用例`);
      setImportOpen(false);
      setImportText('');
      await refreshCases();
    } catch (e) {
      message.error(errorText(e, '导入失败'));
    } finally {
      setImportSaving(false);
    }
  }

  async function refreshAnnotations() {
    try {
      const page = await evalApi.listAnnotations();
      setAnnotations(page.items ?? []);
    } catch (e) {
      message.error(errorText(e, '刷新标注失败'));
    }
  }

  async function claimAnnotation(id: number) {
    try {
      await evalApi.claimAnnotation(id);
      message.success('已认领该标注');
      await refreshAnnotations();
    } catch (e) {
      message.error(errorText(e, '认领失败'));
    }
  }

  async function resolveAnnotation(id: number, status: string) {
    try {
      await evalApi.updateAnnotation(id, { status });
      message.success('标注状态已更新');
      await refreshAnnotations();
    } catch (e) {
      message.error(errorText(e, '更新失败'));
    }
  }

  async function removeAnnotation(id: number) {
    try {
      await evalApi.removeAnnotation(id);
      message.success('标注已删除');
      await refreshAnnotations();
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
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setDatasetPresetAgent(null);
              setDatasetOpen(true);
            }}
          >
            新建评测集
          </Button>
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
              width: 270,
              render: (_, record) => (
                <Space size={4}>
                  <Button size="small" type="link" onClick={() => void openCases(record)}>
                    用例
                  </Button>
                  <Button size="small" type="link" onClick={() => void exportDataset(record)}>
                    导出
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

      <ListPanel title="评测运行" hint="显示最近 30 次评测运行；运行中自动刷新；轨迹指标来自子 Run 的工具调用事件">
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
              width: 110,
              render: (_, r) => (r.avgLatencyMs == null ? '—' : `${r.avgLatencyMs} ms`),
            },
            {
              title: 'P95 耗时',
              width: 110,
              render: (_, r) => (r.p95LatencyMs == null ? '—' : `${r.p95LatencyMs} ms`),
            },
            {
              title: '平均 TTFT',
              width: 110,
              render: (_, r) => (r.avgTtftMs == null ? '—' : `${r.avgTtftMs} ms`),
            },
            {
              title: '成本',
              width: 110,
              render: (_, r) => (r.totalCost == null ? '—' : Number(r.totalCost).toFixed(4)),
            },
            {
              title: '工具准确率',
              width: 110,
              render: (_, r) => percent(r.toolAccuracy),
            },
            {
              title: '平均步骤',
              width: 100,
              render: (_, r) => (r.avgSteps == null ? '—' : r.avgSteps),
            },
            {
              title: '冗余 / 无效率',
              width: 130,
              render: (_, r) => `${r.redundantCalls ?? '—'} / ${percent(r.invalidToolRate)}`,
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

      <OnlineSamplingPanel onChanged={refreshAnnotations} />

      <AbExperimentPanel />

      <ListPanel
        title="坏例标注队列"
        hint="记录失败/低质量样本并认领、解决或忽略；来源可为 RUN 或 EVAL_RESULT（ADR-0095）"
        extra={
          <ModalForm
            title="新建坏例标注"
            width={600}
            initialValues={{ sourceType: 'RUN' }}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新建标注
              </Button>
            }
            onFinish={async (values) => {
              try {
                const rawTags = String(values.tagsText ?? '');
                const tags = rawTags
                  .split(/[,，]/)
                  .map((tag) => tag.trim())
                  .filter(Boolean);
                await evalApi.createAnnotation({
                  sourceType: String(values.sourceType ?? 'RUN'),
                  sourceId: Number(values.sourceId),
                  title: String(values.title),
                  input: values.input ? String(values.input) : undefined,
                  actual: values.actual ? String(values.actual) : undefined,
                  note: values.note ? String(values.note) : undefined,
                  tags,
                });
                message.success('坏例标注已创建');
                await refreshAnnotations();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建标注失败'));
                return false;
              }
            }}
          >
            <ProFormSelect
              name="sourceType"
              label="来源类型"
              options={[
                { value: 'RUN', label: '运行记录（RUN）' },
                { value: 'EVAL_RESULT', label: '评测结果（EVAL_RESULT）' },
                { value: 'ONLINE_SAMPLE', label: '在线抽样样本（ONLINE_SAMPLE）' },
              ]}
              rules={[{ required: true }]}
            />
            <ProFormDigit
              name="sourceId"
              label="来源 ID"
              min={1}
              fieldProps={{ precision: 0 }}
              rules={[{ required: true, message: '请输入来源 ID' }]}
            />
            <ProFormText name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]} />
            <ProFormTextArea name="input" label="输入（可选）" fieldProps={{ rows: 2 }} />
            <ProFormTextArea name="actual" label="实际输出（可选）" fieldProps={{ rows: 2 }} />
            <ProFormTextArea name="note" label="备注（可选）" fieldProps={{ rows: 2 }} />
            <ProFormText name="tagsText" label="标签（逗号分隔，最多 10 个）" />
          </ModalForm>
        }
      >
        <Table<EvalAnnotationView>
          rowKey="id"
          dataSource={annotations}
          pagination={false}
          columns={[
            { title: '标题', dataIndex: 'title', width: 180, ellipsis: true },
            {
              title: '来源',
              width: 150,
              render: (_, r) => `${r.sourceType}:${r.sourceId}`,
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 100,
              render: (_, r) => (
                <Tag
                  color={
                    r.status === 'RESOLVED'
                      ? 'green'
                      : r.status === 'CLAIMED'
                        ? 'blue'
                        : r.status === 'IGNORED'
                          ? 'default'
                          : 'orange'
                  }
                >
                  {r.status}
                </Tag>
              ),
            },
            {
              title: '标签',
              width: 170,
              render: (_, r) => (
                <Space size={4} wrap>
                  {r.tags.map((tag) => (
                    <Tag key={tag}>{tag}</Tag>
                  ))}
                </Space>
              ),
            },
            { title: '备注', dataIndex: 'note', ellipsis: true, render: (_, r) => r.note || '—' },
            {
              title: '操作',
              width: 230,
              render: (_, r) => (
                <Space size={4}>
                  {r.status === 'OPEN' && (
                    <Button size="small" type="link" onClick={() => void claimAnnotation(r.id)}>
                      认领
                    </Button>
                  )}
                  {r.status !== 'RESOLVED' && (
                    <Button size="small" type="link" onClick={() => void resolveAnnotation(r.id, 'RESOLVED')}>
                      解决
                    </Button>
                  )}
                  {r.status !== 'IGNORED' && r.status !== 'RESOLVED' && (
                    <Button size="small" type="link" onClick={() => void resolveAnnotation(r.id, 'IGNORED')}>
                      忽略
                    </Button>
                  )}
                  <Popconfirm title="确认删除该标注？" onConfirm={() => void removeAnnotation(r.id)}>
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

      <Drawer
        open={!!casesDataset}
        width={760}
        title={casesDataset ? `评测用例 · ${casesDataset.name}` : '评测用例'}
        onClose={() => setCasesDataset(null)}
        extra={
          casesDataset && (
            <Space>
              <Button onClick={() => void exportDataset(casesDataset)}>导出 JSON</Button>
              <Button onClick={() => setImportOpen(true)}>导入 JSON</Button>
              <ModalForm<CaseFormValues>
                title="新增评测用例"
                width={620}
                initialValues={{ matchMode: 'CONTAINS' }}
                trigger={
                  <Button type="primary" icon={<PlusOutlined />}>
                    新增用例
                  </Button>
                }
                onFinish={async (values) => {
                  try {
                    await evalApi.createCase(casesDataset.id, parseCaseForm(values));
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
                  label="期望输出 / LLM Judge 评分标准"
                  fieldProps={{ rows: 2 }}
                  rules={[{ required: true, message: '请输入期望输出或评分标准' }]}
                />
                <ProFormSelect
                  name="matchMode"
                  label="匹配方式"
                  options={[
                    { value: 'CONTAINS', label: '包含（忽略大小写）' },
                    { value: 'NOT_CONTAINS', label: '不包含（忽略大小写）' },
                    { value: 'EXACT', label: '精确相等' },
                    { value: 'REGEX', label: '正则匹配' },
                    { value: 'LLM_JUDGE', label: 'LLM Judge（期望字段为评分标准）' },
                  ]}
                />
                <ProFormText
                  name="expectedToolsText"
                  label="期望工具集合（可选，逗号分隔）"
                  placeholder="order_query, refund"
                />
                <ProFormTextArea
                  name="followUpsText"
                  label="脚本化多轮用户消息（可选，每行一轮后续输入）"
                  fieldProps={{ rows: 2 }}
                  placeholder={'第二轮用户消息\n第三轮用户消息'}
                />
                <ProFormTextArea
                  name="mockResponsesText"
                  label="模拟环境配置（可选 JSON：mock 工具 / HTTP 响应）"
                  fieldProps={{ rows: 3 }}
                  placeholder='{"tools":{"order_query":"订单已发货"},"http":[{"match":"/orders/","status":200,"body":"{}"}]}'
                />
              </ModalForm>
            </Space>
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
              title: '轨迹 / 模拟',
              width: 150,
              render: (_, r) => (
                <Space size={4} wrap>
                  {r.expectedTools.map((tool) => (
                    <Tag key={tool} color="blue">
                      {tool}
                    </Tag>
                  ))}
                  {r.followUps.length > 0 && <Tag color="purple">{r.followUps.length + 1} 轮</Tag>}
                  {r.mockResponses && <Tag color="orange">mock</Tag>}
                  {r.expectedTools.length === 0 && r.followUps.length === 0 && !r.mockResponses && '—'}
                </Space>
              ),
            },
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
              {runDetail.p95LatencyMs != null && (
                <Typography.Text type="secondary">P95 {runDetail.p95LatencyMs} ms</Typography.Text>
              )}
              {runDetail.avgTtftMs != null && (
                <Typography.Text type="secondary">平均 TTFT {runDetail.avgTtftMs} ms</Typography.Text>
              )}
              {runDetail.totalCost != null && (
                <Typography.Text type="secondary">成本 {Number(runDetail.totalCost).toFixed(4)}</Typography.Text>
              )}
              {runDetail.toolAccuracy != null && (
                <Typography.Text type="secondary">工具准确率 {percent(runDetail.toolAccuracy)}</Typography.Text>
              )}
              {runDetail.avgSteps != null && (
                <Typography.Text type="secondary">平均步骤 {runDetail.avgSteps}</Typography.Text>
              )}
              {runDetail.redundantCalls != null && (
                <Typography.Text type="secondary">冗余调用 {runDetail.redundantCalls}</Typography.Text>
              )}
              {runDetail.invalidToolRate != null && (
                <Typography.Text type="secondary">无效工具率 {percent(runDetail.invalidToolRate)}</Typography.Text>
              )}
              {runDetail.avgFirstSuccessStep != null && (
                <Typography.Text type="secondary">首次成功步 {runDetail.avgFirstSuccessStep}</Typography.Text>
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
                {
                  title: '轨迹',
                  width: 220,
                  ellipsis: true,
                  render: (_, r) => trajectorySummary(r.trajectory),
                },
                { title: '耗时', dataIndex: 'latencyMs', width: 90, render: (_, r) => `${r.latencyMs} ms` },
                { title: '错误', dataIndex: 'errorMessage', ellipsis: true, render: (_, r) => r.errorMessage || '—' },
              ]}
            />
          </Flex>
        )}
      </Drawer>

      <ModalForm<EvalDatasetForm>
        key={datasetPresetAgent == null ? 'new-dataset' : `agent-${datasetPresetAgent}`}
        title="新建评测集"
        width={480}
        open={datasetOpen}
        onOpenChange={(open) => {
          setDatasetOpen(open);
          if (!open) setDatasetPresetAgent(null);
        }}
        modalProps={{ destroyOnHidden: true }}
        initialValues={datasetPresetAgent == null ? undefined : { agentProfileId: datasetPresetAgent }}
        onFinish={async (values) => {
          try {
            await evalApi.createDataset({ ...values, agentProfileId: Number(values.agentProfileId) });
            message.success('评测集已创建');
            reload();
            setDatasetOpen(false);
            setDatasetPresetAgent(null);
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

      <Modal
        open={importOpen}
        title={casesDataset ? `导入评测用例 · ${casesDataset.name}` : '导入评测用例'}
        okText="导入"
        cancelText="取消"
        confirmLoading={importSaving}
        onOk={() => void submitImport()}
        onCancel={() => setImportOpen(false)}
        destroyOnHidden
        width={640}
      >
        <Flex vertical gap="var(--pl-space-8)">
          <Typography.Text type="secondary">
            粘贴导出的 JSON（评测集导出文件或 {'{'} cases: [...] {'}'} 结构），支持 CONTAINS / NOT_CONTAINS / EXACT /
            REGEX / LLM_JUDGE。
          </Typography.Text>
          <Input.TextArea
            rows={12}
            value={importText}
            onChange={(e) => setImportText(e.target.value)}
            placeholder='{"cases":[{"name":"示例","input":"你好","expected":"您好","matchMode":"CONTAINS"}]}'
          />
        </Flex>
      </Modal>
    </Flex>
  );
}

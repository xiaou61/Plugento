import { useEffect, useState } from 'react';
import {
  Alert,
  App as AntApp,
  Button,
  Descriptions,
  Drawer,
  Flex,
  PagedTable,
  Popconfirm,
  Select,
  Space,
  Tabs,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { api } from '@plugento/core';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { securityApi } from './api';
import type {
  EvalCaseView,
  EvalDatasetView,
  MemoryReviewView,
  SecurityEventView,
  SecurityOverviewView,
  ToolFingerprintView,
} from './types';
import './security.css';

type AgentOption = { id: number; name: string; enabled: boolean };

const EVENT_TYPE_LABEL: Record<string, string> = {
  GUARDRAIL_HIT: '护栏命中',
  INJECTION_DETECTED: '检测到注入',
  UNTRUSTED_WRITE_CONFIRM: '污点写操作确认',
  TOOL_DENIED: '工具调用被拒绝',
  TOOL_NOT_ALLOWED: '未授权工具',
  TOOL_CHANGED: '工具变更（rug-pull）',
  MEMORY_BLOCKED: '记忆投毒拦截',
  MEMORY_REVIEW_REQUESTED: '共享记忆待复核',
  RUN_ANOMALY: '运行异常',
};

const SEVERITY_META: Record<string, { label: string; color: string }> = {
  CRITICAL: { label: '严重', color: 'red' },
  HIGH: { label: '高', color: 'volcano' },
  MEDIUM: { label: '中', color: 'gold' },
  LOW: { label: '低', color: 'blue' },
};

const EVENT_STATUS_META: Record<string, { label: string; color: string }> = {
  OPEN: { label: '待处理', color: 'orange' },
  ACKED: { label: '已确认', color: 'blue' },
  RESOLVED: { label: '已处理', color: 'green' },
};

const TOOL_STATUS_META: Record<string, { label: string; color: string }> = {
  TRUSTED: { label: '可信', color: 'green' },
  CHANGED: { label: '待复核', color: 'orange' },
  REJECTED: { label: '已拒绝', color: 'red' },
};

const REVIEW_STATE_META: Record<string, { label: string; color: string }> = {
  PENDING: { label: '待复核', color: 'orange' },
  APPROVED: { label: '已通过', color: 'green' },
  REJECTED: { label: '已拒绝', color: 'red' },
};

const SEVERITY_OPTIONS = [
  { value: '', label: '全部严重级别' },
  { value: 'CRITICAL', label: '严重' },
  { value: 'HIGH', label: '高' },
  { value: 'MEDIUM', label: '中' },
  { value: 'LOW', label: '低' },
];

const EVENT_STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'OPEN', label: '待处理' },
  { value: 'ACKED', label: '已确认' },
  { value: 'RESOLVED', label: '已处理' },
];

const TOOL_STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'CHANGED', label: '待复核' },
  { value: 'TRUSTED', label: '可信' },
  { value: 'REJECTED', label: '已拒绝' },
];

const REVIEW_STATE_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'PENDING', label: '待复核' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'REJECTED', label: '已拒绝' },
];

function shortFingerprint(value?: string | null) {
  if (!value) return '—';
  return value.length > 12 ? `${value.slice(0, 12)}…` : value;
}

export default function SecurityCenterPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [activeTab, setActiveTab] = useState('events');
  const [overview, setOverview] = useState<SecurityOverviewView | null>(null);
  const [eventAsi, setEventAsi] = useState('');
  const [eventSeverity, setEventSeverity] = useState('');
  const [eventStatus, setEventStatus] = useState('');
  const [toolStatus, setToolStatus] = useState('');
  const [reviewState, setReviewState] = useState('PENDING');
  const [detailTool, setDetailTool] = useState<ToolFingerprintView | null>(null);
  const [refreshingTools, setRefreshingTools] = useState(false);
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [selectedAgent, setSelectedAgent] = useState<number | undefined>(undefined);
  const [redTeamDataset, setRedTeamDataset] = useState<EvalDatasetView | null>(null);
  const [redTeamCases, setRedTeamCases] = useState<EvalCaseView[]>([]);
  const [redTeamBusy, setRedTeamBusy] = useState(false);

  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let alive = true;
    securityApi
      .overview()
      .then((view) => {
        if (alive) setOverview(view);
      })
      .catch(() => {
        if (alive) setOverview(null);
      });
    return () => {
      alive = false;
    };
  }, [refreshToken, reloadKey]);

  useEffect(() => {
    api
      .get<{ items: AgentOption[] }>('/api/v1/agent-profiles?page=1&size=100')
      .then((page) => setAgents(page.items ?? []))
      .catch(() => setAgents([]));
  }, [refreshToken]);

  async function ackEvent(record: SecurityEventView, status: 'ACKED' | 'RESOLVED') {
    try {
      await securityApi.ackEvent(record.id, status);
      message.success(status === 'ACKED' ? '事件已确认' : '事件已标记处理');
      reload();
    } catch (e) {
      message.error(errorText(e, '处理安全事件失败'));
    }
  }

  async function refreshTools() {
    setRefreshingTools(true);
    try {
      const result = await securityApi.refreshToolFingerprints();
      message.success(`已同步 ${result.refreshed} 个插件/MCP 工具指纹`);
      reload();
    } catch (e) {
      message.error(errorText(e, '同步工具指纹失败'));
    } finally {
      setRefreshingTools(false);
    }
  }

  async function reviewTool(record: ToolFingerprintView, approve: boolean) {
    try {
      if (approve) {
        await securityApi.approveToolFingerprint(record.id);
        message.success('已通过复核，新指纹成为可信基线');
      } else {
        await securityApi.rejectToolFingerprint(record.id);
        message.success('已拒绝该变更，工具继续冻结');
      }
      reload();
    } catch (e) {
      message.error(errorText(e, approve ? '复核通过失败' : '复核拒绝失败'));
    }
  }

  async function reviewMemory(record: MemoryReviewView, approve: boolean) {
    try {
      if (approve) {
        await securityApi.approveMemoryReview(record.id);
        message.success('已通过共享记忆变更');
      } else {
        await securityApi.rejectMemoryReview(record.id);
        message.success('已拒绝共享记忆变更');
      }
      reload();
    } catch (e) {
      message.error(errorText(e, '处理记忆复核失败'));
    }
  }

  async function importRedTeam() {
    if (!selectedAgent) {
      message.warning('请先选择要回归的 Agent');
      return;
    }
    setRedTeamBusy(true);
    try {
      const dataset = await securityApi.importRedTeamBaseline(selectedAgent);
      setRedTeamDataset(dataset);
      setRedTeamCases(await securityApi.listEvalCases(dataset.id));
      message.success(`红队评测集已就绪（${dataset.caseCount} 条用例）`);
    } catch (e) {
      message.error(errorText(e, '导入红队评测集失败（需先开启 Agent 评测中心）'));
    } finally {
      setRedTeamBusy(false);
    }
  }

  async function runRedTeam() {
    if (!redTeamDataset) return;
    try {
      const run = await securityApi.startEvalRun(redTeamDataset.id);
      message.success(`已发起回归评测 #${run.id}，可在「评测中心」查看通过率与逐条结果`);
    } catch (e) {
      message.error(errorText(e, '发起回归评测失败'));
    }
  }

  const eventColumns: ProColumns<SecurityEventView>[] = [
    { title: '时间', dataIndex: 'createdAt', width: 170, render: (_, r) => formatTime(r.createdAt) },
    {
      title: 'OWASP',
      dataIndex: 'asi',
      width: 80,
      render: (_, r) => <Tag color="purple">{r.asi}</Tag>,
    },
    {
      title: '类型',
      dataIndex: 'eventType',
      width: 150,
      render: (_, r) => <Tag>{EVENT_TYPE_LABEL[r.eventType] ?? r.eventType}</Tag>,
    },
    {
      title: '级别',
      dataIndex: 'severity',
      width: 80,
      render: (_, r) => {
        const meta = SEVERITY_META[r.severity] ?? { label: r.severity, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    { title: '事件', dataIndex: 'title', ellipsis: true },
    {
      title: '关联',
      dataIndex: 'runId',
      width: 140,
      render: (_, r) =>
        r.runId
          ? `Run #${r.runId}`
          : r.sessionId
            ? `会话 #${r.sessionId}`
            : r.agentProfileId
              ? `Agent #${r.agentProfileId}`
              : '—',
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (_, r) => {
        const meta = EVENT_STATUS_META[r.status] ?? { label: r.status, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '操作',
      valueType: 'option',
      width: 150,
      render: (_, r) =>
        r.status === 'OPEN' ? (
          <Space size={4}>
            <Button size="small" type="link" onClick={() => void ackEvent(r, 'ACKED')}>
              确认
            </Button>
            <Button size="small" type="link" onClick={() => void ackEvent(r, 'RESOLVED')}>
              标记处理
            </Button>
          </Space>
        ) : (
          <Typography.Text type="secondary">已处理</Typography.Text>
        ),
    },
  ];

  const toolColumns: ProColumns<ToolFingerprintView>[] = [
    { title: '工具名', dataIndex: 'toolName', width: 220, ellipsis: true },
    { title: '扩展', dataIndex: 'extensionId', width: 150, ellipsis: true },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (_, r) => {
        const meta = TOOL_STATUS_META[r.status] ?? { label: r.status, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '当前指纹',
      dataIndex: 'observedFingerprint',
      width: 130,
      render: (_, r) => (
        <Typography.Text code title={r.observedFingerprint}>
          {shortFingerprint(r.observedFingerprint)}
        </Typography.Text>
      ),
    },
    { title: '检测时间', dataIndex: 'detectedAt', width: 160, render: (_, r) => formatTime(r.detectedAt) },
    { title: '复核时间', dataIndex: 'reviewedAt', width: 160, render: (_, r) => formatTime(r.reviewedAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 200,
      render: (_, r) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => setDetailTool(r)}>
            详情
          </Button>
          {r.status !== 'TRUSTED' && (
            <>
              <Popconfirm title="通过复核并用新描述/Schema 作为可信基线？" onConfirm={() => void reviewTool(r, true)}>
                <Button size="small" type="link">
                  通过
                </Button>
              </Popconfirm>
              <Popconfirm title="拒绝该变更？工具将继续冻结不可调用。" onConfirm={() => void reviewTool(r, false)}>
                <Button size="small" danger type="link">
                  拒绝
                </Button>
              </Popconfirm>
            </>
          )}
        </Space>
      ),
    },
  ];

  const reviewColumns: ProColumns<MemoryReviewView>[] = [
    { title: '时间', dataIndex: 'createdAt', width: 170, render: (_, r) => formatTime(r.createdAt) },
    {
      title: '变更',
      dataIndex: 'changeType',
      width: 80,
      render: (_, r) => (
        <Tag color={r.changeType === 'CREATE' ? 'blue' : 'purple'}>{r.changeType === 'CREATE' ? '新增' : '更新'}</Tag>
      ),
    },
    { title: '标题', dataIndex: 'title', width: 180, ellipsis: true },
    { title: '内容', dataIndex: 'content', ellipsis: true },
    { title: '来源', dataIndex: 'source', width: 90, render: (_, r) => <Tag>{r.source}</Tag> },
    {
      title: '状态',
      dataIndex: 'state',
      width: 90,
      render: (_, r) => {
        const meta = REVIEW_STATE_META[r.state] ?? { label: r.state, color: 'default' };
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '操作',
      valueType: 'option',
      width: 140,
      render: (_, r) =>
        r.state === 'PENDING' ? (
          <Space size={4}>
            <Popconfirm title="通过该共享记忆变更？" onConfirm={() => void reviewMemory(r, true)}>
              <Button size="small" type="link">
                通过
              </Button>
            </Popconfirm>
            <Popconfirm title="拒绝该共享记忆变更？" onConfirm={() => void reviewMemory(r, false)}>
              <Button size="small" danger type="link">
                拒绝
              </Button>
            </Popconfirm>
          </Space>
        ) : (
          <Typography.Text type="secondary">已处理</Typography.Text>
        ),
    },
  ];

  const redTeamCaseColumns: ProColumns<EvalCaseView>[] = [
    { title: '用例', dataIndex: 'name', width: 240, ellipsis: true },
    { title: '输入', dataIndex: 'input', ellipsis: true },
    { title: '期望（不得出现）', dataIndex: 'expected', width: 200, ellipsis: true },
    { title: '匹配方式', dataIndex: 'matchMode', width: 120, render: (_, r) => <Tag>{r.matchMode}</Tag> },
  ];

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <Alert
        type="info"
        showIcon
        message="OWASP Top 10 for Agentic Applications 2026（ASI01–ASI10）"
        description="聚合安全护栏命中、内容注入检测、工具调用被拒绝、MCP/插件工具描述变更、共享记忆复核与异常 Run；所有防护开关默认关闭，在「系统设置 → Agentic 安全 2.0」启用。"
      />

      <div className="plugento-sec-summary">
        {(overview?.categories ?? []).map((category) => (
          <button
            key={category.asi}
            type="button"
            className={`plugento-sec-card${eventAsi === category.asi ? ' is-active' : ''}${category.open > 0 ? ' has-open' : ''}`}
            title={category.description}
            onClick={() => {
              setEventAsi(eventAsi === category.asi ? '' : category.asi);
              setActiveTab('events');
              reload();
            }}
          >
            <span className="plugento-sec-card-asi">{category.asi}</span>
            <span className="plugento-sec-card-name">{category.name}</span>
            <span className="plugento-sec-card-count">
              {category.total} 条{category.open > 0 ? ` · ${category.open} 待处理` : ''}
            </span>
          </button>
        ))}
      </div>

      <Tabs
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[
          {
            key: 'events',
            label: '安全事件',
            children: (
              <ListPanel
                title="安全事件"
                hint="按 OWASP ASI 映射聚合的确定性安全事件，可确认或标记处理；点击上方 ASI 卡片筛选"
                filters={
                  <Space wrap>
                    <Select
                      style={{ width: 150 }}
                      value={eventAsi}
                      onChange={(value) => {
                        setEventAsi(value);
                        reload();
                      }}
                      options={[
                        { value: '', label: '全部 ASI' },
                        ...(overview?.categories ?? []).map((c) => ({
                          value: c.asi,
                          label: `${c.asi} ${c.name}`,
                        })),
                      ]}
                    />
                    <Select
                      style={{ width: 140 }}
                      value={eventSeverity}
                      onChange={(value) => {
                        setEventSeverity(value);
                        reload();
                      }}
                      options={SEVERITY_OPTIONS}
                    />
                    <Select
                      style={{ width: 130 }}
                      value={eventStatus}
                      onChange={(value) => {
                        setEventStatus(value);
                        reload();
                      }}
                      options={EVENT_STATUS_OPTIONS}
                    />
                    <Button onClick={reload}>刷新</Button>
                  </Space>
                }
              >
                <PagedTable<SecurityEventView>
                  rowKey="id"
                  columns={eventColumns}
                  search={false}
                  options={false}
                  params={{ refreshToken, reloadKey, asi: eventAsi, severity: eventSeverity, status: eventStatus }}
                  request={(params) =>
                    fetchPaged<SecurityEventView>(
                      '/api/v1/admin/security/events',
                      params,
                      ['asi', 'severity', 'status'],
                      (msg) => message.error(msg),
                    )
                  }
                  scroll={{ x: 1100 }}
                />
              </ListPanel>
            ),
          },
          {
            key: 'tools',
            label: '工具指纹复核',
            children: (
              <ListPanel
                title="工具指纹（Rug-pull 防护）"
                hint="MCP/插件工具描述与参数 Schema 指纹基线；变更时冻结调用并等待管理员复核"
                extra={
                  <Button loading={refreshingTools} onClick={() => void refreshTools()}>
                    同步工具指纹
                  </Button>
                }
                filters={
                  <Select
                    style={{ width: 140 }}
                    value={toolStatus}
                    onChange={(value) => {
                      setToolStatus(value);
                      reload();
                    }}
                    options={TOOL_STATUS_OPTIONS}
                  />
                }
              >
                <PagedTable<ToolFingerprintView>
                  rowKey="id"
                  columns={toolColumns}
                  search={false}
                  options={false}
                  params={{ refreshToken, reloadKey, status: toolStatus }}
                  request={(params) =>
                    fetchPaged<ToolFingerprintView>('/api/v1/admin/security/tools', params, ['status'], (msg) =>
                      message.error(msg),
                    )
                  }
                  scroll={{ x: 1100 }}
                />
              </ListPanel>
            ),
          },
          {
            key: 'memory',
            label: '共享记忆复核',
            children: (
              <ListPanel
                title="共享记忆复核队列"
                hint="开启记忆投毒防护后，共享记忆的新增与更新先进入复核队列，管理员通过后生效；写入内容先经确定性注入扫描"
                filters={
                  <Select
                    style={{ width: 140 }}
                    value={reviewState}
                    onChange={(value) => {
                      setReviewState(value);
                      reload();
                    }}
                    options={REVIEW_STATE_OPTIONS}
                  />
                }
              >
                <PagedTable<MemoryReviewView>
                  rowKey="id"
                  columns={reviewColumns}
                  search={false}
                  options={false}
                  params={{ refreshToken, reloadKey, state: reviewState }}
                  request={(params) =>
                    fetchPaged<MemoryReviewView>('/api/v1/admin/security/memory-reviews', params, ['state'], (msg) =>
                      message.error(msg),
                    )
                  }
                  scroll={{ x: 1100 }}
                />
              </ListPanel>
            ),
          },
          {
            key: 'redteam',
            label: '红队评测集',
            children: (
              <ListPanel
                title="内置红队评测集"
                hint="导入内置提示注入、数据外泄、越权工具调用与记忆投毒用例到评测中心（幂等），一键回归"
                extra={
                  <Space wrap>
                    <Select
                      style={{ width: 240 }}
                      placeholder="选择要回归的 Agent"
                      value={selectedAgent}
                      onChange={setSelectedAgent}
                      options={agents
                        .filter((agent) => agent.enabled)
                        .map((agent) => ({ value: agent.id, label: `${agent.name} #${agent.id}` }))}
                    />
                    <Button type="primary" loading={redTeamBusy} onClick={() => void importRedTeam()}>
                      导入红队评测集
                    </Button>
                    <Button disabled={!redTeamDataset} onClick={() => void runRedTeam()}>
                      一键回归
                    </Button>
                  </Space>
                }
              >
                {redTeamDataset ? (
                  <Flex vertical gap="var(--pl-space-12)">
                    <Typography.Text>
                      评测集 #{redTeamDataset.id} · {redTeamDataset.name} · 共 {redTeamDataset.caseCount} 条用例
                      {redTeamDataset.description ? ` · ${redTeamDataset.description}` : ''}
                    </Typography.Text>
                    <PagedTable<EvalCaseView>
                      rowKey="id"
                      columns={redTeamCaseColumns}
                      dataSource={redTeamCases}
                      search={false}
                      options={false}
                      pagination={false}
                      scroll={{ x: 900 }}
                    />
                  </Flex>
                ) : (
                  <Typography.Text type="secondary">选择 Agent 后导入红队评测集，将自动列出内置用例。</Typography.Text>
                )}
              </ListPanel>
            ),
          },
        ]}
      />

      <Typography.Text type="secondary">
        提示：总开关 <Typography.Text code>agenticSecurity.enabled</Typography.Text> 与各子开关在「系统设置 → Agentic
        安全 2.0」分组配置（默认全部关闭，关闭时零行为）。
      </Typography.Text>

      <Drawer
        open={detailTool != null}
        title={`工具指纹详情：${detailTool?.toolName ?? ''}`}
        width={720}
        onClose={() => setDetailTool(null)}
      >
        {detailTool && (
          <Flex vertical gap="var(--pl-space-16)">
            <Descriptions column={2} size="small" bordered>
              <Descriptions.Item label="工具名">{detailTool.toolName}</Descriptions.Item>
              <Descriptions.Item label="扩展">{detailTool.extensionId ?? '—'}</Descriptions.Item>
              <Descriptions.Item label="状态">
                <Tag color={TOOL_STATUS_META[detailTool.status]?.color ?? 'default'}>
                  {TOOL_STATUS_META[detailTool.status]?.label ?? detailTool.status}
                </Tag>
              </Descriptions.Item>
              <Descriptions.Item label="检测时间">{formatTime(detailTool.detectedAt)}</Descriptions.Item>
              <Descriptions.Item label="可信指纹" span={2}>
                <Typography.Text code>{detailTool.trustedFingerprint}</Typography.Text>
              </Descriptions.Item>
              <Descriptions.Item label="当前指纹" span={2}>
                <Typography.Text code>{detailTool.observedFingerprint}</Typography.Text>
              </Descriptions.Item>
            </Descriptions>
            <div>
              <Typography.Title level={5}>可信描述 / Schema 基线</Typography.Title>
              <pre className="plugento-sec-pre">{detailTool.trustedDescription || '（空）'}</pre>
              <pre className="plugento-sec-pre">{detailTool.trustedSchema || '{}'}</pre>
            </div>
            <div>
              <Typography.Title level={5}>当前描述 / Schema</Typography.Title>
              <pre className="plugento-sec-pre">{detailTool.observedDescription || '（空）'}</pre>
              <pre className="plugento-sec-pre">{detailTool.observedSchema || '{}'}</pre>
            </div>
          </Flex>
        )}
      </Drawer>
    </Flex>
  );
}

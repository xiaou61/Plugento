import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useCapabilities } from '@plugento/app-kit';
import { api, type PageResult } from '@plugento/core';
import {
  App as AntApp,
  Button,
  Descriptions,
  Drawer,
  Flex,
  Form,
  Input,
  InputNumber,
  Modal,
  PagedTable,
  Popconfirm,
  ReloadOutlined,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { governanceApi } from './api';
import {
  AUTONOMY_OPTIONS,
  CHECK_OPTIONS,
  RISK_OPTIONS,
  autonomyMeta,
  changeStatusMeta,
  changeSummary,
  evalStatusMeta,
  fixLinkFor,
  formatQuota,
  riskMeta,
} from './helpers';
import type {
  GovernanceAgentView,
  GovernanceChangeRequestView,
  GovernanceSummaryView,
  MemberOption,
  WorkflowOption,
} from './types';
import './governance.css';

type ProfileFormValues = {
  ownerUserId: number;
  riskLevel: string;
  autonomyLevel: string;
  reviewCycleDays: number;
};

type ChangeFormValues = {
  workflowId: number;
  note?: string;
  ownerUserId: number;
  riskLevel: string;
  autonomyLevel: string;
  reviewCycleDays: number;
};

export default function GovernancePage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const { capabilities } = useCapabilities();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [summary, setSummary] = useState<GovernanceSummaryView | null>(null);
  const [keyword, setKeyword] = useState('');
  const [riskLevel, setRiskLevel] = useState('');
  const [autonomyLevel, setAutonomyLevel] = useState('');
  const [check, setCheck] = useState('');
  const [members, setMembers] = useState<MemberOption[]>([]);
  const [workflows, setWorkflows] = useState<WorkflowOption[]>([]);
  const [drawerAgent, setDrawerAgent] = useState<GovernanceAgentView | null>(null);
  const [profileSaving, setProfileSaving] = useState(false);
  const [reviewNote, setReviewNote] = useState('');
  const [reviewSaving, setReviewSaving] = useState(false);
  const [changeOpen, setChangeOpen] = useState(false);
  const [changeSaving, setChangeSaving] = useState(false);
  const [changeRequests, setChangeRequests] = useState<GovernanceChangeRequestView[]>([]);
  const [changesLoading, setChangesLoading] = useState(false);
  const [profileForm] = Form.useForm<ProfileFormValues>();
  const [changeForm] = Form.useForm<ChangeFormValues>();

  function reload() {
    setReloadKey((key) => key + 1);
  }

  useEffect(() => {
    let active = true;
    governanceApi
      .summary()
      .then((data) => {
        if (active) setSummary(data);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载治理概览失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, reloadKey, message]);

  useEffect(() => {
    let active = true;
    api
      .get<PageResult<MemberOption>>('/api/v1/members?page=1&size=100')
      .then((page) => {
        if (active) setMembers(page.items ?? []);
      })
      .catch(() => {
        if (active) setMembers([]);
      });
    return () => {
      active = false;
    };
  }, [refreshToken]);

  useEffect(() => {
    if (!capabilities.has('workflow')) {
      setWorkflows([]);
      return;
    }
    let active = true;
    api
      .get<PageResult<WorkflowOption>>('/api/v1/admin/workflows?page=1&size=100')
      .then((page) => {
        if (active) {
          setWorkflows(
            (page.items ?? []).filter(
              (item) => item.enabled && (item.steps ?? []).some((step) => step.type?.toUpperCase() === 'APPROVAL'),
            ),
          );
        }
      })
      .catch(() => {
        if (active) setWorkflows([]);
      });
    return () => {
      active = false;
    };
  }, [refreshToken, capabilities]);

  async function loadChanges(agentId: number) {
    setChangesLoading(true);
    try {
      const page = await governanceApi.listChangeRequests(agentId, undefined, 1, 10);
      setChangeRequests(page.items ?? []);
    } catch (e) {
      setChangeRequests([]);
      message.error(errorText(e, '加载变更评审单失败'));
    } finally {
      setChangesLoading(false);
    }
  }

  async function refreshDrawerAgent(agentId: number) {
    try {
      const view = await governanceApi.getAgent(agentId);
      setDrawerAgent(view);
      profileForm.setFieldsValue({
        ownerUserId: view.ownerUserId ?? 0,
        riskLevel: view.riskLevel,
        autonomyLevel: view.autonomyLevel,
        reviewCycleDays: view.reviewCycleDays,
      });
      await loadChanges(agentId);
      reload();
    } catch (e) {
      message.error(errorText(e, '刷新治理档案失败'));
    }
  }

  function openDrawer(agent: GovernanceAgentView) {
    setDrawerAgent(agent);
    setReviewNote('');
    setChangeRequests([]);
    profileForm.setFieldsValue({
      ownerUserId: agent.ownerUserId ?? 0,
      riskLevel: agent.riskLevel,
      autonomyLevel: agent.autonomyLevel,
      reviewCycleDays: agent.reviewCycleDays,
    });
    void loadChanges(agent.agentId);
  }

  function handleFix(fixAction: string, agentId: number) {
    const link = fixLinkFor(fixAction, agentId);
    if (link) {
      navigate(link);
      return;
    }
    const latest = drawerAgent && drawerAgent.agentId === agentId ? drawerAgent : null;
    if (latest) openDrawer(latest);
    else
      governanceApi
        .getAgent(agentId)
        .then((view) => openDrawer(view))
        .catch((e) => message.error(errorText(e, '加载 Agent 治理档案失败')));
  }

  async function saveProfile() {
    if (!drawerAgent) return;
    try {
      const values = await profileForm.validateFields();
      setProfileSaving(true);
      const updated = await governanceApi.updateProfile(drawerAgent.agentId, {
        ownerUserId: Number(values.ownerUserId ?? 0),
        riskLevel: values.riskLevel,
        autonomyLevel: values.autonomyLevel,
        reviewCycleDays: Number(values.reviewCycleDays),
      });
      setDrawerAgent(updated);
      message.success('治理档案已更新');
      reload();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '保存治理档案失败'));
    } finally {
      setProfileSaving(false);
    }
  }

  async function recordReview() {
    if (!drawerAgent) return;
    try {
      setReviewSaving(true);
      const updated = await governanceApi.recordReview(drawerAgent.agentId, { note: reviewNote.trim() || undefined });
      setDrawerAgent(updated);
      setReviewNote('');
      message.success('已记录本次治理评审');
      await loadChanges(drawerAgent.agentId);
      reload();
    } catch (e) {
      message.error(errorText(e, '记录评审失败'));
    } finally {
      setReviewSaving(false);
    }
  }

  function openChangeModal() {
    if (!drawerAgent) return;
    changeForm.setFieldsValue({
      workflowId: workflows[0]?.id,
      note: '',
      ownerUserId: drawerAgent.ownerUserId ?? 0,
      riskLevel: drawerAgent.riskLevel,
      autonomyLevel: drawerAgent.autonomyLevel,
      reviewCycleDays: drawerAgent.reviewCycleDays,
    });
    setChangeOpen(true);
  }

  async function submitChange() {
    if (!drawerAgent) return;
    try {
      const values = await changeForm.validateFields();
      setChangeSaving(true);
      await governanceApi.createChangeRequest(drawerAgent.agentId, {
        workflowId: Number(values.workflowId),
        note: values.note?.trim() || undefined,
        ownerUserId: Number(values.ownerUserId ?? 0),
        riskLevel: values.riskLevel,
        autonomyLevel: values.autonomyLevel,
        reviewCycleDays: Number(values.reviewCycleDays),
      });
      setChangeOpen(false);
      message.success('变更评审已提交，审批在「工作流」页或待审批中完成，通过后回来点击「应用」');
      await loadChanges(drawerAgent.agentId);
      reload();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '提交变更评审失败'));
    } finally {
      setChangeSaving(false);
    }
  }

  async function applyChange(request: GovernanceChangeRequestView) {
    try {
      await governanceApi.applyChangeRequest(request.id);
      message.success('变更评审结果已应用');
      await refreshDrawerAgent(request.agentId);
    } catch (e) {
      message.error(errorText(e, '应用变更失败'));
    }
  }

  async function rejectChange(request: GovernanceChangeRequestView) {
    try {
      await governanceApi.rejectChangeRequest(request.id);
      message.success('变更评审已驳回');
      await refreshDrawerAgent(request.agentId);
    } catch (e) {
      message.error(errorText(e, '驳回变更失败'));
    }
  }

  const columns: ProColumns<GovernanceAgentView>[] = [
    {
      title: 'Agent',
      dataIndex: 'name',
      width: 180,
      render: (_, record) => (
        <Space direction="vertical" size={2}>
          <Space size={6}>
            <Typography.Text strong>{record.name}</Typography.Text>
            {!record.enabled && <Tag>已停用</Tag>}
          </Space>
          <Space size={4} wrap>
            <Tag>{record.category}</Tag>
            {record.runtimeKind !== 'NATIVE' && <Tag color="purple">外部 · {record.runtimeKind}</Tag>}
          </Space>
        </Space>
      ),
    },
    {
      title: '负责人',
      dataIndex: 'ownerName',
      width: 110,
      render: (_, record) =>
        record.ownerName ? (
          <Typography.Text>{record.ownerName}</Typography.Text>
        ) : (
          <Typography.Text type="warning">未指定</Typography.Text>
        ),
    },
    {
      title: '风险 / 自主等级',
      dataIndex: 'riskLevel',
      width: 150,
      render: (_, record) => (
        <Space direction="vertical" size={2}>
          <Tag color={riskMeta(record.riskLevel).color}>{riskMeta(record.riskLevel).label}</Tag>
          <Tag color={autonomyMeta(record.autonomyLevel).color}>{autonomyMeta(record.autonomyLevel).label}</Tag>
        </Space>
      ),
    },
    {
      title: '发布版本',
      dataIndex: 'publishedVersionNo',
      width: 130,
      render: (_, record) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>
            {record.publishedVersionNo != null ? `已发布 v${record.publishedVersionNo}` : '未发布'}
            <Typography.Text type="secondary"> / 最新 v{record.latestVersionNo}</Typography.Text>
          </Typography.Text>
          {record.canaryVersionNo != null && record.canaryPercent > 0 && (
            <Tag color="blue">
              灰度 v{record.canaryVersionNo} · {record.canaryPercent}%
            </Tag>
          )}
        </Space>
      ),
    },
    {
      title: '关联边界',
      dataIndex: 'pluginKeys',
      width: 220,
      render: (_, record) => {
        const quotaTags = formatQuota(record.quota);
        const evalMeta = evalStatusMeta(record.latestEvalStatus);
        return (
          <Space wrap size={4}>
            <Tag color={record.pluginScopeRestricted ? 'blue' : 'orange'}>
              插件 {record.pluginScopeRestricted ? `收窄 ${record.pluginKeys.length}` : '全部'}
            </Tag>
            <Tag color={record.knowledgeScopeRestricted ? 'blue' : 'orange'}>
              知识库 {record.knowledgeScopeRestricted ? `收窄 ${record.knowledgeBaseKeys.length}` : '全部'}
            </Tag>
            {quotaTags.length > 0 ? (
              <Tooltip title={quotaTags.join(' · ')}>
                <Tag color="gold">配额已设</Tag>
              </Tooltip>
            ) : (
              <Tag color="orange">未设配额</Tag>
            )}
            <Tag color={record.costBudgetCount > 0 ? 'blue' : 'default'}>预算 {record.costBudgetCount}</Tag>
            {record.evalEnabled && (
              <Tooltip title={record.latestEvalAt ? `最近评测：${formatTime(record.latestEvalAt)}` : '尚无评测运行'}>
                <Tag color={evalMeta?.color ?? 'default'}>
                  评测 {record.evalDatasetCount}
                  {evalMeta ? ` · ${evalMeta.label}` : ''}
                </Tag>
              </Tooltip>
            )}
          </Space>
        );
      },
    },
    {
      title: '最近评审',
      dataIndex: 'lastReviewedAt',
      width: 150,
      render: (_, record) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{record.lastReviewedAt ? formatTime(record.lastReviewedAt) : '尚未评审'}</Typography.Text>
          <Space size={4}>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              {record.daysSinceReview != null
                ? `${record.daysSinceReview} 天前 · 周期 ${record.reviewCycleDays} 天`
                : `周期 ${record.reviewCycleDays} 天`}
            </Typography.Text>
            {record.reviewOverdue && <Tag color="orange">逾期</Tag>}
          </Space>
        </Space>
      ),
    },
    {
      title: '最近异常（7 天）',
      dataIndex: 'recentAnomalyCount',
      width: 150,
      render: (_, record) =>
        record.recentAnomalyCount === 0 ? (
          <Typography.Text type="secondary">无</Typography.Text>
        ) : (
          <Tooltip
            title={
              <Space direction="vertical" size={2}>
                {record.recentAnomalies.map((item) => (
                  <span key={item.id}>
                    [{item.severity}] {item.summary}（{formatTime(item.detectedAt)}）
                  </span>
                ))}
              </Space>
            }
          >
            <Tag color={record.recentAnomalies.some((item) => item.severity === 'HIGH') ? 'red' : 'orange'}>
              {record.recentAnomalyCount} 条异常
            </Tag>
          </Tooltip>
        ),
    },
    {
      title: '治理检查项',
      dataIndex: 'checks',
      width: 210,
      render: (_, record) =>
        record.checks.length === 0 ? (
          <Tag color="green">通过</Tag>
        ) : (
          <Space wrap size={4}>
            {record.checks.map((item) => (
              <Tooltip key={item.code} title={`${item.detail}（点击修复）`}>
                <Tag
                  color={item.severity === 'INFO' ? 'blue' : 'orange'}
                  className="plugento-gov-check-tag"
                  onClick={() => handleFix(item.fixAction, record.agentId)}
                >
                  {item.label}
                </Tag>
              </Tooltip>
            ))}
          </Space>
        ),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 100,
      render: (_, record) => (
        <Button size="small" type="link" onClick={() => openDrawer(record)}>
          治理档案
        </Button>
      ),
    },
  ];

  const changeColumns: ProColumns<GovernanceChangeRequestView>[] = [
    { title: '#', dataIndex: 'id', width: 50 },
    { title: '拟变更内容', dataIndex: 'proposedAutonomyLevel', render: (_, record) => changeSummary(record) || '—' },
    {
      title: '审批状态',
      dataIndex: 'status',
      width: 150,
      render: (_, record) => {
        const meta = changeStatusMeta(record);
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: '说明',
      dataIndex: 'note',
      width: 140,
      ellipsis: true,
      render: (_, record) => record.note || '—',
    },
    {
      title: '提交时间',
      dataIndex: 'createdAt',
      width: 150,
      render: (_, record) => formatTime(record.createdAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 120,
      render: (_, record) =>
        record.status === 'PENDING' ? (
          <Space size={4}>
            <Popconfirm title="确认应用该变更？将覆盖 Agent 治理档案" onConfirm={() => void applyChange(record)}>
              <Button
                size="small"
                type="link"
                disabled={record.workflowRunStatus !== 'COMPLETED'}
                title={record.workflowRunStatus === 'COMPLETED' ? undefined : '需先在工作流审批中通过'}
              >
                应用
              </Button>
            </Popconfirm>
            <Popconfirm title="确认驳回该变更评审？" onConfirm={() => void rejectChange(record)}>
              <Button size="small" danger type="link">
                驳回
              </Button>
            </Popconfirm>
          </Space>
        ) : (
          <Typography.Text type="secondary">{record.resolvedAt ? formatTime(record.resolvedAt) : '—'}</Typography.Text>
        ),
    },
  ];

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <section className="plugento-gov-summary">
        <div className="plugento-gov-stat">
          <span className="plugento-gov-stat-label">Agent 总数</span>
          <span className="plugento-gov-stat-value">{summary?.agentCount ?? 0}</span>
          <span className="plugento-gov-stat-hint">已建档 {summary?.governedCount ?? 0}</span>
        </div>
        <div className="plugento-gov-stat">
          <span className="plugento-gov-stat-label">待修复检查项</span>
          <span className={`plugento-gov-stat-value${(summary?.openCheckTotal ?? 0) > 0 ? ' is-warn' : ''}`}>
            {summary?.openCheckTotal ?? 0}
          </span>
          <span className="plugento-gov-stat-hint">点击下方检查项可筛选</span>
        </div>
        <div className="plugento-gov-stat">
          <span className="plugento-gov-stat-label">高风险 Agent</span>
          <span className={`plugento-gov-stat-value${(summary?.highRiskCount ?? 0) > 0 ? ' is-danger' : ''}`}>
            {summary?.highRiskCount ?? 0}
          </span>
          <span className="plugento-gov-stat-hint">逾期未评审 {summary?.staleReviewCount ?? 0}</span>
        </div>
        <div className="plugento-gov-stat">
          <span className="plugento-gov-stat-label">待处理变更评审</span>
          <span className="plugento-gov-stat-value">{summary?.pendingChangeRequests ?? 0}</span>
          <span className="plugento-gov-stat-hint">
            {summary?.workflowEnabled ? '复用工作流审批' : '工作流模块未启用'}
          </span>
        </div>
      </section>

      {summary && (
        <section className="plugento-gov-checks">
          {summary.checkStats.map((item) => (
            <Tag
              key={item.code}
              color={
                check === item.code
                  ? 'blue'
                  : item.count > 0
                    ? item.severity === 'INFO'
                      ? 'cyan'
                      : 'orange'
                    : 'default'
              }
              className="plugento-gov-check-tag"
              onClick={() => setCheck(check === item.code ? '' : item.code)}
            >
              {item.label} {item.count}
            </Tag>
          ))}
          {summary.autonomyCounts.map((item) => (
            <Tag key={item.key} color={autonomyMeta(item.key).color}>
              {item.label} {item.count}
            </Tag>
          ))}
          {summary.riskCounts.map((item) => (
            <Tag key={item.key} color={riskMeta(item.key).color}>
              {item.label} {item.count}
            </Tag>
          ))}
        </section>
      )}

      <ListPanel
        title="Agent 治理清单"
        hint="聚合负责人、风险等级、自主等级、评审周期、发布版本、工具/知识库/配额/预算/评测与最近异常；只聚合既有能力，不建第二套权限"
        extra={
          <Space>
            <Button icon={<ReloadOutlined />} onClick={reload}>
              刷新
            </Button>
          </Space>
        }
        filters={
          <Space wrap size={8}>
            <Input.Search
              allowClear
              placeholder="搜索 Agent / 负责人"
              style={{ width: 220 }}
              onSearch={(value) => setKeyword(value.trim())}
            />
            <Select
              allowClear
              placeholder="风险等级"
              style={{ width: 130 }}
              value={riskLevel || undefined}
              options={RISK_OPTIONS}
              onChange={(value) => setRiskLevel(value ?? '')}
            />
            <Select
              allowClear
              placeholder="自主等级"
              style={{ width: 170 }}
              value={autonomyLevel || undefined}
              options={AUTONOMY_OPTIONS.map((item) => ({ value: item.value, label: item.label.split('（')[0] }))}
              onChange={(value) => setAutonomyLevel(value ?? '')}
            />
            <Select
              allowClear
              placeholder="治理检查项"
              style={{ width: 150 }}
              value={check || undefined}
              options={CHECK_OPTIONS}
              onChange={(value) => setCheck(value ?? '')}
            />
          </Space>
        }
      >
        <PagedTable<GovernanceAgentView>
          rowKey="agentId"
          columns={columns}
          search={false}
          options={false}
          params={{ refreshToken, reloadKey, keyword, riskLevel, autonomyLevel, check }}
          request={(params) =>
            fetchPaged<GovernanceAgentView>('/api/v1/admin/governance/agents', params, [
              'keyword',
              'riskLevel',
              'autonomyLevel',
              'check',
            ])
          }
          scroll={{ x: 1480 }}
        />
      </ListPanel>

      <Drawer
        open={drawerAgent != null}
        width={760}
        title={drawerAgent ? `治理档案 · ${drawerAgent.name}` : '治理档案'}
        onClose={() => setDrawerAgent(null)}
        destroyOnHidden={false}
      >
        {drawerAgent && (
          <Flex vertical gap="var(--pl-space-16)">
            <Descriptions column={2} size="small" bordered>
              <Descriptions.Item label="Agent">
                #{drawerAgent.agentId} · {drawerAgent.name}
              </Descriptions.Item>
              <Descriptions.Item label="分类">{drawerAgent.category}</Descriptions.Item>
              <Descriptions.Item label="发布版本">
                {drawerAgent.publishedVersionNo != null ? `v${drawerAgent.publishedVersionNo}` : '未发布'} / 最新 v
                {drawerAgent.latestVersionNo}
              </Descriptions.Item>
              <Descriptions.Item label="最近评审">
                {drawerAgent.lastReviewedAt
                  ? `${formatTime(drawerAgent.lastReviewedAt)}${drawerAgent.lastReviewedByName ? `（${drawerAgent.lastReviewedByName}）` : ''}`
                  : '尚未评审'}
              </Descriptions.Item>
              <Descriptions.Item label="关联边界" span={2}>
                <Space wrap size={4}>
                  <Tag color={drawerAgent.pluginScopeRestricted ? 'blue' : 'orange'}>
                    插件：
                    {drawerAgent.pluginScopeRestricted
                      ? drawerAgent.pluginKeys.join('、') || '未绑定'
                      : '全部已启用插件'}
                  </Tag>
                  <Tag color={drawerAgent.knowledgeScopeRestricted ? 'blue' : 'orange'}>
                    知识库：
                    {drawerAgent.knowledgeScopeRestricted
                      ? drawerAgent.knowledgeBaseKeys.join('、') || '不使用'
                      : '全部已启用知识库'}
                  </Tag>
                  <Tag color={drawerAgent.quota.configured ? 'gold' : 'orange'}>
                    配额：{formatQuota(drawerAgent.quota).join(' · ') || '未配置'}
                  </Tag>
                  <Tag>成本预算 {drawerAgent.costBudgetCount}</Tag>
                  <Tag>{drawerAgent.evalEnabled ? `评测集 ${drawerAgent.evalDatasetCount}` : '评测模块未启用'}</Tag>
                  <Tag color={drawerAgent.recentAnomalyCount > 0 ? 'orange' : 'default'}>
                    近 7 天异常 {drawerAgent.recentAnomalyCount}
                  </Tag>
                </Space>
              </Descriptions.Item>
            </Descriptions>

            <ListPanel title="治理档案与自主等级" hint="自主等级直接映射 ToolGateway 策略；保存立即生效">
              <Form form={profileForm} layout="vertical" className="plugento-gov-form">
                <Flex gap="var(--pl-space-12)" wrap>
                  <Form.Item name="ownerUserId" label="负责人（owner）" style={{ minWidth: 200 }}>
                    <Select
                      options={[
                        { value: 0, label: '未指定' },
                        ...members.map((member) => ({
                          value: member.id,
                          label: `${member.displayName}（${member.username}）`,
                        })),
                      ]}
                    />
                  </Form.Item>
                  <Form.Item name="riskLevel" label="风险等级" style={{ minWidth: 140 }}>
                    <Select options={RISK_OPTIONS} />
                  </Form.Item>
                  <Form.Item name="autonomyLevel" label="自主等级" style={{ minWidth: 280 }}>
                    <Select options={AUTONOMY_OPTIONS} />
                  </Form.Item>
                  <Form.Item name="reviewCycleDays" label="评审周期（天）" style={{ width: 140 }}>
                    <InputNumber min={1} max={3650} style={{ width: '100%' }} />
                  </Form.Item>
                </Flex>
                <Space>
                  <Button type="primary" loading={profileSaving} onClick={() => void saveProfile()}>
                    保存治理档案
                  </Button>
                  <Button onClick={openChangeModal} disabled={!summary?.workflowEnabled || workflows.length === 0}>
                    提交变更评审
                  </Button>
                  {(!summary?.workflowEnabled || workflows.length === 0) && (
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      变更评审复用工作流审批，需启用工作流模块并准备含审批步骤的工作流
                    </Typography.Text>
                  )}
                </Space>
              </Form>
            </ListPanel>

            <ListPanel title="记录评审" hint="更新最近评审时间与说明，消除「长期未评审」检查项">
              <Flex gap="var(--pl-space-8)" vertical>
                <Input.TextArea
                  rows={2}
                  maxLength={500}
                  value={reviewNote}
                  onChange={(e) => setReviewNote(e.target.value)}
                  placeholder="可选：本次评审结论 / 遗留事项"
                />
                <Space>
                  <Button loading={reviewSaving} onClick={() => void recordReview()}>
                    记录本次评审
                  </Button>
                </Space>
              </Flex>
            </ListPanel>

            <ListPanel
              title="治理检查项"
              hint="点击「去修复」跳转到对应管理页完成修复"
              extra={
                <Button size="small" onClick={() => void loadChanges(drawerAgent.agentId)} loading={changesLoading}>
                  刷新评审单
                </Button>
              }
            >
              {drawerAgent.checks.length === 0 ? (
                <Tag color="green">全部检查项通过</Tag>
              ) : (
                <Flex vertical gap="var(--pl-space-8)">
                  {drawerAgent.checks.map((item) => (
                    <Flex key={item.code} align="center" justify="space-between" gap="var(--pl-space-8)">
                      <Space>
                        <Tag color={item.severity === 'INFO' ? 'blue' : 'orange'}>{item.label}</Tag>
                        <Typography.Text>{item.detail}</Typography.Text>
                      </Space>
                      <Button size="small" type="link" onClick={() => handleFix(item.fixAction, drawerAgent.agentId)}>
                        去修复
                      </Button>
                    </Flex>
                  ))}
                </Flex>
              )}
            </ListPanel>

            <ListPanel title="变更评审单" hint="复用工作流审批：提交后在工作流页/待审批中审批，通过后点击「应用」">
              {changeRequests.length === 0 ? (
                <Typography.Text type="secondary">暂无变更评审单</Typography.Text>
              ) : (
                <PagedTable<GovernanceChangeRequestView>
                  rowKey="id"
                  columns={changeColumns}
                  dataSource={changeRequests}
                  search={false}
                  options={false}
                  pagination={false}
                  size="small"
                  scroll={{ x: 720 }}
                />
              )}
            </ListPanel>
          </Flex>
        )}
      </Drawer>

      <Modal
        open={changeOpen}
        title="提交治理变更评审"
        okText="提交评审"
        cancelText="取消"
        confirmLoading={changeSaving}
        onOk={() => void submitChange()}
        onCancel={() => setChangeOpen(false)}
        destroyOnHidden
        width={560}
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          提交后启动所选工作流的审批运行；审批通过后回到「变更评审单」点击「应用」才会写入治理档案。
        </Typography.Paragraph>
        <Form form={changeForm} layout="vertical">
          <Form.Item
            name="workflowId"
            label="评审工作流（需包含审批步骤）"
            rules={[{ required: true, message: '请选择工作流' }]}
          >
            <Select
              options={workflows.map((item) => ({ value: item.id, label: item.name }))}
              placeholder="选择含审批步骤的工作流"
            />
          </Form.Item>
          <Form.Item name="ownerUserId" label="拟变更负责人">
            <Select
              options={[
                { value: 0, label: '未指定' },
                ...members.map((member) => ({
                  value: member.id,
                  label: `${member.displayName}（${member.username}）`,
                })),
              ]}
            />
          </Form.Item>
          <Flex gap="var(--pl-space-12)" wrap>
            <Form.Item name="riskLevel" label="拟变更风险等级" rules={[{ required: true }]} style={{ minWidth: 140 }}>
              <Select options={RISK_OPTIONS} />
            </Form.Item>
            <Form.Item
              name="autonomyLevel"
              label="拟变更自主等级"
              rules={[{ required: true }]}
              style={{ minWidth: 260 }}
            >
              <Select options={AUTONOMY_OPTIONS} />
            </Form.Item>
            <Form.Item
              name="reviewCycleDays"
              label="拟变更评审周期（天）"
              rules={[{ required: true }]}
              style={{ width: 160 }}
            >
              <InputNumber min={1} max={3650} style={{ width: '100%' }} />
            </Form.Item>
          </Flex>
          <Form.Item name="note" label="申请说明（可选）">
            <Input.TextArea rows={3} maxLength={500} placeholder="变更原因 / 风险评估说明" />
          </Form.Item>
        </Form>
      </Modal>
    </Flex>
  );
}

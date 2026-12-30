import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  DeleteOutlined,
  Drawer,
  Flex,
  Input,
  JsonView,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  Select,
  SortableList,
  Space,
  Switch,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { api, type PageResult } from '@plugento/core';
import { fetchPaged } from '../../shared/api';
import { ListPanel } from '../../shared/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { promptsApi } from '../prompts/api';
import type { PromptTemplateSummary } from '../prompts/types';
import { workflowApi } from './api';
import { nextStepKey, reorderSteps, type DraftStep } from './steps';
import type { WorkflowForm, WorkflowRunStep, WorkflowRunView, WorkflowStepType, WorkflowView } from './types';

type AgentOption = { id: number; name: string; enabled: boolean };

const ACTIVE_RUN_STATUSES = new Set(['PENDING', 'RUNNING', 'WAITING_APPROVAL']);

function branchOptions(index: number, total: number) {
  const options = [];
  for (let i = index + 1; i < total; i += 1) {
    options.push({ value: i, label: `第 ${i + 1} 步` });
  }
  options.push({ value: total, label: '结束' });
  return options;
}

function approvalActionLabel(action: string): string {
  switch (action) {
    case 'APPROVE':
      return '通过';
    case 'REJECT':
      return '拒绝';
    case 'TRANSFER':
      return '转交';
    case 'TIMEOUT_REJECT':
      return '超时自动拒绝';
    default:
      return action;
  }
}

function statusColor(status: string): string {
  switch (status) {
    case 'COMPLETED':
      return 'green';
    case 'FAILED':
    case 'REJECTED':
      return 'red';
    case 'WAITING_APPROVAL':
      return 'gold';
    case 'RUNNING':
      return 'blue';
    default:
      return 'default';
  }
}

function WorkflowEditorModal({
  open,
  initial,
  agents,
  onCancel,
  onSaved,
}: {
  open: boolean;
  initial: WorkflowView | null;
  agents: AgentOption[];
  onCancel: () => void;
  onSaved: () => void;
}) {
  const { message } = AntApp.useApp();
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [enabled, setEnabled] = useState(true);
  const [steps, setSteps] = useState<DraftStep[]>([]);
  const [saving, setSaving] = useState(false);
  const [promptOptions, setPromptOptions] = useState<PromptTemplateSummary[]>([]);
  const [insertSeed, setInsertSeed] = useState(0);

  useEffect(() => {
    if (!open) return;
    promptsApi
      .options()
      .then(setPromptOptions)
      .catch(() => setPromptOptions([]));
  }, [open]);

  useEffect(() => {
    if (!open) return;
    setName(initial?.name ?? '');
    setDescription(initial?.description ?? '');
    setEnabled(initial?.enabled ?? true);
    setSteps(
      initial && initial.steps.length > 0
        ? initial.steps.map((step) => ({
            key: nextStepKey(),
            name: step.name,
            type: step.type,
            agentProfileId: step.agentProfileId,
            prompt: step.prompt ?? '',
            condition: step.condition ?? '',
            trueStep: step.trueStep ?? null,
            falseStep: step.falseStep ?? null,
          }))
        : [
            {
              key: nextStepKey(),
              name: '步骤 1',
              type: 'agent',
              agentProfileId: null,
              prompt: '{{input}}',
              condition: '',
              trueStep: null,
              falseStep: null,
            },
          ],
    );
  }, [open, initial]);

  function patchStep(index: number, patch: Partial<DraftStep>) {
    setSteps((prev) => prev.map((step, i) => (i === index ? { ...step, ...patch } : step)));
  }

  async function submit() {
    if (!name.trim()) {
      message.error('请输入工作流名称');
      return;
    }
    for (let i = 0; i < steps.length; i += 1) {
      const step = steps[i];
      if (!step.name.trim()) {
        message.error(`第 ${i + 1} 个步骤缺少名称`);
        return;
      }
      if (step.type === 'agent' && !step.agentProfileId) {
        message.error(`第 ${i + 1} 个步骤需要选择 Agent`);
        return;
      }
      if (step.type === 'condition' && !step.condition.trim()) {
        message.error(`第 ${i + 1} 个步骤需要填写条件表达式`);
        return;
      }
    }
    const payload: WorkflowForm = {
      name: name.trim(),
      description,
      enabled,
      steps: steps.map((step) => ({
        name: step.name.trim(),
        type: step.type,
        agentProfileId: step.type === 'agent' ? step.agentProfileId : null,
        prompt: step.type === 'agent' ? step.prompt : '',
        condition: step.type === 'condition' ? step.condition.trim() : null,
        trueStep: step.type === 'condition' ? step.trueStep : null,
        falseStep: step.type === 'condition' ? step.falseStep : null,
      })),
    };
    setSaving(true);
    try {
      if (initial) {
        await workflowApi.update(initial.id, payload);
        message.success('工作流已更新');
      } else {
        await workflowApi.create(payload);
        message.success('工作流已创建');
      }
      onSaved();
    } catch (e) {
      message.error(errorText(e, '保存失败'));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal
      open={open}
      title={initial ? `编辑工作流：${initial.name}` : '新建工作流'}
      width={760}
      okText="保存"
      cancelText="取消"
      confirmLoading={saving}
      onOk={() => void submit()}
      onCancel={onCancel}
    >
      <Flex vertical gap="var(--pl-space-8)">
        <Input
          placeholder="工作流名称"
          value={name}
          onChange={(e) => setName(e.target.value)}
          aria-label="工作流名称"
        />
        <Input.TextArea
          rows={2}
          placeholder="说明（可选）"
          value={description}
          onChange={(e) => setDescription(e.target.value)}
          aria-label="工作流说明"
        />
        <Flex align="center" gap="var(--pl-space-8)">
          <Typography.Text>启用</Typography.Text>
          <Switch checked={enabled} onChange={setEnabled} aria-label="工作流启用" />
        </Flex>
        <SortableList
          items={steps}
          getId={(step) => step.key}
          onReorder={(next) => {
            const result = reorderSteps(steps, next);
            setSteps(result.steps);
            if (result.resetTargets > 0) {
              message.info('重排后不再向后的条件分支目标已重置为默认（下一步）');
            }
          }}
          renderItem={(step, index, handle) => (
            <div
              style={{
                border: '1px solid var(--pl-border)',
                borderRadius: 'var(--pl-radius-sm)',
                padding: 'var(--pl-space-8)',
                background: 'var(--pl-surface-tint)',
              }}
            >
              <Flex vertical gap="var(--pl-space-8)">
                <Flex gap="var(--pl-space-8)" align="center" wrap>
                  {handle}
                  <Tag>{index + 1}</Tag>
                  <Select
                    value={step.type}
                    style={{ width: 130 }}
                    aria-label={`第 ${index + 1} 步类型`}
                    options={[
                      { value: 'agent', label: 'Agent 步骤' },
                      { value: 'approval', label: '人工审批' },
                      { value: 'condition', label: '条件分支' },
                    ]}
                    onChange={(value: WorkflowStepType) => patchStep(index, { type: value })}
                  />
                  <Input
                    style={{ flex: 1, minWidth: 160 }}
                    placeholder="步骤名称"
                    value={step.name}
                    aria-label={`第 ${index + 1} 步名称`}
                    onChange={(e) => patchStep(index, { name: e.target.value })}
                  />
                  <Button
                    danger
                    type="text"
                    icon={<DeleteOutlined />}
                    disabled={steps.length <= 1}
                    onClick={() => setSteps((prev) => prev.filter((_, i) => i !== index))}
                  >
                    删除
                  </Button>
                </Flex>
                {step.type === 'condition' && (
                  <>
                    <Input
                      placeholder="条件表达式，例如 {{previous}} contains 通过"
                      value={step.condition}
                      aria-label={`第 ${index + 1} 步条件`}
                      onChange={(e) => patchStep(index, { condition: e.target.value })}
                    />
                    <Flex gap="var(--pl-space-8)">
                      <Select
                        allowClear
                        style={{ flex: 1 }}
                        placeholder="成立时跳转：下一步（默认）"
                        value={step.trueStep ?? undefined}
                        aria-label={`第 ${index + 1} 步成立目标`}
                        options={branchOptions(index, steps.length)}
                        onChange={(value) => patchStep(index, { trueStep: typeof value === 'number' ? value : null })}
                      />
                      <Select
                        allowClear
                        style={{ flex: 1 }}
                        placeholder="不成立时跳转：下一步（默认）"
                        value={step.falseStep ?? undefined}
                        aria-label={`第 ${index + 1} 步不成立目标`}
                        options={branchOptions(index, steps.length)}
                        onChange={(value) => patchStep(index, { falseStep: typeof value === 'number' ? value : null })}
                      />
                    </Flex>
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      支持 {'{{input}}'} / {'{{previous}}'} 加 contains / notContains / equals / startsWith /
                      endsWith；目标只能向后跳转
                    </Typography.Text>
                  </>
                )}
                {step.type === 'agent' && (
                  <>
                    <Select
                      value={step.agentProfileId ?? undefined}
                      placeholder="选择 Agent"
                      aria-label={`第 ${index + 1} 步 Agent`}
                      options={agents.map((agent) => ({
                        value: agent.id,
                        label: agent.enabled ? agent.name : `${agent.name}（已停用）`,
                      }))}
                      onChange={(value: number) => patchStep(index, { agentProfileId: value })}
                    />
                    <Input.TextArea
                      rows={2}
                      placeholder="提示词模板：{{input}} 为运行输入，{{previous}} 为上一步输出，{{> key}} 引用提示词库片段；留空直接使用运行输入"
                      value={step.prompt}
                      aria-label={`第 ${index + 1} 步提示词`}
                      onChange={(e) => patchStep(index, { prompt: e.target.value })}
                    />
                    <Select
                      key={`prompt-insert-${insertSeed}`}
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      style={{ width: '100%' }}
                      placeholder="插入提示词模板片段：{{> key}}（运行时按模板线上版本展开）"
                      options={promptOptions.map((template) => ({
                        value: template.key,
                        label: `${template.name}（${template.key} · 线上 v${template.publishedVersion ?? '-'}）`,
                      }))}
                      onChange={(value: string | undefined) => {
                        if (!value) return;
                        const base = step.prompt ?? '';
                        const separator = base && !base.endsWith('\n') ? '\n' : '';
                        patchStep(index, { prompt: `${base}${separator}{{> ${value}}}` });
                        setInsertSeed((seed) => seed + 1);
                      }}
                    />
                  </>
                )}
              </Flex>
            </div>
          )}
        />
        <Button
          icon={<PlusOutlined />}
          disabled={steps.length >= 10}
          onClick={() =>
            setSteps((prev) => [
              ...prev,
              {
                key: nextStepKey(),
                name: `步骤 ${prev.length + 1}`,
                type: 'agent',
                agentProfileId: null,
                prompt: '{{input}}',
                condition: '',
                trueStep: null,
                falseStep: null,
              },
            ])
          }
        >
          添加步骤
        </Button>
      </Flex>
    </Modal>
  );
}

function RunDetailDrawer({
  open,
  run,
  onClose,
  onChanged,
}: {
  open: boolean;
  run: WorkflowRunView | null;
  onClose: () => void;
  onChanged: () => void;
}) {
  const { message } = AntApp.useApp();
  const [acting, setActing] = useState(false);
  const [comment, setComment] = useState('');
  const [transferStep, setTransferStep] = useState<WorkflowRunStep | null>(null);
  const [transferTo, setTransferTo] = useState('');
  const [transferComment, setTransferComment] = useState('');

  useEffect(() => {
    setComment('');
    setTransferStep(null);
    setTransferTo('');
    setTransferComment('');
  }, [run?.id]);

  async function decide(step: WorkflowRunStep, approve: boolean) {
    if (!run) return;
    setActing(true);
    try {
      await workflowApi.decide(run.id, step.index, approve, comment.trim() || undefined);
      message.success(approve ? '已通过审批，继续执行' : '已拒绝审批');
      setComment('');
      onChanged();
    } catch (e) {
      message.error(errorText(e, '操作失败'));
    } finally {
      setActing(false);
    }
  }

  async function transfer() {
    if (!run || !transferStep) return;
    const to = Number(transferTo);
    if (!Number.isInteger(to) || to <= 0) {
      message.error('请输入有效的目标用户 ID');
      return;
    }
    setActing(true);
    try {
      await workflowApi.transfer(run.id, transferStep.index, to, transferComment.trim() || undefined);
      message.success('已转交审批');
      setTransferStep(null);
      setTransferTo('');
      setTransferComment('');
      onChanged();
    } catch (e) {
      message.error(errorText(e, '转交失败'));
    } finally {
      setActing(false);
    }
  }

  async function cancel() {
    if (!run) return;
    setActing(true);
    try {
      await workflowApi.cancelRun(run.id);
      message.success('已取消工作流运行');
      onChanged();
    } catch (e) {
      message.error(errorText(e, '取消失败'));
    } finally {
      setActing(false);
    }
  }

  return (
    <>
      <Drawer
        open={open}
        width={680}
        title={run ? `工作流运行 #${run.id} · ${run.workflowName}` : '工作流运行'}
        onClose={onClose}
        extra={
          run && ACTIVE_RUN_STATUSES.has(run.status) ? (
            <Popconfirm title="确认取消这次工作流运行？" onConfirm={() => void cancel()}>
              <Button danger size="small" loading={acting}>
                取消运行
              </Button>
            </Popconfirm>
          ) : null
        }
      >
        {run && (
          <Flex vertical gap="var(--pl-space-12)">
            <Flex gap="var(--pl-space-8)" align="center" wrap>
              <Tag color={statusColor(run.status)}>{run.status}</Tag>
              <Typography.Text type="secondary">触发人 #{run.triggeredBy}</Typography.Text>
              <Typography.Text type="secondary">创建 {formatTime(run.createdAt)}</Typography.Text>
              {run.finishedAt && <Typography.Text type="secondary">结束 {formatTime(run.finishedAt)}</Typography.Text>}
            </Flex>
            <div>
              <Typography.Text strong>运行输入</Typography.Text>
              <div style={{ marginTop: 'var(--pl-space-4)' }}>
                <JsonView value={run.input} maxHeight={240} />
              </div>
            </div>
            {run.errorMessage && <Typography.Text type="danger">错误：{run.errorMessage}</Typography.Text>}
            <div>
              <Typography.Text strong>步骤</Typography.Text>
            </div>
            {run.steps.map((step) => {
              const awaiting =
                run.status === 'WAITING_APPROVAL' &&
                run.currentStepIndex === step.index &&
                step.type === 'approval' &&
                step.status === 'WAITING_APPROVAL';
              return (
                <div
                  key={step.index}
                  style={{
                    border: '1px solid var(--pl-border)',
                    borderRadius: 'var(--pl-radius-sm)',
                    padding: 'var(--pl-space-8)',
                    background: 'var(--pl-surface-tint)',
                  }}
                >
                  <Flex vertical gap="var(--pl-space-8)">
                    <Flex align="center" gap="var(--pl-space-8)" wrap>
                      <Tag>{step.index + 1}</Tag>
                      <Typography.Text strong>{step.name}</Typography.Text>
                      <Tag color={step.type === 'approval' ? 'purple' : step.type === 'condition' ? 'orange' : 'blue'}>
                        {step.type === 'approval'
                          ? '人工审批'
                          : step.type === 'condition'
                            ? '条件分支'
                            : `Agent #${step.agentProfileId ?? '—'}`}
                      </Tag>
                      <Tag color={statusColor(step.status)}>{step.status}</Tag>
                    </Flex>
                    {step.type === 'condition' && step.condition && (
                      <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                        条件：{step.condition}
                      </Typography.Text>
                    )}
                    {step.type === 'agent' && step.prompt && (
                      <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                        提示词：{step.prompt}
                      </Typography.Text>
                    )}
                    {(step.sessionId || step.childRunId) && (
                      <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                        {step.sessionId ? `子会话 #${step.sessionId}` : ''}
                        {step.childRunId ? ` · 子运行 #${step.childRunId}` : ''}
                      </Typography.Text>
                    )}
                    {step.output && (
                      <details open>
                        <summary className="plugento-workflow-summary">步骤输出</summary>
                        <div style={{ marginTop: 'var(--pl-space-4)' }}>
                          <JsonView value={step.output} maxHeight={260} />
                        </div>
                      </details>
                    )}
                    {step.errorMessage && <Typography.Text type="danger">{step.errorMessage}</Typography.Text>}
                    {step.type === 'approval' && step.approval && (
                      <Space direction="vertical" size={2}>
                        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          审批方式：{step.approval.mode === 'ALL' ? '会签（全部通过）' : '或签（任一通过）'}
                          {step.approval.timeoutMinutes ? ` · 超时 ${step.approval.timeoutMinutes} 分钟自动拒绝` : ''}
                          {' · '}待审批：
                          {step.approval.pendingApproverUserIds.length > 0
                            ? step.approval.pendingApproverUserIds.map((id) => `#${id}`).join('、')
                            : '任意管理员'}
                        </Typography.Text>
                        {step.approval.records.map((record, index) => (
                          <Typography.Text
                            key={`${record.at ?? ''}-${index}`}
                            type="secondary"
                            style={{ fontSize: 'var(--pl-font-sm)' }}
                          >
                            #{record.userId} {approvalActionLabel(record.action)}
                            {record.toUserId ? ` → #${record.toUserId}` : ''}
                            {record.comment ? `：${record.comment}` : ''}
                            {record.at ? ` · ${formatTime(record.at)}` : ''}
                          </Typography.Text>
                        ))}
                      </Space>
                    )}
                    {awaiting && (
                      <Flex vertical gap="var(--pl-space-8)">
                        <Input.TextArea
                          rows={2}
                          maxLength={500}
                          showCount
                          placeholder="审批意见（可选，≤500 字）"
                          value={comment}
                          onChange={(event) => setComment(event.target.value)}
                        />
                        <Space>
                          <Button type="primary" loading={acting} onClick={() => void decide(step, true)}>
                            通过并继续
                          </Button>
                          <Button danger loading={acting} onClick={() => void decide(step, false)}>
                            拒绝
                          </Button>
                          <Button loading={acting} onClick={() => setTransferStep(step)}>
                            转交
                          </Button>
                        </Space>
                      </Flex>
                    )}
                  </Flex>
                </div>
              );
            })}
          </Flex>
        )}
      </Drawer>
      <Modal
        open={transferStep !== null}
        title={transferStep ? `转交审批 · ${transferStep.name}` : '转交审批'}
        okText="确认转交"
        cancelText="取消"
        confirmLoading={acting}
        onOk={() => void transfer()}
        onCancel={() => setTransferStep(null)}
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Input
            placeholder="目标用户 ID（同工作区成员，数字）"
            value={transferTo}
            onChange={(event) => setTransferTo(event.target.value.replace(/[^0-9]/g, ''))}
          />
          <Input.TextArea
            rows={2}
            maxLength={500}
            showCount
            placeholder="转交说明（可选，≤500 字）"
            value={transferComment}
            onChange={(event) => setTransferComment(event.target.value)}
          />
        </Flex>
      </Modal>
    </>
  );
}

export default function WorkflowPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [agents, setAgents] = useState<AgentOption[]>([]);
  const [workflowsReload, setWorkflowsReload] = useState(0);
  const [runsReload, setRunsReload] = useState(0);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<WorkflowView | null>(null);
  const [runTarget, setRunTarget] = useState<WorkflowView | null>(null);
  const [runInput, setRunInput] = useState('');
  const [runSourceSessionId, setRunSourceSessionId] = useState('');
  const [running, setRunning] = useState(false);
  const [detailOpen, setDetailOpen] = useState(false);
  const [detail, setDetail] = useState<WorkflowRunView | null>(null);

  useEffect(() => {
    api
      .get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100')
      .then((page) => setAgents(page.items ?? []))
      .catch(() => setAgents([]));
  }, [refreshToken]);

  useEffect(() => {
    const timer = window.setInterval(() => setRunsReload((key) => key + 1), 4000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!detailOpen || !detail || !ACTIVE_RUN_STATUSES.has(detail.status)) return;
    const timer = window.setInterval(() => {
      workflowApi
        .getRun(detail.id)
        .then((run) => setDetail(run))
        .catch(() => undefined);
    }, 1500);
    return () => window.clearInterval(timer);
  }, [detailOpen, detail]);

  async function openDetail(runId: number) {
    setDetailOpen(true);
    try {
      setDetail(await workflowApi.getRun(runId));
    } catch (e) {
      message.error(errorText(e, '加载运行详情失败'));
    }
  }

  async function refreshDetail(runId: number) {
    try {
      setDetail(await workflowApi.getRun(runId));
    } catch {
      // 刷新失败保留当前内容
    }
    setRunsReload((key) => key + 1);
  }

  async function deleteWorkflow(id: number) {
    try {
      await workflowApi.remove(id);
      message.success('工作流已删除');
      setWorkflowsReload((key) => key + 1);
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function submitRun() {
    if (!runTarget || !runInput.trim()) {
      message.error('请输入运行输入');
      return;
    }
    const sourceIdText = runSourceSessionId.trim();
    const sourceSessionId = sourceIdText ? Number(sourceIdText) : null;
    if (sourceIdText && (!Number.isInteger(sourceSessionId) || (sourceSessionId as number) <= 0)) {
      message.error('关联主线会话 ID 必须是正整数');
      return;
    }
    setRunning(true);
    try {
      const run = await workflowApi.run(runTarget.id, runInput.trim(), sourceSessionId);
      message.success(`已触发工作流运行 #${run.id}`);
      setRunTarget(null);
      setRunInput('');
      setRunSourceSessionId('');
      setRunsReload((key) => key + 1);
      setDetail(run);
      setDetailOpen(true);
    } catch (e) {
      message.error(errorText(e, '触发失败'));
    } finally {
      setRunning(false);
    }
  }

  const workflowColumns: ProColumns<WorkflowView>[] = [
    { title: 'ID', dataIndex: 'id', width: 60 },
    { title: '名称', dataIndex: 'name', width: 170, ellipsis: true },
    {
      title: '步骤',
      dataIndex: 'steps',
      width: 260,
      render: (_, record) => (
        <Space size={4} wrap>
          {record.steps.map((step, index) => (
            <Tag
              key={index}
              color={step.type === 'approval' ? 'purple' : step.type === 'condition' ? 'orange' : 'blue'}
            >
              {index + 1}. {step.name}
              {step.type === 'approval' ? '（审批）' : step.type === 'condition' ? '（条件）' : ''}
            </Tag>
          ))}
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 90,
      render: (_, record) => <Tag color={record.enabled ? 'green' : 'default'}>{record.enabled ? '启用' : '停用'}</Tag>,
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 170, render: (_, record) => formatTime(record.updatedAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 220,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type="link"
            onClick={() => {
              setEditing(record);
              setEditorOpen(true);
            }}
          >
            编辑
          </Button>
          <Button
            size="small"
            type="link"
            disabled={!record.enabled}
            onClick={() => {
              setRunTarget(record);
              setRunInput('');
              setRunSourceSessionId('');
            }}
          >
            运行
          </Button>
          <Popconfirm title="确认删除这个工作流？已有运行记录保留" onConfirm={() => void deleteWorkflow(record.id)}>
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const runColumns: ProColumns<WorkflowRunView>[] = [
    { title: 'ID', dataIndex: 'id', width: 60 },
    { title: '工作流', dataIndex: 'workflowName', width: 160, ellipsis: true },
    {
      title: '状态',
      dataIndex: 'status',
      width: 130,
      render: (_, record) => <Tag color={statusColor(record.status)}>{record.status}</Tag>,
    },
    { title: '输入', dataIndex: 'input', ellipsis: true },
    {
      title: '当前步骤',
      dataIndex: 'currentStepIndex',
      width: 90,
      render: (_, record) => {
        const total = record.steps.length;
        if (total === 0) return '—';
        if (record.status === 'COMPLETED') return `${total} / ${total}`;
        return `${Math.min(record.currentStepIndex + 1, total)} / ${total}`;
      },
    },
    { title: '创建时间', dataIndex: 'createdAt', width: 170, render: (_, record) => formatTime(record.createdAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 80,
      render: (_, record) => (
        <Button size="small" type="link" onClick={() => void openDetail(record.id)}>
          查看
        </Button>
      ),
    },
  ];

  return (
    <Flex vertical gap="var(--pl-space-12)">
      <ListPanel
        title="工作流定义"
        hint="固定步骤串行（Agent 步骤 + 人工审批节点）；每个 Agent 步骤创建独立会话与普通 Run，沿用确认卡、配额与审计，支持 {{input}} / {{previous}} 占位符"
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditing(null);
              setEditorOpen(true);
            }}
          >
            新建工作流
          </Button>
        }
      >
        <PagedTable<WorkflowView>
          rowKey="id"
          columns={workflowColumns}
          search={false}
          options={false}
          params={{ refreshToken, reload: workflowsReload }}
          request={(params) =>
            fetchPaged<WorkflowView>('/api/v1/admin/workflows', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 1000 }}
        />
      </ListPanel>

      <ListPanel
        title="运行记录"
        hint="每 4 秒自动刷新；点击「查看」查看步骤输出与审批操作"
        extra={<Button onClick={() => setRunsReload((key) => key + 1)}>刷新运行记录</Button>}
      >
        <PagedTable<WorkflowRunView>
          rowKey="id"
          columns={runColumns}
          search={false}
          options={false}
          params={{ refreshToken, reload: runsReload }}
          request={(params) =>
            fetchPaged<WorkflowRunView>('/api/v1/admin/workflow-runs', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 900 }}
        />
      </ListPanel>

      <WorkflowEditorModal
        open={editorOpen}
        initial={editing}
        agents={agents}
        onCancel={() => setEditorOpen(false)}
        onSaved={() => {
          setEditorOpen(false);
          setWorkflowsReload((key) => key + 1);
        }}
      />

      <Modal
        open={runTarget !== null}
        title={runTarget ? `运行工作流：${runTarget.name}` : '运行工作流'}
        okText="开始运行"
        cancelText="取消"
        confirmLoading={running}
        onOk={() => void submitRun()}
        onCancel={() => setRunTarget(null)}
      >
        <Input.TextArea
          rows={4}
          placeholder="运行输入（工作流中可用 {{input}} 引用；可选 {{previous}} 引用上一步输出）"
          value={runInput}
          onChange={(e) => setRunInput(e.target.value)}
          aria-label="工作流运行输入"
        />
        <Input
          style={{ marginTop: 'var(--pl-space-12)' }}
          placeholder="关联主线会话 ID（可选；填写后每个 Agent 步骤自动从该会话创建分支）"
          value={runSourceSessionId}
          onChange={(e) => setRunSourceSessionId(e.target.value)}
          aria-label="关联主线会话 ID"
        />
      </Modal>

      <RunDetailDrawer
        open={detailOpen}
        run={detail}
        onClose={() => {
          setDetailOpen(false);
          setRunsReload((key) => key + 1);
        }}
        onChanged={() => {
          if (detail) void refreshDetail(detail.id);
        }}
      />
    </Flex>
  );
}

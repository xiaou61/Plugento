import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  App as AntApp,
  Button,
  DeleteOutlined,
  Drawer,
  Empty,
  Flex,
  Input,
  InputNumber,
  JsonView,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  Segmented,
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
import { WorkflowCanvas } from './WorkflowCanvas';
import { workflowApi } from './api';
import {
  CANVAS_END_KEY,
  canvasNodeKey,
  canvasStorageKey,
  loadCanvasPositions,
  resolveCanvasPositions,
  saveCanvasPositions,
  stepTypeColor,
  stepTypeLabel,
  type CanvasLayoutStep,
  type CanvasPosition,
} from './canvas';
import {
  createDraftStep,
  createDraftSubStep,
  draftFromTemplateSteps,
  draftFromWorkflowSteps,
  draftToPayload,
  reorderSteps,
  type DraftStep,
  type DraftSubStep,
} from './steps';
import type {
  DryRunView,
  WorkflowRunStep,
  WorkflowRunView,
  WorkflowStepType,
  WorkflowTemplate,
  WorkflowVersion,
  WorkflowView,
} from './types';
import './workflow.css';

type AgentOption = { id: number; name: string; enabled: boolean };
type RemoteAgentOption = { id: number; name: string; enabled: boolean };
type WorkflowOption = { id: number; name: string; enabled: boolean };

const ACTIVE_RUN_STATUSES = new Set(['PENDING', 'RUNNING', 'WAITING_APPROVAL']);
const MAX_STEPS = 10;
const MAX_SUB_STEPS = 8;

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

function canvasSubtitle(step: DraftStep): string {
  switch (step.type) {
    case 'agent':
      return step.agentProfileId ? `Agent #${step.agentProfileId}` : '未选 Agent';
    case 'a2a':
      return step.remoteAgentId ? `A2A #${step.remoteAgentId}` : '未选远程 Agent';
    case 'approval':
      return step.approvalMode === 'ALL' ? '会签' : '或签';
    case 'condition':
      return '条件判断';
    case 'parallel':
      return `并行 ${step.subSteps.length} 项 · ${step.onError}`;
    case 'subflow':
      return step.subWorkflowId ? `子流程 #${step.subWorkflowId}` : '未选子流程';
    default:
      return '';
  }
}

function StepConfigFields({
  step,
  index,
  total,
  agents,
  workflows,
  remoteAgents,
  excludeWorkflowId,
  promptOptions,
  insertSeed,
  onInsertSeed,
  patch,
}: {
  step: DraftStep;
  index: number;
  total: number;
  agents: AgentOption[];
  workflows: WorkflowOption[];
  remoteAgents: RemoteAgentOption[];
  excludeWorkflowId?: number | null;
  promptOptions: PromptTemplateSummary[];
  insertSeed: number;
  onInsertSeed: () => void;
  patch: (patch: Partial<DraftStep>) => void;
}) {
  function patchSubStep(subIndex: number, subPatch: Partial<DraftSubStep>) {
    patch({ subSteps: step.subSteps.map((sub, i) => (i === subIndex ? { ...sub, ...subPatch } : sub)) });
  }

  if (step.type === 'condition') {
    return (
      <>
        <Input
          placeholder="条件表达式，例如 {{previous}} contains 通过"
          value={step.condition}
          aria-label={`第 ${index + 1} 步条件`}
          onChange={(e) => patch({ condition: e.target.value })}
        />
        <Flex gap="var(--pl-space-8)">
          <Select
            allowClear
            style={{ flex: 1 }}
            placeholder="成立时跳转：下一步（默认）"
            value={step.trueStep ?? undefined}
            aria-label={`第 ${index + 1} 步成立目标`}
            options={branchOptions(index, total)}
            onChange={(value) => patch({ trueStep: typeof value === 'number' ? value : null })}
          />
          <Select
            allowClear
            style={{ flex: 1 }}
            placeholder="不成立时跳转：下一步（默认）"
            value={step.falseStep ?? undefined}
            aria-label={`第 ${index + 1} 步不成立目标`}
            options={branchOptions(index, total)}
            onChange={(value) => patch({ falseStep: typeof value === 'number' ? value : null })}
          />
        </Flex>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          支持 {'{{input}}'} / {'{{previous}}'} 加 contains / notContains / equals / startsWith /
          endsWith；目标只能向后跳转
        </Typography.Text>
      </>
    );
  }

  if (step.type === 'a2a') {
    return (
      <>
        <Select
          showSearch
          optionFilterProp="label"
          value={step.remoteAgentId ?? undefined}
          placeholder="选择已登记的远程 A2A Agent"
          aria-label={`第 ${index + 1} 步远程 A2A Agent`}
          options={remoteAgents.map((agent) => ({
            value: agent.id,
            label: agent.enabled ? `${agent.name}（#${agent.id}）` : `${agent.name}（#${agent.id} · 已停用）`,
          }))}
          onChange={(value: number) => patch({ remoteAgentId: value })}
        />
        <Input.TextArea
          rows={2}
          placeholder="发送给远程 A2A Agent 的消息模板：{{input}} 为运行输入，{{previous}} 为上一步输出，{{> key}} 引用提示词库片段"
          value={step.prompt}
          aria-label={`第 ${index + 1} 步 A2A 提示词`}
          onChange={(e) => patch({ prompt: e.target.value })}
        />
        <Flex gap="var(--pl-space-8)" wrap>
          <InputNumber
            style={{ width: 200 }}
            min={1}
            max={7200}
            placeholder="任务超时秒数（默认 1800）"
            value={step.timeoutSeconds ?? undefined}
            onChange={(value) => patch({ timeoutSeconds: typeof value === 'number' ? value : null })}
          />
          <InputNumber
            style={{ width: 180 }}
            min={0}
            max={5}
            placeholder="失败重试次数（0~5）"
            value={step.maxRetries ?? undefined}
            onChange={(value) => patch({ maxRetries: typeof value === 'number' ? value : null })}
          />
        </Flex>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          通过 A2A v1.0 HTTP+JSON 调用远程 Agent 并轮询任务至终态；远程输出作为本步骤输出，需先在「A2A
          互操作」页登记远程 Agent
        </Typography.Text>
      </>
    );
  }

  if (step.type === 'approval') {
    return (
      <>
        <Flex gap="var(--pl-space-8)" wrap>
          <Select
            style={{ width: 160 }}
            value={step.approvalMode}
            aria-label={`第 ${index + 1} 步审批模式`}
            options={[
              { value: 'ANY', label: '或签（任一通过）' },
              { value: 'ALL', label: '会签（全部通过）' },
            ]}
            onChange={(value: 'ANY' | 'ALL') => patch({ approvalMode: value })}
          />
          <InputNumber
            style={{ width: 190 }}
            min={1}
            max={1440}
            placeholder="超时分钟（可选）"
            aria-label={`第 ${index + 1} 步审批超时`}
            value={step.timeoutMinutes ?? undefined}
            onChange={(value) => patch({ timeoutMinutes: typeof value === 'number' ? value : null })}
          />
        </Flex>
        <Input
          placeholder="审批人用户 ID（逗号分隔；留空=仅 ADMIN 可审批）"
          value={step.approverUserIds.join(', ')}
          aria-label={`第 ${index + 1} 步审批人`}
          onChange={(e) =>
            patch({
              approverUserIds: e.target.value
                .split(/[,，\s]+/)
                .map((part) => Number(part.trim()))
                .filter((value) => Number.isInteger(value) && value > 0),
            })
          }
        />
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          会签（ALL）需要至少指定一名审批人；超时自动拒绝，留空不超时
        </Typography.Text>
      </>
    );
  }

  if (step.type === 'parallel') {
    return (
      <>
        <Flex gap="var(--pl-space-8)" wrap align="center">
          <Select
            style={{ width: 220 }}
            value={step.onError}
            aria-label={`第 ${index + 1} 步失败策略`}
            options={[
              { value: 'fail', label: '失败策略：任一失败则失败' },
              { value: 'continue', label: '失败策略：继续并标注失败项' },
            ]}
            onChange={(value: 'fail' | 'continue') => patch({ onError: value })}
          />
          <InputNumber
            style={{ width: 220 }}
            min={1}
            max={7200}
            placeholder="子步骤超时秒数（默认 1800）"
            aria-label={`第 ${index + 1} 步并行超时`}
            value={step.timeoutSeconds ?? undefined}
            onChange={(value) => patch({ timeoutSeconds: typeof value === 'number' ? value : null })}
          />
        </Flex>
        <div className="plugento-workflow-substeps">
          {step.subSteps.map((sub, subIndex) => (
            <div key={sub.key}>
              <Flex vertical gap="var(--pl-space-8)">
                <Flex gap="var(--pl-space-8)" align="center">
                  <Tag color="cyan">子步骤 {subIndex + 1}</Tag>
                  <Input
                    style={{ flex: 1, minWidth: 120 }}
                    placeholder="子步骤名称"
                    value={sub.name}
                    aria-label={`第 ${index + 1} 步第 ${subIndex + 1} 个子步骤名称`}
                    onChange={(e) => patchSubStep(subIndex, { name: e.target.value })}
                  />
                  <Button
                    danger
                    type="text"
                    icon={<DeleteOutlined />}
                    disabled={step.subSteps.length <= 1}
                    aria-label={`删除第 ${subIndex + 1} 个子步骤`}
                    onClick={() => patch({ subSteps: step.subSteps.filter((_, i) => i !== subIndex) })}
                  />
                </Flex>
                <Select
                  value={sub.agentProfileId ?? undefined}
                  placeholder="选择 Agent"
                  aria-label={`第 ${index + 1} 步第 ${subIndex + 1} 个子步骤 Agent`}
                  options={agents.map((agent) => ({
                    value: agent.id,
                    label: agent.enabled ? agent.name : `${agent.name}（已停用）`,
                  }))}
                  onChange={(value: number) => patchSubStep(subIndex, { agentProfileId: value })}
                />
                <Input.TextArea
                  rows={2}
                  placeholder="子步骤提示词模板：{{input}} / {{previous}} / {{> key}}"
                  value={sub.prompt}
                  aria-label={`第 ${index + 1} 步第 ${subIndex + 1} 个子步骤提示词`}
                  onChange={(e) => patchSubStep(subIndex, { prompt: e.target.value })}
                />
              </Flex>
            </div>
          ))}
          <Button
            size="small"
            icon={<PlusOutlined />}
            disabled={step.subSteps.length >= MAX_SUB_STEPS}
            onClick={() =>
              patch({
                subSteps: [...step.subSteps, createDraftSubStep({ name: `子步骤 ${step.subSteps.length + 1}` })],
              })
            }
          >
            添加子步骤（{step.subSteps.length}/{MAX_SUB_STEPS}）
          </Button>
        </div>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          子步骤在同一运行内用虚拟线程并发执行；聚合输出格式为「[子步骤名] 输出」，供后续 {'{{previous}}'} 使用
        </Typography.Text>
      </>
    );
  }

  if (step.type === 'subflow') {
    return (
      <>
        <Select
          showSearch
          optionFilterProp="label"
          value={step.subWorkflowId ?? undefined}
          placeholder="选择子流程工作流（同工作区另一个工作流）"
          aria-label={`第 ${index + 1} 步子流程工作流`}
          options={workflows
            .filter((workflow) => workflow.id !== excludeWorkflowId)
            .map((workflow) => ({
              value: workflow.id,
              label: `${workflow.name}（#${workflow.id}${workflow.enabled ? '' : ' · 已停用'}）`,
            }))}
          onChange={(value: number) => patch({ subWorkflowId: value })}
        />
        <Input
          placeholder="输入模板（可选）：{{input}} 为运行输入，{{previous}} 为上一步输出；留空使用运行输入"
          value={step.inputTemplate}
          aria-label={`第 ${index + 1} 步子流程输入模板`}
          onChange={(e) => patch({ inputTemplate: e.target.value })}
        />
        <InputNumber
          style={{ width: 220 }}
          min={1}
          max={7200}
          placeholder="等待超时秒数（默认 1800）"
          aria-label={`第 ${index + 1} 步子流程超时`}
          value={step.timeoutSeconds ?? undefined}
          onChange={(value) => patch({ timeoutSeconds: typeof value === 'number' ? value : null })}
        />
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          以当前触发者身份创建子运行并等待终态，子运行最终输出作为本步骤输出；不允许自引用/成环，最大嵌套 3 层
        </Typography.Text>
      </>
    );
  }

  return (
    <>
      <Select
        value={step.agentProfileId ?? undefined}
        placeholder="选择 Agent"
        aria-label={`第 ${index + 1} 步 Agent`}
        options={agents.map((agent) => ({
          value: agent.id,
          label: agent.enabled ? agent.name : `${agent.name}（已停用）`,
        }))}
        onChange={(value: number) => patch({ agentProfileId: value })}
      />
      <Input.TextArea
        rows={2}
        placeholder="提示词模板：{{input}} 为运行输入，{{previous}} 为上一步输出，{{> key}} 引用提示词库片段；留空直接使用运行输入"
        value={step.prompt}
        aria-label={`第 ${index + 1} 步提示词`}
        onChange={(e) => patch({ prompt: e.target.value })}
      />
      <Select
        key={`prompt-insert-${step.key}-${insertSeed}`}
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
          patch({ prompt: `${base}${separator}{{> ${value}}}` });
          onInsertSeed();
        }}
      />
      <Flex gap="var(--pl-space-8)" wrap>
        <InputNumber
          style={{ width: 200 }}
          min={1}
          max={7200}
          placeholder="超时秒数（默认 1800）"
          value={step.timeoutSeconds ?? undefined}
          onChange={(value) => patch({ timeoutSeconds: typeof value === 'number' ? value : null })}
        />
        <InputNumber
          style={{ width: 180 }}
          min={0}
          max={5}
          placeholder="失败重试次数（0~5）"
          value={step.maxRetries ?? undefined}
          onChange={(value) => patch({ maxRetries: typeof value === 'number' ? value : null })}
        />
      </Flex>
    </>
  );
}

function WorkflowEditorModal({
  open,
  initial,
  template,
  agents,
  workflows,
  remoteAgents,
  onCancel,
  onSaved,
}: {
  open: boolean;
  initial: WorkflowView | null;
  template: WorkflowTemplate | null;
  agents: AgentOption[];
  workflows: WorkflowOption[];
  remoteAgents: RemoteAgentOption[];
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
  const [viewMode, setViewMode] = useState<'list' | 'canvas'>('list');
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [canvasPositions, setCanvasPositions] = useState<Record<string, CanvasPosition>>({});

  const storageKey = useMemo(() => {
    if (initial) return canvasStorageKey(initial.id);
    if (template) return canvasStorageKey(`template-${template.key}`);
    return canvasStorageKey('new');
  }, [initial, template]);

  useEffect(() => {
    if (!open) return;
    promptsApi
      .options()
      .then(setPromptOptions)
      .catch(() => setPromptOptions([]));
  }, [open]);

  useEffect(() => {
    if (!open) return;
    setName(template?.name ?? initial?.name ?? '');
    setDescription(template?.description ?? initial?.description ?? '');
    setEnabled(initial?.enabled ?? true);
    if (template) {
      setSteps(draftFromTemplateSteps(template.steps));
    } else if (initial && initial.steps.length > 0) {
      setSteps(draftFromWorkflowSteps(initial.steps));
    } else {
      setSteps([createDraftStep({ name: '步骤 1' })]);
    }
    setViewMode('list');
    setSelectedKey(null);
    setCanvasPositions(loadCanvasPositions(storageKey));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, initial, template]);

  const layoutSteps: CanvasLayoutStep[] = useMemo(
    () =>
      steps.map((step) => ({
        name: step.name,
        type: step.type,
        trueStep: step.trueStep,
        falseStep: step.falseStep,
        subtitle: canvasSubtitle(step),
      })),
    [steps],
  );
  const effectivePositions = useMemo(
    () => resolveCanvasPositions(layoutSteps, canvasPositions),
    [layoutSteps, canvasPositions],
  );
  const selectedIndex = steps.findIndex((step) => step.key === selectedKey);
  const selectedStep = selectedIndex >= 0 ? steps[selectedIndex] : null;

  function patchStep(index: number, patch: Partial<DraftStep>) {
    setSteps((prev) => prev.map((step, i) => (i === index ? { ...step, ...patch } : step)));
  }

  function patchStepByKey(key: string, patch: Partial<DraftStep>) {
    setSteps((prev) => prev.map((step) => (step.key === key ? { ...step, ...patch } : step)));
  }

  function handleCanvasMove(id: string, position: CanvasPosition) {
    setCanvasPositions((prev) => {
      const next = { ...resolveCanvasPositions(layoutSteps, prev), [id]: position };
      saveCanvasPositions(storageKey, next);
      return next;
    });
  }

  function handleCanvasSelect(id: string) {
    if (id === CANVAS_END_KEY) return;
    const index = Number(id.replace('step-', ''));
    setSelectedKey(Number.isInteger(index) && steps[index] ? steps[index].key : null);
  }

  function addStep() {
    const next = createDraftStep({ name: `步骤 ${steps.length + 1}` });
    setSteps((prev) => [...prev, next]);
    setSelectedKey(next.key);
  }

  function deleteStep(index: number) {
    const removing = steps[index];
    setSteps((prev) => prev.filter((_, i) => i !== index));
    if (removing && removing.key === selectedKey) {
      setSelectedKey(null);
    }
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
      if (step.type === 'a2a' && !step.remoteAgentId) {
        message.error(`第 ${i + 1} 个步骤需要选择远程 A2A Agent`);
        return;
      }
      if (step.type === 'condition' && !step.condition.trim()) {
        message.error(`第 ${i + 1} 个步骤需要填写条件表达式`);
        return;
      }
      if (step.type === 'parallel') {
        if (step.subSteps.length === 0) {
          message.error(`第 ${i + 1} 个并行步骤至少需要一个子步骤`);
          return;
        }
        for (let j = 0; j < step.subSteps.length; j += 1) {
          const sub = step.subSteps[j];
          if (!sub.name.trim()) {
            message.error(`第 ${i + 1} 个步骤的第 ${j + 1} 个子步骤缺少名称`);
            return;
          }
          if (!sub.agentProfileId) {
            message.error(`第 ${i + 1} 个步骤的第 ${j + 1} 个子步骤需要选择 Agent`);
            return;
          }
        }
      }
      if (step.type === 'subflow' && !step.subWorkflowId) {
        message.error(`第 ${i + 1} 个步骤需要选择子流程工作流`);
        return;
      }
    }
    const payload = {
      name: name.trim(),
      description,
      enabled,
      steps: draftToPayload(steps),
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
      title={initial ? `编辑工作流：${initial.name}` : template ? `从模板新建：${template.name}` : '新建工作流'}
      width={viewMode === 'canvas' ? 1140 : 840}
      okText="保存"
      cancelText="取消"
      confirmLoading={saving}
      onOk={() => void submit()}
      onCancel={onCancel}
      destroyOnHidden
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
        <Flex align="center" gap="var(--pl-space-12)" wrap>
          <Flex align="center" gap="var(--pl-space-8)">
            <Typography.Text>启用</Typography.Text>
            <Switch checked={enabled} onChange={setEnabled} aria-label="工作流启用" />
          </Flex>
          <Segmented
            value={viewMode}
            onChange={(value) => setViewMode(value as 'list' | 'canvas')}
            options={[
              { value: 'list', label: '列表编排' },
              { value: 'canvas', label: '画布编排' },
            ]}
          />
          {template && (
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              已预填模板步骤，请为 Agent 步骤选择 Agent 并确认配置
            </Typography.Text>
          )}
        </Flex>

        {viewMode === 'list' ? (
          <>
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
                          { value: 'a2a', label: 'A2A Agent' },
                          { value: 'approval', label: '人工审批' },
                          { value: 'condition', label: '条件分支' },
                          { value: 'parallel', label: '并行步骤' },
                          { value: 'subflow', label: '子流程' },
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
                        onClick={() => deleteStep(index)}
                      >
                        删除
                      </Button>
                    </Flex>
                    <StepConfigFields
                      step={step}
                      index={index}
                      total={steps.length}
                      agents={agents}
                      workflows={workflows}
                      remoteAgents={remoteAgents}
                      excludeWorkflowId={initial?.id ?? null}
                      promptOptions={promptOptions}
                      insertSeed={insertSeed}
                      onInsertSeed={() => setInsertSeed((seed) => seed + 1)}
                      patch={(patch) => patchStep(index, patch)}
                    />
                  </Flex>
                </div>
              )}
            />
            <Button icon={<PlusOutlined />} disabled={steps.length >= MAX_STEPS} onClick={addStep}>
              添加步骤（{steps.length}/{MAX_STEPS}）
            </Button>
          </>
        ) : (
          <div className="plugento-workflow-editor-canvas">
            <div className="plugento-workflow-editor-canvas-main">
              <Flex gap="var(--pl-space-8)" align="center" justify="space-between" wrap>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  点击节点在右侧直接编辑该步骤；拖拽节点改位置，位置仅保存在本机浏览器
                </Typography.Text>
                <Button icon={<PlusOutlined />} disabled={steps.length >= MAX_STEPS} onClick={addStep}>
                  添加节点（{steps.length}/{MAX_STEPS}）
                </Button>
              </Flex>
              <WorkflowCanvas
                steps={layoutSteps}
                positions={effectivePositions}
                onMove={handleCanvasMove}
                selectedId={selectedIndex >= 0 ? canvasNodeKey(selectedIndex) : null}
                onSelect={handleCanvasSelect}
                height={520}
              />
            </div>
            <div className="plugento-workflow-editor-canvas-side">
              {selectedStep && selectedIndex >= 0 ? (
                <Flex vertical gap="var(--pl-space-8)">
                  <Flex gap="var(--pl-space-8)" align="center" wrap>
                    <Tag>{selectedIndex + 1}</Tag>
                    <Select
                      value={selectedStep.type}
                      style={{ width: 130 }}
                      aria-label="选中节点类型"
                      options={[
                        { value: 'agent', label: 'Agent 步骤' },
                        { value: 'a2a', label: 'A2A Agent' },
                        { value: 'approval', label: '人工审批' },
                        { value: 'condition', label: '条件分支' },
                        { value: 'parallel', label: '并行步骤' },
                        { value: 'subflow', label: '子流程' },
                      ]}
                      onChange={(value: WorkflowStepType) => patchStepByKey(selectedStep.key, { type: value })}
                    />
                    <Button
                      danger
                      type="text"
                      icon={<DeleteOutlined />}
                      disabled={steps.length <= 1}
                      aria-label="删除选中步骤"
                      onClick={() => deleteStep(selectedIndex)}
                    />
                  </Flex>
                  <Input
                    placeholder="步骤名称"
                    value={selectedStep.name}
                    aria-label="选中步骤名称"
                    onChange={(e) => patchStepByKey(selectedStep.key, { name: e.target.value })}
                  />
                  <StepConfigFields
                    step={selectedStep}
                    index={selectedIndex}
                    total={steps.length}
                    agents={agents}
                    workflows={workflows}
                    remoteAgents={remoteAgents}
                    excludeWorkflowId={initial?.id ?? null}
                    promptOptions={promptOptions}
                    insertSeed={insertSeed}
                    onInsertSeed={() => setInsertSeed((seed) => seed + 1)}
                    patch={(patch) => patchStepByKey(selectedStep.key, patch)}
                  />
                </Flex>
              ) : (
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description="点击画布节点编辑步骤配置"
                  style={{ marginTop: 'var(--pl-space-16)' }}
                />
              )}
            </div>
          </div>
        )}
      </Flex>
    </Modal>
  );
}

function DryRunModal({ workflow, onClose }: { workflow: WorkflowView | null; onClose: () => void }) {
  const { message } = AntApp.useApp();
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<DryRunView | null>(null);

  const workflowId = workflow?.id;
  useEffect(() => {
    if (workflowId === undefined) return;
    setInput('');
    setResult(null);
  }, [workflowId]);

  async function submit() {
    if (!workflow) return;
    if (!input.trim()) {
      message.error('请输入试运行输入');
      return;
    }
    setLoading(true);
    try {
      setResult(await workflowApi.dryRun(workflow.id, input.trim()));
    } catch (e) {
      message.error(errorText(e, '试运行失败'));
    } finally {
      setLoading(false);
    }
  }

  return (
    <Modal
      open={workflow !== null}
      title={workflow ? `试运行：${workflow.name}` : '试运行'}
      width={780}
      okText="试运行"
      cancelText="关闭"
      confirmLoading={loading}
      onOk={() => void submit()}
      onCancel={onClose}
    >
      <Flex vertical gap="var(--pl-space-12)">
        <Input.TextArea
          rows={3}
          placeholder="试运行输入（仅渲染提示词与配置说明，不创建会话/Run、不调用模型、不落库）"
          value={input}
          onChange={(e) => setInput(e.target.value)}
          aria-label="试运行输入"
        />
        {result && (
          <Flex vertical gap="var(--pl-space-8)">
            <Typography.Text type="secondary">
              工作流「{result.workflowName}」共 {result.steps.length} 个步骤（输入：{result.input}）
            </Typography.Text>
            {result.steps.map((step) => (
              <div
                key={step.index}
                style={{
                  border: '1px solid var(--pl-border)',
                  borderRadius: 'var(--pl-radius-sm)',
                  padding: 'var(--pl-space-8)',
                  background: 'var(--pl-surface-tint)',
                }}
              >
                <Flex vertical gap="var(--pl-space-4)">
                  <Flex align="center" gap="var(--pl-space-8)" wrap>
                    <Tag>{step.index + 1}</Tag>
                    <Typography.Text strong>{step.name}</Typography.Text>
                    <Tag color={stepTypeColor(step.type)}>{stepTypeLabel(step.type)}</Tag>
                  </Flex>
                  {step.renderedPrompt && (
                    <div>
                      <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                        渲染提示词
                      </Typography.Text>
                      <JsonView value={step.renderedPrompt} maxHeight={180} />
                    </div>
                  )}
                  {step.condition && (
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      条件：{step.condition}
                    </Typography.Text>
                  )}
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {step.note}
                  </Typography.Text>
                </Flex>
              </div>
            ))}
          </Flex>
        )}
      </Flex>
    </Modal>
  );
}

function VersionsDrawer({
  workflow,
  onClose,
  onRolledBack,
}: {
  workflow: WorkflowView | null;
  onClose: () => void;
  onRolledBack: () => void;
}) {
  const { message } = AntApp.useApp();
  const [versions, setVersions] = useState<WorkflowVersion[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [rolling, setRolling] = useState<number | null>(null);

  const load = useCallback(
    async (id: number) => {
      setLoading(true);
      try {
        const page = await workflowApi.versions(id, 1, 50);
        setVersions(page.items ?? []);
        setTotal(page.total ?? 0);
      } catch (e) {
        message.error(errorText(e, '加载版本历史失败'));
        setVersions([]);
        setTotal(0);
      } finally {
        setLoading(false);
      }
    },
    [message],
  );

  const workflowId = workflow?.id;
  useEffect(() => {
    if (workflowId === undefined) {
      setVersions([]);
      setTotal(0);
      return;
    }
    void load(workflowId);
  }, [workflowId, load]);

  async function rollback(versionNo: number) {
    if (!workflow) return;
    setRolling(versionNo);
    try {
      await workflowApi.rollback(workflow.id, versionNo);
      message.success(`已回滚到版本 v${versionNo}`);
      onRolledBack();
      await load(workflow.id);
    } catch (e) {
      message.error(errorText(e, '回滚失败'));
    } finally {
      setRolling(null);
    }
  }

  return (
    <Drawer
      open={workflow !== null}
      width={640}
      title={workflow ? `版本历史：${workflow.name}` : '版本历史'}
      onClose={onClose}
    >
      {loading ? (
        <Typography.Text type="secondary">加载中…</Typography.Text>
      ) : versions.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无版本记录" />
      ) : (
        <Flex vertical gap="var(--pl-space-12)">
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            每次创建/更新/回滚各追加一个版本（共 {total} 个）；回滚会把该版本恢复为当前定义并追加新版本，历史不删除
          </Typography.Text>
          {versions.map((version) => (
            <div
              key={version.versionNo}
              style={{
                border: '1px solid var(--pl-border)',
                borderRadius: 'var(--pl-radius-sm)',
                padding: 'var(--pl-space-12)',
                background: 'var(--pl-surface-tint)',
              }}
            >
              <Flex vertical gap="var(--pl-space-8)">
                <Flex align="center" gap="var(--pl-space-8)" wrap justify="space-between">
                  <Flex align="center" gap="var(--pl-space-8)" wrap>
                    <Tag color="blue">v{version.versionNo}</Tag>
                    <Typography.Text strong>{version.name}</Typography.Text>
                    <Tag color={version.enabled ? 'green' : 'default'}>{version.enabled ? '启用' : '停用'}</Tag>
                  </Flex>
                  <Popconfirm
                    title={`确认回滚到版本 v${version.versionNo}？`}
                    onConfirm={() => void rollback(version.versionNo)}
                  >
                    <Button size="small" loading={rolling === version.versionNo}>
                      回滚到此版本
                    </Button>
                  </Popconfirm>
                </Flex>
                {version.description && (
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {version.description}
                  </Typography.Text>
                )}
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  创建人 #{version.createdBy} · {formatTime(version.createdAt)}
                </Typography.Text>
                <details>
                  <summary className="plugento-workflow-summary">查看步骤（{version.steps.length}）</summary>
                  <Space direction="vertical" size={2} style={{ marginTop: 'var(--pl-space-4)' }}>
                    {version.steps.map((step, index) => (
                      <Typography.Text key={`${version.versionNo}-${index}`} style={{ fontSize: 'var(--pl-font-sm)' }}>
                        {index + 1}. {step.name}（{stepTypeLabel(step.type)}）
                      </Typography.Text>
                    ))}
                  </Space>
                </details>
              </Flex>
            </div>
          ))}
        </Flex>
      )}
    </Drawer>
  );
}

function RunStepCard({
  run,
  step,
  comment,
  setComment,
  acting,
  onDecide,
  onTransfer,
}: {
  run: WorkflowRunView;
  step: WorkflowRunStep;
  comment: string;
  setComment: (value: string) => void;
  acting: boolean;
  onDecide: (step: WorkflowRunStep, approve: boolean) => void;
  onTransfer: (step: WorkflowRunStep) => void;
}) {
  const awaiting =
    run.status === 'WAITING_APPROVAL' &&
    run.currentStepIndex === step.index &&
    step.type === 'approval' &&
    step.status === 'WAITING_APPROVAL';
  return (
    <div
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
          <Tag color={stepTypeColor(step.type)}>
            {step.type === 'agent'
              ? `Agent #${step.agentProfileId ?? '—'}`
              : step.type === 'a2a'
                ? `A2A #${step.remoteAgentId ?? '—'}`
                : stepTypeLabel(step.type)}
          </Tag>
          <Tag color={statusColor(step.status)}>{step.status}</Tag>
        </Flex>
        {step.type === 'condition' && step.condition && (
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            条件：{step.condition}
          </Typography.Text>
        )}
        {(step.type === 'agent' || step.type === 'parallel' || step.type === 'a2a') &&
          (step.prompt || (step.subSteps ?? []).length > 0) && (
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              {step.prompt && `提示词：${step.prompt}`}
            </Typography.Text>
          )}
        {step.type === 'subflow' && (
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            子流程工作流 #{step.subWorkflowId ?? '—'}
            {step.inputTemplate ? ` · 输入模板：${step.inputTemplate}` : ''}
            {step.childRunId ? ` · 子流程运行 #${step.childRunId}` : ''}
          </Typography.Text>
        )}
        {(step.type === 'agent' || step.type === 'approval') && (step.sessionId || step.childRunId) && (
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            {step.sessionId ? `子会话 #${step.sessionId}` : ''}
            {step.childRunId ? ` · 子运行 #${step.childRunId}` : ''}
          </Typography.Text>
        )}
        {step.type === 'parallel' && (step.subSteps ?? []).length > 0 && (
          <Flex vertical gap="var(--pl-space-4)">
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              子步骤执行结果
            </Typography.Text>
            {(step.subSteps ?? []).map((sub, subIndex) => (
              <div
                key={`${step.index}-sub-${subIndex}`}
                style={{
                  border: '1px solid var(--pl-border-soft)',
                  borderRadius: 'var(--pl-radius-sm)',
                  padding: 'var(--pl-space-8)',
                  background: 'var(--pl-surface)',
                }}
              >
                <Flex vertical gap="var(--pl-space-4)">
                  <Flex align="center" gap="var(--pl-space-8)" wrap>
                    <Tag color="cyan">{sub.name}</Tag>
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      Agent #{sub.agentProfileId ?? '—'}
                    </Typography.Text>
                    <Tag color={statusColor(sub.status)}>{sub.status}</Tag>
                  </Flex>
                  {(sub.sessionId || sub.childRunId) && (
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      {sub.sessionId ? `子会话 #${sub.sessionId}` : ''}
                      {sub.childRunId ? ` · 子运行 #${sub.childRunId}` : ''}
                    </Typography.Text>
                  )}
                  {sub.output && <JsonView value={sub.output} maxHeight={160} />}
                  {sub.errorMessage && (
                    <Typography.Text type="danger" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      {sub.errorMessage}
                    </Typography.Text>
                  )}
                </Flex>
              </div>
            ))}
          </Flex>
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
            <Space wrap>
              <Button type="primary" loading={acting} onClick={() => onDecide(step, true)}>
                通过并继续
              </Button>
              <Button danger loading={acting} onClick={() => onDecide(step, false)}>
                拒绝
              </Button>
              <Button loading={acting} onClick={() => onTransfer(step)}>
                转交
              </Button>
            </Space>
          </Flex>
        )}
      </Flex>
    </div>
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
  const [viewMode, setViewMode] = useState<'list' | 'canvas'>('list');
  const [selectedNodeIndex, setSelectedNodeIndex] = useState<number | null>(null);
  const [replayPositions, setReplayPositions] = useState<Record<string, CanvasPosition>>({});

  useEffect(() => {
    setComment('');
    setTransferStep(null);
    setTransferTo('');
    setTransferComment('');
    setViewMode('list');
    setSelectedNodeIndex(null);
  }, [run?.id]);

  const runWorkflowId = run?.workflowId;
  useEffect(() => {
    if (runWorkflowId === undefined) return;
    setReplayPositions(loadCanvasPositions(canvasStorageKey(runWorkflowId)));
  }, [runWorkflowId]);

  const replaySteps: CanvasLayoutStep[] = useMemo(
    () =>
      (run?.steps ?? []).map((step) => ({
        name: step.name,
        type: step.type,
        trueStep: step.trueStep,
        falseStep: step.falseStep,
        status: step.status,
      })),
    [run?.steps],
  );
  const replayEffectivePositions = useMemo(
    () => resolveCanvasPositions(replaySteps, replayPositions),
    [replaySteps, replayPositions],
  );
  const selectedStep = selectedNodeIndex !== null ? ((run?.steps ?? [])[selectedNodeIndex] ?? null) : null;

  function handleReplayMove(id: string, position: CanvasPosition) {
    if (!run) return;
    setReplayPositions((prev) => {
      const next = { ...resolveCanvasPositions(replaySteps, prev), [id]: position };
      saveCanvasPositions(canvasStorageKey(run.workflowId), next);
      return next;
    });
  }

  function handleReplaySelect(id: string) {
    if (id === CANVAS_END_KEY) return;
    const index = Number(id.replace('step-', ''));
    setSelectedNodeIndex(Number.isInteger(index) && run && run.steps[index] ? index : null);
  }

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
        width={viewMode === 'canvas' ? 960 : 700}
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
              {run.parentRunId && <Tag color="geekblue">子流程 · 父运行 #{run.parentRunId}</Tag>}
            </Flex>
            <div>
              <Typography.Text strong>运行输入</Typography.Text>
              <div style={{ marginTop: 'var(--pl-space-4)' }}>
                <JsonView value={run.input} maxHeight={240} />
              </div>
            </div>
            {run.errorMessage && <Typography.Text type="danger">错误：{run.errorMessage}</Typography.Text>}
            <Flex align="center" justify="space-between" wrap gap="var(--pl-space-8)">
              <Typography.Text strong>步骤</Typography.Text>
              <Segmented
                value={viewMode}
                onChange={(value) => setViewMode(value as 'list' | 'canvas')}
                options={[
                  { value: 'list', label: '步骤列表' },
                  { value: 'canvas', label: '画布回放' },
                ]}
              />
            </Flex>
            {viewMode === 'list' ? (
              run.steps.map((step) => (
                <RunStepCard
                  key={step.index}
                  run={run}
                  step={step}
                  comment={comment}
                  setComment={setComment}
                  acting={acting}
                  onDecide={(target, approve) => void decide(target, approve)}
                  onTransfer={(target) => setTransferStep(target)}
                />
              ))
            ) : (
              <div className="plugento-workflow-replay">
                <div className="plugento-workflow-replay-main">
                  <WorkflowCanvas
                    steps={replaySteps}
                    positions={replayEffectivePositions}
                    onMove={handleReplayMove}
                    selectedId={selectedNodeIndex !== null ? canvasNodeKey(selectedNodeIndex) : null}
                    onSelect={handleReplaySelect}
                    height={460}
                    hint="按步骤状态着色：绿=完成 红=失败 黄=待审批 蓝=运行中 灰=取消；点击节点查看详情"
                  />
                </div>
                <div className="plugento-workflow-replay-side">
                  {selectedStep ? (
                    <RunStepCard
                      run={run}
                      step={selectedStep}
                      comment={comment}
                      setComment={setComment}
                      acting={acting}
                      onDecide={(target, approve) => void decide(target, approve)}
                      onTransfer={(target) => setTransferStep(target)}
                    />
                  ) : (
                    <Typography.Text type="secondary">点击画布节点查看输出、错误、审批信息与子运行号</Typography.Text>
                  )}
                </div>
              </div>
            )}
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
  const [remoteAgents, setRemoteAgents] = useState<RemoteAgentOption[]>([]);
  const [workflowOptions, setWorkflowOptions] = useState<WorkflowOption[]>([]);
  const [templates, setTemplates] = useState<WorkflowTemplate[]>([]);
  const [workflowsReload, setWorkflowsReload] = useState(0);
  const [runsReload, setRunsReload] = useState(0);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<WorkflowView | null>(null);
  const [templateSeed, setTemplateSeed] = useState<WorkflowTemplate | null>(null);
  const [runTarget, setRunTarget] = useState<WorkflowView | null>(null);
  const [runInput, setRunInput] = useState('');
  const [runSourceSessionId, setRunSourceSessionId] = useState('');
  const [running, setRunning] = useState(false);
  const [detailOpen, setDetailOpen] = useState(false);
  const [detail, setDetail] = useState<WorkflowRunView | null>(null);
  const [dryRunTarget, setDryRunTarget] = useState<WorkflowView | null>(null);
  const [versionsTarget, setVersionsTarget] = useState<WorkflowView | null>(null);

  useEffect(() => {
    api
      .get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100')
      .then((page) => setAgents(page.items ?? []))
      .catch(() => setAgents([]));
  }, [refreshToken]);

  useEffect(() => {
    api
      .get<PageResult<RemoteAgentOption>>('/api/v1/admin/a2a/remote-agents?page=1&size=100')
      .then((page) => setRemoteAgents(page.items ?? []))
      .catch(() => setRemoteAgents([]));
  }, [refreshToken]);

  useEffect(() => {
    api
      .get<PageResult<WorkflowView>>('/api/v1/admin/workflows?page=1&size=100')
      .then((page) => setWorkflowOptions(page.items ?? []))
      .catch(() => setWorkflowOptions([]));
  }, [refreshToken, workflowsReload]);

  useEffect(() => {
    workflowApi
      .templates()
      .then(setTemplates)
      .catch(() => setTemplates([]));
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

  function openEditor(workflow: WorkflowView | null, template: WorkflowTemplate | null = null) {
    setEditing(workflow);
    setTemplateSeed(template);
    setEditorOpen(true);
  }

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
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    {
      title: '步骤',
      dataIndex: 'steps',
      width: 300,
      render: (_, record) => (
        <Space size={4} wrap>
          {record.steps.map((step, index) => (
            <Tag key={index} color={stepTypeColor(step.type)}>
              {index + 1}. {step.name}
              {step.type === 'agent' ? '' : `（${stepTypeLabel(step.type)}）`}
            </Tag>
          ))}
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 80,
      render: (_, record) => <Tag color={record.enabled ? 'green' : 'default'}>{record.enabled ? '启用' : '停用'}</Tag>,
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 160, render: (_, record) => formatTime(record.updatedAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 300,
      render: (_, record) => (
        <Space size={4} wrap>
          <Button size="small" type="link" onClick={() => openEditor(record)}>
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
          <Button size="small" type="link" onClick={() => setVersionsTarget(record)}>
            版本
          </Button>
          <Button size="small" type="link" onClick={() => setDryRunTarget(record)}>
            试运行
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
    {
      title: '工作流',
      dataIndex: 'workflowName',
      width: 180,
      ellipsis: true,
      render: (_, record) => (
        <Space size={4}>
          <span>{record.workflowName}</span>
          {record.parentRunId ? <Tag color="geekblue">子流程</Tag> : null}
        </Space>
      ),
    },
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
        title="工作流模板"
        hint="内置模板无需数据库表；点击「按模板新建」预填步骤后选择 Agent 与子流程即可保存（并行调研 / 审批后发布 / 子流程示例）"
      >
        {templates.length === 0 ? (
          <div style={{ padding: 'var(--pl-space-12)' }}>
            <Typography.Text type="secondary">暂无可用模板</Typography.Text>
          </div>
        ) : (
          <div className="plugento-workflow-templates">
            {templates.map((template) => (
              <div key={template.key} className="plugento-workflow-template-card">
                <div className="plugento-workflow-template-head">
                  <Typography.Text strong>{template.name}</Typography.Text>
                  <Button size="small" type="primary" onClick={() => openEditor(null, template)}>
                    按模板新建
                  </Button>
                </div>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {template.description}
                </Typography.Text>
                <Space size={4} wrap>
                  {template.steps.map((step, index) => (
                    <Tag key={`${template.key}-${index}`} color={stepTypeColor(step.type)}>
                      {index + 1}. {step.name}
                      {step.type === 'agent' ? '' : `（${stepTypeLabel(step.type)}）`}
                    </Tag>
                  ))}
                </Space>
              </div>
            ))}
          </div>
        )}
      </ListPanel>

      <ListPanel
        title="工作流定义"
        hint="串行 / 条件分支 / 并行子步骤 / 子流程 / 人工审批；每个 Agent 步骤创建独立会话与普通 Run，沿用确认卡、配额与审计，支持 {{input}} / {{previous}} 占位符"
        extra={
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor(null)}>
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
          scroll={{ x: 1100 }}
        />
      </ListPanel>

      <ListPanel
        title="运行记录"
        hint="每 4 秒自动刷新；点击「查看」查看步骤输出、并行子步骤、子流程与审批操作，支持画布回放"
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
        template={templateSeed}
        agents={agents}
        workflows={workflowOptions}
        remoteAgents={remoteAgents}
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

      <DryRunModal workflow={dryRunTarget} onClose={() => setDryRunTarget(null)} />

      <VersionsDrawer
        workflow={versionsTarget}
        onClose={() => setVersionsTarget(null)}
        onRolledBack={() => setWorkflowsReload((key) => key + 1)}
      />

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

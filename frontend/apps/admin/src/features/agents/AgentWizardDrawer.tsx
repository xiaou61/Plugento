import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  App as AntApp,
  Button,
  Drawer,
  Flex,
  Form,
  Input,
  InputNumber,
  Segmented,
  Select,
  Space,
  Steps,
  Switch,
  Tag,
  Typography,
} from '@plugento/ui';
import { AnimatedAgentAvatar, DEFAULT_AGENT_AVATAR } from '@plugento/ui/avatar';
import type { ExternalAgentView, ExtensionView, KnowledgeBaseView, SkillAdminView } from '../../shared/types';
import { errorText } from '../../shared/format';
import { promptsApi } from '../prompts/api';
import type { PromptPreviewResult, PromptTemplateSummary, PromptVersionView } from '../prompts/types';
import { AgentAvatarStyleField } from './AgentAvatarStyleField';
import { AgentIconUpload } from './AgentIconUpload';
import { AGENT_CATEGORIES } from './constants';
import type { AgentForm, AgentProfileView } from './types';
import './agents.css';

const AGENT_WIZARD_STEPS = ['基本信息', '能力配置', '确认发布'];
const AGENT_WIZARD_FIELDS: (keyof AgentForm)[][] = [
  ['icon', 'name', 'runtimeKind', 'category', 'description'],
  ['skillKeys', 'knowledgeBaseKeys', 'systemPrompt'],
  ['isDefault', 'enabled'],
];

function quotaValue(value?: number | null) {
  return value != null && Number(value) > 0 ? `${Number(value)} M` : '不限';
}

function quotaLine(quota: AgentForm['quota'], scope: 'shared' | 'user') {
  const q = quota ?? {};
  return scope === 'shared'
    ? `5 小时 ${quotaValue(q.sharedFiveHourM)} · 周 ${quotaValue(q.sharedWeeklyM)} · 月 ${quotaValue(q.sharedMonthlyM)}`
    : `5 小时 ${quotaValue(q.userFiveHourM)} · 周 ${quotaValue(q.userWeeklyM)} · 月 ${quotaValue(q.userMonthlyM)}`;
}

export function AgentWizardDrawer({
  open,
  editingAgent,
  externalRuntimes,
  agentSkills,
  toolPlugins,
  knowledgeBases,
  knowledgeEnabled,
  promptTemplates,
  skillName,
  onClose,
  onSave,
}: {
  open: boolean;
  editingAgent: AgentProfileView | null;
  externalRuntimes: ExternalAgentView[];
  agentSkills: SkillAdminView[];
  toolPlugins: ExtensionView[];
  knowledgeBases: KnowledgeBaseView[];
  knowledgeEnabled: boolean;
  promptTemplates: PromptTemplateSummary[];
  skillName: (key: string) => string;
  onClose: () => void;
  onSave: (values: AgentForm) => Promise<void>;
}) {
  const { message } = AntApp.useApp();
  const [form] = Form.useForm<AgentForm>();
  const avatarValue = Form.useWatch('avatar', form);
  const [step, setStep] = useState(0);
  const [saving, setSaving] = useState(false);
  const [promptMode, setPromptMode] = useState<'TEXT' | 'TEMPLATE'>('TEXT');
  const [boundVersion, setBoundVersion] = useState<PromptVersionView | null>(null);
  const [promptVersions, setPromptVersions] = useState<PromptVersionView[]>([]);
  const [preview, setPreview] = useState<PromptPreviewResult | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const initialValues: AgentForm = useMemo(
    () =>
      editingAgent
        ? {
            name: editingAgent.name,
            description: editingAgent.description,
            systemPrompt: editingAgent.systemPrompt,
            icon: editingAgent.icon,
            avatar: editingAgent.avatar ?? { ...DEFAULT_AGENT_AVATAR },
            category: editingAgent.category,
            skillKeys: editingAgent.skillKeys,
            pluginKeys:
              editingAgent.pluginKeys ?? toolPlugins.filter((plugin) => plugin.enabled).map((plugin) => plugin.id),
            knowledgeBaseKeys:
              editingAgent.knowledgeBaseKeys ?? knowledgeBases.filter((base) => base.enabled).map((base) => base.key),
            isDefault: editingAgent.isDefault,
            enabled: editingAgent.enabled,
            runtimeKind: editingAgent.runtimeKind ?? 'NATIVE',
            quota: editingAgent.quota ? { ...editingAgent.quota } : {},
            promptTemplateId: editingAgent.promptTemplateId ?? undefined,
            promptVersionNo: editingAgent.promptVersionNo ?? 0,
            promptVariables: editingAgent.promptVariables ?? {},
          }
        : {
            name: '',
            systemPrompt: '',
            icon: '🤖',
            avatar: { ...DEFAULT_AGENT_AVATAR },
            category: '通用',
            skillKeys: [],
            pluginKeys: toolPlugins.filter((plugin) => plugin.enabled).map((plugin) => plugin.id),
            knowledgeBaseKeys: knowledgeBases.filter((base) => base.enabled).map((base) => base.key),
            enabled: true,
            isDefault: false,
            runtimeKind: 'NATIVE',
            quota: {},
            promptVersionNo: 0,
            promptVariables: {},
          },
    [editingAgent, toolPlugins, knowledgeBases],
  );
  const [runtimeKind, setRuntimeKind] = useState(initialValues.runtimeKind ?? 'NATIVE');

  const runtimeOptions = useMemo(
    () => [
      { value: 'NATIVE', label: '自建（Plugento 内置 Harness）' },
      ...externalRuntimes
        .filter((base) => base.enabled)
        .map((base) => ({ value: base.runtimeKey, label: `${base.name}（Docker 云端）` })),
      ...(editingAgent?.runtimeKind &&
      editingAgent.runtimeKind !== 'NATIVE' &&
      !externalRuntimes.some((base) => base.enabled && base.runtimeKey === editingAgent.runtimeKind)
        ? [{ value: editingAgent.runtimeKind, label: `${editingAgent.runtimeKind}（未启用）` }]
        : []),
    ],
    [externalRuntimes, editingAgent],
  );

  async function loadTemplateBinding(templateId: number | undefined, versionNo: number, resetValues: boolean) {
    if (!templateId) {
      setBoundVersion(null);
      setPromptVersions([]);
      return;
    }
    try {
      const detail = await promptsApi.get(templateId);
      const versionPage = await promptsApi.versions(templateId, 1, 100);
      setPromptVersions(versionPage.items);
      const targetNo = versionNo > 0 ? versionNo : (detail.publishedVersion ?? detail.currentVersion);
      const bound =
        versionPage.items.find((version) => version.versionNo === targetNo) ??
        (await promptsApi.version(templateId, targetNo));
      setBoundVersion(bound);
      if (resetValues) {
        const defaults: Record<string, string> = {};
        for (const variable of bound.variables) {
          defaults[variable.name] = variable.defaultValue ?? '';
        }
        form.setFieldValue('promptVariables', defaults);
      }
    } catch (e) {
      setBoundVersion(null);
      message.error(errorText(e, '加载提示词模板失败'));
    }
  }

  useEffect(() => {
    if (!open) return;
    setStep(0);
    setSaving(false);
    setRuntimeKind(editingAgent?.runtimeKind ?? 'NATIVE');
    setPreview(null);
    setBoundVersion(null);
    setPromptVersions([]);
    const templateId = editingAgent?.promptTemplateId ?? undefined;
    setPromptMode(templateId ? 'TEMPLATE' : 'TEXT');
    form.resetFields();
    if (templateId) {
      void loadTemplateBinding(templateId, editingAgent?.promptVersionNo ?? 0, false);
    }
    // 只在打开抽屉或切换编辑对象时重置，列表刷新不应清空用户正在填写的内容
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, editingAgent, form]);

  function switchPromptMode(mode: 'TEXT' | 'TEMPLATE') {
    setPromptMode(mode);
    setPreview(null);
    if (mode === 'TEXT') {
      setBoundVersion(null);
    } else if (form.getFieldValue('promptTemplateId')) {
      void loadTemplateBinding(form.getFieldValue('promptTemplateId'), 0, true);
    }
  }

  function changeTemplate(value: number) {
    setPreview(null);
    form.setFieldValue('promptVersionNo', 0);
    form.setFieldValue('promptVariables', {});
    void loadTemplateBinding(value, 0, true);
  }

  function changeVersion(versionNo: number) {
    setPreview(null);
    const templateId = form.getFieldValue('promptTemplateId');
    void loadTemplateBinding(templateId, versionNo, true);
  }

  async function renderPreview() {
    if (!boundVersion) return;
    setPreviewLoading(true);
    try {
      const values = (form.getFieldValue('promptVariables') as Record<string, string> | undefined) ?? {};
      const result = await promptsApi.preview({
        content: boundVersion.content,
        variables: boundVersion.variables,
        values,
        context: { agent_name: form.getFieldValue('name') || '' },
      });
      setPreview(result);
    } catch (e) {
      message.error(errorText(e, '预览失败'));
    } finally {
      setPreviewLoading(false);
    }
  }

  function stepFields(stepIndex: number): (keyof AgentForm)[] {
    if (stepIndex === 1) {
      if (runtimeKind !== 'NATIVE') return [];
      return promptMode === 'TEMPLATE'
        ? ['skillKeys', 'knowledgeBaseKeys', 'promptTemplateId']
        : ['skillKeys', 'knowledgeBaseKeys', 'systemPrompt'];
    }
    return AGENT_WIZARD_FIELDS[stepIndex] ?? [];
  }

  async function goNext() {
    const fields = stepFields(step);
    if (fields.length > 0) {
      try {
        await form.validateFields(fields);
      } catch {
        return;
      }
    }
    setStep(step + 1);
  }

  async function submit() {
    try {
      const fields = runtimeKind === 'NATIVE' ? [...AGENT_WIZARD_FIELDS[0], ...stepFields(1)] : AGENT_WIZARD_FIELDS[0];
      await form.validateFields(fields);
      setSaving(true);
      const values = form.getFieldsValue(true) as AgentForm;
      const quota = values.quota ?? {};
      const templateMode = runtimeKind === 'NATIVE' && promptMode === 'TEMPLATE';
      const rawVersion = Number(values.promptVersionNo ?? 0);
      await onSave({
        ...values,
        systemPrompt: values.systemPrompt ?? '',
        promptTemplateId: templateMode ? (values.promptTemplateId ?? 0) : 0,
        promptVersionNo: templateMode && rawVersion > 0 ? rawVersion : null,
        promptVariables: templateMode ? (values.promptVariables ?? {}) : {},
        // 0 表示清除该窗口限额（不限）；表单留空也按不限提交
        quota: {
          sharedFiveHourM: quota.sharedFiveHourM ?? 0,
          sharedWeeklyM: quota.sharedWeeklyM ?? 0,
          sharedMonthlyM: quota.sharedMonthlyM ?? 0,
          userFiveHourM: quota.userFiveHourM ?? 0,
          userWeeklyM: quota.userWeeklyM ?? 0,
          userMonthlyM: quota.userMonthlyM ?? 0,
        },
      });
      message.success(editingAgent ? 'Agent 已更新' : 'Agent 已创建');
      onClose();
    } catch (e) {
      if (e instanceof Error) message.error(e.message);
    } finally {
      setSaving(false);
    }
  }

  const summary = step === 2 ? (form.getFieldsValue(true) as AgentForm) : null;
  const isNative = runtimeKind === 'NATIVE';
  const stepHint = [
    '设置图标、动效头像外观、名称与运行底座，确定 Agent 的身份。',
    isNative
      ? '选择需要组合的技能与可用插件，编写或引用系统提示词，并按需配置共享/用户 Token 限额。'
      : '外部运行底座由 Docker 云端沙箱执行，无需技能与提示词；可按需配置 Token 限额。',
    editingAgent ? '确认需要修改的内容后保存。' : '确认以上信息后创建 Agent。',
  ][step];

  const boundTemplateName = summary?.promptTemplateId
    ? (promptTemplates.find((template) => template.id === summary.promptTemplateId)?.name ??
      `#${summary.promptTemplateId}`)
    : '';

  return (
    <Drawer
      open={open}
      title={editingAgent ? '编辑 Agent' : '新建 Agent'}
      width={640}
      onClose={onClose}
      destroyOnHidden
      footer={
        <Flex justify="flex-end" gap="var(--pl-space-8)">
          <Button onClick={onClose} disabled={saving}>
            取消
          </Button>
          {step > 0 && (
            <Button onClick={() => setStep(step - 1)} disabled={saving}>
              上一步
            </Button>
          )}
          {step < 2 ? (
            <Button type="primary" onClick={() => void goNext()}>
              下一步
            </Button>
          ) : (
            <Button type="primary" loading={saving} onClick={() => void submit()}>
              {editingAgent ? '保存修改' : '创建 Agent'}
            </Button>
          )}
        </Flex>
      }
    >
      <Steps
        current={step}
        size="small"
        className="plugento-agent-wizard-steps"
        items={AGENT_WIZARD_STEPS.map((title) => ({ title }))}
        onChange={(next) => {
          if (next < step) setStep(next);
        }}
      />
      <Typography.Text type="secondary" className="plugento-agent-wizard-hint">
        {stepHint}
      </Typography.Text>
      <Form<AgentForm>
        form={form}
        layout="vertical"
        initialValues={initialValues}
        className="plugento-agent-wizard"
        onValuesChange={(changed) => {
          if ('runtimeKind' in changed) setRuntimeKind(changed.runtimeKind ?? 'NATIVE');
        }}
      >
        <div hidden={step !== 0}>
          <Form.Item name="icon" label="图标">
            <AgentIconUpload avatar={avatarValue} />
          </Form.Item>
          <Form.Item name="avatar" label="动效头像外观">
            <AgentAvatarStyleField />
          </Form.Item>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入 Agent 名称' }]}>
            <Input placeholder="例如：研发助手" />
          </Form.Item>
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item
              name="category"
              label="分类"
              style={{ flex: 1, minWidth: 180 }}
              rules={[{ required: true, message: '请选择分类' }]}
            >
              <Select options={AGENT_CATEGORIES.map((category) => ({ value: category, label: category }))} />
            </Form.Item>
            <Form.Item
              name="runtimeKind"
              label="运行底座"
              style={{ flex: 1, minWidth: 240 }}
              rules={[{ required: true, message: '请选择运行底座' }]}
            >
              <Select options={runtimeOptions} />
            </Form.Item>
          </Flex>
          <Form.Item name="description" label="简介">
            <Input.TextArea rows={3} placeholder="一句话说明这个 Agent 的用途（可选）" />
          </Form.Item>
        </div>

        <div hidden={step !== 1}>
          {isNative ? (
            <>
              <Form.Item name="skillKeys" label="组合技能">
                <Select
                  mode="multiple"
                  allowClear
                  optionFilterProp="label"
                  placeholder="选择这个 Agent 可用的技能（可选）"
                  options={agentSkills.map((skill) => ({
                    value: skill.key,
                    label: `${skill.name}（${skill.key}）`,
                  }))}
                />
              </Form.Item>
              <Form.Item
                name="pluginKeys"
                label="可用插件"
                extra="仅所选插件的工具可被该 Agent 调用；不选表示不授予任何插件工具"
              >
                <Select
                  mode="multiple"
                  allowClear
                  optionFilterProp="label"
                  placeholder="选择这个 Agent 可用的工具插件"
                  options={toolPlugins.map((plugin) => ({
                    value: plugin.id,
                    label: `${plugin.name}${plugin.enabled ? '' : '（已停用）'}（${plugin.id}）`,
                  }))}
                />
              </Form.Item>
              {knowledgeEnabled && (
                <Form.Item
                  name="knowledgeBaseKeys"
                  label="可用知识库"
                  extra="选择这个 Agent 运行时可以检索的知识库；不选表示不使用知识库（默认选中全部启用知识库）"
                >
                  <Select
                    mode="multiple"
                    allowClear
                    optionFilterProp="label"
                    placeholder="选择这个 Agent 可用的知识库"
                    options={knowledgeBases.map((base) => ({
                      value: base.key,
                      label: `${base.name}${base.enabled ? '' : '（已停用）'}（${base.key}）`,
                    }))}
                  />
                </Form.Item>
              )}
              <Form.Item label="系统提示词来源">
                <Segmented
                  block
                  value={promptMode}
                  options={[
                    { label: '自定义编写', value: 'TEXT' },
                    { label: '引用提示词模板', value: 'TEMPLATE' },
                  ]}
                  onChange={(value) => switchPromptMode(value as 'TEXT' | 'TEMPLATE')}
                />
              </Form.Item>
              {promptMode === 'TEXT' ? (
                <Form.Item
                  name="systemPrompt"
                  label="提示词内容"
                  rules={[{ required: true, message: '请输入系统提示词' }]}
                  extra="支持 {{变量}}、{{> 模板key}} 片段引用与 {{date}} 等内置变量；统一管理请使用「提示词库」菜单"
                >
                  <Input.TextArea rows={7} placeholder="描述这个 Agent 的角色、能力边界与回复风格" />
                </Form.Item>
              ) : (
                <>
                  <Form.Item
                    name="promptTemplateId"
                    label="提示词模板"
                    rules={[{ required: true, message: '请选择提示词模板' }]}
                  >
                    <Select
                      showSearch
                      optionFilterProp="label"
                      placeholder="选择提示词模板（可到「提示词库」菜单新建）"
                      options={promptTemplates.map((template) => ({
                        value: template.id,
                        label: `${template.name}（${template.key} · 线上 v${template.publishedVersion ?? '-'}）`,
                      }))}
                      onChange={(value: number) => changeTemplate(value)}
                    />
                  </Form.Item>
                  <Form.Item
                    name="promptVersionNo"
                    label="版本策略"
                    extra="跟随线上版本：模板发布新版本后运行时自动生效；固定版本：行为不随模板更新变化"
                  >
                    <Select
                      options={[
                        { value: 0, label: '跟随线上版本（推荐）' },
                        ...promptVersions.map((version) => ({
                          value: version.versionNo,
                          label: `固定 v${version.versionNo}${version.published ? '（当前线上）' : ''}`,
                        })),
                      ]}
                      onChange={(value: number) => changeVersion(value)}
                    />
                  </Form.Item>
                  {boundVersion && (
                    <div className="plugento-agent-wizard-prompt-binding">
                      {boundVersion.variables.length > 0 ? (
                        boundVersion.variables.map((variable) => (
                          <Form.Item
                            key={variable.name}
                            name={['promptVariables', variable.name]}
                            label={`变量：${variable.label || variable.name}`}
                            extra={variable.description || undefined}
                            rules={
                              variable.required && !variable.defaultValue
                                ? [{ required: true, message: `请填写必填变量 ${variable.label || variable.name}` }]
                                : undefined
                            }
                          >
                            <Input
                              placeholder={
                                variable.defaultValue
                                  ? `默认：${variable.defaultValue}（留空使用默认值）`
                                  : `输入 ${variable.name}`
                              }
                            />
                          </Form.Item>
                        ))
                      ) : (
                        <Typography.Text type="secondary">该版本没有声明变量。</Typography.Text>
                      )}
                      <Flex justify="space-between" align="center" style={{ margin: '8px 0' }}>
                        <Typography.Text type="secondary">
                          模板内容（v{boundVersion.versionNo}，{boundVersion.published ? '当前线上' : '固定版本'}）
                        </Typography.Text>
                        <Button size="small" loading={previewLoading} onClick={() => void renderPreview()}>
                          预览渲染
                        </Button>
                      </Flex>
                      <div className="plugento-agent-wizard-prompt">
                        {preview ? preview.rendered : boundVersion.content}
                      </div>
                      {preview && preview.unresolved.length > 0 && (
                        <Typography.Text type="warning" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          未解析的占位符：{preview.unresolved.join('、')}
                        </Typography.Text>
                      )}
                    </div>
                  )}
                </>
              )}
            </>
          ) : (
            <Alert
              type="info"
              showIcon
              message="外部运行底座：该 Agent 将在 Docker 云端沙箱中运行对应底座，不使用技能组合与系统提示词。"
            />
          )}
          <div className="plugento-agent-quota-section">
            <Typography.Text strong>Token 限额（单位 M = 百万 tokens，最多 3 位小数）</Typography.Text>
            <Typography.Paragraph type="secondary" className="plugento-agent-quota-hint">
              留空或 0 表示不限。共享额度按该 Agent 所有用户合计；每用户默认额度按单个用户合计；任一窗口用尽即拒绝新的
              Run（运行中的回答允许完成）。5 小时为滚动窗口，周为自然周（周一起算），月为自然月。
            </Typography.Paragraph>
            <div className="plugento-agent-quota-block">
              <Typography.Text strong>全站共享额度（所有用户共用）</Typography.Text>
              <Flex gap="var(--pl-space-12)" wrap>
                <Form.Item name={['quota', 'sharedFiveHourM']} label="5 小时（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
                <Form.Item name={['quota', 'sharedWeeklyM']} label="周（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
                <Form.Item name={['quota', 'sharedMonthlyM']} label="月（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
              </Flex>
            </div>
            <div className="plugento-agent-quota-block">
              <Typography.Text strong>每用户默认额度（每个用户各自计算）</Typography.Text>
              <Flex gap="var(--pl-space-12)" wrap>
                <Form.Item name={['quota', 'userFiveHourM']} label="5 小时（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
                <Form.Item name={['quota', 'userWeeklyM']} label="周（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
                <Form.Item name={['quota', 'userMonthlyM']} label="月（M）">
                  <InputNumber min={0} step={0.1} style={{ width: '100%' }} placeholder="不限" />
                </Form.Item>
              </Flex>
            </div>
          </div>
        </div>

        <div hidden={step !== 2}>
          {summary && (
            <div className="plugento-agent-wizard-summary">
              <Flex align="center" gap="var(--pl-space-12)">
                <AnimatedAgentAvatar icon={summary.icon} avatar={avatarValue} size={44} />
                <div style={{ minWidth: 0 }}>
                  <Typography.Text strong style={{ fontSize: 'var(--pl-font-lg)' }}>
                    {summary.name}
                  </Typography.Text>
                  <div style={{ marginTop: 'var(--pl-space-4)' }}>
                    <Space size={6} wrap>
                      <Tag>{summary.category}</Tag>
                      <Tag color={isNative ? 'blue' : 'purple'}>
                        {runtimeOptions.find((option) => option.value === summary.runtimeKind)?.label ??
                          summary.runtimeKind}
                      </Tag>
                    </Space>
                  </div>
                </div>
              </Flex>
              {summary.description && (
                <Typography.Paragraph style={{ margin: 'var(--pl-space-12) 0 0' }}>
                  {summary.description}
                </Typography.Paragraph>
              )}
              <div className="plugento-agent-wizard-summary-row">
                <span className="plugento-agent-wizard-summary-label">Token 限额（M）</span>
                <div className="plugento-agent-quota-summary">共享：{quotaLine(summary.quota, 'shared')}</div>
                <div className="plugento-agent-quota-summary">用户默认：{quotaLine(summary.quota, 'user')}</div>
              </div>
              {isNative && (
                <>
                  <div className="plugento-agent-wizard-summary-row">
                    <span className="plugento-agent-wizard-summary-label">技能组合</span>
                    {summary.skillKeys && summary.skillKeys.length > 0 ? (
                      <Space wrap size={4}>
                        {summary.skillKeys.map((key) => (
                          <Tag key={key} color="cyan">
                            {skillName(key)}
                          </Tag>
                        ))}
                      </Space>
                    ) : (
                      <span className="plugento-muted">未绑定技能</span>
                    )}
                  </div>
                  <div className="plugento-agent-wizard-summary-row">
                    <span className="plugento-agent-wizard-summary-label">可用插件</span>
                    {summary.pluginKeys && summary.pluginKeys.length > 0 ? (
                      <Space wrap size={4}>
                        {summary.pluginKeys.map((key) => (
                          <Tag key={key} color="purple">
                            {toolPlugins.find((plugin) => plugin.id === key)?.name ?? key}
                          </Tag>
                        ))}
                      </Space>
                    ) : (
                      <span className="plugento-muted">未选择插件（不授予插件工具）</span>
                    )}
                  </div>
                  {knowledgeEnabled && (
                    <div className="plugento-agent-wizard-summary-row">
                      <span className="plugento-agent-wizard-summary-label">可用知识库</span>
                      {summary.knowledgeBaseKeys && summary.knowledgeBaseKeys.length > 0 ? (
                        <Space wrap size={4}>
                          {summary.knowledgeBaseKeys.map((key) => (
                            <Tag key={key} color="geekblue">
                              {knowledgeBases.find((base) => base.key === key)?.name ?? key}
                            </Tag>
                          ))}
                        </Space>
                      ) : (
                        <span className="plugento-muted">未选择知识库（不进行知识检索）</span>
                      )}
                    </div>
                  )}
                  {summary.promptTemplateId && summary.promptTemplateId > 0 ? (
                    <div className="plugento-agent-wizard-summary-row">
                      <span className="plugento-agent-wizard-summary-label">提示词模板</span>
                      <Space wrap size={4}>
                        <Tag color="blue">{boundTemplateName}</Tag>
                        <Tag>
                          {summary.promptVersionNo && summary.promptVersionNo > 0
                            ? `固定 v${summary.promptVersionNo}`
                            : '跟随线上版本'}
                        </Tag>
                      </Space>
                    </div>
                  ) : (
                    <div className="plugento-agent-wizard-summary-row">
                      <span className="plugento-agent-wizard-summary-label">系统提示词</span>
                      <div className="plugento-agent-wizard-prompt">{summary.systemPrompt}</div>
                    </div>
                  )}
                </>
              )}
            </div>
          )}
          <Flex gap="var(--pl-space-24)">
            <Form.Item name="isDefault" label="设为默认 Agent" valuePropName="checked">
              <Switch />
            </Form.Item>
            <Form.Item name="enabled" label="启用" valuePropName="checked">
              <Switch />
            </Form.Item>
          </Flex>
        </div>
      </Form>
    </Drawer>
  );
}

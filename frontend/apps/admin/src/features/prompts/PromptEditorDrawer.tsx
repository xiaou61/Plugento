import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  App as AntApp,
  Button,
  Col,
  DeleteOutlined,
  Drawer,
  Flex,
  Input,
  PlusOutlined,
  Row,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { promptsApi } from './api';
import { scanVariables } from './diff';
import {
  PROMPT_BUILTIN_VARIABLES,
  PROMPT_CATEGORIES,
  type PromptPreviewResult,
  type PromptTemplateSummary,
  type PromptTemplateView,
  type PromptVariable,
} from './types';
import './prompts.css';

type DraftState = {
  key: string;
  name: string;
  description: string;
  category: string;
  tags: string[];
  content: string;
  variables: PromptVariable[];
  changeNote: string;
};

function emptyDraft(): DraftState {
  return {
    key: '',
    name: '',
    description: '',
    category: '通用',
    tags: [],
    content: '',
    variables: [],
    changeNote: '',
  };
}

function draftFromTemplate(template: PromptTemplateView): DraftState {
  return {
    key: template.key,
    name: template.name,
    description: template.description ?? '',
    category: template.category || '通用',
    tags: [...(template.tags ?? [])],
    content: template.content ?? '',
    variables: (template.variables ?? []).map((variable) => ({
      name: variable.name,
      label: variable.label ?? '',
      defaultValue: variable.defaultValue ?? '',
      required: Boolean(variable.required),
      description: variable.description ?? '',
    })),
    changeNote: '',
  };
}

function initialSampleValues(variables: PromptVariable[], previous: Record<string, string> = {}) {
  const out: Record<string, string> = {};
  for (const variable of variables) {
    out[variable.name] = previous[variable.name] ?? variable.defaultValue ?? '';
  }
  return out;
}

export function PromptEditorDrawer({
  open,
  template,
  siblingOptions,
  onClose,
  onSaved,
}: {
  open: boolean;
  template: PromptTemplateView | null;
  siblingOptions: PromptTemplateSummary[];
  onClose: () => void;
  onSaved: (saved: PromptTemplateView) => void;
}) {
  const { message } = AntApp.useApp();
  const [draft, setDraft] = useState<DraftState>(emptyDraft);
  const [sampleValues, setSampleValues] = useState<Record<string, string>>({});
  const [preview, setPreview] = useState<PromptPreviewResult | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [includeToInsert, setIncludeToInsert] = useState<string | undefined>(undefined);

  useEffect(() => {
    if (!open) return;
    const next = template ? draftFromTemplate(template) : emptyDraft();
    setDraft(next);
    setSampleValues(initialSampleValues(next.variables));
    setPreview(null);
    setPreviewError(null);
    setIncludeToInsert(undefined);
  }, [open, template]);

  const categoryOptions = useMemo(() => {
    const all = new Set<string>([...PROMPT_CATEGORIES, draft.category].filter(Boolean));
    return [...all].map((category) => ({ value: category, label: category }));
  }, [draft.category]);

  const includeOptions = useMemo(
    () =>
      siblingOptions
        .filter((option) => option.id !== template?.id)
        .map((option) => ({ value: option.key, label: `${option.name}（${option.key}）` })),
    [siblingOptions, template?.id],
  );

  // 防抖试渲染：只读 dry-run，不写审计（ADR-0060）
  useEffect(() => {
    if (!open || !draft.content.trim()) {
      setPreview(null);
      setPreviewError(null);
      return;
    }
    let active = true;
    setPreviewLoading(true);
    const timer = window.setTimeout(() => {
      promptsApi
        .preview({
          content: draft.content,
          variables: draft.variables
            .filter((variable) => variable.name.trim())
            .map((variable) => ({
              name: variable.name.trim(),
              label: variable.label || undefined,
              defaultValue: variable.defaultValue?.trim() ? variable.defaultValue : null,
              required: Boolean(variable.required),
              description: variable.description ?? '',
            })),
          values: sampleValues,
        })
        .then((result) => {
          if (!active) return;
          setPreview(result);
          setPreviewError(null);
        })
        .catch((e) => {
          if (!active) return;
          setPreview(null);
          setPreviewError(errorText(e, '试渲染失败'));
        })
        .finally(() => {
          if (active) setPreviewLoading(false);
        });
    }, 450);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [open, draft.content, draft.variables, sampleValues]);

  function patchDraft(patch: Partial<DraftState>) {
    setDraft((prev) => ({ ...prev, ...patch }));
  }

  function patchVariable(index: number, patch: Partial<PromptVariable>) {
    setDraft((prev) => {
      const variables = prev.variables.map((variable, i) => (i === index ? { ...variable, ...patch } : variable));
      if (patch.name !== undefined) {
        const oldName = prev.variables[index]?.name;
        if (oldName && oldName !== patch.name) {
          setSampleValues((values) => {
            if (!(oldName in values)) return values;
            const next = { ...values };
            const moved = next[oldName];
            delete next[oldName];
            next[patch.name ?? ''] = moved;
            return next;
          });
        }
      }
      return { ...prev, variables };
    });
  }

  function addVariable(overrides: Partial<PromptVariable> = {}) {
    setDraft((prev) => {
      let suffix = prev.variables.length + 1;
      const taken = new Set(prev.variables.map((variable) => variable.name));
      while (taken.has(`variable_${suffix}`)) suffix += 1;
      const next: PromptVariable = {
        name: `variable_${suffix}`,
        label: '',
        defaultValue: '',
        required: false,
        description: '',
        ...overrides,
      };
      setSampleValues((values) => ({ ...values, [next.name]: next.defaultValue ?? '' }));
      return { ...prev, variables: [...prev.variables, next] };
    });
  }

  function removeVariable(index: number) {
    setDraft((prev) => ({ ...prev, variables: prev.variables.filter((_, i) => i !== index) }));
  }

  function detectVariables() {
    const names = scanVariables(draft.content, {
      existing: draft.variables.map((variable) => variable.name),
      reserved: PROMPT_BUILTIN_VARIABLES.map((variable) => variable.name),
    });
    if (names.length === 0) {
      message.info('内容中没有发现尚未声明的变量');
      return;
    }
    setDraft((prev) => ({
      ...prev,
      variables: [
        ...prev.variables,
        ...names.map((name) => ({ name, label: '', defaultValue: '', required: false, description: '' })),
      ],
    }));
    setSampleValues((values) => {
      const next = { ...values };
      for (const name of names) next[name] = '';
      return next;
    });
    message.success(`已从内容识别 ${names.length} 个变量`);
  }

  function insertInclude(key: string | undefined) {
    if (!key) return;
    setDraft((prev) => {
      const content = prev.content ?? '';
      const separator = content && !content.endsWith('\n') ? '\n' : '';
      return { ...prev, content: `${content}${separator}{{> ${key}}}` };
    });
    setIncludeToInsert(undefined);
  }

  async function save() {
    const key = draft.key.trim();
    const name = draft.name.trim();
    if (!template && !/^[a-z0-9][a-z0-9-]*$/.test(key)) {
      message.error('提示词 Key 只能由小写字母、数字和连字符组成');
      return;
    }
    if (!name) {
      message.error('请输入提示词名称');
      return;
    }
    if (!draft.content.trim()) {
      message.error('请输入提示词内容');
      return;
    }
    const variables: PromptVariable[] = draft.variables
      .filter((variable) => variable.name.trim() || variable.label?.trim() || variable.defaultValue?.trim())
      .map((variable) => ({
        name: variable.name.trim(),
        label: variable.label?.trim() || undefined,
        defaultValue: variable.defaultValue?.length ? variable.defaultValue : null,
        required: Boolean(variable.required),
        description: variable.description?.trim() ?? '',
      }));
    setSaving(true);
    try {
      const payload = {
        key: template ? undefined : key,
        name,
        description: draft.description.trim(),
        category: draft.category || '通用',
        tags: draft.tags,
        content: draft.content,
        variables,
        changeNote: template ? draft.changeNote.trim() || undefined : undefined,
      };
      const saved = template ? await promptsApi.update(template.id, payload) : await promptsApi.create(payload);
      message.success(template ? '提示词模板已保存' : '提示词模板已创建');
      onSaved(saved);
    } catch (e) {
      message.error(errorText(e, '保存失败'));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Drawer
      open={open}
      title={template ? `编辑提示词：${template.name}` : '新建提示词模板'}
      width={1040}
      onClose={onClose}
      destroyOnHidden
      footer={
        <Flex justify="flex-end" gap="var(--pl-space-8)">
          <Button onClick={onClose} disabled={saving}>
            取消
          </Button>
          <Button type="primary" loading={saving} onClick={() => void save()}>
            {template ? '保存（生成新版本）' : '创建模板'}
          </Button>
        </Flex>
      }
    >
      <div className="plugento-prompt-editor">
        <Row gutter={[12, 12]}>
          <Col xs={24} md={8}>
            <div className="plugento-prompt-field-label">Key{template ? '（不可修改）' : ''}</div>
            <Input
              value={draft.key}
              disabled={Boolean(template)}
              placeholder="小写字母、数字、连字符，如 weekly-report"
              onChange={(e) => patchDraft({ key: e.target.value })}
            />
          </Col>
          <Col xs={24} md={8}>
            <div className="plugento-prompt-field-label">名称</div>
            <Input
              value={draft.name}
              placeholder="例如：周报生成"
              onChange={(e) => patchDraft({ name: e.target.value })}
            />
          </Col>
          <Col xs={24} md={8}>
            <div className="plugento-prompt-field-label">分类</div>
            <Select
              style={{ width: '100%' }}
              value={draft.category}
              options={categoryOptions}
              onChange={(value) => patchDraft({ category: value })}
            />
          </Col>
          <Col xs={24} md={12}>
            <div className="plugento-prompt-field-label">说明</div>
            <Input
              value={draft.description}
              placeholder="一句话说明这个提示词的用途（可选）"
              onChange={(e) => patchDraft({ description: e.target.value })}
            />
          </Col>
          <Col xs={24} md={12}>
            <div className="plugento-prompt-field-label">标签</div>
            <Select
              mode="tags"
              style={{ width: '100%' }}
              value={draft.tags}
              placeholder="回车添加标签（最多 10 个）"
              onChange={(values: string[]) => patchDraft({ tags: values })}
            />
          </Col>
        </Row>

        <Row gutter={[16, 16]} style={{ marginTop: 'var(--pl-space-16)' }}>
          <Col xs={24} xl={13}>
            <Flex justify="space-between" align="center" className="plugento-prompt-field-label">
              <span>提示词内容</span>
              <Space size={6}>
                <Select
                  size="small"
                  style={{ width: 240 }}
                  value={includeToInsert}
                  placeholder="插入片段引用 {{> key}}"
                  options={includeOptions}
                  onChange={(value: string | undefined) => insertInclude(value)}
                  showSearch
                  optionFilterProp="label"
                />
                <Button size="small" onClick={detectVariables}>
                  从内容识别变量
                </Button>
              </Space>
            </Flex>
            <Input.TextArea
              className="plugento-prompt-textarea"
              rows={14}
              value={draft.content}
              placeholder={'编写系统提示词…\n支持 {{变量}}、{{> 模板key}} 片段引用，以及 {{date}} 等内置变量'}
              onChange={(e) => patchDraft({ content: e.target.value })}
            />
            <Typography.Text type="secondary" className="plugento-prompt-hint">
              内置变量：
              {PROMPT_BUILTIN_VARIABLES.map((variable) => (
                <Tag key={variable.name} className="plugento-prompt-var-tag" title={variable.description}>
                  {`{{${variable.name}}}`}
                </Tag>
              ))}
            </Typography.Text>

            <Flex justify="space-between" align="center" className="plugento-prompt-section-title">
              <Typography.Text strong>变量定义（{draft.variables.length}）</Typography.Text>
              <Button size="small" icon={<PlusOutlined />} onClick={() => addVariable()}>
                添加变量
              </Button>
            </Flex>
            {draft.variables.length === 0 ? (
              <Typography.Text type="secondary">暂无变量；可手动添加或点「从内容识别变量」。</Typography.Text>
            ) : (
              <div className="plugento-prompt-var-list">
                {draft.variables.map((variable, index) => (
                  <div key={`var-${index}`} className="plugento-prompt-var-row">
                    <Input
                      size="small"
                      style={{ width: 150 }}
                      value={variable.name}
                      placeholder="变量名"
                      onChange={(e) => patchVariable(index, { name: e.target.value })}
                    />
                    <Input
                      size="small"
                      style={{ width: 120 }}
                      value={variable.label ?? ''}
                      placeholder="显示名"
                      onChange={(e) => patchVariable(index, { label: e.target.value })}
                    />
                    <Input
                      size="small"
                      style={{ flex: 1, minWidth: 100 }}
                      value={variable.defaultValue ?? ''}
                      placeholder="默认值（可空）"
                      onChange={(e) => patchVariable(index, { defaultValue: e.target.value })}
                    />
                    <Input
                      size="small"
                      style={{ width: 120 }}
                      value={variable.description ?? ''}
                      placeholder="说明"
                      onChange={(e) => patchVariable(index, { description: e.target.value })}
                    />
                    <Space size={4}>
                      <Switch
                        size="small"
                        checked={Boolean(variable.required)}
                        title="必填：绑定处必须提供值（有默认值时可省略）"
                        onChange={(checked) => patchVariable(index, { required: checked })}
                      />
                      <Button
                        size="small"
                        type="text"
                        danger
                        icon={<DeleteOutlined />}
                        aria-label={`删除变量 ${variable.name}`}
                        onClick={() => removeVariable(index)}
                      />
                    </Space>
                  </div>
                ))}
                <Typography.Text type="secondary" className="plugento-prompt-hint">
                  末尾开关为「必填」：必填且无默认值时，Agent / 定时任务 / Webhook 绑定时必须填写。
                </Typography.Text>
              </div>
            )}

            {template && (
              <div style={{ marginTop: 'var(--pl-space-16)' }}>
                <div className="plugento-prompt-field-label">变更说明（生成新版本时记录）</div>
                <Input
                  value={draft.changeNote}
                  placeholder="例如：补充输出格式约束"
                  onChange={(e) => patchDraft({ changeNote: e.target.value })}
                />
              </div>
            )}
          </Col>

          <Col xs={24} xl={11}>
            <div className="plugento-prompt-preview-panel">
              <Flex justify="space-between" align="center" className="plugento-prompt-field-label">
                <span>试渲染</span>
                {previewLoading && <Spin size="small" />}
              </Flex>
              {draft.variables.filter((variable) => variable.name.trim()).length > 0 && (
                <div className="plugento-prompt-sample-values">
                  {draft.variables
                    .filter((variable) => variable.name.trim())
                    .map((variable) => (
                      <Flex key={variable.name} align="center" gap="var(--pl-space-8)">
                        <span className="plugento-prompt-sample-label" title={variable.description}>
                          {variable.label || variable.name}
                        </span>
                        <Input
                          size="small"
                          value={sampleValues[variable.name] ?? ''}
                          placeholder={variable.defaultValue || `输入 ${variable.name} 的示例值`}
                          onChange={(e) =>
                            setSampleValues((values) => ({ ...values, [variable.name]: e.target.value }))
                          }
                        />
                      </Flex>
                    ))}
                </div>
              )}
              {previewError && <Alert type="error" showIcon message={previewError} />}
              {preview && preview.unresolved.length > 0 && (
                <Alert
                  type="warning"
                  showIcon
                  message="存在未解析的占位符"
                  description={
                    <Space size={4} wrap>
                      {preview.unresolved.map((item) => (
                        <Tag key={item} color="orange">
                          {item.startsWith('{{') ? item : `{{${item}}}`}
                        </Tag>
                      ))}
                    </Space>
                  }
                />
              )}
              <pre className="plugento-prompt-preview">
                {preview ? preview.rendered : draft.content.trim() ? '输入内容后自动试渲染…' : '（空内容）'}
              </pre>
              <Typography.Text type="secondary" className="plugento-prompt-hint">
                片段引用 {'{{> key}}'} 按工作区内已发布版本解析；日期等内置变量自动填充。
                {template
                  ? ` 当前线上版本 v${template.publishedVersion ?? '-'}，保存后生成草稿 v${template.currentVersion + 1}，发布后运行时才生效。`
                  : ''}
              </Typography.Text>
            </div>
          </Col>
        </Row>
      </div>
    </Drawer>
  );
}

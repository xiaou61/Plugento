/** 提示词模板变量声明（与后端 PromptTemplateApi.PromptVariable 对齐）。 */
export type PromptVariable = {
  name: string;
  label?: string;
  defaultValue?: string | null;
  required?: boolean;
  description?: string;
};

export type PromptTemplateView = {
  id: number;
  key: string;
  name: string;
  description: string;
  category: string;
  tags: string[];
  content: string;
  variables: PromptVariable[];
  currentVersion: number;
  publishedVersion: number | null;
  publishedContent: string | null;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type PromptTemplateInput = {
  key?: string;
  name: string;
  description?: string;
  category?: string;
  tags?: string[];
  content: string;
  variables: PromptVariable[];
  changeNote?: string;
};

export type PromptTemplateSummary = {
  id: number;
  key: string;
  name: string;
  description: string;
  category: string;
  tags: string[];
  currentVersion: number;
  publishedVersion: number | null;
  variables: PromptVariable[];
};

export type PromptVersionView = {
  versionNo: number;
  content: string;
  variables: PromptVariable[];
  changeNote: string;
  published: boolean;
  createdBy: number;
  createdAt: string;
};

export type PromptReferenceType = 'AGENT' | 'SCHEDULED_TASK' | 'WEBHOOK' | 'WORKFLOW' | 'PROMPT_TEMPLATE';

export type PromptReference = {
  type: PromptReferenceType | string;
  id: number;
  name: string;
  detail: string;
  versionNo: number | null;
};

export type PromptBuiltin = {
  key: string;
  name: string;
  description: string;
  category: string;
  tags: string[];
  content: string;
  variables: PromptVariable[];
  installed: boolean;
};

export type PromptPreviewInput = {
  content: string;
  variables?: PromptVariable[];
  values?: Record<string, string>;
  context?: Record<string, string>;
};

export type PromptPreviewResult = {
  rendered: string;
  unresolved: string[];
};

/** 提示词分类候选（与 Agent 分类风格一致，可自定义写回）。 */
export const PROMPT_CATEGORIES = ['通用', '办公', '客服', '研发', '财务', '数据分析'] as const;

/** 运行时内置变量（不可声明为模板变量）。 */
export const PROMPT_BUILTIN_VARIABLES: Array<{ name: string; description: string }> = [
  { name: 'date', description: '当前日期 yyyy-MM-dd' },
  { name: 'datetime', description: '当前日期时间 yyyy-MM-dd HH:mm:ss' },
  { name: 'agent_name', description: '当前 Agent 名称（Agent 运行时）' },
  { name: 'user_name', description: '触发用户显示名（Agent 运行时）' },
  { name: 'input', description: '本次输入（工作流步骤）' },
  { name: 'previous', description: '上一步输出（工作流步骤）' },
  { name: 'payload', description: 'Webhook 事件 JSON（Webhook 触发）' },
];

export const PROMPT_REFERENCE_TYPE_LABEL: Record<string, string> = {
  AGENT: 'Agent',
  SCHEDULED_TASK: '定时任务',
  WEBHOOK: 'Webhook 触发器',
  WORKFLOW: '工作流',
  PROMPT_TEMPLATE: '提示词模板',
};

export type User = {
  id: number;
  username: string;
  displayName: string;
  role: string;
  workspaceId: number;
};

export type LoginResult = {
  expiresInSeconds: number;
  user: User;
};

export type Session = {
  id: number;
  title: string;
  createdAt: string;
  updatedAt: string;
  agentProfileId: number | null;
  agentKind?: string;
  externalRuntimeId?: number | null;
};

export type Message = {
  id: number;
  role: string;
  content: string;
  runId: number | null;
  createdAt: string;
};

export type SessionEvent = {
  id: number;
  runId: number | null;
  seq: number;
  type: string;
  payload: string;
  createdAt: string;
};

export type SessionDetail = {
  session: Session;
  messages: Message[];
  events: SessionEvent[];
  activeRunId: number | null;
  /** 当前用户对各 Run 的反馈（runId → UP/DOWN），由内核按会话回填 */
  feedbackByRun?: Record<number, 'UP' | 'DOWN'>;
};

export type Skill = {
  key: string;
  name: string;
  description: string;
};

export type AgentQuota = {
  sharedFiveHourM?: number | null;
  sharedWeeklyM?: number | null;
  sharedMonthlyM?: number | null;
  userFiveHourM?: number | null;
  userWeeklyM?: number | null;
  userMonthlyM?: number | null;
};

export type AgentUserQuota = {
  userId: number;
  fiveHourM?: number | null;
  weeklyM?: number | null;
  monthlyM?: number | null;
};

export type Agent = {
  id: number;
  kind?: 'NATIVE' | 'EXTERNAL';
  runtimeId?: number | null;
  runtimeKey?: string | null;
  name: string;
  description: string;
  systemPrompt: string;
  modelProfileId: number | null;
  isDefault: boolean;
  enabled: boolean;
  icon: string;
  category: string;
  skillKeys: string[];
  pluginKeys?: string[] | null;
  knowledgeBaseKeys?: string[] | null;
  /** 多窗口 Token 限额（单位 M，百万 tokens）；null/0 表示不限 */
  quota?: AgentQuota | null;
  protocol?: string | null;
  permissionMode?: string | null;
  sandboxMode?: string | null;
  runtimeKind?: string;
};

export type AgentTemplate = {
  key: string;
  name: string;
  icon: string;
  category: string;
  description: string;
  systemPrompt: string;
  skillKeys: string[];
};

export type SkillTemplate = {
  key: string;
  name: string;
  description: string;
  promptMd: string;
  installed: boolean;
};

export type FileView = {
  id: number;
  name: string;
  mimeType?: string;
  size?: number;
};

/** 全站统一分页响应结构：与后端 PageResult<T> 对齐。 */
export type PageResult<T> = {
  items: T[];
  total: number;
  page: number;
  size: number;
};

export type ModuleView = {
  id: string;
  name: string;
  description: string;
  capabilities: string[];
  adminMenus: string[];
};

export type CapabilitiesView = {
  capabilities: string[];
  modules: ModuleView[];
};

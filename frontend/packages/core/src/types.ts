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

export type SessionRole = 'OWNER' | 'EDITOR' | 'PARTICIPANT' | 'VIEWER';

export type Session = {
  id: number;
  title: string;
  createdAt: string;
  updatedAt: string;
  agentProfileId: number | null;
  agentKind?: string;
  externalRuntimeId?: number | null;
  /** rc.3 会话所有者、当前用户角色与成员数（含 Owner） */
  ownerUserId?: number | null;
  ownerName?: string | null;
  role?: SessionRole;
  memberCount?: number;
  /** rc.4 会话分支（ADR-0054/0055）：所属主线、分叉事件点、分支状态与独立 Token 配额（M） */
  parentSessionId?: number | null;
  baseEventId?: number | null;
  branchStatus?: 'ACTIVE' | 'MERGED' | null;
  branchTokenLimitM?: number | null;
};

export type BranchArtifactConflictPolicy = 'RENAME' | 'SKIP' | 'REPLACE';

export type BranchMergeResult = {
  branch: Session;
  cherryPickedEvents: number;
  mergedArtifacts: string[];
  renamedArtifacts: string[];
  skippedArtifacts: string[];
  conflicts: string[];
};

/** 本工作区成员目录项（GET /api/v1/member-directory），只含 id 与显示名。 */
export type MemberDirectoryItem = { id: number; displayName: string };

export type SessionMember = {
  userId: number;
  displayName: string | null;
  role: Exclude<SessionRole, 'OWNER'>;
  invitedBy: number | null;
  createdAt: string;
};

export type SessionMembersView = {
  owner: { userId: number; displayName: string | null };
  members: SessionMember[];
  myRole: SessionRole;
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

export type SessionPresence = { count: number; names: string[] };

/** 消息中的 @ 提及：type 为 agent 或 user；label 为展示文本（Agent 或成员显示名）。 */
export type ChatMention = { type: 'user' | 'agent'; id?: number | null; label: string };

export type SessionDetail = {
  session: Session;
  messages: Message[];
  events: SessionEvent[];
  activeRunId: number | null;
  /** 当前用户对各 Run 的反馈（runId → UP/DOWN），由内核按会话回填 */
  feedbackByRun?: Record<number, 'UP' | 'DOWN'>;
  /** 在线在场（持有会话 SSE 连接即在场）；names 最多前 5 个显示名 */
  presence?: SessionPresence;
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

/** Agent 动效头像外观（Bloub 预设值：shape / color / material / expression；后端按白名单校验） */
export type AgentAvatarStyle = {
  shape: string;
  color: string;
  material: string;
  expression: string;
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
  avatar?: AgentAvatarStyle | null;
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
  /** 引用的提示词模板 ID（null=使用自定义 systemPrompt） */
  promptTemplateId?: number | null;
  /** 固定版本号；null=跟随模板线上版本 */
  promptVersionNo?: number | null;
  /** 模板变量绑定值 */
  promptVariables?: Record<string, string>;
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

/** 站内通知（rc.3）：按用户隔离，已读为纯展示状态。 */
export type NotificationView = {
  id: number;
  type: string;
  title: string;
  content: string;
  sessionId: number | null;
  eventId: number | null;
  actorId: number | null;
  read: boolean;
  createdAt: string;
};

/** 会话公开分享链接（仅回 token 前缀，明文只在创建时返回一次）。 */
export type SessionShareLink = {
  id: number;
  tokenPrefix: string;
  expiresAt: string;
  createdAt: string;
};

export type CreateShareLinkResult = {
  link: SessionShareLink;
  token: string;
  path: string;
};

/** 免登录分享的只读会话视图：不含成员与归属信息。 */
export type PublicSharedSession = {
  title: string;
  createdAt: string;
  updatedAt: string;
  messages: { role: string; content: string; createdAt: string }[];
  events: SessionEvent[];
};

/** 交互产物类型：HTML（沙箱 iframe）/ MCP_APP（MCP Server ui:// 资源，JSON-RPC 桥）/ A2UI（声明式 UI）。 */
export type WidgetKind = 'HTML' | 'MCP_APP' | 'A2UI';

/** 交互式沙箱 HTML 产物（版本化，同名版本号递增）。 */
export type HtmlWidget = {
  id: number;
  sessionId: number;
  runId: number | null;
  name: string;
  version: number;
  createdAt: string;
  kind?: WidgetKind;
  sourceRef?: string | null;
  sourceUri?: string | null;
};

/** 交互产物定义：A2UI 描述 / MCP App 工具结果载荷由前端按 kind 渲染。 */
export type WidgetDefinition = {
  id: number;
  sessionId: number;
  runId: number | null;
  name: string;
  version: number;
  kind: WidgetKind;
  sourceRef?: string | null;
  sourceUri?: string | null;
  payload: Record<string, unknown>;
};

/** MCP App UI 发起的工具调用结果（NEEDS 用户确认时 status=CONFIRMATION_REQUIRED）。 */
export type McpAppToolCallResult = {
  status: 'OK' | 'ERROR' | 'CONFIRMATION_REQUIRED' | string;
  toolName: string;
  argumentsJson: string;
  content: string;
  isError: boolean;
  structuredContentJson?: string | null;
};

/** MCP App 同 Server 工具（PostMessage 桥 tools/list）。 */
export type McpAppToolView = {
  name: string;
  description: string;
  inputSchemaJson: string;
  readOnly: boolean;
  destructive: boolean;
  uiResourceUri?: string | null;
};

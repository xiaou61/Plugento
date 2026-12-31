/** 跨 feature / legacy 页面共享的 Admin 领域类型（Phase 2 随 feature 迁移后逐步收口到 @plugento/core）。 */
export type AuditLogView = {
  id: number;
  actorId: number | null;
  actorUsername: string | null;
  actorDisplayName: string | null;
  actorRole: string | null;
  action: string;
  description: string;
  httpMethod: string | null;
  path: string | null;
  targetType: string | null;
  targetId: string | null;
  statusCode: number | null;
  success: boolean;
  errorMessage: string | null;
  requestJson: string | null;
  changesJson: string | null;
  ip: string | null;
  userAgent: string | null;
  createdAt: string;
};

export type ExternalAgentView = {
  id: number;
  runtimeKey: string;
  name: string;
  icon: string;
  category: string;
  description: string;
  protocol: string;
  command: string[];
  sandboxMode: string;
  sandboxImage: string | null;
  permissionMode: string;
  env: Record<string, string>;
  secretKeys: string[];
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
};

/** 扩展/插件管理视图（extensions 与 agents 插件选择共用）。 */
export type ExtensionView = {
  id: string;
  name: string;
  version: string;
  kind: string;
  description: string;
  trustLevel: string;
  enabled: boolean;
  runtimeState: string;
  builtin: boolean;
  serverRef?: string | null;
  mcpTools?: string[];
  toolAliases?: Record<string, string[]>;
  removable?: boolean;
  runtimeIsolation?: string;
};

/** 技能管理视图（skills 与 agents 技能选择共用）。 */
export type SkillAdminView = {
  id: number | null;
  key: string;
  name: string;
  description: string;
  promptMd: string;
  enabled: boolean;
  builtin: boolean;
  createdAt: string | null;
  /** 来源：plugin / local / template / import（ADR-0102）。 */
  source?: string;
  /** 信任等级：official / local / community。 */
  trustLevel?: string;
  license?: string | null;
  compatibility?: string | null;
  metadata?: Record<string, string>;
  allowedTools?: string[];
  contentHash?: string | null;
};

/** MCP 网关登记表单预填数据（MCP Registry 发现 / Server Card 导入 → 网关登记）。 */
export type GatewayPrefill = {
  ref: string;
  name: string;
  transport: 'http' | 'stdio' | 'openapi';
  url?: string;
  command?: string[];
  trustLevel: 'official' | 'community' | 'local';
  source: string;
  sourceName?: string;
  sourceVersion?: string;
};

/** 知识库视图（knowledge 与 agents 知识库选择共用）。 */
export type KnowledgeBaseView = {
  id: number;
  key: string;
  name: string;
  description: string;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
};

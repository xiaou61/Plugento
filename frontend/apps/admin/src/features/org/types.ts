export type OrgUnitView = {
  id: number;
  externalId: string | null;
  name: string;
  parentId: number | null;
  memberCount: number;
  createdAt: string;
  updatedAt: string;
};

export type OrgUnitForm = {
  name: string;
  externalId?: string;
  parentId?: number;
};

export type ScimTokenView = {
  id: number;
  name: string;
  tokenPrefix: string;
  enabled: boolean;
  lastUsedAt: string | null;
  createdAt: string;
};

export type ScimTokenCreated = { token: ScimTokenView; rawToken: string };

export type PolicyTemplateView = {
  id: number;
  name: string;
  description: string | null;
  settingsJson: string;
  createdAt: string;
  updatedAt: string;
};

export type PolicyTemplateForm = {
  name: string;
  description?: string;
  settingsJson: string;
};

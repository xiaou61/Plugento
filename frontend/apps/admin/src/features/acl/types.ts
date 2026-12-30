export type AclSubjectType = 'USER' | 'ROLE' | 'ORG';

export type AclEffect = 'ALLOW' | 'DENY';

export type AclEntryView = {
  id: number;
  resourceType: string;
  resourceId: number;
  subjectType: AclSubjectType;
  subjectId: string;
  permission: string;
  effect: AclEffect;
  createdAt: string;
};

export type AclEntryForm = {
  resourceType: string;
  resourceId: number;
  subjectType: AclSubjectType;
  subjectId: string;
  permission?: string;
  effect?: AclEffect;
};

export type AclCheckForm = {
  resourceType: string;
  resourceId: number;
  userId: number;
  permission?: string;
};

export type AclCheckView = {
  resourceType: string;
  resourceId: number;
  userId: number;
  permission: string;
  allowed: boolean;
};

export type AclFilters = {
  resourceType?: string;
  resourceId?: string;
  subjectType?: string;
  subjectId?: string;
};

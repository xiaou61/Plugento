import { api } from '@plugento/core';
import type { AclCheckForm, AclCheckView, AclEntryForm, AclEntryView } from './types';

/** 当前已接入 ACL 判定的资源类型（agent / knowledge_base / knowledge_document）。 */
export const ACL_RESOURCE_TYPE_OPTIONS = [
  { value: 'agent', label: 'agent（智能体）' },
  { value: 'knowledge_base', label: 'knowledge_base（知识库）' },
  { value: 'knowledge_document', label: 'knowledge_document（知识文档）' },
];

export const ACL_SUBJECT_TYPE_OPTIONS = [
  { value: 'USER', label: 'USER（用户）' },
  { value: 'ROLE', label: 'ROLE（角色）' },
  { value: 'ORG', label: 'ORG（组织单元）' },
];

export function buildGrantPayload(values: AclEntryForm) {
  return {
    subjectType: values.subjectType,
    subjectId: String(values.subjectId ?? '').trim(),
    permission: values.permission?.trim() || 'USE',
    effect: values.effect ?? 'ALLOW',
  };
}

export const aclApi = {
  grant(values: AclEntryForm): Promise<AclEntryView> {
    return api.post<AclEntryView>(`/api/v1/acl/${values.resourceType}/${values.resourceId}`, buildGrantPayload(values));
  },
  revoke(entry: AclEntryView): Promise<void> {
    return api.delete<void>(`/api/v1/acl/${entry.resourceType}/${entry.resourceId}/${entry.id}`);
  },
  check(values: AclCheckForm): Promise<AclCheckView> {
    const query = new URLSearchParams({
      userId: String(values.userId),
      permission: values.permission?.trim() || 'USE',
    });
    return api.get<AclCheckView>(`/api/v1/acl/${values.resourceType}/${values.resourceId}/check?${query}`);
  },
};

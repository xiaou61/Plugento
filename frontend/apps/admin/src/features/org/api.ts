import { api } from '@plugento/core';
import type {
  OrgUnitForm,
  OrgUnitView,
  PolicyTemplateForm,
  PolicyTemplateView,
  ScimTokenCreated,
  ScimTokenView,
} from './types';

export const orgApi = {
  listUnits(): Promise<OrgUnitView[]> {
    return api.get<OrgUnitView[]>('/api/v1/admin/org/units');
  },
  createUnit(input: OrgUnitForm): Promise<OrgUnitView> {
    return api.post<OrgUnitView>('/api/v1/admin/org/units', input);
  },
  removeUnit(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/org/units/${id}`);
  },
  addUnitMember(unitId: number, userId: number): Promise<void> {
    return api.post<void>(`/api/v1/admin/org/units/${unitId}/members`, { userId });
  },
  listScimTokens(): Promise<ScimTokenView[]> {
    return api.get<ScimTokenView[]>('/api/v1/admin/org/scim-tokens');
  },
  createScimToken(name: string): Promise<ScimTokenCreated> {
    return api.post<ScimTokenCreated>('/api/v1/admin/org/scim-tokens', { name });
  },
  removeScimToken(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/org/scim-tokens/${id}`);
  },
  listPolicyTemplates(): Promise<PolicyTemplateView[]> {
    return api.get<PolicyTemplateView[]>('/api/v1/admin/org/policy-templates');
  },
  createPolicyTemplate(input: PolicyTemplateForm): Promise<PolicyTemplateView> {
    return api.post<PolicyTemplateView>('/api/v1/admin/org/policy-templates', input);
  },
  removePolicyTemplate(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/org/policy-templates/${id}`);
  },
  applyPolicyTemplate(id: number): Promise<{ applied: number }> {
    return api.post<{ applied: number }>(`/api/v1/admin/org/policy-templates/${id}/apply`, {});
  },
};

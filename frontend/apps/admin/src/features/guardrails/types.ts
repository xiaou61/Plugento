export type GuardrailPolicyView = {
  id: number;
  name: string;
  kind: 'KEYWORD' | 'REGEX' | string;
  pattern: string;
  action: 'BLOCK' | 'REDACT' | string;
  scope: 'INPUT' | 'OUTPUT' | 'TOOL' | 'ALL' | string;
  enabled: boolean;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type GuardrailPolicyForm = {
  name: string;
  kind: string;
  pattern: string;
  action: string;
  scope: string;
  enabled: boolean;
};

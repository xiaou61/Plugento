import { api } from '@plugento/core';
import { parseEnvLines } from './constants';
import type { ExternalAgentForm, ExternalAgentStatus } from './types';

/** 支持单/双引号与反斜杠转义的命令行拆分，避免带空格参数被拆坏。 */
export function splitCommand(input: string): string[] {
  const out: string[] = [];
  let current = '';
  let quote: '"' | "'" | null = null;
  let escaping = false;
  for (const ch of input) {
    if (escaping) {
      current += ch;
      escaping = false;
      continue;
    }
    if (ch === '\\' && quote !== "'") {
      escaping = true;
      continue;
    }
    if (quote) {
      if (ch === quote) quote = null;
      else current += ch;
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
      continue;
    }
    if (/\s/.test(ch)) {
      if (current) {
        out.push(current);
        current = '';
      }
      continue;
    }
    current += ch;
  }
  if (escaping) current += '\\';
  if (current) out.push(current);
  return out;
}

function payload(values: ExternalAgentForm) {
  return {
    runtimeKey: values.runtimeKey?.trim(),
    name: values.name?.trim(),
    icon: values.icon?.trim() || '🤖',
    category: values.category?.trim() || '编程',
    description: values.description?.trim() || '',
    protocol: 'ACP',
    command: splitCommand((values.command ?? '').trim()),
    sandboxMode: values.sandboxMode,
    sandboxImage: values.sandboxImage?.trim() || null,
    permissionMode: values.permissionMode,
    env: parseEnvLines(values.env),
    secretEnv: parseEnvLines(values.secretEnv),
    enabled: Boolean(values.enabled),
  };
}

export const externalApi = {
  status(): Promise<ExternalAgentStatus> {
    return api.get<ExternalAgentStatus>('/api/v1/admin/external-agents/status');
  },
  create(values: ExternalAgentForm): Promise<unknown> {
    return api.post('/api/v1/admin/external-agents', payload(values));
  },
  update(id: number, values: ExternalAgentForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/external-agents/${id}`, payload(values));
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/external-agents/${id}`);
  },
};

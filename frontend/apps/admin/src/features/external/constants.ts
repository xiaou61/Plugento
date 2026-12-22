export const EXTERNAL_PERMISSION_OPTIONS = [
  { value: 'READ_ONLY', label: 'READ_ONLY 只读' },
  { value: 'WORKSPACE_WRITE', label: 'WORKSPACE_WRITE 工作区可写' },
  { value: 'FULL_AUTO', label: 'FULL_AUTO 自动执行' },
];

export const EXTERNAL_SANDBOX_OPTIONS = [{ value: 'DOCKER', label: 'DOCKER（云端容器沙箱）' }];

export function parseEnvLines(text?: string): Record<string, string> {
  const out: Record<string, string> = {};
  if (!text) return out;
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const index = line.indexOf('=');
    if (index <= 0) continue;
    const key = line.slice(0, index).trim();
    const value = line.slice(index + 1).trim();
    if (key && value) out[key] = value;
  }
  return out;
}

export function formatEnvLines(env?: Record<string, string> | null): string {
  if (!env) return '';
  return Object.entries(env)
    .map(([key, value]) => `${key}=${value}`)
    .join('\n');
}

export function permissionLabel(value?: string | null): string {
  return EXTERNAL_PERMISSION_OPTIONS.find((option) => option.value === value)?.label.split(' ')[0] ?? value ?? '—';
}

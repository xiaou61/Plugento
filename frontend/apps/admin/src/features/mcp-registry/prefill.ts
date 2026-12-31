import type { GatewayPrefill } from '../../shared/types';
import type { RegistryServer } from './types';

/** 由 Registry 名称生成合法的 serverRef（小写字母数字连字符，≤64）。 */
export function slugRef(name: string): string {
  const short = name.includes('/') ? name.slice(name.lastIndexOf('/') + 1) : name;
  const slug = short
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 64)
    .replace(/-+$/g, '');
  return /^[a-z0-9][a-z0-9-]*$/.test(slug) ? slug : 'mcp-server';
}

/** Registry 条目 → MCP 网关登记表单预填（只预填非敏感字段，凭据由管理员补填）。 */
export function toGatewayPrefill(server: RegistryServer): GatewayPrefill {
  const http = server.transport === 'http' && Boolean(server.url);
  const trust = server.trustLevel === 'official' ? 'official' : server.trustLevel === 'local' ? 'local' : 'community';
  return {
    ref: server.prefillRef || slugRef(server.registryId || server.name),
    name: (server.name || server.registryId).slice(0, 100),
    transport: http ? 'http' : 'stdio',
    url: http ? server.url : undefined,
    command: !http && server.command && server.command.length > 0 ? server.command : undefined,
    trustLevel: trust,
    source: 'registry',
    sourceName: server.registryId,
    sourceVersion: server.version,
  };
}

/** 外部内容里的链接只允许 http/https，防 javascript: 等协议注入。 */
export function safeHttpUrl(value: string): string {
  const trimmed = (value || '').trim();
  return /^https?:\/\//i.test(trimmed) ? trimmed : '';
}

function text(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

function isHttpUrl(value: string): boolean {
  return /^https?:\/\//i.test(value);
}

/**
 * 解析粘贴的 Server Card / Registry 条目 JSON 为网关预填数据。
 * 支持 Server Card（serverInfo + transport）与 Registry 条目（remotes / packages / transport.url）两种结构；
 * 外部内容一律按本地未验证（trustLevel=local）预填，需管理员核对地址、补凭据并确认登记。
 */
export function parseServerCardJson(raw: string): GatewayPrefill {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new Error('不是合法的 JSON');
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('Server Card 必须是 JSON 对象');
  }
  const root = parsed as Record<string, unknown>;
  const nestedServer =
    root.server && typeof root.server === 'object' && !Array.isArray(root.server)
      ? (root.server as Record<string, unknown>)
      : null;
  const server = nestedServer ?? root;
  const infoSource = root.serverInfo ?? server.serverInfo;
  const info =
    infoSource && typeof infoSource === 'object' && !Array.isArray(infoSource)
      ? (infoSource as Record<string, unknown>)
      : {};
  const name = text(info.name) || text(server.name) || text(info.title) || text(server.title);
  if (!name) {
    throw new Error('Server Card 缺少名称（serverInfo.name 或 name）');
  }
  const displayName = text(info.title) || text(server.title) || name;
  const version = text(info.version) || text(server.version);

  let url = '';
  const transport = server.transport ?? root.transport;
  if (transport && typeof transport === 'object' && !Array.isArray(transport)) {
    const transportUrl = text((transport as Record<string, unknown>).url);
    if (isHttpUrl(transportUrl)) {
      url = transportUrl;
    }
  }
  if (!url) {
    const direct = text(server.url) || text(root.endpoint);
    if (isHttpUrl(direct)) {
      url = direct;
    }
  }
  const remotes = Array.isArray(server.remotes) ? server.remotes : Array.isArray(root.remotes) ? root.remotes : [];
  if (!url) {
    for (const remote of remotes) {
      if (remote && typeof remote === 'object') {
        const remoteUrl = text((remote as Record<string, unknown>).url);
        if (isHttpUrl(remoteUrl)) {
          url = remoteUrl;
          break;
        }
      }
    }
  }

  let command: string[] | undefined;
  if (!url) {
    const packages = Array.isArray(server.packages)
      ? server.packages
      : Array.isArray(root.packages)
        ? root.packages
        : [];
    for (const pkg of packages) {
      if (!pkg || typeof pkg !== 'object') continue;
      const item = pkg as Record<string, unknown>;
      const registryType = text(item.registryType).toLowerCase();
      const identifier = text(item.identifier);
      if (!identifier) continue;
      if (registryType === 'npm') {
        command = ['npx', '-y', identifier];
        break;
      }
      if (registryType === 'pypi') {
        command = ['uvx', identifier];
        break;
      }
      if (registryType === 'oci' || registryType === 'docker') {
        command = ['docker', 'run', '-i', '--rm', identifier];
        break;
      }
    }
  }
  if (!url && !command) {
    throw new Error('无法从 Server Card 解析出 MCP 端点 URL 或启动命令（transport.url / remotes / packages）');
  }
  return {
    ref: slugRef(name),
    name: displayName.slice(0, 100),
    transport: url ? 'http' : 'stdio',
    url: url || undefined,
    command: url ? undefined : command,
    trustLevel: 'local',
    source: 'server-card',
    sourceName: name,
    sourceVersion: version,
  };
}

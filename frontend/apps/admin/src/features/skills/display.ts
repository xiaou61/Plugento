export type TagMeta = { label: string; color: string };

/** 技能来源标签（来源：插件 / 本地 / 模板 / 导入）。 */
export function skillSourceMeta(source?: string, builtin?: boolean): TagMeta {
  if (builtin || source === 'plugin') {
    return { label: '插件', color: 'blue' };
  }
  switch (source) {
    case 'template':
      return { label: '模板', color: 'purple' };
    case 'import':
      return { label: '导入', color: 'gold' };
    default:
      return { label: '本地', color: 'default' };
  }
}

/** 技能信任标签（official 官方内置 / local 本地 / community 导入未验证）。 */
export function skillTrustMeta(trustLevel?: string, builtin?: boolean): TagMeta {
  if (builtin || trustLevel === 'official') {
    return { label: '官方信任', color: 'blue' };
  }
  if (trustLevel === 'community') {
    return { label: '社区导入 · 未验证', color: 'gold' };
  }
  return { label: '本地信任', color: 'green' };
}

/** MCP Server 信任标签（official / verified / community / local）。 */
export function mcpTrustMeta(trustLevel?: string): TagMeta | null {
  if (!trustLevel) {
    return null;
  }
  switch (trustLevel) {
    case 'official':
      return { label: '官方信任', color: 'blue' };
    case 'verified':
      return { label: '已验证', color: 'green' };
    case 'community':
      return { label: '社区 · 未验证', color: 'gold' };
    default:
      return { label: '本地', color: 'default' };
  }
}

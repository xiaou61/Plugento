/** Bloub 内置预设值（与后端 AgentProfileService 头像外观白名单保持一致） */
export const AGENT_AVATAR_SHAPES = [
  'circle',
  'cloud',
  'ghost',
  'octopus',
  'droplet',
  'squircle',
  'capsule',
  'diamond',
  'flower',
  'hexagon',
  'pebble',
  'pentagon',
  'spark',
  'triangle',
] as const;
export const AGENT_AVATAR_COLORS = [
  'ink',
  'brown',
  'red',
  'orange',
  'amber',
  'green',
  'turquoise',
  'blue',
  'purple',
  'pink',
  'gray',
] as const;
export const AGENT_AVATAR_MATERIALS = ['flat', 'plush', 'sticker', 'matrix'] as const;
export const AGENT_AVATAR_EXPRESSIONS = [
  'natural',
  'focus',
  'curious',
  'unsure',
  'smile',
  'surprise',
  'concern',
  'firm',
  'drowsy',
] as const;

export type AgentAvatarShape = (typeof AGENT_AVATAR_SHAPES)[number];
export type AgentAvatarColor = (typeof AGENT_AVATAR_COLORS)[number];
export type AgentAvatarMaterial = (typeof AGENT_AVATAR_MATERIALS)[number];
export type AgentAvatarExpression = (typeof AGENT_AVATAR_EXPRESSIONS)[number];

/** 头像外观配置（与 @plugento/core 的 AgentAvatarStyle 结构一致，字段均为可选） */
export type AgentAvatarConfig = {
  shape?: string;
  color?: string;
  material?: string;
  expression?: string;
};

export type AgentAvatarLook = {
  shape: AgentAvatarShape;
  color: AgentAvatarColor;
  material: AgentAvatarMaterial;
  expression: AgentAvatarExpression;
};

/** 默认外观：蓝色圆形扁平、自然表情 */
export const DEFAULT_AGENT_AVATAR: AgentAvatarLook = {
  shape: 'circle',
  color: 'blue',
  material: 'flat',
  expression: 'natural',
};

function pick<T extends string>(allowed: readonly T[], raw: string | undefined, fallback: T): T {
  if (!raw) return fallback;
  const value = raw.trim().toLowerCase();
  return (allowed as readonly string[]).includes(value) ? (value as T) : fallback;
}

/** 按白名单解析外观配置；缺失或非法字段回退默认外观。 */
export function resolveAgentAvatarLook(avatar?: AgentAvatarConfig | null): AgentAvatarLook {
  return {
    shape: pick(AGENT_AVATAR_SHAPES, avatar?.shape, DEFAULT_AGENT_AVATAR.shape),
    color: pick(AGENT_AVATAR_COLORS, avatar?.color, DEFAULT_AGENT_AVATAR.color),
    material: pick(AGENT_AVATAR_MATERIALS, avatar?.material, DEFAULT_AGENT_AVATAR.material),
    expression: pick(AGENT_AVATAR_EXPRESSIONS, avatar?.expression, DEFAULT_AGENT_AVATAR.expression),
  };
}

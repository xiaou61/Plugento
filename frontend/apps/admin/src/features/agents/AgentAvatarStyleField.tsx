import type { AgentAvatarStyle } from '@plugento/core';
import { Button, Flex, Select, Typography } from '@plugento/ui';
import {
  AGENT_AVATAR_COLORS,
  AGENT_AVATAR_EXPRESSIONS,
  AGENT_AVATAR_MATERIALS,
  AGENT_AVATAR_SHAPES,
  AnimatedAgentAvatar,
  DEFAULT_AGENT_AVATAR,
} from '@plugento/ui/avatar';

const SHAPE_LABELS: Record<string, string> = {
  circle: '圆形',
  cloud: '云朵',
  ghost: '幽灵',
  octopus: '章鱼',
  droplet: '水滴',
  squircle: '方圆',
  capsule: '胶囊',
  diamond: '菱形',
  flower: '花朵',
  hexagon: '六边形',
  pebble: '鹅卵石',
  pentagon: '五边形',
  spark: '星芒',
  triangle: '三角形',
};

const COLOR_LABELS: Record<string, string> = {
  ink: '墨黑',
  brown: '棕色',
  red: '红色',
  orange: '橙色',
  amber: '琥珀',
  green: '绿色',
  turquoise: '青绿',
  blue: '蓝色',
  purple: '紫色',
  pink: '粉色',
  gray: '灰色',
};

const MATERIAL_LABELS: Record<string, string> = {
  flat: '扁平',
  plush: '毛绒',
  sticker: '贴纸',
  matrix: '点阵',
};

const EXPRESSION_LABELS: Record<string, string> = {
  natural: '自然',
  focus: '专注',
  curious: '好奇',
  unsure: '困惑',
  smile: '微笑',
  surprise: '惊讶',
  concern: '担忧',
  firm: '坚定',
  drowsy: '困倦',
};

function options(values: readonly string[], labels: Record<string, string>) {
  return values.map((value) => ({ value, label: labels[value] ?? value }));
}

/** 动效头像外观配置：实时预览 + 形状/颜色/材质/表情选择（Form.Item 受控注入 value/onChange）。 */
export function AgentAvatarStyleField({
  value,
  onChange,
}: {
  value?: AgentAvatarStyle;
  onChange?: (value: AgentAvatarStyle) => void;
}) {
  const current: AgentAvatarStyle = { ...DEFAULT_AGENT_AVATAR, ...(value ?? {}) };
  const update = (patch: Partial<AgentAvatarStyle>) => onChange?.({ ...current, ...patch });
  return (
    <Flex align="center" gap="var(--pl-space-12)" wrap>
      <AnimatedAgentAvatar avatar={current} size={64} />
      <Flex vertical gap="var(--pl-space-8)" style={{ flex: 1, minWidth: 280 }}>
        <Flex gap="var(--pl-space-8)" wrap>
          <Select
            size="small"
            aria-label="头像形状"
            value={current.shape}
            onChange={(shape) => update({ shape })}
            options={options(AGENT_AVATAR_SHAPES, SHAPE_LABELS)}
            style={{ width: 108 }}
          />
          <Select
            size="small"
            aria-label="头像颜色"
            value={current.color}
            onChange={(color) => update({ color })}
            options={options(AGENT_AVATAR_COLORS, COLOR_LABELS)}
            style={{ width: 96 }}
          />
          <Select
            size="small"
            aria-label="头像材质"
            value={current.material}
            onChange={(material) => update({ material })}
            options={options(AGENT_AVATAR_MATERIALS, MATERIAL_LABELS)}
            style={{ width: 96 }}
          />
          <Select
            size="small"
            aria-label="头像表情"
            value={current.expression}
            onChange={(expression) => update({ expression })}
            options={options(AGENT_AVATAR_EXPRESSIONS, EXPRESSION_LABELS)}
            style={{ width: 96 }}
          />
        </Flex>
        <Flex align="center" gap="var(--pl-space-8)" wrap>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            工作台顶栏的动效头像外观；WebGL 不可用时自动回退为左侧静态图标
          </Typography.Text>
          <Button size="small" type="link" onClick={() => onChange?.({ ...DEFAULT_AGENT_AVATAR })}>
            恢复默认
          </Button>
        </Flex>
      </Flex>
    </Flex>
  );
}

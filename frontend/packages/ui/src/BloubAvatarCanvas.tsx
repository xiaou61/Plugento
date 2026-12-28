import { BloubBot } from '@meowsora/bloub-react';
import { resolveAgentAvatarLook, type AgentAvatarConfig } from './avatarPresets';

type BloubAvatarCanvasProps = {
  state: 'idle' | 'think' | 'work' | 'speak';
  size: number;
  avatar?: AgentAvatarConfig | null;
  onUnavailable: () => void;
};

/** Bloub WebGL 2 画布（重依赖，只由 AnimatedAgentAvatar 经 React.lazy 动态加载；外观解析也在这里完成）。 */
export default function BloubAvatarCanvas({ state, size, avatar, onUnavailable }: BloubAvatarCanvasProps) {
  const look = resolveAgentAvatarLook(avatar);
  return (
    <BloubBot
      className="plugento-agent-avatar-canvas"
      state={state}
      size={size}
      shape={look.shape}
      color={look.color}
      material={look.material}
      expression={look.expression}
      onRenderStatus={(status) => {
        if (status !== 'ready') onUnavailable();
      }}
    />
  );
}

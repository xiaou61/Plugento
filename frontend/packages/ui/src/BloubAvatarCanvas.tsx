import { BloubBot } from '@meowsora/bloub-react';
import { resolveAgentAvatarLook, type AgentAvatarConfig } from './avatarPresets';

type BloubAvatarCanvasProps = {
  state: 'idle' | 'think' | 'work' | 'speak';
  size: number;
  avatar?: AgentAvatarConfig | null;
  onUnavailable: () => void;
};

/**
 * Bloub 画布（重依赖，只由 AnimatedAgentAvatar 经 React.lazy 动态加载；外观解析也在这里完成）。
 * Bloub 3.0 默认全页共享一个离屏 WebGL 2 上下文，各头像画布只接收位图；仅在不支持 OffscreenCanvas
 * 位图传输的浏览器里才退回每画布独立上下文。
 */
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
        // lost 可由 Bloub 自动恢复（恢复后重新 ready），不永久降级；仅不可用/渲染错误才退回静态图标
        if (status === 'unavailable' || status === 'error') onUnavailable();
      }}
    />
  );
}

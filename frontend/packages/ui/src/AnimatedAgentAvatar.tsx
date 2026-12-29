import { Component, Suspense, lazy, useState, type ReactNode } from 'react';
import { AgentIcon } from './AgentIcon';
import type { AgentAvatarConfig } from './avatarPresets';

export {
  AGENT_AVATAR_SHAPES,
  AGENT_AVATAR_COLORS,
  AGENT_AVATAR_MATERIALS,
  AGENT_AVATAR_EXPRESSIONS,
  DEFAULT_AGENT_AVATAR,
  resolveAgentAvatarLook,
} from './avatarPresets';
export type {
  AgentAvatarShape,
  AgentAvatarColor,
  AgentAvatarMaterial,
  AgentAvatarExpression,
  AgentAvatarConfig,
  AgentAvatarLook,
} from './avatarPresets';

/** 动效头像状态：空闲 / 思考 / 工具执行 / 流式输出（对应 Bloub 内置 idle / think / work / speak） */
export type AgentAvatarMotionState = 'idle' | 'think' | 'work' | 'speak';

export type AnimatedAgentAvatarProps = {
  /** 静态回退图标：WebGL 2 不可用、减少动态偏好或渲染失败时显示 */
  icon?: string | null;
  /** 当前 Agent 运行状态，驱动头像动效 */
  state?: AgentAvatarMotionState;
  /** 头像边长（px） */
  size?: number;
  /** 外观配置（shape / color / material / expression）；缺省或非法字段回退默认蓝色圆形扁平 */
  avatar?: AgentAvatarConfig | null;
};

// Bloub 是重依赖（WebGL 2），仅经 React.lazy 按需加载，不进入首屏 JS
const LazyBloubCanvas = lazy(() => import('./BloubAvatarCanvas'));

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;
}

class AvatarErrorBoundary extends Component<{ fallback: ReactNode; children: ReactNode }, { failed: boolean }> {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  render() {
    return this.state.failed ? this.props.fallback : this.props.children;
  }
}

/**
 * @plugento/ui 的动效 Agent 头像：Bloub WebGL 2 实时渲染，状态驱动（idle / think / work / speak），
 * 外观由 avatar 配置（shape / color / material / expression）在懒加载画布内解析。
 * 全页共享一个 WebGL 2 上下文（视口外实例由 Bloub 自动暂停）；无 WebGL 2、渲染错误、分包加载失败
 * 或 prefers-reduced-motion 时退回静态 AgentIcon，上下文丢失由 Bloub 自动恢复。
 */
export function AnimatedAgentAvatar({ icon, state = 'idle', size = 40, avatar }: AnimatedAgentAvatarProps) {
  const [reduced] = useState(prefersReducedMotion);
  const [failed, setFailed] = useState(false);
  const fallback = <AgentIcon icon={icon} size={size} />;
  if (reduced || failed) return fallback;
  return (
    <AvatarErrorBoundary fallback={fallback}>
      <Suspense fallback={fallback}>
        <LazyBloubCanvas state={state} size={size} avatar={avatar} onUnavailable={() => setFailed(true)} />
      </Suspense>
    </AvatarErrorBoundary>
  );
}

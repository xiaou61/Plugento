import { render, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AnimatedAgentAvatar } from './AnimatedAgentAvatar';
import { DEFAULT_AGENT_AVATAR, resolveAgentAvatarLook } from './avatarPresets';

const originalMatchMedia = window.matchMedia;

afterEach(() => {
  window.matchMedia = originalMatchMedia;
  vi.restoreAllMocks();
});

describe('resolveAgentAvatarLook', () => {
  it('白名单内的外观配置原样生效，非法或缺失字段回退默认', () => {
    expect(
      resolveAgentAvatarLook({ shape: 'ghost', color: 'purple', material: 'sticker', expression: 'smile' }),
    ).toEqual({ shape: 'ghost', color: 'purple', material: 'sticker', expression: 'smile' });
    expect(resolveAgentAvatarLook({ shape: 'not-a-shape', color: 'red', material: 'nope', expression: '' })).toEqual({
      shape: 'circle',
      color: 'red',
      material: 'flat',
      expression: 'natural',
    });
    expect(resolveAgentAvatarLook(null)).toEqual(DEFAULT_AGENT_AVATAR);
  });
});

describe('AnimatedAgentAvatar', () => {
  it('prefers-reduced-motion 时不挂载动效画布，直接显示静态图标', () => {
    window.matchMedia = ((query: string) => ({
      matches: query.includes('prefers-reduced-motion'),
      media: query,
      onchange: null,
      addListener: () => undefined,
      removeListener: () => undefined,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      dispatchEvent: () => false,
    })) as unknown as typeof window.matchMedia;

    const { container } = render(<AnimatedAgentAvatar icon="🧪" size={40} state="think" />);
    expect(container.querySelector('.plugento-agent-icon')?.textContent).toBe('🧪');
    expect(container.querySelector('canvas')).toBeNull();
  });

  it('WebGL 2 不可用时回退到静态图标', async () => {
    const getContext = vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);

    const { container } = render(<AnimatedAgentAvatar icon="🧪" size={40} state="work" />);
    // 先显示静态回退；懒加载的 Bloub 画布挂载后探测 WebGL 2，不可用即退回静态图标
    expect(container.querySelector('.plugento-agent-icon')?.textContent).toBe('🧪');
    await waitFor(() => expect(getContext).toHaveBeenCalledWith('webgl2', expect.anything()));
    await waitFor(() => expect(container.querySelector('canvas')).toBeNull());
    expect(container.querySelector('.plugento-agent-icon')?.textContent).toBe('🧪');
  });
});

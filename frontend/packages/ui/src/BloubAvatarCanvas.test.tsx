import { render } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import BloubAvatarCanvas from './BloubAvatarCanvas';

const mocks = vi.hoisted(() => ({ report: undefined as ((status: string) => void) | undefined }));

vi.mock('@meowsora/bloub-react', () => ({
  BloubBot: (props: { onRenderStatus?: (status: string) => void }) => {
    mocks.report = props.onRenderStatus;
    return null;
  },
}));

describe('BloubAvatarCanvas', () => {
  it('上下文丢失由 Bloub 自动恢复，不触发静态降级', () => {
    const onUnavailable = vi.fn();
    render(<BloubAvatarCanvas state="idle" size={26} onUnavailable={onUnavailable} />);
    mocks.report?.('lost');
    expect(onUnavailable).not.toHaveBeenCalled();
  });

  it('WebGL 不可用或渲染错误时触发静态降级', () => {
    const onUnavailable = vi.fn();
    render(<BloubAvatarCanvas state="idle" size={26} onUnavailable={onUnavailable} />);
    mocks.report?.('unavailable');
    mocks.report?.('error');
    expect(onUnavailable).toHaveBeenCalledTimes(2);
  });
});

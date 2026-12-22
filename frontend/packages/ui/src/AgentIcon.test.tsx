import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AgentIcon } from './AgentIcon';

describe('AgentIcon', () => {
  it('渲染 emoji 回退与图片 URL', () => {
    const { container, rerender } = render(<AgentIcon icon="🤖" size={36} />);
    expect(container.textContent).toBe('🤖');
    expect(container.querySelector('img')).toBeNull();

    rerender(<AgentIcon icon="/api/v1/agent-icons/demo.png" size={48} />);
    const img = container.querySelector('img');
    expect(img?.getAttribute('src')).toBe('/api/v1/agent-icons/demo.png');
    expect(container.querySelector('span')?.style.width).toBe('48px');
  });
});

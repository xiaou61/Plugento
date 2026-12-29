import { fireEvent, render, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { JsonView } from './JsonView';

afterEach(() => {
  vi.restoreAllMocks();
});

describe('JsonView', () => {
  it('对象格式化为缩进 JSON 并高亮键与字符串', () => {
    const { container } = render(<JsonView value={{ name: 'plugento', count: 2 }} />);
    expect(container.querySelector('.plugento-json-view-kind')?.textContent).toBe('JSON');
    const code = container.querySelector('.plugento-json-view-body code');
    expect(code?.textContent).toBe('{\n  "name": "plugento",\n  "count": 2\n}');
    expect(Array.from(container.querySelectorAll('.token.property')).map((el) => el.textContent)).toEqual([
      '"name"',
      '"count"',
    ]);
    expect(container.querySelector('.token.string')?.textContent).toBe('"plugento"');
    expect(container.querySelector('.token.number')?.textContent).toBe('2');
  });

  it('字符串先按 JSON 解析，非法 JSON 原样展示为文本', () => {
    const { container, rerender } = render(<JsonView value={'{"a":1}'} />);
    expect(container.querySelector('.plugento-json-view-body')?.textContent).toBe('{\n  "a": 1\n}');
    expect(container.querySelector('.plugento-json-view-kind')?.textContent).toBe('JSON');

    rerender(<JsonView value="plain text" />);
    expect(container.querySelector('.plugento-json-view-kind')?.textContent).toBe('文本');
    expect(container.querySelector('.plugento-json-view-body')?.textContent).toBe('plain text');
    expect(container.querySelector('.token')).toBeNull();
  });

  it('复制按钮复制格式化后的文本', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });

    const { container } = render(<JsonView value={{ a: 1 }} />);
    fireEvent.click(container.querySelector('.plugento-json-view-copy')!);
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('{\n  "a": 1\n}'));
    expect(container.querySelector('.plugento-json-view-copy')?.textContent).toContain('已复制');
  });
});

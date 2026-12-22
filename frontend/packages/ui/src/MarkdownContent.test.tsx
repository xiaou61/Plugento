import { fireEvent, render, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MarkdownContent } from './MarkdownContent';

afterEach(() => {
  vi.restoreAllMocks();
});

describe('MarkdownContent', () => {
  it('渲染标题、强调、列表、表格与安全外链', () => {
    const { container } = render(
      <MarkdownContent
        content={[
          '## 标题',
          '',
          '这是 **加粗** 与 `行内码`。',
          '',
          '- 第一项',
          '- 第二项',
          '',
          '| 列 | 值 |',
          '| --- | --- |',
          '| a | 1 |',
          '',
          '[官网](https://example.com/docs)',
          '[站内](/sessions/1)',
        ].join('\n')}
      />,
    );
    expect(container.querySelector('h2')?.textContent).toBe('标题');
    expect(container.querySelector('strong')?.textContent).toBe('加粗');
    expect(container.querySelector('code.plugento-md-inline-code')?.textContent).toBe('行内码');
    expect(container.querySelectorAll('li')).toHaveLength(2);
    expect(container.querySelector('.plugento-md-table-wrap table')).not.toBeNull();

    const links = Array.from(container.querySelectorAll('a'));
    expect(links).toHaveLength(2);
    expect(links[0].getAttribute('href')).toBe('https://example.com/docs');
    expect(links[0].getAttribute('target')).toBe('_blank');
    expect(links[0].getAttribute('rel')).toBe('noopener noreferrer');
    expect(links[1].getAttribute('href')).toBe('/sessions/1');
    expect(links[1].getAttribute('target')).toBeNull();
  });

  it('代码块显示语言与复制按钮，未闭合围栏在流式中禁用复制', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });

    const { container, rerender } = render(<MarkdownContent content={'```ts\nconst a = 1;\n```'} />);
    expect(container.querySelector('.plugento-code-lang')?.textContent).toBe('ts');
    expect(container.querySelector('.plugento-code-block')?.textContent).toContain('const a = 1;');
    const copyButton = container.querySelector<HTMLButtonElement>('.plugento-code-copy');
    expect(copyButton?.disabled).toBe(false);
    fireEvent.click(copyButton as HTMLButtonElement);
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('const a = 1;'));

    rerender(<MarkdownContent content={'```ts\nconst a = 1'} streaming />);
    const streamingButton = container.querySelector<HTMLButtonElement>('.plugento-code-copy');
    expect(streamingButton?.disabled).toBe(true);
    expect(streamingButton?.getAttribute('aria-label')).toBe('代码生成中，暂不能复制');
    expect(container.querySelector('.plugento-code-block')?.textContent).toContain('const a = 1');
  });

  it('流式半截加粗按已写完显示，未知语言回退为纯代码文本', () => {
    const { container, rerender } = render(<MarkdownContent content={'**加粗中'} streaming />);
    expect(container.querySelector('strong')?.textContent).toBe('加粗中');
    expect(container.textContent).not.toContain('**');

    rerender(<MarkdownContent content={'```mermaid\ngraph TD\n```'} />);
    expect(container.querySelector('.plugento-code-lang')?.textContent).toBe('mermaid');
    expect(container.querySelector('.plugento-code-plain')?.textContent).toContain('graph TD');
  });

  it('转义原始 HTML、拦截危险链接并隐藏外链图片', () => {
    const { container } = render(
      <MarkdownContent
        content={[
          '<script>alert(1)</script>',
          '',
          '<img src=x onerror=alert(1)>',
          '',
          '[危险](javascript:alert(1))',
          '',
          '![外链](https://evil.example/p.png?d=secret)',
          '',
          '![本地](/api/v1/agent-icons/demo.png)',
        ].join('\n')}
      />,
    );
    expect(container.querySelector('script')).toBeNull();
    expect(container.querySelector('img')?.getAttribute('src')).toBe('/api/v1/agent-icons/demo.png');
    expect(container.querySelector('img')?.getAttribute('loading')).toBe('lazy');
    expect(container.querySelector('img')?.getAttribute('referrerpolicy')).toBe('no-referrer');
    expect(container.querySelectorAll('img')).toHaveLength(1);
    expect(container.querySelector('a')).toBeNull();
    expect(container.querySelector('.plugento-md-link-blocked')?.textContent).toBe('危险');
    expect(container.querySelector('.plugento-md-image-blocked')?.textContent).toContain('图片已隐藏：外链');
    expect(container.textContent).toContain('<script>alert(1)</script>');
  });
});

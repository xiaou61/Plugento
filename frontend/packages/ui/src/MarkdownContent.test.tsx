import { fireEvent, render, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MarkdownContent } from './MarkdownContent';

vi.mock('./renderMermaid', () => ({
  renderMermaid: vi.fn(async (code: string) => {
    if (code.includes('BROKEN')) throw new Error('bad diagram');
    return `<svg data-testid="mermaid-svg"><text>${code}</text></svg>`;
  }),
}));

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

  it('流式半截加粗按已写完显示并带尾光标，未知语言回退为纯代码文本', () => {
    const { container, rerender } = render(<MarkdownContent content={'**加粗中'} streaming />);
    expect(container.querySelector('strong')?.textContent).toContain('加粗中');
    expect(container.textContent).not.toContain('**');
    expect(container.querySelector('.xmd-tail')).not.toBeNull();

    rerender(<MarkdownContent content={'**加粗中'} />);
    expect(container.querySelector('.xmd-tail')).toBeNull();

    rerender(<MarkdownContent content={'```unknownlang\nfoo bar\n```'} />);
    expect(container.querySelector('.plugento-code-lang')?.textContent).toBe('unknownlang');
    expect(container.querySelector('.plugento-code-plain')?.textContent).toContain('foo bar');
  });

  it('中文标点紧邻加粗按 CJK 友好规则生效，纯英文行为不变', () => {
    const { container } = render(
      <MarkdownContent content={['**中文（括注）。**后文', '', 'plain **bold** text'].join('\n')} />,
    );
    const strongs = Array.from(container.querySelectorAll('strong')).map((el) => el.textContent);
    expect(strongs).toContain('中文（括注）。');
    expect(strongs).toContain('bold');
  });

  it('公式按需懒加载 KaTeX，货币金额不被识别为公式', async () => {
    const { container } = render(<MarkdownContent content={'质能方程 $E = mc^2$\n\n价格 $5 到 $10'} />);
    await waitFor(() => expect(container.querySelector('.katex')).not.toBeNull(), { timeout: 5000 });
    expect(container.querySelectorAll('.katex')).toHaveLength(1);
    expect(container.textContent).toContain('价格 $5 到 $10');
  });

  it('Mermaid 围栏闭合后才出图，失败回退源码', async () => {
    const open = '```mermaid\ngraph TD;\nA-->B';
    const closed = `${open}\n\`\`\``;
    const { container, rerender } = render(<MarkdownContent content={open} streaming />);
    expect(container.querySelector('.plugento-mermaid')).toBeNull();
    expect(container.querySelector('.plugento-code-block')?.textContent).toContain('graph TD;');
    expect(container.querySelector<HTMLButtonElement>('.plugento-code-copy')?.disabled).toBe(true);

    rerender(<MarkdownContent content={closed} />);
    await waitFor(() => expect(container.querySelector('.plugento-mermaid svg')).not.toBeNull());
    expect(container.querySelector('.plugento-mermaid')?.textContent).toContain('graph TD;');
    expect(container.querySelector<HTMLButtonElement>('.plugento-code-copy')?.disabled).toBe(false);

    rerender(<MarkdownContent content={'```mermaid\nBROKEN\n```'} />);
    await waitFor(() =>
      expect(container.querySelector('.plugento-code-note')?.textContent).toBe('图表渲染失败，显示源码'),
    );
    expect(container.querySelector('.plugento-mermaid')).toBeNull();
    expect(container.querySelector('.plugento-code-plain')?.textContent).toContain('BROKEN');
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

  it('行内引用 [n] 仅对存在的引用序号渲染为可点击按钮', () => {
    const onCitationClick = vi.fn();
    const { container, rerender } = render(
      <MarkdownContent
        content={'结论见 [1]，另见 [2]；[3](https://example.com) 是链接；`[1]` 是行内代码。'}
        citationRanks={[1]}
        onCitationClick={onCitationClick}
      />,
    );
    const buttons = container.querySelectorAll<HTMLButtonElement>('button.plugento-md-cite');
    expect(buttons).toHaveLength(1);
    expect(buttons[0].textContent).toBe('[1]');
    expect(buttons[0].getAttribute('aria-label')).toBe('查看引用 [1]');
    fireEvent.click(buttons[0]);
    expect(onCitationClick).toHaveBeenCalledWith(1);

    const link = container.querySelector('a');
    expect(link?.getAttribute('href')).toBe('https://example.com');
    expect(link?.textContent).toBe('3');
    expect(container.querySelector('code.plugento-md-inline-code')?.textContent).toBe('[1]');
    expect(container.textContent).toContain('[2]');

    rerender(<MarkdownContent content={'结论见 [1]'} />);
    expect(container.querySelector('button.plugento-md-cite')).toBeNull();
    expect(container.textContent).toContain('[1]');
  });
});

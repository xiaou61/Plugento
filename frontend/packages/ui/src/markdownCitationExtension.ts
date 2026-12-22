import type { XMarkdownProps } from '@ant-design/x-markdown';

type MarkdownConfig = NonNullable<XMarkdownProps['config']>;

/**
 * 把行内引用 `[n]`（n 为 1–3 位数字）转成自定义标签 `<cite-ref data-rank="n">`，
 * 由 MarkdownContent 的 cite-ref 组件决定是否渲染为可点击引用（未命中引用序号时显示原文 `[n]`）。
 * 不匹配 Markdown 链接 `[1](...)` 与引用链接 `[1][...]`；代码块/行内代码由 marked 先行消费，不会被改写。
 */
export const CITATION_EXTENSION: MarkdownConfig = {
  extensions: [
    {
      name: 'plugentoCitation',
      level: 'inline',
      start(src: string) {
        const index = src.indexOf('[');
        return index >= 0 ? index : undefined;
      },
      tokenizer(src: string) {
        const match = /^\[(\d{1,3})\](?![([\]])/.exec(src);
        if (!match) return undefined;
        return {
          type: 'plugentoCitation',
          raw: match[0],
          rank: Number(match[1]),
        };
      },
      renderer(token: { rank: number }) {
        return `<cite-ref data-rank="${token.rank}"></cite-ref>`;
      },
    },
  ],
} as unknown as MarkdownConfig;

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { Citation } from './shared/types';

const { markdownProps } = vi.hoisted(() => ({ markdownProps: [] as Array<Record<string, unknown>> }));

vi.mock('@plugento/ui/markdown', async () => {
  const React = await import('react');
  return {
    MarkdownContent: (props: Record<string, unknown>) => {
      markdownProps.push(props);
      const ranks = (props.citationRanks as number[] | undefined) ?? [];
      const onCitationClick = props.onCitationClick as ((rank: number) => void) | undefined;
      return React.createElement(
        'div',
        { 'data-testid': 'md' },
        String(props.content ?? ''),
        ranks.map((rank) =>
          React.createElement(
            'button',
            {
              key: rank,
              type: 'button',
              'data-cite': String(rank),
              onClick: () => onCitationClick?.(rank),
            },
            `[${rank}]`,
          ),
        ),
      );
    },
  };
});

import { TimelineView } from './SessionTimeline';

const citation: Citation = {
  id: 1,
  kbId: 1,
  documentId: 2,
  chunkId: 3,
  rankNo: 1,
  score: 0.9,
  documentName: '制度.pdf',
  anchor: 'p1',
  snippet: '片段',
};

describe('TimelineView', () => {
  it('助手消息把引用序号与回调传给 MarkdownContent，并可切换查看原文/渲染', () => {
    const onOpenCitation = vi.fn();
    const { container } = render(
      <TimelineView
        items={[{ kind: 'assistant', key: 'event-1', eventId: 11, runId: 10, content: '结论见 [1]' }]}
        citationsByRun={{ 10: [citation] }}
        onOpenCitation={onOpenCitation}
      />,
    );
    fireEvent.click(container.querySelector('button[data-cite="1"]') as HTMLButtonElement);
    expect(onOpenCitation).toHaveBeenCalledWith(10, 1);

    const footerChip = screen.getByRole('button', { name: /制度\.pdf/ });
    fireEvent.click(footerChip);
    expect(onOpenCitation).toHaveBeenLastCalledWith(10, 1);

    fireEvent.click(screen.getByRole('button', { name: '查看原文' }));
    expect(container.querySelector('pre.plugento-msg-source')?.textContent).toBe('结论见 [1]');
    fireEvent.click(screen.getByRole('button', { name: '查看渲染' }));
    expect(screen.getByTestId('md')).toBeTruthy();
  });

  it('用户消息保留回退入口，助手消息保留分叉入口', () => {
    const onFork = vi.fn();
    render(
      <TimelineView
        items={[
          { kind: 'user', key: 'event-5', eventId: 5, content: '问题' },
          { kind: 'assistant', key: 'event-6', eventId: 6, runId: 1, content: '回答' },
        ]}
        onRewind={() => undefined}
        onFork={onFork}
      />,
    );
    expect(screen.getByRole('button', { name: '回退到这里' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '从此分叉' }));
    expect(onFork).toHaveBeenCalledWith(6);
  });
});

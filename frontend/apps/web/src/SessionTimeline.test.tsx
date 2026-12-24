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

  it('仅最后一条助手消息可重新生成，反馈按钮支持切换与取消', () => {
    const onRegenerate = vi.fn();
    const onFeedback = vi.fn();
    render(
      <TimelineView
        items={[
          { kind: 'user', key: 'event-1', eventId: 1, content: '第一问' },
          { kind: 'assistant', key: 'event-2', eventId: 2, runId: 10, content: '第一答' },
          { kind: 'user', key: 'event-3', eventId: 3, content: '第二问' },
          { kind: 'assistant', key: 'event-4', eventId: 4, runId: 11, content: '第二答' },
        ]}
        feedbackByRun={{ 11: 'UP' }}
        onFeedback={onFeedback}
        onRegenerate={onRegenerate}
      />,
    );
    expect(screen.getAllByRole('button', { name: '重新生成' })).toHaveLength(1);
    fireEvent.click(screen.getByRole('button', { name: '重新生成' }));
    expect(onRegenerate).toHaveBeenCalledTimes(1);

    const upButtons = screen.getAllByRole('button', { name: '有帮助' });
    expect(upButtons).toHaveLength(2);
    expect(upButtons[1].getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(upButtons[1]);
    expect(onFeedback).toHaveBeenLastCalledWith(11, null);
    fireEvent.click(upButtons[0]);
    expect(onFeedback).toHaveBeenLastCalledWith(10, 'UP');

    const downButtons = screen.getAllByRole('button', { name: '没帮助' });
    fireEvent.click(downButtons[1]);
    expect(onFeedback).toHaveBeenLastCalledWith(11, 'DOWN');
  });

  it('最新一轮没有助手回复时，重新生成挂在最后一条用户消息而不是上一轮助手消息', () => {
    const onRegenerate = vi.fn();
    const { container } = render(
      <TimelineView
        items={[
          { kind: 'user', key: 'event-1', eventId: 1, content: '第一问' },
          { kind: 'assistant', key: 'event-2', eventId: 2, runId: 10, content: '第一答' },
          { kind: 'user', key: 'event-3', eventId: 3, content: '第二问' },
          { kind: 'notice', key: 'event-4', eventId: 4, noticeKind: 'error', message: '运行失败' },
        ]}
        onRegenerate={onRegenerate}
      />,
    );
    expect(screen.getAllByRole('button', { name: '重新生成' })).toHaveLength(1);
    const items = container.querySelectorAll('.plugento-msg-item');
    expect(items[1].querySelector('button')?.textContent).not.toContain('重新生成');
    const userRegenerate = items[2].querySelector<HTMLButtonElement>('button');
    expect(userRegenerate?.textContent).toContain('重新生成');
    fireEvent.click(userRegenerate as HTMLButtonElement);
    expect(onRegenerate).toHaveBeenCalledTimes(1);
  });
});

describe('聊天消息编辑与撤回（rc.3）', () => {
  it('本人聊天消息可编辑并保存新内容', () => {
    const onEditChat = vi.fn();
    render(
      <TimelineView
        items={[{ kind: 'chat', key: 'chat-1', eventId: 5, senderId: 1, senderName: '我', content: '原文' }]}
        currentUserId={1}
        canManageChat={false}
        onEditChat={onEditChat}
        onRecallChat={vi.fn()}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: /编\s*辑/ }));
    const textarea = screen.getByLabelText('编辑消息');
    fireEvent.change(textarea, { target: { value: '新内容' } });
    fireEvent.click(screen.getByRole('button', { name: /保\s*存/ }));
    expect(onEditChat).toHaveBeenCalledWith(5, '新内容');
  });

  it('已撤回消息显示撤回文案且不再出现编辑/撤回操作', () => {
    render(
      <TimelineView
        items={[
          {
            kind: 'chat',
            key: 'chat-2',
            eventId: 6,
            senderId: 1,
            senderName: '我',
            content: '已撤回消息',
            recalled: true,
          },
        ]}
        currentUserId={1}
        canManageChat
        onEditChat={vi.fn()}
        onRecallChat={vi.fn()}
      />,
    );
    expect(screen.getByText('该消息已撤回')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /编\s*辑/ })).toBeNull();
    expect(screen.queryByRole('button', { name: /撤\s*回/ })).toBeNull();
  });

  it('Editor 可撤回他人聊天消息', () => {
    const onRecallChat = vi.fn();
    render(
      <TimelineView
        items={[{ kind: 'chat', key: 'chat-3', eventId: 7, senderId: 2, senderName: '他人', content: '内容' }]}
        currentUserId={1}
        canManageChat
        onEditChat={vi.fn()}
        onRecallChat={onRecallChat}
      />,
    );
    expect(screen.queryByRole('button', { name: /编\s*辑/ })).toBeNull();
    expect(screen.getByRole('button', { name: /撤\s*回/ })).toBeTruthy();
  });
});

import { useState } from 'react';
import type { SessionEvent } from '@plugento/core';
import {
  Alert,
  Bubble,
  Button,
  Card,
  CheckOutlined,
  CopyOutlined,
  Flex,
  Popconfirm,
  Space,
  Tag,
  Typography,
} from '@plugento/ui';
import { MarkdownContent } from '@plugento/ui/markdown';
import type { Citation, PlanEntry } from './shared/types';

function CopyMessageButton({ text }: { text: string }) {
  const [copied, setCopied] = useState(false);

  async function handleCopy() {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      // 剪贴板不可用（非安全上下文等）时不改变按钮状态
    }
  }

  return (
    <Button
      size="small"
      type="link"
      icon={copied ? <CheckOutlined /> : <CopyOutlined />}
      onClick={() => void handleCopy()}
    >
      {copied ? '已复制' : '复制'}
    </Button>
  );
}

export type TimelineItem =
  | { kind: 'user'; key: string; eventId?: number; content: string }
  | {
      kind: 'assistant';
      key: string;
      eventId?: number;
      runId?: number | null;
      content: string;
      partial?: boolean;
    }
  | { kind: 'thought'; key: string; eventId?: number; text: string; live?: boolean }
  | { kind: 'plan'; key: string; eventId?: number; entries: PlanEntry[]; live?: boolean }
  | {
      kind: 'tool';
      key: string;
      eventId?: number;
      stepId: number;
      toolName: string;
      argumentsJson: string;
      status: 'running' | 'done' | 'error';
      output?: string;
      live?: boolean;
    }
  | { kind: 'notice'; key: string; eventId?: number; noticeKind: string; message: string; live?: boolean }
  | { kind: 'boundary'; key: string; eventId?: number; reason: string; summary?: string };

function parsePayload(payload: string): Record<string, unknown> {
  try {
    const parsed: unknown = JSON.parse(payload || '{}');
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

export function buildTimeline(events: SessionEvent[]): TimelineItem[] {
  const items: TimelineItem[] = [];
  const toolIndex = new Map<number, number>();
  for (const event of events) {
    const payload = parsePayload(event.payload);
    switch (event.type) {
      case 'USER_MESSAGE':
        items.push({
          kind: 'user',
          key: `event-${event.id}`,
          eventId: event.id,
          content: String(payload.content ?? ''),
        });
        break;
      case 'ASSISTANT_MESSAGE':
        items.push({
          kind: 'assistant',
          key: `event-${event.id}`,
          eventId: event.id,
          runId: event.runId,
          content: String(payload.content ?? ''),
          partial: Boolean(payload.partial),
        });
        break;
      case 'THOUGHT':
        items.push({
          kind: 'thought',
          key: `event-${event.id}`,
          eventId: event.id,
          text: String(payload.text ?? ''),
        });
        break;
      case 'PLAN': {
        const entries = Array.isArray(payload.entries) ? (payload.entries as PlanEntry[]) : [];
        items.push({ kind: 'plan', key: `event-${event.id}`, eventId: event.id, entries });
        break;
      }
      case 'TOOL_CALL': {
        const stepId = Number(payload.stepId ?? event.id);
        const index = items.length;
        toolIndex.set(stepId, index);
        items.push({
          kind: 'tool',
          key: `tool-${stepId}`,
          eventId: event.id,
          stepId,
          toolName: String(payload.toolName ?? '工具'),
          argumentsJson: String(payload.argumentsJson ?? '{}'),
          status: 'running',
        });
        break;
      }
      case 'TOOL_RESULT': {
        const stepId = Number(payload.stepId ?? -1);
        const index = toolIndex.get(stepId);
        if (index != null) {
          const current = items[index];
          if (current && current.kind === 'tool') {
            items[index] = {
              ...current,
              status: payload.error ? 'error' : 'done',
              output: typeof payload.output === 'string' ? payload.output : undefined,
            };
          }
        }
        break;
      }
      case 'NOTICE':
        items.push({
          kind: 'notice',
          key: `event-${event.id}`,
          eventId: event.id,
          noticeKind: String(payload.kind ?? 'info'),
          message: String(payload.message ?? ''),
        });
        break;
      case 'CONTEXT_BOUNDARY':
        items.push({
          kind: 'boundary',
          key: `event-${event.id}`,
          eventId: event.id,
          reason: String(payload.reason ?? 'clear'),
          summary: typeof payload.summary === 'string' ? payload.summary : undefined,
        });
        break;
      default:
        break;
    }
  }
  return items;
}

export function queuedEvents(events: SessionEvent[]): { eventId: number; runId: number | null; content: string }[] {
  return events
    .filter((event) => event.type === 'QUEUED_MESSAGE')
    .map((event) => ({
      eventId: event.id,
      runId: event.runId,
      content: String(parsePayload(event.payload).content ?? ''),
    }));
}

function noticeType(kind: string): 'success' | 'info' | 'warning' | 'error' {
  if (kind === 'error') return 'error';
  if (kind === 'cancelled' || kind === 'interrupted') return 'warning';
  if (kind === 'resume') return 'success';
  return 'info';
}

function planSymbol(status?: string): string {
  if (status === 'completed') return '✓';
  if (status === 'in_progress') return '●';
  return '○';
}

export type TimelineViewProps = {
  items: TimelineItem[];
  onRewind?: (eventId: number) => void;
  onFork?: (eventId: number) => void;
  actionsDisabled?: boolean;
  citationsByRun?: Record<number, Citation[]>;
  onOpenCitation?: (runId: number, rank?: number) => void;
};

export function TimelineView({
  items,
  onRewind,
  onFork,
  actionsDisabled,
  citationsByRun,
  onOpenCitation,
}: TimelineViewProps) {
  return (
    <Flex vertical gap={12}>
      {items.map((item) => {
        switch (item.kind) {
          case 'user':
            return (
              <div key={item.key} className="plugento-msg-item">
                <Bubble placement="end" content={item.content} variant="filled" shape="corner" />
                {item.eventId != null && onRewind && (
                  <div className="plugento-msg-actions">
                    <Popconfirm
                      title="确认回退到这条消息？其后的消息和工具记录会被删除"
                      onConfirm={() => onRewind(item.eventId as number)}
                      disabled={actionsDisabled}
                    >
                      <Button size="small" type="link" disabled={actionsDisabled}>
                        回退到这里
                      </Button>
                    </Popconfirm>
                  </div>
                )}
              </div>
            );
          case 'assistant': {
            const runId = item.runId;
            const runCitations = runId != null && citationsByRun ? citationsByRun[runId] : undefined;
            const streaming = item.key === 'live-assistant';
            return (
              <div key={item.key} className="plugento-msg-item">
                <Space size={6} align="start">
                  <Bubble
                    placement="start"
                    content={<MarkdownContent content={item.content} streaming={streaming} />}
                    variant="outlined"
                    shape="corner"
                    streaming={streaming}
                  />
                  {item.partial && <Tag color="warning">已中断</Tag>}
                </Space>
                {runCitations && runCitations.length > 0 && onOpenCitation && (
                  <Flex wrap gap={4} align="center" style={{ marginTop: 4, paddingLeft: 4 }}>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      引用：
                    </Typography.Text>
                    {runCitations.map((citation) => (
                      <Button
                        key={citation.id}
                        size="small"
                        type="link"
                        style={{ padding: 0, height: 'auto', fontSize: 12 }}
                        onClick={() => onOpenCitation(runId as number, citation.rankNo)}
                      >
                        [{citation.rankNo}] {citation.documentName}
                        {citation.anchor ? ` · ${citation.anchor}` : ''}
                      </Button>
                    ))}
                  </Flex>
                )}
                {!streaming && (
                  <div className="plugento-msg-actions">
                    <CopyMessageButton text={item.content} />
                    {item.eventId != null && onFork && (
                      <Button
                        size="small"
                        type="link"
                        disabled={actionsDisabled}
                        onClick={() => onFork(item.eventId as number)}
                      >
                        从此分叉
                      </Button>
                    )}
                  </div>
                )}
              </div>
            );
          }
          case 'thought':
            return (
              <details key={item.key} className="plugento-thought" open={item.live}>
                <summary>{item.live ? '正在思考…' : '思考过程'}</summary>
                <div className="plugento-thought-body">{item.text}</div>
              </details>
            );
          case 'plan':
            return (
              <Card key={item.key} size="small" className="plugento-plan-card" title="计划">
                <Flex vertical gap={4}>
                  {item.entries.map((entry, index) => (
                    <Typography.Text key={`${item.key}-${index}`} style={{ fontSize: 13 }}>
                      {planSymbol(entry.status)} {entry.content}
                    </Typography.Text>
                  ))}
                </Flex>
              </Card>
            );
          case 'tool':
            return (
              <Card
                key={item.key}
                size="small"
                className="plugento-tool-card"
                title={
                  <Space size={6}>
                    <Tag color={item.status === 'error' ? 'red' : item.status === 'running' ? 'blue' : 'green'}>
                      {item.status === 'running' ? '执行中' : item.status === 'error' ? '失败' : '完成'}
                    </Tag>
                    <Typography.Text strong style={{ fontSize: 13 }}>
                      {item.toolName}
                    </Typography.Text>
                  </Space>
                }
              >
                {item.argumentsJson && item.argumentsJson !== '{}' && (
                  <details>
                    <summary className="plugento-detail-summary">参数</summary>
                    <pre className="plugento-tool-args">{item.argumentsJson}</pre>
                  </details>
                )}
                {item.output && (
                  <details>
                    <summary className="plugento-detail-summary">结果</summary>
                    <pre className="plugento-tool-args">{item.output}</pre>
                  </details>
                )}
              </Card>
            );
          case 'notice':
            return <Alert key={item.key} type={noticeType(item.noticeKind)} showIcon message={item.message} />;
          case 'boundary':
            return (
              <div key={item.key} className="plugento-boundary">
                <div className="plugento-boundary-line">
                  <Tag color="blue">{item.reason === 'compact' ? '上下文已压缩' : '上下文已清空'}</Tag>
                </div>
                {item.summary && (
                  <Card size="small" title="此前对话摘要">
                    <Typography.Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap' }}>
                      {item.summary}
                    </Typography.Paragraph>
                  </Card>
                )}
              </div>
            );
          default:
            return null;
        }
      })}
    </Flex>
  );
}

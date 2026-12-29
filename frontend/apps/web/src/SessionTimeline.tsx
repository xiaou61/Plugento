import { Suspense, lazy, memo, useMemo, useRef, useState } from 'react';
import type { SessionEvent } from '@plugento/core';
import {
  Alert,
  Avatar,
  Bubble,
  Button,
  Card,
  CheckOutlined,
  CopyOutlined,
  DislikeOutlined,
  Flex,
  Input,
  LikeOutlined,
  Popconfirm,
  Space,
  Tag,
  Tooltip,
  Typography,
} from '@plugento/ui';
import { MarkdownContent } from '@plugento/ui/markdown';
import { ExtensionSlot } from '@plugento/plugin-ui';
import { summarizeToolCall, toolDisplayTitle, type WorkMode } from './shared/workMode';
import type { Citation, PlanEntry } from './shared/types';

const ClarifyCard = lazy(() => import('./features/chat/ClarifyCard'));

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
  | { kind: 'user'; key: string; eventId?: number; content: string; senderName?: string }
  | {
      kind: 'chat';
      key: string;
      eventId?: number;
      senderId?: number | null;
      senderName: string;
      content: string;
      editedAt?: string;
      recalled?: boolean;
    }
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

type UserItem = Extract<TimelineItem, { kind: 'user' }>;
type ChatItem = Extract<TimelineItem, { kind: 'chat' }>;
type AssistantItem = Extract<TimelineItem, { kind: 'assistant' }>;
type ThoughtItem = Extract<TimelineItem, { kind: 'thought' }>;
type PlanItem = Extract<TimelineItem, { kind: 'plan' }>;
type ToolItem = Extract<TimelineItem, { kind: 'tool' }>;
type NoticeItem = Extract<TimelineItem, { kind: 'notice' }>;
type BoundaryItem = Extract<TimelineItem, { kind: 'boundary' }>;

type RowHandlers = {
  rewind: (eventId: number) => void;
  fork: (eventId: number) => void;
  openCitation: (runId: number, rank?: number) => void;
  feedback: (runId: number, rating: 'UP' | 'DOWN' | null) => void;
  regenerate: () => void;
  editChat: (eventId: number, content: string) => void;
  recallChat: (eventId: number) => void;
  clarifyAnswer: (text: string) => void;
};

type RowCommon = {
  actionsDisabled?: boolean;
  canRewind: boolean;
  canFork: boolean;
  canCite: boolean;
  canFeedback: boolean;
  canRegenerate: boolean;
  canManageChat: boolean;
  handlers: RowHandlers;
};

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
  const toolIndex = new Map<string, number>();
  for (const event of events) {
    const payload = parsePayload(event.payload);
    switch (event.type) {
      case 'USER_MESSAGE':
        items.push({
          kind: 'user',
          key: `event-${event.id}`,
          eventId: event.id,
          content: String(payload.content ?? ''),
          senderName: typeof payload.senderName === 'string' ? payload.senderName : undefined,
        });
        break;
      case 'CHAT_MESSAGE':
        items.push({
          kind: 'chat',
          key: `event-${event.id}`,
          eventId: event.id,
          senderId: typeof payload.senderId === 'number' ? payload.senderId : null,
          senderName: typeof payload.senderName === 'string' && payload.senderName ? payload.senderName : '成员',
          content: String(payload.content ?? ''),
          editedAt: typeof payload.editedAt === 'string' ? payload.editedAt : undefined,
          recalled: Boolean(payload.recalled),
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
        const toolKey = `${event.runId ?? 'none'}:${stepId}`;
        toolIndex.set(toolKey, index);
        items.push({
          kind: 'tool',
          key: `tool-${toolKey}`,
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
        const index = toolIndex.get(`${event.runId ?? 'none'}:${stepId}`);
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
  if (kind === 'resume' || kind === 'branch-merged') return 'success';
  return 'info';
}

function planSymbol(status?: string): string {
  if (status === 'completed') return '✓';
  if (status === 'in_progress') return '●';
  return '○';
}

const UserRow = memo(function UserRow({
  item,
  common,
  isUnansweredLastUser,
}: {
  item: UserItem;
  common: RowCommon;
  isUnansweredLastUser?: boolean;
}) {
  const showRewind = item.eventId != null && common.canRewind;
  const showRegenerate = Boolean(isUnansweredLastUser) && common.canRegenerate;
  return (
    <div className="plugento-msg-item">
      {item.senderName && <div className="plugento-msg-sender">{item.senderName}</div>}
      <Bubble placement="end" content={item.content} variant="filled" shape="corner" />
      {(showRewind || showRegenerate) && (
        <div className="plugento-msg-actions">
          {showRegenerate && (
            <Button
              size="small"
              type="link"
              disabled={common.actionsDisabled}
              onClick={() => common.handlers.regenerate()}
            >
              重新生成
            </Button>
          )}
          {showRewind && (
            <Popconfirm
              title="确认回退到这条消息？其后的消息和工具记录会被删除"
              onConfirm={() => common.handlers.rewind(item.eventId as number)}
              disabled={common.actionsDisabled}
            >
              <Button size="small" type="link" disabled={common.actionsDisabled}>
                回退到这里
              </Button>
            </Popconfirm>
          )}
        </div>
      )}
    </div>
  );
});

const MENTION_PATTERN = /(@[^\s@，。,.!?！？:：;；]+)/g;

function renderMentionText(text: string) {
  return text.split(MENTION_PATTERN).map((part, index) =>
    part.startsWith('@') && part.length > 1 ? (
      <span key={index} className="plugento-mention">
        {part}
      </span>
    ) : (
      <span key={index}>{part}</span>
    ),
  );
}

const ChatRow = memo(function ChatRow({
  item,
  currentUserId,
  common,
  canManageChat,
}: {
  item: ChatItem;
  currentUserId?: number | null;
  common: RowCommon;
  canManageChat: boolean;
}) {
  const mine = currentUserId != null && item.senderId === currentUserId;
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(item.content);
  const recalled = Boolean(item.recalled);
  const canEdit = !recalled && mine && !common.actionsDisabled;
  const canRecall = !recalled && !common.actionsDisabled && (mine || canManageChat);
  return (
    <div className={`plugento-chat-row${mine ? ' is-mine' : ''}${recalled ? ' is-recalled' : ''}`}>
      <div className="plugento-chat-meta">
        <Avatar size={20}>{item.senderName.slice(0, 1)}</Avatar>
        <Typography.Text strong style={{ fontSize: 'var(--pl-font-sm)' }}>
          {item.senderName}
        </Typography.Text>
        <Tag className="plugento-chat-badge">聊天</Tag>
        {item.editedAt && !recalled && <Tag>已编辑</Tag>}
      </div>
      {editing ? (
        <Flex vertical gap="var(--pl-space-4)" style={{ minWidth: 260 }}>
          <Input.TextArea
            size="small"
            autoSize={{ minRows: 1, maxRows: 4 }}
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
            aria-label="编辑消息"
          />
          <Space size={4}>
            <Button
              size="small"
              type="primary"
              disabled={!draft.trim()}
              onClick={() => {
                if (item.eventId != null) common.handlers.editChat(item.eventId, draft.trim());
                setEditing(false);
              }}
            >
              保存
            </Button>
            <Button
              size="small"
              onClick={() => {
                setEditing(false);
                setDraft(item.content);
              }}
            >
              取消
            </Button>
          </Space>
        </Flex>
      ) : (
        <div className="plugento-chat-bubble">{recalled ? '该消息已撤回' : renderMentionText(item.content)}</div>
      )}
      {!recalled && !editing && item.eventId != null && (canEdit || canRecall) && (
        <div className="plugento-msg-actions">
          {canEdit && (
            <Button
              size="small"
              type="link"
              onClick={() => {
                setDraft(item.content);
                setEditing(true);
              }}
            >
              编辑
            </Button>
          )}
          {canRecall && (
            <Popconfirm
              title="确认撤回这条消息？"
              onConfirm={() => common.handlers.recallChat(item.eventId as number)}
              disabled={common.actionsDisabled}
            >
              <Button size="small" type="link" danger disabled={common.actionsDisabled}>
                撤回
              </Button>
            </Popconfirm>
          )}
        </div>
      )}
      {!recalled && !editing && (
        <div className="plugento-msg-actions">
          <ExtensionSlot slot="message.action" content={item.content} eventId={item.eventId} mine={mine} />
        </div>
      )}
    </div>
  );
});

const AssistantRow = memo(function AssistantRow({
  item,
  common,
  citations,
  feedback,
  isLastAssistant,
}: {
  item: AssistantItem;
  common: RowCommon;
  citations?: Citation[];
  feedback?: 'UP' | 'DOWN';
  isLastAssistant?: boolean;
}) {
  const [showSource, setShowSource] = useState(false);
  const runId = item.runId;
  const streaming = item.key === 'live-assistant';
  const citationRanks = useMemo(() => citations?.map((citation) => citation.rankNo), [citations]);
  const openCitation = useMemo(() => {
    if (!common.canCite || runId == null) return undefined;
    return (rank: number) => common.handlers.openCitation(runId, rank);
  }, [common, runId]);

  return (
    <div className="plugento-msg-item">
      <Space size={6} align="start">
        {showSource && !streaming ? (
          <pre className="plugento-msg-source">{item.content}</pre>
        ) : (
          <Bubble
            placement="start"
            content={
              <MarkdownContent
                content={item.content}
                streaming={streaming}
                citationRanks={citationRanks}
                onCitationClick={openCitation}
              />
            }
            variant="outlined"
            shape="corner"
            streaming={streaming}
          />
        )}
        {item.partial && <Tag color="warning">已中断</Tag>}
      </Space>
      {citations && citations.length > 0 && common.canCite && (
        <Flex
          wrap
          gap="var(--pl-space-4)"
          align="center"
          style={{ marginTop: 'var(--pl-space-4)', paddingLeft: 'var(--pl-space-4)' }}
        >
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            引用：
          </Typography.Text>
          {citations.map((citation) => (
            <Button
              key={citation.id}
              size="small"
              type="link"
              style={{ padding: 0, height: 'auto', fontSize: 'var(--pl-font-sm)' }}
              onClick={() => common.handlers.openCitation(runId as number, citation.rankNo)}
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
          <Button size="small" type="link" aria-pressed={showSource} onClick={() => setShowSource((value) => !value)}>
            {showSource ? '查看渲染' : '查看原文'}
          </Button>
          {item.runId != null && common.canFeedback && (
            <>
              <Tooltip title="有帮助">
                <Button
                  size="small"
                  type="text"
                  aria-label="有帮助"
                  aria-pressed={feedback === 'UP'}
                  icon={<LikeOutlined />}
                  onClick={() => common.handlers.feedback(item.runId as number, feedback === 'UP' ? null : 'UP')}
                />
              </Tooltip>
              <Tooltip title="没帮助">
                <Button
                  size="small"
                  type="text"
                  aria-label="没帮助"
                  aria-pressed={feedback === 'DOWN'}
                  icon={<DislikeOutlined />}
                  onClick={() => common.handlers.feedback(item.runId as number, feedback === 'DOWN' ? null : 'DOWN')}
                />
              </Tooltip>
            </>
          )}
          {isLastAssistant && common.canRegenerate && (
            <Button
              size="small"
              type="link"
              disabled={common.actionsDisabled}
              onClick={() => common.handlers.regenerate()}
            >
              重新生成
            </Button>
          )}
          {item.eventId != null && common.canFork && (
            <Button
              size="small"
              type="link"
              disabled={common.actionsDisabled}
              onClick={() => common.handlers.fork(item.eventId as number)}
            >
              从此创建分支
            </Button>
          )}
        </div>
      )}
    </div>
  );
});

const ThoughtRow = memo(function ThoughtRow({ item }: { item: ThoughtItem }) {
  return (
    <details className="plugento-thought" open={item.live}>
      <summary>{item.live ? '正在思考…' : '思考过程'}</summary>
      <div className="plugento-thought-body">{item.text}</div>
    </details>
  );
});

const PlanRow = memo(function PlanRow({ item }: { item: PlanItem }) {
  return (
    <Card size="small" className="plugento-plan-card" title="计划">
      <Flex vertical gap="var(--pl-space-4)">
        {item.entries.map((entry, index) => (
          <Typography.Text key={`${item.key}-${index}`} style={{ fontSize: 'var(--pl-font-md)' }}>
            {planSymbol(entry.status)} {entry.content}
          </Typography.Text>
        ))}
      </Flex>
    </Card>
  );
});

const ToolRow = memo(function ToolRow({ item, workMode }: { item: ToolItem; workMode: WorkMode }) {
  return (
    <Card
      size="small"
      className="plugento-tool-card"
      title={
        <Space size={6}>
          <Tag color={item.status === 'error' ? 'red' : item.status === 'running' ? 'blue' : 'green'}>
            {item.status === 'running' ? '执行中' : item.status === 'error' ? '失败' : '完成'}
          </Tag>
          <Typography.Text strong style={{ fontSize: 'var(--pl-font-md)' }}>
            {workMode === 'office' ? toolDisplayTitle(item.toolName) : item.toolName}
          </Typography.Text>
        </Space>
      }
    >
      {workMode === 'office' ? (
        <Typography.Text type="secondary" className="plugento-tool-summary">
          数据改动：{summarizeToolCall(item.toolName, item.argumentsJson)}
        </Typography.Text>
      ) : (
        item.argumentsJson &&
        item.argumentsJson !== '{}' && (
          <details>
            <summary className="plugento-detail-summary">参数</summary>
            <pre className="plugento-tool-args">{item.argumentsJson}</pre>
          </details>
        )
      )}
      {item.output && (
        <details>
          <summary className="plugento-detail-summary">结果</summary>
          <pre className="plugento-tool-args">{item.output}</pre>
        </details>
      )}
    </Card>
  );
});

const NoticeRow = memo(function NoticeRow({ item }: { item: NoticeItem }) {
  return <Alert type={noticeType(item.noticeKind)} showIcon message={item.message} />;
});

const BoundaryRow = memo(function BoundaryRow({ item }: { item: BoundaryItem }) {
  return (
    <div className="plugento-boundary">
      <div className="plugento-boundary-line">
        <Tag color="blue">{item.reason === 'compact' ? '上下文已压缩' : '上下文已清空'}</Tag>
      </div>
      {item.summary && (
        <Card size="small" title="此前对话摘要">
          <Typography.Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{item.summary}</Typography.Paragraph>
        </Card>
      )}
    </div>
  );
});

export type TimelineViewProps = {
  items: TimelineItem[];
  onRewind?: (eventId: number) => void;
  onFork?: (eventId: number) => void;
  actionsDisabled?: boolean;
  citationsByRun?: Record<number, Citation[]>;
  onOpenCitation?: (runId: number, rank?: number) => void;
  feedbackByRun?: Record<number, 'UP' | 'DOWN'>;
  onFeedback?: (runId: number, rating: 'UP' | 'DOWN' | null) => void;
  onRegenerate?: () => void;
  onEditChat?: (eventId: number, content: string) => void;
  onRecallChat?: (eventId: number) => void;
  /** 回答 ask_user_question 澄清卡片：以回答文字作为下一条用户消息发送 */
  onClarifyAnswer?: (text: string) => void;
  canManageChat?: boolean;
  workMode?: WorkMode;
  currentUserId?: number | null;
};

export function TimelineView({
  items,
  onRewind,
  onFork,
  actionsDisabled,
  citationsByRun,
  onOpenCitation,
  feedbackByRun,
  onFeedback,
  onRegenerate,
  onEditChat,
  onRecallChat,
  onClarifyAnswer,
  canManageChat = false,
  workMode = 'office',
  currentUserId,
}: TimelineViewProps) {
  // 回调经 ref 读取最新值，行组件的 props 才能保持稳定（长会话流式时历史行不重渲染）
  const liveHandlers = useRef({
    onRewind,
    onFork,
    onOpenCitation,
    onFeedback,
    onRegenerate,
    onEditChat,
    onRecallChat,
    onClarifyAnswer,
  });
  liveHandlers.current = {
    onRewind,
    onFork,
    onOpenCitation,
    onFeedback,
    onRegenerate,
    onEditChat,
    onRecallChat,
    onClarifyAnswer,
  };
  const handlers = useMemo<RowHandlers>(
    () => ({
      rewind: (eventId) => liveHandlers.current.onRewind?.(eventId),
      fork: (eventId) => liveHandlers.current.onFork?.(eventId),
      openCitation: (runId, rank) => liveHandlers.current.onOpenCitation?.(runId, rank),
      feedback: (runId, rating) => liveHandlers.current.onFeedback?.(runId, rating),
      regenerate: () => liveHandlers.current.onRegenerate?.(),
      editChat: (eventId, content) => liveHandlers.current.onEditChat?.(eventId, content),
      recallChat: (eventId) => liveHandlers.current.onRecallChat?.(eventId),
      clarifyAnswer: (text) => liveHandlers.current.onClarifyAnswer?.(text),
    }),
    [],
  );
  const canRewind = Boolean(onRewind);
  const canFork = Boolean(onFork);
  const canCite = Boolean(onOpenCitation);
  const canFeedback = Boolean(onFeedback);
  const canRegenerate = Boolean(onRegenerate);
  const canAnswerClarify = Boolean(onClarifyAnswer) && !actionsDisabled;
  const common = useMemo<RowCommon>(
    () => ({
      actionsDisabled,
      canRewind,
      canFork,
      canCite,
      canFeedback,
      canRegenerate,
      canManageChat,
      handlers,
    }),
    [actionsDisabled, canRewind, canFork, canCite, canFeedback, canRegenerate, canManageChat, handlers],
  );
  // 重新生成只针对最后一条用户提问：仅当最后一条助手消息位于最后一条用户消息之后才挂在助手消息上；
  // 最新一轮没有助手回复（如失败且无部分回答）时，挂在最后一条用户消息上，避免误挂到上一轮助手消息
  let lastAssistantKey: string | null = null;
  let lastAssistantIndex = -1;
  let lastUserKey: string | null = null;
  let lastUserIndex = -1;
  for (let index = items.length - 1; index >= 0; index -= 1) {
    const entry = items[index];
    if (lastAssistantIndex < 0 && entry.kind === 'assistant') {
      lastAssistantIndex = index;
      lastAssistantKey = entry.key;
    }
    if (lastUserIndex < 0 && entry.kind === 'user') {
      lastUserIndex = index;
      lastUserKey = entry.key;
    }
    if (lastAssistantIndex >= 0 && lastUserIndex >= 0) {
      break;
    }
  }
  const unansweredLastUser = lastUserIndex > lastAssistantIndex;

  return (
    <Flex vertical gap="var(--pl-space-12)">
      {items.map((item, index) => {
        let row: React.ReactNode;
        switch (item.kind) {
          case 'user':
            row = (
              <UserRow
                item={item}
                common={common}
                isUnansweredLastUser={unansweredLastUser && item.key === lastUserKey}
              />
            );
            break;
          case 'chat':
            row = <ChatRow item={item} currentUserId={currentUserId} common={common} canManageChat={canManageChat} />;
            break;
          case 'assistant': {
            const citations = item.runId != null && citationsByRun ? citationsByRun[item.runId] : undefined;
            const feedback = item.runId != null && feedbackByRun ? feedbackByRun[item.runId] : undefined;
            row = (
              <AssistantRow
                item={item}
                common={common}
                citations={citations}
                feedback={feedback}
                isLastAssistant={!unansweredLastUser && item.key === lastAssistantKey}
              />
            );
            break;
          }
          case 'thought':
            row = <ThoughtRow item={item} />;
            break;
          case 'plan':
            row = <PlanRow item={item} />;
            break;
          case 'tool': {
            const fallback = <ToolRow item={item} workMode={workMode} />;
            row =
              item.toolName === 'ask_user_question' && item.status !== 'error' ? (
                <Suspense fallback={fallback}>
                  <ClarifyCard
                    cardKey={item.key}
                    argumentsJson={item.argumentsJson}
                    interactive={canAnswerClarify && index > lastUserIndex}
                    onAnswer={common.handlers.clarifyAnswer}
                    fallback={fallback}
                  />
                </Suspense>
              ) : (
                fallback
              );
            break;
          }
          case 'notice':
            row = <NoticeRow item={item} />;
            break;
          case 'boundary':
            row = <BoundaryRow item={item} />;
            break;
          default:
            row = null;
        }
        return (
          <div key={item.key} className="plugento-timeline-row">
            {row}
          </div>
        );
      })}
    </Flex>
  );
}

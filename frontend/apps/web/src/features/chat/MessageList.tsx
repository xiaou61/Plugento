import { useEffect, useMemo, useRef, useState } from 'react';
import type { Agent, Message, SessionEvent } from '@plugento/core';
import {
  Alert,
  Button,
  Card,
  CheckOutlined,
  ExclamationCircleOutlined,
  Flex,
  Space,
  Typography,
  theme,
} from '@plugento/ui';
import { AnimatedAgentAvatar } from '@plugento/ui/avatar';
import { TimelineView, buildTimeline, type TimelineItem } from '../../SessionTimeline';
import type { Citation, PendingConfirmation, PlanEntry, SessionSummaryView, ToolCard } from '../../shared/types';
import { summarizeToolCall, toolDisplayTitle, type WorkMode } from '../../shared/workMode';
import { SessionSummaryCard } from '../summary/SessionSummaryCard';
import './chat.css';

const LIVE_OVERLAY_TYPES = new Set(['THOUGHT', 'PLAN', 'TOOL_CALL', 'TOOL_RESULT', 'NOTICE', 'ASSISTANT_MESSAGE']);

// 空态开场提示（ADR-0059）：点击只填入输入框，不自动发送
const STARTER_PROMPTS = [
  { key: 'excel', label: '分析 Excel 并生成图表' },
  { key: 'meeting', label: '把会议纪要整理成待办' },
  { key: 'weekly', label: '起草周报并汇总进展' },
  { key: 'contract', label: '审查合同条款并标出风险' },
];

/** 按次授权提案的委托链文本：人 → 会话 → Agent → 工具。 */
function delegationChainLabel(json?: string): string {
  if (!json) return '';
  try {
    const parsed = JSON.parse(json) as {
      human?: { userId?: number };
      session?: { sessionId?: number };
      agent?: { agentProfileId?: number };
      tool?: { name?: string };
    };
    const human = parsed.human?.userId ?? '-';
    const session = parsed.session?.sessionId ?? '-';
    const agent = parsed.agent?.agentProfileId ?? '-';
    const tool = parsed.tool?.name ?? '-';
    return `人 #${human} → 会话 #${session} → Agent #${agent} → 工具 ${tool}`;
  } catch {
    return '';
  }
}

function legacyEvents(messages: Message[]): SessionEvent[] {
  return messages.map((message, index) => ({
    id: -(index + 1),
    runId: message.runId,
    seq: 0,
    type: message.role === 'USER' ? 'USER_MESSAGE' : 'ASSISTANT_MESSAGE',
    payload: JSON.stringify({ content: message.content, messageId: message.id }),
    createdAt: message.createdAt,
  }));
}

export function MessageList({
  messages,
  events,
  citationsByRun,
  onOpenCitation,
  toolCards,
  pendingConfirmation,
  onConfirm,
  canConfirmRun,
  streamingText,
  thoughtText,
  planEntries,
  liveNotices,
  liveRunId,
  error,
  knowledgeEnabled,
  summary,
  summaryRefreshing,
  onRefreshSummary,
  currentAgentIsExternal,
  workMode = 'office',
  actionsDisabled,
  onRewind,
  onFork,
  feedbackByRun,
  onFeedback,
  onRegenerate,
  onEditChat,
  onRecallChat,
  onClarifyAnswer,
  canManageChat,
  currentUserId,
  currentAgent,
  onPickPrompt,
}: {
  messages: Message[];
  events: SessionEvent[];
  citationsByRun: Record<number, Citation[]>;
  onOpenCitation: (runId: number, rank?: number) => void;
  toolCards: ToolCard[];
  pendingConfirmation: PendingConfirmation | null;
  onConfirm: (approve: boolean) => void;
  /** 当前用户能否答复该 Run 的确认（发起人 Participant 或 Editor+） */
  canConfirmRun?: (runId: number) => boolean;
  streamingText: string;
  thoughtText: string;
  planEntries: PlanEntry[];
  liveNotices: { kind: string; message: string }[];
  liveRunId: number | null;
  error: string;
  knowledgeEnabled: boolean;
  summary: SessionSummaryView | null;
  summaryRefreshing: boolean;
  onRefreshSummary: () => void;
  currentAgentIsExternal: boolean;
  workMode?: WorkMode;
  actionsDisabled?: boolean;
  onRewind?: (eventId: number) => void;
  onFork?: (eventId: number) => void;
  feedbackByRun: Record<number, 'UP' | 'DOWN'>;
  onFeedback?: (runId: number, rating: 'UP' | 'DOWN' | null) => void;
  onRegenerate?: () => void;
  onEditChat?: (eventId: number, content: string) => void;
  onRecallChat?: (eventId: number) => void;
  /** 回答 ask_user_question 澄清卡片：把回答文字作为下一条用户消息发送 */
  onClarifyAnswer?: (text: string) => void;
  /** Editor+ 可撤回他人聊天消息 */
  canManageChat?: boolean;
  /** 当前登录用户（聊天消息左右/头像样式与发送人标识用） */
  currentUserId?: number | null;
  /** 当前 Agent（空态展示动效头像） */
  currentAgent?: Agent;
  /** 点击空态开场提示：把提示文字填入输入框 */
  onPickPrompt?: (text: string) => void;
}) {
  const { token: antdToken } = theme.useToken();
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const [atBottom, setAtBottom] = useState(true);
  const atBottomRef = useRef(true);

  useEffect(() => {
    // 空会话/切换会话：回到顶部并恢复贴底跟随
    if (messages.length === 0 && events.length === 0) {
      atBottomRef.current = true;
      setAtBottom(true);
      if (scrollRef.current) scrollRef.current.scrollTop = 0;
      return;
    }
    if (!atBottomRef.current) return;
    const el = scrollRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [messages, events, streamingText, thoughtText, planEntries, toolCards, pendingConfirmation]);

  function handleScroll() {
    const el = scrollRef.current;
    if (!el) return;
    const next = el.scrollHeight - el.scrollTop - el.clientHeight <= 48;
    atBottomRef.current = next;
    setAtBottom(next);
  }

  function scrollToBottom() {
    const el = scrollRef.current;
    if (!el) return;
    el.scrollTop = el.scrollHeight;
    atBottomRef.current = true;
    setAtBottom(true);
  }

  // 历史时间线只随事件/消息变化重建；流式增量不重复解析历史事件（长会话下保持行引用稳定）
  const timelineItems = useMemo(() => {
    const visibleEvents = events.filter(
      (event) => !(liveRunId != null && event.runId === liveRunId && LIVE_OVERLAY_TYPES.has(event.type)),
    );
    return buildTimeline(visibleEvents.length > 0 ? visibleEvents : legacyEvents(messages));
  }, [events, messages, liveRunId]);
  const liveItems: TimelineItem[] = [];
  if (liveRunId != null) {
    if (thoughtText) {
      liveItems.push({ kind: 'thought', key: 'live-thought', text: thoughtText, live: true });
    }
    if (planEntries.length > 0) {
      liveItems.push({ kind: 'plan', key: 'live-plan', entries: planEntries, live: true });
    }
    for (const card of toolCards) {
      liveItems.push({
        kind: 'tool',
        key: `live-tool-${card.stepId}`,
        stepId: card.stepId,
        toolName: card.toolName,
        argumentsJson: card.argumentsJson,
        status: card.status,
        output: card.output,
        live: true,
      });
    }
    for (let i = 0; i < liveNotices.length; i += 1) {
      liveItems.push({
        kind: 'notice',
        key: `live-notice-${i}`,
        noticeKind: liveNotices[i].kind,
        message: liveNotices[i].message,
        live: true,
      });
    }
    if (streamingText) {
      liveItems.push({ kind: 'assistant', key: 'live-assistant', content: streamingText });
    }
  }
  const allItems = [...timelineItems, ...liveItems];

  const confirmationRequiredApprovals = pendingConfirmation?.requiredApprovals ?? 1;
  const confirmationIsDual = confirmationRequiredApprovals > 1;
  const confirmationFirstApprover = pendingConfirmation?.firstApproverUserId ?? null;
  const confirmationSelfApproved =
    confirmationFirstApprover != null && currentUserId != null && confirmationFirstApprover === currentUserId;

  return (
    <div className="plugento-messages-shell">
      <div className="plugento-messages" ref={scrollRef} onScroll={handleScroll}>
        {knowledgeEnabled && (
          <SessionSummaryCard summary={summary} refreshing={summaryRefreshing} onRefresh={onRefreshSummary} />
        )}
        {allItems.length === 0 && !pendingConfirmation ? (
          <Flex align="center" justify="center" style={{ height: '100%' }}>
            <div className="plugento-welcome">
              <span className="plugento-welcome-avatar" aria-hidden="true">
                <AnimatedAgentAvatar
                  icon={currentAgent?.icon ?? '🤖'}
                  avatar={currentAgent?.avatar}
                  size={44}
                  state="idle"
                />
              </span>
              <h1>开始一次 Agent 任务</h1>
              <p>
                {currentAgentIsExternal
                  ? '输入任务描述，外部 Agent 会在独立沙箱中执行并流式返回结果。'
                  : '上传 Excel 等文件，选择技能后用一句话描述任务；Plugento 会调用插件工具，并在写入前请你确认。'}
              </p>
              {onPickPrompt && (
                <div className="plugento-welcome-prompts">
                  {STARTER_PROMPTS.map((item) => (
                    <button
                      key={item.key}
                      type="button"
                      className="plugento-welcome-prompt"
                      onClick={() => onPickPrompt(item.label)}
                    >
                      {item.label}
                    </button>
                  ))}
                </div>
              )}
            </div>
          </Flex>
        ) : (
          <Flex vertical gap="var(--pl-space-12)">
            <TimelineView
              items={allItems}
              actionsDisabled={actionsDisabled}
              onRewind={onRewind}
              onFork={onFork}
              citationsByRun={citationsByRun}
              onOpenCitation={onOpenCitation}
              feedbackByRun={feedbackByRun}
              onFeedback={onFeedback}
              onRegenerate={onRegenerate}
              onEditChat={onEditChat}
              onRecallChat={onRecallChat}
              onClarifyAnswer={onClarifyAnswer}
              canManageChat={canManageChat}
              workMode={workMode}
              currentUserId={currentUserId}
            />
            {pendingConfirmation && (
              <Card
                size="small"
                className="plugento-confirm-card"
                title={
                  <Space>
                    <ExclamationCircleOutlined style={{ color: antdToken.colorWarning }} />
                    {pendingConfirmation.authorizationRequired ? '按次授权确认：' : '需要确认：'}
                    {workMode === 'office'
                      ? toolDisplayTitle(pendingConfirmation.toolName)
                      : pendingConfirmation.toolName}
                  </Space>
                }
              >
                <Flex vertical gap="var(--pl-space-8)">
                  {pendingConfirmation.authorizationRequired ? (
                    <>
                      <Typography.Text type="secondary">
                        该敏感工具调用需要逐次授权，确认后签发一次性授权令牌并执行：
                      </Typography.Text>
                      {pendingConfirmation.operationSummary && (
                        <Typography.Text>
                          <strong>操作：</strong>
                          {pendingConfirmation.operationSummary}
                        </Typography.Text>
                      )}
                      <Typography.Text type="secondary" className="plugento-tool-summary">
                        参数摘要：{pendingConfirmation.argumentsSummary ?? pendingConfirmation.argumentsJson}
                      </Typography.Text>
                      {pendingConfirmation.argumentsHash && (
                        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          参数 SHA-256：{pendingConfirmation.argumentsHash}
                        </Typography.Text>
                      )}
                      {delegationChainLabel(pendingConfirmation.delegationJson) && (
                        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          委托链：{delegationChainLabel(pendingConfirmation.delegationJson)}
                        </Typography.Text>
                      )}
                      {pendingConfirmation.expiresAt && (
                        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          请在 {new Date(pendingConfirmation.expiresAt).toLocaleTimeString('zh-CN', { hour12: false })}{' '}
                          前确认，超时自动拒绝。
                        </Typography.Text>
                      )}
                    </>
                  ) : (
                    <>
                      <Typography.Text type="secondary">
                        {confirmationIsDual
                          ? `该工具属于高风险操作，需两位不同管理员先后确认后才执行（当前 ${pendingConfirmation.stage === 2 ? '2/2' : '1/2'}）：`
                          : '该工具会修改或生成文件，确认后才执行：'}
                      </Typography.Text>
                      {workMode === 'office' ? (
                        <Typography.Text type="secondary" className="plugento-tool-summary">
                          数据改动：
                          {summarizeToolCall(pendingConfirmation.toolName, pendingConfirmation.argumentsJson)}
                        </Typography.Text>
                      ) : (
                        <pre className="plugento-tool-args">{pendingConfirmation.argumentsJson}</pre>
                      )}
                    </>
                  )}
                  {confirmationSelfApproved ? (
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      已由当前账号完成第一步确认，请另一位管理员完成第二步确认
                    </Typography.Text>
                  ) : canConfirmRun && !canConfirmRun(pendingConfirmation.runId) ? (
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      等待发起人或编辑者确认
                    </Typography.Text>
                  ) : (
                    <Space>
                      <Button type="primary" icon={<CheckOutlined />} onClick={() => onConfirm(true)}>
                        {pendingConfirmation.authorizationRequired ? '授权并执行' : '同意执行'}
                      </Button>
                      <Button onClick={() => onConfirm(false)}>拒绝</Button>
                    </Space>
                  )}
                </Flex>
              </Card>
            )}
          </Flex>
        )}
        {error && <Alert type="error" showIcon message={error} style={{ marginTop: 'var(--pl-space-12)' }} />}
      </div>
      {!atBottom && allItems.length > 0 && (
        <Button size="small" className="plugento-jump-bottom" onClick={scrollToBottom}>
          回到底部
        </Button>
      )}
    </div>
  );
}

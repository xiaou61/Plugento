import { useEffect, useRef, useState } from 'react';
import {
  streamSse,
  uploadForm,
  type ChatMention,
  type HtmlWidget,
  type Message,
  type Session,
  type SessionDetail,
  type SessionEvent,
  type SessionPresence,
  type Skill,
} from '@plugento/core';
import type {
  Artifact,
  Citation,
  PendingConfirmation,
  PlanEntry,
  QueuedMessage,
  SessionSummaryView,
  ToolCard,
  UploadedFile,
} from '../../shared/types';
import { sessionsApi } from '../sessions/api';
import { chatApi } from './api';

type LiveNotice = { kind: string; message: string };

function parsePayload(payload: string): Record<string, unknown> {
  try {
    const parsed: unknown = JSON.parse(payload || '{}');
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

/** 解析 confirmation.required 载荷：普通工具确认与按次授权提案（ADR-0104）共用同一事件。 */
function parsePendingConfirmation(runId: number, data: Record<string, unknown>): PendingConfirmation {
  const text = (value: unknown) => (typeof value === 'string' ? value : undefined);
  return {
    runId,
    stepId: Number(data.stepId),
    toolName: String(data.toolName ?? ''),
    argumentsJson: String(data.argumentsJson ?? ''),
    authorizationRequired: Boolean(data.authorizationRequired),
    proposalId: typeof data.proposalId === 'number' ? data.proposalId : undefined,
    operationSummary: text(data.operationSummary),
    argumentsSummary: text(data.argumentsSummary),
    argumentsHash: text(data.argumentsHash),
    expiresAt: text(data.expiresAt),
    delegationJson: text(data.delegationJson),
    stage: data.stage != null ? Number(data.stage) : undefined,
    requiredApprovals: data.requiredApprovals != null ? Number(data.requiredApprovals) : undefined,
    firstApproverUserId:
      data.firstApproverUserId != null && Number(data.firstApproverUserId) > 0
        ? Number(data.firstApproverUserId)
        : null,
  };
}

function mergeEvent(events: SessionEvent[], incoming: SessionEvent): SessionEvent[] {
  if (events.some((event) => event.id === incoming.id)) {
    return events.map((event) => (event.id === incoming.id ? incoming : event));
  }
  return [...events, incoming].sort((a, b) => a.id - b.id);
}

/** 当前会话的聊天状态：事件时间线、流式运行、排队、确认、引用、纪要、附件与输入框。 */
export function useChatSession({
  token,
  onSelectAgent,
  reloadSessions,
  onNavigateSession,
}: {
  token: string | null;
  onSelectAgent: (agentId: number) => void;
  reloadSessions: (activeToken: string) => Promise<unknown>;
  onNavigateSession?: (sessionId: number) => void;
}) {
  const [currentSessionId, setCurrentSessionId] = useState<number | null>(null);
  const [currentSession, setCurrentSession] = useState<Session | null>(null);
  // 深链指向不存在或无权的会话时显示统一空态，不暴露会话是否存在
  const [sessionMissing, setSessionMissing] = useState(false);
  const [messages, setMessages] = useState<Message[]>([]);
  const [events, setEvents] = useState<SessionEvent[]>([]);
  const [selectedSkillKey, setSelectedSkillKey] = useState<string | null>(null);
  const [attachments, setAttachments] = useState<UploadedFile[]>([]);
  const [uploadingCount, setUploadingCount] = useState(0);
  const [input, setInput] = useState('');
  const [streamingText, setStreamingText] = useState('');
  const [thoughtText, setThoughtText] = useState('');
  const [planEntries, setPlanEntries] = useState<PlanEntry[]>([]);
  const [liveNotices, setLiveNotices] = useState<LiveNotice[]>([]);
  const [liveRunId, setLiveRunId] = useState<number | null>(null);
  const [toolCards, setToolCards] = useState<ToolCard[]>([]);
  const [pendingConfirmation, setPendingConfirmation] = useState<PendingConfirmation | null>(null);
  const [artifacts, setArtifacts] = useState<Artifact[]>([]);
  const [widgets, setWidgets] = useState<HtmlWidget[]>([]);
  const [citations, setCitations] = useState<Citation[]>([]);
  const [citationsByRun, setCitationsByRun] = useState<Record<number, Citation[]>>({});
  const [feedbackByRun, setFeedbackByRun] = useState<Record<number, 'UP' | 'DOWN'>>({});
  const [citationRunId, setCitationRunId] = useState<number | null>(null);
  const [citationDrawer, setCitationDrawer] = useState<{ runId: number; rank?: number } | null>(null);
  const [summary, setSummary] = useState<SessionSummaryView | null>(null);
  const [summaryRefreshing, setSummaryRefreshing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [sending, setSending] = useState(false);
  const [contextBusy, setContextBusy] = useState(false);
  const [error, setError] = useState('');
  const [presence, setPresence] = useState<SessionPresence>({ count: 0, names: [] });
  const [mentions, setMentions] = useState<ChatMention[]>([]);
  const sseAbortRef = useRef<AbortController | null>(null);
  const sessionSseAbortRef = useRef<AbortController | null>(null);
  const lastEventIdRef = useRef(0);
  // 每次切换/新建会话递增，旧会话尚未返回的请求与 SSE 回调据此丢弃
  const viewTokenRef = useRef(0);

  const uploading = uploadingCount > 0;

  // 组件卸载（登出/关闭）时中止全部 SSE 订阅与重连循环
  useEffect(
    () => () => {
      viewTokenRef.current += 1;
      sseAbortRef.current?.abort();
      sessionSseAbortRef.current?.abort();
    },
    [],
  );

  function clearLive() {
    setStreamingText('');
    setThoughtText('');
    setPlanEntries([]);
    setLiveNotices([]);
    setLiveRunId(null);
    setToolCards([]);
    setPendingConfirmation(null);
  }

  function reset() {
    sseAbortRef.current?.abort();
    sseAbortRef.current = null;
    sessionSseAbortRef.current?.abort();
    sessionSseAbortRef.current = null;
    viewTokenRef.current += 1;
    lastEventIdRef.current = 0;
    setCurrentSessionId(null);
    setCurrentSession(null);
    setSessionMissing(false);
    setMessages([]);
    setEvents([]);
    setPresence({ count: 0, names: [] });
    setMentions([]);
    setSelectedSkillKey(null);
    setAttachments([]);
    setUploadingCount(0);
    setInput('');
    clearLive();
    setArtifacts([]);
    setWidgets([]);
    setCitations([]);
    setCitationsByRun({});
    setFeedbackByRun({});
    setCitationRunId(null);
    setCitationDrawer(null);
    setSummary(null);
    setSummaryRefreshing(false);
    setBusy(false);
    setSending(false);
    setContextBusy(false);
    setError('');
  }

  async function loadWidgets(activeToken: string, sessionId: number) {
    try {
      const list = await chatApi.widgets(activeToken, sessionId);
      setWidgets(Array.isArray(list) ? list : []);
    } catch {
      // 交互产物列表加载失败不阻断时间线
    }
  }

  async function applyDetail(detail: SessionDetail, activeToken: string, viewToken: number) {
    if (viewTokenRef.current !== viewToken) return;
    setCurrentSession(detail.session);
    setSessionMissing(false);
    setMessages(detail.messages ?? []);
    const detailEvents = detail.events ?? [];
    setEvents(detailEvents);
    lastEventIdRef.current = detailEvents.reduce((max, event) => Math.max(max, event.id), 0);
    setPresence(detail.presence ?? { count: 0, names: [] });
    setFeedbackByRun(detail.feedbackByRun ?? {});
    void loadWidgets(activeToken, detail.session.id);
    if (detail.session.agentProfileId != null) {
      onSelectAgent(detail.session.agentProfileId);
    }
    const runIds = Array.from(
      new Set(
        (detail.messages ?? []).map((message) => message.runId).filter((runId): runId is number => runId != null),
      ),
    );
    if (runIds.length > 0) {
      const entries = await Promise.all(
        runIds.map(async (runId) => {
          try {
            const list = await chatApi.citations(activeToken, runId);
            return [runId, Array.isArray(list) ? list : []] as const;
          } catch {
            return [runId, [] as Citation[]] as const;
          }
        }),
      );
      if (viewTokenRef.current !== viewToken) return;
      const map: Record<number, Citation[]> = {};
      entries.forEach(([runId, list]) => {
        map[runId] = list;
      });
      setCitationsByRun(map);
      const latestRunId = [...runIds].reverse().find((runId) => (map[runId]?.length ?? 0) > 0) ?? null;
      if (latestRunId != null) {
        setCitationRunId(latestRunId);
        setCitations(map[latestRunId] ?? []);
      }
    } else {
      setCitationsByRun({});
      setCitationRunId(null);
      setCitations([]);
    }
    try {
      const summaryView = await chatApi.summary(activeToken, detail.session.id);
      if (viewTokenRef.current !== viewToken) return;
      setSummary(summaryView && summaryView.summary ? summaryView : null);
    } catch {
      if (viewTokenRef.current === viewToken) setSummary(null);
    }
  }

  function handleRunEvent(type: string, data: Record<string, unknown>) {
    if (type === 'message.delta' && typeof data.text === 'string') {
      setStreamingText((prev) => prev + data.text);
    } else if (type === 'message.done' && typeof data.text === 'string') {
      setStreamingText(data.text);
    } else if (type === 'thought.delta' && typeof data.text === 'string') {
      setThoughtText((prev) => prev + data.text);
    } else if (type === 'plan.updated' && Array.isArray(data.entries)) {
      setPlanEntries(data.entries as PlanEntry[]);
    } else if (type === 'tool.started') {
      const stepId = Number(data.stepId);
      setToolCards((prev) => [
        ...prev,
        {
          stepId,
          toolName: String(data.toolName ?? ''),
          argumentsJson: String(data.argumentsJson ?? ''),
          status: 'running',
        },
      ]);
    } else if (type === 'tool.finished') {
      const stepId = Number(data.stepId);
      const isError = Boolean(data.error);
      const output = typeof data.output === 'string' ? data.output : undefined;
      setToolCards((prev) =>
        prev.map((card) => (card.stepId === stepId ? { ...card, status: isError ? 'error' : 'done', output } : card)),
      );
    } else if (type === 'confirmation.required') {
      setPendingConfirmation(parsePendingConfirmation(Number(data.runId ?? 0), data));
    } else if (type === 'artifact.created') {
      setArtifacts((prev) => [
        ...prev,
        {
          fileId: Number(data.fileId),
          name: String(data.name ?? '文件'),
          mimeType: String(data.mimeType ?? ''),
          size: Number(data.size ?? 0),
        },
      ]);
    } else if (type === 'notice' && typeof data.message === 'string') {
      setLiveNotices((prev) => [...prev, { kind: String(data.kind ?? 'info'), message: data.message as string }]);
    } else if (type === 'error' && typeof data.message === 'string') {
      setError(data.message);
    }
  }

  async function streamRun(
    runId: number,
    sessionId: number,
    activeToken: string,
    viewToken: number,
    controller: AbortController,
  ) {
    setLiveRunId(runId);
    try {
      await streamSse(
        `/api/v1/runs/${runId}/events?afterSeq=0`,
        activeToken,
        (type, data) => {
          if (viewTokenRef.current !== viewToken) return;
          if (type === 'confirmation.required') {
            setPendingConfirmation(parsePendingConfirmation(runId, data));
            return;
          }
          handleRunEvent(type, data);
        },
        controller.signal,
      );
    } catch (e) {
      if (!controller.signal.aborted && viewTokenRef.current === viewToken) {
        setError(e instanceof Error ? e.message : '连接事件流失败');
      }
    }
    if (sseAbortRef.current === controller) {
      sseAbortRef.current = null;
    }
    if (viewTokenRef.current !== viewToken) {
      return;
    }
    try {
      const detail = await sessionsApi.detail(activeToken, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, activeToken, viewToken);
      if (viewTokenRef.current !== viewToken) return;
      clearLive();
      await reloadSessions(activeToken);
      if (viewTokenRef.current !== viewToken) return;
      if (detail.activeRunId != null && detail.activeRunId !== runId) {
        const nextController = new AbortController();
        sseAbortRef.current = nextController;
        setBusy(true);
        void streamRun(detail.activeRunId, sessionId, activeToken, viewToken, nextController);
        return;
      }
    } catch {
      // 运行已结束，刷新失败时保留当前界面
    }
    if (viewTokenRef.current === viewToken) {
      setBusy(false);
      clearLive();
    }
  }

  /** 会话级 SSE（Phase B）：回放/实时持久化事件（按 id 去重）与在线在场；断流重连，403/404 停止并显示无权空态。 */
  async function streamSessionEvents(sessionId: number, activeToken: string, viewToken: number) {
    let afterId = lastEventIdRef.current;
    for (;;) {
      if (viewTokenRef.current !== viewToken) return;
      const controller = new AbortController();
      sessionSseAbortRef.current = controller;
      try {
        await streamSse(
          `/api/v1/sessions/${sessionId}/events/stream?afterId=${afterId}`,
          activeToken,
          (type, data) => {
            if (viewTokenRef.current !== viewToken) return;
            if (type === 'session.event') {
              const event = data as unknown as SessionEvent;
              if (typeof event?.id === 'number') {
                afterId = Math.max(afterId, event.id);
                lastEventIdRef.current = Math.max(lastEventIdRef.current, event.id);
                setEvents((prev) => mergeEvent(prev, event));
                if (event.type === 'HTML_WIDGET') void loadWidgets(activeToken, sessionId);
                // 所有者转移：刷新会话详情与侧栏，按新角色重新裁剪操作
                if (event.type === 'NOTICE' && parsePayload(event.payload).kind === 'owner-transferred') {
                  void sessionsApi
                    .detail(activeToken, sessionId)
                    .then((detail) => applyDetail(detail, activeToken, viewToken))
                    .catch(() => undefined);
                  void reloadSessions(activeToken);
                }
              }
            } else if (type === 'presence.updated') {
              const count = Number(data.count ?? 0);
              const names = Array.isArray(data.names) ? data.names.map(String) : [];
              setPresence({ count, names });
            }
          },
          controller.signal,
        );
      } catch (e) {
        if (viewTokenRef.current !== viewToken) return;
        const message = e instanceof Error ? e.message : '';
        const httpStatus = Number(/HTTP (\d{3})/.exec(message)?.[1] ?? 0);
        if (httpStatus === 403 || httpStatus === 404) {
          // 被移除成员或会话已删除：停止重连并显示统一无权空态
          setCurrentSessionId(null);
          setSessionMissing(true);
          setError('会话不存在或无权访问');
          return;
        }
      }
      if (sessionSseAbortRef.current === controller) {
        sessionSseAbortRef.current = null;
      }
      if (viewTokenRef.current !== viewToken) return;
      await new Promise((resolve) => window.setTimeout(resolve, 1500));
    }
  }

  async function openSession(sessionId: number, activeToken = token) {
    if (!activeToken || sessionId === currentSessionId) return;
    const viewToken = ++viewTokenRef.current;
    sseAbortRef.current?.abort();
    sseAbortRef.current = null;
    sessionSseAbortRef.current?.abort();
    sessionSseAbortRef.current = null;
    lastEventIdRef.current = 0;
    setBusy(false);
    setCurrentSessionId(sessionId);
    setCurrentSession(null);
    setSessionMissing(false);
    setMessages([]);
    setEvents([]);
    setPresence({ count: 0, names: [] });
    setMentions([]);
    clearLive();
    setArtifacts([]);
    setWidgets([]);
    setCitations([]);
    setCitationsByRun({});
    setFeedbackByRun({});
    setCitationRunId(null);
    setSummary(null);
    setAttachments([]);
    setError('');
    try {
      const detail = await sessionsApi.detail(activeToken, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, activeToken, viewToken);
      if (viewTokenRef.current !== viewToken) return;
      void streamSessionEvents(sessionId, activeToken, viewToken);
      if (detail.activeRunId != null) {
        const controller = new AbortController();
        sseAbortRef.current = controller;
        setBusy(true);
        void streamRun(detail.activeRunId, sessionId, activeToken, viewToken, controller);
      }
    } catch (e) {
      if (viewTokenRef.current !== viewToken) return;
      const status =
        typeof (e as { status?: unknown } | null)?.status === 'number' ? (e as { status: number }).status : 0;
      if (status === 404 || status === 403) {
        setCurrentSessionId(null);
        setSessionMissing(true);
        setError('会话不存在或无权访问');
      } else {
        setError(e instanceof Error ? e.message : '加载会话失败');
      }
    }
  }

  async function reloadCurrent() {
    if (!token || !currentSessionId) return;
    const viewToken = viewTokenRef.current;
    try {
      const detail = await sessionsApi.detail(token, currentSessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, token, viewToken);
    } catch {
      // 刷新失败保留当前界面
    }
  }

  async function refreshSummary() {
    if (!token || !currentSessionId) return;
    setSummaryRefreshing(true);
    setError('');
    try {
      const view = await chatApi.refreshSummary(token, currentSessionId);
      setSummary(view && view.summary ? view : null);
    } catch (e) {
      setError(e instanceof Error ? e.message : '生成会话纪要失败');
    } finally {
      setSummaryRefreshing(false);
    }
  }

  async function uploadFile(file: File) {
    if (!token) return;
    setUploadingCount((count) => count + 1);
    setError('');
    try {
      const form = new FormData();
      form.append('file', file);
      const uploaded = await uploadForm<UploadedFile>('/api/v1/files', token, form);
      setAttachments((prev) => [...prev, uploaded]);
    } catch (e) {
      setError(e instanceof Error ? e.message : '上传失败');
    } finally {
      setUploadingCount((count) => count - 1);
    }
  }

  function toggleSkill(skill: Skill) {
    const next = selectedSkillKey === skill.key ? null : skill.key;
    setSelectedSkillKey(next);
    if (next && !input.trim()) {
      setInput(`请使用「${skill.name}」处理我上传的附件。`);
    }
  }

  function removeAttachment(id: number) {
    setAttachments((prev) => prev.filter((item) => item.id !== id));
  }

  function addMention(mention: ChatMention) {
    setMentions((prev) =>
      prev.some((item) => item.type === mention.type && item.label === mention.label) ? prev : [...prev, mention],
    );
  }

  async function submitMessage(message: string, currentAgentIsExternal: boolean, target: 'agent' | 'member' = 'agent') {
    if (!token || !currentSessionId || sending || !message.trim()) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    const content = message.trim();
    const attachmentIds = attachments.map((item) => item.id);
    const skillKey = currentAgentIsExternal ? null : selectedSkillKey;
    const activeMentions = mentions.filter((mention) => content.includes(`@${mention.label}`));
    setInput('');
    setAttachments([]);
    setMentions([]);
    setError('');
    setSending(true);
    try {
      // Chat mode：发给成员的人类消息不建 Run；含显式 @Agent 才转为发起 Run（保留原文）
      if (target === 'member' && !content.includes('@Agent')) {
        const created = await chatApi.sendChatMessage(token, sessionId, {
          content,
          mentions: activeMentions,
        });
        if (viewTokenRef.current !== viewToken) return;
        setEvents((prev) => mergeEvent(prev, created));
        await reloadSessions(token);
        return;
      }
      const run = await chatApi.createRun(token, sessionId, {
        content,
        attachmentIds,
        skillKey,
        mentions: activeMentions,
      });
      if (viewTokenRef.current !== viewToken) return;
      const detail = await sessionsApi.detail(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, token, viewToken);
      if (viewTokenRef.current !== viewToken) return;
      if (run.status === 'QUEUED') {
        await reloadSessions(token);
        return;
      }
      clearLive();
      setArtifacts([]);
      setPendingConfirmation(null);
      const controller = new AbortController();
      sseAbortRef.current = controller;
      setBusy(true);
      await streamRun(run.id, sessionId, token, viewToken, controller);
    } catch (e) {
      if (viewTokenRef.current === viewToken) {
        setError(e instanceof Error ? e.message : '发送失败');
      }
    } finally {
      setSending(false);
    }
  }

  async function regenerateLast() {
    if (!token || !currentSessionId || busy || sending || contextBusy) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    setError('');
    setSending(true);
    try {
      const run = await chatApi.regenerate(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      const detail = await sessionsApi.detail(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      clearLive();
      await applyDetail(detail, token, viewToken);
      if (viewTokenRef.current !== viewToken) return;
      setArtifacts([]);
      setPendingConfirmation(null);
      const controller = new AbortController();
      sseAbortRef.current = controller;
      setBusy(true);
      await streamRun(run.id, sessionId, token, viewToken, controller);
    } catch (e) {
      if (viewTokenRef.current === viewToken) {
        setError(e instanceof Error ? e.message : '重新生成失败');
      }
    } finally {
      setSending(false);
    }
  }

  async function setFeedback(runId: number, rating: 'UP' | 'DOWN' | null) {
    if (!token) return;
    setError('');
    try {
      if (rating) {
        await chatApi.setFeedback(token, runId, rating);
      } else {
        await chatApi.clearFeedback(token, runId);
      }
      setFeedbackByRun((prev) => {
        const next = { ...prev };
        if (rating) {
          next[runId] = rating;
        } else {
          delete next[runId];
        }
        return next;
      });
    } catch (e) {
      setError(e instanceof Error ? e.message : '反馈提交失败');
    }
  }

  async function resetContext() {
    if (!token || !currentSessionId) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    setContextBusy(true);
    setError('');
    try {
      const detail = await sessionsApi.resetContext(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, token, viewToken);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '清空上下文失败');
    } finally {
      setContextBusy(false);
    }
  }

  async function compactContext() {
    if (!token || !currentSessionId) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    setContextBusy(true);
    setError('');
    try {
      const detail = await sessionsApi.compact(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, token, viewToken);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '压缩上下文失败');
    } finally {
      setContextBusy(false);
    }
  }

  async function rewindToEvent(eventId: number) {
    if (!token || !currentSessionId) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    setContextBusy(true);
    setError('');
    try {
      const detail = await sessionsApi.rewind(token, sessionId, eventId);
      if (viewTokenRef.current !== viewToken) return;
      clearLive();
      await applyDetail(detail, token, viewToken);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '回退失败');
    } finally {
      setContextBusy(false);
    }
  }

  async function forkSession(throughEventId?: number) {
    if (!token || !currentSessionId) return;
    const viewToken = viewTokenRef.current;
    setContextBusy(true);
    setError('');
    try {
      const created = await sessionsApi.fork(token, currentSessionId, throughEventId);
      if (viewTokenRef.current !== viewToken) return;
      await reloadSessions(token);
      await openSession(created.id, token);
      onNavigateSession?.(created.id);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '创建分支失败');
    } finally {
      setContextBusy(false);
    }
  }

  async function mergeBranch() {
    if (!token || !currentSessionId || !currentSession?.parentSessionId) return;
    const parentId = currentSession.parentSessionId;
    const viewToken = viewTokenRef.current;
    setContextBusy(true);
    setError('');
    try {
      await sessionsApi.mergeBranch(token, currentSessionId);
      if (viewTokenRef.current !== viewToken) return;
      await reloadSessions(token);
      await openSession(parentId, token);
      onNavigateSession?.(parentId);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '采纳分支失败');
    } finally {
      setContextBusy(false);
    }
  }

  async function cancelQueuedRun(runId: number) {
    if (!token || !currentSessionId) return;
    const sessionId = currentSessionId;
    const viewToken = viewTokenRef.current;
    try {
      await chatApi.cancelRun(token, runId);
      const detail = await sessionsApi.detail(token, sessionId);
      if (viewTokenRef.current !== viewToken) return;
      await applyDetail(detail, token, viewToken);
    } catch (e) {
      if (viewTokenRef.current === viewToken) setError(e instanceof Error ? e.message : '取消排队消息失败');
    }
  }

  async function decideConfirmation(approve: boolean) {
    if (!pendingConfirmation || !token) return;
    const { runId, stepId } = pendingConfirmation;
    setError('');
    try {
      await chatApi.confirm(token, runId, stepId, approve);
      setPendingConfirmation(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : '确认失败');
    }
  }

  async function downloadArtifact(fileId: number, name: string) {
    if (!token) return;
    try {
      const response = await fetch(`/api/v1/files/${fileId}/content`, { credentials: 'same-origin' });
      if (!response.ok) throw new Error(`下载失败（HTTP ${response.status}）`);
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = name;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e instanceof Error ? e.message : '下载失败');
    }
  }

  async function editChatMessage(eventId: number, content: string) {
    if (!token || !currentSessionId) return;
    try {
      const updated = await chatApi.editChatMessage(token, currentSessionId, eventId, content);
      setEvents((prev) => mergeEvent(prev, updated));
    } catch (e) {
      setError(e instanceof Error ? e.message : '编辑消息失败');
    }
  }

  async function recallChatMessage(eventId: number) {
    if (!token || !currentSessionId) return;
    try {
      const updated = await chatApi.recallChatMessage(token, currentSessionId, eventId);
      setEvents((prev) => mergeEvent(prev, updated));
    } catch (e) {
      setError(e instanceof Error ? e.message : '撤回消息失败');
    }
  }

  const queuedMessages: QueuedMessage[] = events
    .filter((event) => event.type === 'QUEUED_MESSAGE')
    .map((event) => {
      const payload = parsePayload(event.payload);
      return {
        eventId: event.id,
        runId: event.runId,
        content: String(payload.content ?? ''),
        senderId: typeof payload.senderId === 'number' ? payload.senderId : null,
        senderName: typeof payload.senderName === 'string' ? payload.senderName : undefined,
      };
    });

  return {
    currentSessionId,
    currentSession,
    sessionMissing,
    presence,
    mentions,
    addMention,
    messages,
    events,
    streamingText,
    thoughtText,
    planEntries,
    liveNotices,
    liveRunId,
    toolCards,
    pendingConfirmation,
    artifacts,
    widgets,
    citations,
    citationsByRun,
    feedbackByRun,
    citationRunId,
    citationDrawer,
    summary,
    summaryRefreshing,
    busy,
    sending,
    contextBusy,
    queuedMessages,
    error,
    input,
    setInput,
    selectedSkillKey,
    attachments,
    uploading,
    uploadFile,
    toggleSkill,
    removeAttachment,
    openSession,
    reloadCurrent,
    refreshSummary,
    submitMessage,
    editChatMessage,
    recallChatMessage,
    regenerateLast,
    setFeedback,
    resetContext,
    compactContext,
    rewindToEvent,
    forkSession,
    mergeBranch,
    cancelQueuedRun,
    decideConfirmation,
    downloadArtifact,
    openCitation: (runId: number, rank?: number) => setCitationDrawer({ runId, rank }),
    closeCitation: () => setCitationDrawer(null),
    reset,
    setError,
  };
}

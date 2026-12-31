import {
  Suspense,
  lazy,
  useEffect,
  useState,
  type DragEvent as ReactDragEvent,
  type PointerEvent as ReactPointerEvent,
} from 'react';
import { BrowserRouter, Navigate, Route, Routes, useLocation, useNavigate, useParams } from 'react-router-dom';
import { Button, ClockCircleOutlined, Empty, Flex, Layout, PaperClipOutlined, Typography, theme } from '@plugento/ui';
import type { AgentAvatarMotionState } from '@plugento/ui/avatar';
import { apiRequest, type SessionRole } from '@plugento/core';
import { isExternalAgent } from './shared/agent';
import {
  LEFT_PANE_DEFAULT,
  LEFT_PANE_MAX,
  LEFT_PANE_MIN,
  LEFT_PANE_WIDTH_KEY,
  RIGHT_PANE_DEFAULT,
  RIGHT_PANE_MAX,
  RIGHT_PANE_MIN,
  RIGHT_PANE_WIDTH_KEY,
  clampPaneWidth,
  fitPanePair,
  maxPaneWidthFor,
  readPaneWidth,
} from './shared/pane';
import { WORK_MODE_KEY, readWorkMode, type WorkMode } from './shared/workMode';
import { LoginPage } from './features/auth/LoginPage';
import type { LoginValues } from './features/auth/types';
import { useWebAuth } from './features/auth/useWebAuth';
import { ArtifactsPanel } from './features/chat/ArtifactsPanel';
import { ChatHeader } from './features/chat/ChatHeader';
import { Composer } from './features/chat/Composer';
import { MessageList } from './features/chat/MessageList';
import { useChatSession } from './features/chat/useChatSession';
import { CitationDrawer } from './features/citations/CitationDrawer';
import { useKnowledgeEnabled } from './features/knowledge/useKnowledgeEnabled';
import { MemoryDrawer } from './features/memory/MemoryDrawer';
import { sessionsApi } from './features/sessions/api';
import { SessionSidebar } from './features/sessions/SessionSidebar';
import { useWorkspaceSessions } from './features/sessions/useWorkspaceSessions';
import './layout/workbench.css';

// 公开分享只读页、分享弹窗与通知铃铛独立分包，不占工作台首屏体积预算
const NotificationBell = lazy(() =>
  import('./features/notifications/NotificationBell').then((m) => ({ default: m.NotificationBell })),
);
const PublicSharePage = lazy(() =>
  import('./features/sessions/PublicSharePage').then((m) => ({ default: m.PublicSharePage })),
);
const ShareModal = lazy(() => import('./features/sessions/ShareModal').then((m) => ({ default: m.ShareModal })));
const ApprovalsPage = lazy(() =>
  import('./features/approvals/ApprovalsPage').then((m) => ({ default: m.ApprovalsPage })),
);

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/" element={<Workbench />} />
        <Route path="/chat/:sessionId" element={<Workbench />} />
        <Route path="/approvals" element={<Workbench />} />
        <Route
          path="/share/:token"
          element={
            <Suspense fallback={null}>
              <PublicSharePage />
            </Suspense>
          }
        />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </BrowserRouter>
  );
}

function Workbench() {
  const { token: antdToken } = theme.useToken();
  const { sessionId: sessionParam } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const isApprovalsRoute = location.pathname === '/approvals';
  const routeSessionId = sessionParam != null && /^\d+$/.test(sessionParam) ? Number(sessionParam) : null;
  const routeInvalid = sessionParam != null && routeSessionId == null;
  const auth = useWebAuth();
  const workspace = useWorkspaceSessions();
  const knowledgeEnabled = useKnowledgeEnabled(auth.token);
  const chat = useChatSession({
    token: auth.token,
    onSelectAgent: workspace.setSelectedAgentId,
    reloadSessions: workspace.loadSessions,
    onNavigateSession: (sessionId) => navigate(`/chat/${sessionId}`),
  });
  const [memoryOpen, setMemoryOpen] = useState(false);
  const [shareOpen, setShareOpen] = useState(false);
  const [sendTarget, setSendTarget] = useState<'agent' | 'member'>('agent');
  const [leftPaneWidth, setLeftPaneWidth] = useState(() =>
    readPaneWidth(LEFT_PANE_WIDTH_KEY, LEFT_PANE_DEFAULT, LEFT_PANE_MIN, LEFT_PANE_MAX),
  );
  const [rightPaneWidth, setRightPaneWidth] = useState(() =>
    readPaneWidth(RIGHT_PANE_WIDTH_KEY, RIGHT_PANE_DEFAULT, RIGHT_PANE_MIN, RIGHT_PANE_MAX),
  );
  const [workMode, setWorkMode] = useState<WorkMode>(readWorkMode);
  const [dragActive, setDragActive] = useState(false);
  const [knowledgeBases, setKnowledgeBases] = useState<Array<{ key: string; name: string }>>([]);

  // 当前 Agent 绑定的知识库 key → 名称（只用于会话头部展示；无权限或失败时退化为显示 key）
  useEffect(() => {
    if (!knowledgeEnabled || !auth.token) {
      setKnowledgeBases([]);
      return;
    }
    let active = true;
    apiRequest<Array<{ key: string; name: string }>>('/api/v1/knowledge/bases', auth.token)
      .then((list) => {
        if (active) setKnowledgeBases(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (active) setKnowledgeBases([]);
      });
    return () => {
      active = false;
    };
  }, [knowledgeEnabled, auth.token]);

  useEffect(() => {
    void auth.restore(async () => {
      try {
        const [, , agentList] = await Promise.all([
          workspace.loadSessions('session'),
          workspace.loadSkills('session'),
          workspace.loadAgents('session'),
        ]);
        workspace.setSelectedAgentId(
          (current) => current ?? agentList.find((agent) => agent.isDefault)?.id ?? agentList[0]?.id ?? null,
        );
      } catch {
        // 初始化列表加载失败时保持空态，用户可刷新重试
      }
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [auth.restore]);

  // 深链 /chat/:sessionId：登录后按路由参数加载会话（未登录时先停在登录页，登录后仍在原地址）
  useEffect(() => {
    if (auth.checking || !auth.token || routeSessionId == null) return;
    if (routeSessionId !== chat.currentSessionId) {
      void chat.openSession(routeSessionId);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [auth.checking, auth.token, routeSessionId]);

  // Composer 发送目标按「用户 × 会话」记忆（localStorage key: plugento.chatTarget.<userId>.<sessionId>）
  useEffect(() => {
    if (!auth.user || chat.currentSessionId == null) {
      setSendTarget('agent');
      return;
    }
    try {
      const stored = window.localStorage.getItem(`plugento.chatTarget.${auth.user.id}.${chat.currentSessionId}`);
      setSendTarget(stored === 'member' ? 'member' : 'agent');
    } catch {
      setSendTarget('agent');
    }
  }, [auth.user, chat.currentSessionId]);

  function changeSendTarget(next: 'agent' | 'member') {
    setSendTarget(next);
    if (!auth.user || chat.currentSessionId == null) return;
    try {
      window.localStorage.setItem(`plugento.chatTarget.${auth.user.id}.${chat.currentSessionId}`, next);
    } catch {
      // ignore storage errors
    }
  }

  useEffect(() => {
    try {
      window.localStorage.setItem(LEFT_PANE_WIDTH_KEY, String(leftPaneWidth));
    } catch {
      // ignore storage errors
    }
  }, [leftPaneWidth]);

  useEffect(() => {
    try {
      window.localStorage.setItem(RIGHT_PANE_WIDTH_KEY, String(rightPaneWidth));
    } catch {
      // ignore storage errors
    }
  }, [rightPaneWidth]);

  useEffect(() => {
    try {
      window.localStorage.setItem(WORK_MODE_KEY, workMode);
    } catch {
      // ignore storage errors
    }
  }, [workMode]);

  useEffect(() => {
    const clampToViewport = () => {
      const next = fitPanePair(leftPaneWidth, rightPaneWidth, window.innerWidth);
      if (next.left !== leftPaneWidth) setLeftPaneWidth(next.left);
      if (next.right !== rightPaneWidth) setRightPaneWidth(next.right);
    };
    clampToViewport();
    window.addEventListener('resize', clampToViewport);
    return () => window.removeEventListener('resize', clampToViewport);
  }, [leftPaneWidth, rightPaneWidth]);

  useEffect(() => {
    const preventFileDrop = (event: DragEvent) => {
      if (Array.from(event.dataTransfer?.types ?? []).includes('Files')) event.preventDefault();
    };
    window.addEventListener('dragover', preventFileDrop);
    window.addEventListener('drop', preventFileDrop);
    return () => {
      window.removeEventListener('dragover', preventFileDrop);
      window.removeEventListener('drop', preventFileDrop);
    };
  }, []);

  async function handleLogin(values: LoginValues) {
    await auth.login(values, async (activeToken) => {
      try {
        const [page, , agentList] = await Promise.all([
          workspace.loadSessions(activeToken),
          workspace.loadSkills(activeToken),
          workspace.loadAgents(activeToken),
        ]);
        workspace.setSelectedAgentId(agentList.find((agent) => agent.isDefault)?.id ?? agentList[0]?.id ?? null);
        // 深链访问保持原地址，由路由副作用加载；否则落地最近会话（待审批页不跳转）
        if (routeSessionId == null && page.items.length > 0 && location.pathname === '/') {
          navigate(`/chat/${page.items[0].id}`, { replace: true });
        }
      } catch {
        // 登录后首次加载失败不阻断进入工作台
      }
    });
  }

  async function handleLogout() {
    await auth.logout(() => {
      workspace.reset();
      chat.reset();
      setMemoryOpen(false);
      setShareOpen(false);
    });
    navigate('/', { replace: true });
  }

  async function createSession(agentId: number | null = workspace.selectedAgentId) {
    if (!auth.token) return;
    try {
      const created = await sessionsApi.create(auth.token, agentId);
      if (agentId != null) {
        workspace.setSelectedAgentId(agentId);
        workspace.setCollapsedAgents((prev) => ({ ...prev, [agentId]: false }));
      }
      await workspace.loadSessions(auth.token);
      navigate(`/chat/${created.id}`);
    } catch (e) {
      chat.setError(e instanceof Error ? e.message : '创建会话失败');
    }
  }

  async function leaveSharedSession(sessionId: number) {
    if (!auth.token) return;
    try {
      await sessionsApi.leaveSession(auth.token, sessionId);
      await workspace.loadSessions(auth.token);
      // 以路由参数兜底：会话详情尚未加载完就退出时 currentSessionId 可能还是 null
      if (chat.currentSessionId === sessionId || routeSessionId === sessionId) {
        chat.reset();
        navigate('/', { replace: true });
      }
    } catch (e) {
      chat.setError(e instanceof Error ? e.message : '退出会话失败');
    }
  }

  function handleFileDragEnter(event: ReactDragEvent<HTMLDivElement>) {
    if (!Array.from(event.dataTransfer.types).includes('Files')) return;
    event.preventDefault();
    setDragActive(true);
  }

  function handleFileDragOver(event: ReactDragEvent<HTMLDivElement>) {
    if (!Array.from(event.dataTransfer.types).includes('Files')) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = 'copy';
  }

  function handleFileDragLeave(event: ReactDragEvent<HTMLDivElement>) {
    const next = event.relatedTarget as Node | null;
    if (next && event.currentTarget.contains(next)) return;
    setDragActive(false);
  }

  function handleFileDrop(event: ReactDragEvent<HTMLDivElement>) {
    if (!Array.from(event.dataTransfer.types).includes('Files')) return;
    event.preventDefault();
    setDragActive(false);
    const files = Array.from(event.dataTransfer.files);
    if (files.length > 0) void Promise.all(files.map((file) => chat.uploadFile(file)));
  }

  function startPaneResize(side: 'left' | 'right', event: ReactPointerEvent<HTMLDivElement>) {
    if (event.button !== 0) return;
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = side === 'left' ? leftPaneWidth : rightPaneWidth;
    const maxForSide = maxPaneWidthFor(side, window.innerWidth, leftPaneWidth, rightPaneWidth);
    const onMove = (moveEvent: PointerEvent) => {
      const delta = moveEvent.clientX - startX;
      const next = side === 'left' ? startWidth + delta : startWidth - delta;
      if (side === 'left') setLeftPaneWidth(clampPaneWidth(next, LEFT_PANE_MIN, maxForSide));
      else setRightPaneWidth(clampPaneWidth(next, RIGHT_PANE_MIN, maxForSide));
    };
    const stop = () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', stop);
      window.removeEventListener('pointercancel', stop);
      document.body.classList.remove('plugento-pane-resizing');
    };
    document.body.classList.add('plugento-pane-resizing');
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', stop);
    window.addEventListener('pointercancel', stop);
  }

  if (routeInvalid) {
    return <Navigate to="/" replace />;
  }

  if (auth.checking) {
    return (
      <Flex align="center" justify="center" style={{ height: '100%', color: antdToken.colorTextSecondary }}>
        加载中…
      </Flex>
    );
  }

  if (!auth.token || !auth.user) {
    return <LoginPage error={auth.error} loggingIn={auth.loggingIn} onLogin={(values) => void handleLogin(values)} />;
  }

  const activeToken = auth.token;
  const currentSession =
    chat.currentSession ?? workspace.sessions.find((session) => session.id === chat.currentSessionId);
  const selectedAgent = workspace.agents.find((agent) => agent.id === workspace.selectedAgentId);
  const currentAgent = workspace.agents.find(
    (agent) => agent.id === (currentSession?.agentProfileId ?? workspace.selectedAgentId),
  );
  const currentAgentIsExternal = isExternalAgent(currentAgent);
  const knowledgeLabel = (() => {
    if (!knowledgeEnabled || !currentAgent || currentAgent.knowledgeBaseKeys === undefined) return '';
    if (currentAgent.knowledgeBaseKeys === null) return '知识库：全部已启用';
    if (currentAgent.knowledgeBaseKeys.length === 0) return '知识库：未使用';
    const names = currentAgent.knowledgeBaseKeys.map(
      (key) => knowledgeBases.find((base) => base.key === key)?.name ?? key,
    );
    return `知识库：${names.join(' / ')}`;
  })();
  // 动效头像状态：忙时按流式输出 / 工具执行 / 思考区分，空闲回到 idle
  const agentAvatarState: AgentAvatarMotionState = !chat.busy
    ? 'idle'
    : chat.streamingText
      ? 'speak'
      : chat.toolCards.some((card) => card.status === 'running')
        ? 'work'
        : 'think';
  const skillName = (key: string) => workspace.skills.find((skill) => skill.key === key)?.name ?? key;
  // 角色裁剪（ADR-0034）：Viewer 只读；Participant 可发言与自己 Run 的确认/取消；Editor+ 可管理上下文与任意 Run；Owner 另有分享
  const role: SessionRole = currentSession?.role ?? 'OWNER';
  const canEdit = role === 'OWNER' || role === 'EDITOR';
  const canParticipate = role !== 'VIEWER';
  // 右侧产出区仅在确有内容时出现，空态不再占一列（ADR-0052）
  const hasRightPane = chat.artifacts.length > 0 || chat.widgets.length > 0 || chat.citations.length > 0;
  const branchParent =
    currentSession?.parentSessionId != null
      ? workspace.sessions.find((session) => session.id === currentSession.parentSessionId)
      : undefined;
  const isBranch = currentSession?.parentSessionId != null;
  const canMergeBranch =
    isBranch &&
    currentSession?.branchStatus !== 'MERGED' &&
    canEdit &&
    (branchParent == null || !branchParent.role || branchParent.role === 'OWNER' || branchParent.role === 'EDITOR');

  function runInitiatorId(runId: number): number | null {
    for (const event of chat.events) {
      if (event.runId !== runId) continue;
      if (event.type !== 'USER_MESSAGE' && event.type !== 'QUEUED_MESSAGE') continue;
      try {
        const payload = JSON.parse(event.payload || '{}') as { senderId?: unknown };
        if (typeof payload.senderId === 'number') return payload.senderId;
      } catch {
        // 损坏的事件载荷按无发送人处理
      }
      return currentSession?.ownerUserId ?? null;
    }
    return currentSession?.ownerUserId ?? null;
  }

  function canActOnRun(runId: number): boolean {
    if (canEdit) return true;
    // 高风险双人确认（ADR-0105）：工作区 ADMIN 可作为第二位审批人确认受治理 Run 的高危工具调用
    if (
      auth.user?.role === 'ADMIN' &&
      chat.pendingConfirmation?.runId === runId &&
      (chat.pendingConfirmation.requiredApprovals ?? 1) > 1
    ) {
      return true;
    }
    return role === 'PARTICIPANT' && runInitiatorId(runId) === auth.user?.id;
  }

  return (
    <Layout className="plugento-web-shell">
      <Layout.Sider className="plugento-web-sider" width={leftPaneWidth} theme="light">
        <SessionSidebar
          user={auth.user}
          agents={workspace.agents}
          sessions={workspace.sessions}
          selectedAgent={selectedAgent}
          selectedAgentId={workspace.selectedAgentId}
          currentSessionId={chat.currentSessionId}
          collapsedAgents={workspace.collapsedAgents}
          onSelectAgent={workspace.setSelectedAgentId}
          onCreateSession={(agentId) => void createSession(agentId)}
          onOpenSession={(sessionId) => navigate(`/chat/${sessionId}`)}
          onLeaveSession={(sessionId) => void leaveSharedSession(sessionId)}
          onToggleAgentCollapsed={(agentId) =>
            workspace.setCollapsedAgents((prev) => ({ ...prev, [agentId]: !prev[agentId] }))
          }
          onLogout={() => void handleLogout()}
          searchQuery={workspace.searchQuery}
          onSearchChange={workspace.setSearchQuery}
          searchResults={workspace.searchResults}
          searching={workspace.searching}
        />
      </Layout.Sider>

      <div
        className="plugento-pane-resizer"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖动调整左侧栏宽度"
        aria-valuenow={leftPaneWidth}
        aria-valuemin={LEFT_PANE_MIN}
        aria-valuemax={LEFT_PANE_MAX}
        tabIndex={0}
        title="拖动调整左侧栏宽度，双击恢复默认"
        onPointerDown={(event) => startPaneResize('left', event)}
        onDoubleClick={() => setLeftPaneWidth(LEFT_PANE_DEFAULT)}
        onKeyDown={(event) => {
          if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
          event.preventDefault();
          setLeftPaneWidth((width) =>
            clampPaneWidth(
              width + (event.key === 'ArrowLeft' ? -16 : 16),
              LEFT_PANE_MIN,
              maxPaneWidthFor('left', window.innerWidth, width, rightPaneWidth),
            ),
          );
        }}
      />

      <Layout className="plugento-web-body">
        <Layout.Header className="plugento-web-header">
          <ChatHeader
            sessionTitle={currentSession?.title}
            currentAgent={currentAgent}
            currentAgentIsExternal={currentAgentIsExternal}
            avatarState={agentAvatarState}
            skillName={skillName}
            knowledgeLabel={knowledgeLabel}
            knowledgeEnabled={knowledgeEnabled}
            currentSessionId={chat.currentSessionId}
            role={role}
            memberCount={currentSession?.memberCount ?? 1}
            presence={chat.presence}
            summaryRefreshing={chat.summaryRefreshing}
            busy={chat.busy}
            contextBusy={chat.contextBusy}
            onOpenMemory={() => setMemoryOpen(true)}
            onRefreshSummary={() => void chat.refreshSummary()}
            onResetContext={() => void chat.resetContext()}
            onCompactContext={() => void chat.compactContext()}
            onForkSession={() => void chat.forkSession()}
            onShare={() => setShareOpen(true)}
            isBranch={isBranch}
            branchStatus={currentSession?.branchStatus ?? null}
            branchParentTitle={branchParent?.title}
            branchTokenLimitM={currentSession?.branchTokenLimitM ?? null}
            canMergeBranch={canMergeBranch}
            onOpenParent={
              currentSession?.parentSessionId != null
                ? () => navigate(`/chat/${currentSession.parentSessionId}`)
                : undefined
            }
            onMergeBranch={() => void chat.mergeBranch()}
            headerExtra={
              <>
                <Button
                  size="small"
                  type="text"
                  icon={<ClockCircleOutlined />}
                  onClick={() => navigate('/approvals')}
                  aria-label="我的待审批"
                >
                  待审批
                </Button>
                <Suspense fallback={null}>
                  <NotificationBell
                    token={activeToken}
                    onOpenSession={(sessionId) => navigate(`/chat/${sessionId}`)}
                    onError={chat.setError}
                  />
                </Suspense>
              </>
            }
          />
        </Layout.Header>

        <Layout.Content className="plugento-web-content">
          {isApprovalsRoute ? (
            <Suspense fallback={null}>
              <ApprovalsPage onBack={() => navigate('/')} />
            </Suspense>
          ) : (
            <>
              <div
                className={`plugento-chat-main${dragActive ? ' is-drop-target' : ''}`}
                onDragEnter={handleFileDragEnter}
                onDragOver={handleFileDragOver}
                onDragLeave={handleFileDragLeave}
                onDrop={handleFileDrop}
              >
                {dragActive && (
                  <div className="plugento-drop-overlay">
                    <PaperClipOutlined style={{ fontSize: 28 }} />
                    <Typography.Text strong>松开鼠标，上传附件</Typography.Text>
                  </div>
                )}
                {chat.sessionMissing ? (
                  <Flex align="center" justify="center" style={{ flex: 1, minHeight: 240 }}>
                    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="会话不存在或无权访问" />
                  </Flex>
                ) : (
                  <>
                    <MessageList
                      messages={chat.messages}
                      events={chat.events}
                      citationsByRun={chat.citationsByRun}
                      onOpenCitation={chat.openCitation}
                      toolCards={chat.toolCards}
                      pendingConfirmation={chat.pendingConfirmation}
                      onConfirm={(approve) => void chat.decideConfirmation(approve)}
                      canConfirmRun={canActOnRun}
                      streamingText={chat.streamingText}
                      thoughtText={chat.thoughtText}
                      planEntries={chat.planEntries}
                      liveNotices={chat.liveNotices}
                      liveRunId={chat.liveRunId}
                      error={chat.error}
                      knowledgeEnabled={knowledgeEnabled}
                      summary={chat.summary}
                      summaryRefreshing={chat.summaryRefreshing}
                      onRefreshSummary={() => void chat.refreshSummary()}
                      currentAgentIsExternal={currentAgentIsExternal}
                      workMode={workMode}
                      actionsDisabled={chat.busy || chat.sending || chat.contextBusy}
                      onRewind={canEdit ? (eventId) => void chat.rewindToEvent(eventId) : undefined}
                      onFork={canEdit ? (eventId) => void chat.forkSession(eventId) : undefined}
                      feedbackByRun={chat.feedbackByRun}
                      onFeedback={(runId, rating) => void chat.setFeedback(runId, rating)}
                      onRegenerate={canEdit ? () => void chat.regenerateLast() : undefined}
                      onEditChat={(eventId, content) => void chat.editChatMessage(eventId, content)}
                      onRecallChat={(eventId) => void chat.recallChatMessage(eventId)}
                      onClarifyAnswer={
                        canParticipate
                          ? (text) => void chat.submitMessage(text, currentAgentIsExternal, 'agent')
                          : undefined
                      }
                      canManageChat={canEdit}
                      currentUserId={auth.user.id}
                      currentAgent={currentAgent}
                      onPickPrompt={(text) => chat.setInput(text)}
                    />
                    {canParticipate && (
                      <Composer
                        skills={workspace.skills}
                        selectedSkillKey={chat.selectedSkillKey}
                        onToggleSkill={chat.toggleSkill}
                        attachments={chat.attachments}
                        uploading={chat.uploading}
                        onRemoveAttachment={chat.removeAttachment}
                        onUploadFile={(file) => void chat.uploadFile(file)}
                        input={chat.input}
                        onInputChange={chat.setInput}
                        onSend={(value) => void chat.submitMessage(value, currentAgentIsExternal, sendTarget)}
                        queuedMessages={chat.queuedMessages}
                        onCancelQueued={(runId) => void chat.cancelQueuedRun(runId)}
                        canCancelQueued={(runId) => canActOnRun(runId)}
                        busy={chat.busy}
                        sending={chat.sending}
                        currentSessionId={chat.currentSessionId}
                        currentAgentIsExternal={currentAgentIsExternal}
                        sendTarget={sendTarget}
                        onSendTargetChange={changeSendTarget}
                        searchMembers={(query) => sessionsApi.directory(activeToken, query)}
                        onMention={chat.addMention}
                        workMode={workMode}
                        onWorkModeChange={setWorkMode}
                      />
                    )}
                  </>
                )}
              </div>

              {hasRightPane && (
                <>
                  <div
                    className="plugento-pane-resizer plugento-pane-resizer-right"
                    role="separator"
                    aria-orientation="vertical"
                    aria-label="拖动调整产出文件区宽度"
                    aria-valuenow={rightPaneWidth}
                    aria-valuemin={RIGHT_PANE_MIN}
                    aria-valuemax={RIGHT_PANE_MAX}
                    tabIndex={0}
                    title="拖动调整产出文件区宽度，双击恢复默认"
                    onPointerDown={(event) => startPaneResize('right', event)}
                    onDoubleClick={() => setRightPaneWidth(RIGHT_PANE_DEFAULT)}
                    onKeyDown={(event) => {
                      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
                      event.preventDefault();
                      setRightPaneWidth((width) =>
                        clampPaneWidth(
                          width - (event.key === 'ArrowLeft' ? -16 : 16),
                          RIGHT_PANE_MIN,
                          maxPaneWidthFor('right', window.innerWidth, leftPaneWidth, width),
                        ),
                      );
                    }}
                  />

                  <ArtifactsPanel
                    width={rightPaneWidth}
                    artifacts={chat.artifacts}
                    onDownload={(fileId, name) => void chat.downloadArtifact(fileId, name)}
                    widgets={chat.widgets}
                    onWidgetMessage={(text) => chat.setInput((prev) => (prev ? `${prev} ${text}` : text))}
                    citations={chat.citations}
                    citationRunId={chat.citationRunId}
                    onOpenCitation={chat.openCitation}
                  />
                </>
              )}
            </>
          )}
        </Layout.Content>
      </Layout>

      <CitationDrawer
        drawer={chat.citationDrawer}
        citationsByRun={chat.citationsByRun}
        fallbackCitations={chat.citations}
        fallbackRunId={chat.citationRunId}
        onClose={chat.closeCitation}
      />

      <MemoryDrawer
        open={memoryOpen}
        token={auth.token}
        user={auth.user}
        onClose={() => setMemoryOpen(false)}
        onError={chat.setError}
      />

      {shareOpen && chat.currentSessionId != null && (
        <Suspense fallback={null}>
          <ShareModal
            open={shareOpen}
            token={activeToken}
            sessionId={chat.currentSessionId}
            onClose={() => setShareOpen(false)}
            onError={chat.setError}
            onChanged={() => {
              void workspace.loadSessions(activeToken);
              void chat.reloadCurrent();
            }}
          />
        </Suspense>
      )}
    </Layout>
  );
}

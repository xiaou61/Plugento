import { useEffect, useState, type DragEvent as ReactDragEvent, type PointerEvent as ReactPointerEvent } from 'react';
import { Flex, Layout, PaperClipOutlined, Typography, theme } from '@plugento/ui';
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

export default function App() {
  const { token: antdToken } = theme.useToken();
  const auth = useWebAuth();
  const workspace = useWorkspaceSessions();
  const knowledgeEnabled = useKnowledgeEnabled(auth.token);
  const chat = useChatSession({
    token: auth.token,
    onSelectAgent: workspace.setSelectedAgentId,
    reloadSessions: workspace.loadSessions,
  });
  const [memoryOpen, setMemoryOpen] = useState(false);
  const [leftPaneWidth, setLeftPaneWidth] = useState(() =>
    readPaneWidth(LEFT_PANE_WIDTH_KEY, LEFT_PANE_DEFAULT, LEFT_PANE_MIN, LEFT_PANE_MAX),
  );
  const [rightPaneWidth, setRightPaneWidth] = useState(() =>
    readPaneWidth(RIGHT_PANE_WIDTH_KEY, RIGHT_PANE_DEFAULT, RIGHT_PANE_MIN, RIGHT_PANE_MAX),
  );
  const [workMode, setWorkMode] = useState<WorkMode>(readWorkMode);
  const [dragActive, setDragActive] = useState(false);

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
        if (page.items.length > 0) {
          await chat.openSession(page.items[0].id, activeToken);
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
    });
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
      await chat.openSession(created.id, auth.token);
    } catch (e) {
      chat.setError(e instanceof Error ? e.message : '创建会话失败');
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

  const currentSession = workspace.sessions.find((session) => session.id === chat.currentSessionId);
  const selectedAgent = workspace.agents.find((agent) => agent.id === workspace.selectedAgentId);
  const currentAgent = workspace.agents.find(
    (agent) => agent.id === (currentSession?.agentProfileId ?? workspace.selectedAgentId),
  );
  const currentAgentIsExternal = isExternalAgent(currentAgent);
  const skillName = (key: string) => workspace.skills.find((skill) => skill.key === key)?.name ?? key;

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
          onOpenSession={(sessionId) => void chat.openSession(sessionId)}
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
            skillName={skillName}
            knowledgeEnabled={knowledgeEnabled}
            currentSessionId={chat.currentSessionId}
            summaryRefreshing={chat.summaryRefreshing}
            busy={chat.busy}
            contextBusy={chat.contextBusy}
            workMode={workMode}
            onWorkModeChange={setWorkMode}
            onOpenMemory={() => setMemoryOpen(true)}
            onRefreshSummary={() => void chat.refreshSummary()}
            onResetContext={() => void chat.resetContext()}
            onCompactContext={() => void chat.compactContext()}
            onForkSession={() => void chat.forkSession()}
          />
        </Layout.Header>

        <Layout.Content className="plugento-web-content">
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
            <MessageList
              messages={chat.messages}
              events={chat.events}
              citationsByRun={chat.citationsByRun}
              onOpenCitation={chat.openCitation}
              toolCards={chat.toolCards}
              pendingConfirmation={chat.pendingConfirmation}
              onConfirm={(approve) => void chat.decideConfirmation(approve)}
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
              onRewind={(eventId) => void chat.rewindToEvent(eventId)}
              onFork={(eventId) => void chat.forkSession(eventId)}
              feedbackByRun={chat.feedbackByRun}
              onFeedback={(runId, rating) => void chat.setFeedback(runId, rating)}
              onRegenerate={() => void chat.regenerateLast()}
            />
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
              onSend={(value) => void chat.submitMessage(value, currentAgentIsExternal)}
              queuedMessages={chat.queuedMessages}
              onCancelQueued={(runId) => void chat.cancelQueuedRun(runId)}
              busy={chat.busy}
              sending={chat.sending}
              currentSessionId={chat.currentSessionId}
              currentAgentIsExternal={currentAgentIsExternal}
            />
          </div>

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
            citations={chat.citations}
            citationRunId={chat.citationRunId}
            onOpenCitation={chat.openCitation}
          />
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
    </Layout>
  );
}

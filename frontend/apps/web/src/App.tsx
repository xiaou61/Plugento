import { useEffect, useState } from 'react';
import { Flex, Layout, theme } from '@plugento/ui';
import { isExternalAgent } from './shared/agent';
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
      <Layout.Sider className="plugento-web-sider" width={264} theme="light">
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
            onOpenMemory={() => setMemoryOpen(true)}
            onRefreshSummary={() => void chat.refreshSummary()}
            onResetContext={() => void chat.resetContext()}
            onCompactContext={() => void chat.compactContext()}
            onForkSession={() => void chat.forkSession()}
          />
        </Layout.Header>

        <Layout.Content className="plugento-web-content">
          <div className="plugento-chat-main">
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

          <ArtifactsPanel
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

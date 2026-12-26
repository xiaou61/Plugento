import type { Agent, Session, SessionRole, User } from '@plugento/core';
import {
  AgentIcon,
  Avatar,
  Button,
  DownOutlined,
  Empty,
  Flex,
  Input,
  LogoutOutlined,
  PlusOutlined,
  Popconfirm,
  RightOutlined,
  Tooltip,
  Typography,
  UserOutlined,
} from '@plugento/ui';
import { isExternalAgent } from '../../shared/agent';
import './sessions.css';
import { formatRelativeTime, sortByUpdatedDesc } from '../../shared/format';

const ROLE_LABELS: Record<SessionRole, string> = {
  OWNER: '所有者',
  EDITOR: '编辑者',
  PARTICIPANT: '参与者',
  VIEWER: '查看者',
};

export function SessionSidebar({
  user,
  agents,
  sessions,
  selectedAgent,
  selectedAgentId,
  currentSessionId,
  collapsedAgents,
  onSelectAgent,
  onCreateSession,
  onOpenSession,
  onLeaveSession,
  onToggleAgentCollapsed,
  onLogout,
  searchQuery,
  onSearchChange,
  searchResults,
  searching,
}: {
  user: User;
  agents: Agent[];
  sessions: Session[];
  selectedAgent?: Agent;
  selectedAgentId: number | null;
  currentSessionId: number | null;
  collapsedAgents: Record<number, boolean>;
  onSelectAgent: (agentId: number) => void;
  onCreateSession: (agentId?: number) => void;
  onOpenSession: (sessionId: number) => void;
  onLeaveSession: (sessionId: number) => void;
  onToggleAgentCollapsed: (agentId: number) => void;
  onLogout: () => void;
  searchQuery: string;
  onSearchChange: (value: string) => void;
  searchResults: Session[] | null;
  searching: boolean;
}) {
  // 我的会话按 Agent 分组；共享给我的会话单独成组并显示所有者与我的角色（ADR-0034）
  const mySessions = sessions.filter((session) => !session.role || session.role === 'OWNER');
  const sharedSessions = sortByUpdatedDesc(
    sessions.filter((session) => session.role != null && session.role !== 'OWNER'),
  );
  const sessionsByAgent = new Map<number, Session[]>();
  for (const session of mySessions) {
    if (session.agentProfileId != null) {
      sessionsByAgent.set(session.agentProfileId, [...(sessionsByAgent.get(session.agentProfileId) ?? []), session]);
    }
  }
  const agentGroups = agents.map((agent) => ({
    agent,
    sessions: sortByUpdatedDesc(sessionsByAgent.get(agent.id) ?? []),
  }));
  const knownAgentIds = new Set(agents.map((agent) => agent.id));
  const orphanSessions = sortByUpdatedDesc(
    mySessions.filter((session) => session.agentProfileId == null || !knownAgentIds.has(session.agentProfileId)),
  );

  const renderSessionRow = (session: Session) => {
    const shared = session.role != null && session.role !== 'OWNER';
    return (
      <div key={session.id} className="plugento-session-row">
        <button
          type="button"
          className={`plugento-session-item${currentSessionId === session.id ? ' is-active' : ''}`}
          title={shared ? `所有者：${session.ownerName ?? '未知'}` : undefined}
          onClick={() => onOpenSession(session.id)}
        >
          <span className="plugento-session-dot" />
          <span className="plugento-session-title">{session.title || '新会话'}</span>
          {shared && (
            <span className="plugento-session-role">
              {ROLE_LABELS[session.role as SessionRole]}
              {session.ownerName ? ` · ${session.ownerName}` : ''}
            </span>
          )}
          <span className="plugento-session-time">{formatRelativeTime(session.updatedAt)}</span>
        </button>
        {shared && (
          <Popconfirm title="确认退出该共享会话？" onConfirm={() => onLeaveSession(session.id)}>
            <Button
              size="small"
              type="text"
              aria-label="退出会话"
              title="退出会话"
              icon={<LogoutOutlined />}
              className="plugento-session-leave"
            />
          </Popconfirm>
        )}
      </div>
    );
  };

  return (
    <Flex vertical gap={10} style={{ height: '100%', padding: '14px 12px' }}>
      <Flex align="center" justify="space-between" style={{ padding: '0 4px' }}>
        <Flex align="center" gap={10}>
          <Avatar shape="square" size={32} style={{ background: 'linear-gradient(135deg, #3b82f6, #1d4ed8)' }}>
            P
          </Avatar>
          <Typography.Text strong style={{ fontSize: 16 }}>
            Plugento
          </Typography.Text>
        </Flex>
        <Button type="text" size="small" icon={<LogoutOutlined />} onClick={onLogout}>
          退出
        </Button>
      </Flex>
      <Button
        type="primary"
        size="large"
        block
        className="plugento-new-session-btn"
        icon={<PlusOutlined />}
        disabled={agents.length === 0}
        title={selectedAgent ? `使用 ${selectedAgent.name} 新建会话` : '新建会话'}
        onClick={() => onCreateSession()}
      >
        新会话
      </Button>
      <Input
        size="small"
        allowClear
        value={searchQuery}
        onChange={(event) => onSearchChange(event.target.value)}
        placeholder="搜索会话历史…"
      />
      <Flex align="center" justify="space-between" className="plugento-agents-heading">
        <Typography.Text className="plugento-agents-title">Agents</Typography.Text>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          {agents.length} 个
        </Typography.Text>
      </Flex>
      <div className="plugento-conversations">
        {searchQuery.trim() ? (
          <div className="plugento-search-results">
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {searching ? '搜索中…' : `找到 ${searchResults?.length ?? 0} 个会话`}
            </Typography.Text>
            {(searchResults ?? []).length > 0 ? (
              (searchResults ?? []).map(renderSessionRow)
            ) : (
              <div className="plugento-session-empty">{searching ? '' : '没有匹配的会话'}</div>
            )}
          </div>
        ) : agentGroups.length === 0 && orphanSessions.length === 0 && sharedSessions.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有可用的 Agent" />
        ) : (
          <>
            {agentGroups.map(({ agent, sessions: agentSessions }) => {
              const isActiveAgent = selectedAgentId === agent.id;
              const collapsed = Boolean(collapsedAgents[agent.id]);
              return (
                <div key={agent.id} className={`plugento-agent-group${isActiveAgent ? ' is-active' : ''}`}>
                  <div
                    className={`plugento-agent-card${isActiveAgent ? ' is-active' : ''}`}
                    role="button"
                    tabIndex={0}
                    onClick={() => {
                      onSelectAgent(agent.id);
                      if (collapsed) onToggleAgentCollapsed(agent.id);
                    }}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter' || event.key === ' ') {
                        event.preventDefault();
                        onSelectAgent(agent.id);
                        if (collapsed) onToggleAgentCollapsed(agent.id);
                      }
                    }}
                  >
                    <AgentIcon icon={agent.icon} size={34} />
                    <div className="plugento-agent-meta">
                      <span className="plugento-agent-name">
                        <span className="plugento-agent-name-text">{agent.name}</span>
                        {isExternalAgent(agent) && <span className="plugento-agent-badge">外部</span>}
                      </span>
                      <span className="plugento-agent-count">{agentSessions.length} 个对话</span>
                    </div>
                    <Tooltip title="在该 Agent 下新建会话">
                      <Button
                        type="text"
                        size="small"
                        className="plugento-agent-action"
                        icon={<PlusOutlined />}
                        onClick={(event) => {
                          event.stopPropagation();
                          onCreateSession(agent.id);
                        }}
                      />
                    </Tooltip>
                    <Button
                      type="text"
                      size="small"
                      className="plugento-agent-action"
                      aria-label={collapsed ? '展开对话' : '收起对话'}
                      icon={collapsed ? <RightOutlined /> : <DownOutlined />}
                      onClick={(event) => {
                        event.stopPropagation();
                        onToggleAgentCollapsed(agent.id);
                      }}
                    />
                  </div>
                  {!collapsed && (
                    <div className="plugento-agent-sessions">
                      {agentSessions.length > 0 ? (
                        agentSessions.map(renderSessionRow)
                      ) : (
                        <div className="plugento-session-empty">还没有对话，点右上角 + 开始</div>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
            {orphanSessions.length > 0 && (
              <div className="plugento-agent-group">
                <div className="plugento-agent-card is-static">
                  <AgentIcon icon="🤖" size={34} />
                  <div className="plugento-agent-meta">
                    <span className="plugento-agent-name">
                      <span className="plugento-agent-name-text">其他对话</span>
                    </span>
                    <span className="plugento-agent-count">{orphanSessions.length} 个对话</span>
                  </div>
                </div>
                <div className="plugento-agent-sessions">{orphanSessions.map(renderSessionRow)}</div>
              </div>
            )}
            {sharedSessions.length > 0 && (
              <div className="plugento-agent-group plugento-shared-group">
                <div className="plugento-agent-card is-static">
                  <AgentIcon icon="👥" size={34} />
                  <div className="plugento-agent-meta">
                    <span className="plugento-agent-name">
                      <span className="plugento-agent-name-text">共享给我的</span>
                    </span>
                    <span className="plugento-agent-count">{sharedSessions.length} 个对话</span>
                  </div>
                </div>
                <div className="plugento-agent-sessions">{sharedSessions.map(renderSessionRow)}</div>
              </div>
            )}
          </>
        )}
      </div>
      <Flex align="center" gap={8} className="plugento-web-user-card" style={{ padding: '8px 10px' }}>
        <Avatar size={24} icon={<UserOutlined />} />
        <Typography.Text ellipsis style={{ fontSize: 12 }}>
          {user.displayName} · {user.role}
        </Typography.Text>
      </Flex>
    </Flex>
  );
}

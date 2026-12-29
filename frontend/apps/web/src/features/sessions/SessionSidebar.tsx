import { Suspense, lazy, useEffect, useRef } from 'react';
import type { Agent, Session, SessionRole, User } from '@plugento/core';
import {
  Avatar,
  Button,
  DownOutlined,
  EllipsisOutlined,
  Empty,
  Flex,
  Input,
  LogoutOutlined,
  PlusOutlined,
  Popconfirm,
  Popover,
  RightOutlined,
  Tooltip,
  Typography,
  UserOutlined,
} from '@plugento/ui';
import type { InputRef } from '@plugento/ui';
import { AnimatedAgentAvatar } from '@plugento/ui/avatar';
import { isExternalAgent } from '../../shared/agent';
import './sessions.css';
import { formatRelativeTime, sortByUpdatedDesc } from '../../shared/format';

const ROLE_LABELS: Record<SessionRole, string> = {
  OWNER: '所有者',
  EDITOR: '编辑者',
  PARTICIPANT: '参与者',
  VIEWER: '查看者',
};

// 用户菜单（主题定制 + 退出登录）按需懒加载，不占工作台首屏体积预算
const UserMenuPanel = lazy(() =>
  import('../../shared/theme/UserMenuPanel').then((module) => ({ default: module.UserMenuPanel })),
);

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
  const searchRef = useRef<InputRef>(null);
  const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        searchRef.current?.focus();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  // 可见会话组装为分支树：分支缩进挂在父会话下（含跨用户继承可见的分支），根会话再分「我的 / 共享给我的」分组（ADR-0034/0055）
  const visibleIds = new Set(sessions.map((session) => session.id));
  const branchesByParent = new Map<number, Session[]>();
  for (const session of sessions) {
    if (session.parentSessionId != null) {
      const list = branchesByParent.get(session.parentSessionId) ?? [];
      list.push(session);
      branchesByParent.set(session.parentSessionId, list);
    }
  }
  for (const [parentId, list] of branchesByParent) {
    branchesByParent.set(parentId, sortByUpdatedDesc(list));
  }
  const roots = sessions.filter(
    (session) => session.parentSessionId == null || !visibleIds.has(session.parentSessionId),
  );
  const myRoots = roots.filter((session) => !session.role || session.role === 'OWNER');
  const sharedRoots = sortByUpdatedDesc(roots.filter((session) => session.role != null && session.role !== 'OWNER'));
  const sessionsByAgent = new Map<number, Session[]>();
  for (const session of myRoots) {
    if (session.agentProfileId != null) {
      sessionsByAgent.set(session.agentProfileId, [...(sessionsByAgent.get(session.agentProfileId) ?? []), session]);
    }
  }
  const countTree = (session: Session): number =>
    1 + (branchesByParent.get(session.id) ?? []).reduce((total, child) => total + countTree(child), 0);
  const agentGroups = agents.map((agent) => {
    const agentRoots = sortByUpdatedDesc(sessionsByAgent.get(agent.id) ?? []);
    return {
      agent,
      roots: agentRoots,
      count: agentRoots.reduce((total, root) => total + countTree(root), 0),
    };
  });
  const knownAgentIds = new Set(agents.map((agent) => agent.id));
  const orphanRoots = sortByUpdatedDesc(
    myRoots.filter((session) => session.agentProfileId == null || !knownAgentIds.has(session.agentProfileId)),
  );
  const orphanCount = orphanRoots.reduce((total, root) => total + countTree(root), 0);
  const sharedCount = sharedRoots.reduce((total, root) => total + countTree(root), 0);

  const renderSessionRow = (session: Session) => {
    const shared = session.role != null && session.role !== 'OWNER';
    const isBranch = session.parentSessionId != null;
    const merged = session.branchStatus === 'MERGED';
    return (
      <div key={session.id} className="plugento-session-row">
        <button
          type="button"
          className={`plugento-session-item${currentSessionId === session.id ? ' is-active' : ''}${isBranch ? ' is-branch' : ''}`}
          title={shared ? `所有者：${session.ownerName ?? '未知'}` : undefined}
          onClick={() => onOpenSession(session.id)}
        >
          <span className="plugento-session-dot" />
          <span className="plugento-session-title">{session.title || '新会话'}</span>
          {isBranch && (
            <span className={`plugento-session-branch-tag${merged ? ' is-merged' : ''}`}>
              {merged ? '已采纳' : '分支'}
            </span>
          )}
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

  const renderSessionTree = (session: Session) => {
    const children = branchesByParent.get(session.id) ?? [];
    return (
      <div key={session.id} className="plugento-session-tree">
        {renderSessionRow(session)}
        {children.length > 0 && <div className="plugento-session-branches">{children.map(renderSessionTree)}</div>}
      </div>
    );
  };

  return (
    <Flex vertical gap="var(--pl-space-8)" className="plugento-sidebar">
      <div className="plugento-sidebar-top">
        <div className="plugento-brand">
          <span className="plugento-brand-mark" aria-hidden="true">
            P
          </span>
          <span className="plugento-brand-name">Plugento</span>
        </div>
      </div>
      <Button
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
        ref={searchRef}
        size="small"
        allowClear
        className="plugento-search-input"
        value={searchQuery}
        onChange={(event) => onSearchChange(event.target.value)}
        placeholder="搜索会话历史…"
        suffix={<kbd className="plugento-search-kbd">{isMac ? '⌘K' : 'Ctrl K'}</kbd>}
      />
      <Flex align="center" justify="space-between" className="plugento-agents-heading">
        <Typography.Text className="plugento-agents-title">智能体</Typography.Text>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          {agents.length} 个
        </Typography.Text>
      </Flex>
      <div className="plugento-conversations">
        {searchQuery.trim() ? (
          <div className="plugento-search-results">
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              {searching ? '搜索中…' : `找到 ${searchResults?.length ?? 0} 个会话`}
            </Typography.Text>
            {(searchResults ?? []).length > 0 ? (
              (searchResults ?? []).map(renderSessionRow)
            ) : (
              <div className="plugento-session-empty">{searching ? '' : '没有匹配的会话'}</div>
            )}
          </div>
        ) : agentGroups.length === 0 && orphanRoots.length === 0 && sharedRoots.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有可用的 Agent" />
        ) : (
          <>
            {agentGroups.map(({ agent, roots: agentRoots, count }) => {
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
                    <AnimatedAgentAvatar icon={agent.icon} avatar={agent.avatar} size={26} />
                    <div className="plugento-agent-meta">
                      <span className="plugento-agent-name">
                        <span className="plugento-agent-name-text">{agent.name}</span>
                        {isExternalAgent(agent) && <span className="plugento-agent-badge">外部</span>}
                      </span>
                      <span className="plugento-agent-count">{count} 个对话</span>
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
                      {agentRoots.length > 0 ? (
                        agentRoots.map(renderSessionTree)
                      ) : (
                        <div className="plugento-session-empty">还没有对话，点右上角 + 开始</div>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
            {orphanRoots.length > 0 && (
              <div className="plugento-agent-group">
                <div className="plugento-agent-card is-static">
                  <AnimatedAgentAvatar icon="🤖" size={26} />
                  <div className="plugento-agent-meta">
                    <span className="plugento-agent-name">
                      <span className="plugento-agent-name-text">其他对话</span>
                    </span>
                    <span className="plugento-agent-count">{orphanCount} 个对话</span>
                  </div>
                </div>
                <div className="plugento-agent-sessions">{orphanRoots.map(renderSessionTree)}</div>
              </div>
            )}
            {sharedRoots.length > 0 && (
              <div className="plugento-agent-group plugento-shared-group">
                <div className="plugento-agent-card is-static">
                  {/* 共享会话分组不是单 Agent，用不同外观与「其他对话」区分 */}
                  <AnimatedAgentAvatar
                    icon="👥"
                    avatar={{ shape: 'cloud', color: 'purple', material: 'flat', expression: 'smile' }}
                    size={26}
                  />
                  <div className="plugento-agent-meta">
                    <span className="plugento-agent-name">
                      <span className="plugento-agent-name-text">共享给我的</span>
                    </span>
                    <span className="plugento-agent-count">{sharedCount} 个对话</span>
                  </div>
                </div>
                <div className="plugento-agent-sessions">{sharedRoots.map(renderSessionTree)}</div>
              </div>
            )}
          </>
        )}
      </div>
      <Popover
        trigger="click"
        placement="topLeft"
        content={
          <Suspense fallback={null}>
            <UserMenuPanel userName={user.displayName} role={user.role} onLogout={onLogout} />
          </Suspense>
        }
      >
        <button type="button" className="plugento-user-menu-trigger" aria-label="用户菜单">
          <Avatar size={24} icon={<UserOutlined />} />
          <span className="plugento-user-menu-trigger-name">{user.displayName}</span>
          <EllipsisOutlined className="plugento-user-menu-trigger-more" />
        </button>
      </Popover>
    </Flex>
  );
}

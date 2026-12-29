import { useState, type ReactNode } from 'react';
import type { Agent, SessionPresence, SessionRole } from '@plugento/core';
import {
  Badge,
  Button,
  EllipsisOutlined,
  Modal,
  Popconfirm,
  Popover,
  ShareAltOutlined,
  Tooltip,
  UserOutlined,
} from '@plugento/ui';
import { AnimatedAgentAvatar, type AgentAvatarMotionState } from '@plugento/ui/avatar';

export function ChatHeader({
  sessionTitle,
  currentAgent,
  currentAgentIsExternal,
  avatarState,
  skillName,
  knowledgeLabel,
  knowledgeEnabled,
  currentSessionId,
  role,
  memberCount,
  presence,
  summaryRefreshing,
  busy,
  contextBusy,
  onOpenMemory,
  onRefreshSummary,
  onResetContext,
  onCompactContext,
  onForkSession,
  onShare,
  isBranch,
  branchStatus,
  branchParentTitle,
  branchTokenLimitM,
  canMergeBranch,
  onOpenParent,
  onMergeBranch,
  headerExtra,
}: {
  sessionTitle?: string;
  currentAgent?: Agent;
  currentAgentIsExternal: boolean;
  /** 当前 Agent 运行状态，驱动动效头像（空闲/思考/工具执行/流式输出） */
  avatarState?: AgentAvatarMotionState;
  skillName: (key: string) => string;
  /** 当前 Agent 绑定的知识库展示文案（如「知识库：差旅报销制度」），为空不展示 */
  knowledgeLabel?: string;
  knowledgeEnabled: boolean;
  currentSessionId: number | null;
  role: SessionRole;
  memberCount: number;
  presence: SessionPresence;
  summaryRefreshing: boolean;
  busy: boolean;
  contextBusy: boolean;
  onOpenMemory: () => void;
  onRefreshSummary: () => void;
  onResetContext: () => void;
  onCompactContext: () => void;
  onForkSession: () => void;
  onShare: () => void;
  isBranch?: boolean;
  branchStatus?: string | null;
  branchParentTitle?: string;
  branchTokenLimitM?: number | null;
  canMergeBranch?: boolean;
  onOpenParent?: () => void;
  onMergeBranch?: () => void;
  /** 宿主头部扩展（如站内通知铃铛），由 App 注入 */
  headerExtra?: ReactNode;
}) {
  const contextDisabled = busy || contextBusy;
  // 角色裁剪（ADR-0034）：上下文生命周期操作 Editor+；刷新纪要 Participant+；分享仅 Owner
  const canEdit = role === 'OWNER' || role === 'EDITOR';
  const canParticipate = role !== 'VIEWER';
  const subtitleLead = isBranch ? `来自主线「${branchParentTitle ?? '主线会话'}」` : '';
  const agentText = currentAgent
    ? `${currentAgent.name} · ${currentAgent.category}${
        currentAgentIsExternal
          ? ` · 外部 Agent · 底座：${currentAgent.runtimeKind ?? 'DOCKER'}`
          : currentAgent.skillKeys.length > 0
            ? ` · 技能：${currentAgent.skillKeys.map(skillName).join(' / ')}`
            : ''
      }${knowledgeLabel ? ` · ${knowledgeLabel}` : ''}`
    : '企业 Agent 工作台';

  const [moreOpen, setMoreOpen] = useState(false);

  // Fluent 2 命令栏（ADR-0059）：次要操作收进「⋯」菜单（复用 Popover，不引入 Menu 依赖），清空上下文改用确认弹窗
  const moreActions: Array<{ key: string; label: string; danger?: boolean; disabled?: boolean; onSelect: () => void }> =
    [];
  if (currentSessionId && canEdit) {
    moreActions.push(
      {
        key: 'reset',
        label: '清空上下文',
        danger: true,
        disabled: contextDisabled,
        onSelect: () =>
          Modal.confirm({
            title: '确认清空当前上下文？',
            content: '历史记录会保留',
            okText: '清空',
            cancelText: '取消',
            okButtonProps: { danger: true },
            onOk: onResetContext,
          }),
      },
      {
        key: 'compact',
        label: contextBusy ? '压缩上下文中…' : '压缩上下文',
        disabled: contextDisabled,
        onSelect: onCompactContext,
      },
      { key: 'fork', label: '创建分支', disabled: contextDisabled, onSelect: onForkSession },
    );
  }
  if (knowledgeEnabled) {
    moreActions.push({ key: 'memory', label: '记忆', onSelect: onOpenMemory });
    if (currentSessionId && canParticipate) {
      moreActions.push({
        key: 'summary',
        label: summaryRefreshing ? '刷新纪要中…' : '刷新纪要',
        disabled: summaryRefreshing,
        onSelect: onRefreshSummary,
      });
    }
  }

  return (
    <>
      <div className="plugento-chat-heading">
        {currentAgent && (
          <span className="plugento-chat-avatar" aria-hidden="true">
            <AnimatedAgentAvatar icon={currentAgent.icon} avatar={currentAgent.avatar} size={40} state={avatarState} />
          </span>
        )}
        <div className="plugento-chat-heading-text">
          <div className="plugento-chat-title-row">
            <span className="plugento-chat-title">{sessionTitle ?? '智能会话'}</span>
            {isBranch && (
              <span
                className={`plugento-branch-chip${branchStatus === 'MERGED' ? ' is-merged' : ''}`}
                title={
                  branchTokenLimitM != null && branchTokenLimitM > 0
                    ? `分支独立 Token 配额：${branchTokenLimitM} M`
                    : undefined
                }
              >
                {branchStatus === 'MERGED' ? '分支 · 已采纳' : '分支'}
                {branchTokenLimitM != null && branchTokenLimitM > 0 ? ` · 限额 ${branchTokenLimitM} M` : ''}
              </span>
            )}
            <Badge
              className="plugento-chat-status"
              status={busy ? 'processing' : 'success'}
              text={busy ? '运行中' : '就绪'}
            />
          </div>
          <div className="plugento-chat-subtitle">
            <span className="plugento-chat-subtitle-text">
              {subtitleLead ? `${subtitleLead} · ` : ''}
              {agentText}
            </span>
          </div>
        </div>
      </div>
      <div className="plugento-chat-actions">
        {headerExtra}
        {isBranch && onOpenParent && (
          <Button size="small" type="text" onClick={onOpenParent}>
            返回主线
          </Button>
        )}
        {isBranch && branchStatus !== 'MERGED' && canMergeBranch && onMergeBranch && (
          <Popconfirm
            title="确认把该分支的成果采纳到主线？将在主线时间线追加采纳摘要，分支标记为已采纳。"
            onConfirm={onMergeBranch}
            disabled={contextDisabled}
          >
            <Button size="small" type="primary" loading={contextBusy} disabled={contextDisabled}>
              采纳到主线
            </Button>
          </Popconfirm>
        )}
        {currentSessionId && (
          <Tooltip title="当前会话成员数（所有者 / 编辑者 / 参与者 / 查看者）">
            <span className="plugento-chat-stat">
              <UserOutlined />
              {`${memberCount} 位成员`}
            </span>
          </Tooltip>
        )}
        {currentSessionId && presence.count > 0 && (
          <Tooltip title={presence.names.length > 0 ? `当前在线：${presence.names.join('、')}` : '当前在线人数'}>
            <span className="plugento-chat-stat">
              <span className="plugento-presence-dot" aria-hidden="true" />
              {`${presence.count} 人在线`}
            </span>
          </Tooltip>
        )}
        {currentSessionId && role === 'OWNER' && (
          <Button size="small" icon={<ShareAltOutlined />} onClick={onShare}>
            分享
          </Button>
        )}
        {moreActions.length > 0 && (
          <Popover
            trigger="click"
            placement="bottomRight"
            open={moreOpen}
            onOpenChange={setMoreOpen}
            content={
              <div className="plugento-chat-menu" role="menu">
                {moreActions.map((action) => (
                  <button
                    key={action.key}
                    type="button"
                    role="menuitem"
                    className={`plugento-chat-menu-item${action.danger ? ' is-danger' : ''}`}
                    disabled={action.disabled}
                    onClick={() => {
                      setMoreOpen(false);
                      action.onSelect();
                    }}
                  >
                    {action.label}
                  </button>
                ))}
              </div>
            }
          >
            <Button size="small" type="text" icon={<EllipsisOutlined />} aria-label="更多操作" title="更多操作" />
          </Popover>
        )}
      </div>
    </>
  );
}

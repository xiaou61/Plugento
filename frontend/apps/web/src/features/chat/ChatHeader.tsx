import type { ReactNode } from 'react';
import type { Agent, SessionPresence, SessionRole } from '@plugento/core';
import { AgentIcon, Badge, Button, Popconfirm, Segmented, Space, Tooltip, Typography } from '@plugento/ui';
import type { WorkMode } from '../../shared/workMode';

export function ChatHeader({
  sessionTitle,
  currentAgent,
  currentAgentIsExternal,
  skillName,
  knowledgeEnabled,
  currentSessionId,
  role,
  memberCount,
  presence,
  summaryRefreshing,
  busy,
  contextBusy,
  workMode,
  onWorkModeChange,
  onOpenMemory,
  onRefreshSummary,
  onResetContext,
  onCompactContext,
  onForkSession,
  onShare,
  headerExtra,
}: {
  sessionTitle?: string;
  currentAgent?: Agent;
  currentAgentIsExternal: boolean;
  skillName: (key: string) => string;
  knowledgeEnabled: boolean;
  currentSessionId: number | null;
  role: SessionRole;
  memberCount: number;
  presence: SessionPresence;
  summaryRefreshing: boolean;
  busy: boolean;
  contextBusy: boolean;
  workMode: WorkMode;
  onWorkModeChange: (mode: WorkMode) => void;
  onOpenMemory: () => void;
  onRefreshSummary: () => void;
  onResetContext: () => void;
  onCompactContext: () => void;
  onForkSession: () => void;
  onShare: () => void;
  /** 宿主头部扩展（如站内通知铃铛），由 App 注入 */
  headerExtra?: ReactNode;
}) {
  const contextDisabled = busy || contextBusy;
  // 角色裁剪（ADR-0034）：上下文生命周期操作 Editor+；刷新纪要 Participant+；分享仅 Owner
  const canEdit = role === 'OWNER' || role === 'EDITOR';
  const canParticipate = role !== 'VIEWER';
  return (
    <>
      <div>
        <Typography.Text strong style={{ fontSize: 15 }}>
          {sessionTitle ?? '智能会话'}
        </Typography.Text>
        <div>
          {currentAgent ? (
            <Space size={6}>
              <AgentIcon icon={currentAgent.icon} size={18} />
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {currentAgent.name} · {currentAgent.category}
                {currentAgentIsExternal
                  ? ` · 外部 Agent · 底座：${currentAgent.runtimeKind ?? 'DOCKER'}`
                  : currentAgent.skillKeys.length > 0
                    ? ` · 技能：${currentAgent.skillKeys.map(skillName).join(' / ')}`
                    : ''}
              </Typography.Text>
            </Space>
          ) : (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              企业 Agent 工作台
            </Typography.Text>
          )}
        </div>
      </div>
      <Space size={8}>
        {headerExtra}
        {currentSessionId && canEdit && (
          <>
            <Popconfirm
              title="确认清空当前上下文？历史记录会保留"
              onConfirm={onResetContext}
              disabled={contextDisabled}
            >
              <Button size="small" type="text" loading={contextBusy} disabled={contextDisabled}>
                清空上下文
              </Button>
            </Popconfirm>
            <Button
              size="small"
              type="text"
              loading={contextBusy}
              disabled={contextDisabled}
              onClick={onCompactContext}
            >
              压缩上下文
            </Button>
            <Button size="small" type="text" loading={contextBusy} disabled={contextDisabled} onClick={onForkSession}>
              分叉会话
            </Button>
          </>
        )}
        {currentSessionId && (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            成员 {memberCount}
          </Typography.Text>
        )}
        {currentSessionId && presence.count > 0 && (
          <Tooltip title={presence.names.join('、')}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {`在线 ${presence.count}`}
            </Typography.Text>
          </Tooltip>
        )}
        {currentSessionId && role === 'OWNER' && (
          <Button size="small" type="text" onClick={onShare}>
            分享
          </Button>
        )}
        {knowledgeEnabled && (
          <>
            <Button size="small" type="text" onClick={onOpenMemory}>
              记忆
            </Button>
            {currentSessionId && canParticipate && (
              <Button size="small" type="text" loading={summaryRefreshing} onClick={onRefreshSummary}>
                刷新纪要
              </Button>
            )}
          </>
        )}
        <Segmented
          size="small"
          value={workMode}
          onChange={(value) => onWorkModeChange(value as WorkMode)}
          options={[
            { label: '办公模式', value: 'office' },
            { label: '编码模式', value: 'code' },
          ]}
        />
        <Badge status={busy ? 'processing' : 'success'} text={busy ? '运行中' : '就绪'} />
      </Space>
    </>
  );
}

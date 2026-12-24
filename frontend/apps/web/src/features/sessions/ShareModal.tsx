import { useEffect, useState } from 'react';
import type { MemberDirectoryItem, SessionMembersView } from '@plugento/core';
import { Button, Flex, Input, Modal, Select, Typography } from '@plugento/ui';
import { sessionsApi } from './api';

const ASSIGNABLE_ROLES = [
  { value: 'EDITOR', label: '编辑者' },
  { value: 'PARTICIPANT', label: '参与者' },
  { value: 'VIEWER', label: '查看者' },
];

const ROLE_LABELS: Record<string, string> = {
  OWNER: '所有者',
  EDITOR: '编辑者',
  PARTICIPANT: '参与者',
  VIEWER: '查看者',
};

/** 分享会话弹窗（仅 Owner 打开）：复制深链、搜索同工作区成员、改角色与移除（ADR-0034）。 */
export function ShareModal({
  open,
  token,
  sessionId,
  onClose,
  onError,
  onChanged,
}: {
  open: boolean;
  token: string;
  sessionId: number;
  onClose: () => void;
  onError: (message: string) => void;
  onChanged: () => void;
}) {
  const [members, setMembers] = useState<SessionMembersView | null>(null);
  const [query, setQuery] = useState('');
  const [candidates, setCandidates] = useState<MemberDirectoryItem[]>([]);
  const [addRoles, setAddRoles] = useState<Record<number, string>>({});
  const [copied, setCopied] = useState(false);
  const link = `${window.location.origin}/chat/${sessionId}`;

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    sessionsApi
      .members(token, sessionId)
      .then((view) => {
        if (!cancelled) setMembers(view);
      })
      .catch((e) => {
        if (!cancelled) onError(e instanceof Error ? e.message : '加载会话成员失败');
      });
    return () => {
      cancelled = true;
    };
  }, [open, token, sessionId]);

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    const timer = window.setTimeout(() => {
      sessionsApi
        .directory(token, query.trim())
        .then((items) => {
          if (!cancelled) setCandidates(items);
        })
        .catch(() => {
          if (!cancelled) setCandidates([]);
        });
    }, 300);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [open, query, token]);

  async function copyLink() {
    try {
      await navigator.clipboard.writeText(link);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // 剪贴板不可用时不改变状态
    }
  }

  async function addMember(userId: number) {
    try {
      const view = await sessionsApi.addMember(token, sessionId, userId, addRoles[userId] ?? 'PARTICIPANT');
      setMembers(view);
      onChanged();
    } catch (e) {
      onError(e instanceof Error ? e.message : '添加成员失败');
    }
  }

  async function changeRole(userId: number, role: string) {
    try {
      const view = await sessionsApi.updateMember(token, sessionId, userId, role);
      setMembers(view);
      onChanged();
    } catch (e) {
      onError(e instanceof Error ? e.message : '修改成员角色失败');
    }
  }

  async function removeMember(userId: number) {
    try {
      await sessionsApi.removeMember(token, sessionId, userId);
      const view = await sessionsApi.members(token, sessionId);
      setMembers(view);
      onChanged();
    } catch (e) {
      onError(e instanceof Error ? e.message : '移除成员失败');
    }
  }

  const memberIds = new Set((members?.members ?? []).map((member) => member.userId));
  const addable = candidates.filter((item) => item.id !== members?.owner.userId && !memberIds.has(item.id));

  return (
    <Modal open={open} title="分享会话" footer={null} width={560} onCancel={onClose}>
      <Flex vertical gap={12}>
        <Flex gap={8} align="center">
          <Input readOnly value={link} aria-label="分享链接" />
          <Button onClick={() => void copyLink()}>{copied ? '已复制' : '复制链接'}</Button>
        </Flex>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          仅本工作区成员可访问；打开链接后需先登录，并被加入会话成员后才能查看。
        </Typography.Text>

        <div>
          <Typography.Text strong>添加成员</Typography.Text>
          <Input
            size="small"
            allowClear
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="搜索本工作区成员…"
            style={{ marginTop: 6 }}
          />
          <Flex vertical gap={6} style={{ marginTop: 8 }}>
            {addable.map((item) => (
              <Flex key={item.id} align="center" justify="space-between" gap={8}>
                <Typography.Text>{item.displayName}</Typography.Text>
                <Flex gap={6} align="center">
                  <Select
                    size="small"
                    value={addRoles[item.id] ?? 'PARTICIPANT'}
                    options={ASSIGNABLE_ROLES}
                    onChange={(value) => setAddRoles((prev) => ({ ...prev, [item.id]: String(value) }))}
                    style={{ width: 96 }}
                  />
                  <Button size="small" type="primary" onClick={() => void addMember(item.id)}>
                    添加
                  </Button>
                </Flex>
              </Flex>
            ))}
            {query.trim() && addable.length === 0 && (
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                没有可添加的匹配成员
              </Typography.Text>
            )}
          </Flex>
        </div>

        <div>
          <Typography.Text strong>已共享成员</Typography.Text>
          <Flex vertical gap={6} style={{ marginTop: 8 }}>
            {members && (
              <Flex align="center" justify="space-between" gap={8}>
                <Typography.Text>{members.owner.displayName ?? `用户 ${members.owner.userId}`}</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {ROLE_LABELS.OWNER}
                </Typography.Text>
              </Flex>
            )}
            {(members?.members ?? []).map((member) => (
              <Flex key={member.userId} align="center" justify="space-between" gap={8}>
                <Typography.Text>{member.displayName ?? `用户 ${member.userId}`}</Typography.Text>
                <Flex gap={6} align="center">
                  <Select
                    size="small"
                    value={member.role}
                    options={ASSIGNABLE_ROLES}
                    onChange={(value) => void changeRole(member.userId, String(value))}
                    style={{ width: 96 }}
                  />
                  <Button size="small" type="text" danger onClick={() => void removeMember(member.userId)}>
                    移除
                  </Button>
                </Flex>
              </Flex>
            ))}
            {members && members.members.length === 0 && (
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                还没有共享给其他成员
              </Typography.Text>
            )}
          </Flex>
        </div>
      </Flex>
    </Modal>
  );
}

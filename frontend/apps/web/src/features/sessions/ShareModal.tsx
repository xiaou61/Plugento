import { useEffect, useState } from 'react';
import type { MemberDirectoryItem, SessionMembersView, SessionShareLink } from '@plugento/core';
import { Button, Flex, Input, Modal, Popconfirm, Select, Switch, Tag, Typography } from '@plugento/ui';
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

const EXPIRY_OPTIONS = [
  { value: 1, label: '1 小时' },
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
];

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
  const [allScope, setAllScope] = useState(false);
  const [links, setLinks] = useState<SessionShareLink[]>([]);
  const [expiresHours, setExpiresHours] = useState(24);
  const [createdUrl, setCreatedUrl] = useState('');
  const [createdCopied, setCreatedCopied] = useState(false);
  const [creating, setCreating] = useState(false);
  const link = `${window.location.origin}/chat/${sessionId}`;

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setCreatedUrl('');
    setCreatedCopied(false);
    sessionsApi
      .members(token, sessionId)
      .then((view) => {
        if (!cancelled) setMembers(view);
      })
      .catch((e) => {
        if (!cancelled) onError(e instanceof Error ? e.message : '加载会话成员失败');
      });
    sessionsApi
      .shareLinks(token, sessionId)
      .then((list) => {
        if (!cancelled) setLinks(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (!cancelled) setLinks([]);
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
        .directory(token, query.trim(), allScope ? 'all' : 'workspace')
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
  }, [open, query, token, allScope]);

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

  async function createShareLink() {
    setCreating(true);
    try {
      const result = await sessionsApi.createShareLink(token, sessionId, expiresHours);
      setLinks((prev) => [result.link, ...prev]);
      const url = `${window.location.origin}${result.path}`;
      setCreatedUrl(url);
      let copied = false;
      try {
        await navigator.clipboard.writeText(url);
        copied = true;
      } catch {
        // 剪贴板不可用时仍展示链接供手动复制
      }
      setCreatedCopied(copied);
    } catch (e) {
      onError(e instanceof Error ? e.message : '创建公开分享链接失败');
    } finally {
      setCreating(false);
    }
  }

  async function revokeShareLink(linkId: number) {
    try {
      await sessionsApi.revokeShareLink(token, sessionId, linkId);
      setLinks((prev) => prev.filter((entry) => entry.id !== linkId));
    } catch (e) {
      onError(e instanceof Error ? e.message : '撤销公开分享链接失败');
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

  async function transferOwner(userId: number) {
    try {
      await sessionsApi.transferOwner(token, sessionId, userId);
      onChanged();
      onClose();
    } catch (e) {
      onError(e instanceof Error ? e.message : '转移所有者失败');
    }
  }

  const memberIds = new Set((members?.members ?? []).map((member) => member.userId));
  const addable = candidates.filter((item) => item.id !== members?.owner.userId && !memberIds.has(item.id));

  return (
    <Modal open={open} title="分享会话" footer={null} width={560} onCancel={onClose}>
      <Flex vertical gap="var(--pl-space-12)">
        <Flex gap="var(--pl-space-8)" align="center">
          <Input readOnly value={link} aria-label="分享链接" />
          <Button onClick={() => void copyLink()}>{copied ? '已复制' : '复制链接'}</Button>
        </Flex>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          打开链接后需先登录，并被加入会话成员后才能查看；成员在会话内实时看到同一条时间线。
        </Typography.Text>

        <div>
          <Flex align="center" justify="space-between">
            <Typography.Text strong>添加成员</Typography.Text>
            <Flex align="center" gap="var(--pl-space-8)">
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                跨工作区搜索
              </Typography.Text>
              <Switch size="small" checked={allScope} onChange={setAllScope} aria-label="跨工作区搜索" />
            </Flex>
          </Flex>
          <Input
            size="small"
            allowClear
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder={allScope ? '搜索全部工作区成员…' : '搜索本工作区成员…'}
            style={{ marginTop: 'var(--pl-space-8)' }}
          />
          <Flex vertical gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-8)' }}>
            {addable.map((item) => (
              <Flex key={item.id} align="center" justify="space-between" gap="var(--pl-space-8)">
                <Typography.Text>{item.displayName}</Typography.Text>
                <Flex gap="var(--pl-space-8)" align="center">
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
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                没有可添加的匹配成员
              </Typography.Text>
            )}
          </Flex>
        </div>

        <div>
          <Typography.Text strong>免登录公开分享（只读）</Typography.Text>
          <Flex gap="var(--pl-space-8)" align="center" style={{ marginTop: 'var(--pl-space-8)' }}>
            <Select
              size="small"
              value={expiresHours}
              options={EXPIRY_OPTIONS}
              onChange={(value) => setExpiresHours(Number(value))}
              style={{ width: 110 }}
              aria-label="链接有效期"
            />
            <Button size="small" type="primary" loading={creating} onClick={() => void createShareLink()}>
              生成分享链接
            </Button>
          </Flex>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            任何拿到链接的人无需登录即可只读查看会话时间线，可随时撤销。
          </Typography.Text>
          {createdUrl && (
            <Flex gap="var(--pl-space-8)" align="center" style={{ marginTop: 'var(--pl-space-8)' }}>
              <Input size="small" readOnly value={createdUrl} aria-label="公开分享链接" />
              <Tag color="green">{createdCopied ? '已生成并复制' : '已生成，请手动复制'}</Tag>
            </Flex>
          )}
          <Flex vertical gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-8)' }}>
            {links.map((entry) => (
              <Flex key={entry.id} align="center" justify="space-between" gap="var(--pl-space-8)">
                <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {entry.tokenPrefix}… · 到期 {new Date(entry.expiresAt).toLocaleString()}
                </Typography.Text>
                <Button size="small" type="text" danger onClick={() => void revokeShareLink(entry.id)}>
                  撤销
                </Button>
              </Flex>
            ))}
            {links.length === 0 && (
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                暂无公开分享链接
              </Typography.Text>
            )}
          </Flex>
        </div>

        <div>
          <Typography.Text strong>已共享成员</Typography.Text>
          <Flex vertical gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-8)' }}>
            {members && (
              <Flex align="center" justify="space-between" gap="var(--pl-space-8)">
                <Typography.Text>{members.owner.displayName ?? `用户 ${members.owner.userId}`}</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {ROLE_LABELS.OWNER}
                </Typography.Text>
              </Flex>
            )}
            {(members?.members ?? []).map((member) => (
              <Flex key={member.userId} align="center" justify="space-between" gap="var(--pl-space-8)">
                <Typography.Text>{member.displayName ?? `用户 ${member.userId}`}</Typography.Text>
                <Flex gap="var(--pl-space-8)" align="center">
                  <Select
                    size="small"
                    value={member.role}
                    options={ASSIGNABLE_ROLES}
                    onChange={(value) => void changeRole(member.userId, String(value))}
                    style={{ width: 96 }}
                  />
                  <Popconfirm
                    title={`确认将会话所有者转让给 ${member.displayName ?? `用户 ${member.userId}`}？转让后你将成为编辑者`}
                    onConfirm={() => void transferOwner(member.userId)}
                  >
                    <Button size="small" type="text">
                      设为所有者
                    </Button>
                  </Popconfirm>
                  <Button size="small" type="text" danger onClick={() => void removeMember(member.userId)}>
                    移除
                  </Button>
                </Flex>
              </Flex>
            ))}
            {members && members.members.length === 0 && (
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                还没有共享给其他成员
              </Typography.Text>
            )}
          </Flex>
        </div>
      </Flex>
    </Modal>
  );
}

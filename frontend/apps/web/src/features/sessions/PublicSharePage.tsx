import { useEffect, useMemo, useState } from 'react';
import { useParams } from 'react-router-dom';
import type { PublicSharedSession, SessionEvent } from '@plugento/core';
import { Alert, Empty, Flex, Spin, Typography } from '@plugento/ui';
import { TimelineView, buildTimeline } from '../../SessionTimeline';

function legacyEvents(detail: PublicSharedSession): SessionEvent[] {
  return detail.messages.map((message, index) => ({
    id: -(index + 1),
    runId: null,
    seq: 0,
    type: message.role === 'USER' ? 'USER_MESSAGE' : 'ASSISTANT_MESSAGE',
    payload: JSON.stringify({ content: message.content }),
    createdAt: message.createdAt,
  }));
}

/** 免登录公开分享只读页：凭 token 读取，无任何写入口与成员信息。 */
export function PublicSharePage() {
  const { token: shareToken } = useParams();
  const [detail, setDetail] = useState<PublicSharedSession | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (!shareToken) return;
    let cancelled = false;
    setLoading(true);
    setError('');
    fetch(`/api/v1/public/shares/${encodeURIComponent(shareToken)}`)
      .then(async (response) => {
        if (!response.ok) throw new Error(response.status === 404 ? '分享链接不存在、已撤销或已过期' : '加载失败');
        return (await response.json()) as PublicSharedSession;
      })
      .then((data) => {
        if (!cancelled) setDetail(data);
      })
      .catch((e: unknown) => {
        if (!cancelled) setError(e instanceof Error ? e.message : '加载失败');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [shareToken]);

  const items = useMemo(() => {
    if (!detail) return [];
    const events = detail.events ?? [];
    return buildTimeline(events.length > 0 ? events : legacyEvents(detail));
  }, [detail]);

  return (
    <div style={{ minHeight: '100vh', background: 'var(--pl-bg)', padding: 'var(--pl-space-32) var(--pl-space-16)' }}>
      <div
        style={{
          maxWidth: 860,
          margin: '0 auto',
          background: 'var(--pl-surface)',
          border: '1px solid var(--pl-border)',
          borderRadius: 'var(--pl-radius-lg)',
          padding: 'var(--pl-space-24)',
        }}
      >
        {loading ? (
          <Flex align="center" justify="center" style={{ minHeight: 240 }}>
            <Spin />
          </Flex>
        ) : error ? (
          <Flex align="center" justify="center" style={{ minHeight: 240 }}>
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={error} />
          </Flex>
        ) : detail ? (
          <>
            <Flex align="center" justify="space-between" style={{ marginBottom: 'var(--pl-space-4)' }}>
              <Typography.Title level={4} style={{ margin: 0 }}>
                {detail.title || '共享会话'}
              </Typography.Title>
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                只读分享 · 更新于 {new Date(detail.updatedAt).toLocaleString()}
              </Typography.Text>
            </Flex>
            <Alert
              type="info"
              showIcon
              message="这是只读分享页面：内容由会话所有者公开分享，无法在此继续对话。"
              style={{ marginBottom: 'var(--pl-space-16)' }}
            />
            <TimelineView items={items} workMode="office" />
          </>
        ) : null}
      </div>
    </div>
  );
}

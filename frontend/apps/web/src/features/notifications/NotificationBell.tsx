import { useCallback, useEffect, useState } from 'react';
import type { NotificationView } from '@plugento/core';
import { Badge, BellOutlined, Button, Empty, Flex, List, Popover, Typography } from '@plugento/ui';
import { notificationsApi } from './api';

const POLL_INTERVAL_MS = 30_000;

/** 站内通知铃铛：未读角标 + 通知列表（@提及 / 会话共享），点击定位会话。 */
export function NotificationBell({
  token,
  onOpenSession,
  onError,
}: {
  token: string;
  onOpenSession: (sessionId: number) => void;
  onError: (message: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const [unread, setUnread] = useState(0);
  const [items, setItems] = useState<NotificationView[]>([]);
  const [loading, setLoading] = useState(false);

  const refreshUnread = useCallback(() => {
    notificationsApi
      .unreadCount(token)
      .then((result) => setUnread(Number(result.count ?? 0)))
      .catch(() => {
        // 轮询失败静默，不打断工作台
      });
  }, [token]);

  useEffect(() => {
    refreshUnread();
    const timer = window.setInterval(refreshUnread, POLL_INTERVAL_MS);
    return () => window.clearInterval(timer);
  }, [refreshUnread]);

  const loadList = useCallback(() => {
    setLoading(true);
    notificationsApi
      .list(token)
      .then((page) => setItems(page.items ?? []))
      .catch((e) => onError(e instanceof Error ? e.message : '加载通知失败'))
      .finally(() => setLoading(false));
  }, [token, onError]);

  useEffect(() => {
    if (open) loadList();
  }, [open, loadList]);

  async function markRead(item: NotificationView) {
    if (!item.read) {
      try {
        await notificationsApi.markRead(token, item.id);
        setItems((prev) => prev.map((entry) => (entry.id === item.id ? { ...entry, read: true } : entry)));
        setUnread((count) => Math.max(0, count - 1));
      } catch (e) {
        onError(e instanceof Error ? e.message : '标记已读失败');
      }
    }
    if (item.sessionId != null) {
      setOpen(false);
      onOpenSession(item.sessionId);
    }
  }

  async function markAllRead() {
    try {
      await notificationsApi.markAllRead(token);
      setItems((prev) => prev.map((entry) => ({ ...entry, read: true })));
      setUnread(0);
    } catch (e) {
      onError(e instanceof Error ? e.message : '全部已读失败');
    }
  }

  const content = (
    <div style={{ width: 320 }}>
      <Flex align="center" justify="space-between" style={{ marginBottom: 'var(--pl-space-8)' }}>
        <Typography.Text strong>站内通知</Typography.Text>
        <Button size="small" type="link" disabled={unread === 0} onClick={() => void markAllRead()}>
          全部已读
        </Button>
      </Flex>
      <List
        size="small"
        loading={loading}
        dataSource={items}
        locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无通知" /> }}
        style={{ maxHeight: 360, overflowY: 'auto' }}
        renderItem={(item) => (
          <List.Item
            style={{ cursor: 'pointer', opacity: item.read ? 0.62 : 1, padding: 'var(--pl-space-8) var(--pl-space-4)' }}
            onClick={() => void markRead(item)}
          >
            <List.Item.Meta
              title={<Typography.Text strong={!item.read}>{item.title}</Typography.Text>}
              description={
                <Typography.Paragraph style={{ margin: 0, fontSize: 'var(--pl-font-sm)' }} ellipsis={{ rows: 2 }}>
                  {item.content}
                </Typography.Paragraph>
              }
            />
          </List.Item>
        )}
      />
    </div>
  );

  return (
    <Popover content={content} trigger="click" open={open} onOpenChange={setOpen} placement="bottomRight">
      <Badge count={unread} size="small" overflowCount={99}>
        <Button size="small" type="text" aria-label="站内通知" icon={<BellOutlined />} />
      </Badge>
    </Popover>
  );
}

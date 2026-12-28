import { Button, Card, Space, Tag, Typography } from '@plugento/ui';
import type { SessionSummaryView } from '../../shared/types';

export function SessionSummaryCard({
  summary,
  refreshing,
  onRefresh,
}: {
  summary: SessionSummaryView | null;
  refreshing: boolean;
  onRefresh: () => void;
}) {
  if (!summary?.summary) return null;
  return (
    <Card
      size="small"
      style={{ marginBottom: 'var(--pl-space-12)' }}
      title={
        <Space size={8}>
          <Tag color="blue">会话纪要</Tag>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            覆盖至第 {summary.coveredUntilMessageId ?? '—'} 条消息
          </Typography.Text>
        </Space>
      }
      extra={
        <Button size="small" type="link" loading={refreshing} onClick={onRefresh}>
          刷新
        </Button>
      }
    >
      <Typography.Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{summary.summary}</Typography.Paragraph>
    </Card>
  );
}

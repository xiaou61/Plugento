import { Card, Drawer, Empty, Flex, Space, Tag, Typography, theme } from '@plugento/ui';
import type { Citation } from '../../shared/types';

export function CitationDrawer({
  drawer,
  citationsByRun,
  fallbackCitations,
  fallbackRunId,
  onClose,
}: {
  drawer: { runId: number; rank?: number } | null;
  citationsByRun: Record<number, Citation[]>;
  fallbackCitations: Citation[];
  fallbackRunId: number | null;
  onClose: () => void;
}) {
  const { token: antdToken } = theme.useToken();
  const list = drawer
    ? (citationsByRun[drawer.runId] ?? (fallbackRunId === drawer.runId ? fallbackCitations : []))
    : [];
  return (
    <Drawer open={Boolean(drawer)} title="引用来源" width={440} onClose={onClose}>
      {drawer ? (
        list.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无引用" />
        ) : (
          <Flex vertical gap={12}>
            {list.map((citation) => (
              <Card
                key={citation.id}
                size="small"
                style={citation.rankNo === drawer.rank ? { borderColor: antdToken.colorPrimary } : undefined}
              >
                <Typography.Text strong>
                  [{citation.rankNo}] {citation.documentName}
                </Typography.Text>
                <div>
                  <Space size={6} wrap style={{ marginTop: 4 }}>
                    {citation.anchor && <Tag>{citation.anchor}</Tag>}
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      score {citation.score.toFixed(3)}
                    </Typography.Text>
                  </Space>
                </div>
                <Typography.Paragraph style={{ margin: '8px 0 0', whiteSpace: 'pre-wrap', fontSize: 13 }}>
                  {citation.snippet}
                </Typography.Paragraph>
              </Card>
            ))}
          </Flex>
        )
      ) : null}
    </Drawer>
  );
}

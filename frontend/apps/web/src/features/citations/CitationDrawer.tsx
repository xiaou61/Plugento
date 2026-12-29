import { Card, Drawer, Empty, Flex, Space, Tag, Typography, theme } from '@plugento/ui';
import type { Citation } from '../../shared/types';

function sourceHost(url: string): string {
  try {
    return new URL(url).host;
  } catch {
    return '原始来源';
  }
}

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
          <Flex vertical gap="var(--pl-space-12)">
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
                  <Space size={6} wrap style={{ marginTop: 'var(--pl-space-4)' }}>
                    {citation.kbName && <Tag color="blue">{citation.kbName}</Tag>}
                    {citation.anchor && <Tag>{citation.anchor}</Tag>}
                    {citation.stale && <Tag color="orange">原文已更新</Tag>}
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      score {citation.score.toFixed(3)}
                    </Typography.Text>
                  </Space>
                </div>
                <Typography.Paragraph
                  style={{ margin: 'var(--pl-space-8) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-md)' }}
                >
                  {citation.snippet}
                </Typography.Paragraph>
                {citation.sourceUrl && (
                  <Typography.Link
                    href={citation.sourceUrl}
                    target="_blank"
                    rel="noreferrer"
                    style={{ display: 'inline-block', marginTop: 'var(--pl-space-6)', fontSize: 'var(--pl-font-sm)' }}
                  >
                    查看来源 · {sourceHost(citation.sourceUrl)}
                  </Typography.Link>
                )}
              </Card>
            ))}
          </Flex>
        )
      ) : null}
    </Drawer>
  );
}

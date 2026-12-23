import { Button, DownloadOutlined, Empty, Flex, List, Tag, Typography, theme } from '@plugento/ui';
import { formatSize } from '../../shared/format';
import type { Artifact, Citation } from '../../shared/types';

export function ArtifactsPanel({
  width,
  artifacts,
  onDownload,
  citations,
  citationRunId,
  onOpenCitation,
}: {
  width: number;
  artifacts: Artifact[];
  onDownload: (fileId: number, name: string) => void;
  citations: Citation[];
  citationRunId: number | null;
  onOpenCitation: (runId: number, rank?: number) => void;
}) {
  const { token: antdToken } = theme.useToken();
  return (
    <aside className="plugento-artifacts" style={{ width }}>
      <Flex
        align="center"
        justify="space-between"
        style={{ padding: '14px 16px', borderBottom: `1px solid ${antdToken.colorBorder}` }}
      >
        <Typography.Text strong>产出文件</Typography.Text>
        {artifacts.length > 0 && <Tag color="blue">{artifacts.length}</Tag>}
      </Flex>
      <List
        style={{ padding: '8px 12px', flex: 1, overflowY: 'auto' }}
        dataSource={artifacts}
        locale={{
          emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="运行生成的文件会出现在这里。" />,
        }}
        renderItem={(artifact) => (
          <List.Item
            style={{ padding: '10px 4px' }}
            actions={[
              <Button
                key="download"
                type="link"
                size="small"
                icon={<DownloadOutlined />}
                onClick={() => onDownload(artifact.fileId, artifact.name)}
              >
                下载
              </Button>,
            ]}
          >
            <List.Item.Meta
              title={<Typography.Text style={{ fontSize: 13 }}>{artifact.name}</Typography.Text>}
              description={formatSize(artifact.size) || undefined}
            />
          </List.Item>
        )}
      />
      {citations.length > 0 && (
        <div
          style={{
            borderTop: `1px solid ${antdToken.colorBorder}`,
            maxHeight: '46%',
            overflowY: 'auto',
            padding: '10px 12px',
          }}
        >
          <Flex align="center" justify="space-between" style={{ marginBottom: 6 }}>
            <Typography.Text strong>知识引用</Typography.Text>
            <Tag color="blue">{citations.length}</Tag>
          </Flex>
          <List
            size="small"
            split={false}
            dataSource={citations}
            renderItem={(citation) => (
              <List.Item
                style={{ padding: '6px 0', display: 'block', cursor: 'pointer' }}
                onClick={() => {
                  if (citationRunId != null) onOpenCitation(citationRunId, citation.rankNo);
                }}
              >
                <Typography.Text strong style={{ fontSize: 12 }}>
                  [{citation.rankNo}] {citation.documentName}
                  {citation.anchor ? ` · ${citation.anchor}` : ''}
                </Typography.Text>
                <Typography.Paragraph
                  type="secondary"
                  style={{ margin: '4px 0 0', fontSize: 12 }}
                  ellipsis={{ rows: 3, tooltip: citation.snippet }}
                >
                  {citation.snippet}
                </Typography.Paragraph>
              </List.Item>
            )}
          />
        </div>
      )}
    </aside>
  );
}

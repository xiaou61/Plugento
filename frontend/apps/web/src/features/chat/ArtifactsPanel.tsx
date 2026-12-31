import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import type { HtmlWidget, WidgetDefinition } from '@plugento/core';
import { Alert, Button, DownloadOutlined, Empty, Flex, List, Modal, Spin, Tag, Typography } from '@plugento/ui';
import { formatSize } from '../../shared/format';
import type { Artifact, Citation } from '../../shared/types';
import { chatApi } from './api';
import { createMcpAppBridge } from './mcpAppBridge';

// A2UI 渲染器按需懒加载（独立 chunk，不占工作台首屏体积预算）
const A2uiRenderer = lazy(() => import('@plugento/ui/a2ui').then((module) => ({ default: module.A2uiRenderer })));

/** 沙箱 HTML 产物 iframe：opaque origin（无 same-origin），只接受自身 frame 发来的 widget:message 文本回传。 */
function WidgetFrame({
  widgetId,
  title,
  onMessage,
}: {
  widgetId: number;
  title: string;
  onMessage: (text: string) => void;
}) {
  const frameRef = useRef<HTMLIFrameElement | null>(null);
  useEffect(() => {
    function onWindowMessage(event: MessageEvent) {
      if (!frameRef.current || event.source !== frameRef.current.contentWindow) return;
      const data = event.data as { type?: unknown; text?: unknown } | null;
      if (data && data.type === 'widget:message' && typeof data.text === 'string' && data.text.trim()) {
        onMessage(data.text.trim());
      }
    }
    window.addEventListener('message', onWindowMessage);
    return () => window.removeEventListener('message', onWindowMessage);
  }, [onMessage]);
  return (
    <iframe
      ref={frameRef}
      className="plugento-widget-frame"
      title={title}
      src={`/api/v1/widgets/${widgetId}/render`}
      sandbox="allow-scripts allow-forms"
    />
  );
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : '加载失败';
}

/** MCP App 交互界面：沙箱 iframe 渲染 ui:// 资源快照，宿主经 postMessage JSON-RPC 桥提供工具结果、调用与上下文。 */
function McpAppFrame({
  widgetId,
  title,
  onMessage,
}: {
  widgetId: number;
  title: string;
  onMessage: (text: string) => void;
}) {
  const frameRef = useRef<HTMLIFrameElement | null>(null);
  const definitionRef = useRef<WidgetDefinition | null>(null);
  const [definition, setDefinition] = useState<WidgetDefinition | null>(null);
  const [error, setError] = useState('');
  const onMessageRef = useRef(onMessage);
  onMessageRef.current = onMessage;

  useEffect(() => {
    let cancelled = false;
    setDefinition(null);
    setError('');
    chatApi
      .widgetDefinition('session', widgetId)
      .then((value) => {
        if (cancelled) return;
        definitionRef.current = value;
        setDefinition(value);
      })
      .catch((loadError: unknown) => {
        if (!cancelled) setError(errorText(loadError));
      });
    return () => {
      cancelled = true;
    };
  }, [widgetId]);

  const bridgeRef = useRef<ReturnType<typeof createMcpAppBridge> | null>(null);
  if (!bridgeRef.current) {
    bridgeRef.current = createMcpAppBridge({
      getFrameWindow: () => frameRef.current?.contentWindow ?? null,
      getDefinition: () => definitionRef.current,
      callTool: (name, args) => chatApi.mcpAppToolCall('session', widgetId, { name, arguments: args, confirmed: true }),
      listTools: () => chatApi.mcpAppTools('session', widgetId),
      updateContext: (content, structuredContent) =>
        chatApi.mcpAppUpdateContext('session', widgetId, { content, structuredContent }),
      confirmTool: (name, args) =>
        new Promise<boolean>((resolve) => {
          Modal.confirm({
            title: '确认执行界面发起的工具调用',
            content: (
              <Flex vertical gap={8}>
                <Typography.Text>
                  工具：<Typography.Text code>{name}</Typography.Text>
                </Typography.Text>
                <Typography.Paragraph
                  type="secondary"
                  ellipsis={{ rows: 6, expandable: true }}
                  style={{ margin: 0, fontSize: 'var(--pl-font-sm)' }}
                >
                  {JSON.stringify(args ?? {}, null, 2)}
                </Typography.Paragraph>
              </Flex>
            ),
            okText: '执行',
            cancelText: '取消',
            onOk: () => resolve(true),
            onCancel: () => resolve(false),
          });
        }),
      openLink: (url) => window.open(url, '_blank', 'noopener,noreferrer'),
      sendMessage: (text) => onMessageRef.current(text),
    });
  }

  useEffect(() => {
    function onWindowMessage(event: MessageEvent) {
      void bridgeRef.current?.handleMessage(event);
    }
    window.addEventListener('message', onWindowMessage);
    return () => window.removeEventListener('message', onWindowMessage);
  }, []);

  if (error) {
    return <Alert type="warning" showIcon message="交互界面不可用" description={error} />;
  }
  if (!definition) {
    return (
      <Flex align="center" justify="center" style={{ minHeight: 120 }}>
        <Spin size="small" />
      </Flex>
    );
  }
  return (
    <iframe
      ref={frameRef}
      className="plugento-widget-frame"
      title={title}
      src={`/api/v1/widgets/${widgetId}/render`}
      sandbox="allow-scripts allow-forms"
      onLoad={() => bridgeRef.current?.sendToolResult()}
    />
  );
}

/** A2UI 动作回传：与 HTML/MCP App 共用输入框回传通道（追加文本，不自动发送）。 */
export function formatA2uiAction(action: {
  action: string;
  payload?: unknown;
  values?: Record<string, unknown>;
}): string {
  const parts = [`[A2UI 操作] ${action.action}`];
  if (action.payload !== undefined) {
    parts.push(`payload=${JSON.stringify(action.payload)}`);
  }
  if (action.values && Object.keys(action.values).length > 0) {
    parts.push(`values=${JSON.stringify(action.values)}`);
  }
  return parts.join(' ');
}

/** A2UI 声明式界面：从 definition 取描述，用 @plugento/ui 的 A2uiRenderer 渲染（无 HTML/脚本）。 */
function A2uiWidget({ widgetId, onMessage }: { widgetId: number; onMessage: (text: string) => void }) {
  const [definition, setDefinition] = useState<WidgetDefinition | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    let cancelled = false;
    setDefinition(null);
    setError('');
    chatApi
      .widgetDefinition('session', widgetId)
      .then((value) => {
        if (!cancelled) setDefinition(value);
      })
      .catch((loadError: unknown) => {
        if (!cancelled) setError(errorText(loadError));
      });
    return () => {
      cancelled = true;
    };
  }, [widgetId]);
  if (error) {
    return <Alert type="warning" showIcon message="声明式界面不可用" description={error} />;
  }
  if (!definition) {
    return (
      <Flex align="center" justify="center" style={{ minHeight: 120 }}>
        <Spin size="small" />
      </Flex>
    );
  }
  return (
    <div className="plugento-a2ui-frame">
      <Suspense
        fallback={
          <Flex align="center" justify="center" style={{ minHeight: 120 }}>
            <Spin size="small" />
          </Flex>
        }
      >
        <A2uiRenderer spec={definition.payload} onAction={(action) => onMessage(formatA2uiAction(action))} />
      </Suspense>
    </div>
  );
}

export function ArtifactsPanel({
  width,
  artifacts,
  onDownload,
  widgets,
  onWidgetMessage,
  citations,
  citationRunId,
  onOpenCitation,
}: {
  width: number;
  artifacts: Artifact[];
  onDownload: (fileId: number, name: string) => void;
  widgets: HtmlWidget[];
  onWidgetMessage: (text: string) => void;
  citations: Citation[];
  citationRunId: number | null;
  onOpenCitation: (runId: number, rank?: number) => void;
}) {
  const [selectedWidgetId, setSelectedWidgetId] = useState<number | null>(null);
  const activeWidget = widgets.find((widget) => widget.id === selectedWidgetId) ?? widgets[widgets.length - 1];
  const activeKind = activeWidget?.kind ?? 'HTML';
  const handleWidgetMessage = useCallback((text: string) => onWidgetMessage(text), [onWidgetMessage]);
  return (
    <aside className="plugento-artifacts" style={{ width }}>
      <div className="plugento-artifacts-head">
        <span className="plugento-artifacts-title">产出文件</span>
        {artifacts.length > 0 && <Tag color="blue">{artifacts.length}</Tag>}
      </div>
      <List
        className="plugento-artifacts-list"
        dataSource={artifacts}
        locale={{
          emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="运行生成的文件会出现在这里。" />,
        }}
        renderItem={(artifact) => (
          <List.Item
            style={{ padding: 'var(--pl-space-8) var(--pl-space-4)' }}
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
              title={<Typography.Text style={{ fontSize: 'var(--pl-font-md)' }}>{artifact.name}</Typography.Text>}
              description={formatSize(artifact.size) || undefined}
            />
          </List.Item>
        )}
      />
      {widgets.length > 0 && (
        <div className="plugento-artifacts-section" style={{ maxHeight: '52%' }}>
          <div className="plugento-artifacts-section-title">
            <span>交互产物</span>
            <Tag color="blue">{widgets.length}</Tag>
          </div>
          <Flex wrap gap="var(--pl-space-4)" style={{ marginBottom: 'var(--pl-space-8)' }}>
            {widgets.map((widget) => (
              <Button
                key={widget.id}
                size="small"
                type={activeWidget?.id === widget.id ? 'primary' : 'default'}
                onClick={() => setSelectedWidgetId(widget.id)}
              >
                {widget.name} v{widget.version}
                {widget.kind === 'MCP_APP' && <Tag style={{ marginInlineStart: 4 }}>MCP</Tag>}
                {widget.kind === 'A2UI' && <Tag style={{ marginInlineStart: 4 }}>A2UI</Tag>}
              </Button>
            ))}
          </Flex>
          {activeWidget && activeKind === 'A2UI' && (
            <A2uiWidget key={activeWidget.id} widgetId={activeWidget.id} onMessage={handleWidgetMessage} />
          )}
          {activeWidget && activeKind === 'MCP_APP' && (
            <McpAppFrame
              key={activeWidget.id}
              widgetId={activeWidget.id}
              title={`${activeWidget.name} v${activeWidget.version}`}
              onMessage={handleWidgetMessage}
            />
          )}
          {activeWidget && activeKind === 'HTML' && (
            <WidgetFrame
              key={activeWidget.id}
              widgetId={activeWidget.id}
              title={`${activeWidget.name} v${activeWidget.version}`}
              onMessage={handleWidgetMessage}
            />
          )}
        </div>
      )}
      {citations.length > 0 && (
        <div className="plugento-artifacts-section" style={{ maxHeight: '46%' }}>
          <div className="plugento-artifacts-section-title">
            <span>知识引用</span>
            <Tag color="blue">{citations.length}</Tag>
          </div>
          <List
            size="small"
            split={false}
            dataSource={citations}
            renderItem={(citation) => (
              <List.Item
                style={{ padding: 'var(--pl-space-8) 0', display: 'block', cursor: 'pointer' }}
                onClick={() => {
                  if (citationRunId != null) onOpenCitation(citationRunId, citation.rankNo);
                }}
              >
                <Typography.Text strong style={{ fontSize: 'var(--pl-font-sm)' }}>
                  [{citation.rankNo}] {citation.documentName}
                  {citation.anchor ? ` · ${citation.anchor}` : ''}
                </Typography.Text>
                <Typography.Paragraph
                  type="secondary"
                  style={{ margin: 'var(--pl-space-4) 0 0', fontSize: 'var(--pl-font-sm)' }}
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

import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Alert,
  App as AntApp,
  Button,
  Card,
  Col,
  CopyOutlined,
  DownloadOutlined,
  Empty,
  Flex,
  Input,
  JsonView,
  Modal,
  Row,
  Select,
  Space,
  Spin,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { GatewayPrefill } from '../../shared/types';
import { SectionHead } from '../../shared/ui';
import { mcpTrustMeta } from '../skills/display';
import '../../shared/ui.css';
import { mcpRegistryApi } from './api';
import { parseServerCardJson, safeHttpUrl, toGatewayPrefill } from './prefill';
import type { RegistryServer, RegistrySearchResult } from './types';

const LIMIT_OPTIONS = [10, 20, 50].map((value) => ({ value, label: `每页 ${value} 条` }));

export default function McpRegistryPage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const refreshToken = useAdminRefreshToken();
  const [query, setQuery] = useState('');
  const [submittedQuery, setSubmittedQuery] = useState('');
  const [limit, setLimit] = useState(20);
  const [result, setResult] = useState<RegistrySearchResult | null>(null);
  const [items, setItems] = useState<RegistryServer[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [card, setCard] = useState<Record<string, unknown> | null>(null);
  const [cardText, setCardText] = useState('');
  const [cardLoading, setCardLoading] = useState(false);
  const [importOpen, setImportOpen] = useState(false);
  const [importText, setImportText] = useState('');

  async function runSearch(q: string, currentLimit: number, reset: boolean, cursor?: string | null) {
    if (reset) {
      setLoading(true);
    } else {
      setLoadingMore(true);
    }
    try {
      const data = await mcpRegistryApi.search(q, currentLimit, cursor);
      setResult(data);
      setItems((prev) => (reset ? data.items : [...prev, ...data.items]));
    } catch (e) {
      message.error(errorText(e, '查询 MCP Registry 失败'));
      if (reset) {
        setItems([]);
        setResult(null);
      }
    } finally {
      setLoading(false);
      setLoadingMore(false);
    }
  }

  useEffect(() => {
    void runSearch(submittedQuery, limit, true, null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [refreshToken, submittedQuery, limit]);

  function submitSearch(value: string) {
    const next = value.trim();
    if (next === submittedQuery) {
      void runSearch(next, limit, true, null);
      return;
    }
    setSubmittedQuery(next);
  }

  function prefillGateway(payload: GatewayPrefill) {
    navigate('/mcp-gateway', { state: { prefill: payload } });
  }

  async function generateServerCard() {
    setCardLoading(true);
    try {
      const data = await mcpRegistryApi.serverCard();
      setCard(data);
      setCardText(JSON.stringify(data, null, 2));
    } catch (e) {
      message.error(errorText(e, '生成 Server Card 失败'));
    } finally {
      setCardLoading(false);
    }
  }

  async function copyText(textToCopy: string, label: string) {
    try {
      await navigator.clipboard.writeText(textToCopy);
      message.success(`${label}已复制`);
    } catch {
      message.error('复制失败，请手动选择复制');
    }
  }

  function downloadServerCard() {
    if (!cardText) return;
    const blob = new Blob([cardText], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'plugento-knowledge-server-card.json';
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  }

  function submitImportCard() {
    try {
      const payload = parseServerCardJson(importText);
      setImportOpen(false);
      setImportText('');
      prefillGateway(payload);
    } catch (e) {
      message.error(errorText(e, '解析 Server Card 失败'));
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <section>
        <SectionHead
          title="MCP Registry 发现"
          hint="只读浏览官方 MCP Registry 条目；外部内容不可信，选择后仅预填 MCP 网关登记表单，由管理员核对端点、补充凭据并确认登记"
          extra={
            <Space wrap>
              <Button onClick={() => setImportOpen(true)}>导入 Server Card JSON</Button>
              <Button loading={loading} onClick={() => void runSearch(submittedQuery, limit, true, null)}>
                刷新
              </Button>
            </Space>
          }
        />
        <Flex gap="var(--pl-space-8)" wrap style={{ marginBottom: 'var(--pl-space-12)' }}>
          <Input.Search
            allowClear
            placeholder="按关键词搜索官方 MCP Registry（如 filesystem、github、pdf）"
            style={{ width: 420, maxWidth: '100%' }}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            onSearch={(value) => submitSearch(value)}
            enterButton="搜索"
          />
          <Select value={limit} style={{ width: 130 }} options={LIMIT_OPTIONS} onChange={(value) => setLimit(value)} />
        </Flex>
        {result && !result.available && (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 'var(--pl-space-12)' }}
            message="官方 MCP Registry 暂不可用"
            description={result.message || '请稍后重试，或点击右上角「导入 Server Card JSON」手工预填登记。'}
          />
        )}
        {result && result.available && result.stale && (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 'var(--pl-space-12)' }}
            message="已降级展示上次缓存结果"
            description={result.message}
          />
        )}
        {loading ? (
          <Flex justify="center" style={{ padding: 'var(--pl-space-40)' }}>
            <Spin />
          </Flex>
        ) : items.length === 0 ? (
          <Card className="plugento-empty-card">
            <Empty
              description={
                result && !result.available
                  ? '官方 MCP Registry 暂不可用，可稍后重试或手动导入 Server Card JSON'
                  : '未找到匹配的 MCP Server'
              }
            />
          </Card>
        ) : (
          <>
            <Typography.Paragraph
              type="secondary"
              style={{ marginBottom: 'var(--pl-space-12)', fontSize: 'var(--pl-font-sm)' }}
            >
              共 {items.length} 条{result?.nextCursor ? '（可继续加载更多）' : ''} ·
              信任分级：官方命名空间或上游已验证为「官方信任」，其余为「社区 · 未验证」；登记后工具调用确认策略仍由
              Plugento 的插件信任等级与网关工具清单决定。
            </Typography.Paragraph>
            <Row gutter={[16, 16]} align="stretch">
              {items.map((server) => {
                const trust = mcpTrustMeta(server.trustLevel) ?? { label: '未验证', color: 'default' };
                const repoUrl = safeHttpUrl(server.repositoryUrl);
                return (
                  <Col key={`${server.registryId}`} xs={24} md={12} xl={8}>
                    <Card
                      size="small"
                      className="plugento-market-card"
                      title={
                        <Space size={6} wrap className="plugento-market-title">
                          <span className="plugento-market-name" title={server.name}>
                            {server.name}
                          </span>
                          <Tag color={trust.color}>{trust.label}</Tag>
                          {server.version && <Tag>v{server.version}</Tag>}
                        </Space>
                      }
                      extra={<Tag color="blue">官方 Registry</Tag>}
                    >
                      <div className="plugento-market-body">
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">Registry ID</span>
                          <Typography.Text code className="plugento-code-chip" title={server.registryId}>
                            {server.registryId}
                          </Typography.Text>
                        </div>
                        <div className="plugento-market-desc">{server.description || '暂无说明'}</div>
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">传输</span>
                          <Tag>{server.transport}</Tag>
                          {server.transport === 'http' && server.url ? (
                            <Typography.Text code title={server.url} ellipsis style={{ maxWidth: 260 }}>
                              {server.url}
                            </Typography.Text>
                          ) : server.command.length > 0 ? (
                            <Typography.Text code title={server.command.join(' ')} ellipsis style={{ maxWidth: 260 }}>
                              {server.command.join(' ')}
                            </Typography.Text>
                          ) : (
                            <span className="plugento-muted">包信息不完整，登记时手动补充</span>
                          )}
                        </div>
                        {server.requiredConfig.length > 0 && (
                          <div className="plugento-market-meta">
                            <span className="plugento-market-label">需配置</span>
                            <Space size={4} wrap>
                              {server.requiredConfig.map((name) => (
                                <Tag key={name} color={server.secretConfig.includes(name) ? 'purple' : 'default'}>
                                  {name}
                                  {server.secretConfig.includes(name) ? '（密钥）' : ''}
                                </Tag>
                              ))}
                            </Space>
                          </div>
                        )}
                        <div className="plugento-market-meta">
                          {repoUrl && (
                            <Typography.Link href={repoUrl} target="_blank" rel="noreferrer">
                              仓库
                            </Typography.Link>
                          )}
                          {server.updatedAt && (
                            <span className="plugento-muted">更新：{formatTime(server.updatedAt)}</span>
                          )}
                        </div>
                        <div className="plugento-market-footer plugento-market-footer-single">
                          <Button type="primary" block onClick={() => prefillGateway(toGatewayPrefill(server))}>
                            预填到 MCP 网关登记
                          </Button>
                        </div>
                      </div>
                    </Card>
                  </Col>
                );
              })}
            </Row>
            {result?.nextCursor && (
              <Flex justify="center" style={{ marginTop: 'var(--pl-space-16)' }}>
                <Button
                  loading={loadingMore}
                  onClick={() => void runSearch(submittedQuery, limit, false, result.nextCursor)}
                >
                  加载更多
                </Button>
              </Flex>
            )}
          </>
        )}
      </section>

      <section>
        <SectionHead
          title="Plugento 知识库 MCP Server Card"
          hint="把本机知识库 MCP 端点（POST /api/v1/mcp）生成为标准 Server Card JSON，供外部发现；不包含任何凭据"
          extra={
            <Button type="primary" loading={cardLoading} onClick={() => void generateServerCard()}>
              生成 Server Card
            </Button>
          }
        />
        {card ? (
          <Card size="small" className="plugento-list-panel" style={{ padding: 0 }}>
            <Flex
              justify="space-between"
              align="center"
              wrap
              gap="var(--pl-space-8)"
              style={{ padding: 'var(--pl-space-12) var(--pl-space-16) 0' }}
            >
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                端点：<code>POST {(card.transport as { url?: string } | undefined)?.url || '/api/v1/mcp'}</code> ·
                鉴权：Bearer pkb_ 知识库访问令牌
              </Typography.Text>
              <Space>
                <Button size="small" icon={<CopyOutlined />} onClick={() => void copyText(cardText, 'Server Card ')}>
                  复制 JSON
                </Button>
                <Button size="small" icon={<DownloadOutlined />} onClick={downloadServerCard}>
                  下载 JSON
                </Button>
              </Space>
            </Flex>
            <div style={{ padding: 'var(--pl-space-12) var(--pl-space-16) var(--pl-space-16)' }}>
              <JsonView value={card} maxHeight={360} />
            </div>
          </Card>
        ) : (
          <Card className="plugento-empty-card">
            <Empty description="点击右上角「生成 Server Card」生成知识库 MCP 端点的 Server Card JSON" />
          </Card>
        )}
      </section>

      <Modal
        open={importOpen}
        title="导入 Server Card JSON"
        width={620}
        okText="解析并预填"
        cancelText="取消"
        onOk={submitImportCard}
        onCancel={() => setImportOpen(false)}
        destroyOnHidden
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Alert
            type="warning"
            showIcon
            message="外部 Server Card 内容不可信"
            description="仅解析名称、版本、端点地址或启动命令并预填 MCP 网关登记表单（信任等级按本地未验证处理）；不会自动登记或执行，需管理员核对后补凭据并确认。"
          />
          <Input.TextArea
            rows={10}
            value={importText}
            onChange={(event) => setImportText(event.target.value)}
            placeholder='{"serverInfo":{"name":"example","version":"1.0.0"},"transport":{"type":"streamable-http","url":"https://example.com/mcp"}}'
            style={{ fontFamily: 'monospace' }}
          />
        </Flex>
      </Modal>
    </Flex>
  );
}

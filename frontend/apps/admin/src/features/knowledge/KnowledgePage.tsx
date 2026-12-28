import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import {
  Badge,
  Button,
  Drawer,
  Flex,
  Input,
  List,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  Upload,
  UploadOutlined,
  App as AntApp,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { KnowledgeBaseView } from '../../shared/types';
import { ListPanel } from '../../shared/ui';
import { knowledgeApi } from './api';
import type {
  EvalResult,
  EmbeddingConfigForm,
  EmbeddingConfigView,
  KnowledgeBaseForm,
  KnowledgeChunkView,
  KnowledgeDocumentView,
  KnowledgeSearchHit,
  KnowledgeSourceView,
  MemoryForm,
  MemoryView,
} from './types';

export default function KnowledgePage() {
  const { message } = AntApp.useApp();
  const { capabilities } = useCapabilities();
  const knowledgeEnabled = capabilities.has('knowledge');
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [knowledgeBaseKey, setKnowledgeBaseKey] = useState<string | null>(null);
  const [hasPendingDocs, setHasPendingDocs] = useState(false);
  const [knowledgeSearchQuery, setKnowledgeSearchQuery] = useState('');
  const [knowledgeSearchHits, setKnowledgeSearchHits] = useState<KnowledgeSearchHit[]>([]);
  const [knowledgeChunksOpen, setKnowledgeChunksOpen] = useState(false);
  const [knowledgeChunksLoading, setKnowledgeChunksLoading] = useState(false);
  const [knowledgeChunksDoc, setKnowledgeChunksDoc] = useState<KnowledgeDocumentView | null>(null);
  const [knowledgeChunks, setKnowledgeChunks] = useState<KnowledgeChunkView[]>([]);
  const [embeddingTesting, setEmbeddingTesting] = useState(false);
  const [embeddingConfig, setEmbeddingConfig] = useState<EmbeddingConfigView | null>(null);
  const [embeddingModalOpen, setEmbeddingModalOpen] = useState(false);
  const [memories, setMemories] = useState<MemoryView[]>([]);
  const [sources, setSources] = useState<KnowledgeSourceView[]>([]);
  const [sourceName, setSourceName] = useState('');
  const [sourceConnectorType, setSourceConnectorType] = useState('http-json');
  const [sourceConfig, setSourceConfig] = useState('');
  const [sourceSecrets, setSourceSecrets] = useState('');
  const [sourceCreating, setSourceCreating] = useState(false);
  const [evalText, setEvalText] = useState('');
  const [evalLoading, setEvalLoading] = useState(false);
  const [evalResult, setEvalResult] = useState<EvalResult | null>(null);

  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    if (!knowledgeEnabled) {
      setEmbeddingConfig(null);
      setMemories([]);
      return;
    }
    let active = true;
    knowledgeApi
      .getEmbeddingConfig()
      .then((config) => {
        if (active) setEmbeddingConfig(config);
      })
      .catch(() => {
        if (active) setEmbeddingConfig(null);
      });
    knowledgeApi
      .listMemories()
      .then((items) => {
        if (active) setMemories(items);
      })
      .catch(() => {
        if (active) setMemories([]);
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, knowledgeEnabled, message]);

  useEffect(() => {
    setKnowledgeChunksOpen(false);
    setKnowledgeChunksDoc(null);
    setKnowledgeChunks([]);
    setKnowledgeSearchHits([]);
    setKnowledgeSearchQuery('');
    setHasPendingDocs(false);
  }, [knowledgeBaseKey]);

  useEffect(() => {
    if (!knowledgeEnabled || !knowledgeBaseKey || !hasPendingDocs) return;
    const timer = window.setTimeout(() => setReloadKey((key) => key + 1), 1500);
    return () => window.clearTimeout(timer);
  }, [knowledgeEnabled, knowledgeBaseKey, hasPendingDocs, reloadKey]);

  const baseColumns: ProColumns<KnowledgeBaseView>[] = [
    { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
    {
      title: 'Key',
      dataIndex: 'key',
      width: 170,
      render: (_, record) => <Typography.Text code>{record.key}</Typography.Text>,
    },
    { title: '说明', dataIndex: 'description', ellipsis: true },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 90,
      render: (_, record) => (
        <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '启用' : '停用'} />
      ),
    },
    {
      title: '操作',
      width: 180,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type={knowledgeBaseKey === record.key ? 'primary' : 'link'}
            onClick={() => {
              setKnowledgeBaseKey(record.key);
              setKnowledgeSearchHits([]);
              setEvalResult(null);
              setSourceName('');
              setSourceConfig('');
            }}
          >
            管理文档
          </Button>
          <Popconfirm
            title="确认删除这个知识库及其文档？"
            onConfirm={async () => {
              try {
                await knowledgeApi.removeBase(record.key);
                message.success('知识库已删除');
                if (knowledgeBaseKey === record.key) {
                  setKnowledgeBaseKey(null);
                }
                reload();
              } catch (e) {
                message.error(errorText(e, '删除失败'));
              }
            }}
          >
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const docColumns: ProColumns<KnowledgeDocumentView>[] = [
    { title: '文档', dataIndex: 'name', width: 220, ellipsis: true },
    {
      title: '状态',
      dataIndex: 'status',
      width: 140,
      render: (_, record) => (
        <Tag
          color={
            record.status === 'READY'
              ? 'green'
              : record.status === 'READY_LEXICAL'
                ? 'blue'
                : record.status === 'FAILED'
                  ? 'red'
                  : 'gold'
          }
        >
          {record.status}
        </Tag>
      ),
    },
    { title: '分块', dataIndex: 'chunkCount', width: 80 },
    {
      title: '错误',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) => record.errorMessage || '—',
    },
    {
      title: '操作',
      width: 220,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type="link"
            onClick={async () => {
              if (!knowledgeBaseKey) return;
              setKnowledgeChunksDoc(record);
              setKnowledgeChunks([]);
              setKnowledgeChunksOpen(true);
              setKnowledgeChunksLoading(true);
              try {
                setKnowledgeChunks(await knowledgeApi.listChunks(knowledgeBaseKey, record.id));
              } catch (e) {
                message.error(errorText(e, '加载分块失败'));
              } finally {
                setKnowledgeChunksLoading(false);
              }
            }}
          >
            分块
          </Button>
          <Button
            size="small"
            type="link"
            onClick={async () => {
              if (!knowledgeBaseKey) return;
              try {
                await knowledgeApi.reindexDoc(knowledgeBaseKey, record.id);
                message.success('索引已重建');
                reload();
              } catch (e) {
                message.error(errorText(e, '重建失败'));
              }
            }}
          >
            重建索引
          </Button>
          <Popconfirm
            title="确认删除这个文档？"
            onConfirm={async () => {
              if (!knowledgeBaseKey) return;
              try {
                await knowledgeApi.removeDoc(knowledgeBaseKey, record.id);
                message.success('文档已删除');
                reload();
              } catch (e) {
                message.error(errorText(e, '删除失败'));
              }
            }}
          >
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  async function testEmbedding() {
    setEmbeddingTesting(true);
    try {
      const result = await knowledgeApi.testEmbedding();
      if (result.ok) {
        message.success(`${result.message}（${result.latencyMs}ms）`);
      } else {
        message.error(`连接失败：${result.message}`);
      }
    } catch (e) {
      message.error(errorText(e, '测试 Embedding 连接失败'));
    } finally {
      setEmbeddingTesting(false);
    }
  }

  async function runSearch() {
    if (!knowledgeBaseKey || !knowledgeSearchQuery.trim()) return;
    try {
      setKnowledgeSearchHits(await knowledgeApi.search(knowledgeBaseKey, knowledgeSearchQuery.trim()));
    } catch (e) {
      message.error(errorText(e, '检索失败'));
    }
  }

  useEffect(() => {
    if (!knowledgeBaseKey) {
      setSources([]);
      return;
    }
    let cancelled = false;
    knowledgeApi
      .listSources(knowledgeBaseKey)
      .then((list) => {
        if (!cancelled) setSources(list);
      })
      .catch(() => {
        if (!cancelled) setSources([]);
      });
    return () => {
      cancelled = true;
    };
  }, [knowledgeBaseKey, reloadKey]);

  async function refreshSources() {
    if (!knowledgeBaseKey) return;
    try {
      setSources(await knowledgeApi.listSources(knowledgeBaseKey));
    } catch {
      // 刷新来源列表失败时保留已有展示
    }
  }

  async function createSource() {
    if (!knowledgeBaseKey) return;
    const config = sourceConfig.trim();
    if (!sourceName.trim() || !config) {
      message.warning('请填写来源名称与配置 JSON');
      return;
    }
    try {
      JSON.parse(config);
    } catch {
      message.warning('配置需为合法 JSON，例如 {"url":"https://docs.example.com/list.json"}');
      return;
    }
    let secrets: Record<string, string> = {};
    if (sourceSecrets.trim()) {
      try {
        const parsed = JSON.parse(sourceSecrets) as Record<string, unknown>;
        if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') throw new Error('not object');
        secrets = Object.fromEntries(
          Object.entries(parsed)
            .filter(([, value]) => typeof value === 'string' && String(value).trim() !== '')
            .map(([key, value]) => [key, String(value).trim()]),
        );
      } catch {
        message.warning('凭据 JSON 需为键值对象，例如 {"email":"...","apiToken":"..."}');
        return;
      }
    }
    setSourceCreating(true);
    try {
      await knowledgeApi.createSource(knowledgeBaseKey, sourceName.trim(), sourceConnectorType, config, secrets);
      message.success('文档源已登记');
      setSourceName('');
      setSourceConfig('');
      setSourceSecrets('');
      await refreshSources();
    } catch (e) {
      message.error(errorText(e, '登记文档源失败'));
    } finally {
      setSourceCreating(false);
    }
  }

  async function syncSource(id: number) {
    if (!knowledgeBaseKey) return;
    try {
      const result = await knowledgeApi.syncSource(knowledgeBaseKey, id);
      if (result.status === 'FAILED') message.warning(`同步失败：${result.lastError ?? ''}`);
      else message.success(`已同步 ${result.synced} 篇文档`);
      await refreshSources();
      reload();
    } catch (e) {
      message.error(errorText(e, '同步文档源失败'));
    }
  }

  async function removeSource(id: number) {
    if (!knowledgeBaseKey) return;
    try {
      await knowledgeApi.deleteSource(knowledgeBaseKey, id);
      message.success('文档源已删除');
      await refreshSources();
    } catch (e) {
      message.error(errorText(e, '删除文档源失败'));
    }
  }

  async function runEvaluate() {
    if (!knowledgeBaseKey) return;
    const cases = evalText
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter(Boolean)
      .map((line) => {
        const index = line.indexOf('=>');
        if (index < 0) return null;
        const query = line.slice(0, index).trim();
        const expectedDocumentName = line.slice(index + 2).trim();
        return query && expectedDocumentName ? { query, expectedDocumentName } : null;
      })
      .filter((item): item is { query: string; expectedDocumentName: string } => item !== null);
    if (cases.length === 0) {
      message.warning('请至少填写一条评测用例（格式：查询 => 期望文档名）');
      return;
    }
    setEvalLoading(true);
    try {
      setEvalResult(await knowledgeApi.evaluate(knowledgeBaseKey, cases));
    } catch (e) {
      message.error(errorText(e, '召回评测失败'));
    } finally {
      setEvalLoading(false);
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <ListPanel
        title="知识库"
        hint="工作区知识库：上传文档自动解析分块，Run 时按问题检索并注入参考片段，生成可追溯引用"
        extra={
          <Space>
            <Button loading={embeddingTesting} onClick={() => void testEmbedding()}>
              测试 Embedding
            </Button>
            <Button onClick={() => setEmbeddingModalOpen(true)}>
              Embedding 配置{embeddingConfig?.model ? ` · ${embeddingConfig.model}` : '（未配置）'}
            </Button>
            <ModalForm<KnowledgeBaseForm>
              title="新增知识库"
              width={520}
              trigger={
                <Button type="primary" icon={<PlusOutlined />}>
                  新增知识库
                </Button>
              }
              onFinish={async (values) => {
                try {
                  await knowledgeApi.createBase(values);
                  message.success('知识库已创建');
                  reload();
                  return true;
                } catch (e) {
                  message.error(errorText(e, '创建失败'));
                  return false;
                }
              }}
            >
              <ProFormText
                name="key"
                label="知识库 Key"
                placeholder="例如 supplier-recon"
                rules={[{ required: true, message: '请输入 key' }]}
              />
              <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
              <ProFormTextArea name="description" label="说明" />
              <ProFormSwitch name="enabled" label="启用" initialValue />
            </ModalForm>
          </Space>
        }
      >
        <PagedTable<KnowledgeBaseView>
          rowKey="id"
          columns={baseColumns}
          search={false}
          options={false}
          params={{ refreshToken, reload: reloadKey }}
          request={(params) =>
            fetchPaged<KnowledgeBaseView>('/api/v1/admin/knowledge-bases', params, [], (msg) => message.error(msg))
          }
        />
      </ListPanel>

      {knowledgeBaseKey && (
        <ListPanel
          title={`文档管理 · ${knowledgeBaseKey}`}
          hint="支持 md / txt / csv / json / html / pdf / docx / xlsx（大小上限取「系统设置」knowledge.maxDocMB）；上传后同步解析分块，配置 Embedding 后可重建向量索引"
          extra={
            <Space>
              <Popconfirm
                title="确认重建该知识库全部文档的索引？"
                onConfirm={async () => {
                  try {
                    const result = await knowledgeApi.reindexBase(knowledgeBaseKey);
                    message.success(`已重建 ${result.reindexed} 个文档索引`);
                    reload();
                  } catch (e) {
                    message.error(errorText(e, '批量重建失败'));
                  }
                }}
              >
                <Button>重建全部</Button>
              </Popconfirm>
              <Upload
                showUploadList={false}
                accept=".md,.markdown,.txt,.csv,.json,.html,.htm,.pdf,.docx,.xlsx"
                customRequest={async (options) => {
                  const file = options.file as File;
                  try {
                    const result = await knowledgeApi.uploadDoc(knowledgeBaseKey, file);
                    if (result.status === 'FAILED') {
                      message.warning(`文档已上传但解析失败：${result.errorMessage ?? ''}`);
                    } else if (['PENDING', 'PARSING', 'EMBEDDING'].includes(result.status)) {
                      message.success('文档已上传，后台解析分块中…');
                    } else {
                      message.success(`文档已上传（${result.chunkCount} 个分块）`);
                    }
                    options.onSuccess?.(result);
                    reload();
                  } catch (e) {
                    message.error(errorText(e, '上传失败'));
                    options.onError?.(e as Error);
                  }
                }}
              >
                <Button type="primary" icon={<UploadOutlined />}>
                  上传文档
                </Button>
              </Upload>
            </Space>
          }
        >
          <PagedTable<KnowledgeDocumentView>
            key={knowledgeBaseKey}
            rowKey="id"
            columns={docColumns}
            search={false}
            options={false}
            params={{ refreshToken, reload: reloadKey }}
            request={async (params) => {
              const result = await fetchPaged<KnowledgeDocumentView>(
                `/api/v1/admin/knowledge-bases/${encodeURIComponent(knowledgeBaseKey)}/documents`,
                params,
                [],
                (msg) => message.error(msg),
              );
              setHasPendingDocs(result.data.some((doc) => ['PENDING', 'PARSING', 'EMBEDDING'].includes(doc.status)));
              return result;
            }}
          />
          <Flex gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-16)' }}>
            <Input
              placeholder="召回测试：输入一个问题，查看命中的知识片段"
              value={knowledgeSearchQuery}
              onChange={(event) => setKnowledgeSearchQuery(event.target.value)}
              onPressEnter={() => void runSearch()}
            />
            <Button onClick={() => void runSearch()}>检索测试</Button>
          </Flex>
          {knowledgeSearchHits.length > 0 && (
            <List
              style={{ marginTop: 'var(--pl-space-12)' }}
              size="small"
              bordered
              dataSource={knowledgeSearchHits}
              renderItem={(hit) => (
                <List.Item>
                  <List.Item.Meta
                    title={`${hit.documentName}${hit.anchor ? ` · ${hit.anchor}` : ''}`}
                    description={
                      <Typography.Paragraph style={{ margin: 0 }} ellipsis={{ rows: 2 }}>
                        {hit.snippet}
                      </Typography.Paragraph>
                    }
                  />
                </List.Item>
              )}
            />
          )}

          <Flex vertical gap="var(--pl-space-12)" style={{ marginTop: 'var(--pl-space-20)' }}>
            <div>
              <Typography.Text strong>文档源同步</Typography.Text>
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)', marginLeft: 'var(--pl-space-8)' }}>
                http-json：GET url 读取 JSON 数组；confluence：baseUrl/spaceKey +
                email/apiToken；feishu-docx：documentIds + appId/appSecret
              </Typography.Text>
              <Flex gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-8)' }} wrap>
                <Select
                  value={sourceConnectorType}
                  style={{ width: 140 }}
                  aria-label="文档源连接器类型"
                  options={[
                    { value: 'http-json', label: 'http-json' },
                    { value: 'confluence', label: 'Confluence' },
                    { value: 'feishu-docx', label: '飞书云文档' },
                  ]}
                  onChange={(value) => setSourceConnectorType(String(value))}
                />
                <Input
                  placeholder="来源名称"
                  value={sourceName}
                  onChange={(event) => setSourceName(event.target.value)}
                  style={{ width: 160 }}
                />
                <Input
                  placeholder={
                    sourceConnectorType === 'http-json'
                      ? '{"url":"https://docs.example.com/list.json"}'
                      : sourceConnectorType === 'confluence'
                        ? '{"baseUrl":"https://wiki.example.com","spaceKey":"ENG"}'
                        : '{"documentIds":["doxcn..."]}'
                  }
                  value={sourceConfig}
                  onChange={(event) => setSourceConfig(event.target.value)}
                  style={{ flex: 1, minWidth: 240 }}
                />
                <Input.Password
                  placeholder='凭据 JSON（按类型必需），如 {"email":"...","apiToken":"..."}'
                  value={sourceSecrets}
                  onChange={(event) => setSourceSecrets(event.target.value)}
                  style={{ width: 260 }}
                />
                <Button loading={sourceCreating} onClick={() => void createSource()}>
                  登记来源
                </Button>
              </Flex>
              {sources.length > 0 && (
                <List
                  size="small"
                  bordered
                  style={{ marginTop: 'var(--pl-space-8)' }}
                  dataSource={sources}
                  renderItem={(source) => (
                    <List.Item
                      actions={[
                        <Button key="sync" size="small" type="link" onClick={() => void syncSource(source.id)}>
                          同步
                        </Button>,
                        <Popconfirm key="del" title="确认删除该文档源？" onConfirm={() => void removeSource(source.id)}>
                          <Button size="small" type="link" danger>
                            删除
                          </Button>
                        </Popconfirm>,
                      ]}
                    >
                      <Flex align="center" gap="var(--pl-space-8)" wrap>
                        <Typography.Text strong>{source.name}</Typography.Text>
                        <Tag>{source.connectorType}</Tag>
                        <Tag
                          color={
                            source.status === 'SYNCED' || source.status === 'OK'
                              ? 'green'
                              : source.status === 'ERROR' || source.status === 'FAILED'
                                ? 'red'
                                : 'default'
                          }
                        >
                          {source.status}
                        </Tag>
                        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                          已同步 {source.lastSyncedCount} 篇
                          {(source.configuredSecrets?.length ?? 0) > 0
                            ? ` · 凭据 ${source.configuredSecrets?.join('/')}`
                            : ''}
                          {source.lastSyncAt ? ` · ${new Date(source.lastSyncAt).toLocaleString()}` : ' · 未同步'}
                        </Typography.Text>
                        {source.lastError && (
                          <Typography.Text type="danger" style={{ fontSize: 'var(--pl-font-sm)' }}>
                            {source.lastError}
                          </Typography.Text>
                        )}
                      </Flex>
                    </List.Item>
                  )}
                />
              )}
            </div>
            <div>
              <Typography.Text strong>召回质量评测</Typography.Text>
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)', marginLeft: 'var(--pl-space-8)' }}>
                每行一条：查询 =&gt; 期望命中文档名
              </Typography.Text>
              <Input.TextArea
                rows={3}
                value={evalText}
                onChange={(event) => setEvalText(event.target.value)}
                placeholder={'报销制度 => 财务报销制度.md\n差旅标准 => 差旅管理办法.md'}
                style={{ marginTop: 'var(--pl-space-8)' }}
              />
              <Flex gap="var(--pl-space-8)" style={{ marginTop: 'var(--pl-space-8)' }}>
                <Button loading={evalLoading} onClick={() => void runEvaluate()}>
                  运行评测
                </Button>
              </Flex>
              {evalResult && (
                <div style={{ marginTop: 'var(--pl-space-8)' }}>
                  <Space wrap size={8}>
                    <Tag color="blue">用例 {evalResult.total}</Tag>
                    <Tag>Top1 {(evalResult.top1Accuracy * 100).toFixed(1)}%</Tag>
                    <Tag>Recall {(evalResult.recall * 100).toFixed(1)}%</Tag>
                    <Tag>MRR {evalResult.mrr.toFixed(3)}</Tag>
                  </Space>
                  <List
                    size="small"
                    dataSource={evalResult.cases}
                    renderItem={(item) => (
                      <List.Item style={{ padding: 'var(--pl-space-4) 0' }}>
                        <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>
                          {item.top1Hit ? '✓' : item.recallHit ? '△' : '✗'} {item.query} → {item.expectedDocumentName}
                          {item.rank > 0 ? `（第 ${item.rank} 位）` : '（未命中）'}
                        </Typography.Text>
                      </List.Item>
                    )}
                  />
                </div>
              )}
            </div>
          </Flex>
        </ListPanel>
      )}

      <ListPanel
        title="长期记忆"
        hint="显式写入的共享 / 个人记忆：Run 时按当前用户与 Agent 自动注入（条数取「系统设置」memory.maxInjected）；共享记忆仅管理员可新增和删除"
        extra={
          <ModalForm<MemoryForm>
            title="新增长期记忆"
            width={560}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新增记忆
              </Button>
            }
            initialValues={{ shared: true }}
            onFinish={async (values) => {
              try {
                await knowledgeApi.createMemory(values);
                message.success('记忆已新增');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '新增失败'));
                return false;
              }
            }}
          >
            <ProFormText name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]} />
            <ProFormTextArea name="content" label="内容" rules={[{ required: true, message: '请输入内容' }]} />
            <ProFormSwitch name="shared" label="工作区共享（关闭后仅自己可见）" />
          </ModalForm>
        }
      >
        <Table<MemoryView>
          rowKey="id"
          dataSource={memories}
          pagination={false}
          columns={[
            { title: '标题', dataIndex: 'title', width: 180, ellipsis: true },
            { title: '内容', dataIndex: 'content', ellipsis: true },
            {
              title: '范围',
              dataIndex: 'shared',
              width: 90,
              render: (_, record) => (
                <Tag color={record.shared ? 'blue' : 'default'}>{record.shared ? '共享' : '个人'}</Tag>
              ),
            },
            {
              title: '操作',
              width: 90,
              render: (_, record) => (
                <Popconfirm
                  title="确认删除这条记忆？"
                  onConfirm={async () => {
                    try {
                      await knowledgeApi.removeMemory(record.id);
                      message.success('记忆已删除');
                      reload();
                    } catch (e) {
                      message.error(errorText(e, '删除失败'));
                    }
                  }}
                >
                  <Button size="small" danger type="link">
                    删除
                  </Button>
                </Popconfirm>
              ),
            },
          ]}
        />
      </ListPanel>

      <Drawer
        open={knowledgeChunksOpen}
        title={`分块预览 · ${knowledgeChunksDoc?.name ?? ''}`}
        width={540}
        onClose={() => setKnowledgeChunksOpen(false)}
      >
        <List
          loading={knowledgeChunksLoading}
          dataSource={knowledgeChunks}
          locale={{ emptyText: '暂无分块' }}
          renderItem={(chunk) => (
            <List.Item style={{ display: 'block' }}>
              <Space size={6} wrap>
                <Tag>#{chunk.ordinal + 1}</Tag>
                {chunk.anchor && <Tag color="blue">{chunk.anchor}</Tag>}
                <Tag color={chunk.hasEmbedding ? 'green' : 'default'}>
                  {chunk.hasEmbedding ? '已向量化' : '仅关键词'}
                </Tag>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {chunk.tokenCount} tokens
                </Typography.Text>
              </Space>
              <Typography.Paragraph style={{ margin: 'var(--pl-space-8) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-md)' }}>
                {chunk.text}
              </Typography.Paragraph>
            </List.Item>
          )}
        />
      </Drawer>

      <ModalForm<EmbeddingConfigForm>
        key={embeddingConfig ? `embedding-${embeddingConfig.id}` : 'embedding-new'}
        open={embeddingModalOpen}
        onOpenChange={setEmbeddingModalOpen}
        title="Embedding 配置（OpenAI 兼容 /embeddings）"
        width={560}
        modalProps={{ destroyOnHidden: true }}
        initialValues={{
          name: embeddingConfig?.name ?? '默认 Embedding',
          baseUrl: embeddingConfig?.baseUrl ?? '',
          model: embeddingConfig?.model ?? '',
          dimensions: embeddingConfig?.dimensions ?? undefined,
          apiKey: '',
        }}
        onFinish={async (values) => {
          try {
            await knowledgeApi.saveEmbedding(values);
            message.success('Embedding 配置已保存；已上传文档可点「重建索引」生成向量');
            reload();
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText name="name" label="配置名称" />
        <ProFormText
          name="baseUrl"
          label="Base URL"
          placeholder="https://api.example.com/v1"
          rules={[{ required: true, message: '请输入 Base URL' }]}
        />
        <ProFormText name="model" label="Embedding 模型" rules={[{ required: true, message: '请输入模型名' }]} />
        <ProFormDigit name="dimensions" label="维度（可选）" min={1} />
        <ProFormText.Password
          name="apiKey"
          label="API Key"
          placeholder={embeddingConfig?.hasApiKey ? '已配置，留空保持不变' : '只写不回显'}
        />
      </ModalForm>
    </Flex>
  );
}

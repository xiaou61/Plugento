import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import {
  Alert,
  App as AntApp,
  Badge,
  Button,
  Drawer,
  Empty,
  Flex,
  Form,
  Input,
  InputNumber,
  List,
  Modal,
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
  Tabs,
  Tag,
  Typography,
  Upload,
  UploadOutlined,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { knowledgeApi } from './api';
import {
  EVAL_MODE_LABELS,
  type EmbeddingConfigForm,
  type EmbeddingConfigView,
  type EvalCaseInput,
  type EvalRunView,
  type EvalSetView,
  type GapView,
  type KnowledgeBaseForm,
  type KnowledgeBaseView,
  type KnowledgeChunkRevisionView,
  type KnowledgeChunkView,
  type KnowledgeDocumentView,
  type KnowledgeSourceView,
  type KnowledgeTokenCreated,
  type KnowledgeTokenForm,
  type KnowledgeTokenView,
  type MemoryForm,
  type MemoryView,
  type SearchDebugView,
  type SourceRunView,
  type WikiPageView,
  type WikiRevisionView,
} from './types';

type MessageApi = ReturnType<typeof AntApp.useApp>['message'];

function formatTime(value: string | null | undefined): string {
  return value ? new Date(value).toLocaleString() : '—';
}

function parseCaseLines(text: string): EvalCaseInput[] {
  return text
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
    .filter((item): item is EvalCaseInput => item !== null);
}

function casesToLines(cases: EvalCaseInput[]): string {
  return cases.map((item) => `${item.query} => ${item.expectedDocumentName}`).join('\n');
}

const INTERVAL_OPTIONS = [
  { value: 0, label: '仅手动' },
  { value: 60, label: '每小时' },
  { value: 1440, label: '每天' },
  { value: 10080, label: '每周' },
];

function intervalLabel(minutes: number | undefined): string {
  const value = minutes ?? 0;
  const matched = INTERVAL_OPTIONS.find((item) => item.value === value);
  return matched ? matched.label : value > 0 ? `每 ${value} 分钟` : '仅手动';
}

export default function KnowledgePage() {
  const { message } = AntApp.useApp();
  const { capabilities } = useCapabilities();
  const knowledgeEnabled = capabilities.has('knowledge');
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [knowledgeBaseKey, setKnowledgeBaseKey] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState('docs');
  const [docs, setDocs] = useState<KnowledgeDocumentView[]>([]);
  const [hasPendingDocs, setHasPendingDocs] = useState(false);
  const [knowledgeChunksOpen, setKnowledgeChunksOpen] = useState(false);
  const [knowledgeChunksLoading, setKnowledgeChunksLoading] = useState(false);
  const [knowledgeChunksDoc, setKnowledgeChunksDoc] = useState<KnowledgeDocumentView | null>(null);
  const [knowledgeChunks, setKnowledgeChunks] = useState<KnowledgeChunkView[]>([]);
  const [chunkEditTarget, setChunkEditTarget] = useState<KnowledgeChunkView | null>(null);
  const [chunkEditText, setChunkEditText] = useState('');
  const [chunkEditSaving, setChunkEditSaving] = useState(false);
  const [revisionsChunk, setRevisionsChunk] = useState<KnowledgeChunkView | null>(null);
  const [chunkRevisions, setChunkRevisions] = useState<KnowledgeChunkRevisionView[]>([]);
  const [revisionsLoading, setRevisionsLoading] = useState(false);
  const [kindTagsDoc, setKindTagsDoc] = useState<KnowledgeDocumentView | null>(null);
  const [tagsDraft, setTagsDraft] = useState('');
  const [embeddingTesting, setEmbeddingTesting] = useState(false);
  const [embeddingConfig, setEmbeddingConfig] = useState<EmbeddingConfigView | null>(null);
  const [embeddingModalOpen, setEmbeddingModalOpen] = useState(false);
  const [profiles, setProfiles] = useState<EmbeddingConfigView[]>([]);
  const [profilesModalOpen, setProfilesModalOpen] = useState(false);
  const [memories, setMemories] = useState<MemoryView[]>([]);
  const [tokensModalOpen, setTokensModalOpen] = useState(false);
  const [tokens, setTokens] = useState<KnowledgeTokenView[]>([]);
  const [tokensLoading, setTokensLoading] = useState(false);
  const [tokenBases, setTokenBases] = useState<KnowledgeBaseView[]>([]);
  const [createdToken, setCreatedToken] = useState<KnowledgeTokenCreated | null>(null);

  const reload = () => setReloadKey((key) => key + 1);

  const loadTokens = () => {
    setTokensLoading(true);
    knowledgeApi
      .listTokens()
      .then((list) => setTokens(list))
      .catch((e) => message.error(errorText(e, '加载访问令牌失败')))
      .finally(() => setTokensLoading(false));
  };

  const openTokensModal = () => {
    setTokensModalOpen(true);
    loadTokens();
    fetchPaged<KnowledgeBaseView>('/api/v1/admin/knowledge-bases', { current: 1, pageSize: 100 }).then((result) =>
      setTokenBases(result.data),
    );
  };

  const mcpEndpoint = `${window.location.origin}/api/v1/mcp`;
  const mcpConfigText = createdToken
    ? JSON.stringify(
        {
          mcpServers: {
            'plugento-knowledge': {
              type: 'http',
              url: mcpEndpoint,
              headers: { Authorization: `Bearer ${createdToken.token}` },
            },
          },
        },
        null,
        2,
      )
    : '';

  useEffect(() => {
    if (!knowledgeEnabled) {
      setEmbeddingConfig(null);
      setMemories([]);
      setProfiles([]);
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
      .listEmbeddingProfiles()
      .then((list) => {
        if (active) setProfiles(list);
      })
      .catch(() => {
        if (active) setProfiles([]);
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
  }, [reloadKey, refreshToken, knowledgeEnabled]);

  useEffect(() => {
    setKnowledgeChunksOpen(false);
    setKnowledgeChunksDoc(null);
    setKnowledgeChunks([]);
    setHasPendingDocs(false);
    setDocs([]);
    setActiveTab('docs');
  }, [knowledgeBaseKey]);

  useEffect(() => {
    if (!knowledgeEnabled || !knowledgeBaseKey || !hasPendingDocs) return;
    const timer = window.setTimeout(() => setReloadKey((key) => key + 1), 1500);
    return () => window.clearTimeout(timer);
  }, [knowledgeEnabled, knowledgeBaseKey, hasPendingDocs, reloadKey]);

  const needsRebuildDocs = docs.filter(
    (doc) =>
      doc.embeddingModel &&
      embeddingConfig?.model &&
      doc.embeddingModel !== embeddingConfig.model &&
      doc.status !== 'ARCHIVED',
  );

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

  const baseColumns: ProColumns<KnowledgeBaseView>[] = [
    { title: '名称', dataIndex: 'name', width: 160, ellipsis: true },
    {
      title: 'Key',
      dataIndex: 'key',
      width: 150,
      render: (_, record) => <Typography.Text code>{record.key}</Typography.Text>,
    },
    { title: '说明', dataIndex: 'description', ellipsis: true },
    {
      title: '向量配置',
      dataIndex: 'embeddingProfileId',
      width: 150,
      render: (_, record) => {
        const bound = profiles.find((item) => item.id === record.embeddingProfileId);
        return bound ? <Tag color="blue">{bound.name}</Tag> : <Tag>默认</Tag>;
      },
    },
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
      width: 170,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type={knowledgeBaseKey === record.key ? 'primary' : 'link'}
            onClick={() => setKnowledgeBaseKey(record.key)}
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
    {
      title: '文档',
      dataIndex: 'name',
      width: 230,
      ellipsis: true,
      render: (_, record) => (
        <Space size={6}>
          <span>{record.name}</span>
          {record.sourceUrl && (
            <Typography.Link
              href={record.sourceUrl}
              target="_blank"
              rel="noreferrer"
              style={{ fontSize: 'var(--pl-font-sm)' }}
            >
              来源
            </Typography.Link>
          )}
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 130,
      render: (_, record) => (
        <Tag
          color={
            record.status === 'READY'
              ? 'green'
              : record.status === 'READY_LEXICAL'
                ? 'blue'
                : record.status === 'FAILED'
                  ? 'red'
                  : record.status === 'ARCHIVED'
                    ? 'default'
                    : 'gold'
          }
        >
          {record.status}
        </Tag>
      ),
    },
    { title: '分块', dataIndex: 'chunkCount', width: 70 },
    {
      title: '向量模型',
      dataIndex: 'embeddingModel',
      width: 150,
      render: (_, record) => {
        if (!record.embeddingModel) {
          return <Typography.Text type="secondary">仅关键词</Typography.Text>;
        }
        const stale = Boolean(embeddingConfig?.model && record.embeddingModel !== embeddingConfig.model);
        return (
          <Space size={4}>
            <span>{record.embeddingModel}</span>
            {stale && <Tag color="orange">需重建</Tag>}
          </Space>
        );
      },
    },
    {
      title: '标签',
      dataIndex: 'tags',
      width: 140,
      render: (_, record) =>
        record.tags && record.tags.length > 0 ? (
          <Space size={4} wrap>
            {record.tags.map((tag) => (
              <Tag key={tag}>{tag}</Tag>
            ))}
          </Space>
        ) : (
          '—'
        ),
    },
    {
      title: '错误',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) => record.errorMessage || '—',
    },
    {
      title: '操作',
      width: 270,
      render: (_, record) => (
        <Space size={4} wrap>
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
                message.success('已排入重建队列');
                reload();
              } catch (e) {
                message.error(errorText(e, '重建失败'));
              }
            }}
          >
            重建索引
          </Button>
          <Button
            size="small"
            type="link"
            onClick={() => {
              setKindTagsDoc(record);
              setTagsDraft((record.tags ?? []).join(', '));
            }}
          >
            标签
          </Button>
          {knowledgeBaseKey && (
            <Typography.Link
              href={knowledgeApi.documentDownloadUrl(knowledgeBaseKey, record.id)}
              target="_blank"
              rel="noreferrer"
              style={{ fontSize: 'var(--pl-font-sm)' }}
            >
              原文
            </Typography.Link>
          )}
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
            <Button onClick={() => setProfilesModalOpen(true)}>配置列表</Button>
            <Button onClick={openTokensModal}>访问令牌</Button>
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
              <Form.Item name="embeddingProfileId" label="Embedding 配置（可选）">
                <Select
                  allowClear
                  placeholder="默认（工作区默认配置）"
                  options={profiles.map((profile) => ({
                    value: profile.id,
                    label: `${profile.name} · ${profile.model}`,
                  }))}
                />
              </Form.Item>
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
          title={`知识库管理 · ${knowledgeBaseKey}`}
          hint="文档上传后后台解析分块索引；支持 md/txt/csv/json/html/pdf/docx/xlsx/pptx/图片/音频（图片需部署 OCR、音频需部署 ASR）"
          extra={
            <Space>
              <Popconfirm
                title="确认重建该知识库全部文档的索引？"
                onConfirm={async () => {
                  try {
                    const result = await knowledgeApi.reindexBase(knowledgeBaseKey);
                    message.success(`已排入重建队列 ${result.reindexed} 个文档`);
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
                accept=".md,.markdown,.txt,.csv,.json,.html,.htm,.pdf,.docx,.xlsx,.pptx,.png,.jpg,.jpeg,.webp,.mp3,.m4a,.wav,.ogg,.mp4,.webm"
                customRequest={async (options) => {
                  const file = options.file as File;
                  try {
                    const result = await knowledgeApi.uploadDoc(knowledgeBaseKey, file);
                    if (result.duplicated) {
                      message.info('文档内容与已有文档一致，已跳过重复上传');
                    } else if (result.status === 'FAILED') {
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
          <Tabs
            activeKey={activeTab}
            onChange={setActiveTab}
            items={[
              {
                key: 'docs',
                label: '文档',
                children: (
                  <>
                    {needsRebuildDocs.length > 0 && (
                      <Alert
                        type="warning"
                        showIcon
                        style={{ marginBottom: 'var(--pl-space-12)' }}
                        message={`Embedding 模型已变更为「${embeddingConfig?.model}」，当前页有 ${needsRebuildDocs.length} 篇旧向量文档需重建索引`}
                        action={
                          <Button
                            size="small"
                            onClick={async () => {
                              if (!knowledgeBaseKey) return;
                              try {
                                const result = await knowledgeApi.reindexBase(knowledgeBaseKey);
                                message.success(`已排入重建队列 ${result.reindexed} 个文档`);
                                reload();
                              } catch (e) {
                                message.error(errorText(e, '批量重建失败'));
                              }
                            }}
                          >
                            重建全部
                          </Button>
                        }
                      />
                    )}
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
                        setDocs(result.data);
                        setHasPendingDocs(
                          result.data.some((doc) => ['PENDING', 'PARSING', 'EMBEDDING'].includes(doc.status)),
                        );
                        return result;
                      }}
                    />
                  </>
                ),
              },
              {
                key: 'sources',
                label: '文档源',
                children: <SourcesPanel kbKey={knowledgeBaseKey} message={message} onSynced={reload} />,
              },
              {
                key: 'debug',
                label: '检索调试',
                children: <SearchDebugPanel kbKey={knowledgeBaseKey} message={message} />,
              },
              {
                key: 'eval',
                label: '评测与缺口',
                children: <EvalPanel kbKey={knowledgeBaseKey} reloadKey={reloadKey} message={message} />,
              },
              {
                key: 'wiki',
                label: 'Wiki 知识',
                children: <WikiPanel kbKey={knowledgeBaseKey} message={message} />,
              },
            ]}
          />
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
        width={560}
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
                <Button
                  size="small"
                  type="link"
                  onClick={() => {
                    setChunkEditTarget(chunk);
                    setChunkEditText(chunk.text);
                  }}
                >
                  编辑
                </Button>
                <Button
                  size="small"
                  type="link"
                  onClick={async () => {
                    if (!knowledgeBaseKey) return;
                    setRevisionsChunk(chunk);
                    setChunkRevisions([]);
                    setRevisionsLoading(true);
                    try {
                      setChunkRevisions(await knowledgeApi.listChunkRevisions(knowledgeBaseKey, chunk.id));
                    } catch (e) {
                      message.error(errorText(e, '加载修订记录失败'));
                    } finally {
                      setRevisionsLoading(false);
                    }
                  }}
                >
                  修订记录
                </Button>
              </Space>
              {chunk.headingPath && chunk.headingPath !== chunk.anchor && (
                <div style={{ marginTop: 'var(--pl-space-6)' }}>
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    标题路径：{chunk.headingPath}
                  </Typography.Text>
                </div>
              )}
              {chunk.parentText && (
                <div
                  style={{
                    marginTop: 'var(--pl-space-8)',
                    padding: 'var(--pl-space-8)',
                    background: 'var(--pl-color-fill-quaternary, #f6f8fa)',
                    borderRadius: 6,
                  }}
                >
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    父段（注入上下文）
                  </Typography.Text>
                  <Typography.Paragraph
                    style={{ margin: 'var(--pl-space-4) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-sm)' }}
                    ellipsis={{ rows: 4, expandable: true, symbol: '展开' }}
                  >
                    {chunk.parentText}
                  </Typography.Paragraph>
                </div>
              )}
              <Typography.Paragraph
                style={{ margin: 'var(--pl-space-8) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-md)' }}
              >
                {chunk.text}
              </Typography.Paragraph>
            </List.Item>
          )}
        />
      </Drawer>

      <Modal
        open={chunkEditTarget !== null}
        title="编辑分块"
        okText="保存并重建该块索引"
        confirmLoading={chunkEditSaving}
        onCancel={() => setChunkEditTarget(null)}
        onOk={async () => {
          if (!knowledgeBaseKey || !chunkEditTarget) return;
          if (!chunkEditText.trim()) {
            message.warning('分块内容不能为空');
            return;
          }
          setChunkEditSaving(true);
          try {
            await knowledgeApi.updateChunk(knowledgeBaseKey, chunkEditTarget.id, chunkEditText.trim());
            message.success('分块已更新并重建索引');
            setChunkEditTarget(null);
            if (knowledgeChunksDoc) {
              setKnowledgeChunks(await knowledgeApi.listChunks(knowledgeBaseKey, knowledgeChunksDoc.id));
            }
          } catch (e) {
            message.error(errorText(e, '保存分块失败'));
          } finally {
            setChunkEditSaving(false);
          }
        }}
      >
        <Input.TextArea
          rows={10}
          value={chunkEditText}
          onChange={(event) => setChunkEditText(event.target.value)}
          placeholder="修改分块正文；保存后会同步更新索引文本并重嵌该块"
        />
      </Modal>

      <Modal
        open={revisionsChunk !== null}
        title="分块修订记录"
        footer={null}
        width={680}
        onCancel={() => setRevisionsChunk(null)}
      >
        <List
          loading={revisionsLoading}
          dataSource={chunkRevisions}
          locale={{ emptyText: '暂无修订（首次编辑前会先保存当前内容）' }}
          renderItem={(revision) => (
            <List.Item
              actions={[
                <Popconfirm
                  key="rollback"
                  title="回滚到该版本？当前内容会先保存为新修订。"
                  onConfirm={async () => {
                    if (!knowledgeBaseKey || !revisionsChunk) return;
                    try {
                      await knowledgeApi.rollbackChunk(knowledgeBaseKey, revisionsChunk.id, revision.revisionNo);
                      message.success(`已回滚到修订 #${revision.revisionNo}`);
                      setRevisionsChunk(null);
                      if (knowledgeChunksDoc) {
                        setKnowledgeChunks(await knowledgeApi.listChunks(knowledgeBaseKey, knowledgeChunksDoc.id));
                      }
                    } catch (e) {
                      message.error(errorText(e, '回滚失败'));
                    }
                  }}
                >
                  <Button size="small" type="link">
                    回滚
                  </Button>
                </Popconfirm>,
              ]}
            >
              <div style={{ width: '100%' }}>
                <Typography.Text strong>修订 #{revision.revisionNo}</Typography.Text>
                <Typography.Text
                  type="secondary"
                  style={{ marginLeft: 'var(--pl-space-8)', fontSize: 'var(--pl-font-sm)' }}
                >
                  {formatTime(revision.createdAt)}
                </Typography.Text>
                <Typography.Paragraph
                  style={{ margin: 'var(--pl-space-6) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-sm)' }}
                  ellipsis={{ rows: 3, expandable: true, symbol: '展开' }}
                >
                  {revision.text}
                </Typography.Paragraph>
              </div>
            </List.Item>
          )}
        />
      </Modal>

      <Modal
        open={kindTagsDoc !== null}
        title={`文档标签 · ${kindTagsDoc?.name ?? ''}`}
        okText="保存"
        cancelText="取消"
        onCancel={() => setKindTagsDoc(null)}
        onOk={async () => {
          if (!knowledgeBaseKey || !kindTagsDoc) return;
          const tags = tagsDraft
            .split(/[,，]/)
            .map((item) => item.trim())
            .filter(Boolean);
          try {
            await knowledgeApi.updateDocTags(knowledgeBaseKey, kindTagsDoc.id, tags);
            message.success('标签已保存');
            setKindTagsDoc(null);
            reload();
          } catch (e) {
            message.error(errorText(e, '保存标签失败'));
          }
        }}
      >
        <Input
          value={tagsDraft}
          onChange={(event) => setTagsDraft(event.target.value)}
          placeholder="多个标签用逗号分隔，例如 合同, 2026"
        />
      </Modal>

      <ModalForm<EmbeddingConfigForm>
        key={embeddingConfig ? `embedding-${embeddingConfig.id}` : 'embedding-new'}
        open={embeddingModalOpen}
        onOpenChange={setEmbeddingModalOpen}
        title="默认 Embedding 配置（OpenAI 兼容 /embeddings）"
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

      <Modal
        open={profilesModalOpen}
        title="Embedding 配置列表（可在新增知识库时按库绑定）"
        footer={null}
        width={640}
        onCancel={() => setProfilesModalOpen(false)}
      >
        <Flex vertical gap="var(--pl-space-12)">
          <List
            size="small"
            bordered
            dataSource={profiles}
            locale={{ emptyText: '暂无 Embedding 配置' }}
            renderItem={(profile) => (
              <List.Item
                actions={[
                  <Popconfirm
                    key="del"
                    title="确认删除该 Embedding 配置？（被知识库绑定时不可删除）"
                    onConfirm={async () => {
                      try {
                        await knowledgeApi.deleteEmbeddingProfile(profile.id);
                        message.success('Embedding 配置已删除');
                        reload();
                      } catch (e) {
                        message.error(errorText(e, '删除失败'));
                      }
                    }}
                  >
                    <Button size="small" danger type="link">
                      删除
                    </Button>
                  </Popconfirm>,
                ]}
              >
                <Space size={6} wrap>
                  <Typography.Text strong>{profile.name}</Typography.Text>
                  {profile.isDefault && <Tag color="blue">默认</Tag>}
                  <Tag>{profile.model}</Tag>
                  <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                    {profile.baseUrl}
                  </Typography.Text>
                </Space>
              </List.Item>
            )}
          />
          <ModalForm<EmbeddingConfigForm>
            title="新增 Embedding 配置"
            width={520}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新增配置
              </Button>
            }
            onFinish={async (values) => {
              try {
                await knowledgeApi.createEmbeddingProfile(values);
                message.success('Embedding 配置已新增');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '新增失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="配置名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormText
              name="baseUrl"
              label="Base URL"
              placeholder="https://api.example.com/v1"
              rules={[{ required: true, message: '请输入 Base URL' }]}
            />
            <ProFormText name="model" label="Embedding 模型" rules={[{ required: true, message: '请输入模型名' }]} />
            <ProFormDigit name="dimensions" label="维度（可选）" min={1} />
            <ProFormText.Password name="apiKey" label="API Key" placeholder="只写不回显" />
          </ModalForm>
        </Flex>
      </Modal>

      <Modal
        open={tokensModalOpen}
        title="知识库访问令牌（MCP / 外部 AI 工具）"
        footer={null}
        width={860}
        onCancel={() => setTokensModalOpen(false)}
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Typography.Text type="secondary">
            外部 AI 工具（Claude Code、Cursor、Dify 等）用令牌调用{' '}
            <Typography.Text code copyable>
              {mcpEndpoint}
            </Typography.Text>
            （MCP 协议，请求头 Authorization: Bearer 令牌），可检索限定范围内的知识库；令牌只读，可随时吊销。
          </Typography.Text>
          <Table<KnowledgeTokenView>
            rowKey="id"
            size="small"
            loading={tokensLoading}
            dataSource={tokens}
            pagination={false}
            locale={{ emptyText: '暂无访问令牌' }}
            columns={[
              {
                title: '名称',
                dataIndex: 'name',
                render: (_, token) => (
                  <Space size={6} wrap>
                    <Typography.Text strong>{token.name}</Typography.Text>
                    <Tag>{token.tokenPrefix}…</Tag>
                  </Space>
                ),
              },
              {
                title: '知识库范围',
                dataIndex: 'kbKeys',
                render: (_, token) => {
                  if (!token.kbKeys) return '全部已启用知识库';
                  return token.kbKeys.length > 0 ? token.kbKeys.join('、') : '未限定任何知识库';
                },
              },
              {
                title: '最近使用',
                dataIndex: 'lastUsedAt',
                render: (value: string | null) => formatTime(value),
              },
              {
                title: '有效期',
                dataIndex: 'expiresAt',
                render: (value: string | null) => {
                  if (!value) return '永不过期';
                  const expired = new Date(value).getTime() < Date.now();
                  return (
                    <Space size={4}>
                      <span>{formatTime(value)}</span>
                      {expired && <Tag>已过期</Tag>}
                    </Space>
                  );
                },
              },
              {
                title: '工具范围',
                dataIndex: 'tools',
                render: (_, token) => (token.tools && token.tools.length > 0 ? token.tools.join('、') : '全部工具'),
              },
              {
                title: '限流',
                dataIndex: 'rateLimitPerMinute',
                width: 96,
                render: (_, token) =>
                  token.rateLimitPerMinute && token.rateLimitPerMinute > 0
                    ? `${token.rateLimitPerMinute}/分钟`
                    : '不限',
              },
              {
                title: '创建时间',
                dataIndex: 'createdAt',
                render: (value: string) => formatTime(value),
              },
              {
                title: '操作',
                key: 'actions',
                render: (_, token) => (
                  <Popconfirm
                    title="确认吊销该令牌？吊销后使用它的外部工具将立即失效。"
                    onConfirm={async () => {
                      try {
                        await knowledgeApi.revokeToken(token.id);
                        message.success('访问令牌已吊销');
                        loadTokens();
                      } catch (e) {
                        message.error(errorText(e, '吊销失败'));
                      }
                    }}
                  >
                    <Button size="small" danger type="link">
                      吊销
                    </Button>
                  </Popconfirm>
                ),
              },
            ]}
          />
          <ModalForm<KnowledgeTokenForm>
            title="新增访问令牌"
            width={520}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新增令牌
              </Button>
            }
            onFinish={async (values) => {
              try {
                const created = await knowledgeApi.createToken(values);
                setCreatedToken(created);
                loadTokens();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText
              name="name"
              label="名称"
              placeholder="例如 claude-code"
              rules={[{ required: true, message: '请输入名称' }]}
            />
            <Form.Item name="kbKeys" label="限定知识库（可选）">
              <Select
                mode="multiple"
                allowClear
                placeholder="不选 = 全部已启用知识库"
                options={tokenBases.map((base) => ({
                  value: base.key,
                  label: `${base.name}（${base.key}）`,
                }))}
              />
            </Form.Item>
            <Form.Item name="tools" label="允许的 MCP 工具（可选）">
              <Select
                mode="multiple"
                allowClear
                placeholder="不选 = 全部工具"
                options={[
                  { value: 'list_knowledge_bases', label: 'list_knowledge_bases' },
                  { value: 'knowledge_search', label: 'knowledge_search' },
                  { value: 'knowledge_fetch', label: 'knowledge_fetch' },
                  { value: 'read_document', label: 'read_document' },
                ]}
              />
            </Form.Item>
            <ProFormDigit name="rateLimitPerMinute" label="限流（次/分钟，0 = 不限）" min={0} max={600} />
            <ProFormDigit name="expiresInDays" label="有效期（天，可选）" min={1} max={3650} />
          </ModalForm>
        </Flex>
      </Modal>

      <Modal
        open={createdToken !== null}
        title="访问令牌已创建"
        width={640}
        maskClosable={false}
        onCancel={() => setCreatedToken(null)}
        footer={
          <Button type="primary" onClick={() => setCreatedToken(null)}>
            我已保存
          </Button>
        }
      >
        {createdToken && (
          <Flex vertical gap="var(--pl-space-12)">
            <Alert type="warning" showIcon message="令牌明文只显示这一次，关闭后无法再次查看，请立即复制保存。" />
            <div>
              <Typography.Text type="secondary">访问令牌</Typography.Text>
              <Typography.Paragraph code copyable style={{ margin: '4px 0 0', wordBreak: 'break-all' }}>
                {createdToken.token}
              </Typography.Paragraph>
            </div>
            <div>
              <Typography.Text type="secondary">MCP 端点</Typography.Text>
              <Typography.Paragraph code copyable style={{ margin: '4px 0 0', wordBreak: 'break-all' }}>
                {mcpEndpoint}
              </Typography.Paragraph>
            </div>
            <div>
              <Typography.Text type="secondary">客户端配置示例（支持 HTTP MCP 的客户端）</Typography.Text>
              <Typography.Paragraph
                code
                copyable={{ text: mcpConfigText }}
                style={{ margin: '4px 0 0', whiteSpace: 'pre-wrap', wordBreak: 'break-all' }}
              >
                {mcpConfigText}
              </Typography.Paragraph>
            </div>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              可用工具：knowledge_search（按问题检索）、knowledge_fetch（按 chunkId 读取原文与来源）。
            </Typography.Text>
          </Flex>
        )}
      </Modal>
    </Flex>
  );
}

// ---------------- 文档源 ----------------

function WikiPanel({ kbKey, message }: { kbKey: string; message: MessageApi }) {
  const [pages, setPages] = useState<WikiPageView[]>([]);
  const [loading, setLoading] = useState(false);
  const [compiling, setCompiling] = useState(false);
  const [editing, setEditing] = useState<WikiPageView | null>(null);
  const [editTitle, setEditTitle] = useState('');
  const [editContent, setEditContent] = useState('');
  const [saving, setSaving] = useState(false);
  const [revisionsSlug, setRevisionsSlug] = useState<string | null>(null);
  const [revisions, setRevisions] = useState<WikiRevisionView[]>([]);
  const [revisionsLoading, setRevisionsLoading] = useState(false);

  async function load() {
    setLoading(true);
    try {
      setPages(await knowledgeApi.listWikiPages(kbKey));
    } catch (e) {
      message.error(errorText(e, '加载 Wiki 页面失败'));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    setPages([]);
    void load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [kbKey]);

  async function compile() {
    setCompiling(true);
    try {
      const result = await knowledgeApi.compileWiki(kbKey);
      message.success(`Wiki 编译完成：新增 ${result.created}、更新 ${result.updated}、跳过 ${result.skipped}`);
      await load();
    } catch (e) {
      message.error(errorText(e, '编译 Wiki 失败'));
    } finally {
      setCompiling(false);
    }
  }

  async function openRevisions(slug: string) {
    setRevisionsSlug(slug);
    setRevisions([]);
    setRevisionsLoading(true);
    try {
      setRevisions(await knowledgeApi.listWikiRevisions(kbKey, slug));
    } catch (e) {
      message.error(errorText(e, '加载修订记录失败'));
    } finally {
      setRevisionsLoading(false);
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-12)">
      <Flex justify="space-between" align="center" wrap gap="var(--pl-space-8)">
        <Typography.Text type="secondary">
          从 READY 文档编译互链 Wiki 页面（知识索引 + 每篇文档一页，带来源锚点）；可编辑、查看修订并回滚。
        </Typography.Text>
        <Button type="primary" loading={compiling} onClick={() => void compile()}>
          编译 Wiki
        </Button>
      </Flex>
      <Table<WikiPageView>
        rowKey="slug"
        size="small"
        loading={loading}
        dataSource={pages}
        pagination={false}
        locale={{ emptyText: '暂无 Wiki 页面，点击「编译 Wiki」从文档生成' }}
        columns={[
          {
            title: '页面',
            dataIndex: 'title',
            render: (_, page) => (
              <Space size={6} wrap>
                <Typography.Text strong>{page.title}</Typography.Text>
                <Tag>{page.slug}</Tag>
              </Space>
            ),
          },
          {
            title: '版本',
            dataIndex: 'versionNo',
            width: 70,
            render: (_, page) => `v${page.versionNo}`,
          },
          {
            title: '来源锚点',
            dataIndex: 'sourceRefs',
            width: 90,
            render: (_, page) => page.sourceRefs.length,
          },
          {
            title: '更新时间',
            dataIndex: 'updatedAt',
            width: 170,
            render: (value: string) => formatTime(value),
          },
          {
            title: '操作',
            key: 'actions',
            width: 160,
            render: (_, page) => (
              <Space size={4}>
                <Button
                  size="small"
                  type="link"
                  onClick={() => {
                    setEditing(page);
                    setEditTitle(page.title);
                    setEditContent(page.contentMd);
                  }}
                >
                  编辑
                </Button>
                <Button size="small" type="link" onClick={() => void openRevisions(page.slug)}>
                  修订记录
                </Button>
              </Space>
            ),
          },
        ]}
      />

      <Modal
        open={editing !== null}
        title={`编辑 Wiki · ${editing?.slug ?? ''}`}
        width={860}
        okText="保存（自动生成修订）"
        confirmLoading={saving}
        onCancel={() => setEditing(null)}
        onOk={async () => {
          if (!editing) return;
          if (!editTitle.trim() || !editContent.trim()) {
            message.warning('标题和正文不能为空');
            return;
          }
          setSaving(true);
          try {
            await knowledgeApi.updateWikiPage(kbKey, editing.slug, editTitle.trim(), editContent.trim());
            message.success('Wiki 页面已保存');
            setEditing(null);
            await load();
          } catch (e) {
            message.error(errorText(e, '保存 Wiki 页面失败'));
          } finally {
            setSaving(false);
          }
        }}
      >
        <Flex vertical gap="var(--pl-space-8)">
          <Input value={editTitle} onChange={(event) => setEditTitle(event.target.value)} placeholder="页面标题" />
          <Input.TextArea
            rows={18}
            value={editContent}
            onChange={(event) => setEditContent(event.target.value)}
            placeholder="Markdown 正文；可引用来源锚点，例如：来源：文档名#章节"
          />
        </Flex>
      </Modal>

      <Modal
        open={revisionsSlug !== null}
        title={`修订记录 · ${revisionsSlug ?? ''}`}
        footer={null}
        width={720}
        onCancel={() => setRevisionsSlug(null)}
      >
        <List
          loading={revisionsLoading}
          dataSource={revisions}
          locale={{ emptyText: '暂无修订（首次编辑或重新编译前会先保存当前内容）' }}
          renderItem={(revision) => (
            <List.Item
              actions={[
                <Popconfirm
                  key="rollback"
                  title="回滚到该版本？当前内容会先保存为新修订。"
                  onConfirm={async () => {
                    if (!revisionsSlug) return;
                    try {
                      await knowledgeApi.rollbackWikiPage(kbKey, revisionsSlug, revision.versionNo);
                      message.success(`已回滚到 v${revision.versionNo}`);
                      setRevisionsSlug(null);
                      await load();
                    } catch (e) {
                      message.error(errorText(e, '回滚失败'));
                    }
                  }}
                >
                  <Button size="small" type="link">
                    回滚
                  </Button>
                </Popconfirm>,
              ]}
            >
              <div style={{ width: '100%' }}>
                <Typography.Text strong>
                  v{revision.versionNo} · {revision.title}
                </Typography.Text>
                <Typography.Text
                  type="secondary"
                  style={{ marginLeft: 'var(--pl-space-8)', fontSize: 'var(--pl-font-sm)' }}
                >
                  {formatTime(revision.createdAt)}
                </Typography.Text>
                <Typography.Paragraph
                  style={{ margin: 'var(--pl-space-6) 0 0', whiteSpace: 'pre-wrap', fontSize: 'var(--pl-font-sm)' }}
                  ellipsis={{ rows: 3, expandable: true, symbol: '展开' }}
                >
                  {revision.contentMd}
                </Typography.Paragraph>
              </div>
            </List.Item>
          )}
        />
      </Modal>
    </Flex>
  );
}

function SourcesPanel({ kbKey, message, onSynced }: { kbKey: string; message: MessageApi; onSynced: () => void }) {
  const [sources, setSources] = useState<KnowledgeSourceView[]>([]);
  const [name, setName] = useState('');
  const [connectorType, setConnectorType] = useState('http-json');
  const [url, setUrl] = useState('');
  const [baseUrl, setBaseUrl] = useState('');
  const [spaceKey, setSpaceKey] = useState('');
  const [maxPages, setMaxPages] = useState('');
  const [documentIds, setDocumentIds] = useState('');
  const [apiBaseUrl, setApiBaseUrl] = useState('');
  const [urlsText, setUrlsText] = useState('');
  const [sitemapUrl, setSitemapUrl] = useState('');
  const [email, setEmail] = useState('');
  const [apiToken, setApiToken] = useState('');
  const [appId, setAppId] = useState('');
  const [appSecret, setAppSecret] = useState('');
  const [syncInterval, setSyncInterval] = useState(0);
  const [creating, setCreating] = useState(false);
  const [runsSource, setRunsSource] = useState<KnowledgeSourceView | null>(null);
  const [runs, setRuns] = useState<SourceRunView[]>([]);
  const [runsLoading, setRunsLoading] = useState(false);
  const [editing, setEditing] = useState<KnowledgeSourceView | null>(null);
  const [editName, setEditName] = useState('');
  const [editConfig, setEditConfig] = useState('');
  const [editInterval, setEditInterval] = useState(0);

  async function refresh() {
    try {
      setSources(await knowledgeApi.listSources(kbKey));
    } catch {
      setSources([]);
    }
  }

  useEffect(() => {
    setSources([]);
    void refresh();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [kbKey]);

  function buildConfig(): string | null {
    switch (connectorType) {
      case 'http-json':
        return url.trim() ? JSON.stringify({ url: url.trim() }) : null;
      case 'confluence': {
        if (!baseUrl.trim() || !spaceKey.trim()) return null;
        const config: Record<string, unknown> = { baseUrl: baseUrl.trim(), spaceKey: spaceKey.trim() };
        const pages = Number(maxPages);
        if (Number.isFinite(pages) && pages > 0) config.maxPages = pages;
        return JSON.stringify(config);
      }
      case 'feishu-docx': {
        const ids = documentIds
          .split(/[\s,，]+/)
          .map((item) => item.trim())
          .filter(Boolean);
        if (ids.length === 0) return null;
        const config: Record<string, unknown> = { documentIds: ids };
        if (apiBaseUrl.trim()) config.apiBaseUrl = apiBaseUrl.trim();
        return JSON.stringify(config);
      }
      case 'web': {
        const urls = urlsText
          .split(/\r?\n/)
          .map((item) => item.trim())
          .filter(Boolean);
        if (urls.length > 0) return JSON.stringify({ urls });
        if (sitemapUrl.trim()) return JSON.stringify({ sitemapUrl: sitemapUrl.trim() });
        return null;
      }
      default:
        return null;
    }
  }

  function buildSecrets(): Record<string, string> {
    const secrets: Record<string, string> = {};
    if (connectorType === 'confluence') {
      if (email.trim()) secrets.email = email.trim();
      if (apiToken.trim()) secrets.apiToken = apiToken.trim();
    } else if (connectorType === 'feishu-docx') {
      if (appId.trim()) secrets.appId = appId.trim();
      if (appSecret.trim()) secrets.appSecret = appSecret.trim();
    }
    return secrets;
  }

  async function createSource() {
    const config = buildConfig();
    if (!name.trim() || !config) {
      message.warning('请填写来源名称与对应连接器的必填配置');
      return;
    }
    setCreating(true);
    try {
      await knowledgeApi.createSource(kbKey, name.trim(), connectorType, config, buildSecrets(), syncInterval);
      message.success('文档源已登记');
      setName('');
      setUrl('');
      setBaseUrl('');
      setSpaceKey('');
      setMaxPages('');
      setDocumentIds('');
      setApiBaseUrl('');
      setUrlsText('');
      setSitemapUrl('');
      setEmail('');
      setApiToken('');
      setAppId('');
      setAppSecret('');
      await refresh();
    } catch (e) {
      message.error(errorText(e, '登记文档源失败'));
    } finally {
      setCreating(false);
    }
  }

  async function syncSource(id: number) {
    try {
      const result = await knowledgeApi.syncSource(kbKey, id);
      if (result.status === 'FAILED' || result.status === 'ERROR') {
        message.warning(`同步失败：${result.lastError ?? ''}`);
      } else {
        message.success(`已同步 ${result.synced} 篇文档`);
      }
      await refresh();
      onSynced();
    } catch (e) {
      message.error(errorText(e, '同步文档源失败'));
    }
  }

  async function showRuns(source: KnowledgeSourceView) {
    setRunsSource(source);
    setRuns([]);
    setRunsLoading(true);
    try {
      setRuns(await knowledgeApi.listSourceRuns(kbKey, source.id));
    } catch (e) {
      message.error(errorText(e, '加载同步记录失败'));
    } finally {
      setRunsLoading(false);
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-12)">
      <Flex gap="var(--pl-space-8)" wrap align="center">
        <Select
          value={connectorType}
          style={{ width: 140 }}
          aria-label="文档源连接器类型"
          options={[
            { value: 'http-json', label: 'http-json' },
            { value: 'confluence', label: 'Confluence' },
            { value: 'feishu-docx', label: '飞书云文档' },
            { value: 'web', label: '网页 / Sitemap' },
          ]}
          onChange={(value) => setConnectorType(String(value))}
        />
        <Input
          placeholder="来源名称"
          value={name}
          onChange={(event) => setName(event.target.value)}
          style={{ width: 150 }}
        />
        {connectorType === 'http-json' && (
          <Input
            placeholder='{"url":"https://docs.example.com/list.json"} 中的 url'
            value={url}
            onChange={(event) => setUrl(event.target.value)}
            style={{ flex: 1, minWidth: 240 }}
          />
        )}
        {connectorType === 'confluence' && (
          <>
            <Input
              placeholder="baseUrl，如 https://wiki.example.com"
              value={baseUrl}
              onChange={(event) => setBaseUrl(event.target.value)}
              style={{ width: 230 }}
            />
            <Input
              placeholder="spaceKey"
              value={spaceKey}
              onChange={(event) => setSpaceKey(event.target.value)}
              style={{ width: 120 }}
            />
            <Input
              placeholder="最多页数（默认 10 页×50 条）"
              value={maxPages}
              onChange={(event) => setMaxPages(event.target.value)}
              style={{ width: 170 }}
            />
            <Input.Password
              placeholder="凭据 email"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              style={{ width: 150 }}
            />
            <Input.Password
              placeholder="凭据 apiToken"
              value={apiToken}
              onChange={(event) => setApiToken(event.target.value)}
              style={{ width: 160 }}
            />
          </>
        )}
        {connectorType === 'feishu-docx' && (
          <>
            <Input
              placeholder="documentIds，逗号分隔"
              value={documentIds}
              onChange={(event) => setDocumentIds(event.target.value)}
              style={{ width: 220 }}
            />
            <Input
              placeholder="apiBaseUrl（可选）"
              value={apiBaseUrl}
              onChange={(event) => setApiBaseUrl(event.target.value)}
              style={{ width: 160 }}
            />
            <Input.Password
              placeholder="凭据 appId"
              value={appId}
              onChange={(event) => setAppId(event.target.value)}
              style={{ width: 140 }}
            />
            <Input.Password
              placeholder="凭据 appSecret"
              value={appSecret}
              onChange={(event) => setAppSecret(event.target.value)}
              style={{ width: 150 }}
            />
          </>
        )}
        {connectorType === 'web' && (
          <>
            <Input.TextArea
              placeholder="页面地址，每行一个（最多 50 个）"
              value={urlsText}
              onChange={(event) => setUrlsText(event.target.value)}
              autoSize={{ minRows: 1, maxRows: 4 }}
              style={{ flex: 1, minWidth: 240 }}
            />
            <Input
              placeholder="或 sitemapUrl"
              value={sitemapUrl}
              onChange={(event) => setSitemapUrl(event.target.value)}
              style={{ width: 200 }}
            />
          </>
        )}
        <Select
          value={syncInterval}
          style={{ width: 110 }}
          aria-label="自动同步周期"
          options={INTERVAL_OPTIONS}
          onChange={(value) => setSyncInterval(Number(value))}
        />
        <Button loading={creating} onClick={() => void createSource()}>
          登记来源
        </Button>
      </Flex>

      {sources.length > 0 && (
        <List
          size="small"
          bordered
          dataSource={sources}
          renderItem={(source) => (
            <List.Item
              actions={[
                <Button key="sync" size="small" type="link" onClick={() => void syncSource(source.id)}>
                  同步
                </Button>,
                <Button key="runs" size="small" type="link" onClick={() => void showRuns(source)}>
                  记录
                </Button>,
                <Button
                  key="edit"
                  size="small"
                  type="link"
                  onClick={() => {
                    setEditing(source);
                    setEditName(source.name);
                    setEditConfig(source.configJson);
                    setEditInterval(source.syncIntervalMinutes ?? 0);
                  }}
                >
                  编辑
                </Button>,
                <Popconfirm
                  key="del"
                  title="确认删除该文档源？"
                  onConfirm={async () => {
                    try {
                      await knowledgeApi.deleteSource(kbKey, source.id);
                      message.success('文档源已删除');
                      await refresh();
                    } catch (e) {
                      message.error(errorText(e, '删除文档源失败'));
                    }
                  }}
                >
                  <Button size="small" type="link" danger>
                    删除
                  </Button>
                </Popconfirm>,
              ]}
            >
              <Flex align="center" gap="var(--pl-space-8)" wrap>
                <Typography.Text strong>{source.name}</Typography.Text>
                <Tag>{source.connectorType}</Tag>
                <Tag>{intervalLabel(source.syncIntervalMinutes)}</Tag>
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
                  {(source.configuredSecrets?.length ?? 0) > 0 ? ` · 凭据 ${source.configuredSecrets?.join('/')}` : ''}
                  {source.lastSyncAt ? ` · ${formatTime(source.lastSyncAt)}` : ' · 未同步'}
                  {source.nextSyncAt ? ` · 下次 ${formatTime(source.nextSyncAt)}` : ''}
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

      <Modal
        open={runsSource !== null}
        title={`同步记录 · ${runsSource?.name ?? ''}`}
        footer={null}
        width={720}
        onCancel={() => setRunsSource(null)}
      >
        <Table<SourceRunView>
          rowKey="id"
          size="small"
          loading={runsLoading}
          dataSource={runs}
          pagination={false}
          locale={{ emptyText: '暂无同步记录' }}
          columns={[
            {
              title: '开始时间',
              dataIndex: 'startedAt',
              width: 170,
              render: (_, record) => formatTime(record.startedAt),
            },
            {
              title: '触发',
              dataIndex: 'trigger',
              width: 80,
              render: (_, record) => (record.trigger === 'SCHEDULE' ? '定时' : '手动'),
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 80,
              render: (_, record) => <Tag color={record.status === 'SYNCED' ? 'green' : 'red'}>{record.status}</Tag>,
            },
            {
              title: '同步/跳过/归档',
              width: 130,
              render: (_, record) => `${record.synced} / ${record.skipped} / ${record.archived}`,
            },
            { title: '错误', dataIndex: 'error', ellipsis: true, render: (_, record) => record.error || '—' },
          ]}
        />
      </Modal>

      <Modal
        open={editing !== null}
        title={`编辑文档源 · ${editing?.name ?? ''}`}
        okText="保存"
        cancelText="取消"
        width={620}
        onCancel={() => setEditing(null)}
        onOk={async () => {
          if (!editing) return;
          try {
            JSON.parse(editConfig);
          } catch {
            message.warning('配置需为合法 JSON 对象');
            return;
          }
          try {
            await knowledgeApi.updateSource(kbKey, editing.id, {
              name: editName.trim(),
              config: editConfig.trim(),
              syncIntervalMinutes: editInterval,
            });
            message.success('文档源已更新');
            setEditing(null);
            await refresh();
          } catch (e) {
            message.error(errorText(e, '更新文档源失败'));
          }
        }}
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Input value={editName} onChange={(event) => setEditName(event.target.value)} addonBefore="名称" />
          <Select
            value={editInterval}
            options={INTERVAL_OPTIONS}
            onChange={(value) => setEditInterval(Number(value))}
            aria-label="同步周期"
          />
          <Input.TextArea
            value={editConfig}
            onChange={(event) => setEditConfig(event.target.value)}
            autoSize={{ minRows: 3, maxRows: 6 }}
            placeholder='配置 JSON，例如 {"url":"https://docs.example.com/list.json"}'
          />
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            凭据保持不变；修改凭据请删除后重新登记。
          </Typography.Text>
        </Flex>
      </Modal>
    </Flex>
  );
}

// ---------------- 检索调试 ----------------

function SearchDebugPanel({ kbKey, message }: { kbKey: string; message: MessageApi }) {
  const [query, setQuery] = useState('');
  const [mode, setMode] = useState('default');
  const [topK, setTopK] = useState<number>(5);
  const [tagsText, setTagsText] = useState('');
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<SearchDebugView | null>(null);

  async function run() {
    if (!query.trim()) return;
    setLoading(true);
    const tags = tagsText
      .split(/[,，]/)
      .map((tag) => tag.trim())
      .filter(Boolean);
    try {
      setResult(
        await knowledgeApi.searchDebug(
          kbKey,
          query.trim(),
          topK,
          mode === 'default' ? undefined : Number(mode),
          tags.length > 0 ? tags : undefined,
        ),
      );
    } catch (e) {
      message.error(errorText(e, '检索调试失败'));
    } finally {
      setLoading(false);
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-12)">
      <Flex gap="var(--pl-space-8)" wrap align="center">
        <Input
          placeholder="召回测试：输入一个问题，查看分阶段得分与最终注入片段"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          onPressEnter={() => void run()}
          style={{ flex: 1, minWidth: 240 }}
        />
        <Select
          value={mode}
          style={{ width: 150 }}
          aria-label="临时检索模式"
          options={[
            { value: 'default', label: '模式：跟随设置' },
            { value: '0', label: '快速（纯检索）' },
            { value: '1', label: '均衡（+判断）' },
            { value: '2', label: '深度（+多跳）' },
          ]}
          onChange={(value) => setMode(String(value))}
        />
        <Input
          placeholder="标签过滤（逗号分隔，可选）"
          value={tagsText}
          onChange={(event) => setTagsText(event.target.value)}
          style={{ width: 200 }}
        />
        <InputNumber
          min={1}
          max={20}
          value={topK}
          onChange={(value) => setTopK(typeof value === 'number' ? value : 5)}
          aria-label="TopK"
        />
        <Button type="primary" loading={loading} onClick={() => void run()}>
          检索
        </Button>
      </Flex>
      {result && (
        <>
          <Space wrap size={8}>
            <Tag color="blue">模式 {EVAL_MODE_LABELS[result.mode] ?? result.mode}</Tag>
            <Tag>多跳轮数 {result.rounds}</Tag>
            <Tag>候选 {result.candidateCount}</Tag>
            <Tag>判断 {result.judgedCount}</Tag>
            <Tag>耗时 {result.latencyMs}ms</Tag>
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            查询变体：{result.variants.join(' ｜ ')}
            {result.hops.length > 0 ? ` · 扩展词：${result.hops.join(' ｜ ')}` : ''}
          </Typography.Text>
          <Table
            rowKey="chunkId"
            size="small"
            pagination={false}
            dataSource={result.candidates}
            locale={{ emptyText: '没有候选片段' }}
            scroll={{ x: 960 }}
            columns={[
              {
                title: '文档 / 锚点',
                width: 200,
                render: (_, record) => (
                  <Flex vertical>
                    <span>{record.documentName}</span>
                    <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                      {record.anchor}
                    </Typography.Text>
                  </Flex>
                ),
              },
              { title: '片段', dataIndex: 'snippet', ellipsis: true },
              {
                title: '词名次',
                dataIndex: 'lexicalRank',
                width: 74,
                render: (_, record) => record.lexicalRank || '—',
              },
              {
                title: '向量名次',
                dataIndex: 'vectorRank',
                width: 84,
                render: (_, record) => record.vectorRank || '—',
              },
              {
                title: '融合分',
                dataIndex: 'fusedScore',
                width: 86,
                render: (_, record) => record.fusedScore.toFixed(4),
              },
              {
                title: '判断分',
                dataIndex: 'judgeScore',
                width: 80,
                render: (_, record) =>
                  record.judgeScore === null || record.judgeScore === undefined ? '—' : record.judgeScore,
              },
              {
                title: '结果',
                width: 96,
                render: (_, record) =>
                  record.injected ? <Tag color="green">注入 #{record.finalRank}</Tag> : <Tag>未注入</Tag>,
              },
            ]}
          />
        </>
      )}
      {!result && (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description="输入问题查看召回、判断与注入的全过程（与 Run 注入走同一管线）"
        />
      )}
    </Flex>
  );
}

// ---------------- 评测与缺口 ----------------

function EvalPanel({ kbKey, reloadKey, message }: { kbKey: string; reloadKey: number; message: MessageApi }) {
  const [sets, setSets] = useState<EvalSetView[]>([]);
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [runs, setRuns] = useState<EvalRunView[]>([]);
  const [running, setRunning] = useState(false);
  const [latest, setLatest] = useState<EvalRunView | null>(null);
  const [gaps, setGaps] = useState<GapView[]>([]);
  const [gapDays, setGapDays] = useState(7);
  const [gapsLoading, setGapsLoading] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [createName, setCreateName] = useState('');
  const [createCases, setCreateCases] = useState('');
  const [saving, setSaving] = useState(false);

  async function loadSets() {
    try {
      const list = await knowledgeApi.listEvalSets(kbKey);
      setSets(list);
      setSelectedId((current) =>
        current != null && list.some((item) => item.id === current) ? current : (list[0]?.id ?? null),
      );
    } catch {
      setSets([]);
    }
  }

  async function loadGaps(days: number) {
    setGapsLoading(true);
    try {
      setGaps(await knowledgeApi.gaps(kbKey, days));
    } catch {
      setGaps([]);
    } finally {
      setGapsLoading(false);
    }
  }

  useEffect(() => {
    setSets([]);
    setSelectedId(null);
    setRuns([]);
    setLatest(null);
    void loadSets();
    void loadGaps(gapDays);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [kbKey, reloadKey]);

  useEffect(() => {
    if (selectedId == null) {
      setRuns([]);
      return;
    }
    knowledgeApi
      .listEvalRuns(kbKey, selectedId)
      .then((list) => setRuns(list))
      .catch(() => setRuns([]));
  }, [kbKey, selectedId, reloadKey]);

  async function runSet() {
    if (selectedId == null) return;
    setRunning(true);
    try {
      const result = await knowledgeApi.runEvalSet(kbKey, selectedId);
      setLatest(result);
      setRuns((prev) => [result, ...prev].slice(0, 50));
      message.success('评测完成');
    } catch (e) {
      message.error(errorText(e, '运行评测失败'));
    } finally {
      setRunning(false);
    }
  }

  async function createSet() {
    const cases = parseCaseLines(createCases);
    if (!createName.trim() || cases.length === 0) {
      message.warning('请填写评测集名称与至少一条用例（格式：查询 => 期望文档名）');
      return;
    }
    setSaving(true);
    try {
      const created = await knowledgeApi.createEvalSet(kbKey, createName.trim(), cases);
      message.success('评测集已创建');
      setCreateOpen(false);
      setCreateName('');
      setCreateCases('');
      await loadSets();
      setSelectedId(created.id);
    } catch (e) {
      message.error(errorText(e, '创建评测集失败'));
    } finally {
      setSaving(false);
    }
  }

  const selectedSet = sets.find((item) => item.id === selectedId) ?? null;
  const displayRun = latest ?? runs[0] ?? null;
  const metrics = displayRun;

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div>
        <Flex align="center" gap="var(--pl-space-8)" wrap style={{ marginBottom: 'var(--pl-space-8)' }}>
          <Typography.Text strong>评测集</Typography.Text>
          <Select
            style={{ width: 220 }}
            value={selectedId ?? undefined}
            placeholder="选择评测集"
            aria-label="选择评测集"
            onChange={(value) => {
              setSelectedId(Number(value));
              setLatest(null);
            }}
            options={sets.map((item) => ({ value: item.id, label: `${item.name}（${item.cases.length} 条）` }))}
          />
          <Button loading={running} disabled={selectedId == null} type="primary" onClick={() => void runSet()}>
            运行评测
          </Button>
          <Button
            onClick={() => {
              setCreateName('');
              setCreateCases(selectedSet ? casesToLines(selectedSet.cases) : '');
              setCreateOpen(true);
            }}
          >
            新建评测集
          </Button>
          {selectedSet && (
            <Popconfirm
              title="确认删除这个评测集？"
              onConfirm={async () => {
                try {
                  await knowledgeApi.deleteEvalSet(kbKey, selectedSet.id);
                  message.success('评测集已删除');
                  setLatest(null);
                  await loadSets();
                } catch (e) {
                  message.error(errorText(e, '删除失败'));
                }
              }}
            >
              <Button danger type="link">
                删除当前评测集
              </Button>
            </Popconfirm>
          )}
        </Flex>
        {metrics && (
          <div>
            <Space wrap size={8} style={{ marginBottom: 'var(--pl-space-8)' }}>
              <Tag color="blue">模式 {EVAL_MODE_LABELS[metrics.mode] ?? metrics.mode}</Tag>
              <Tag>用例 {metrics.total}</Tag>
              <Tag>Top1 {(metrics.top1Accuracy * 100).toFixed(1)}%</Tag>
              <Tag>Recall {(metrics.recall * 100).toFixed(1)}%</Tag>
              <Tag>MRR {metrics.mrr.toFixed(3)}</Tag>
            </Space>
            <List
              size="small"
              dataSource={metrics.cases}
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
        {runs.length > 0 && (
          <Table<EvalRunView>
            style={{ marginTop: 'var(--pl-space-12)' }}
            rowKey="id"
            size="small"
            pagination={false}
            dataSource={runs}
            columns={[
              {
                title: '时间',
                dataIndex: 'createdAt',
                width: 170,
                render: (_, record) => formatTime(record.createdAt),
              },
              {
                title: '模式',
                dataIndex: 'mode',
                width: 80,
                render: (_, record) => EVAL_MODE_LABELS[record.mode] ?? record.mode,
              },
              { title: '用例', dataIndex: 'total', width: 70 },
              { title: 'Top1', width: 90, render: (_, record) => `${(record.top1Accuracy * 100).toFixed(1)}%` },
              { title: 'Recall', width: 90, render: (_, record) => `${(record.recall * 100).toFixed(1)}%` },
              { title: 'MRR', width: 80, render: (_, record) => record.mrr.toFixed(3) },
            ]}
          />
        )}
      </div>

      <div>
        <Flex align="center" gap="var(--pl-space-8)" wrap style={{ marginBottom: 'var(--pl-space-8)' }}>
          <Typography.Text strong>知识缺口</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            近 N 天检索无命中的问题（不含评测与调试），可加入评测集后补文档回归
          </Typography.Text>
          <Select
            style={{ width: 110 }}
            value={gapDays}
            aria-label="缺口统计窗口"
            options={[
              { value: 7, label: '近 7 天' },
              { value: 30, label: '近 30 天' },
            ]}
            onChange={(value) => {
              const days = Number(value);
              setGapDays(days);
              void loadGaps(days);
            }}
          />
          <Button size="small" onClick={() => void loadGaps(gapDays)}>
            刷新
          </Button>
        </Flex>
        <Table<GapView>
          rowKey="query"
          size="small"
          loading={gapsLoading}
          pagination={false}
          dataSource={gaps}
          locale={{ emptyText: '暂无无命中记录' }}
          columns={[
            { title: '问题', dataIndex: 'query', ellipsis: true },
            { title: '次数', dataIndex: 'count', width: 70 },
            {
              title: '最高分',
              dataIndex: 'maxTopScore',
              width: 90,
              render: (_, record) => record.maxTopScore.toFixed(3),
            },
            {
              title: '最近出现',
              dataIndex: 'lastSeenAt',
              width: 170,
              render: (_, record) => formatTime(record.lastSeenAt),
            },
            {
              title: '操作',
              width: 110,
              render: (_, record) => (
                <Button
                  size="small"
                  type="link"
                  onClick={() => {
                    setCreateName('');
                    setCreateCases(`${record.query} => `);
                    setCreateOpen(true);
                  }}
                >
                  加入评测集
                </Button>
              ),
            },
          ]}
        />
      </div>

      <Modal
        open={createOpen}
        title="新建评测集"
        okText="创建"
        cancelText="取消"
        confirmLoading={saving}
        width={560}
        onCancel={() => setCreateOpen(false)}
        onOk={() => void createSet()}
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Input
            value={createName}
            onChange={(event) => setCreateName(event.target.value)}
            placeholder="评测集名称，例如 金标集"
          />
          <Input.TextArea
            rows={6}
            value={createCases}
            onChange={(event) => setCreateCases(event.target.value)}
            placeholder={'每行一条：查询 => 期望命中文件名\n报销制度 => 财务报销制度.md'}
          />
        </Flex>
      </Modal>
    </Flex>
  );
}

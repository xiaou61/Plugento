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
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Space,
  Table,
  Tag,
  Typography,
  Upload,
  UploadOutlined,
  App as AntApp,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { KnowledgeBaseView } from '../../shared/types';
import { ListPanel } from '../../shared/ui';
import { knowledgeApi } from './api';
import type {
  EmbeddingConfigForm,
  EmbeddingConfigView,
  KnowledgeBaseForm,
  KnowledgeChunkView,
  KnowledgeDocumentView,
  KnowledgeSearchHit,
  MemoryForm,
  MemoryView,
} from './types';

export default function KnowledgePage() {
  const { message } = AntApp.useApp();
  const { capabilities } = useCapabilities();
  const knowledgeEnabled = capabilities.has('knowledge');
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseView[]>([]);
  const [knowledgeBaseKey, setKnowledgeBaseKey] = useState<string | null>(null);
  const [knowledgeDocs, setKnowledgeDocs] = useState<KnowledgeDocumentView[]>([]);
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

  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    if (!knowledgeEnabled) {
      setKnowledgeBases([]);
      setEmbeddingConfig(null);
      setMemories([]);
      return;
    }
    let active = true;
    knowledgeApi
      .listBases()
      .then((items) => {
        if (active) setKnowledgeBases(items);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载知识库失败'));
      });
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
    if (!knowledgeBaseKey || !knowledgeEnabled) return;
    let active = true;
    knowledgeApi
      .listDocs(knowledgeBaseKey)
      .then((items) => {
        if (active) setKnowledgeDocs(items);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载知识文档失败'));
      });
    return () => {
      active = false;
    };
  }, [knowledgeBaseKey, reloadKey, refreshToken, knowledgeEnabled, message]);

  useEffect(() => {
    if (!knowledgeEnabled || !knowledgeBaseKey) return;
    const pending = knowledgeDocs.some((doc) => ['PENDING', 'PARSING', 'EMBEDDING'].includes(doc.status));
    if (!pending) return;
    const timer = window.setTimeout(() => {
      knowledgeApi
        .listDocs(knowledgeBaseKey)
        .then(setKnowledgeDocs)
        .catch(() => undefined);
    }, 1500);
    return () => window.clearTimeout(timer);
  }, [knowledgeDocs, knowledgeBaseKey, knowledgeEnabled]);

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

  return (
    <Flex vertical gap={16}>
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
        <Table<KnowledgeBaseView>
          rowKey="id"
          dataSource={knowledgeBases}
          pagination={false}
          columns={[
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
                          setKnowledgeDocs([]);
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
          ]}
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
          <Table<KnowledgeDocumentView>
            rowKey="id"
            dataSource={knowledgeDocs}
            pagination={false}
            columns={[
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
            ]}
          />
          <Flex gap={8} style={{ marginTop: 16 }}>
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
              style={{ marginTop: 12 }}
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
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {chunk.tokenCount} tokens
                </Typography.Text>
              </Space>
              <Typography.Paragraph style={{ margin: '6px 0 0', whiteSpace: 'pre-wrap', fontSize: 13 }}>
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

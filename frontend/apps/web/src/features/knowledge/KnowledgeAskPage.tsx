import { useEffect, useMemo, useRef, useState } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { api, streamSsePost } from '@plugento/core';
import { App as AntApp, Button, Card, Empty, Flex, Input, Select, Space, Spin, Tag, Typography } from '@plugento/ui';
import { useWebAuth } from '../auth/useWebAuth';

type BaseBrief = { key: string; name: string; description: string };

type AskCitation = {
  rank: number;
  kbId: number;
  kbName: string;
  documentName: string;
  anchor: string;
  snippet: string;
  sourceUrl?: string | null;
  score: number;
};

type AskMessage = {
  role: 'user' | 'assistant';
  content: string;
  citations?: AskCitation[];
  error?: string;
};

/** 工作台「问知识库」：选 1~N 个知识库直接流式问答，右侧展示可点击的来源片段（NotebookLM-lite）。 */
export function KnowledgeAskPage() {
  const navigate = useNavigate();
  const auth = useWebAuth();
  const { message } = AntApp.useApp();
  const [bases, setBases] = useState<BaseBrief[] | null>(null);
  const [disabled, setDisabled] = useState(false);
  const [kbKeys, setKbKeys] = useState<string[]>([]);
  const [question, setQuestion] = useState('');
  const [asking, setAsking] = useState(false);
  const [messages, setMessages] = useState<AskMessage[]>([]);
  const [activeCitation, setActiveCitation] = useState<{ messageIndex: number; rank: number } | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    void auth.restore(async () => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (auth.checking || !auth.token) return;
    let active = true;
    api
      .get<BaseBrief[]>('/api/v1/knowledge/bases')
      .then((list) => {
        if (!active) return;
        const items = Array.isArray(list) ? list : [];
        setBases(items);
        setKbKeys(items.map((item) => item.key));
      })
      .catch(() => {
        if (!active) return;
        setBases([]);
        setDisabled(true);
      });
    return () => {
      active = false;
    };
  }, [auth.checking, auth.token]);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ block: 'end' });
  }, [messages]);

  const lastAssistantIndex = useMemo(() => {
    for (let i = messages.length - 1; i >= 0; i--) {
      if (messages[i].role === 'assistant') return i;
    }
    return -1;
  }, [messages]);

  const activeMessage =
    activeCitation?.messageIndex != null ? messages[activeCitation.messageIndex] : messages[lastAssistantIndex];
  const activeCitations = activeMessage?.citations ?? [];

  async function ask() {
    const text = question.trim();
    if (!text || asking) return;
    if (kbKeys.length === 0) {
      message.warning('请至少选择一个知识库');
      return;
    }
    const history = messages
      .filter((item) => !item.error && item.content.trim())
      .slice(-8)
      .map((item) => ({ role: item.role, content: item.content }));
    const userIndex = messages.length;
    setMessages((prev) => [...prev, { role: 'user', content: text }, { role: 'assistant', content: '' }]);
    setQuestion('');
    setActiveCitation(null);
    setAsking(true);
    const assistantIndex = userIndex + 1;
    try {
      await streamSsePost('/api/v1/knowledge/ask', '', { question: text, kbKeys, history }, (event, data) => {
        if (event === 'delta' && typeof data.text === 'string') {
          const delta = data.text;
          setMessages((prev) =>
            prev.map((item, index) => (index === assistantIndex ? { ...item, content: item.content + delta } : item)),
          );
        } else if (event === 'citations' && Array.isArray(data.citations)) {
          const citations = data.citations as AskCitation[];
          setMessages((prev) => prev.map((item, index) => (index === assistantIndex ? { ...item, citations } : item)));
        } else if (event === 'error') {
          const error = typeof data.error === 'string' ? data.error : '问答失败';
          setMessages((prev) => prev.map((item, index) => (index === assistantIndex ? { ...item, error } : item)));
        }
      });
    } catch (e) {
      const error = e instanceof Error ? e.message : '问答失败';
      setMessages((prev) => prev.map((item, index) => (index === assistantIndex ? { ...item, error } : item)));
    } finally {
      setAsking(false);
    }
  }

  if (auth.checking) {
    return (
      <Flex align="center" justify="center" style={{ height: '100vh' }}>
        <Spin />
      </Flex>
    );
  }
  if (!auth.token || !auth.user) {
    return <Navigate to="/" replace />;
  }

  return (
    <Flex vertical style={{ height: '100vh', background: 'var(--pl-color-bg-layout, #f5f7fb)' }}>
      <Flex
        align="center"
        justify="space-between"
        style={{ padding: '12px 20px', background: '#fff', borderBottom: '1px solid #e5e9f2' }}
      >
        <Space size={12}>
          <Button onClick={() => navigate('/')}>返回工作台</Button>
          <Typography.Title level={4} style={{ margin: 0 }}>
            问知识库
          </Typography.Title>
          <Typography.Text type="secondary">选择知识库直接问答，回答中的 [1][2] 可在右侧核对来源</Typography.Text>
        </Space>
        <Button
          disabled={messages.length === 0 || asking}
          onClick={() => {
            setMessages([]);
            setActiveCitation(null);
          }}
        >
          新对话
        </Button>
      </Flex>

      <Flex gap={16} style={{ flex: 1, minHeight: 0, padding: 16 }}>
        <Card size="small" title="知识库" style={{ width: 280, flexShrink: 0, overflow: 'auto' }}>
          {bases == null ? (
            <Spin />
          ) : bases.length === 0 ? (
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={disabled ? '知识库模块未启用或暂无可用知识库' : '暂无可用知识库，请先让管理员在管理端创建'}
            />
          ) : (
            <Flex vertical gap="var(--pl-space-10, 10px)">
              <Select
                mode="multiple"
                style={{ width: '100%' }}
                allowClear
                value={kbKeys}
                placeholder="选择要检索的知识库"
                aria-label="选择知识库"
                onChange={(value) => setKbKeys(value as string[])}
                options={bases.map((base) => ({ value: base.key, label: base.name }))}
              />
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                不选任何知识库无法提问；回答只依据所选知识库内容，资料不足时会直接说明。
              </Typography.Text>
            </Flex>
          )}
        </Card>

        <Card size="small" style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}>
          <div style={{ flex: 1, overflow: 'auto', paddingRight: 4 }}>
            {messages.length === 0 ? (
              <Flex align="center" justify="center" style={{ height: '100%', minHeight: 260 }}>
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description="向所选知识库提问，例如：A002 金额差异怎么处理？"
                />
              </Flex>
            ) : (
              <Flex vertical gap={12} style={{ padding: '4px 0' }}>
                {messages.map((item, index) => (
                  <div
                    key={index}
                    style={{
                      alignSelf: item.role === 'user' ? 'flex-end' : 'flex-start',
                      maxWidth: '88%',
                      padding: '8px 12px',
                      borderRadius: 10,
                      background: item.role === 'user' ? '#e8f1ff' : '#fff',
                      border: '1px solid #e5e9f2',
                      whiteSpace: 'pre-wrap',
                      lineHeight: 1.65,
                    }}
                  >
                    {item.role === 'assistant' && item.citations && item.citations.length > 0 && (
                      <Flex gap={4} wrap style={{ marginBottom: 6 }}>
                        {item.citations.map((citation) => (
                          <Tag
                            key={citation.rank}
                            color={
                              activeCitation?.messageIndex === index && activeCitation.rank === citation.rank
                                ? 'blue'
                                : undefined
                            }
                            style={{ cursor: 'pointer' }}
                            onClick={() => setActiveCitation({ messageIndex: index, rank: citation.rank })}
                          >
                            [{citation.rank}] {citation.documentName}
                          </Tag>
                        ))}
                      </Flex>
                    )}
                    {item.content ||
                      (item.error ? (
                        <Typography.Text type="danger">{item.error}</Typography.Text>
                      ) : asking && index === messages.length - 1 ? (
                        <Typography.Text type="secondary">正在检索并生成回答…</Typography.Text>
                      ) : null)}
                  </div>
                ))}
                <div ref={bottomRef} />
              </Flex>
            )}
          </div>
          <Flex gap={8} style={{ marginTop: 12 }}>
            <Input.TextArea
              value={question}
              onChange={(event) => setQuestion(event.target.value)}
              placeholder="输入问题，Ctrl+Enter 发送"
              autoSize={{ minRows: 2, maxRows: 5 }}
              disabled={asking || disabled}
              onKeyDown={(event) => {
                if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
                  event.preventDefault();
                  void ask();
                }
              }}
            />
            <Button type="primary" loading={asking} disabled={disabled || !question.trim()} onClick={() => void ask()}>
              提问
            </Button>
          </Flex>
        </Card>

        <Card size="small" title="来源" style={{ width: 340, flexShrink: 0, overflow: 'auto' }}>
          {activeCitations.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无引用来源" />
          ) : (
            <Flex vertical gap={10}>
              {activeCitations.map((citation) => (
                <Card
                  key={citation.rank}
                  size="small"
                  style={activeCitation?.rank === citation.rank ? { borderColor: '#1677ff' } : undefined}
                >
                  <Typography.Text strong>
                    [{citation.rank}] {citation.documentName}
                  </Typography.Text>
                  <div style={{ marginTop: 4 }}>
                    <Space size={6} wrap>
                      {citation.kbName && <Tag color="blue">{citation.kbName}</Tag>}
                      {citation.anchor && <Tag>{citation.anchor}</Tag>}
                    </Space>
                  </div>
                  <Typography.Paragraph style={{ margin: '6px 0 0', whiteSpace: 'pre-wrap' }}>
                    {citation.snippet}
                  </Typography.Paragraph>
                  {citation.sourceUrl && (
                    <Typography.Link href={citation.sourceUrl} target="_blank" rel="noreferrer">
                      查看来源
                    </Typography.Link>
                  )}
                </Card>
              ))}
            </Flex>
          )}
        </Card>
      </Flex>
    </Flex>
  );
}

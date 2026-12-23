import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

vi.mock('@plugento/core', () => ({
  apiLogin: vi.fn(),
  apiRequest: vi.fn(),
  streamSse: vi.fn(),
  uploadForm: vi.fn(),
}));

vi.mock('@plugento/ui/markdown', async () => {
  const React = await import('react');
  return {
    MarkdownContent: ({ content }: { content?: React.ReactNode }) => React.createElement('div', null, content ?? null),
  };
});

vi.mock('@plugento/ui', async () => {
  const React = await import('react');
  type Props = Record<string, unknown> & { children?: React.ReactNode };
  const make = (name: string) => {
    const C = (props: Props) => {
      if (name === 'Sender') {
        return React.createElement(
          'div',
          null,
          React.createElement('input', {
            'aria-label': 'message',
            value: String(props.value ?? ''),
            disabled: Boolean(props.disabled),
            onChange: (event: React.ChangeEvent<HTMLInputElement>) =>
              (props.onChange as (value: string) => void)?.(event.target.value),
          }),
          React.createElement(
            'button',
            {
              type: 'button',
              disabled: Boolean(props.disabled),
              onClick: () => (props.onSubmit as (value: string) => void)?.(String(props.value ?? '')),
            },
            'send',
          ),
        );
      }
      if (name === 'Drawer' && !props.open) {
        return null;
      }
      if (name === 'Button') {
        return React.createElement(
          'button',
          { type: 'button', onClick: props.onClick as () => void, disabled: Boolean(props.disabled) },
          props.children as React.ReactNode,
          props.icon as React.ReactNode,
        );
      }
      return React.createElement(
        'div',
        null,
        (props.title as React.ReactNode) ?? null,
        (props.content as React.ReactNode) ?? null,
        (props.message as React.ReactNode) ?? null,
        (props.text as React.ReactNode) ?? null,
        (props.children as React.ReactNode) ?? null,
      );
    };
    C.displayName = name;
    return C;
  };
  const attach = (name: string, statics: Record<string, unknown> = {}) => {
    const C = Object.assign(make(name), statics);
    return C;
  };

  const Layout = attach('Layout', {
    Sider: make('Layout.Sider'),
    Header: make('Layout.Header'),
    Content: make('Layout.Content'),
  });
  const Form = attach('Form', {
    Item: make('Form.Item'),
    useForm: () => [{ resetFields: () => undefined }],
  });
  const Input = attach('Input', { Password: make('Input.Password'), TextArea: make('Input.TextArea') });
  const List = attach('List', { Item: attach('List.Item', { Meta: make('List.Item.Meta') }) });
  const Tag = attach('Tag', { CheckableTag: make('Tag.CheckableTag') });
  const Empty = attach('Empty', { PRESENTED_IMAGE_SIMPLE: 'simple' });
  const Typography = attach('Typography', {
    Text: make('Typography.Text'),
    Paragraph: make('Typography.Paragraph'),
  });

  return {
    theme: {
      useToken: () => ({
        token: {
          colorPrimary: '#1677ff',
          colorTextSecondary: '#888888',
          colorBorder: '#dddddd',
          colorWarning: '#faad14',
        },
      }),
    },
    AgentIcon: make('AgentIcon'),
    Alert: make('Alert'),
    Avatar: make('Avatar'),
    Badge: make('Badge'),
    Bubble: make('Bubble'),
    Segmented: make('Segmented'),
    Button: make('Button'),
    Card: make('Card'),
    CheckOutlined: make('CheckOutlined'),
    CopyOutlined: make('CopyOutlined'),
    DeploymentUnitOutlined: make('DeploymentUnitOutlined'),
    DislikeOutlined: make('DislikeOutlined'),
    DownOutlined: make('DownOutlined'),
    DownloadOutlined: make('DownloadOutlined'),
    Drawer: make('Drawer'),
    Empty,
    ExclamationCircleOutlined: make('ExclamationCircleOutlined'),
    Flex: make('Flex'),
    Form,
    Input,
    Layout,
    List,
    LikeOutlined: make('LikeOutlined'),
    LockOutlined: make('LockOutlined'),
    LoginShell: make('LoginShell'),
    SsoLoginButtons: make('SsoLoginButtons'),
    LogoutOutlined: make('LogoutOutlined'),
    PaperClipOutlined: make('PaperClipOutlined'),
    PlusOutlined: make('PlusOutlined'),
    Popconfirm: make('Popconfirm'),
    RightOutlined: make('RightOutlined'),
    RobotOutlined: make('RobotOutlined'),
    Sender: make('Sender'),
    Space: make('Space'),
    Switch: make('Switch'),
    Tag,
    ThoughtChain: make('ThoughtChain'),
    Tooltip: make('Tooltip'),
    Typography,
    Upload: make('Upload'),
    UserOutlined: make('UserOutlined'),
    Welcome: make('Welcome'),
  };
});

import { apiRequest, streamSse } from '@plugento/core';
import App from './App';

const apiRequestMock = vi.mocked(apiRequest) as unknown as ReturnType<typeof vi.fn>;
const streamSseMock = vi.mocked(streamSse) as unknown as ReturnType<typeof vi.fn>;

const now = new Date().toISOString();
const sessionA = { id: 1, title: '会话A', agentProfileId: 9, createdAt: now, updatedAt: now };
const sessionB = { id: 2, title: '会话B', agentProfileId: 9, createdAt: now, updatedAt: now };
const externalAgent = {
  id: 9,
  name: '外部底座助手',
  icon: '🤖',
  description: '',
  category: '通用',
  kind: 'EXTERNAL',
  runtimeKind: 'DOCKER',
  skillKeys: [],
  isDefault: true,
};

function mockApi(overrides: Record<string, unknown> = {}) {
  apiRequestMock.mockImplementation(async (path: string) => {
    if (path in overrides) return overrides[path];
    if (path === '/api/v1/auth/me') {
      return { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN', workspaceId: 1 };
    }
    if (path === '/api/v1/sessions?page=1&size=100') {
      return { items: [sessionA, sessionB], total: 2, page: 1, size: 100 };
    }
    if (path === '/api/v1/skills') return [];
    if (path === '/api/v1/agents') return [externalAgent];
    if (path === '/api/v1/capabilities') return { capabilities: [] };
    if (path === '/api/v1/sessions/1') return { session: sessionA, messages: [] };
    if (path === '/api/v1/sessions/2') return { session: sessionB, messages: [] };
    if (path === '/api/v1/sessions/1/runs') return { id: 10 };
    if (path.endsWith('/summary')) {
      return { sessionId: 1, summary: null, coveredUntilMessageId: null, updatedAt: null };
    }
    if (path === '/api/v1/runs/10/citations') return [];
    throw new Error(`unexpected request: ${path}`);
  });
}

beforeAll(() => {
  Element.prototype.scrollTo = vi.fn();
});

afterEach(() => {
  vi.clearAllMocks();
});

describe('App 会话切换', () => {
  it('切换会话后不再展示旧运行的流式内容，并中止旧订阅', async () => {
    mockApi();
    let handler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    let signal: AbortSignal | undefined;
    streamSseMock.mockImplementation(
      (_path: string, _token: string, onEvent: typeof handler, sseSignal?: AbortSignal) => {
        handler = onEvent;
        signal = sseSignal;
        return new Promise<void>((_resolve, reject) => {
          sseSignal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
        });
      },
    );

    render(<App />);

    fireEvent.click(await screen.findByText('会话A'));
    await screen.findByText('开始一次 Agent 任务');

    fireEvent.change(screen.getByLabelText('message'), { target: { value: '开始任务' } });
    fireEvent.click(screen.getByText('send'));
    await waitFor(() => expect(handler).not.toBeNull());

    act(() => handler?.('message.delta', { text: '旧会话的流式内容' }));
    expect(await screen.findByText('旧会话的流式内容')).toBeTruthy();
    expect(screen.getByText('运行中')).toBeTruthy();

    fireEvent.click(screen.getByText('会话B'));
    await waitFor(() => expect(signal?.aborted).toBe(true));

    act(() => handler?.('message.delta', { text: '切换后迟到的内容' }));
    expect(screen.queryByText('旧会话的流式内容')).not.toBeTruthy();
    expect(screen.queryByText('切换后迟到的内容')).not.toBeTruthy();
    expect(screen.getByText('就绪')).toBeTruthy();
  });
});

describe('App 知识引用与纪要', () => {
  it('展示会话纪要并打开引用来源抽屉', async () => {
    mockApi({
      '/api/v1/capabilities': { capabilities: ['knowledge'] },
      '/api/v1/sessions/1': {
        session: sessionA,
        messages: [{ id: 11, role: 'ASSISTANT', content: '回答内容', runId: 10, createdAt: now }],
      },
      '/api/v1/runs/10/citations': [
        {
          id: 1,
          kbId: 1,
          documentId: 1,
          chunkId: 1,
          rankNo: 1,
          score: 0.9,
          documentName: '制度.pdf',
          anchor: '第2页',
          snippet: '引用片段内容',
        },
      ],
      '/api/v1/sessions/1/summary': {
        sessionId: 1,
        summary: '这是会话纪要',
        coveredUntilMessageId: 11,
        updatedAt: now,
      },
    });

    render(<App />);
    fireEvent.click(await screen.findByText('会话A'));
    await screen.findByText('回答内容');
    expect(await screen.findByText('这是会话纪要')).toBeTruthy();

    await waitFor(() =>
      expect(
        screen.getByText(
          (_, element) => element?.tagName === 'BUTTON' && element.textContent?.includes('制度.pdf') === true,
        ),
      ).toBeTruthy(),
    );
    fireEvent.click(
      screen.getByText(
        (_, element) => element?.tagName === 'BUTTON' && element.textContent?.includes('制度.pdf') === true,
      ),
    );
    expect(await screen.findByText('引用来源')).toBeTruthy();
    expect(screen.getByText('引用片段内容')).toBeTruthy();
    expect(screen.getByText('score 0.900')).toBeTruthy();
  });
});

describe('App 会话事件时间线', () => {
  it('从持久化事件恢复思考、计划、工具调用与排队提示', async () => {
    const payload = (value: unknown) => JSON.stringify(value);
    mockApi({
      '/api/v1/sessions/1': {
        session: sessionA,
        messages: [],
        events: [
          {
            id: 1,
            runId: 10,
            seq: 1,
            type: 'USER_MESSAGE',
            payload: payload({ content: '帮我看看仓库', messageId: 11 }),
            createdAt: now,
          },
          { id: 2, runId: 10, seq: 2, type: 'THOUGHT', payload: payload({ text: '先读一下配置' }), createdAt: now },
          {
            id: 3,
            runId: 10,
            seq: 3,
            type: 'PLAN',
            payload: payload({ entries: [{ content: '检查配置', status: 'in_progress' }] }),
            createdAt: now,
          },
          {
            id: 4,
            runId: 10,
            seq: 4,
            type: 'TOOL_CALL',
            payload: payload({ stepId: 7, toolName: 'ReadFile', argumentsJson: '{"path":"README.md"}' }),
            createdAt: now,
          },
          {
            id: 5,
            runId: 10,
            seq: 5,
            type: 'TOOL_RESULT',
            payload: payload({ stepId: 7, error: false, output: '读取完成' }),
            createdAt: now,
          },
          {
            id: 6,
            runId: 10,
            seq: 6,
            type: 'ASSISTANT_MESSAGE',
            payload: payload({ content: '看完了', messageId: 12 }),
            createdAt: now,
          },
          {
            id: 7,
            runId: null,
            seq: 0,
            type: 'NOTICE',
            payload: payload({ kind: 'resume', message: '已恢复上次会话上下文' }),
            createdAt: now,
          },
          {
            id: 8,
            runId: 11,
            seq: 0,
            type: 'QUEUED_MESSAGE',
            payload: payload({ content: '排队的问题' }),
            createdAt: now,
          },
        ],
        activeRunId: null,
      },
    });

    render(<App />);
    fireEvent.click(await screen.findByText('会话A'));
    expect(await screen.findByText('帮我看看仓库')).toBeTruthy();
    expect(screen.getByText('先读一下配置')).toBeTruthy();
    expect(screen.getByText(/检查配置/)).toBeTruthy();
    expect(screen.getAllByText(/ReadFile/).length).toBeGreaterThan(0);
    expect(screen.getByText('读取完成')).toBeTruthy();
    expect(screen.getByText('看完了')).toBeTruthy();
    expect(screen.getByText('已恢复上次会话上下文')).toBeTruthy();
    expect(screen.getByText(/排队的问题/)).toBeTruthy();
  });
});

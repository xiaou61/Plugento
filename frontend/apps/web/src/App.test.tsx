import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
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

vi.mock('@plugento/ui/avatar', async () => {
  const React = await import('react');
  return {
    AnimatedAgentAvatar: ({ icon, state }: { icon?: string; state?: string }) =>
      React.createElement('span', { 'data-avatar-state': state }, icon ?? ''),
  };
});

vi.mock('@plugento/ui', async () => {
  const React = await import('react');
  type Props = Record<string, unknown> & { children?: React.ReactNode };
  // Popover 模拟真实行为：点击触发区后才渲染浮层内容
  const MockPopover = (props: Props) => {
    const [open, setOpen] = React.useState(false);
    return React.createElement(
      'div',
      null,
      React.createElement('div', { onClick: () => setOpen((value) => !value) }, props.children as React.ReactNode),
      open ? (props.content as React.ReactNode) : null,
    );
  };
  const make = (name: string) => {
    if (name === 'Popover') return MockPopover;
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
      if (name === 'Dropdown') {
        const menu = props.menu as
          | {
              items?: Array<{ key: string; label?: React.ReactNode; disabled?: boolean }>;
              onClick?: (info: { key: string }) => void;
            }
          | undefined;
        return React.createElement(
          'div',
          null,
          props.children as React.ReactNode,
          (menu?.items ?? []).map((item) =>
            React.createElement(
              'button',
              {
                key: item.key,
                type: 'button',
                disabled: Boolean(item.disabled),
                onClick: () => menu?.onClick?.({ key: item.key }),
              },
              item.label as React.ReactNode,
            ),
          ),
        );
      }
      if (name === 'Segmented') {
        const options = (props.options as Array<{ label: string; value: string }> | undefined) ?? [];
        return React.createElement(
          'div',
          null,
          options.map((option) =>
            React.createElement(
              'button',
              {
                key: option.value,
                type: 'button',
                'data-active': props.value === option.value ? 'true' : 'false',
                onClick: () => (props.onChange as (value: string) => void)?.(option.value),
              },
              option.label,
            ),
          ),
        );
      }
      if (name === 'Select') {
        const options = (props.options as Array<{ value: string; label: string }> | undefined) ?? [];
        return React.createElement(
          'select',
          {
            value: String(props.value ?? ''),
            onChange: (event: React.ChangeEvent<HTMLSelectElement>) =>
              (props.onChange as (value: string) => void)?.(event.target.value),
          },
          options.map((option) =>
            React.createElement('option', { key: option.value, value: option.value }, option.label),
          ),
        );
      }
      if (name === 'Empty') {
        return React.createElement('div', null, props.description as React.ReactNode);
      }
      if (name === 'Drawer' && !props.open) {
        return null;
      }
      if (name === 'Button') {
        return React.createElement(
          'button',
          {
            type: 'button',
            onClick: props.onClick as () => void,
            disabled: Boolean(props.disabled),
            'aria-label': props['aria-label'] as string | undefined,
            title: props.title as string | undefined,
          },
          props.children as React.ReactNode,
          props.icon as React.ReactNode,
        );
      }
      if (name === 'Popconfirm') {
        return React.createElement(
          'div',
          null,
          props.title as React.ReactNode,
          React.createElement('button', { type: 'button', onClick: props.onConfirm as () => void }, 'popconfirm-ok'),
          props.children as React.ReactNode,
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
    ArrowUpOutlined: make('ArrowUpOutlined'),
    Alert: make('Alert'),
    Avatar: make('Avatar'),
    Badge: make('Badge'),
    BellOutlined: make('BellOutlined'),
    DeleteOutlined: make('DeleteOutlined'),
    Bubble: make('Bubble'),
    Segmented: make('Segmented'),
    Button: make('Button'),
    Card: make('Card'),
    CheckOutlined: make('CheckOutlined'),
    ClockCircleOutlined: make('ClockCircleOutlined'),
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
    Modal: attach('Modal', { confirm: () => undefined }),
    Dropdown: make('Dropdown'),
    EllipsisOutlined: make('EllipsisOutlined'),
    ShareAltOutlined: make('ShareAltOutlined'),
    SsoLoginButtons: make('SsoLoginButtons'),
    LogoutOutlined: make('LogoutOutlined'),
    PaperClipOutlined: make('PaperClipOutlined'),
    PlusOutlined: make('PlusOutlined'),
    Popconfirm: make('Popconfirm'),
    Popover: make('Popover'),
    RightOutlined: make('RightOutlined'),
    RobotOutlined: make('RobotOutlined'),
    Select: make('Select'),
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
  window.history.replaceState({}, '', '/');
  vi.clearAllMocks();
});

describe('App 会话切换', () => {
  it('切换会话后不再展示旧运行的流式内容，并中止旧订阅', async () => {
    mockApi();
    let handler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    let signal: AbortSignal | undefined;
    streamSseMock.mockImplementation(
      (path: string, _token: string, onEvent: typeof handler, sseSignal?: AbortSignal) => {
        if (path.startsWith('/api/v1/sessions/')) {
          // 会话级 SSE 保持挂起，只捕获 Run 级事件流
          return new Promise<void>((_resolve, reject) => {
            sseSignal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
          });
        }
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

describe('App 路由与深链', () => {
  it('深链 /chat/2 直接打开对应会话', async () => {
    window.history.replaceState({}, '', '/chat/2');
    mockApi();
    render(<App />);
    expect(await screen.findByText('开始一次 Agent 任务')).toBeTruthy();
  });

  it('/chat/:id 无权访问时显示统一空态且不暴露输入区', async () => {
    window.history.replaceState({}, '', '/chat/9');
    mockApi();
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path === '/api/v1/sessions/9') {
        throw Object.assign(new Error('会话不存在'), { status: 404 });
      }
      return base(path, token, init);
    });
    render(<App />);
    expect(await screen.findByText('会话不存在或无权访问')).toBeTruthy();
    expect(screen.queryByLabelText('message')).toBeNull();
  });
});

describe('App 工作台改版交互（ADR-0059）', () => {
  it('空态开场提示点击后只填入输入框，不自动发送', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    fireEvent.click(await screen.findByText('分析 Excel 并生成图表'));
    expect((screen.getByLabelText('message') as HTMLInputElement).value).toBe('分析 Excel 并生成图表');
    expect(apiRequestMock.mock.calls.some(([path]) => String(path).endsWith('/runs'))).toBe(false);
  });

  it('侧栏用户菜单包含主题定制与退出登录，智能体分组标题为中文', async () => {
    window.history.replaceState({}, '', '/');
    mockApi();
    render(<App />);
    expect(await screen.findByText('智能体')).toBeTruthy();
    expect(screen.queryByText('Agents')).toBeNull();
    fireEvent.click(screen.getByLabelText('用户菜单'));
    expect(await screen.findByText('退出登录')).toBeTruthy();
    expect(screen.getByText('主题定制')).toBeTruthy();
  });
});

describe('App 会话角色与共享', () => {
  const sharedViewer = {
    ...sessionA,
    id: 3,
    title: '共享会话',
    role: 'VIEWER',
    ownerUserId: 2,
    ownerName: '张三',
    memberCount: 2,
  };
  const sharedParticipant = {
    ...sessionA,
    id: 4,
    title: '协作会话',
    role: 'PARTICIPANT',
    ownerUserId: 2,
    ownerName: '张三',
    memberCount: 2,
  };

  function mockSharedWorkspace(extra: Record<string, unknown> = {}) {
    mockApi();
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path in extra) return extra[path];
      if (path === '/api/v1/sessions?page=1&size=100') {
        return { items: [sessionA, sharedViewer, sharedParticipant], total: 3, page: 1, size: 100 };
      }
      if (path === '/api/v1/sessions/3') return { session: sharedViewer, messages: [], events: [] };
      if (path === '/api/v1/sessions/4') return { session: sharedParticipant, messages: [], events: [] };
      if (path.endsWith('/summary')) {
        return { sessionId: 3, summary: null, coveredUntilMessageId: null, updatedAt: null };
      }
      if (path.startsWith('/api/v1/sessions/search')) {
        return { items: [sharedViewer], total: 1, page: 1, size: 50 };
      }
      return base(path, token, init);
    });
  }

  it('侧栏区分共享给我的会话并显示角色与所有者', async () => {
    window.history.replaceState({}, '', '/chat/3');
    mockSharedWorkspace();
    render(<App />);
    expect(await screen.findByText('共享给我的')).toBeTruthy();
    expect(await screen.findByText('查看者 · 张三')).toBeTruthy();
    expect(screen.getByText('参与者 · 张三')).toBeTruthy();
  });

  it('Viewer 隐藏输入区与上下文操作', async () => {
    window.history.replaceState({}, '', '/chat/3');
    mockSharedWorkspace();
    render(<App />);
    await waitFor(() => expect(screen.queryByLabelText('message')).toBeNull());
    expect(screen.queryByText('清空上下文')).toBeNull();
    expect(screen.queryByLabelText('更多操作')).toBeNull();
    expect(screen.queryByText('分享')).toBeNull();
  });

  it('Participant 隐藏上下文操作但保留输入区', async () => {
    window.history.replaceState({}, '', '/chat/4');
    mockSharedWorkspace();
    render(<App />);
    await waitFor(() => expect(screen.queryByText('清空上下文')).toBeNull());
    expect(screen.getByLabelText('message')).toBeTruthy();
    expect(screen.queryByLabelText('更多操作')).toBeNull();
    expect(screen.queryByText('分享')).toBeNull();
  });

  it('Owner 显示分享入口，上下文操作收进「更多」菜单', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    render(<App />);
    expect(await screen.findByText('分享')).toBeTruthy();
    expect(screen.queryByText('清空上下文')).toBeNull();
    fireEvent.click(screen.getByLabelText('更多操作'));
    expect(await screen.findByText('清空上下文')).toBeTruthy();
    expect(screen.getByText('压缩上下文')).toBeTruthy();
    expect(screen.getByText('创建分支')).toBeTruthy();
  });

  it('Owner 分享弹窗：搜索成员、改角色、添加与移除', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    const calls: Array<{ path: string; method: string; body?: string }> = [];
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    const ownerView = {
      owner: { userId: 1, displayName: '管理员' },
      members: [{ userId: 2, displayName: '李四', role: 'VIEWER', invitedBy: 1, createdAt: now }],
      myRole: 'OWNER',
    };
    const afterRole = {
      ...ownerView,
      members: [{ userId: 2, displayName: '李四', role: 'EDITOR', invitedBy: 1, createdAt: now }],
    };
    const afterAdd = {
      ...afterRole,
      members: [
        ...afterRole.members,
        { userId: 3, displayName: '王五', role: 'PARTICIPANT', invitedBy: 1, createdAt: now },
      ],
    };
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/sessions/1/members' && method === 'GET') return ownerView;
      if (path === '/api/v1/sessions/1/members' && method === 'POST') {
        calls.push({ path, method, body: String(init?.body) });
        return afterAdd;
      }
      if (path === '/api/v1/sessions/1/members/2' && method === 'PATCH') {
        calls.push({ path, method, body: String(init?.body) });
        return afterRole;
      }
      if (path === '/api/v1/sessions/1/members/2' && method === 'DELETE') {
        calls.push({ path, method });
        return undefined;
      }
      if (path.startsWith('/api/v1/member-directory')) return [{ id: 3, displayName: '王五' }];
      return base(path, token, init);
    });

    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    fireEvent.click(await screen.findByText('分享'));
    expect(await screen.findByText('李四')).toBeTruthy();
    expect(await screen.findByText('王五')).toBeTruthy();

    const memberSelect = (screen.getAllByRole('combobox') as HTMLSelectElement[]).find(
      (select) => select.value === 'VIEWER',
    );
    expect(memberSelect).toBeTruthy();
    fireEvent.change(memberSelect!, { target: { value: 'EDITOR' } });
    await waitFor(() =>
      expect(calls.some((c) => c.method === 'PATCH' && c.body?.includes('"role":"EDITOR"'))).toBe(true),
    );

    fireEvent.click(screen.getByText('添加'));
    await waitFor(() =>
      expect(
        calls.some((c) => c.method === 'POST' && c.body?.includes('"userId":3') && c.body?.includes('"PARTICIPANT"')),
      ).toBe(true),
    );

    fireEvent.click(screen.getAllByText('移除')[0]);
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && c.path.endsWith('/members/2'))).toBe(true));
  });

  it('Owner 分享弹窗：可将成员设为所有者（确认后调用转移接口并关闭弹窗）', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    const calls: Array<{ path: string; method: string; body?: string }> = [];
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    const ownerView = {
      owner: { userId: 1, displayName: '管理员' },
      members: [{ userId: 2, displayName: '李四', role: 'EDITOR', invitedBy: 1, createdAt: now }],
      myRole: 'OWNER',
    };
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/sessions/1/members' && method === 'GET') return ownerView;
      if (path === '/api/v1/sessions/1/owner' && method === 'POST') {
        calls.push({ path, method, body: String(init?.body) });
        return {
          owner: { userId: 2, displayName: '李四' },
          members: [{ userId: 1, displayName: '管理员', role: 'EDITOR', invitedBy: 2, createdAt: now }],
          myRole: 'EDITOR',
        };
      }
      if (path === '/api/v1/sessions/1/share-links') return [];
      if (path.startsWith('/api/v1/member-directory')) return [];
      return base(path, token, init);
    });

    render(<App />);
    fireEvent.click(await screen.findByText('分享'));
    expect(await screen.findByText('李四')).toBeTruthy();
    // 侧栏用户行与分享弹窗所有者行各出现一次「管理员」
    expect(screen.getAllByText('管理员').length).toBeGreaterThanOrEqual(2);
    const popconfirm = screen.getByText('设为所有者').parentElement!;
    fireEvent.click(within(popconfirm).getByText('popconfirm-ok'));
    await waitFor(() =>
      expect(
        calls.some(
          (c) => c.method === 'POST' && c.path === '/api/v1/sessions/1/owner' && c.body?.includes('"userId":2'),
        ),
      ).toBe(true),
    );
    await waitFor(() => expect(screen.queryByText('设为所有者')).toBeNull());
  });

  it('共享成员可在侧栏退出会话：确认后调用退出接口并离开会话', async () => {
    window.history.replaceState({}, '', '/chat/4');
    mockSharedWorkspace();
    const calls: Array<{ path: string; method: string }> = [];
    let left = false;
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/sessions/4/members/me' && method === 'DELETE') {
        calls.push({ path, method });
        left = true;
        return undefined;
      }
      if (left && path === '/api/v1/sessions?page=1&size=100') {
        return { items: [sessionA, sharedViewer], total: 2, page: 1, size: 100 };
      }
      return base(path, token, init);
    });

    render(<App />);
    await waitFor(() => expect(screen.getByLabelText('message')).toBeTruthy());
    const row = screen.getByText('参与者 · 张三').closest('.plugento-session-row')! as HTMLElement;
    fireEvent.click(within(row).getByText('popconfirm-ok'));
    await waitFor(() =>
      expect(calls.some((c) => c.method === 'DELETE' && c.path === '/api/v1/sessions/4/members/me')).toBe(true),
    );
    await waitFor(() => expect(window.location.pathname).toBe('/'));
    await waitFor(() => expect(screen.queryByText('参与者 · 张三')).toBeNull());
  });

  it('Participant 对他人发起的 Run 不显示同意/拒绝按钮', async () => {
    window.history.replaceState({}, '', '/chat/4');
    let sseHandler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    streamSseMock.mockImplementation((_path: string, _token: string, onEvent: typeof sseHandler) => {
      sseHandler = onEvent;
      return new Promise<void>(() => undefined);
    });
    mockSharedWorkspace({
      '/api/v1/auth/me': { id: 2, username: 'member', displayName: '张三', role: 'MEMBER', workspaceId: 1 },
      '/api/v1/sessions/4': {
        session: sharedParticipant,
        messages: [],
        events: [
          {
            id: 1,
            runId: 10,
            seq: 1,
            type: 'USER_MESSAGE',
            payload: JSON.stringify({ content: '他人发起的提问', senderId: 1, senderName: '管理员' }),
            createdAt: now,
          },
        ],
      },
      '/api/v1/sessions/4/runs': { id: 10, status: 'PENDING' },
    });
    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    fireEvent.change(screen.getByLabelText('message'), { target: { value: '继续' } });
    fireEvent.click(screen.getByText('send'));
    await waitFor(() => expect(sseHandler).not.toBeNull());
    act(() => sseHandler?.('confirmation.required', { stepId: 7, toolName: 'excel__write', argumentsJson: '{}' }));
    expect(await screen.findByText('等待发起人或编辑者确认')).toBeTruthy();
    expect(screen.queryByText('同意执行')).toBeNull();
  });

  it('按次授权提案：卡片展示操作、参数摘要与委托链，授权按钮沿用 /runs/{runId}/confirm', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    let sseHandler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    streamSseMock.mockImplementation((path: string, _token: string, onEvent: typeof sseHandler) => {
      if (path.startsWith('/api/v1/sessions/')) {
        return new Promise<void>(() => undefined);
      }
      sseHandler = onEvent;
      return new Promise<void>(() => undefined);
    });
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path === '/api/v1/runs/10/confirm' && init?.method === 'POST') return undefined;
      return base(path, token, init);
    });
    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    fireEvent.change(screen.getByLabelText('message'), { target: { value: '写入报告' } });
    fireEvent.click(screen.getByText('send'));
    await waitFor(() => expect(sseHandler).not.toBeNull());
    act(() =>
      sseHandler?.('confirmation.required', {
        stepId: 7,
        toolName: 'excel__write',
        argumentsJson: '{"path":"a.xlsx"}',
        authorizationRequired: true,
        proposalId: 55,
        operationSummary: '调用工具 excel__write：写入表格',
        argumentsSummary: '{"path":"a.xlsx"}',
        argumentsHash: 'abc123',
        expiresAt: new Date(Date.now() + 60000).toISOString(),
        delegationJson: JSON.stringify({
          human: { userId: 1 },
          session: { sessionId: 1 },
          agent: { agentProfileId: 3 },
          tool: { name: 'excel__write' },
        }),
      }),
    );
    expect(await screen.findByText(/按次授权确认：/)).toBeTruthy();
    expect(screen.getByText(/调用工具 excel__write：写入表格/)).toBeTruthy();
    expect(screen.getByText(/参数摘要：\{"path":"a\.xlsx"\}/)).toBeTruthy();
    expect(screen.getByText(/委托链：人 #1 → 会话 #1 → Agent #3 → 工具 excel__write/)).toBeTruthy();
    fireEvent.click(screen.getByText('授权并执行'));
    await waitFor(() =>
      expect(
        apiRequestMock.mock.calls.some(
          ([path, , init]) =>
            path === '/api/v1/runs/10/confirm' &&
            String((init as RequestInit | undefined)?.body).includes('"approve":true'),
        ),
      ).toBe(true),
    );
  });
});

describe('App Chat mode、提及与会话 SSE', () => {
  it('对成员发送聊天消息不建 Run；@Agent 唤起 Run；发送目标按用户×会话记忆', async () => {
    window.localStorage.clear();
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    const calls: Array<{ path: string; method: string; body?: string }> = [];
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/sessions/1/chat-messages' && method === 'POST') {
        calls.push({ path, method, body: String(init?.body) });
        return {
          id: 5,
          runId: null,
          seq: 0,
          type: 'CHAT_MESSAGE',
          payload: JSON.stringify({ senderId: 1, senderName: '管理员', content: '大家好' }),
          createdAt: now,
        };
      }
      if (path === '/api/v1/sessions/1/runs' && method === 'POST') {
        calls.push({ path, method, body: String(init?.body) });
        return { id: 10 };
      }
      return base(path, token, init);
    });

    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    // 等待会话深链加载完成（会话 ID 就绪后头部才出现「分享」），避免发送目标写入竞态
    await screen.findByText('分享');
    fireEvent.click(screen.getByText('对成员'));
    expect(window.localStorage.getItem('plugento.chatTarget.1.1')).toBe('member');

    fireEvent.change(screen.getByLabelText('message'), { target: { value: '大家好' } });
    fireEvent.click(screen.getByText('send'));
    await waitFor(() =>
      expect(calls.some((c) => c.path === '/api/v1/sessions/1/chat-messages' && c.body?.includes('大家好'))).toBe(true),
    );
    expect(calls.some((c) => c.path === '/api/v1/sessions/1/runs')).toBe(false);
    expect((await screen.findAllByText('大家好')).length).toBeGreaterThan(0);
    expect(await screen.findByText('聊天')).toBeTruthy();

    fireEvent.change(screen.getByLabelText('message'), { target: { value: '@Agent 帮我看下' } });
    fireEvent.click(screen.getByText('send'));
    await waitFor(() =>
      expect(calls.some((c) => c.path === '/api/v1/sessions/1/runs' && c.body?.includes('@Agent 帮我看下'))).toBe(true),
    );
    window.localStorage.clear();
  });

  it('@ 提及面板插入 @成员 并随 Run 发送 mentions', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    const runBodies: string[] = [];
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path.startsWith('/api/v1/member-directory')) return [{ id: 3, displayName: '王五' }];
      if (path === '/api/v1/sessions/1/runs' && (init?.method ?? 'GET') === 'POST') {
        runBodies.push(String(init?.body));
        return { id: 10 };
      }
      return base(path, token, init);
    });
    render(<App />);
    await screen.findByText('开始一次 Agent 任务');
    fireEvent.click(screen.getByText('@'));
    fireEvent.click(await screen.findByText('@王五'));
    expect((screen.getByLabelText('message') as HTMLInputElement).value).toContain('@王五 ');
    fireEvent.click(screen.getByText('send'));
    await waitFor(() => expect(runBodies.length).toBe(1));
    expect(runBodies[0]).toContain('"mentions":[{"type":"user","id":3,"label":"王五"}]');
  });

  it('会话 SSE：回放/实时事件按 id 去重合并，presence.updated 更新在场', async () => {
    window.history.replaceState({}, '', '/chat/1');
    mockApi();
    let sessionHandler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    streamSseMock.mockImplementation((path: string, _token: string, onEvent: typeof sessionHandler) => {
      if (path.startsWith('/api/v1/sessions/1/events/stream')) {
        sessionHandler = onEvent;
        return new Promise<void>(() => undefined);
      }
      return new Promise<void>(() => undefined);
    });
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    const chatEvent = {
      id: 7,
      runId: null,
      seq: 0,
      type: 'CHAT_MESSAGE',
      payload: JSON.stringify({ senderId: 1, senderName: '管理员', content: '第一条聊天' }),
      createdAt: now,
    };
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path === '/api/v1/sessions/1') {
        return {
          session: sessionA,
          messages: [],
          events: [
            {
              id: 5,
              runId: 10,
              seq: 0,
              type: 'USER_MESSAGE',
              payload: JSON.stringify({ content: '你好', senderId: 1, senderName: '管理员' }),
              createdAt: now,
            },
            chatEvent,
          ],
          presence: { count: 1, names: ['管理员'] },
        };
      }
      if (path.endsWith('/summary')) {
        return { sessionId: 1, summary: null, coveredUntilMessageId: null, updatedAt: null };
      }
      return base(path, token, init);
    });

    render(<App />);
    expect(await screen.findByText('第一条聊天')).toBeTruthy();
    expect(screen.getByText('聊天')).toBeTruthy();
    expect(await screen.findByText('1 人在线')).toBeTruthy();
    expect(screen.getAllByText('管理员').length).toBeGreaterThanOrEqual(2);
    await waitFor(() =>
      expect(streamSseMock).toHaveBeenCalledWith(
        '/api/v1/sessions/1/events/stream?afterId=7',
        'session',
        expect.any(Function),
        expect.any(AbortSignal),
      ),
    );

    // 重复事件 id 不重复渲染
    act(() => sessionHandler?.('session.event', chatEvent as unknown as Record<string, unknown>));
    expect(screen.getAllByText('第一条聊天').length).toBe(1);

    // 在场更新
    act(() => sessionHandler?.('presence.updated', { count: 2, names: ['管理员', '张三'] }));
    expect(await screen.findByText('2 人在线')).toBeTruthy();

    // 新聊天实时并入时间线并高亮 @ 提及
    act(() =>
      sessionHandler?.('session.event', {
        id: 9,
        runId: null,
        seq: 0,
        type: 'CHAT_MESSAGE',
        payload: JSON.stringify({ senderId: 2, senderName: '张三', content: '@Agent 帮忙@李四 看看' }),
        createdAt: now,
      }),
    );
    expect(await screen.findByText('张三')).toBeTruthy();
    expect(screen.getByText('@Agent')).toBeTruthy();
    expect(screen.getByText('@李四')).toBeTruthy();
  });

  it('会话 SSE 收到所有者转移事件后刷新角色（新所有者出现分享入口）', async () => {
    window.history.replaceState({}, '', '/chat/4');
    const sharedParticipant = {
      ...sessionA,
      id: 4,
      title: '协作会话',
      role: 'PARTICIPANT',
      ownerUserId: 2,
      ownerName: '张三',
      memberCount: 2,
    };
    const newOwnerSession = {
      ...sharedParticipant,
      role: 'OWNER',
      ownerUserId: 1,
      ownerName: '管理员',
      memberCount: 2,
    };
    mockApi();
    let sessionHandler: ((event: string, data: Record<string, unknown>) => void) | null = null;
    streamSseMock.mockImplementation((path: string, _token: string, onEvent: typeof sessionHandler) => {
      if (path.startsWith('/api/v1/sessions/4/events/stream')) {
        sessionHandler = onEvent;
      }
      return new Promise<void>(() => undefined);
    });
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    let detailCalls = 0;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      if (path === '/api/v1/sessions/4') {
        detailCalls += 1;
        return {
          session: detailCalls === 1 ? sharedParticipant : newOwnerSession,
          messages: [],
          events: [],
        };
      }
      if (path === '/api/v1/sessions?page=1&size=100') {
        return { items: [sessionA, newOwnerSession], total: 2, page: 1, size: 100 };
      }
      if (path.endsWith('/summary')) {
        return { sessionId: 4, summary: null, coveredUntilMessageId: null, updatedAt: null };
      }
      return base(path, token, init);
    });

    render(<App />);
    await waitFor(() => expect(sessionHandler).not.toBeNull());
    expect(screen.queryByText('分享')).toBeNull();
    act(() =>
      sessionHandler?.('session.event', {
        id: 12,
        runId: null,
        seq: 0,
        type: 'NOTICE',
        payload: JSON.stringify({ kind: 'owner-transferred', message: '会话所有者已转让给 管理员' }),
        createdAt: now,
      }),
    );
    expect(await screen.findByText('分享')).toBeTruthy();
    expect(detailCalls).toBeGreaterThanOrEqual(2);
  });

  it('侧栏把分支会话缩进挂在所属主线会话下并标记分支', async () => {
    window.history.replaceState({}, '', '/chat/1');
    const branch = {
      id: 12,
      title: '会话A · 分支',
      agentProfileId: 9,
      createdAt: now,
      updatedAt: now,
      parentSessionId: 1,
      baseEventId: 5,
      branchStatus: 'ACTIVE' as const,
    };
    mockApi({
      '/api/v1/sessions?page=1&size=100': { items: [sessionA, branch], total: 2, page: 1, size: 100 },
    });
    render(<App />);
    expect(await screen.findByText('会话A · 分支')).toBeTruthy();
    const branches = document.querySelector('.plugento-session-branches');
    expect(branches?.textContent).toContain('会话A · 分支');
    expect(branches?.textContent).toContain('分支');
  });

  it('分支会话显示来源主线、返回主线与采纳到主线；采纳后回到主线', async () => {
    window.history.replaceState({}, '', '/chat/12');
    const parent = { ...sessionA, role: 'OWNER' as const, ownerUserId: 1, memberCount: 1 };
    const branch = {
      id: 12,
      title: '会话A · 分支',
      agentProfileId: 9,
      createdAt: now,
      updatedAt: now,
      role: 'OWNER' as const,
      parentSessionId: 1,
      baseEventId: 5,
      branchStatus: 'ACTIVE' as const,
      ownerUserId: 1,
      memberCount: 1,
    };
    mockApi({
      '/api/v1/sessions?page=1&size=100': { items: [parent, branch], total: 2, page: 1, size: 100 },
      '/api/v1/sessions/12': { session: branch, messages: [], events: [] },
      '/api/v1/sessions/1': { session: parent, messages: [], events: [] },
    });
    const calls: Array<{ path: string; method: string }> = [];
    const base = apiRequestMock.getMockImplementation()! as (
      path: string,
      token: string | null,
      init?: RequestInit,
    ) => Promise<unknown>;
    apiRequestMock.mockImplementation(async (path: string, token: string | null, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/sessions/12/merge' && method === 'POST') {
        calls.push({ path, method });
        return { ...branch, branchStatus: 'MERGED' };
      }
      return base(path, token, init);
    });
    render(<App />);
    expect(await screen.findByText('返回主线')).toBeTruthy();
    expect(screen.getByText('采纳到主线')).toBeTruthy();
    expect(screen.getByText(/来自主线「会话A」/)).toBeTruthy();
    const popconfirm = screen.getByText('采纳到主线').closest('div')! as HTMLElement;
    fireEvent.click(within(popconfirm).getByText('popconfirm-ok'));
    await waitFor(() =>
      expect(calls.some((call) => call.method === 'POST' && call.path === '/api/v1/sessions/12/merge')).toBe(true),
    );
    await waitFor(() => expect(window.location.pathname).toBe('/chat/1'));
  });
});

describe('App 知识库与 Agent 绑定', () => {
  it('会话头部展示当前 Agent 绑定的知识库，且顶栏不再提供「问知识库」独立入口', async () => {
    mockApi({
      '/api/v1/capabilities': { capabilities: ['knowledge'] },
      '/api/v1/agents': [
        {
          ...externalAgent,
          id: 9,
          kind: 'NATIVE',
          runtimeKind: 'NATIVE',
          name: '差旅报销专员',
          knowledgeBaseKeys: ['travel-policy'],
        },
      ],
      '/api/v1/knowledge/bases': [{ key: 'travel-policy', name: '差旅报销制度', description: '' }],
    });
    render(<App />);
    expect(await screen.findByText(/知识库：差旅报销制度/)).toBeTruthy();
    expect(screen.queryByText('问知识库')).toBeNull();
  });
});

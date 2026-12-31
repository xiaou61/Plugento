import { describe, expect, it, vi } from 'vitest';
import type { WidgetDefinition } from '@plugento/core';
import { createMcpAppBridge } from './mcpAppBridge';

function setup(overrides: Partial<Parameters<typeof createMcpAppBridge>[0]> = {}) {
  const postMessage = vi.fn();
  const frameWindow = { postMessage } as unknown as Window;
  const definition: WidgetDefinition = {
    id: 7,
    sessionId: 1,
    runId: 2,
    name: 'MCP App · dashboard',
    version: 1,
    kind: 'MCP_APP',
    sourceRef: 'fake',
    sourceUri: 'ui://fake/dashboard.html',
    payload: { content: '总览已加载', structuredContent: { total: 3 }, isError: false },
  };
  const options = {
    getFrameWindow: () => frameWindow,
    getDefinition: () => definition,
    callTool: vi.fn().mockResolvedValue({
      status: 'OK',
      toolName: 'refresh',
      argumentsJson: '{}',
      content: '刷新完成',
      isError: false,
      structuredContentJson: '{"total":4}',
    }),
    listTools: vi.fn().mockResolvedValue([
      {
        name: 'refresh',
        description: '刷新',
        inputSchemaJson: '{"type":"object"}',
        readOnly: false,
        destructive: false,
      },
    ]),
    updateContext: vi.fn().mockResolvedValue(undefined),
    confirmTool: vi.fn().mockResolvedValue(true),
    openLink: vi.fn(),
    sendMessage: vi.fn(),
    ...overrides,
  };
  const bridge = createMcpAppBridge(options);
  const message = (data: unknown) => ({ source: frameWindow, data }) as unknown as MessageEvent;
  return { bridge, options, postMessage, frameWindow, message };
}

describe('createMcpAppBridge', () => {
  it('处理 ui/initialize 与 tools/list 请求，并忽略非本 frame 消息', async () => {
    const { bridge, message, postMessage } = setup();
    await bridge.handleMessage(message({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} }));
    expect(postMessage).toHaveBeenLastCalledWith(
      expect.objectContaining({
        jsonrpc: '2.0',
        id: 1,
        result: expect.objectContaining({ hostInfo: expect.objectContaining({ name: 'plugento' }) }),
      }),
      '*',
    );
    await bridge.handleMessage(message({ jsonrpc: '2.0', id: 2, method: 'tools/list' }));
    expect(postMessage.mock.calls[1][0].result.tools[0].name).toBe('refresh');

    const before = postMessage.mock.calls.length;
    await bridge.handleMessage({
      source: {} as Window,
      data: { jsonrpc: '2.0', id: 3, method: 'ui/initialize' },
    } as unknown as MessageEvent);
    expect(postMessage.mock.calls.length).toBe(before);
  });

  it('tools/call 先经用户确认再调用后端；拒绝时返回 -32000', async () => {
    const { bridge, options, message, postMessage } = setup();
    await bridge.handleMessage(
      message({ jsonrpc: '2.0', id: 11, method: 'tools/call', params: { name: 'refresh', arguments: { a: 1 } } }),
    );
    expect(options.confirmTool).toHaveBeenCalledWith('refresh', { a: 1 });
    expect(options.callTool).toHaveBeenCalledWith('refresh', { a: 1 });
    const result = postMessage.mock.calls[0][0].result;
    expect(result.isError).toBe(false);
    expect(result.structuredContent).toEqual({ total: 4 });
    expect(result.content[0].text).toBe('刷新完成');

    const denied = setup({ confirmTool: vi.fn().mockResolvedValue(false) });
    await denied.bridge.handleMessage(
      denied.message({ jsonrpc: '2.0', id: 12, method: 'tools/call', params: { name: 'refresh' } }),
    );
    expect(denied.options.callTool).not.toHaveBeenCalled();
    expect(denied.postMessage.mock.calls[0][0].error.code).toBe(-32000);
  });

  it('updateModelContext / sendMessage / open-link 与未知方法', async () => {
    const { bridge, options, message, postMessage } = setup();
    await bridge.handleMessage(
      message({
        jsonrpc: '2.0',
        id: 1,
        method: 'ui/update-model-context',
        params: { content: [{ type: 'text', text: '当前筛选：华东' }], structuredContent: { region: 'east' } },
      }),
    );
    expect(options.updateContext).toHaveBeenCalledWith([{ type: 'text', text: '当前筛选：华东' }], { region: 'east' });

    await bridge.handleMessage(
      message({
        jsonrpc: '2.0',
        id: 2,
        method: 'ui/message',
        params: { role: 'user', content: [{ type: 'text', text: '提交审批' }] },
      }),
    );
    expect(options.sendMessage).toHaveBeenCalledWith('提交审批');

    await bridge.handleMessage(
      message({ jsonrpc: '2.0', id: 3, method: 'ui/open-link', params: { url: 'javascript:alert(1)' } }),
    );
    expect(options.openLink).not.toHaveBeenCalled();
    expect(postMessage.mock.calls[2][0].error.code).toBe(-32602);

    await bridge.handleMessage(
      message({ jsonrpc: '2.0', id: 4, method: 'ui/open-link', params: { url: 'https://example.com/x' } }),
    );
    expect(options.openLink).toHaveBeenCalledWith('https://example.com/x');

    await bridge.handleMessage(message({ jsonrpc: '2.0', id: 5, method: 'nope' }));
    expect(postMessage.mock.calls[4][0].error.code).toBe(-32601);
  });

  it('iframe 加载后推送 ui/notifications/tool-result，通知不要求应答', async () => {
    const { bridge, postMessage, message } = setup();
    bridge.sendToolResult();
    expect(postMessage).toHaveBeenLastCalledWith(
      {
        jsonrpc: '2.0',
        method: 'ui/notifications/tool-result',
        params: {
          content: [{ type: 'text', text: '总览已加载' }],
          isError: false,
          structuredContent: { total: 3 },
        },
      },
      '*',
    );
    const before = postMessage.mock.calls.length;
    await bridge.handleMessage(message({ jsonrpc: '2.0', method: 'ui/notifications/something' }));
    expect(postMessage.mock.calls.length).toBe(before);
  });
});

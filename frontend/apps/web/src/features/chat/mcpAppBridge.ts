import type { McpAppToolCallResult, McpAppToolView, WidgetDefinition } from '@plugento/core';

/**
 * MCP Apps 宿主桥（ADR-0101）：iframe 内 MCP App 与工作台之间的 postMessage JSON-RPC 2.0 协议桥。
 * 只接受来自该 iframe contentWindow 的消息；支持 ui/initialize、tools/list、tools/call（先经用户确认）、
 * ui/update-model-context、ui/message（追加到输入框、不自动发送）、ui/open-link；未知方法返回 -32601。
 */
export type McpAppBridgeOptions = {
  getFrameWindow: () => Window | null;
  getDefinition: () => WidgetDefinition | null;
  callTool: (name: string, args: Record<string, unknown>) => Promise<McpAppToolCallResult>;
  listTools: () => Promise<McpAppToolView[]>;
  updateContext: (content: unknown, structuredContent: unknown) => Promise<void>;
  confirmTool: (name: string, args: Record<string, unknown>) => Promise<boolean>;
  openLink: (url: string) => void;
  sendMessage: (text: string) => void;
};

type RpcMessage = {
  jsonrpc?: unknown;
  id?: string | number | null;
  method?: unknown;
  params?: unknown;
};

const PROTOCOL_VERSION = '2026-01-26';

function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
}

function extractText(content: unknown): string {
  if (typeof content === 'string') return content.trim();
  if (Array.isArray(content)) {
    return content
      .map((part) => {
        if (typeof part === 'string') return part;
        const record = asRecord(part);
        return typeof record.text === 'string' ? record.text : '';
      })
      .filter(Boolean)
      .join('\n')
      .trim();
  }
  return '';
}

function parseJson(value: unknown): unknown {
  if (typeof value !== 'string' || !value.trim()) return undefined;
  try {
    return JSON.parse(value);
  } catch {
    return undefined;
  }
}

function toToolResult(result: McpAppToolCallResult) {
  const structured = parseJson(result.structuredContentJson);
  const payload: Record<string, unknown> = {
    content: [{ type: 'text', text: result.content || (result.isError ? '工具调用失败' : '') }],
    isError: result.isError || result.status === 'ERROR',
  };
  if (structured !== undefined) {
    payload.structuredContent = structured;
  }
  return payload;
}

export function createMcpAppBridge(options: McpAppBridgeOptions) {
  const post = (message: Record<string, unknown>) => {
    const frame = options.getFrameWindow();
    if (frame) {
      // 沙箱 iframe 为 opaque origin（无 allow-same-origin），只能用 '*' 投递；消息仅含工具结果与协议应答
      frame.postMessage(message, '*');
    }
  };

  const respond = (id: string | number | null | undefined, result: unknown) => {
    post({ jsonrpc: '2.0', id: id ?? null, result });
  };

  const respondError = (id: string | number | null | undefined, code: number, message: string) => {
    post({ jsonrpc: '2.0', id: id ?? null, error: { code, message } });
  };

  async function dispatch(method: string, params: Record<string, unknown>): Promise<unknown> {
    switch (method) {
      case 'ui/initialize':
        return {
          protocolVersion: PROTOCOL_VERSION,
          hostInfo: { name: 'plugento', version: '0.0.2' },
          hostCapabilities: {},
        };
      case 'tools/list': {
        const tools = await options.listTools();
        return {
          tools: tools.map((tool) => ({
            name: tool.name,
            description: tool.description,
            inputSchema: parseJson(tool.inputSchemaJson) ?? { type: 'object' },
          })),
        };
      }
      case 'tools/call': {
        const name = typeof params.name === 'string' ? params.name.trim() : '';
        if (!name) {
          throw new RpcError(-32602, '缺少工具名 name');
        }
        const args = asRecord(params.arguments);
        const approved = await options.confirmTool(name, args);
        if (!approved) {
          throw new RpcError(-32000, '用户拒绝执行该工具调用');
        }
        const result = await options.callTool(name, args);
        if (result.status === 'CONFIRMATION_REQUIRED') {
          throw new RpcError(-32000, '该工具调用需要用户确认');
        }
        return toToolResult(result);
      }
      case 'ui/update-model-context':
      case 'updateModelContext':
        await options.updateContext(params.content, params.structuredContent);
        return {};
      case 'ui/message':
      case 'sendMessage': {
        const text = extractText(params.content ?? params.text);
        if (!text) {
          throw new RpcError(-32602, '消息内容为空');
        }
        options.sendMessage(text);
        return {};
      }
      case 'ui/open-link': {
        const url = typeof params.url === 'string' ? params.url.trim() : '';
        let parsed: URL;
        try {
          parsed = new URL(url);
        } catch {
          throw new RpcError(-32602, '链接不合法');
        }
        if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
          throw new RpcError(-32602, '仅允许打开 http/https 链接');
        }
        options.openLink(parsed.toString());
        return {};
      }
      default:
        throw new RpcError(-32601, `未知方法：${method}`);
    }
  }

  class RpcError extends Error {
    code: number;
    constructor(code: number, message: string) {
      super(message);
      this.code = code;
    }
  }

  return {
    async handleMessage(event: MessageEvent): Promise<void> {
      const frame = options.getFrameWindow();
      if (!frame || event.source !== frame) return;
      const data = event.data as RpcMessage | null;
      if (!data || typeof data !== 'object' || data.jsonrpc !== '2.0' || typeof data.method !== 'string') {
        return;
      }
      if (data.id === undefined || data.id === null) {
        return; // 通知无需应答
      }
      try {
        const result = await dispatch(data.method, asRecord(data.params));
        respond(data.id, result);
      } catch (error) {
        if (error instanceof RpcError) {
          respondError(data.id, error.code, error.message);
        } else {
          respondError(data.id, -32000, error instanceof Error ? error.message : '桥接处理失败');
        }
      }
    },
    /** iframe 加载完成后向 App 推送工具调用结果（ui/notifications/tool-result）。 */
    sendToolResult(): void {
      const definition = options.getDefinition();
      if (!definition) return;
      const payload = asRecord(definition.payload);
      const message: Record<string, unknown> = {
        content: [{ type: 'text', text: typeof payload.content === 'string' ? payload.content : '' }],
        isError: payload.isError === true,
      };
      if (payload.structuredContent !== undefined && payload.structuredContent !== null) {
        message.structuredContent = payload.structuredContent;
      }
      post({ jsonrpc: '2.0', method: 'ui/notifications/tool-result', params: message });
    },
  };
}

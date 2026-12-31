import { useEffect, useMemo, useRef, useState } from 'react';
import { apiRequest } from '@plugento/core';
import {
  Alert,
  App as AntApp,
  Badge,
  Button,
  Card,
  Col,
  Drawer,
  EditOutlined,
  Empty,
  Flex,
  Form,
  Input,
  InputNumber,
  JsonView,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  Row,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import type { GatewayPrefill } from '../../shared/types';
import { mcpTrustMeta } from '../skills/display';

type McpToolView = {
  name: string;
  description: string;
  inputSchema?: unknown;
  readOnly?: boolean;
  destructive?: boolean;
};

type TryToolResult = {
  kind: 'success' | 'toolError' | 'requestError';
  content?: string;
  error?: string;
  structuredContent?: unknown;
  artifacts?: { file: string; name: string }[];
};

type TryToolForm = { arguments?: string; workspaceId?: number; userId?: number; userToken?: string };

type OpenAPIOperation = {
  name: string;
  method: string;
  path: string;
  description: string;
  readOnly: boolean;
  destructive: boolean;
  highRisk: boolean;
  enabled: boolean;
};

type McpServerView = {
  id: number;
  ref: string;
  name: string;
  transport: 'http' | 'stdio' | 'openapi';
  url: string;
  baseUrl?: string;
  openapiOperations?: OpenAPIOperation[];
  headers: Record<string, string>;
  secretHeaderKeys: string[];
  command: string[];
  cwd: string;
  env: Record<string, string>;
  secretEnvKeys: string[];
  timeoutSeconds: number;
  enabled: boolean;
  protocolVersion?: string;
  cacheTtlMs?: number;
  cacheScope?: string;
  tools: McpToolView[];
  toolCount: number;
  toolsFetchedAt: string | null;
  lastError: string;
  lastCheckedAt: string | null;
  circuitOpen?: boolean;
  circuitFailures?: number;
  oauthConfigured?: boolean;
  oauthFlow?: string;
  source?: string;
  trustLevel?: string;
  sourceName?: string;
  sourceVersion?: string;
  createdAt: string;
  updatedAt: string;
};

type McpCallLog = {
  id: string;
  ts: string;
  workspaceId: number;
  runId: string;
  sessionId: string;
  toolCallId: string;
  serverRef: string;
  serverName: string;
  toolName: string;
  status: string;
  durationMs: number;
  errorMessage: string;
  requestSummary: string;
  responseSummary: string;
  artifacts: string[];
};

type PageData<T> = { items: T[]; total: number; page: number; size: number };

type FlowStage = 'running' | 'done' | 'failed';

type FlowState = {
  id: string;
  serverRef: string;
  serverName: string;
  toolName: string;
  runId?: string;
  workspaceId?: number;
  stage: FlowStage;
  startedAt: number;
  durationMs?: number;
  error?: string;
  artifacts?: string[];
};

type FlowEvent = { type: string; ts: string; data: Record<string, any> };

type WorkspaceCredentialForm = { workspaceId?: number; secretHeaders?: string; secretEnv?: string };

type OAuthForm = {
  flow?: string;
  tokenUrl?: string;
  clientId?: string;
  clientSecret?: string;
  scope?: string;
  audience?: string;
  userIdParam?: string;
};

function truncateFlow(value: string, max: number): string {
  if (!value) return '—';
  return value.length > max ? `${value.slice(0, max)}…` : value;
}

type ServerFormValues = {
  ref: string;
  name: string;
  transport: 'http' | 'stdio' | 'openapi';
  url?: string;
  baseUrl?: string;
  headers?: string;
  secretHeaders?: string;
  command?: string;
  cwd?: string;
  env?: string;
  secretEnv?: string;
  timeoutSeconds?: number;
  enabled?: boolean;
};

function parseJsonObject(raw: string | undefined, label: string): Record<string, string> | undefined {
  const text = (raw ?? '').trim();
  if (!text) return undefined;
  try {
    const parsed = JSON.parse(text);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('必须是 JSON 对象');
    }
    const out: Record<string, string> = {};
    for (const [key, value] of Object.entries(parsed)) {
      out[key] = String(value);
    }
    return out;
  } catch (e) {
    throw new Error(`${label} 不是合法的 JSON 对象：${e instanceof Error ? e.message : '解析失败'}`, {
      cause: e,
    });
  }
}

const FLOW_LEFT_PATH = 'M 220 160 C 290 160, 310 160, 380 160';

function serverCenterY(index: number, count: number): number {
  if (count <= 1) return 160;
  return 56 + index * (208 / (count - 1));
}

function serverPath(index: number, count: number): string {
  const cy = serverCenterY(index, count);
  return `M 620 160 C 680 160, 690 ${cy}, 750 ${cy}`;
}

function flowColor(stage: FlowStage): string {
  if (stage === 'done') return 'var(--pl-success)';
  if (stage === 'failed') return 'var(--pl-error)';
  return 'var(--pl-primary)';
}

function toolCountLabel(server: McpServerView): string {
  return server.toolCount > 0 ? `（${server.toolCount}）` : '';
}

function formatTime(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

/** 管理端「MCP 网关」基础管理页：MCP Server 登记与工具刷新、最近调用日志。 */
export function McpGatewayPanel({
  token,
  reloadKey,
  prefill,
  onOpenRun,
}: {
  token: string | null;
  reloadKey: number;
  prefill?: GatewayPrefill | null;
  onOpenRun?: (runId: string) => void;
}) {
  const { message } = AntApp.useApp();
  const [prefillInfo, setPrefillInfo] = useState<GatewayPrefill | null>(null);
  const [form] = Form.useForm<ServerFormValues>();
  const [servers, setServers] = useState<McpServerView[] | null>(null);
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<McpServerView | null>(null);
  const [saving, setSaving] = useState(false);
  const [refreshingRef, setRefreshingRef] = useState<string | null>(null);
  const [transport, setTransport] = useState<'http' | 'stdio' | 'openapi'>('stdio');
  const [openApiOps, setOpenApiOps] = useState<OpenAPIOperation[] | null>(null);
  const [openApiEnabled, setOpenApiEnabled] = useState<Record<string, boolean>>({});
  const [savingOpenApiTools, setSavingOpenApiTools] = useState(false);
  const [credForm] = Form.useForm<WorkspaceCredentialForm>();
  const [credServer, setCredServer] = useState<McpServerView | null>(null);
  const [credSaving, setCredSaving] = useState(false);
  const [oauthForm] = Form.useForm<OAuthForm>();
  const [oauthServer, setOauthServer] = useState<McpServerView | null>(null);
  const [oauthSaving, setOauthSaving] = useState(false);
  const [oauthHasSecret, setOauthHasSecret] = useState(false);
  const [oauthFlow, setOauthFlow] = useState('client_credentials');
  const [toolsServerRef, setToolsServerRef] = useState<string | null>(null);
  const [tryTool, setTryTool] = useState<{ server: McpServerView; tool: McpToolView } | null>(null);
  const [tryForm] = Form.useForm<TryToolForm>();
  const [tryRunning, setTryRunning] = useState(false);
  const [tryResult, setTryResult] = useState<TryToolResult | null>(null);
  const [flows, setFlows] = useState<FlowState[]>([]);
  const [live, setLive] = useState(false);
  const [callTick, setCallTick] = useState(0);
  const [runIdFilter, setRunIdFilter] = useState('');
  const [toolCallIdFilter, setToolCallIdFilter] = useState('');
  const timersRef = useRef<number[]>([]);
  const reloadParams = useMemo(
    () => ({ reload: reloadKey, tick: callTick, runId: runIdFilter, toolCallId: toolCallIdFilter }),
    [reloadKey, callTick, runIdFilter, toolCallIdFilter],
  );
  const toolsServer = useMemo(
    () => (toolsServerRef && servers ? servers.find((server) => server.ref === toolsServerRef) ?? null : null),
    [servers, toolsServerRef],
  );

  function loadServers() {
    if (!token) return;
    apiRequest<{ items: McpServerView[]; total: number }>('/api/v1/admin/mcp-gateway/servers', token)
      .then((data) => setServers(data.items))
      .catch((e) => {
        setServers([]);
        message.error(e instanceof Error ? e.message : '加载 MCP Server 失败');
      });
  }

  useEffect(() => {
    loadServers();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token, reloadKey]);

  useEffect(() => {
    if (!token) return;
    const controller = new AbortController();
    let retryTimer: number | null = null;
    const scheduleRemove = (id: string) => {
      const timer = window.setTimeout(() => {
        setFlows((prev) => prev.filter((flow) => flow.id !== id));
      }, 9000);
      timersRef.current.push(timer);
    };
    const upsertFlow = (id: string, patch: Partial<FlowState>, fallback?: FlowState) => {
      setFlows((prev) => {
        if (!prev.some((flow) => flow.id === id)) {
          return fallback ? [...prev.slice(-15), fallback] : prev;
        }
        return prev.map((flow) => (flow.id === id ? { ...flow, ...patch } : flow));
      });
    };
    const baseFromData = (id: string, data: Record<string, any>): FlowState => ({
      id,
      serverRef: String(data.serverRef ?? ''),
      serverName: String(data.serverName ?? ''),
      toolName: String(data.toolName ?? ''),
      runId: data.runId != null ? String(data.runId) : '',
      workspaceId: Number(data.workspaceId ?? 0),
      stage: 'running',
      startedAt: Date.now(),
    });
    const handleEvent = (event: FlowEvent) => {
      const data = event.data ?? {};
      const id = String(data.id ?? '');
      if (!id) return;
      if (event.type === 'call.started') {
        const flow = baseFromData(id, data);
        setFlows((prev) => [...prev.filter((item) => item.id !== id).slice(-15), flow]);
        return;
      }
      if (event.type === 'call.completed') {
        const patch: Partial<FlowState> = {
          stage: 'done',
          durationMs: Number(data.durationMs ?? 0),
          artifacts: Array.isArray(data.artifacts) ? data.artifacts.map(String) : [],
        };
        upsertFlow(id, patch, { ...baseFromData(id, data), ...patch });
        scheduleRemove(id);
        setCallTick((tick) => tick + 1);
        return;
      }
      if (event.type === 'call.failed') {
        const patch: Partial<FlowState> = {
          stage: 'failed',
          durationMs: Number(data.durationMs ?? 0),
          error: String(data.error ?? '工具调用失败'),
        };
        upsertFlow(id, patch, { ...baseFromData(id, data), ...patch });
        scheduleRemove(id);
        setCallTick((tick) => tick + 1);
      }
    };
    const connect = async () => {
      try {
        const res = await fetch('/api/v1/admin/mcp-gateway/stream', {
          credentials: 'same-origin',
          headers: { Accept: 'text/event-stream' },
          signal: controller.signal,
        });
        if (!res.ok || !res.body) {
          throw new Error('stream unavailable');
        }
        setLive(true);
        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          buffer += decoder.decode(value, { stream: true });
          let idx = buffer.indexOf('\n\n');
          while (idx >= 0) {
            const chunk = buffer.slice(0, idx);
            buffer = buffer.slice(idx + 2);
            for (const line of chunk.split('\n')) {
              if (line.startsWith('data:')) {
                try {
                  handleEvent(JSON.parse(line.slice(5).trim()) as FlowEvent);
                } catch {
                  // 忽略无法解析的事件
                }
              }
            }
            idx = buffer.indexOf('\n\n');
          }
        }
        setLive(false);
        if (!controller.signal.aborted) {
          retryTimer = window.setTimeout(() => void connect(), 2500);
        }
      } catch {
        setLive(false);
        if (!controller.signal.aborted) {
          retryTimer = window.setTimeout(() => void connect(), 2500);
        }
      }
    };
    void connect();
    return () => {
      controller.abort();
      if (retryTimer) window.clearTimeout(retryTimer);
      timersRef.current.forEach((timer) => window.clearTimeout(timer));
      timersRef.current = [];
    };
  }, [token]);

  function openCreate() {
    setEditing(null);
    setPrefillInfo(null);
    setTransport('stdio');
    form.resetFields();
    form.setFieldsValue({ transport: 'stdio', timeoutSeconds: 60, enabled: true, cwd: '' });
    setModalOpen(true);
  }

  function openEdit(server: McpServerView) {
    setEditing(server);
    setPrefillInfo(null);
    setTransport(server.transport);
    form.resetFields();
    form.setFieldsValue({
      ref: server.ref,
      name: server.name,
      transport: server.transport,
      url: server.url,
      baseUrl: server.baseUrl ?? '',
      headers: JSON.stringify(server.headers ?? {}, null, 2),
      command: (server.command ?? []).join('\n'),
      cwd: server.cwd,
      env: JSON.stringify(server.env ?? {}, null, 2),
      timeoutSeconds: server.timeoutSeconds,
      enabled: server.enabled,
      secretHeaders: '',
      secretEnv: '',
    });
    setModalOpen(true);
  }

  function openPrefill(value: GatewayPrefill) {
    setEditing(null);
    setTransport(value.transport === 'http' ? 'http' : 'stdio');
    form.resetFields();
    form.setFieldsValue({
      ref: value.ref,
      name: value.name,
      transport: value.transport,
      url: value.url ?? '',
      command: (value.command ?? []).join('\n'),
      cwd: '',
      headers: '{}',
      env: '{}',
      timeoutSeconds: 60,
      enabled: true,
      secretHeaders: '',
      secretEnv: '',
    });
    setPrefillInfo(value);
    setModalOpen(true);
  }

  useEffect(() => {
    if (prefill) {
      openPrefill(prefill);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [prefill]);

  async function saveServer() {
    if (!token) return;
    let values: ServerFormValues;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    try {
      const payload: Record<string, unknown> = {
        ref: values.ref.trim(),
        name: values.name.trim(),
        transport: values.transport,
        timeoutSeconds: Number(values.timeoutSeconds ?? 60),
        enabled: values.enabled !== false,
      };
      if (values.transport !== 'stdio') {
        payload.url = (values.url ?? '').trim();
        payload.headers = parseJsonObject(values.headers, '请求头') ?? {};
        const secretHeaders = parseJsonObject(values.secretHeaders, '密钥请求头');
        if (secretHeaders !== undefined) payload.secretHeaders = secretHeaders;
        if (values.transport === 'openapi') payload.baseUrl = (values.baseUrl ?? '').trim();
      } else {
        payload.command = (values.command ?? '')
          .split(/\r?\n/)
          .map((line) => line.trim())
          .filter(Boolean);
        payload.cwd = (values.cwd ?? '').trim();
        payload.env = parseJsonObject(values.env, '环境变量') ?? {};
        const secretEnv = parseJsonObject(values.secretEnv, '密钥环境变量');
        if (secretEnv !== undefined) payload.secretEnv = secretEnv;
      }
      if (editing) {
        await apiRequest(`/api/v1/admin/mcp-gateway/servers/${editing.ref}`, token, {
          method: 'PATCH',
          body: JSON.stringify(payload),
        });
        message.success('MCP Server 已更新');
      } else {
        payload.source = prefillInfo?.source || 'manual';
        payload.trustLevel = prefillInfo?.trustLevel || 'local';
        if (prefillInfo?.sourceName) payload.sourceName = prefillInfo.sourceName;
        if (prefillInfo?.sourceVersion) payload.sourceVersion = prefillInfo.sourceVersion;
        await apiRequest('/api/v1/admin/mcp-gateway/servers', token, {
          method: 'POST',
          body: JSON.stringify(payload),
        });
        message.success('MCP Server 已登记');
      }
      setModalOpen(false);
      setEditing(null);
      loadServers();
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存失败');
    } finally {
      setSaving(false);
    }
  }

  async function refreshTools(server: McpServerView) {
    if (!token) return;
    setRefreshingRef(server.ref);
    try {
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${server.ref}/refresh`, token, { method: 'POST' });
      message.success(`已刷新「${server.name}」的工具清单`);
      loadServers();
      if (server.transport === 'openapi') void loadOpenApiOps(server.ref);
    } catch (e) {
      message.error(e instanceof Error ? e.message : '刷新工具失败');
      loadServers();
    } finally {
      setRefreshingRef(null);
    }
  }

  async function loadOpenApiOps(ref: string) {
    if (!token) return;
    try {
      const data = await apiRequest<{ operations?: OpenAPIOperation[] }>(
        `/api/v1/admin/mcp-gateway/servers/${ref}/tools`,
        token,
      );
      const ops = data?.operations ?? [];
      setOpenApiOps(ops);
      const enabled: Record<string, boolean> = {};
      ops.forEach((op) => {
        enabled[op.name] = Boolean(op.enabled);
      });
      setOpenApiEnabled(enabled);
    } catch (e) {
      setOpenApiOps([]);
      message.error(e instanceof Error ? e.message : '加载 OpenAPI 操作失败');
    }
  }

  function openToolsDrawer(server: McpServerView) {
    setToolsServerRef(server.ref);
    setOpenApiOps(null);
    if (server.transport === 'openapi') void loadOpenApiOps(server.ref);
  }

  async function saveOpenApiTools(server: McpServerView) {
    if (!token) return;
    setSavingOpenApiTools(true);
    try {
      const names = (openApiOps ?? []).filter((op) => openApiEnabled[op.name]).map((op) => op.name);
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${server.ref}/tools`, token, {
        method: 'PUT',
        body: JSON.stringify({ tools: names }),
      });
      message.success('OpenAPI 工具白名单已保存');
      await loadOpenApiOps(server.ref);
      loadServers();
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存白名单失败');
    } finally {
      setSavingOpenApiTools(false);
    }
  }

  function openTryTool(server: McpServerView, tool: McpToolView) {
    setTryTool({ server, tool });
    setTryResult(null);
    tryForm.resetFields();
    tryForm.setFieldsValue({ arguments: '{}' });
  }

  async function runTryTool() {
    if (!token || !tryTool) return;
    let values: TryToolForm;
    try {
      values = await tryForm.validateFields();
    } catch {
      return;
    }
    let parsedArgs: unknown;
    try {
      parsedArgs = JSON.parse(values.arguments?.trim() || '{}');
    } catch {
      message.error('参数需要是合法的 JSON，例如 {"text": "hello"}');
      return;
    }
    if (parsedArgs === null || typeof parsedArgs !== 'object' || Array.isArray(parsedArgs)) {
      message.error('参数需要是 JSON 对象');
      return;
    }
    setTryRunning(true);
    setTryResult(null);
    try {
      const res = await apiRequest<{
        content?: string;
        structuredContent?: unknown;
        artifacts?: { file: string; name: string }[];
        isError?: boolean;
        error?: string;
      }>(`/api/v1/admin/mcp-gateway/servers/${tryTool.server.ref}/tools/call`, token, {
        method: 'POST',
        body: JSON.stringify({
          tool: tryTool.tool.name,
          arguments: parsedArgs,
          workspaceId: values.workspaceId ?? 0,
          userId: values.userId ?? 0,
          userToken: values.userToken?.trim() || undefined,
        }),
      });
      setTryResult({
        kind: res.isError ? 'toolError' : 'success',
        content: res.content,
        error: res.error,
        structuredContent: res.structuredContent,
        artifacts: res.artifacts,
      });
      setCallTick((tick) => tick + 1);
    } catch (e) {
      setTryResult({ kind: 'requestError', error: e instanceof Error ? e.message : '调用失败' });
    } finally {
      setTryRunning(false);
    }
  }

  async function deleteServer(server: McpServerView) {
    if (!token) return;
    try {
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${server.ref}`, token, { method: 'DELETE' });
      message.success('MCP Server 已删除');
      loadServers();
    } catch (e) {
      message.error(e instanceof Error ? e.message : '删除失败');
    }
  }

  function openCredentials(server: McpServerView) {
    setCredServer(server);
    credForm.resetFields();
  }

  async function saveWorkspaceCredentials() {
    if (!token || !credServer) return;
    let values: WorkspaceCredentialForm;
    try {
      values = await credForm.validateFields();
    } catch {
      return;
    }
    setCredSaving(true);
    try {
      const payload: Record<string, unknown> = { workspaceId: Number(values.workspaceId) };
      const secretHeaders = parseJsonObject(values.secretHeaders, '密钥请求头');
      if (secretHeaders !== undefined) payload.secretHeaders = secretHeaders;
      const secretEnv = parseJsonObject(values.secretEnv, '密钥环境变量');
      if (secretEnv !== undefined) payload.secretEnv = secretEnv;
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${credServer.ref}/credentials`, token, {
        method: 'PUT',
        body: JSON.stringify(payload),
      });
      message.success(`已保存工作区 ${values.workspaceId} 的凭据覆盖`);
      setCredServer(null);
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存失败');
    } finally {
      setCredSaving(false);
    }
  }

  async function clearWorkspaceCredentials() {
    if (!token || !credServer) return;
    let workspaceId: number | undefined;
    try {
      workspaceId = credForm.getFieldValue('workspaceId');
    } catch {
      workspaceId = undefined;
    }
    if (!workspaceId || Number(workspaceId) <= 0) {
      message.warning('请先填写工作区 ID');
      return;
    }
    setCredSaving(true);
    try {
      await apiRequest(
        `/api/v1/admin/mcp-gateway/servers/${credServer.ref}/credentials?workspaceId=${Number(workspaceId)}`,
        token,
        { method: 'DELETE' },
      );
      message.success(`已清除工作区 ${workspaceId} 的凭据覆盖`);
      setCredServer(null);
    } catch (e) {
      message.error(e instanceof Error ? e.message : '清除失败');
    } finally {
      setCredSaving(false);
    }
  }

  async function openOAuth(server: McpServerView) {
    if (!token) return;
    setOauthServer(server);
    setOauthHasSecret(false);
    setOauthFlow('client_credentials');
    oauthForm.resetFields();
    oauthForm.setFieldsValue({ flow: 'client_credentials' });
    try {
      const data = await apiRequest<{
        configured: boolean;
        flow?: string;
        tokenUrl?: string;
        clientId?: string;
        scope?: string;
        audience?: string;
        userIdParam?: string;
        hasClientSecret?: boolean;
      }>(`/api/v1/admin/mcp-gateway/servers/${server.ref}/oauth`, token);
      if (data.configured) {
        const flow = data.flow || 'client_credentials';
        setOauthFlow(flow);
        setOauthHasSecret(Boolean(data.hasClientSecret));
        oauthForm.setFieldsValue({
          flow,
          tokenUrl: data.tokenUrl,
          clientId: data.clientId,
          scope: data.scope,
          audience: data.audience,
          userIdParam: data.userIdParam,
          clientSecret: '',
        });
      }
    } catch (e) {
      message.error(e instanceof Error ? e.message : '加载 OAuth 配置失败');
    }
  }

  async function saveOAuth() {
    if (!token || !oauthServer) return;
    let values: OAuthForm;
    try {
      values = await oauthForm.validateFields();
    } catch {
      return;
    }
    setOauthSaving(true);
    try {
      const payload: Record<string, unknown> = {
        flow: values.flow,
        tokenUrl: values.tokenUrl?.trim(),
        clientId: values.clientId?.trim(),
        scope: (values.scope ?? '').trim(),
        audience: (values.audience ?? '').trim(),
        userIdParam: (values.userIdParam ?? '').trim(),
      };
      if (values.clientSecret && values.clientSecret.trim()) {
        payload.clientSecret = values.clientSecret.trim();
      }
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${oauthServer.ref}/oauth`, token, {
        method: 'PUT',
        body: JSON.stringify(payload),
      });
      message.success('OAuth / OBO 配置已保存');
      setOauthServer(null);
      loadServers();
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存失败');
    } finally {
      setOauthSaving(false);
    }
  }

  async function clearOAuth() {
    if (!token || !oauthServer) return;
    setOauthSaving(true);
    try {
      await apiRequest(`/api/v1/admin/mcp-gateway/servers/${oauthServer.ref}/oauth`, token, { method: 'DELETE' });
      message.success('OAuth / OBO 配置已清除');
      setOauthServer(null);
      loadServers();
    } catch (e) {
      message.error(e instanceof Error ? e.message : '清除失败');
    } finally {
      setOauthSaving(false);
    }
  }

  const callColumns: ProColumns<McpCallLog>[] = [
    { title: '时间', dataIndex: 'ts', width: 170, render: (_, record) => formatTime(record.ts) },
    {
      title: 'MCP Server',
      dataIndex: 'serverRef',
      width: 160,
      render: (_, record) => (
        <Space size={4}>
          <Typography.Text strong>{record.serverName || record.serverRef}</Typography.Text>
          <Tag>{record.serverRef}</Tag>
        </Space>
      ),
    },
    {
      title: '工具',
      dataIndex: 'toolName',
      width: 180,
      render: (_, record) => <Typography.Text code>{record.toolName}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (_, record) => {
        if (record.status === 'SUCCESS') return <Badge status="success" text="成功" />;
        if (record.status === 'INPUT_REQUIRED') return <Badge status="warning" text="待补充输入" />;
        if (record.status === 'TASK') return <Badge status="processing" text="后台任务" />;
        return <Badge status="error" text="失败" />;
      },
    },
    { title: '耗时', dataIndex: 'durationMs', width: 90, align: 'right', render: (_, record) => `${record.durationMs} ms` },
    {
      title: '运行',
      dataIndex: 'runId',
      width: 130,
      render: (_, record) =>
        record.runId ? (
          <Space size={4}>
            <Typography.Text code>#{record.runId}</Typography.Text>
            {onOpenRun && (
              <Button
                size="small"
                type="link"
                style={{ paddingInline: 0 }}
                onClick={() => onOpenRun(record.runId)}
              >
                追踪
              </Button>
            )}
          </Space>
        ) : (
          '—'
        ),
    },
    {
      title: '错误信息',
      dataIndex: 'errorMessage',
      ellipsis: true,
      render: (_, record) => record.errorMessage || '—',
    },
  ];

  const activeFlows = flows.filter((flow) => flow.stage === 'running');
  const animatingFlows = flows.slice(-6);
  const recentFlow = flows.length > 0 ? flows[flows.length - 1] : null;
  const serverMap = new Map<string, { ref: string; name: string; transport: string; toolCount: number }>();
  for (const server of servers ?? []) {
    serverMap.set(server.ref, {
      ref: server.ref,
      name: server.name,
      transport: server.transport,
      toolCount: server.toolCount,
    });
  }
  for (const flow of flows) {
    if (!serverMap.has(flow.serverRef)) {
      serverMap.set(flow.serverRef, {
        ref: flow.serverRef,
        name: flow.serverName || flow.serverRef,
        transport: '',
        toolCount: 0,
      });
    }
  }
  const recentRefs = [...flows].reverse().map((flow) => flow.serverRef);
  const serverNodes = Array.from(serverMap.values())
    .sort((a, b) => {
      const ai = recentRefs.indexOf(a.ref);
      const bi = recentRefs.indexOf(b.ref);
      return (ai === -1 ? 999 : ai) - (bi === -1 ? 999 : bi);
    })
    .slice(0, 4);

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <div className="plugento-flow-panel">
        <div className="plugento-flow-head">
          <div>
            <Flex align="center" gap="var(--pl-space-8)" wrap>
              <span className="plugento-flow-heading">实时流转</span>
              <span className="plugento-flow-live">
                <span className={`plugento-flow-dot${live ? ' is-live' : ''}`} />
                {live ? '实时 · 工具调用轨迹' : '连接中…'}
              </span>
            </Flex>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              每次 tools/call 依次经过 Plugento Agent → MCP 网关 → MCP Server，再带结果与产物返回
            </Typography.Text>
          </div>
          <Space size={14} wrap>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              活跃调用 {activeFlows.length}
            </Typography.Text>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              已登记 Server {servers?.length ?? 0}
            </Typography.Text>
          </Space>
        </div>
        <div className="plugento-flow-canvas">
          <svg viewBox="0 0 1000 320" className="plugento-flow-svg" role="img" aria-label="MCP 工具调用实时流转图">
            <defs>
              <marker id="mcp-flow-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                <path d="M 0 0 L 10 5 L 0 10 z" fill="var(--pl-border-strong)" />
              </marker>
            </defs>
            <path d={FLOW_LEFT_PATH} className="plugento-flow-edge" stroke="var(--pl-border-strong)" markerEnd="url(#mcp-flow-arrow)" />
            {serverNodes.map((_, index) => (
              <path
                key={`base-s-${index}`}
                d={serverPath(index, serverNodes.length)}
                className="plugento-flow-edge"
                stroke="var(--pl-border-strong)"
                markerEnd="url(#mcp-flow-arrow)"
              />
            ))}
            {animatingFlows.map((flow) => {
              const color = flowColor(flow.stage);
              const index = serverNodes.findIndex((node) => node.ref === flow.serverRef);
              const rightPath = index >= 0 ? serverPath(index, serverNodes.length) : null;
              return (
                <g key={`flow-${flow.id}`}>
                  <path d={FLOW_LEFT_PATH} className="plugento-flow-edge is-active" stroke={color} />
                  <circle r={4.5} fill={color}>
                    <animateMotion dur="1.05s" repeatCount="indefinite" path={FLOW_LEFT_PATH} />
                  </circle>
                  {rightPath && (
                    <>
                      <path d={rightPath} className="plugento-flow-edge is-active" stroke={color} />
                      <circle r={4.5} fill={color}>
                        <animateMotion dur="1.15s" repeatCount="indefinite" path={rightPath} />
                      </circle>
                    </>
                  )}
                </g>
              );
            })}
            <g>
              <rect
                x={30}
                y={115}
                width={190}
                height={90}
                rx={12}
                fill={animatingFlows.length > 0 ? 'var(--pl-primary-soft)' : 'var(--pl-surface)'}
                stroke={animatingFlows.length > 0 ? 'var(--pl-primary)' : 'var(--pl-border)'}
                strokeWidth={animatingFlows.length > 0 ? 1.6 : 1}
              />
              <text x={48} y={148} className="plugento-flow-svg-title">
                Plugento Agent
              </text>
              <text x={48} y={170} className="plugento-flow-svg-sub">
                Harness · ToolGateway
              </text>
              <text x={48} y={188} className="plugento-flow-svg-sub">
                runId / toolCallId 追踪
              </text>
            </g>
            <g>
              <rect
                x={380}
                y={105}
                width={240}
                height={110}
                rx={18}
                fill={activeFlows.length > 0 ? 'var(--pl-primary-soft)' : 'var(--pl-surface-subtle)'}
                stroke={activeFlows.length > 0 ? 'var(--pl-primary)' : 'var(--pl-primary-border)'}
                strokeWidth={activeFlows.length > 0 ? 2 : 1.3}
                className={activeFlows.length > 0 ? 'plugento-flow-pulse' : undefined}
              />
              <text x={500} y={140} textAnchor="middle" className="plugento-flow-svg-title-lg">
                MCP 网关
              </text>
              <text x={500} y={160} textAnchor="middle" className="plugento-flow-svg-sub">
                Go 单二进制 · SQLite
              </text>
              <text x={500} y={186} textAnchor="middle" className="plugento-flow-svg-decision">
                {activeFlows.length > 0
                  ? `调用 ${truncateFlow(activeFlows[activeFlows.length - 1].serverRef, 14)} · ${truncateFlow(activeFlows[activeFlows.length - 1].toolName, 16)}`
                  : recentFlow
                    ? `最近：${truncateFlow(recentFlow.toolName, 16)} · ${recentFlow.stage === 'done' ? '成功' : '失败'}`
                    : '等待工具调用'}
              </text>
              <text x={500} y={204} textAnchor="middle" className="plugento-flow-svg-sub">
                鉴权 · 路由 · 凭据注入 · 审计
              </text>
            </g>
            {serverNodes.length === 0 ? (
              <g>
                <rect x={750} y={132} width={220} height={56} rx={12} fill="var(--pl-surface-subtle)" stroke="var(--pl-border-strong)" strokeDasharray="4 4" />
                <text x={860} y={155} textAnchor="middle" className="plugento-flow-svg-sub">
                  还没有登记 MCP Server
                </text>
                <text x={860} y={173} textAnchor="middle" className="plugento-flow-svg-sub">
                  在下方登记并刷新工具
                </text>
              </g>
            ) : (
              serverNodes.map((node, index) => {
                const py = serverCenterY(index, serverNodes.length);
                const active = activeFlows.some((flow) => flow.serverRef === node.ref);
                const nodeFlows = [...flows].reverse().filter((flow) => flow.serverRef === node.ref);
                const latest = nodeFlows[0];
                const stroke = active
                  ? 'var(--pl-primary)'
                  : latest?.stage === 'failed'
                    ? 'var(--pl-error)'
                    : latest?.stage === 'done'
                      ? 'var(--pl-success)'
                      : 'var(--pl-border)';
                const fill = active
                  ? 'var(--pl-primary-soft)'
                  : latest?.stage === 'failed'
                    ? 'var(--pl-error-soft)'
                    : latest?.stage === 'done'
                      ? 'var(--pl-success-soft)'
                      : 'var(--pl-surface)';
                let sub = node.transport
                  ? `${node.transport.toUpperCase()}${node.toolCount > 0 ? ` · ${node.toolCount} 个工具` : ''}`
                  : 'MCP Server';
                if (active) {
                  const running = activeFlows.find((flow) => flow.serverRef === node.ref);
                  sub = `调用中 · ${truncateFlow(running?.toolName ?? '', 18)}`;
                } else if (latest?.stage === 'done') {
                  const artifactCount = latest.artifacts?.length ?? 0;
                  sub = `完成 · ${latest.durationMs ?? 0}ms${artifactCount > 0 ? ` · ${artifactCount} 产物` : ''}`;
                } else if (latest?.stage === 'failed') {
                  sub = `失败 · ${truncateFlow(latest.error ?? '工具错误', 18)}`;
                }
                return (
                  <g key={node.ref}>
                    <title>{`${node.name} · ${node.ref}`}</title>
                    <rect
                      x={750}
                      y={py - 27}
                      width={220}
                      height={54}
                      rx={12}
                      fill={fill}
                      stroke={stroke}
                      strokeWidth={active ? 1.6 : 1}
                    />
                    <text x={766} y={py - 4} className="plugento-flow-svg-title">
                      {truncateFlow(node.name, 18)}
                    </text>
                    <text x={766} y={py + 14} className="plugento-flow-svg-sub">
                      {sub}
                    </text>
                  </g>
                );
              })
            )}
          </svg>
        </div>
      </div>

      <section>
        <div className="plugento-section-head">
          <div className="plugento-section-heading">
            <span className="plugento-section-title">
              MCP Server <span className="plugento-count-pill">{servers?.length ?? 0}</span>
            </span>
            <span className="plugento-section-hint">
              登记远程 HTTP 或网关托管 stdio 的 MCP Server；凭据加密保管，工具调用统一经网关代理
            </span>
          </div>
          <div className="plugento-section-extra">
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              登记 MCP Server
            </Button>
          </div>
        </div>
        {servers === null ? (
          <Flex justify="center" style={{ padding: 'var(--pl-space-40)' }}>
            <Spin />
          </Flex>
        ) : servers.length === 0 ? (
          <Card className="plugento-empty-card">
            <Empty description="还没有登记 MCP Server，点击右上角「登记 MCP Server」开始" />
          </Card>
        ) : (
          <Row gutter={[16, 16]} align="stretch">
            {servers.map((server) => (
              <Col key={server.ref} xs={24} lg={12} xl={8}>
                <Card
                  size="small"
                  className="plugento-market-card"
                  title={
                    <Space size={8} className="plugento-market-title">
                      <span className="plugento-market-name" title={server.name}>
                        {server.name}
                      </span>
                      <Tag>{server.transport}</Tag>
                      {server.protocolVersion ? (
                        <Tag color="geekblue" title="MCP 协商协议版本">
                          MCP {server.protocolVersion}
                        </Tag>
                      ) : server.transport !== 'openapi' ? (
                        <Tag title="尚未完成协议协商，请刷新工具">协议未协商</Tag>
                      ) : null}
                    </Space>
                  }
                  extra={
                    <Space size={4} wrap>
                      {server.trustLevel && (
                        <Tag color={mcpTrustMeta(server.trustLevel)?.color}>
                          {mcpTrustMeta(server.trustLevel)?.label}
                        </Tag>
                      )}
                      {server.oauthConfigured && <Tag color="blue">OAuth · {server.oauthFlow}</Tag>}
                      {server.circuitOpen && (
                        <Tag color="red" title={`连续失败 ${server.circuitFailures ?? 0} 次`}>
                          熔断中
                        </Tag>
                      )}
                      <Badge status={server.enabled ? 'success' : 'default'} text={server.enabled ? '已启用' : '已停用'} />
                    </Space>
                  }
                >
                  <div className="plugento-market-body">
                    <div className="plugento-market-desc" title={server.transport === 'stdio' ? server.command.join(' ') : server.url}>
                      {server.transport === 'stdio' ? server.command.join(' ') : server.url}
                    </div>
                    {server.transport === 'openapi' && server.baseUrl && (
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">Base URL</span>
                        <span>{server.baseUrl}</span>
                      </div>
                    )}
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">serverRef</span>
                      <Typography.Text code>{server.ref}</Typography.Text>
                      <span className="plugento-market-label">超时</span>
                      <span>{server.timeoutSeconds}s</span>
                    </div>
                    {server.transport !== 'openapi' && (
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">协议</span>
                        <span>{server.protocolVersion || '未协商'}</span>
                        {server.cacheTtlMs !== undefined && (
                          <>
                            <span className="plugento-market-label">缓存</span>
                            <span>
                              ttlMs {server.cacheTtlMs}
                              {server.cacheScope ? ` · ${server.cacheScope}` : ''}
                            </span>
                          </>
                        )}
                      </div>
                    )}
                    {server.sourceName && (
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">来源</span>
                        <Typography.Text code title={server.sourceName}>
                          {server.sourceName}
                        </Typography.Text>
                        {server.sourceVersion && <Tag>v{server.sourceVersion}</Tag>}
                      </div>
                    )}
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">工具</span>
                      {server.toolCount > 0 ? (
                        <Space wrap size={4}>
                          {server.tools.map((tool) => (
                            <Tag key={tool.name} color={tool.readOnly ? 'blue' : tool.destructive ? 'gold' : 'default'}>
                              {tool.name}
                            </Tag>
                          ))}
                        </Space>
                      ) : (
                        <span className="plugento-muted">尚未拉取工具清单</span>
                      )}
                    </div>
                    {(server.secretEnvKeys.length > 0 || server.secretHeaderKeys.length > 0) && (
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">密钥</span>
                        {[...server.secretHeaderKeys, ...server.secretEnvKeys].map((key) => (
                          <Tag key={key} color="purple">
                            {key}
                          </Tag>
                        ))}
                      </div>
                    )}
                    {server.lastError && (
                      <Typography.Text type="danger" style={{ fontSize: 'var(--pl-font-sm)' }} ellipsis={{ tooltip: server.lastError }}>
                        最近错误：{server.lastError}
                      </Typography.Text>
                    )}
                    <div className="plugento-market-footer">
                      <Space size={4} wrap>
                        <Button size="small" onClick={() => openToolsDrawer(server)}>
                          查看工具{toolCountLabel(server)}
                        </Button>
                        <Button
                          size="small"
                          loading={refreshingRef === server.ref}
                          onClick={() => void refreshTools(server)}
                        >
                          刷新工具
                        </Button>
                        <Button size="small" onClick={() => openCredentials(server)}>
                          工作区凭据
                        </Button>
                        <Button
                          size="small"
                          disabled={server.transport === 'stdio' || server.transport === 'openapi'}
                          title={server.transport === 'stdio' || server.transport === 'openapi' ? 'OAuth/OBO 仅支持 HTTP 传输的 MCP Server' : undefined}
                          onClick={() => void openOAuth(server)}
                        >
                          OAuth/OBO
                        </Button>
                      </Space>
                      <Space size={4}>
                        <Button size="small" icon={<EditOutlined />} onClick={() => openEdit(server)}>
                          编辑
                        </Button>
                        <Popconfirm title="确认删除这个 MCP Server？" onConfirm={() => void deleteServer(server)}>
                          <Button size="small" danger type="link">
                            删除
                          </Button>
                        </Popconfirm>
                      </Space>
                    </div>
                  </div>
                </Card>
              </Col>
            ))}
          </Row>
        )}
      </section>

      <section>
        <div className="plugento-section-head">
          <div className="plugento-section-heading">
            <span className="plugento-section-title">工具调用日志</span>
            <span className="plugento-section-hint">记录最近经网关代理的 tools/call 元数据、耗时与错误</span>
          </div>
        </div>
        <Flex gap="var(--pl-space-8)" wrap style={{ marginBottom: 'var(--pl-space-12)' }}>
          <Input.Search
            allowClear
            placeholder="按 runId 筛选"
            style={{ width: 230 }}
            onSearch={(value) => setRunIdFilter(value.trim())}
          />
          <Input.Search
            allowClear
            placeholder="按 toolCallId 筛选"
            style={{ width: 250 }}
            onSearch={(value) => setToolCallIdFilter(value.trim())}
          />
        </Flex>
        <div className="plugento-list-panel" style={{ padding: 0 }}>
          <PagedTable<McpCallLog>
            rowKey="id"
            columns={callColumns}
            search={false}
            options={false}
            params={reloadParams}
            request={async (params) => {
              if (!token) return { data: [], total: 0, success: false };
              try {
                const page = params.current ?? 1;
                const size = params.pageSize ?? 10;
                const query = new URLSearchParams({ page: String(page), size: String(size) });
                if (runIdFilter) query.set('runId', runIdFilter);
                if (toolCallIdFilter) query.set('toolCallId', toolCallIdFilter);
                const data = await apiRequest<PageData<McpCallLog>>(
                  `/api/v1/admin/mcp-gateway/calls?${query.toString()}`,
                  token,
                );
                return { data: data.items, total: data.total, success: true };
              } catch (e) {
                message.error(e instanceof Error ? e.message : '加载调用日志失败');
                return { data: [], total: 0, success: false };
              }
            }}
            scroll={{ x: 860 }}
          />
        </div>
      </section>

      <Modal
        open={oauthServer !== null}
        title={`OAuth / OBO 配置：${oauthServer?.name ?? oauthServer?.ref ?? ''}`}
        width={580}
        destroyOnHidden
        onCancel={() => {
          if (!oauthSaving) setOauthServer(null);
        }}
        footer={
          <Flex justify="space-between" align="center">
            <Button danger onClick={() => void clearOAuth()} disabled={oauthSaving}>
              清除 OAuth 配置
            </Button>
            <Space>
              <Button onClick={() => setOauthServer(null)} disabled={oauthSaving}>
                取消
              </Button>
              <Button type="primary" loading={oauthSaving} onClick={() => void saveOAuth()}>
                保存
              </Button>
            </Space>
          </Flex>
        }
      >
        <Form<OAuthForm>
          form={oauthForm}
          layout="vertical"
          onValuesChange={(changed) => {
            if ('flow' in changed && changed.flow) setOauthFlow(changed.flow);
          }}
        >
          <Form.Item
            name="flow"
            label="令牌模式"
            rules={[{ required: true, message: '请选择令牌模式' }]}
            extra="换取到的令牌以 Authorization: Bearer 注入上游 MCP 请求，并按用户/配置缓存到过期前"
          >
            <Select
              options={[
                { value: 'client_credentials', label: 'OAuth Client Credentials（服务级令牌）' },
                { value: 'obo', label: 'OBO（On-Behalf-Of：有用户令牌用 token exchange，否则带用户 ID 参数）' },
                { value: 'token_exchange', label: 'Token Exchange（RFC 8693，需要传入用户令牌）' },
              ]}
            />
          </Form.Item>
          <Form.Item
            name="tokenUrl"
            label="Token 端点 URL"
            rules={[
              { required: true, message: '请输入 Token URL' },
              { pattern: /^https?:\/\//, message: '需要 http(s) 地址' },
            ]}
          >
            <Input placeholder="https://idp.example.com/oauth2/token" />
          </Form.Item>
          <Form.Item name="clientId" label="Client ID" rules={[{ required: true, message: '请输入 Client ID' }]}>
            <Input placeholder="客户端 ID" />
          </Form.Item>
          <Form.Item
            name="clientSecret"
            label="Client Secret（只写不回显）"
            extra={oauthHasSecret ? '已配置密钥；留空保持原值' : '加密保存，接口不回显明文'}
          >
            <Input.Password placeholder={oauthHasSecret ? '已配置，留空保持不变' : '请输入 Client Secret'} autoComplete="new-password" />
          </Form.Item>
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item name="scope" label="Scope" style={{ flex: 1, minWidth: 180 }}>
              <Input placeholder="例如 mcp.read" />
            </Form.Item>
            <Form.Item name="audience" label="Audience" style={{ flex: 1, minWidth: 180 }}>
              <Input placeholder="可选，令牌受众" />
            </Form.Item>
          </Flex>
          {oauthFlow === 'obo' && (
            <Form.Item
              name="userIdParam"
              label="用户 ID 参数名（OBO 无用户令牌时附加到令牌请求）"
              extra="例如 requested_subject / login_hint；留空则无用户令牌时按普通 client_credentials 处理"
            >
              <Input placeholder="requested_subject" />
            </Form.Item>
          )}
        </Form>
      </Modal>

      <Modal
        open={credServer !== null}
        title={`工作区凭据覆盖：${credServer?.name ?? credServer?.ref ?? ''}`}
        width={560}
        destroyOnHidden
        onCancel={() => {
          if (!credSaving) setCredServer(null);
        }}
        footer={
          <Flex justify="space-between" align="center">
            <Button danger onClick={() => void clearWorkspaceCredentials()} disabled={credSaving}>
              清除该工作区覆盖
            </Button>
            <Space>
              <Button onClick={() => setCredServer(null)} disabled={credSaving}>
                取消
              </Button>
              <Button type="primary" loading={credSaving} onClick={() => void saveWorkspaceCredentials()}>
                保存
              </Button>
            </Space>
          </Flex>
        }
      >
        <Form<WorkspaceCredentialForm> form={credForm} layout="vertical">
          <Form.Item
            name="workspaceId"
            label="工作区 ID"
            rules={[{ required: true, message: '请输入工作区 ID' }]}
            extra="未配置覆盖的工作区回退使用 Server 级凭据；配置后该工作区调用使用独立客户端与覆盖密钥"
          >
            <InputNumber min={1} precision={0} style={{ width: '100%' }} placeholder="例如 1" />
          </Form.Item>
          <Form.Item
            name="secretHeaders"
            label="密钥请求头（JSON 对象，只写不回显）"
            extra="HTTP 传输使用；留空保持该工作区已有覆盖"
          >
            <Input.TextArea rows={2} placeholder='{"Authorization": "Bearer ..."}' autoComplete="off" />
          </Form.Item>
          <Form.Item
            name="secretEnv"
            label="密钥环境变量（JSON 对象，只写不回显）"
            extra="stdio 传输使用；留空保持该工作区已有覆盖"
          >
            <Input.TextArea rows={2} placeholder='{"API_TOKEN": "..."}' autoComplete="off" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        open={modalOpen}
        title={
          editing
            ? `编辑 MCP Server：${editing.ref}`
            : prefillInfo
              ? '从 Registry / Server Card 预填登记 MCP Server'
              : '登记 MCP Server'
        }
        width={640}
        okText={editing ? '保存修改' : '登记'}
        cancelText="取消"
        confirmLoading={saving}
        onOk={() => void saveServer()}
        onCancel={() => {
          if (!saving) {
            setModalOpen(false);
            setEditing(null);
          }
        }}
        destroyOnHidden
      >
        {prefillInfo && (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 'var(--pl-space-12)' }}
            message={`外部条目预填（${prefillInfo.sourceName ?? prefillInfo.name}${prefillInfo.sourceVersion ? ` · v${prefillInfo.sourceVersion}` : ''}）`}
            description={`当前信任等级：${mcpTrustMeta(prefillInfo.trustLevel)?.label ?? prefillInfo.trustLevel}。请核对端点地址 / 启动命令与工具清单，补充凭据后由管理员确认登记；登记后卡片会显示来源与信任标签。`}
          />
        )}
        <Form<ServerFormValues>
          form={form}
          layout="vertical"
          onValuesChange={(changed) => {
            if ('transport' in changed && changed.transport) setTransport(changed.transport);
          }}
        >
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item
              name="ref"
              label="serverRef"
              style={{ flex: 1, minWidth: 180 }}
              rules={[
                { required: true, message: '请输入 serverRef' },
                { pattern: /^[a-z0-9][a-z0-9-]*$/, message: '仅支持小写字母、数字和连字符' },
              ]}
            >
              <Input placeholder="例如 excel-mcp" disabled={Boolean(editing)} />
            </Form.Item>
            <Form.Item
              name="name"
              label="名称"
              style={{ flex: 1, minWidth: 180 }}
              rules={[{ required: true, message: '请输入名称' }]}
            >
              <Input placeholder="例如 Excel 表格" />
            </Form.Item>
          </Flex>
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item name="transport" label="传输方式" style={{ flex: 1, minWidth: 160 }} rules={[{ required: true }]}>
              <Select
                options={[
                  { value: 'stdio', label: 'stdio（网关托管子进程）' },
                  { value: 'http', label: 'HTTP（远程 Streamable HTTP）' },
                  { value: 'openapi', label: 'OpenAPI（REST 接口零改动接入）' },
                ]}
              />
            </Form.Item>
            <Form.Item name="timeoutSeconds" label="超时（秒）" style={{ width: 140 }}>
              <InputNumber min={1} max={3600} style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item name="enabled" label="启用" valuePropName="checked">
              <Switch />
            </Form.Item>
          </Flex>
          {transport !== 'stdio' ? (
            <>
              <Form.Item
                name="url"
                label={transport === 'openapi' ? 'OpenAPI 文档 URL（JSON）' : 'MCP 端点 URL'}
                rules={[{ required: true, message: '请输入 http(s) URL' }]}
              >
                <Input placeholder={transport === 'openapi' ? 'https://api.example.com/openapi.json' : 'https://example.com/mcp'} />
              </Form.Item>
              {transport === 'openapi' && (
                <Form.Item
                  name="baseUrl"
                  label="Base URL（可选）"
                  extra="文档未声明 servers 或需覆盖调用地址时使用；留空取文档 servers[0]"
                >
                  <Input placeholder="https://api.example.com" />
                </Form.Item>
              )}
              <Form.Item name="headers" label="请求头（JSON 对象）">
                <Input.TextArea rows={2} placeholder='{"X-Tenant": "demo"}' />
              </Form.Item>
              <Form.Item
                name="secretHeaders"
                label="密钥请求头（JSON 对象，只写不回显）"
                extra={editing && editing.secretHeaderKeys.length > 0 ? `已配置：${editing.secretHeaderKeys.join('、')}；留空保持原值` : '加密保存，接口不回显明文'}
              >
                <Input.TextArea rows={2} placeholder='{"Authorization": "Bearer ..."}' autoComplete="off" />
              </Form.Item>
            </>
          ) : (
            <>
              <Form.Item
                name="command"
                label="启动命令（每行一个参数）"
                rules={[{ required: true, message: '请输入启动命令' }]}
              >
                <Input.TextArea rows={3} placeholder={'python\nserver.py'} />
              </Form.Item>
              <Form.Item name="cwd" label="工作目录" extra="留空使用网关数据目录；相对路径相对网关数据目录解析">
                <Input placeholder="例如 plugins/excel" />
              </Form.Item>
              <Form.Item name="env" label="环境变量（JSON 对象）">
                <Input.TextArea rows={2} placeholder='{"KEY": "value"}' />
              </Form.Item>
              <Form.Item
                name="secretEnv"
                label="密钥环境变量（JSON 对象，只写不回显）"
                extra={editing && editing.secretEnvKeys.length > 0 ? `已配置：${editing.secretEnvKeys.join('、')}；留空保持原值` : '加密保存，注入子进程环境，不落日志'}
              >
                <Input.TextArea rows={2} placeholder='{"API_TOKEN": "..."}' autoComplete="off" />
              </Form.Item>
            </>
          )}
        </Form>
      </Modal>

      <Drawer
        open={toolsServer !== null}
        onClose={() => setToolsServerRef(null)}
        width={640}
        title={toolsServer ? `工具清单：${toolsServer.name}（${toolsServer.ref}）` : '工具清单'}
        extra={
          toolsServer ? (
            <Button
              size="small"
              loading={refreshingRef === toolsServer.ref}
              onClick={() => void refreshTools(toolsServer)}
            >
              刷新工具
            </Button>
          ) : null
        }
      >
        {toolsServer && toolsServer.transport === 'openapi' ? (
          <Flex vertical gap="var(--pl-space-12)">
            <Alert
              type="info"
              showIcon
              message="OpenAPI 源默认不暴露任何操作；勾选后才会出现在数据面 tools/list，写操作与高风险路径请谨慎开启。"
            />
            {openApiOps === null ? (
              <Flex justify="center" style={{ padding: 'var(--pl-space-24)' }}>
                <Spin />
              </Flex>
            ) : openApiOps.length === 0 ? (
              <Empty description="尚未拉取到 OpenAPI 操作，请点击右上角「刷新工具」" />
            ) : (
              <>
                <Flex vertical gap="var(--pl-space-8)">
                  {openApiOps.map((op) => (
                    <Card
                      key={op.name}
                      size="small"
                      title={
                        <Space size={6} wrap>
                          <Typography.Text strong>{op.name}</Typography.Text>
                          <Tag>{op.method}</Tag>
                          <Typography.Text code>{op.path}</Typography.Text>
                          {op.readOnly && <Tag color="blue">只读</Tag>}
                          {op.destructive && <Tag color="gold">破坏性</Tag>}
                          {op.highRisk && <Tag color="red">高风险路径</Tag>}
                        </Space>
                      }
                      extra={
                        <Switch
                          size="small"
                          checked={Boolean(openApiEnabled[op.name])}
                          onChange={(checked) =>
                            setOpenApiEnabled((prev) => ({ ...prev, [op.name]: checked }))
                          }
                          aria-label={`暴露 ${op.name}`}
                        />
                      }
                    >
                      <div className="plugento-market-desc">{op.description || '（无描述）'}</div>
                    </Card>
                  ))}
                </Flex>
                <Flex justify="flex-end">
                  <Button type="primary" loading={savingOpenApiTools} onClick={() => void saveOpenApiTools(toolsServer)}>
                    保存白名单
                  </Button>
                </Flex>
              </>
            )}
          </Flex>
        ) : toolsServer && (
          <>
            <Typography.Paragraph type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              共 {toolsServer.toolCount} 个工具 · 协议版本：{toolsServer.protocolVersion || '未协商'}
              {toolsServer.cacheTtlMs !== undefined ? ` · 缓存 ttlMs ${toolsServer.cacheTtlMs}${toolsServer.cacheScope ? `（${toolsServer.cacheScope}）` : ''}` : ''} · 最近刷新：
              {formatTime(toolsServer.toolsFetchedAt)}。点击「试调用」会走与 Agent 相同的网关链路（限流 / 熔断 / 凭据 / OAuth），并写入调用日志与实时流转图。
            </Typography.Paragraph>
            {toolsServer.tools.length === 0 ? (
              <Empty description="尚未拉取工具清单，请点击右上角「刷新工具」" />
            ) : (
              <Flex vertical gap="var(--pl-space-8)">
                {toolsServer.tools.map((tool) => (
                  <Card
                    key={tool.name}
                    size="small"
                    title={
                      <Space size={6} wrap>
                        <Typography.Text strong>{tool.name}</Typography.Text>
                        {tool.readOnly && <Tag color="blue">只读</Tag>}
                        {tool.destructive && <Tag color="gold">破坏性</Tag>}
                        {!tool.readOnly && !tool.destructive && <Tag>写操作</Tag>}
                      </Space>
                    }
                    extra={
                      <Button size="small" type="primary" ghost onClick={() => openTryTool(toolsServer, tool)}>
                        试调用
                      </Button>
                    }
                  >
                    <div className="plugento-market-desc" style={{ marginBottom: 'var(--pl-space-8)' }}>
                      {tool.description || '（无描述）'}
                    </div>
                    {tool.inputSchema !== undefined && tool.inputSchema !== null && (
                      <details>
                        <summary style={{ cursor: 'pointer', fontSize: 'var(--pl-font-sm)', color: 'var(--pl-ink-soft)' }}>入参 Schema</summary>
                        <div style={{ marginTop: 'var(--pl-space-8)' }}>
                          <JsonView value={tool.inputSchema} maxHeight={220} />
                        </div>
                      </details>
                    )}
                  </Card>
                ))}
              </Flex>
            )}
          </>
        )}
      </Drawer>

      <Modal
        open={tryTool !== null}
        title={tryTool ? `试调用：${tryTool.server.name} / ${tryTool.tool.name}` : '试调用'}
        width={620}
        destroyOnHidden
        onCancel={() => {
          if (!tryRunning) {
            setTryTool(null);
            setTryResult(null);
          }
        }}
        footer={
          <Space>
            <Button
              disabled={tryRunning}
              onClick={() => {
                setTryTool(null);
                setTryResult(null);
              }}
            >
              关闭
            </Button>
            <Button type="primary" loading={tryRunning} onClick={() => void runTryTool()}>
              调用
            </Button>
          </Space>
        }
      >
        <Form<TryToolForm> form={tryForm} layout="vertical">
          <Form.Item
            name="arguments"
            label="参数（JSON 对象）"
            rules={[{ required: true, message: '请输入参数 JSON，例如 {}' }]}
          >
            <Input.TextArea rows={5} placeholder='{"text": "hello"}' style={{ fontFamily: 'monospace' }} />
          </Form.Item>
          <Flex gap="var(--pl-space-16)" wrap>
            <Form.Item
              name="workspaceId"
              label="工作区 ID（可选）"
              style={{ flex: 1, minWidth: 140 }}
              extra="用于验证工作区凭据覆盖"
            >
              <InputNumber min={0} precision={0} style={{ width: '100%' }} placeholder="0" />
            </Form.Item>
            <Form.Item
              name="userId"
              label="用户 ID（可选）"
              style={{ flex: 1, minWidth: 140 }}
              extra="用于验证 OAuth OBO 用户参数"
            >
              <InputNumber min={0} precision={0} style={{ width: '100%' }} placeholder="0" />
            </Form.Item>
          </Flex>
          <Form.Item
            name="userToken"
            label="用户令牌 userToken（可选）"
            extra="用于验证 OAuth token_exchange（RFC 8693）或 OBO 的用户令牌交换"
          >
            <Input.Password placeholder="留空则不传 userToken" autoComplete="off" />
          </Form.Item>
        </Form>
        {tryResult && (
          <Flex vertical gap="var(--pl-space-8)">
            {tryResult.kind === 'success' && (
              <Alert
                type="success"
                showIcon
                message={`调用成功${tryResult.artifacts && tryResult.artifacts.length > 0 ? ` · 产物 ${tryResult.artifacts.length} 个` : ''}`}
              />
            )}
            {tryResult.kind === 'toolError' && (
              <Alert type="warning" showIcon message="工具返回错误（isError=true）" description={tryResult.error || tryResult.content} />
            )}
            {tryResult.kind === 'requestError' && (
              <Alert type="error" showIcon message="调用失败" description={tryResult.error} />
            )}
            {tryResult.content && (
              <div>
                <Typography.Text
                  type="secondary"
                  style={{ display: 'block', marginBottom: 'var(--pl-space-4)', fontSize: 'var(--pl-font-sm)' }}
                >
                  返回内容
                </Typography.Text>
                <JsonView value={tryResult.content} maxHeight={200} />
              </div>
            )}
            {tryResult.structuredContent !== undefined && tryResult.structuredContent !== null && (
              <div>
                <Typography.Text
                  type="secondary"
                  style={{ display: 'block', marginBottom: 'var(--pl-space-4)', fontSize: 'var(--pl-font-sm)' }}
                >
                  structuredContent
                </Typography.Text>
                <JsonView value={tryResult.structuredContent} maxHeight={220} />
              </div>
            )}
            {tryResult.artifacts && tryResult.artifacts.length > 0 && (
              <div>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  产物
                </Typography.Text>
                <div style={{ marginTop: 'var(--pl-space-4)' }}>
                  <Space wrap>
                    {tryResult.artifacts.map((artifact) => (
                      <Tag key={artifact.file} color="green">
                        {artifact.name} · {artifact.file}
                      </Tag>
                    ))}
                  </Space>
                </div>
              </div>
            )}
          </Flex>
        )}
      </Modal>
    </Flex>
  );
}

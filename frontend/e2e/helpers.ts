import { expect, type APIResponse, type Page } from '@playwright/test';

/**
 * E2E 公共辅助（ADR-0078 发版前固定流程）：
 * - 所有请求走浏览器页面的 cookie 上下文（page.request 与 page 共享 cookie）；
 * - 凭据只来自环境变量（E2E_USERNAME / E2E_PASSWORD），不写默认值；
 * - 清理函数吞掉清理失败，避免覆盖原始断言错误，但测试主体仍断言 204/404。
 */

export const BASE_URL = (process.env.E2E_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
export const RUN_TIMEOUT_MS = Number(process.env.E2E_RUN_TIMEOUT_MS || 60000);

export function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value) {
    throw new Error(`${name} environment variable is required`);
  }
  return value;
}

export function uniqueName(prefix: string): string {
  return `${prefix}-${Date.now()}-${Math.floor(Math.random() * 100000)}`;
}

export async function apiFetch(
  page: Page,
  method: string,
  path: string,
  body?: unknown,
): Promise<APIResponse> {
  return page.request.fetch(`${BASE_URL}${path}`, {
    method,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    data: body === undefined ? undefined : body,
  });
}

export async function apiJson<T>(
  page: Page,
  method: string,
  path: string,
  body?: unknown,
): Promise<T> {
  const response = await apiFetch(page, method, path, body);
  if (!response.ok()) {
    const text = await response.text().catch(() => '');
    throw new Error(`${method} ${path} failed: ${response.status()} ${text.slice(0, 300)}`);
  }
  return (await response.json()) as T;
}

export async function loginAdminUI(page: Page): Promise<void> {
  const username = requireEnv('E2E_USERNAME');
  const password = requireEnv('E2E_PASSWORD');
  await page.goto('/admin/');
  await expect(page.getByText('管理员登录')).toBeVisible();
  await page.getByLabel('用户名').fill(username);
  await page.getByLabel('密码').fill(password);
  await page.getByRole('button', { name: '进入管理端' }).click();
  await expect(page.getByRole('heading', { name: 'Agent 市场' })).toBeVisible({ timeout: 15_000 });
}

export async function loginWebUI(page: Page): Promise<void> {
  const username = requireEnv('E2E_USERNAME');
  const password = requireEnv('E2E_PASSWORD');
  await page.goto('/');
  await expect(page.getByText('欢迎回来')).toBeVisible();
  await page.getByLabel('用户名').fill(username);
  await page.getByLabel('密码').fill(password);
  await page.getByRole('button', { name: '进入工作台' }).click();
  await expect(page.locator('button.plugento-new-session-btn')).toBeVisible({ timeout: 15_000 });
}

export async function getCapabilities(page: Page): Promise<Set<string>> {
  const view = await apiJson<{ capabilities?: string[] }>(page, 'GET', '/api/v1/capabilities');
  return new Set(view.capabilities ?? []);
}

export async function listAgents(page: Page): Promise<Array<{ id: number; name?: string }>> {
  return apiJson<Array<{ id: number; name?: string }>>(page, 'GET', '/api/v1/agents');
}

export async function createSessionViaUI(page: Page): Promise<number> {
  const newSessionButton = page.locator('button.plugento-new-session-btn');
  await expect(newSessionButton).toBeEnabled({ timeout: 15_000 });
  await newSessionButton.click();
  await page.waitForURL(/\/chat\/\d+$/, { timeout: 15_000 });
  const match = /\/chat\/(\d+)$/.exec(new URL(page.url()).pathname);
  if (!match) {
    throw new Error(`创建会话后未进入 /chat/:sessionId：${page.url()}`);
  }
  await expect(page.getByLabel('message')).toBeEnabled({ timeout: 15_000 });
  return Number(match[1]);
}

export async function waitForRunTerminal(
  page: Page,
  runId: number,
  expected: string[] = ['COMPLETED'],
  timeoutMs = RUN_TIMEOUT_MS,
): Promise<{ id: number; status: string; errorMessage?: string | null }> {
  const deadline = Date.now() + timeoutMs;
  let last: { id: number; status: string; errorMessage?: string | null } | null = null;
  while (Date.now() < deadline) {
    const response = await apiFetch(page, 'GET', `/api/v1/runs/${runId}`);
    if (response.status() === 200) {
      last = (await response.json()) as { id: number; status: string; errorMessage?: string | null };
      if (expected.includes(last.status)) {
        return last;
      }
      if (last.status === 'FAILED' || last.status === 'CANCELLED') {
        throw new Error(`Run ${runId} 终态为 ${last.status}${last.errorMessage ? `：${last.errorMessage}` : ''}`);
      }
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(
    `Run ${runId} 在 ${timeoutMs}ms 内未到达预期终态 ${expected.join('/')}（最后状态 ${last?.status ?? '未知'}）`,
  );
}

export async function deleteSession(page: Page, sessionId: number): Promise<void> {
  const response = await apiFetch(page, 'DELETE', `/api/v1/sessions/${sessionId}`);
  expect(response.status(), `删除测试会话 ${sessionId}`).toBe(204);
}

export async function deleteSessionQuietly(page: Page, sessionId: number | null): Promise<void> {
  if (sessionId == null) return;
  try {
    await apiFetch(page, 'DELETE', `/api/v1/sessions/${sessionId}`);
  } catch {
    // 清理失败不影响原始断言
  }
}

export async function createApprovalWorkflow(
  page: Page,
  name: string,
): Promise<{ id: number; name: string }> {
  return apiJson<{ id: number; name: string }>(page, 'POST', '/api/v1/admin/workflows', {
    name,
    description: 'e2e approval smoke',
    enabled: true,
    steps: [{ name: 'E2E 人工审批', type: 'approval' }],
  });
}

export async function startWorkflowRun(
  page: Page,
  workflowId: number,
  input: string,
): Promise<{ id: number; status: string }> {
  return apiJson<{ id: number; status: string }>(
    page,
    'POST',
    `/api/v1/admin/workflows/${workflowId}/run`,
    { input },
  );
}

export async function waitForWorkflowRunStatus(
  page: Page,
  runId: number,
  expected: string[],
  timeoutMs = RUN_TIMEOUT_MS,
): Promise<{ id: number; status: string; errorMessage?: string | null }> {
  const deadline = Date.now() + timeoutMs;
  let last: { id: number; status: string; errorMessage?: string | null } | null = null;
  while (Date.now() < deadline) {
    const response = await apiFetch(page, 'GET', `/api/v1/admin/workflow-runs/${runId}`);
    if (response.status() === 200) {
      last = (await response.json()) as { id: number; status: string; errorMessage?: string | null };
      if (expected.includes(last.status)) {
        return last;
      }
      if (['FAILED', 'CANCELLED'].includes(last.status) && !expected.includes(last.status)) {
        throw new Error(
          `工作流运行 ${runId} 终态为 ${last.status}${last.errorMessage ? `：${last.errorMessage}` : ''}`,
        );
      }
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(
    `工作流运行 ${runId} 在 ${timeoutMs}ms 内未到达 ${expected.join('/')}（最后状态 ${last?.status ?? '未知'}）`,
  );
}

export async function cancelWorkflowRunQuietly(page: Page, runId: number | null): Promise<void> {
  if (runId == null) return;
  try {
    await apiFetch(page, 'POST', `/api/v1/admin/workflow-runs/${runId}/cancel`, {});
  } catch {
    // 已终态或不可取消时忽略
  }
}

export async function deleteWorkflowQuietly(page: Page, workflowId: number | null): Promise<void> {
  if (workflowId == null) return;
  try {
    await apiFetch(page, 'DELETE', `/api/v1/admin/workflows/${workflowId}`);
  } catch {
    // 清理失败不影响原始断言
  }
}

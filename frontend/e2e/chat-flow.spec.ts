import { expect, test, type Page } from '@playwright/test';
import {
  RUN_TIMEOUT_MS,
  apiFetch,
  apiJson,
  createSessionViaUI,
  deleteSession,
  deleteSessionQuietly,
  listAgents,
  loginWebUI,
  waitForRunTerminal,
} from './helpers';

async function sendPrompt(page: Page, prompt: string): Promise<number> {
  const runResponsePromise = page.waitForResponse((response) => {
    const path = new URL(response.url()).pathname;
    return response.request().method() === 'POST' && /^\/api\/v1\/sessions\/\d+\/runs$/.test(path);
  });
  const sseRequestPromise = page.waitForRequest((request) => {
    const path = new URL(request.url()).pathname;
    return /^\/api\/v1\/runs\/\d+\/events$/.test(path);
  });
  await page.getByLabel('message').fill(prompt);
  await page.getByRole('button', { name: '发送消息' }).click();
  const runResponse = await runResponsePromise;
  expect(runResponse.status(), 'POST /api/v1/sessions/{id}/runs').toBe(200);
  const run = (await runResponse.json()) as { id: number };
  await sseRequestPromise;
  return run.id;
}

test.describe('工作台核心链路浏览器用例（发版前固定流程）', () => {
  test('登录 → 会话 → 发送消息/SSE 流式 → 消息持久化 → 删除会话', async ({ page }) => {
    test.setTimeout(180_000);
    if (process.env.E2E_RUN_FLOW !== '1') {
      test.skip(true, '设置 E2E_RUN_FLOW=1 且目标环境有可用模型/Agent 时执行完整发送消息与流式链路');
      return;
    }

    let sessionId: number | null = null;
    try {
      await loginWebUI(page);
      const agents = await listAgents(page);
      if (agents.length === 0) {
        test.skip(true, '目标环境没有可用 Agent，跳过工作台发送消息链路');
        return;
      }

      sessionId = await createSessionViaUI(page);
      const prompt = `E2E 流式测试 ${Date.now()}：请只回复数字 1`;
      const runId = await sendPrompt(page, prompt);
      await waitForRunTerminal(page, runId, ['COMPLETED'], RUN_TIMEOUT_MS);

      // UI：用户消息展示 + 运行状态回到就绪
      await expect(page.locator('.plugento-msg-item').filter({ hasText: prompt }).first()).toBeVisible({
        timeout: 15_000,
      });
      await expect(page.locator('.plugento-chat-status')).toContainText('就绪', { timeout: 20_000 });

      // API：消息已落库（USER + ASSISTANT）
      const detail = await apiJson<{ messages: Array<{ role: string; content: string }> }>(
        page,
        'GET',
        `/api/v1/sessions/${sessionId}`,
      );
      expect(detail.messages.some((m) => m.role === 'USER' && m.content.includes(prompt))).toBeTruthy();
      expect(detail.messages.some((m) => m.role === 'ASSISTANT' && m.content.trim().length > 0)).toBeTruthy();

      // 刷新后历史消息仍可见
      await page.reload();
      await expect(page.locator('.plugento-msg-item').filter({ hasText: prompt }).first()).toBeVisible({
        timeout: 20_000,
      });

      await deleteSession(page, sessionId);
      const gone = await apiFetch(page, 'GET', `/api/v1/sessions/${sessionId}`);
      expect(gone.status(), '删除后会话不可访问').toBe(404);
      sessionId = null;
    } finally {
      await deleteSessionQuietly(page, sessionId);
    }
  });

  test('工具确认卡：出现「需要确认」→ 同意执行 → Run 继续并完成', async ({ page }) => {
    test.setTimeout(180_000);
    if (process.env.E2E_TOOL_CONFIRM !== '1') {
      test.skip(true, '设置 E2E_TOOL_CONFIRM=1 并提供 E2E_TOOL_CONFIRM_PROMPT（会触发需确认工具的提示词）后执行');
      return;
    }
    const prompt = process.env.E2E_TOOL_CONFIRM_PROMPT;
    if (!prompt) {
      test.skip(true, '缺少 E2E_TOOL_CONFIRM_PROMPT（如让 Agent 调用 community 插件 / memory_save / python_run 的提示词）');
      return;
    }

    let sessionId: number | null = null;
    try {
      await loginWebUI(page);
      const agents = await listAgents(page);
      if (agents.length === 0) {
        test.skip(true, '目标环境没有可用 Agent，跳过工具确认链路');
        return;
      }
      sessionId = await createSessionViaUI(page);
      const runId = await sendPrompt(page, prompt);

      const card = page.locator('.plugento-confirm-card');
      await expect(card).toBeVisible({ timeout: Math.max(60_000, RUN_TIMEOUT_MS) });
      await expect(card).toContainText('需要确认');
      await expect(card.getByRole('button', { name: '同意执行' })).toBeVisible();

      const confirmResponsePromise = page.waitForResponse((response) => {
        const path = new URL(response.url()).pathname;
        return response.request().method() === 'POST' && /^\/api\/v1\/runs\/\d+\/confirm$/.test(path);
      });
      await card.getByRole('button', { name: '同意执行' }).click();
      const confirmResponse = await confirmResponsePromise;
      expect(confirmResponse.status(), 'POST /api/v1/runs/{id}/confirm').toBe(204);
      await expect(card).toHaveCount(0, { timeout: 15_000 });

      await waitForRunTerminal(page, runId, ['COMPLETED'], RUN_TIMEOUT_MS);
      await expect(page.locator('.plugento-chat-status')).toContainText('就绪', { timeout: 20_000 });

      await deleteSession(page, sessionId);
      sessionId = null;
    } finally {
      await deleteSessionQuietly(page, sessionId);
    }
  });

  test('消息/产物：右侧产出区展示生成的产物或交互产物', async ({ page }) => {
    test.setTimeout(180_000);
    const prompt = process.env.E2E_ARTIFACT_PROMPT;
    if (!prompt) {
      test.skip(true, '设置 E2E_ARTIFACT_PROMPT（如触发 Excel 产物或 html_widget）后执行产物展示用例');
      return;
    }

    let sessionId: number | null = null;
    try {
      await loginWebUI(page);
      const agents = await listAgents(page);
      if (agents.length === 0) {
        test.skip(true, '目标环境没有可用 Agent，跳过产物展示用例');
        return;
      }
      sessionId = await createSessionViaUI(page);
      const runId = await sendPrompt(page, prompt);
      await waitForRunTerminal(page, runId, ['COMPLETED'], RUN_TIMEOUT_MS);

      const panel = page.locator('.plugento-artifacts');
      await expect(panel).toBeVisible({ timeout: 20_000 });
      await expect(panel.getByText(/产出文件|交互产物/).first()).toBeVisible();
      // 至少一个产物条目可操作（下载按钮或交互产物版本按钮）
      const actionable = panel.getByRole('button');
      await expect(actionable.first()).toBeVisible({ timeout: 15_000 });

      await deleteSession(page, sessionId);
      sessionId = null;
    } finally {
      await deleteSessionQuietly(page, sessionId);
    }
  });
});

import { expect, test, type Page } from '@playwright/test';
import {
  cancelWorkflowRunQuietly,
  createApprovalWorkflow,
  deleteWorkflowQuietly,
  getCapabilities,
  loginAdminUI,
  startWorkflowRun,
  uniqueName,
  waitForWorkflowRunStatus,
} from './helpers';

async function openWaitingRun(page: Page, workflowName: string, runId: number): Promise<void> {
  await page.goto('/admin/workflow');
  await expect(page.getByRole('heading', { name: '工作流编排' })).toBeVisible();
  const row = page
    .locator('.ant-table-tbody tr')
    .filter({ hasText: workflowName })
    .filter({ hasText: 'WAITING_APPROVAL' })
    .first();
  await expect(row).toBeVisible({ timeout: 20_000 });
  await row.getByRole('button', { name: '查看' }).click();
  await expect(page.getByText(`工作流运行 #${runId} · ${workflowName}`)).toBeVisible({ timeout: 10_000 });
}

test.describe('工作流审批浏览器用例（HITL）', () => {
  test('等待审批 → 通过并继续 → COMPLETED', async ({ page }) => {
    test.setTimeout(180_000);
    await loginAdminUI(page);
    const capabilities = await getCapabilities(page);
    if (!capabilities.has('workflow')) {
      test.skip(true, '目标环境未开启 features.workflow（管理端「系统设置」开启后可执行）');
      return;
    }

    const workflowName = uniqueName('e2e-wf-approve');
    let workflowId: number | null = null;
    let runId: number | null = null;
    try {
      const workflow = await createApprovalWorkflow(page, workflowName);
      workflowId = workflow.id;
      const run = await startWorkflowRun(page, workflow.id, 'E2E 审批通过输入');
      runId = run.id;
      await waitForWorkflowRunStatus(page, run.id, ['WAITING_APPROVAL']);

      await openWaitingRun(page, workflowName, run.id);
      const drawer = page.locator('.ant-drawer-content').filter({ hasText: `工作流运行 #${run.id}` }).first();
      await expect(drawer.getByRole('button', { name: '通过并继续' })).toBeVisible();

      await drawer.getByRole('button', { name: '通过并继续' }).click();
      await expect(page.getByText('已通过审批，继续执行')).toBeVisible({ timeout: 10_000 });
      await waitForWorkflowRunStatus(page, run.id, ['COMPLETED']);
      await expect(drawer).toContainText('COMPLETED', { timeout: 15_000 });
      await expect(drawer.getByRole('button', { name: '通过并继续' })).toHaveCount(0);
    } finally {
      await cancelWorkflowRunQuietly(page, runId);
      await deleteWorkflowQuietly(page, workflowId);
    }
  });

  test('等待审批 → 拒绝 → FAILED', async ({ page }) => {
    test.setTimeout(180_000);
    await loginAdminUI(page);
    const capabilities = await getCapabilities(page);
    if (!capabilities.has('workflow')) {
      test.skip(true, '目标环境未开启 features.workflow（管理端「系统设置」开启后可执行）');
      return;
    }

    const workflowName = uniqueName('e2e-wf-reject');
    let workflowId: number | null = null;
    let runId: number | null = null;
    try {
      const workflow = await createApprovalWorkflow(page, workflowName);
      workflowId = workflow.id;
      const run = await startWorkflowRun(page, workflow.id, 'E2E 审批拒绝输入');
      runId = run.id;
      await waitForWorkflowRunStatus(page, run.id, ['WAITING_APPROVAL']);

      await openWaitingRun(page, workflowName, run.id);
      const drawer = page.locator('.ant-drawer-content').filter({ hasText: `工作流运行 #${run.id}` }).first();
      await expect(drawer.getByRole('button', { name: '拒绝' })).toBeVisible();

      await drawer.getByRole('button', { name: '拒绝' }).click();
      await expect(page.getByText('已拒绝审批')).toBeVisible({ timeout: 10_000 });
      await waitForWorkflowRunStatus(page, run.id, ['FAILED']);
      await expect(drawer).toContainText('FAILED', { timeout: 15_000 });
      await expect(drawer.getByRole('button', { name: '通过并继续' })).toHaveCount(0);
    } finally {
      await cancelWorkflowRunQuietly(page, runId);
      await deleteWorkflowQuietly(page, workflowId);
    }
  });
});

import { expect, test } from '@playwright/test';
import { getCapabilities, loginAdminUI } from './helpers';

test.describe('admin core smoke', () => {
  test('管理端登录后核心页面可访问（Agent / 工作流 / 知识库 / 操作日志）', async ({ page }) => {
    test.setTimeout(60_000);
    await loginAdminUI(page);

    const capabilities = await getCapabilities(page);

    // 默认落点：Agent 市场
    await expect(page.getByRole('heading', { name: 'Agent 市场' })).toBeVisible();
    await expect(page.getByText('工作区 Agent').first()).toBeVisible({ timeout: 15_000 });

    // 操作日志（始终可用）
    await page.getByRole('menuitem', { name: '操作日志' }).click();
    await expect(page.getByRole('heading', { name: '操作日志' })).toBeVisible();
    await expect(page.getByText('日志列表')).toBeVisible({ timeout: 15_000 });

    // 工作流编排：按能力清单校验菜单显隐；开启时进入页面并等待列表加载
    const workflowMenu = page.getByRole('menuitem', { name: '工作流编排' });
    if (capabilities.has('workflow')) {
      await workflowMenu.click();
      await expect(page.getByRole('heading', { name: '工作流编排' })).toBeVisible();
      await expect(page.getByText('工作流定义')).toBeVisible({ timeout: 15_000 });
      await expect(page.getByText('运行记录')).toBeVisible();
    } else {
      await expect(workflowMenu).toHaveCount(0);
    }

    // 知识库：按能力清单校验菜单显隐；开启时进入页面
    const knowledgeMenu = page.getByRole('menuitem', { name: '知识库' });
    if (capabilities.has('knowledge')) {
      await knowledgeMenu.click();
      await expect(page.getByRole('heading', { name: '知识库' })).toBeVisible();
      await expect(page.getByText('新增知识库')).toBeVisible({ timeout: 15_000 });
    } else {
      await expect(knowledgeMenu).toHaveCount(0);
    }
  });
});

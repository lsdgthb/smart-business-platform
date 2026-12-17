import { expect, test } from '@playwright/test'

import { login, loginAndGrantEdit } from './session'

const managerUser = process.env.E2E_BUDGET_USERNAME ?? ''
const managerPassword = process.env.E2E_BUDGET_PASSWORD ?? ''
const leaderUser = process.env.E2E_LEADER_USERNAME ?? ''
const leaderPassword = process.env.E2E_LEADER_PASSWORD ?? ''
const restrictedUser = process.env.E2E_RESTRICTED_USERNAME ?? ''
const restrictedPassword = process.env.E2E_RESTRICTED_PASSWORD ?? ''

test.describe('Goal 08 经营异常与自动预警', () => {
  test.skip(!managerUser || !managerPassword || !leaderUser || !leaderPassword || !restrictedUser || !restrictedPassword,
    '需要隔离验收账号')

  test('经理登记到解决，领导只读查看同一结果', async ({ browser }) => {
    const title = `验收异常-${Date.now()}`
    const manager = await browser.newPage()
    await loginAndGrantEdit(manager, managerUser, managerPassword)
    await manager.getByRole('button', { name: '异常事项' }).click()
    await expect(manager.getByRole('heading', { name: '经营异常与预警' })).toBeVisible()

    await manager.getByTestId('incident-create').click()
    await manager.getByLabel('标题').fill(title)
    await manager.getByLabel('异常描述').fill('核心供应商交付延迟，影响年度经营计划。')
    await manager.getByLabel('影响说明').fill('预计影响关键系统按期上线。')
    await manager.getByLabel('预计影响金额（元）').fill('125000.50')
    await manager.getByLabel('责任人').fill('张经理')
    await manager.getByLabel('责任部门').fill('经营管理部')
    await manager.getByLabel('已采取措施').fill('已启动替代供应商联络。')
    await manager.getByTestId('incident-save').click()
    await expect(manager.getByText(title, { exact: true })).toBeVisible()

    let row = manager.getByRole('row').filter({ hasText: title })
    await row.getByTestId('incident-edit').click()
    await manager.getByTestId('incident-status').selectOption('IN_PROGRESS')
    await manager.getByLabel('后续跟进').fill('每日跟踪交付清单并向负责人通报。')
    await manager.getByTestId('incident-save').click()
    await expect(row).toContainText('处理中')

    row = manager.getByRole('row').filter({ hasText: title })
    await row.getByTestId('incident-edit').click()
    await manager.getByTestId('incident-status').selectOption('RESOLVED')
    await manager.getByLabel('处理结果').fill('替代供应商已完成交付，影响已消除。')
    await manager.getByLabel('解决日期').fill('2026-12-14')
    await manager.getByTestId('incident-save').click()
    await expect(row).toContainText('已解决')
    await manager.screenshot({ path: '../output/playwright/goal-08/manager-resolved-incident.png', fullPage: true })

    const leader = await browser.newPage()
    await login(leader, leaderUser, leaderPassword)
    const paged = await leader.request.get('/api/v1/incidents?year=2026&page=1&pageSize=1')
    expect(paged.ok()).toBeTruthy()
    const pagedBody = await paged.json() as { items: unknown[]; total: number; hasNext: boolean }
    expect(pagedBody.items).toHaveLength(1)
    expect(pagedBody.total).toBeGreaterThan(1)
    expect(pagedBody.hasNext).toBe(true)
    await leader.getByRole('button', { name: '异常事项' }).click()
    const leaderRow = leader.getByRole('row').filter({ hasText: title })
    await expect(leaderRow).toContainText('已解决')
    await leaderRow.getByTestId('incident-view').click()
    await expect(leader.getByTestId('incident-detail')).toContainText('替代供应商已完成交付，影响已消除。')
    await expect(leader.getByTestId('incident-detail')).toContainText('2026-12-14')
    await expect(leader.getByTestId('incident-save')).toHaveCount(0)
    await leader.screenshot({ path: '../output/playwright/goal-08/leader-read-only-detail.png', fullPage: true })

    await manager.close()
    await leader.close()
  })

  test('预警可回源且有限范围不泄露名称', async ({ browser }) => {
    const page = await browser.newPage()
    await login(page, restrictedUser, restrictedPassword)
    await page.getByRole('button', { name: '异常事项' }).click()
    await expect(page.getByText('验收范围内异常', { exact: true })).toBeVisible()
    await expect(page.getByText('验收范围外异常', { exact: true })).toHaveCount(0)

    await page.getByTestId('incident-section-warnings').click()
    await expect(page.getByText('经营保障预警项目', { exact: true })).toBeVisible()
    await expect(page.getByText('范围外预警项目', { exact: true })).toHaveCount(0)
    await expect(page.getByText('100,000.00 元', { exact: true })).toBeVisible()
    await page.screenshot({ path: '../output/playwright/goal-08/restricted-warning.png', fullPage: true })

    await page.getByTestId('warning-source').click()
    await expect(page).toHaveURL(/\/budget\?.*projectId=a2a00000-0000-4000-8000-000000000017/)
    await expect(page.getByTestId('budget-source-location')).toContainText('经营保障预警项目')
    await page.goBack()
    await expect(page.getByTestId('incident-section-warnings')).toHaveAttribute('aria-current', 'page')
    await expect(page.getByText('经营保障预警项目', { exact: true })).toBeVisible()

    await page.getByLabel('年度').selectOption('2027')
    await expect(page.getByRole('heading', { name: '没有可检查的预算数据' })).toBeVisible()
    await page.screenshot({ path: '../output/playwright/goal-08/no-rule-results.png', fullPage: true })
    await page.getByLabel('年度').selectOption('2028')
    await expect(page.getByRole('heading', { name: '未发现自动预警' })).toBeVisible()
    await page.screenshot({ path: '../output/playwright/goal-08/no-warnings.png', fullPage: true })
    await page.close()
  })

  test('预警检查失败不会显示成无预警', async ({ page }) => {
    await login(page, leaderUser, leaderPassword)
    await page.route('**/api/v1/incident-warnings?**', (route) => route.fulfill({
      status: 500,
      contentType: 'application/problem+json',
      body: JSON.stringify({ code: 'INTERNAL_ERROR', detail: 'database field should not be shown' }),
    }))
    await page.getByRole('button', { name: '异常事项' }).click()
    await page.getByTestId('incident-section-warnings').click()
    await expect(page.getByRole('alert')).toContainText('预警检查暂时失败')
    await expect(page.getByText('未发现自动预警')).toHaveCount(0)
    await expect(page.getByText('database field should not be shown')).toHaveCount(0)
    await page.screenshot({ path: '../output/playwright/goal-08/warning-check-failed.png', fullPage: true })
  })
})

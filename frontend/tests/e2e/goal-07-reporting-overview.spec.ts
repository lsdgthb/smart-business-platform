import { expect, test } from '@playwright/test'

import { login } from './session'

const username = process.env.GOAL07_PREVIEW_USERNAME ?? process.env.E2E_LEADER_USERNAME!
const password = process.env.GOAL07_PREVIEW_PASSWORD ?? process.env.E2E_LEADER_PASSWORD!
const evidenceDir = process.env.E2E_EVIDENCE_DIR

test.describe('Goal 07 中文经营概览', () => {
  test.beforeEach(async ({ page }) => {
    await login(page, username, password)
    await page.getByTestId('reporting-overview-navigation').click()
    await expect(page.getByTestId('overview-page')).toBeVisible()
    await expect(page.getByTestId('year-comparison')).toBeVisible()
  })

  test('五年对比、三类图表和分类及月份下钻均使用中文业务文案', async ({ page }) => {
    const overview = page.getByTestId('overview-page')
    await expect(overview).toContainText('经营数据总览')
    await expect(overview).toContainText('2024 年')
    await expect(overview).toContainText('2028 年')
    await expect(overview).toContainText('尚未估算')
    await expect(overview).not.toContainText('CNY_CENTS')
    await expect(overview).not.toContainText('DataScope')
    await expect(overview).not.toContainText('contract_execution_line')

    await expect(page.getByTestId('monthly-paid-line-chart')).toBeVisible()
    await expect(page.getByTestId('category-amount-bar-chart')).toBeVisible()
    await expect(page.getByTestId('quarter-plan-chart')).toContainText('第一季度')

    await page.getByTestId('category-bar-CAT_1_OPERATIONS').click()
    const drawer = page.getByTestId('metric-detail-drawer')
    await expect(drawer).toContainText('年度预计支出明细')
    await expect(drawer).toContainText('当前选择合计')
    await drawer.getByRole('button', { name: '关闭指标明细' }).click()

    await page.getByTestId('line-point-2026-06').click()
    await expect(drawer).toContainText('实际支付明细')
    await expect(drawer).toContainText('2026-06-15')
    await drawer.getByRole('button', { name: '关闭指标明细' }).click()

    if (!evidenceDir) return
    for (const viewport of [
      { width: 1440, height: 900 },
      { width: 1024, height: 768 },
      { width: 768, height: 900 },
      { width: 320, height: 720 },
    ]) {
      await page.setViewportSize(viewport)
      await expect(overview).toBeVisible()
      await page.screenshot({
        path: `${evidenceDir}/overview-${viewport.width}x${viewport.height}.png`,
        fullPage: true,
      })
    }
  })
})

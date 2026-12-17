import { expect, test } from '@playwright/test'

import { login } from './session'

const username = process.env.OVERVIEW_PREVIEW_USERNAME ?? ''
const password = process.env.OVERVIEW_PREVIEW_PASSWORD ?? ''
const managerUsername = process.env.OVERVIEW_PREVIEW_MANAGER_USERNAME ?? ''
const managerPassword = process.env.OVERVIEW_PREVIEW_MANAGER_PASSWORD ?? ''
const evidenceDir = process.env.E2E_EVIDENCE_DIR

test('领导经营概览以中文展示所选年度及前后年度对比', async ({ page }) => {
  test.skip(!username || !password, '需要隔离预览账号')
  await page.setViewportSize({ width: 1440, height: 900 })
  await login(page, username, password)
  await page.getByTestId('reporting-overview-navigation').click()

  const overview = page.getByTestId('overview-page')
  await expect(overview).toBeVisible()
  await expect(overview.getByRole('heading', { name: '经营数据总览' })).toBeVisible()
  await expect(page.getByTestId('year-comparison')).toContainText('2024 年')
  await expect(page.getByTestId('year-comparison')).toContainText('2028 年')
  // Goal 09 回导的历史 V2 万元项目新增 123,456.00 元，叠加基础夹具 232,000.00 元。
  await expect(page.getByTestId('metric-BUDGET_ANNUAL_EXPECTED')).toContainText('355,456.00 元')
  await expect(page.getByTestId('metric-CONTRACT_PAID')).toContainText('1,000.00 元')

  for (const label of [
    '年度预计支出', '季度计划', '合同总额', '合同应付', '合同计提',
    '实际支付', '项目已分摊', '待付款金额', '异常预计影响',
  ]) {
    await expect(overview).toContainText(label)
  }

  for (const technicalText of [
    'CNY_CENTS', 'BUDGET_ANNUAL_EXPECTED', 'CONTRACT_TOTAL',
    '实际权限范围', '口径', '来源', '键盘可达摘要',
  ]) {
    await expect(overview).not.toContainText(technicalText)
  }

  if (!evidenceDir) return
  await page.screenshot({ path: `${evidenceDir}/overview-leadership-1440x900.png` })
  await page.screenshot({ path: `${evidenceDir}/overview-leadership-full.png`, fullPage: true })
})

test('隔离预算表使用中文验收数据且不再出现旧乱码名称', async ({ page }) => {
  test.skip(!managerUsername || !managerPassword, '需要隔离预览经理账号')
  await page.setViewportSize({ width: 1440, height: 900 })
  await login(page, managerUsername, managerPassword)
  await page.getByTestId('budget-sheet-navigation').click()

  const sheet = page.getByTestId('budget-sheet')
  await expect(sheet).toBeVisible()
  await expect(sheet.getByText('验收范围内预算项目', { exact: true })).toBeVisible()
  await expect(sheet.getByText('验收合同明细预算项目', { exact: true })).toBeVisible()
  await expect(sheet).not.toContainText('E2E Allowed Budget Project')
  await expect(sheet).not.toContainText('Goal 04 å')

  if (evidenceDir) {
    await page.screenshot({ path: `${evidenceDir}/budget-sheet-chinese-fixtures-1440x900.png` })
  }
})

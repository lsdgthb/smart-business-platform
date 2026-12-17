import { mkdir } from 'node:fs/promises'
import { resolve } from 'node:path'

import { expect, test, type Locator, type Page } from '@playwright/test'

import { login, loginAndGrantEdit } from './session'

const baseEvidenceDir = resolve(process.cwd(), '../output/playwright/goal-10-1')
const sharedPassword = process.env.GOAL10_SHARED_PASSWORD ?? ''
const originalIncidentTitle = 'Goal 10 页面链路经营异常'
const projectName = 'Goal 10 空库验收预算项目'
const contractNumber = 'G10-2025-CROSS-YEAR-001'

test.use({ viewport: { width: 1440, height: 900 } })
test.skip(!sharedPassword, '需要通过 GOAL10_SHARED_PASSWORD 注入隔离验收密码')

async function screenshot(page: Page, name: string): Promise<void> {
  await mkdir(baseEvidenceDir, { recursive: true })
  await page.screenshot({ path: resolve(baseEvidenceDir, name), fullPage: true })
}

async function scrollGrid(page: Page, fraction: number): Promise<void> {
  for (const selector of ['.ag-body-horizontal-scroll-viewport', '.ag-center-cols-viewport']) {
    const viewport = page.locator(selector).first()
    await viewport.evaluate((element, ratio) => {
      element.scrollLeft = Math.round((element.scrollWidth - element.clientWidth) * ratio)
      element.dispatchEvent(new Event('scroll', { bubbles: true }))
    }, fraction)
  }
  await page.waitForTimeout(60)
}

async function visibleCell(page: Page, rowId: string, field: string): Promise<Locator> {
  const cell = page.locator(`.ag-row[row-id="${rowId}"] .ag-cell[col-id="${field}"]`).first()
  for (let index = 0; index <= 14; index += 1) {
    await scrollGrid(page, index / 14)
    if (await cell.isVisible().catch(() => false)) return cell
  }
  throw new Error(`无法在整表中定位字段 ${field}`)
}

async function rowIdForText(page: Page, field: string, value: string): Promise<string> {
  const cell = page.locator(`.ag-cell[col-id="${field}"]`).filter({ hasText: value }).first()
  await expect(cell).toBeVisible()
  const rowId = await cell.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id')
  if (!rowId) throw new Error(`无法读取 ${value} 所在行标识`)
  return rowId
}

async function editGridCell(page: Page, rowId: string, field: string, value: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.click()
  await page.keyboard.press('F2')
  const input = page.locator('.merged-cell-editor input')
  await expect(input).toBeVisible()
  await input.fill(value)
  await input.press('Enter')
  await expect(input).toBeHidden()
}

async function openBudgetProject(page: Page, search: string): Promise<string> {
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  await page.getByRole('button', { name: '2026年', exact: true }).click()
  const searchbox = page.getByRole('searchbox', { name: '搜索当前整表' })
  await searchbox.fill(search)
  return rowIdForText(page, 'projectName', search)
}

test('P1-02 与 P1-04：有限权限经理选择合法归属且普通修改保留隐藏关联', async ({ page }) => {
  test.setTimeout(120_000)
  await loginAndGrantEdit(page, 'goal10.manager', sharedPassword)
  await page.getByTestId('incident-navigation').click()
  await expect(page.getByTestId('incident-list')).toBeVisible()

  await page.getByTestId('incident-create').click()
  const create = page.getByTestId('incident-editor')
  await expect(create).toBeVisible()
  const ownership = create.getByTestId('incident-ownership')
  const departmentB = await ownership.locator('option').filter({ hasText: '00000002' }).getAttribute('value')
  expect(departmentB).toBeTruthy()
  await ownership.selectOption(departmentB!)
  const createdTitle = `Goal 10.1 有限权限归属 ${Date.now()}`
  await create.getByLabel('标题').fill(createdTitle)
  await create.getByLabel('异常描述').fill('仅获两个部门权限的经理选择第二个部门新建。')
  await create.getByLabel('影响说明').fill('验证数据归属与业务责任字段相互独立。')
  await create.getByLabel('责任部门').fill('业务责任部门（非数据归属）')
  await create.getByTestId('incident-save').click()
  await expect(page.getByRole('row').filter({ hasText: createdTitle })).toBeVisible()
  await screenshot(page, 'p1-02-limited-manager-owned-incident.png')

  const hiddenRow = page.getByRole('row').filter({ hasText: originalIncidentTitle })
  await expect(hiddenRow).toBeVisible()
  await hiddenRow.getByTestId('incident-edit').click()
  const editor = page.getByTestId('incident-editor')
  await expect(editor.getByText('当前范围没有可关联合同。')).toBeVisible()
  await expect(editor.getByText('当前范围没有可关联预算项目。')).toBeVisible()
  await editor.getByLabel('后续跟进').fill('Goal 10.1 普通字段修改，隐藏关联必须由服务端保留。')
  await screenshot(page, 'p1-04-hidden-associations-before-save.png')
  await editor.getByTestId('incident-save').click()
  await expect(hiddenRow).toBeVisible()
  await screenshot(page, 'p1-04-hidden-associations-saved.png')
})

test('P1-01、P2-01、P2-02、P2-03、P2-04：财务保护、完整分页、导出、回源和空值展示', async ({ page }) => {
  test.setTimeout(180_000)
  await loginAndGrantEdit(page, 'goal10.admin', sharedPassword)

  let rowId = await openBudgetProject(page, projectName)
  await expect(await visibleCell(page, rowId, 'contractNumber')).toContainText(contractNumber)
  const allocationCell = await visibleCell(page, rowId, 'allocationActions')
  await allocationCell.getByRole('button', { name: '支付分摊' }).click()
  const drawer = page.getByRole('dialog', { name: '支付分摊' })
  await expect(drawer.getByTestId('target-received-amount')).toContainText('600.00')
  const candidates = drawer.locator('[data-testid="allocation-candidates"] label')
  await expect(candidates).toHaveCount(52)
  const fiftyFirst = candidates.nth(50)
  await expect(fiftyFirst).toContainText('2026-02-20')
  await expect(fiftyFirst).toContainText('100.51')
  await fiftyFirst.scrollIntoViewIfNeeded()
  await screenshot(page, 'p2-01-allocation-candidate-51.png')
  await drawer.getByRole('button', { name: '关闭' }).click()

  await editGridCell(page, rowId, 'paymentStatusCode', 'ACCRUED')
  await page.getByTestId('sheet-save').click()
  await expect(page.getByRole('alert')).toContainText('请先打开“支付分摊”停用有效分摊')
  await screenshot(page, 'p1-01-active-allocation-blocked.png')
  await page.reload()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(projectName)
  rowId = await rowIdForText(page, 'projectName', projectName)
  await expect(await visibleCell(page, rowId, 'contractNumber')).toContainText(contractNumber)
  await expect(await visibleCell(page, rowId, 'paymentStatusCode')).toContainText('已支付')
  await screenshot(page, 'p1-01-payment-status-readback.png')

  const searchbox = page.getByRole('searchbox', { name: '搜索当前整表' })
  await searchbox.fill('Goal 10.1 真实零金额项目')
  const zeroRowId = await rowIdForText(page, 'projectName', 'Goal 10.1 真实零金额项目')
  await expect(await visibleCell(page, zeroRowId, 'annualExpectedExpenditureCents')).toContainText('0.00')
  await screenshot(page, 'p2-04-real-zero-amount.png')

  await searchbox.fill('')
  await scrollGrid(page, 0)
  const pinnedRows = page.locator('.ag-pinned-left-cols-container .ag-row')
  const placeholder = pinnedRows.filter({ hasText: '待新增项目' }).first()
  await expect(placeholder).toBeVisible()
  const placeholderRowId = await placeholder.getAttribute('row-id')
  expect(placeholderRowId).toBeTruthy()
  await expect(await visibleCell(page, placeholderRowId!, 'annualExpectedExpenditureCents')).toHaveText('')
  await screenshot(page, 'p2-04-empty-category-blank-amount.png')

  await page.getByTestId('contract-sheet-navigation').click()
  await expect(page.getByTestId('contract-sheet')).toBeVisible()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
  const clauseCount = page.locator('.sheet-stats').getByText('支付条款', { exact: true }).locator('xpath=following-sibling::dd[1]')
  await expect(clauseCount).toHaveText('52')
  await page.getByText('导出整表', { exact: true }).click()
  await screenshot(page, 'p2-02-contract-business-export-menu.png')
  const section2025 = page.locator('.export-menu section').filter({ hasText: '2025年' })
  const downloadPromise = page.waitForEvent('download')
  await section2025.getByRole('link', { name: '业务整表', exact: true }).click()
  const download = await downloadPromise
  await download.saveAs(resolve(baseEvidenceDir, 'p2-02-contract-business-export.xlsx'))

  await page.getByTestId('incident-navigation').click()
  await expect(page.getByTestId('incident-list')).toBeVisible()
  await page.getByTestId('incident-status-filter').selectOption('RESOLVED')
  const incidentRow = page.getByRole('row').filter({ hasText: originalIncidentTitle })
  await expect(incidentRow).toBeVisible()
  await incidentRow.getByTestId('incident-view').click()
  await page.getByTestId('incident-budget-source').click()
  await expect(page.getByTestId('budget-source-location')).toContainText('已定位预算项目')
  await screenshot(page, 'p2-03-budget-source-located.png')
  await page.getByTestId('source-return').click()
  await expect(page).toHaveURL(/\/incidents\?.*status=RESOLVED/)
  await expect(page.getByTestId('incident-status-filter')).toHaveValue('RESOLVED')

  const returnedRow = page.getByRole('row').filter({ hasText: originalIncidentTitle })
  await returnedRow.getByTestId('incident-view').click()
  await page.getByTestId('incident-contract-source').click()
  await expect(page.getByTestId('contract-source-location')).toContainText('已定位合同')
  await screenshot(page, 'p2-03-contract-source-located.png')
  await page.getByTestId('source-return').click()
  await expect(page.getByTestId('incident-status-filter')).toHaveValue('RESOLVED')
})

test('P1-03：概览逆序响应、关闭重开与分页失败后同游标重试', async ({ page }) => {
  test.setTimeout(180_000)
  let failOverview2024 = true
  let detailRootRequests = 0
  let failCursorOnce = true

  await page.route('**/api/v1/reporting/overview?*', async (route) => {
    const year = new URL(route.request().url()).searchParams.get('year')
    if (year === '2024' && failOverview2024) {
      failOverview2024 = false
      await route.fulfill({ status: 503, contentType: 'application/json', body: '{"code":"CONTROLLED_FAILURE"}' })
      return
    }
    const response = await route.fetch()
    await new Promise((done) => setTimeout(done, year === '2025' ? 700 : 50))
    await route.fulfill({ response })
  })
  await page.route('**/api/v1/reporting/details/query', async (route) => {
    const body = route.request().postDataJSON() as { cursor?: string }
    if (body.cursor && failCursorOnce) {
      failCursorOnce = false
      await route.fulfill({ status: 503, contentType: 'application/json', body: '{"code":"CONTROLLED_PAGE_FAILURE"}' })
      return
    }
    const response = await route.fetch()
    if (!body.cursor) {
      detailRootRequests += 1
      await new Promise((done) => setTimeout(done, detailRootRequests === 1 ? 700 : 50))
    }
    await route.fulfill({ response })
  })

  await login(page, 'goal10.leader', sharedPassword)
  await expect(page.getByTestId('overview-page')).toBeVisible()
  await expect(page.getByTestId('year-comparison')).toBeVisible()
  const yearInput = page.getByLabel('概览年度')

  await yearInput.fill('2025')
  await yearInput.dispatchEvent('change')
  await yearInput.fill('2026')
  await yearInput.dispatchEvent('change')
  await expect(page.getByTestId('year-comparison').locator('th.selected')).toHaveText('2026 年')
  await screenshot(page, 'p1-03-overview-reverse-response.png')

  await yearInput.fill('2024')
  await yearInput.dispatchEvent('change')
  await expect(page.getByRole('alert')).toContainText('经营概览暂时无法读取')
  await yearInput.dispatchEvent('change')
  await expect(page.getByTestId('year-comparison').locator('th.selected')).toHaveText('2024 年')
  await expect(page.getByRole('alert')).toHaveCount(0)
  await yearInput.fill('2026')
  await yearInput.dispatchEvent('change')
  await expect(page.getByTestId('year-comparison').locator('th.selected')).toHaveText('2026 年')

  const openDetails = page.getByTestId('metric-details-CONTRACT_PAID')
  await openDetails.click()
  let detail = page.getByTestId('metric-detail-drawer')
  await expect(detail).toBeVisible()
  await detail.getByRole('button', { name: '关闭指标明细' }).click()
  await openDetails.click()
  detail = page.getByTestId('metric-detail-drawer')
  await expect(detail.locator('tbody tr')).toHaveCount(50)
  await expect(detail.getByTestId('load-more-details')).toBeVisible()

  await detail.getByTestId('load-more-details').click()
  await expect(detail.getByRole('alert')).toContainText('指标明细暂时无法读取')
  await detail.getByTestId('load-more-details').click()
  await expect(detail.locator('tbody tr')).toHaveCount(52)
  await expect(detail.getByRole('alert')).toHaveCount(0)
  await screenshot(page, 'p1-03-detail-reopen-pagination-retry.png')
})

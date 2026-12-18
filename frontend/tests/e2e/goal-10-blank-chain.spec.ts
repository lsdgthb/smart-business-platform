import { mkdir } from 'node:fs/promises'

import { expect, test, type Locator, type Page } from '@playwright/test'

import { login, loginAndGrantEdit } from './session'

const managerUser = process.env.GOAL10_MANAGER_USERNAME ?? 'goal10.manager'
const managerPassword = process.env.GOAL10_MANAGER_PASSWORD ?? ''
const leaderUser = process.env.GOAL10_LEADER_USERNAME ?? 'goal10.leader'
const leaderPassword = process.env.GOAL10_LEADER_PASSWORD ?? ''
const evidenceDir = process.env.E2E_EVIDENCE_DIR ?? '../output/playwright/goal-10-blank'

const contractNumber = 'G10-2025-CROSS-YEAR-001'
const contractName = 'Goal 10 跨年验收合同'
const projectName = 'Goal 10 空库验收预算项目'
const incidentTitle = 'Goal 10 页面链路经营异常'

test.skip(
  process.env.GOAL10_BLANK_E2E !== '1' || !managerPassword || !leaderPassword,
  '仅在 Goal 10 真空业务库隔离环境运行，并需注入经理和领导验收密码',
)

async function scrollGrid(page: Page, fraction: number): Promise<void> {
  for (const selector of ['.ag-body-horizontal-scroll-viewport', '.ag-center-cols-viewport']) {
    const viewport = page.locator(selector).first()
    await viewport.evaluate((element, ratio) => {
      element.scrollLeft = Math.round((element.scrollWidth - element.clientWidth) * ratio)
      element.dispatchEvent(new Event('scroll', { bubbles: true }))
    }, fraction)
  }
  await page.waitForTimeout(80)
}

async function visibleCell(page: Page, rowId: string, field: string): Promise<Locator> {
  const cell = page.locator(`.ag-row[row-id="${rowId}"] .ag-cell[col-id="${field}"]`).first()
  for (let index = 0; index <= 12; index += 1) {
    await scrollGrid(page, index / 12)
    if (await cell.isVisible().catch(() => false)) return cell
  }
  throw new Error(`无法在整表中定位字段 ${field}`)
}

async function rowIdForText(page: Page, field: string, text: string): Promise<string> {
  const cell = page.locator(`.ag-cell[col-id="${field}"]`).filter({ hasText: text }).first()
  await expect(cell).toBeVisible()
  const rowId = await cell.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id')
  if (!rowId) throw new Error(`无法读取 ${text} 所在行标识`)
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

/**
 * Contract cells all edit in place now: double click opens the sheet overlay control
 * (date picker / dropdown / long text) instead of the old dialog.
 */
async function editContractCell(page: Page, rowId: string, field: string, value: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.dblclick()
  const editor = page.locator('.merged-cell-editor')
  await expect(editor).toBeVisible()
  const select = editor.locator('select')
  if (await select.count()) {
    await select.selectOption(value)
  } else {
    const control = editor.locator('textarea, input').first()
    await control.fill(value)
    await control.press('Enter')
  }
  await expect(editor).toBeHidden()
}

async function pasteCell(page: Page, rowId: string, field: string, text: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.click()
  await cell.evaluate((element, value) => {
    const clipboard = new DataTransfer()
    clipboard.setData('text/plain', value)
    element.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: clipboard }))
  }, text)
}

async function ensureYear(page: Page, year: number): Promise<void> {
  await page.getByTestId('management-navigation').locator('summary').click()
  await page.getByTestId('year-management-navigation').click()
  await expect(page.getByTestId('year-management')).toBeVisible()
  if (await page.getByRole('cell', { name: String(year), exact: true }).count()) return
  await page.getByRole('textbox', { name: '新年度' }).fill(String(year))
  await page.getByRole('button', { name: '创建开放年度' }).click()
  await expect(page.getByRole('cell', { name: String(year), exact: true })).toBeVisible()
}

async function createPaidContract(page: Page): Promise<void> {
  await page.getByTestId('contract-sheet-navigation').click()
  await expect(page.getByTestId('contract-sheet')).toBeVisible()
  await page.getByRole('button', { name: '＋ 新增合同' }).click()
  const create = page.getByRole('dialog', { name: '新增合同' })
  await create.getByLabel('合同年度').selectOption('2025')
  await create.getByLabel('合同编号').fill(contractNumber)
  await create.getByLabel('合同名称').fill(contractName)
  await create.getByLabel('首条支付条款').fill('合同验收后一次性支付')
  await create.getByRole('button', { name: '添加到整表' }).click()
  await expect(create).toBeHidden()

  let rowId = await rowIdForText(page, 'contractNumber', contractNumber)
  await editGridCell(page, rowId, 'totalAmountCents', '1000.00')
  await editContractCell(page, rowId, 'clausePayableAmount', '1000.00')
  await editContractCell(page, rowId, 'paymentState', 'PAID')
  await editContractCell(page, rowId, 'paymentDate', '2026-05-20')
  await editContractCell(page, rowId, 'taxIncluded', '1000.00')
  await editContractCell(page, rowId, 'taxExcluded', '900.00')
  await page.getByTestId('sheet-save').click()
  await expect(page.getByTestId('sheet-dirty')).toContainText('已保存')

  await page.reload()
  await expect(page.getByTestId('contract-sheet')).toBeVisible()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
  rowId = await rowIdForText(page, 'contractNumber', contractNumber)
  await expect(await visibleCell(page, rowId, 'clausePayableAmount')).toContainText('1,000.00')
  await expect(await visibleCell(page, rowId, 'paymentDate')).toContainText('2026-05-20')
  await page.screenshot({ path: `${evidenceDir}/01-manager-contract-paid.png`, fullPage: true })
}

async function createBudgetAndAllocate(page: Page): Promise<void> {
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  await page.getByRole('button', { name: '2026年', exact: true }).click()
  await page.getByTestId('budget-add-project').first().click()
  const create = page.getByRole('dialog', { name: '新增预算项目' })
  await create.getByTestId('budget-project-name').fill(projectName)
  await create.getByTestId('budget-project-group').selectOption('数据组')
  await create.getByTestId('budget-project-owner').fill('验收经理')
  await create.getByRole('button', { name: '添加到整表' }).click()
  await expect(create).toBeHidden()

  let projectRowId = await rowIdForText(page, 'projectName', projectName)
  const contractCell = await visibleCell(page, projectRowId, 'contractNumber')
  await contractCell.getByTestId('budget-add-contract').click()
  const picker = page.getByRole('dialog', { name: '关联合同' })
  await picker.getByRole('searchbox').fill(contractNumber)
  await picker.getByTestId('budget-contract-option').filter({ hasText: contractNumber }).click()
  await expect(picker).toBeHidden()

  let detailRowId = await rowIdForText(page, 'contractNumber', contractNumber)
  await pasteCell(page, detailRowId, 'paymentStatusCode', '已支付\t2026-05-21\t1000.00')
  await editGridCell(page, detailRowId, 'writeOffAmountCents', '50.00')
  await editGridCell(page, detailRowId, 'writeOffDate', '2026-05-25')
  await editGridCell(page, detailRowId, 'executionRemarks', '空库终验页面录入')
  await page.getByTestId('sheet-save').click()
  await expect(page.getByTestId('sheet-dirty')).toContainText('已保存')
  await expect(page.getByTestId('budget-formula-summary')).toContainText('1,000.00 元')
  await expect(page.getByTestId('budget-formula-summary')).toContainText('950.00 元')

  await page.reload()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(projectName)
  projectRowId = await rowIdForText(page, 'projectName', projectName)
  detailRowId = projectRowId
  await expect(await visibleCell(page, detailRowId, 'contractNumber')).toContainText(contractNumber)
  await expect(await visibleCell(page, detailRowId, 'writeOffAmountCents')).toContainText('50.00')
  await page.screenshot({ path: `${evidenceDir}/02-manager-budget-cross-year.png`, fullPage: true })

  const allocationCell = await visibleCell(page, detailRowId, 'allocationActions')
  await allocationCell.getByRole('button', { name: '支付分摊' }).click()
  const drawer = page.getByRole('dialog', { name: '支付分摊' })
  await expect(drawer).toBeVisible()
  await drawer.getByText(contractNumber, { exact: false }).locator('xpath=ancestor::label[1]').getByRole('radio').check()
  await drawer.getByTestId('allocation-amount').fill('600.00')
  await drawer.getByTestId('allocation-save').click()
  await expect(drawer.getByTestId('target-received-amount')).toContainText('600.00')
  await page.screenshot({ path: `${evidenceDir}/03-budget-allocation-target.png`, fullPage: true })
  await drawer.getByRole('button', { name: '关闭' }).click()

  await page.getByTestId('contract-sheet-navigation').click()
  await expect(page.getByTestId('contract-sheet')).toBeVisible()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
  const contractRowId = await rowIdForText(page, 'contractNumber', contractNumber)
  const actionCell = await visibleCell(page, contractRowId, 'actions')
  await actionCell.getByRole('button', { name: '支付分摊' }).click()
  const sourceDrawer = page.getByRole('dialog', { name: '支付分摊' })
  await expect(sourceDrawer.getByTestId('source-allocated-amount')).toContainText('600.00')
  await expect(sourceDrawer.getByTestId('source-remaining-amount')).toContainText('400.00')
  await expect(sourceDrawer).toContainText(projectName)
  await page.screenshot({ path: `${evidenceDir}/04-contract-allocation-source.png`, fullPage: true })
  await sourceDrawer.getByRole('button', { name: '关闭' }).click()
}

async function createAndResolveIncident(page: Page): Promise<void> {
  await page.getByTestId('incident-navigation').click()
  await expect(page.getByRole('heading', { name: '经营异常与预警' })).toBeVisible()
  await page.getByTestId('incident-create').click()
  const editor = page.getByTestId('incident-editor')
  await editor.getByLabel('标题').fill(incidentTitle)
  await editor.getByLabel('异常描述').fill('页面终验发现的经营事项，需要跟踪到解决。')
  await editor.getByLabel('影响说明').fill('影响本年度预算执行节奏。')
  await editor.getByLabel('预计影响金额（元）').fill('123.45')
  await editor.getByLabel('责任人').fill('验收经理')
  await editor.getByLabel('责任部门').fill('经营管理部')
  await editor.getByLabel('已采取措施').fill('已建立每日跟踪清单。')
  await editor.getByLabel(projectName, { exact: false }).check()
  await editor.getByTestId('incident-save').click()
  const row = page.getByRole('row').filter({ hasText: incidentTitle })
  await expect(row).toBeVisible()

  await row.getByTestId('incident-edit').click()
  await page.getByTestId('incident-status').selectOption('RESOLVED')
  await page.getByLabel('后续跟进').fill('已完成预算与付款核对。')
  await page.getByLabel('处理结果').fill('核对完成，经营影响已消除。')
  await page.getByLabel('解决日期').fill('2026-12-15')
  await page.getByTestId('incident-save').click()
  await expect(row).toContainText('已解决')
  await page.screenshot({ path: `${evidenceDir}/05-manager-incident-resolved.png`, fullPage: true })
}

async function verifyLeader(page: Page): Promise<void> {
  await login(page, leaderUser, leaderPassword)
  await expect(page.getByTestId('overview-page')).toBeVisible()
  await expect(page.getByTestId('edit-grant-open')).toHaveCount(0)
  await expect(page.getByTestId('metric-BUDGET_ANNUAL_EXPECTED')).toContainText('1,000.00 元')
  await expect(page.getByTestId('metric-CONTRACT_PAID')).toContainText('1,000.00 元')
  await expect(page.getByTestId('metric-BUDGET_PROJECT_PAID')).toContainText('600.00 元')
  await expect(page.getByTestId('metric-INCIDENT_ESTIMATED_IMPACT')).toContainText('123.45 元')

  await page.getByTestId('metric-details-BUDGET_ANNUAL_EXPECTED').click()
  let detail = page.getByTestId('metric-detail-drawer')
  await expect(detail).toContainText(projectName)
  await expect(detail).toContainText('1,000.00')
  await detail.getByRole('button', { name: '关闭指标明细' }).click()

  await page.locator('[data-testid^="category-bar-"]').first().click()
  detail = page.getByTestId('metric-detail-drawer')
  await expect(detail).toContainText(projectName)
  await detail.getByRole('button', { name: '关闭指标明细' }).click()

  await page.getByTestId('line-point-2026-05').click()
  detail = page.getByTestId('metric-detail-drawer')
  await expect(detail).toContainText(contractName)
  await expect(detail).toContainText('1,000.00')
  await detail.getByRole('button', { name: '关闭指标明细' }).click()
  await page.screenshot({ path: `${evidenceDir}/06-leader-overview-five-year.png`, fullPage: true })

  await page.getByTestId('incident-navigation').click()
  const incidentRow = page.getByRole('row').filter({ hasText: incidentTitle })
  await expect(incidentRow).toContainText('已解决')
  await incidentRow.getByTestId('incident-view').click()
  await expect(page.getByTestId('incident-detail')).toContainText('核对完成，经营影响已消除。')
  await expect(page.getByTestId('incident-save')).toHaveCount(0)
  await page.screenshot({ path: `${evidenceDir}/07-leader-incident-read-only.png`, fullPage: true })
}

test('Goal 10 空业务库经理到领导全页面链路', async ({ browser, page }) => {
  test.setTimeout(240_000)
  await mkdir(evidenceDir, { recursive: true })
  await loginAndGrantEdit(page, managerUser, managerPassword)
  await ensureYear(page, 2025)
  await page.screenshot({ path: `${evidenceDir}/00-manager-years.png`, fullPage: true })
  await createPaidContract(page)
  await createBudgetAndAllocate(page)
  await createAndResolveIncident(page)

  const leaderContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  try {
    await verifyLeader(await leaderContext.newPage())
  } finally {
    await leaderContext.close()
  }
})

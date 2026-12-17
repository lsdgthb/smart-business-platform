import { expect, test, type Browser, type Page } from '@playwright/test'

import { CROSS_YEAR_CONTRACT_NUMBER, ACTIVE_CONTRACT_NUMBER } from './fixtures.mjs'
import { loginAndGrantEdit } from './session'

const budgetUser = process.env.E2E_BUDGET_USERNAME!
const budgetPassword = process.env.E2E_BUDGET_PASSWORD!
const evidenceDir = process.env.E2E_EVIDENCE_DIR

async function editMoney(page: Page, rowId: string, field: string, yuan: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.click()
  await cell.evaluate((element, value) => {
    const clipboard = new DataTransfer()
    clipboard.setData('text/plain', value)
    element.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: clipboard }))
  }, yuan)
  await expect(cell).toContainText(Number(yuan).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }))
}

async function pasteIntoCell(page: Page, rowId: string, field: string, text: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.click()
  await cell.evaluate((element, value) => {
    const clipboard = new DataTransfer()
    clipboard.setData('text/plain', value)
    element.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: clipboard }))
  }, text)
}

async function editMoneyWithF2(page: Page, rowId: string, field: string, yuan: string): Promise<void> {
  const cell = await visibleCell(page, rowId, field)
  await cell.click()
  await page.keyboard.press('F2')
  const input = page.locator('.merged-cell-editor input')
  await expect(input).toBeVisible()
  await input.fill(yuan)
  await input.press('Enter')
  await expect(input).toBeHidden()
  await expect(cell).toContainText(Number(yuan).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }))
}

async function openBudgetSheet(page: Page): Promise<void> {
  await loginAndGrantEdit(page, budgetUser, budgetPassword)
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
}

async function openProject(page: Page, projectName: string): Promise<void> {
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(projectName)
  await expect(page.locator('.ag-cell[col-id="projectName"]').filter({ hasText: projectName }).first()).toBeVisible()
}

async function scrollGrid(page: Page, fraction: number): Promise<void> {
  await page.waitForTimeout(100)
  for (const selector of ['.ag-body-horizontal-scroll-viewport', '.ag-center-cols-viewport']) {
    const viewport = page.locator(selector).first()
    await viewport.evaluate((element, ratio) => {
      element.scrollLeft = Math.round((element.scrollWidth - element.clientWidth) * ratio)
      element.dispatchEvent(new Event('scroll', { bubbles: true }))
    }, fraction)
  }
  await page.waitForTimeout(100)
}

async function visibleCell(page: Page, rowId: string, field: string) {
  const cell = page.locator(`.ag-row[row-id="${rowId}"] .ag-cell[col-id="${field}"]`).first()
  for (let index = 0; index <= 12; index += 1) {
    await scrollGrid(page, index / 12)
    if (await cell.isVisible().catch(() => false)) return cell
  }
  throw new Error(`无法在整表中定位字段 ${field}`)
}

async function captureConflict(
  browser: Browser,
  firstPage: Page,
  projectName: string,
  detailRowId: string,
  contractNumber: string,
): Promise<void> {
  const secondContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const secondPage = await secondContext.newPage()
  try {
    await openBudgetSheet(secondPage)
    await openProject(secondPage, projectName)
    await scrollGrid(secondPage, 0.62)
    const secondContractCell = secondPage.locator('.ag-cell[col-id="contractNumber"]').filter({ hasText: contractNumber }).first()
    await expect(secondContractCell).toBeVisible()
    const secondRowId = (await secondContractCell.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id'))!

    await scrollGrid(firstPage, 0.82)
    await scrollGrid(secondPage, 0.82)
    await editMoneyWithF2(firstPage, detailRowId, 'paymentAmountCents', '260000.00')
    await editMoneyWithF2(secondPage, secondRowId, 'paymentAmountCents', '270000.00')
    await firstPage.getByTestId('sheet-save').click()
    await expect(firstPage.getByTestId('sheet-dirty')).toContainText('已保存')
    await secondPage.getByTestId('sheet-save').click()

    const drawer = secondPage.getByTestId('conflict-drawer')
    await expect(drawer).toBeVisible()
    await expect(drawer).toContainText(contractNumber)
    await expect(drawer).toContainText('260,000.00 元')
    await expect(drawer).toContainText('270,000.00 元')
    if (evidenceDir) await secondPage.screenshot({ path: `${evidenceDir}/two-browser-conflict.png` })
  } finally {
    await secondContext.close()
  }
}

async function addContract(page: Page, triggerRowId: string, contractNumber: string): Promise<string> {
  await scrollGrid(page, 0.62)
  await page.locator(`.ag-row[row-id="${triggerRowId}"]`).getByTestId('budget-add-contract').click()
  const picker = page.getByRole('dialog', { name: '关联合同' })
  await expect(picker).toBeVisible()
  await picker.getByRole('searchbox').fill(contractNumber)
  const option = picker.getByTestId('budget-contract-option').filter({ hasText: contractNumber })
  await expect(option).toBeVisible()
  if (evidenceDir && contractNumber === CROSS_YEAR_CONTRACT_NUMBER) {
    await page.screenshot({ path: `${evidenceDir}/cross-year-contract-picker.png` })
  }
  await option.click()
  await expect(picker).toBeHidden()
  const contractCells = page.locator('.ag-cell[col-id="contractNumber"]').filter({ hasText: contractNumber })
  await expect(contractCells.first()).toBeVisible()
  for (let index = 0; index < await contractCells.count(); index += 1) {
    const cell = contractCells.nth(index)
    const rowId = await cell.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id')
    if (rowId?.startsWith('draft-detail-')) {
      await expect(cell).toContainText(contractNumber)
      return rowId
    }
  }
  throw new Error(`未找到刚新增的合同明细 ${contractNumber}`)
}

test.describe('Goal 05 年度预算整表', () => {
  test.use({ viewport: { width: 1440, height: 900 } })

  test('从固定分类新建项目、跨年关联合同并保存公式回读', async ({ browser, page }) => {
    test.setTimeout(120_000)
    await openBudgetSheet(page)

    const emptyYear = page.getByRole('button', { name: '2027年', exact: true })
    await emptyYear.click()
    await expect(emptyYear).toHaveAttribute('aria-current', 'true')
    await expect(page.locator('.sheet-stats div').filter({ hasText: '项目' }).first()).toContainText('0')
    if (evidenceDir) await page.screenshot({ path: `${evidenceDir}/empty-category-tree.png` })
    const workingYear = page.getByRole('button', { name: '2026年', exact: true })
    await workingYear.click()
    await expect(workingYear).toHaveAttribute('aria-current', 'true')

    await page.getByTestId('budget-add-project').first().click()
    const create = page.getByRole('dialog', { name: '新增预算项目' })
    const projectName = `Goal05 预算项目 ${Date.now()}`
    await create.getByTestId('budget-project-name').fill(projectName)
    await create.getByTestId('budget-project-start').fill('2026-01-01')
    await create.getByTestId('budget-project-acceptance').fill('2026-12-31')
    const ownership = create.getByTestId('budget-project-ownership')
    if (await ownership.count()) await ownership.selectOption({ index: 1 })
    await create.getByRole('button', { name: '添加到整表' }).click()
    await expect(create).toBeHidden()

    const projectCell = page.locator('.ag-cell[col-id="projectName"]').filter({ hasText: projectName }).first()
    await expect(projectCell).toBeVisible()
    const projectRowId = (await projectCell.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id'))!

    if (evidenceDir) await page.screenshot({ path: `${evidenceDir}/new-budget-project.png` })

    const firstDetailRowId = await addContract(page, projectRowId, CROSS_YEAR_CONTRACT_NUMBER)
    const secondDetailRowId = await addContract(page, firstDetailRowId, ACTIVE_CONTRACT_NUMBER)

    const firstRowIndex = Number(await page.locator(`.ag-row[row-id="${firstDetailRowId}"]`).first().getAttribute('row-index'))
    const secondRowIndex = Number(await page.locator(`.ag-row[row-id="${secondDetailRowId}"]`).first().getAttribute('row-index'))
    const [upperDetailRowId, lowerDetailRowId] = firstRowIndex < secondRowIndex
      ? [firstDetailRowId, secondDetailRowId]
      : [secondDetailRowId, firstDetailRowId]
    await pasteIntoCell(page, upperDetailRowId, 'paymentStatusCode', '已计提\t2026-06-01\n已支付\t2026-05-01')
    await expect(await visibleCell(page, upperDetailRowId, 'paymentDate')).toContainText('2026-06-01')
    await expect(await visibleCell(page, lowerDetailRowId, 'paymentDate')).toContainText('2026-05-01')
    await editMoneyWithF2(page, firstDetailRowId, 'paymentAmountCents', '250000.00')
    await editMoney(page, firstDetailRowId, 'writeOffAmountCents', '5000.00')
    await editMoney(page, secondDetailRowId, 'paymentAmountCents', '180000.00')

    const formulaCell = await visibleCell(page, firstDetailRowId, 'includedInAnnualBudgetCents')
    const formulaBefore = await formulaCell.textContent()
    await pasteIntoCell(page, firstDetailRowId, 'includedInAnnualBudgetCents', '1.00')
    const pasteDrawer = page.getByTestId('paste-validation-drawer')
    await expect(pasteDrawer).toContainText('纳入当年预算金额为只读字段')
    await expect(formulaCell).toHaveText(formulaBefore ?? '')
    await pasteDrawer.getByRole('button', { name: '关闭粘贴错误' }).click()

    await expect(page.getByTestId('sheet-dirty')).toContainText('未保存')
    await page.getByTestId('sheet-save').click()
    await expect(page.getByTestId('sheet-dirty')).toContainText('已保存')

    await page.reload()
    await expect(page.getByTestId('budget-sheet')).toBeVisible()
    await openProject(page, projectName)
    const reloadedProject = page.locator('.ag-cell[col-id="projectName"]').filter({ hasText: projectName }).first()
    await expect(reloadedProject).toBeVisible()
    const reloadedTopRowId = (await reloadedProject.locator('xpath=ancestor::*[@role="row"][1]').getAttribute('row-id'))!
    const summary = page.getByTestId('budget-formula-summary')
    await expect(summary).toContainText('430,000.00 元')
    await expect(summary).toContainText('245,000.00 元')
    await expect(summary).toContainText('180,000.00 元')

    if (evidenceDir) {
      await page.getByRole('searchbox', { name: '搜索当前整表' }).clear()
      await scrollGrid(page, 0)
      await page.screenshot({ path: `${evidenceDir}/implementation-budget-1440x900.png` })
      await openProject(page, projectName)
      await scrollGrid(page, 1)
      await expect(page.locator('.ag-cell[col-id="writeOffAmountCents"]').filter({ hasText: '5,000.00' }).first()).toBeVisible()
      await expect(page.locator('.ag-cell[col-id="projectName"]').filter({ hasText: projectName }).first()).toBeVisible()
      await page.screenshot({ path: `${evidenceDir}/writeoff-tail-and-frozen-columns.png` })
      await page.setViewportSize({ width: 980, height: 720 })
      await expect(page.getByTestId('budget-sheet')).toBeVisible()
      await page.screenshot({ path: `${evidenceDir}/narrow-screen.png` })
      await page.setViewportSize({ width: 1440, height: 900 })
    }

    await openProject(page, projectName)
    await captureConflict(browser, page, projectName, reloadedTopRowId, ACTIVE_CONTRACT_NUMBER)
  })

  test('V21 原型同尺寸预算基线', async ({ page }) => {
    test.skip(!evidenceDir, 'Only needed during evidence capture')
    await page.goto('file:///source/doc/%E6%95%B0%E6%8D%AE%E5%BD%95%E5%85%A5%E5%8E%9F%E5%9E%8B.html')
    await expect(page.locator('#title')).toHaveText('预算填报表')
    await page.screenshot({ path: `${evidenceDir}/prototype-v21-budget-1440x900.png` })
  })
})

import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

import {
  ACTIVE_CONTRACT_NUMBER,
  BUDGET_PERSISTED_NAME,
  DETAIL_BUDGET_PROJECT_ID,
  detailProjectNameCellSelector,
} from './fixtures.mjs'
import { login, loginAndGrantEdit } from './session'

const budgetUser = process.env.E2E_BUDGET_USERNAME!
const budgetPassword = process.env.E2E_BUDGET_PASSWORD!
const contractUser = process.env.E2E_CONTRACT_USERNAME!
const contractPassword = process.env.E2E_CONTRACT_PASSWORD!

test('enables editing through the UI, saves a provisioned budget fixture, and retains it after refresh', async ({ page }) => {
  const persistedName = `${BUDGET_PERSISTED_NAME} ${Date.now()}`
  await login(page, budgetUser, budgetPassword)
  await page.getByTestId('edit-grant-open').click()
  await expect(page.getByTestId('edit-grant-dialog')).toBeVisible()
  await page.getByTestId('edit-grant-password').fill(budgetPassword)
  await page.getByTestId('edit-grant-submit').click()
  await expect(page.getByTestId('edit-grant-dialog')).toBeHidden()
  await expect(page.getByTestId('edit-grant-open')).toHaveText('续期编辑')
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  const cell = page.locator(detailProjectNameCellSelector)
  await cell.focus()
  await page.keyboard.press('F2')
  await page.locator('.ag-cell-inline-editing input, .ag-popup-editor input').first().fill(persistedName)
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('sheet-dirty')).toContainText('未保存')
  await page.getByTestId('sheet-save').click()
  await expect(page.getByTestId('sheet-dirty')).toContainText('已保存')
  await page.reload()
  await expect(page.getByTestId('budget-sheet')).toContainText(persistedName)
})

test('edits a provisioned budget cell with the keyboard and keeps the budget page accessible', async ({ page }) => {
  await loginAndGrantEdit(page, budgetUser, budgetPassword)
  await page.getByTestId('budget-sheet-navigation').click()
  const cell = page.locator(detailProjectNameCellSelector)
  await cell.focus()
  await page.keyboard.press('F2')
  await expect(page.locator('.ag-cell-inline-editing input, .ag-popup-editor input').first()).toBeVisible()

  const results = await new AxeBuilder({ page }).analyze()
  expect(results.violations.filter((violation) => ['critical', 'serious'].includes(violation.impact ?? ''))).toEqual([])
})

test('shows an active same-year contract selector and historical data after its dictionary item is inactive', async ({ page, browser }) => {
  await loginAndGrantEdit(page, budgetUser, budgetPassword)
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  for (const selector of ['.ag-body-horizontal-scroll-viewport', '.ag-center-cols-viewport']) {
    await page.locator(selector).first().evaluate((element) => {
      element.scrollLeft = Math.round((element.scrollWidth - element.clientWidth) * 0.62)
      element.dispatchEvent(new Event('scroll', { bubbles: true }))
    })
  }
  await page.locator(`.ag-row[row-id="project:${DETAIL_BUDGET_PROJECT_ID}"]`).getByTestId('budget-add-contract').click()
  const picker = page.getByRole('dialog', { name: '关联合同' })
  await picker.getByRole('searchbox').fill(ACTIVE_CONTRACT_NUMBER)
  await expect(picker.getByTestId('budget-contract-option')).toContainText(ACTIVE_CONTRACT_NUMBER)
  await expect(picker.getByTestId('budget-contract-option')).toContainText('验收历史合同')
  await picker.getByRole('button', { name: '关闭合同选择' }).click()

  const contractContext = await browser.newContext()
  const contractPage = await contractContext.newPage()
  try {
    await login(contractPage, contractUser, contractPassword)
    await contractPage.getByTestId('contract-sheet-navigation').click()
    await expect(contractPage.getByTestId('contract-sheet')).toBeVisible()
    await contractPage.getByRole('searchbox', { name: '搜索当前整表' }).fill(ACTIVE_CONTRACT_NUMBER)
    await expect(contractPage.locator('.ag-cell[col-id="contractNumber"]')).toHaveText(ACTIVE_CONTRACT_NUMBER)
    await expect(contractPage.locator('.ag-cell[col-id="name"]')).toHaveText('验收历史合同')
  } finally {
    await contractContext.close()
  }
})

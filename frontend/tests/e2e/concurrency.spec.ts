import { expect, test, type Page } from '@playwright/test'

import { CONCURRENCY_FIRST_NAME, CONCURRENCY_SECOND_NAME, detailProjectNameCellSelector } from './fixtures.mjs'
import { loginAndGrantEdit } from './session'

const username = process.env.E2E_CONCURRENCY_USERNAME!
const password = process.env.E2E_CONCURRENCY_PASSWORD!

async function loginAndOpenBudget(page: Page): Promise<void> {
  await loginAndGrantEdit(page, username, password)
  await page.getByTestId('budget-sheet-navigation').click()
  await expect(page.getByTestId('budget-sheet')).toBeVisible()
  await expect(page.locator(detailProjectNameCellSelector)).toBeVisible()
}

async function replaceCellWithKeyboard(page: Page, value: string): Promise<void> {
  const cell = page.locator(detailProjectNameCellSelector)
  await cell.focus()
  await page.keyboard.press('F2')
  const input = page.locator('.ag-cell-inline-editing input, .ag-popup-editor input').first()
  await input.fill(value)
  await page.keyboard.press('Enter')
}

test('preserves the second browser draft after an optimistic-lock conflict', async ({ browser }) => {
  const firstContext = await browser.newContext()
  const secondContext = await browser.newContext()
  const firstPage = await firstContext.newPage()
  const secondPage = await secondContext.newPage()

  try {
    await Promise.all([
      loginAndOpenBudget(firstPage),
      loginAndOpenBudget(secondPage),
    ])

    await replaceCellWithKeyboard(firstPage, CONCURRENCY_FIRST_NAME)
    const firstSave = firstPage.waitForResponse((response) =>
      response.request().method() === 'POST'
        && response.url().includes('/projects/detail-batch-save'))
    await firstPage.getByTestId('sheet-save').click()
    expect((await firstSave).status()).toBe(200)
    await expect(firstPage.getByTestId('sheet-dirty')).toContainText('已保存')

    await replaceCellWithKeyboard(secondPage, CONCURRENCY_SECOND_NAME)
    const secondSave = secondPage.waitForResponse((response) =>
      response.request().method() === 'POST'
        && response.url().includes('/projects/detail-batch-save'))
    await secondPage.getByTestId('sheet-save').click()
    expect((await secondSave).status()).toBe(409)
    await expect(secondPage.getByTestId('conflict-drawer')).toBeVisible()
    await expect(secondPage.getByTestId('sheet-dirty')).toContainText('未保存')
    await expect(secondPage.getByTestId('conflict-drawer')).toContainText(CONCURRENCY_SECOND_NAME)
  } finally {
    await Promise.all([firstContext.close(), secondContext.close()])
  }
})

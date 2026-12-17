import { expect, test } from '@playwright/test'
import { readFile } from 'node:fs/promises'

import {
  ALLOWED_BUDGET_NAME,
  ALLOWED_DETAIL_BUDGET_NAME,
  OUTSIDE_SCOPE_BUDGET_NAME,
  OUTSIDE_SCOPE_DETAIL_BUDGET_NAME,
} from './fixtures.mjs'
import { login } from './session'
import { xlsxXmlPayloads } from './xlsx'

const username = process.env.E2E_RESTRICTED_USERNAME!
const password = process.env.E2E_RESTRICTED_PASSWORD!

test('exports only the provisioned restricted data scope', async ({ page }) => {
  await login(page, username, password)

  await page.getByRole('button', { name: '预算填报', exact: true }).click()
  await page.getByTestId('budget-sheet').waitFor()
  await page.getByTestId('budget-year').getByRole('button', { name: '2026年', exact: true }).click()
  await expect(page.getByTestId('business-sheet')).toContainText(ALLOWED_BUDGET_NAME)
  await expect(page.getByTestId('business-sheet')).not.toContainText(OUTSIDE_SCOPE_BUDGET_NAME)

  const businessDownloadReady = page.waitForEvent('download')
  await page.getByRole('link', { name: '导出业务整表', exact: true }).click()
  const businessDownload = await businessDownloadReady
  expect(businessDownload.suggestedFilename()).toMatch(/\.xlsx$/)
  const businessPath = await businessDownload.path()
  expect(businessPath).not.toBeNull()
  const businessXml = xlsxXmlPayloads(await readFile(businessPath!)).join('\n')
  expect(businessXml).toContain(ALLOWED_BUDGET_NAME)
  expect(businessXml).not.toContain(OUTSIDE_SCOPE_BUDGET_NAME)

  const controlledDownloadReady = page.waitForEvent('download')
  await page.getByRole('link', { name: '导出可回导工作簿', exact: true }).click()
  const controlledDownload = await controlledDownloadReady
  expect(controlledDownload.suggestedFilename()).toMatch(/\.xlsx$/)
  const controlledPath = await controlledDownload.path()
  expect(controlledPath).not.toBeNull()
  const controlledXml = xlsxXmlPayloads(await readFile(controlledPath!)).join('\n')
  expect(controlledXml).toContain(ALLOWED_DETAIL_BUDGET_NAME)
  expect(controlledXml).not.toContain(OUTSIDE_SCOPE_DETAIL_BUDGET_NAME)
})

test('does not present administrative write navigation to a restricted user', async ({ page }) => {
  await login(page, username, password)

  await expect(page.getByTestId('year-management-navigation')).toHaveCount(0)
  await expect(page.getByTestId('dictionary-management-navigation')).toHaveCount(0)
})

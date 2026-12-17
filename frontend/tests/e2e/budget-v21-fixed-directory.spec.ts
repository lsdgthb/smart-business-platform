import { mkdir } from 'node:fs/promises'
import { resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

import { expect, test } from '@playwright/test'

import { login } from './session'

const evidenceDir = resolve(process.cwd(), '../output/playwright/budget-v21-fixed-directory')
const username = process.env.GOAL10_ADMIN_USERNAME ?? 'goal10.admin'
const password = process.env.GOAL10_ADMIN_PASSWORD ?? ''

test.use({ viewport: { width: 1440, height: 900 } })
test.skip(!password, '需要通过 GOAL10_ADMIN_PASSWORD 注入隔离验收密码')

test('V21 固定分类顺序、无历史分类且表格使用灰色网格线', async ({ page }) => {
  await login(page, username, password)
  await expect(page.getByTestId('budget-sheet')).toBeVisible()

  const firstProject = page.locator('.ag-cell[col-id="projectName"]', {
    hasText: 'Goal 10 空库验收预算项目',
  }).first()
  const zeroProject = page.locator('.ag-cell[col-id="projectName"]', {
    hasText: 'Goal 10.1 真实零金额项目',
  }).first()
  const oneTwo = page.locator('.ag-cell[col-id="secondaryCategoryCode"]', {
    hasText: '1.2-信息安全运维',
  }).first()

  await expect(firstProject).toBeVisible()
  await expect(zeroProject).toBeVisible()
  await expect(oneTwo).toBeVisible()
  await expect(firstProject.locator('xpath=ancestor::*[@role="row"][1]')).toHaveAttribute('row-index', '0')
  await expect(zeroProject.locator('xpath=ancestor::*[@role="row"][1]')).toHaveAttribute('row-index', '1')
  await expect(oneTwo.locator('xpath=ancestor::*[@role="row"][1]')).toHaveAttribute('row-index', '2')
  await expect(page.locator('body')).not.toContainText(/历史分类|历史一级分类|历史二级分类/)

  const sampledBorders = await page.locator('.ag-cell, .ag-header-cell').evaluateAll((cells) => cells.slice(0, 12).map((cell) => {
    const style = getComputedStyle(cell)
    return { rightColor: style.borderRightColor, rightWidth: style.borderRightWidth }
  }))
  expect(sampledBorders).not.toHaveLength(0)
  expect(sampledBorders).toEqual(expect.arrayContaining([
    { rightColor: 'rgb(215, 223, 233)', rightWidth: '1px' },
  ]))

  await mkdir(evidenceDir, { recursive: true })
  await page.screenshot({ path: resolve(evidenceDir, 'budget-fixed-directory-1440x900.png') })

  const prototype = pathToFileURL(resolve(process.cwd(), '../doc/数据录入原型.html')).href
  await page.goto(prototype)
  await expect(page.locator('#title')).toHaveText('预算填报表')
  await page.screenshot({ path: resolve(evidenceDir, 'prototype-v21-budget-1440x900.png') })
})

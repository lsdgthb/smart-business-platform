import { expect, test, type Page } from '@playwright/test'

const companyUsername = process.env.GOAL07_COMPANY_USERNAME
const managerUsername = process.env.GOAL07_MANAGER_USERNAME
const password = process.env.GOAL07_ACCEPTANCE_PASSWORD
const evidenceDir = process.env.E2E_EVIDENCE_DIR
const stateBaseUrl = process.env.GOAL07_STATE_BASE_URL
const stateMode = process.env.GOAL07_STATE_MODE

async function loginAt(page: Page, baseUrl: string, username: string, suppliedPassword: string): Promise<void> {
  await page.goto(new URL('/', baseUrl).toString())
  await page.getByLabel('账号').fill(username)
  await page.getByLabel('密码').fill(suppliedPassword)
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page.getByTestId('app-shell')).toBeVisible()
  await page.goto(new URL('/overview', baseUrl).toString())
  await expect(page.getByTestId('overview-page')).toBeVisible()
}

async function screenshot(page: Page, name: string): Promise<void> {
  if (!evidenceDir) return
  await page.screenshot({ path: `${evidenceDir}/${name}`, fullPage: true })
}

test.describe('Goal 07 数据范围验收', () => {
  test.skip(!companyUsername || !managerUsername || !password, '需要 Goal 07 隔离验收账号')

  test('公司范围汇总并展示全部授权名称', async ({ page, baseURL }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await loginAt(page, baseURL!, companyUsername!, password!)

    const total = page.getByTestId('metric-CONTRACT_TOTAL')
    await expect(total).toContainText('1000 元')
    await total.getByRole('button', { name: '查看构成' }).click()

    const drawer = page.getByTestId('metric-detail-drawer')
    await expect(drawer).toContainText('可见合同')
    await expect(drawer).toContainText('隐藏合同')
    await screenshot(page, 'overview-company-scope.png')
  })

  test('有限经理范围不泄露范围外名称或金额', async ({ page, baseURL }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await loginAt(page, baseURL!, managerUsername!, password!)

    const total = page.getByTestId('metric-CONTRACT_TOTAL')
    await expect(total).toContainText('100 元')
    await total.getByRole('button', { name: '查看构成' }).click()

    const drawer = page.getByTestId('metric-detail-drawer')
    await expect(drawer).toContainText('可见合同')
    await expect(drawer).not.toContainText('隐藏合同')
    await expect(page.getByTestId('overview-page')).not.toContainText('隐藏预算')
    await expect(page.getByTestId('overview-page')).not.toContainText('隐藏异常')
    await screenshot(page, 'overview-manager-scope.png')
  })
})

test.describe('Goal 07 数据状态验收', () => {
  test.skip(!companyUsername || !password || !evidenceDir, '需要 Goal 07 隔离验收配置')

  test('单指标失败不影响其余经营指标', async ({ page, baseURL }) => {
    await page.route('**/api/v1/reporting/overview?year=*', async (route) => {
      const response = await route.fetch()
      const body = await response.json() as {
        year: number
        metrics: Array<{
          metricId: string
          dataState: string
          rows: unknown[]
          yearSeries: Array<{ year: number; amountCents: string | null; dataState: string }>
        }>
      }
      const failed = body.metrics.find((item) => item.metricId === 'INCIDENT_ESTIMATED_IMPACT')
      if (!failed) throw new Error('隔离响应缺少异常预计影响指标')
      failed.dataState = 'REQUEST_FAILED'
      failed.rows = []
      const selected = failed.yearSeries.find((point) => point.year === body.year)
      if (!selected) throw new Error('隔离响应缺少所选年度')
      selected.amountCents = null
      selected.dataState = 'REQUEST_FAILED'
      await route.fulfill({ response, json: body })
    })

    await page.setViewportSize({ width: 1440, height: 900 })
    await loginAt(page, baseURL!, companyUsername!, password!)
    await expect(page.getByTestId('metric-INCIDENT_ESTIMATED_IMPACT')).toContainText('暂时无法读取')
    await expect(page.getByTestId('metric-CONTRACT_TOTAL')).toContainText('1000 元')
    await expect(page.getByTestId('overview-page')).not.toContainText('REQUEST_FAILED')
    await screenshot(page, 'overview-partial-failure.png')
  })

  test('整页失败只显示中文业务提示', async ({ page, baseURL }) => {
    await page.route('**/api/v1/reporting/overview?year=*', async (route) => {
      await route.fulfill({
        status: 503,
        contentType: 'application/problem+json',
        body: JSON.stringify({ code: 'DATABASE_ACCESS_FAILED', detail: 'contract_execution_line unavailable' }),
      })
    })

    await page.setViewportSize({ width: 1440, height: 900 })
    await loginAt(page, baseURL!, companyUsername!, password!)
    const alert = page.getByRole('alert')
    await expect(alert).toHaveText('经营概览暂时无法读取，请稍后重试。')
    await expect(page.getByTestId('overview-page')).not.toContainText('DATABASE_ACCESS_FAILED')
    await expect(page.getByTestId('overview-page')).not.toContainText('contract_execution_line')
    await screenshot(page, 'overview-page-failure.png')
  })

  test('真实空库与真实零使用不同中文状态', async ({ page }) => {
    test.skip(!stateBaseUrl || !['empty', 'zero'].includes(stateMode ?? ''), '需要独立空库服务和状态模式')
    await page.setViewportSize({ width: 1440, height: 900 })
    await loginAt(page, stateBaseUrl!, companyUsername!, password!)

    if (stateMode === 'empty') {
      await expect(page.getByTestId('metric-CONTRACT_TOTAL')).toContainText('暂无业务数据')
      await expect(page.getByTestId('metric-INCIDENT_ESTIMATED_IMPACT')).toContainText('暂无业务数据')
      await screenshot(page, 'overview-empty-database.png')
      return
    }

    const incident = page.getByTestId('metric-INCIDENT_ESTIMATED_IMPACT')
    await expect(incident).toContainText('0 元')
    await expect(incident).toContainText('本年为零')
    await expect(page.getByTestId('metric-CONTRACT_TOTAL')).toContainText('暂无业务数据')
    await screenshot(page, 'overview-real-zero.png')
  })
})

import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

import { csrf, login } from './session'

const username = process.env.E2E_LEADER_USERNAME!
const password = process.env.E2E_LEADER_PASSWORD!

test.describe('session and navigation authorization', () => {
  test('logs in a view-only leader without exposing write or dictionary navigation', async ({ page }) => {
    await login(page, username, password)

    await expect(page.getByTestId('budget-sheet-navigation')).toBeVisible()
    await expect(page.getByTestId('management-navigation')).toHaveCount(0)
    await expect(page.getByTestId('dictionary-management-navigation')).toHaveCount(0)
  })

  test('keeps menu visibility separate from server-side authorization after satisfying CSRF', async ({ page }) => {
    await login(page, username, password)
    const token = await csrf(page)
    try {
      const response = await page.request.post('/api/v1/admin/fiscal-years', {
        headers: {
          'Content-Type': 'application/json',
          'Idempotency-Key': 'e2e-authz-check-2099',
          [token.headerName]: token.token,
        },
        data: { year: 2099 },
      })
      expect(response.status()).toBe(403)
      expect(response.headers()['content-type']).toContain('application/problem+json')
      expect(await response.json()).toMatchObject({ code: 'FORBIDDEN' })
    } finally {
      token.token = ''
    }

    const years = await page.request.get('/api/v1/fiscal-years')
    expect(years.ok()).toBeTruthy()
    expect((await years.json() as Array<{ year: number }>).some((year) => year.year === 2099)).toBe(false)
  })

  test('has no automatically detectable serious accessibility violations on the signed-in workbench', async ({ page }) => {
    await login(page, username, password)

    const results = await new AxeBuilder({ page }).analyze()
    expect(results.violations.filter((violation) => ['critical', 'serious'].includes(violation.impact ?? ''))).toEqual([])
  })
})

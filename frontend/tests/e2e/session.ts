import { expect, type Page } from '@playwright/test'

interface CsrfToken {
  token: string
  headerName: string
}

export async function login(page: Page, username: string, password: string): Promise<void> {
  await page.goto('/')
  await page.getByLabel('账号').fill(username)
  await page.getByLabel('密码').fill(password)
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page.getByTestId('app-shell')).toBeVisible()
}

/** Retrieves a CSRF token through the page's browser context, which retains the authenticated cookie session. */
export async function csrf(page: Page): Promise<CsrfToken> {
  const response = await page.request.get('/api/v1/auth/csrf')
  expect(response.ok()).toBeTruthy()
  const token = await response.json() as Partial<CsrfToken>
  expect(typeof token.token).toBe('string')
  expect(typeof token.headerName).toBe('string')
  return { token: token.token!, headerName: token.headerName! }
}

/** Reauthenticates the current server session; it does not mint or bypass an edit grant. */
export async function grantEdit(page: Page, password: string): Promise<void> {
  const token = await csrf(page)
  let submittedPassword = password
  try {
    const response = await page.request.post('/api/v1/auth/edit-grant', {
      headers: { 'Content-Type': 'application/json', [token.headerName]: token.token },
      data: { password: submittedPassword },
    })
    expect(response.ok()).toBeTruthy()
  } finally {
    submittedPassword = ''
    token.token = ''
  }
}

export async function loginAndGrantEdit(page: Page, username: string, password: string): Promise<void> {
  await login(page, username, password)
  await page.getByTestId('edit-grant-open').click()
  await page.getByTestId('edit-grant-password').fill(password)
  await page.getByTestId('edit-grant-submit').click()
  await expect(page.getByTestId('edit-grant-dialog')).toBeHidden()
  await expect(page.getByTestId('edit-grant-open')).toHaveText('续期编辑')
}

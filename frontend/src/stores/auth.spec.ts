import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'

import { useAuthStore, type CurrentUser } from './auth'

const currentUser: CurrentUser = {
  userId: '11111111-1111-1111-1111-111111111111',
  displayName: '预算编辑',
  roles: [],
  permissions: ['BUDGET_EDIT'],
  dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
  editGrantExpiresAt: null,
}

beforeEach(() => {
  setActivePinia(createPinia())
})

it('obtains CSRF before posting only the password and updates the in-memory grant expiry', async () => {
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({ expiresAt: '2026-12-10T00:30:00Z' })))
  vi.stubGlobal('fetch', fetch)
  const auth = useAuthStore()
  auth.currentUser = { ...currentUser }

  await auth.grantEdit('test-password')

  expect(fetch).toHaveBeenNthCalledWith(1, '/api/v1/auth/csrf', { credentials: 'same-origin' })
  expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/edit-grant', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': 'csrf-value' },
    body: JSON.stringify({ password: 'test-password' }),
  })
  expect(auth.currentUser?.editGrantExpiresAt).toBe('2026-12-10T00:30:00Z')
  expect(JSON.stringify(auth.$state)).not.toContain('test-password')
})

it('maps a rate limit response to a safe user message without storing the password', async () => {
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({ code: 'RATE_LIMITED' }), { status: 429 }))
  vi.stubGlobal('fetch', fetch)
  const auth = useAuthStore()
  auth.currentUser = { ...currentUser }

  await expect(auth.grantEdit('test-password')).rejects.toThrow('操作过于频繁，请稍后再试。')

  expect(JSON.stringify(auth.$state)).not.toContain('test-password')
})

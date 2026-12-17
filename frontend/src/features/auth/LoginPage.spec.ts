import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import LoginPage from './LoginPage.vue'

beforeEach(() => {
  setActivePinia(createPinia())
})

it('obtains CSRF immediately before cookie-session login and clears the password field', async () => {
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({
      userId: '11111111-1111-1111-1111-111111111111', displayName: 'Manager', roles: [], permissions: [],
      dataScope: { kind: 'NONE', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
    })))
  vi.stubGlobal('fetch', fetch)
  const wrapper = mount(LoginPage, { global: { plugins: [createPinia()] } })

  await wrapper.get('input[name="username"]').setValue('manager')
  await wrapper.get('input[name="password"]').setValue('secret')
  await wrapper.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(fetch).toHaveBeenNthCalledWith(1, '/api/v1/auth/csrf', { credentials: 'same-origin' })
  expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/login', expect.objectContaining({
    credentials: 'same-origin', headers: expect.objectContaining({ 'X-XSRF-TOKEN': 'csrf-value' }),
  }))
  expect((wrapper.get('input[name="password"]').element as HTMLInputElement).value).toBe('')
})

import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import AppLayout from './AppLayout.vue'
import { createApplicationRouter } from './router'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  vi.unstubAllGlobals()
  pinia = createPinia()
  setActivePinia(pinia)
  window.history.replaceState({}, '', '/')
})

it('logs out from the account entry and clears the current session', async () => {
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111',
    displayName: '管理员',
    roles: ['PLATFORM_ADMIN'],
    permissions: ['IAM_ADMIN'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'logout-csrf', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
  vi.stubGlobal('fetch', fetch)
  const router = createApplicationRouter()
  const wrapper = mount(AppLayout, { props: { router }, global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="session-logout"]').trigger('click')
  await flushPromises()

  expect(fetch).toHaveBeenNthCalledWith(1, '/api/v1/auth/csrf', { credentials: 'same-origin' })
  expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/logout', expect.objectContaining({
    method: 'POST', credentials: 'same-origin', headers: { 'X-XSRF-TOKEN': 'logout-csrf' },
  }))
  expect(useAuthStore().currentUser).toBeNull()
  router.destroy()
})

it('groups permitted administrative destinations under management navigation', async () => {
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111',
    displayName: '管理员',
    roles: ['PLATFORM_ADMIN'],
    permissions: ['YEAR_MANAGE', 'DICTIONARY_MANAGE', 'IAM_ADMIN'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  const router = createApplicationRouter()
  const wrapper = mount(AppLayout, { props: { router }, global: { plugins: [pinia] } })

  expect(wrapper.get('[data-testid="management-navigation"]').text()).toContain('管理')
  await wrapper.get('[data-testid="year-management-navigation"]').trigger('click')

  expect(router.currentRoute.value.id).toBe('years')
  router.destroy()
})

it('shows the edit authorization entry only to users with a writing or management permission', () => {
  useAuthStore().currentUser = {
    userId: '22222222-2222-2222-2222-222222222222',
    displayName: '只读用户',
    roles: [],
    permissions: ['BUDGET_VIEW'],
    dataScope: { kind: 'NONE', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  const router = createApplicationRouter()
  const wrapper = mount(AppLayout, { props: { router }, global: { plugins: [pinia] } })

  expect(wrapper.find('[data-testid="edit-grant-open"]').exists()).toBe(false)
  router.destroy()
})

it('hides the complete management menu from an ordinary user with a retained legacy management permission', () => {
  useAuthStore().currentUser = {
    userId: '2f303030-3030-3030-3030-303030303030',
    displayName: '历史普通用户',
    roles: ['PLATFORM_USER'],
    permissions: ['BUDGET_VIEW', 'YEAR_MANAGE'],
    dataScope: { kind: 'DEPARTMENT', departmentIds: ['department-a'], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  const router = createApplicationRouter()
  const wrapper = mount(AppLayout, { props: { router }, global: { plugins: [pinia] } })

  expect(wrapper.find('[data-testid="management-navigation"]').exists()).toBe(false)
  router.destroy()
})

it('opens the edit authorization dialog and closes it after a successful grant', async () => {
  useAuthStore().currentUser = {
    userId: '33333333-3333-3333-3333-333333333333',
    displayName: '预算编辑',
    roles: [],
    permissions: ['BUDGET_EDIT'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  vi.stubGlobal('fetch', vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({ expiresAt: new Date(Date.now() + 60_000).toISOString() }))))
  const router = createApplicationRouter()
  const wrapper = mount(AppLayout, { props: { router }, global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="edit-grant-open"]').trigger('click')
  expect(wrapper.get('[data-testid="edit-grant-dialog"]')).toBeTruthy()
  await wrapper.get('[data-testid="edit-grant-password"]').setValue('test-password')
  await wrapper.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(wrapper.find('[data-testid="edit-grant-dialog"]').exists()).toBe(false)
  expect(wrapper.get('[data-testid="edit-grant-open"]').text()).toBe('续期编辑')
  router.destroy()
})

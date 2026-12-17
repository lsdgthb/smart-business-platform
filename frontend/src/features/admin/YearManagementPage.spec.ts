import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import type { Pinia } from 'pinia'

import YearManagementPage from './YearManagementPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
})

it('does not render year management controls without YEAR_MANAGE', () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Reader', roles: [], permissions: [],
    dataScope: { kind: 'NONE', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }

  const wrapper = mount(YearManagementPage, { global: { plugins: [pinia] } })

  expect(wrapper.find('[data-testid="year-management"]').exists()).toBe(false)
})

it('uses short-lived csrf data for a versioned close and renders structured blockers', async () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Manager', roles: [], permissions: ['YEAR_MANAGE'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: '2026-12-08T00:30:00Z',
  }
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify([{ year: 2027, status: 'OPEN', version: '4' }])))
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({
      code: 'FISCAL_YEAR_CLOSE_BLOCKED',
      closingIssues: [{ code: 'QUARTER_TOTAL_MISMATCH', message: '季度合计不一致。', reference: 'budget-project-42' }],
    }), { status: 409 }))
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(YearManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()
  await wrapper.get('[data-testid="close-2027"]').trigger('click')
  await flushPromises()

  expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/csrf', { credentials: 'same-origin' })
  expect(fetch).toHaveBeenNthCalledWith(3, '/api/v1/admin/fiscal-years/2027/close', expect.objectContaining({
    credentials: 'same-origin', headers: expect.objectContaining({
      'X-XSRF-TOKEN': 'csrf-value',
      'Idempotency-Key': expect.stringMatching(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/),
    }),
    body: JSON.stringify({ version: '4' }),
  }))
  expect(wrapper.get('[data-testid="year-management"]').text()).toContain('开放')
  expect(wrapper.get('[data-testid="closing-issues"]').text()).toContain('季度计划合计与本年度预计支出不一致')
  expect(wrapper.get('[data-testid="closing-issues"]').text()).not.toContain('QUARTER_TOTAL_MISMATCH')
  expect(wrapper.get('[data-testid="closing-issues"] a').attributes('href')).toBe('/budget?year=2027&projectId=budget-project-42&from=year-close')
  expect(wrapper.get('[data-testid="year-management"]').text()).not.toContain('版本')
})

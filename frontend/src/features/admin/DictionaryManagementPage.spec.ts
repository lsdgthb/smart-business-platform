import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import type { Pinia } from 'pinia'

import DictionaryManagementPage from './DictionaryManagementPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
})

it('does not render dictionary management controls without DICTIONARY_MANAGE', () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Reader', roles: [], permissions: [],
    dataScope: { kind: 'NONE', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }

  const wrapper = mount(DictionaryManagementPage, { global: { plugins: [pinia] } })

  expect(wrapper.find('[data-testid="dictionary-management"]').exists()).toBe(false)
})

it('uses short-lived csrf data to deactivate an optimistic-versioned item and explains historical display', async () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Manager', roles: [], permissions: ['DICTIONARY_MANAGE'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: '2026-12-08T00:30:00Z',
  }
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify([{
      typeCode: 'BUDGET_STOCK_STATUS', code: 'STOCK_EXISTING', labelRaw: '存量', parentCode: null,
      effectiveFromYear: 2026, effectiveToYear: null, active: true, sortOrder: 10, version: '2',
    }])))
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify({
      typeCode: 'BUDGET_STOCK_STATUS', code: 'STOCK_EXISTING', labelRaw: '存量', parentCode: null,
      effectiveFromYear: 2026, effectiveToYear: null, active: false, sortOrder: 10, version: '3',
    })))
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(DictionaryManagementPage, {
    props: { type: 'BUDGET_STOCK_STATUS' },
    global: { plugins: [pinia] },
  })
  await flushPromises()
  await wrapper.get('[data-testid="deactivate-STOCK_EXISTING"]').trigger('click')
  await flushPromises()

  expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/csrf', { credentials: 'same-origin' })
  expect(fetch).toHaveBeenNthCalledWith(3,
    '/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/STOCK_EXISTING/deactivate', expect.objectContaining({
      credentials: 'same-origin', headers: expect.objectContaining({
        'X-XSRF-TOKEN': 'csrf-value',
        'Idempotency-Key': expect.stringMatching(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/),
      }),
      body: JSON.stringify({ version: '2' }),
    }))
  expect(wrapper.get('[data-testid="history-note"]').text()).toContain('历史记录')
  expect(wrapper.get('[data-testid="item-STOCK_EXISTING"]').text()).toContain('已停用')
  expect(wrapper.get('[data-testid="dictionary-management"]').text()).not.toContain('STOCK_EXISTING')
  expect(wrapper.get('[data-testid="dictionary-management"]').text()).not.toContain('版本')
})

it('shows the fixed budget category directory without any write controls or technical identifiers', async () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Manager', roles: [], permissions: ['DICTIONARY_MANAGE'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify([{
    typeCode: 'BUDGET_CATEGORY', code: 'CAT_1_OPERATIONS', labelRaw: '1-运维费', parentCode: 'EXPENSE_OPERATING',
    effectiveFromYear: 2026, effectiveToYear: null, active: true, sortOrder: 10, version: '0',
  }, {
    typeCode: 'BUDGET_CATEGORY', code: 'EXPENSE_OPERATING', labelRaw: '费用性支出', parentCode: null,
    effectiveFromYear: 2026, effectiveToYear: null, active: true, sortOrder: 1, version: '0',
  }]))))

  const wrapper = mount(DictionaryManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()

  expect(wrapper.text()).toContain('预算固定分类目录')
  expect(wrapper.text()).toContain('系统固定，不能修改')
  expect(wrapper.text()).not.toContain('CAT_1_OPERATIONS')
  expect(wrapper.find('form').exists()).toBe(false)
  expect(wrapper.find('button').exists()).toBe(false)
})

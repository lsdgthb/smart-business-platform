import { createPinia, setActivePinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { beforeEach, expect, it } from 'vitest'
import type { Pinia } from 'pinia'

import ImportJobsPage from './ImportJobsPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
})

it('separates current re-import files from readable business exports with Chinese copy', () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Importer', roles: [], permissions: ['BUDGET_EDIT'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }

  const wrapper = mount(ImportJobsPage, { global: { plugins: [pinia] } })

  const page = wrapper.get('[data-testid="import-jobs-page"]')
  expect(page.text()).toContain('下载可回导模板')
  expect(page.text()).toContain('导出可回导工作簿')
  expect(page.text()).toContain('导出业务整表')
  expect(page.text()).toContain('年度预算（元）')
  expect(page.text()).not.toContain('下载 v2 模板')
  expect(page.get('a[href="/api/v1/business-exports/budget-years/2026"]').attributes('href')).toBe('/api/v1/business-exports/budget-years/2026')
  wrapper.unmount()
})

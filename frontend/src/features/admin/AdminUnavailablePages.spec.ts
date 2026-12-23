import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import AuditPage from './AuditPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111',
    displayName: '平台管理员',
    roles: ['PLATFORM_ADMIN'],
    permissions: ['IAM_ADMIN'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  vi.stubGlobal('fetch', vi.fn())
})

it('shows audit lookup as unavailable without inventing audit events', () => {
  const wrapper = mount(AuditPage, { global: { plugins: [pinia] } })

  expect(wrapper.get('[data-testid="audit-page-unavailable"]').text()).toContain('当前版本不可用')
  expect(globalThis.fetch).not.toHaveBeenCalled()
})

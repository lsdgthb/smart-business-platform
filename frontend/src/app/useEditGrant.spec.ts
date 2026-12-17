import { createPinia, setActivePinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick } from 'vue'
import { expect, it, vi } from 'vitest'

import { useAuthStore } from '@/stores/auth'
import { useEditGrant } from './useEditGrant'

it('returns to read-only at the session deadline and accepts a subsequent grant', async () => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-10T00:00:00Z'))
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.currentUser = {
    userId: 'manager', displayName: '经理', roles: [], permissions: ['BUDGET_EDIT'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: '2026-12-10T00:00:01Z',
  }
  const wrapper = mount(defineComponent({
    setup() {
      const { state } = useEditGrant()
      return () => h('p', state.value)
    },
  }), { global: { plugins: [pinia] } })

  try {
    expect(wrapper.text()).toBe('active')
    vi.advanceTimersByTime(1000)
    await nextTick()
    expect(wrapper.text()).toBe('expired')
    auth.currentUser.editGrantExpiresAt = '2026-12-10T00:01:00Z'
    await nextTick()
    expect(wrapper.text()).toBe('active')
  } finally {
    wrapper.unmount()
    vi.useRealTimers()
  }
})

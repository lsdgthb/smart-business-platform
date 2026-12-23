import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

import EditGrantAdminPage from './EditGrantAdminPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

const existingDeadline = '2099-12-31T12:00:00Z'
const policies = [
  { userId: 'u1', username: 'zhangsan', displayName: '张三', status: 'ACTIVE', hasCode: true, grantExpiresAt: existingDeadline, policyUpdatedAt: null },
  { userId: 'u2', username: 'lisi', displayName: '李四', status: 'ACTIVE', hasCode: false, grantExpiresAt: null, policyUpdatedAt: null },
]

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
}

let fetchMock: ReturnType<typeof vi.fn>
function stubFetch() {
  fetchMock = vi.fn((input: string, init?: RequestInit) => {
    const path = String(input)
    if (path.includes('/auth/csrf')) return Promise.resolve(jsonResponse({ token: 't', headerName: 'X-XSRF-TOKEN' }))
    if (path.includes('/edit-grant-policies')) return Promise.resolve(jsonResponse(policies))
    return Promise.resolve(jsonResponse({ ok: true }))
  })
  vi.stubGlobal('fetch', fetchMock)
}

const putBodies = () => fetchMock.mock.calls
  .filter(([, init]) => (init as RequestInit | undefined)?.method === 'PUT')
  .map(([, init]) => JSON.parse(String((init as RequestInit).body)))

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().currentUser = {
    userId: 'root', displayName: '管理员', roles: [], permissions: ['EDIT_GRANT_MANAGE'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: null,
  }
  stubFetch()
})

afterEach(() => vi.unstubAllGlobals())

it('backfills the existing deadline into the input', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  const input = wrapper.findAll('input[type="datetime-local"]')[0]
  expect((input.element as HTMLInputElement).value).not.toBe('')
  // 时区安全：回填值按本地时间解析后应与原始截止时刻一致。
  expect(new Date((input.element as HTMLInputElement).value).getTime()).toBe(new Date(existingDeadline).getTime())
})

it('saving an empty field does not clear the deadline', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  const input = wrapper.findAll('input[type="datetime-local"]')[0]
  await input.setValue('')
  const saveButtons = wrapper.findAll('button').filter((b) => b.text() === '保存截止时间')
  await saveButtons[0].trigger('click')
  await flushPromises()

  // 没有发出任何 PUT（尤其不得发送 grantExpiresAt: null）。
  expect(putBodies()).toHaveLength(0)
  expect(wrapper.text()).toContain('清除截止时间')
})

it('clearing requires confirmation and only then sends null', async () => {
  const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  const clearButton = wrapper.findAll('button').find((b) => b.text() === '清除截止时间')
  expect(clearButton).toBeTruthy()
  await clearButton!.trigger('click')
  await flushPromises()
  expect(putBodies()).toHaveLength(0) // 取消确认，不发送

  confirmSpy.mockReturnValue(true)
  await clearButton!.trigger('click')
  await flushPromises()
  expect(putBodies()).toEqual([{ grantExpiresAt: null }])
})

it('offers no clear button for a user without an existing deadline', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  // 只有张三（有截止时间）显示清除按钮，李四（无）不显示 → 共 1 个。
  expect(wrapper.findAll('button').filter((b) => b.text() === '清除截止时间')).toHaveLength(1)
})

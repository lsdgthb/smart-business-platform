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

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

let fetchMock: ReturnType<typeof vi.fn>
function stubFetch() {
  fetchMock = vi.fn((input: string, init?: RequestInit) => {
    const path = String(input)
    const method = init?.method
    if (path.includes('/auth/csrf')) return Promise.resolve(jsonResponse({ token: 't', headerName: 'X-XSRF-TOKEN' }))
    if (method === 'POST' && path.includes('/edit-grant-code')) return Promise.resolve(jsonResponse({ code: 'QW3RTY' }))
    if (method === 'DELETE' && path.includes('/edit-grant-code')) return Promise.resolve(jsonResponse({ ok: true }))
    if (method === 'PUT' && path.includes('/edit-grant-policy')) return Promise.resolve(jsonResponse({ ok: true }))
    return Promise.resolve(jsonResponse(policies))
  })
  vi.stubGlobal('fetch', fetchMock)
}

const calls = (method: string) => fetchMock.mock.calls.filter(([, init]) => (init as RequestInit | undefined)?.method === method)
const putBodies = () => calls('PUT').map(([, init]) => JSON.parse(String((init as RequestInit).body)))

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

it('keeps the operations column free of an inline deadline input and save button', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  expect(wrapper.findAll('input[type="datetime-local"]')).toHaveLength(0) // 列表里不再有行内时间框
  expect(wrapper.findAll('button').some((b) => b.text() === '保存截止时间')).toBe(false)
  expect(wrapper.text()).toContain('生成授权码')
})

it('opens a dialog that shows the generated code, a copy button and the prefilled deadline', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  const generate = wrapper.findAll('button').find((b) => b.text() === '重新生成授权码')
  await generate!.trigger('click')
  await flushPromises()

  const dialog = wrapper.get('[role="dialog"]')
  expect(dialog.get('[data-testid="generated-edit-grant-code"]').text()).toBe('QW3RTY')
  expect(dialog.find('[data-testid="copy-code"]').exists()).toBe(true)
  const deadline = dialog.get('input[type="datetime-local"]').element as HTMLInputElement
  expect(deadline.value).not.toBe('')
  expect(new Date(deadline.value).getTime()).toBe(new Date(existingDeadline).getTime())
})

it('submits the chosen deadline through a single confirm click', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.findAll('button').find((b) => b.text() === '生成授权码')!.trigger('click')
  await flushPromises()

  const deadlineInput = wrapper.get('[role="dialog"] input[type="datetime-local"]')
  await deadlineInput.setValue('') // 清空 → 表示不设置截止时间
  await wrapper.get('[data-testid="grant-dialog-confirm"]').trigger('click')
  await flushPromises()

  expect(putBodies()).toEqual([{ grantExpiresAt: null }])
  expect(wrapper.find('[role="dialog"]').exists()).toBe(false)
})

it('copies the code via the clipboard API', async () => {
  const writeText = vi.fn().mockResolvedValue(undefined)
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.findAll('button').find((b) => b.text() === '重新生成授权码')!.trigger('click')
  await flushPromises()
  await wrapper.get('[data-testid="copy-code"]').trigger('click')
  await flushPromises()

  expect(writeText).toHaveBeenCalledWith('QW3RTY')
  expect(wrapper.get('[data-testid="copy-code"]').text()).toBe('已复制')
})

it('clears an existing code from the operations column', async () => {
  const wrapper = mount(EditGrantAdminPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.findAll('button').find((b) => b.text() === '清除授权码')!.trigger('click')
  await flushPromises()

  expect(calls('DELETE').length).toBe(1)
})

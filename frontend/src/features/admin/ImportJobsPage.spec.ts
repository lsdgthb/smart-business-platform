import { createPinia, setActivePinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import type { Pinia } from 'pinia'

import ImportJobsPage from './ImportJobsPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia
const originalCrypto = Object.getOwnPropertyDescriptor(globalThis, 'crypto')

afterEach(() => {
  vi.unstubAllGlobals()
  if (originalCrypto) Object.defineProperty(globalThis, 'crypto', originalCrypto)
})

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

// 用 http://内网IP 访问时浏览器不暴露 crypto.randomUUID，确认写入不能因此崩掉。
it('在没有 crypto.randomUUID 的非安全上下文中仍能确认写入并复用幂等键', async () => {
  Object.defineProperty(globalThis, 'crypto', {
    configurable: true,
    value: { getRandomValues: (buffer: Uint8Array) => { for (let index = 0; index < buffer.length; index++) buffer[index] = (index * 37 + 11) % 256; return buffer } },
  })
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Importer', roles: [], permissions: ['BUDGET_EDIT'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }
  const job = { id: 'job-1', module: 'BUDGET', year: 2026, status: 'VALIDATED', rowCount: 1, validRowCount: 1, errorCount: 0, errorSummary: null }
  const response = (body: unknown) => ({ ok: true, json: async () => body }) as Response
  const fetch = vi.fn((path: string, _init?: RequestInit) => Promise.resolve(
    path === '/api/v1/auth/csrf'
      ? response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' })
      : response(job)))
  const idempotencyKeys = () => fetch.mock.calls
    .filter(([path]) => path === '/api/v1/import-jobs/job-1/confirm')
    .map(([, init]) => (init?.headers as Record<string, string>)['Idempotency-Key'])
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(ImportJobsPage, { global: { plugins: [pinia] } })
  const file = new File(['x'], 'budget.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
  const input = wrapper.get('input[type="file"]')
  vi.spyOn(input.element as HTMLInputElement, 'files', 'get').mockReturnValue([file] as unknown as FileList)
  await input.trigger('change')
  await wrapper.get('button:not([disabled])').trigger('click')
  await vi.waitFor(() => expect(wrapper.find('.task').exists()).toBe(true))

  await wrapper.get('.confirm').trigger('click')
  await vi.waitFor(() => expect(fetch).toHaveBeenCalledWith(
    '/api/v1/import-jobs/job-1/confirm',
    expect.objectContaining({ method: 'POST', headers: expect.objectContaining({ 'Idempotency-Key': expect.stringMatching(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/) }) }),
  ))
  const firstKey = idempotencyKeys().at(-1)
  await wrapper.get('.confirm').trigger('click')
  await vi.waitFor(() => expect(idempotencyKeys().length).toBe(2))
  expect(idempotencyKeys().at(-1)).toBe(firstKey)
  wrapper.unmount()
})

// 预检通过后换选文件却没重新上传：旧任务的确认/预检必须停用，避免误写旧文件，且确认区显示来源文件名。
it('disables confirm/validate and shows the source file when a new file is picked without re-upload', async () => {
  const auth = useAuthStore()
  auth.currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: 'Importer', roles: [], permissions: ['BUDGET_EDIT'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }
  const job = { id: 'job-1', module: 'BUDGET', year: 2026, status: 'VALIDATED', rowCount: 12, validRowCount: 12, errorCount: 0, errorSummary: null }
  const response = (body: unknown) => ({ ok: true, json: async () => body }) as Response
  const fetch = vi.fn((path: string, _init?: RequestInit) => Promise.resolve(
    path === '/api/v1/auth/csrf' ? response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }) : response(job)))
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(ImportJobsPage, { global: { plugins: [pinia] } })
  const input = wrapper.get('input[type="file"]')
  vi.spyOn(input.element as HTMLInputElement, 'files', 'get')
    .mockReturnValue([new File(['a'], 'A.xlsx')] as unknown as FileList)
  await input.trigger('change')
  await wrapper.get('button:not([disabled])').trigger('click')
  await vi.waitFor(() => expect(wrapper.find('.task').exists()).toBe(true))

  // 上传后确认区显示来源文件名，且确认按钮可用。
  expect(wrapper.get('[data-testid="task-file-name"]').text()).toBe('A.xlsx')
  const confirmButton = wrapper.get('[data-testid="confirm-button"]')
  expect((confirmButton.element as HTMLButtonElement).disabled).toBe(false)

  // 改选 B.xlsx 但不重新上传。
  vi.spyOn(input.element as HTMLInputElement, 'files', 'get')
    .mockReturnValue([new File(['b'], 'B.xlsx')] as unknown as FileList)
  await input.trigger('change')
  await wrapper.vm.$nextTick()

  expect((confirmButton.element as HTMLButtonElement).disabled).toBe(true)
  expect(wrapper.text()).toContain('已改选文件「B.xlsx」')
  expect(wrapper.get('[data-testid="task-file-name"]').text()).toBe('A.xlsx')

  // 即便强行触发点击，也不得向旧任务发起确认。
  await confirmButton.trigger('click')
  expect(fetch.mock.calls.some(([path]) => path === '/api/v1/import-jobs/job-1/confirm')).toBe(false)
  wrapper.unmount()
})

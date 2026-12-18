import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import BudgetContractSelectDialog from './BudgetContractSelectDialog.vue'

function jsonResponse(body: unknown, status: number): Response {
  return { ok: status < 400, status, json: async () => body } as unknown as Response
}
function page(items: unknown[], hasNext: boolean, nextCursor: string | null): Response {
  return jsonResponse({ items, page: { limit: 50, hasNext, nextCursor } }, 200)
}
function option(no: string, name: string) {
  return { id: no, year: 2026, contractNumber: no, name, active: true, version: '0' }
}

function stubFetch(handler: (url: string) => Response) {
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => handler(String(input))))
}

beforeEach(() => { vi.stubGlobal('AbortController', class { signal = {}; abort() {} }) })
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers() })

describe('BudgetContractSelectDialog', () => {
  it('打开即加载候选并显示已加载条数，选中后可确认', async () => {
    stubFetch(() => page([option('HT-2026-0001', '机房运维服务合同'), option('HT-2026-0002', '专线合同')], false, null))
    const wrapper = mount(BudgetContractSelectDialog, { props: { mode: 'add', editable: true } })
    await flushPromises()
    const options = wrapper.findAll('[data-testid="contract-select-option"]')
    expect(options).toHaveLength(2)
    expect(wrapper.text()).toContain('已加载 2 条')
    await options[0].trigger('click')
    await wrapper.get('[data-testid="contract-confirm"]').trigger('click')
    const emitted = wrapper.emitted('confirm')
    expect(emitted && emitted[0][0]).toMatchObject({ contractNumber: 'HT-2026-0001' })
  })

  it('搜索结果命中关键词会高亮', async () => {
    stubFetch(() => page([option('HT-2026-0005', '核心业务系统建设合同')], false, null))
    vi.useFakeTimers()
    const wrapper = mount(BudgetContractSelectDialog, {
      props: { mode: 'rebind', editable: true, current: { contractNumber: 'HT-old', name: '旧合同' } },
    })
    await vi.advanceTimersByTimeAsync(0)
    await flushPromises()
    await wrapper.get('input[type="search"]').setValue('系统')
    await vi.advanceTimersByTimeAsync(200)
    await flushPromises()
    const hits = wrapper.findAll('.hit').map((node) => node.text())
    expect(hits).toContain('系统')
  })

  it('支持上下键浏览并回车选中', async () => {
    stubFetch(() => page([option('HT-A', '甲'), option('HT-B', '乙')], false, null))
    const wrapper = mount(BudgetContractSelectDialog, { props: { mode: 'add', editable: true } })
    await flushPromises()
    const search = wrapper.get('input[type="search"]')
    await search.trigger('keydown', { key: 'ArrowDown' })
    await search.trigger('keydown', { key: 'Enter' })
    const picked = wrapper.get('[data-testid="contract-selected-number"]').element as HTMLInputElement
    expect(picked.value).toBe('HT-B')
  })

  it('滚动到底部自动加载下一页', async () => {
    let calls = 0
    stubFetch((url) => {
      calls += 1
      if (url.includes('cursor=')) return page([option('HT-2026-0051', '第二批')], false, null)
      return page([option('HT-2026-0001', '第一批')], true, 'CURSOR1')
    })
    const wrapper = mount(BudgetContractSelectDialog, { props: { mode: 'add', editable: true } })
    await flushPromises()
    expect(calls).toBe(1)
    const list = wrapper.get('#contract-select-list').element
    Object.defineProperty(list, 'scrollHeight', { value: 1000, configurable: true })
    Object.defineProperty(list, 'clientHeight', { value: 300, configurable: true })
    Object.defineProperty(list, 'scrollTop', { value: 700, configurable: true, writable: true })
    await wrapper.get('#contract-select-list').trigger('scroll')
    await flushPromises()
    expect(calls).toBe(2)
    expect(wrapper.text()).toContain('第二批')
  })
})

import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import BudgetContractPicker from './BudgetContractPicker.vue'

function response(body: unknown, status = 200): Response {
  return { ok: status >= 200 && status < 300, status, json: async () => body } as Response
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.restoreAllMocks()
})
afterEach(() => vi.useRealTimers())

describe('BudgetContractPicker', () => {
  it('按编号或名称服务端搜索，展示编号和名称并允许选择跨年合同', async () => {
    const fetch = vi.fn().mockResolvedValue(response({
      items: [{
        id: 'contract-2025', year: 2025, contractNumber: 'HT-2025-001',
        name: '历史维护合同', active: true, version: '3',
      }],
      page: { limit: 50, hasNext: false, nextCursor: null },
    }))
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(BudgetContractPicker, { props: { editable: true, budgetYear: 2026 } })

    await wrapper.get('input[type="search"]').setValue('维护 001')
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()

    expect(fetch).toHaveBeenCalledWith('/api/v1/contracts/options?search=%E7%BB%B4%E6%8A%A4+001&limit=50', expect.objectContaining({
      credentials: 'same-origin', signal: expect.any(AbortSignal),
    }))
    expect(wrapper.get('[data-testid="budget-contract-option"]').text()).toContain('HT-2025-001')
    expect(wrapper.get('[data-testid="budget-contract-option"]').text()).toContain('历史维护合同')
    expect(wrapper.get('[data-testid="budget-contract-option"]').text()).toContain('2025 年')
    await wrapper.get('[data-testid="budget-contract-option"]').trigger('click')

    expect(wrapper.emitted('select')).toEqual([[expect.objectContaining({ id: 'contract-2025', year: 2025 })]])
  })

  it('新区分无结果和请求失败，并在新搜索开始时中止旧请求', async () => {
    const signals: AbortSignal[] = []
    const fetch = vi.fn((_path: string, init: RequestInit) => {
      signals.push(init.signal!)
      return Promise.resolve(response({ items: [], page: { limit: 50, hasNext: false, nextCursor: null } }))
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(BudgetContractPicker, { props: { editable: true, budgetYear: 2026 } })
    const input = wrapper.get('input[type="search"]')

    await input.setValue('第一份')
    await vi.advanceTimersByTimeAsync(300)
    await input.setValue('第二份')
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()

    expect(signals[0].aborted).toBe(true)
    expect(wrapper.text()).toContain('没有找到可关联的合同')

    fetch.mockResolvedValueOnce(response({ code: 'FAILED' }, 500))
    await input.setValue('失败')
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('合同候选暂时无法读取')
  })
})

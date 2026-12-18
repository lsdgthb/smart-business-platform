import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

import DateRangeFilter from './DateRangeFilter.vue'

function params() {
  return { onFilterChanged: vi.fn(), colDef: { field: 'paymentDate' }, column: { getColId: () => 'paymentDate' } }
}
function node(value: string | null) { return { node: { data: { paymentDate: value } } } }

describe('DateRangeFilter', () => {
  it('空区间不激活且不过滤', () => {
    const wrapper = mount(DateRangeFilter, { props: { params: params() as never } })
    const api = wrapper.vm as unknown as { isFilterActive: () => boolean; doesFilterPass: (p: unknown) => boolean }
    expect(api.isFilterActive()).toBe(false)
    expect(api.doesFilterPass(node('2026-01-01'))).toBe(true)
  })

  it('开始/结束日期按闭区间过滤（含端点），排除空值', () => {
    const wrapper = mount(DateRangeFilter, { props: { params: params() as never } })
    const api = wrapper.vm as unknown as { doesFilterPass: (p: unknown) => boolean; setModel: (m: unknown) => void; isFilterActive: () => boolean; getModel: () => unknown }
    api.setModel({ from: '2026-01-05', to: '2026-01-10' })
    expect(api.isFilterActive()).toBe(true)
    expect(api.doesFilterPass(node('2026-01-05'))).toBe(true)
    expect(api.doesFilterPass(node('2026-01-10'))).toBe(true)
    expect(api.doesFilterPass(node('2026-01-04'))).toBe(false)
    expect(api.doesFilterPass(node('2026-01-11'))).toBe(false)
    expect(api.doesFilterPass(node(null))).toBe(false)
    expect(api.getModel()).toEqual({ from: '2026-01-05', to: '2026-01-10' })
  })

  it('仅开始日期也生效', () => {
    const wrapper = mount(DateRangeFilter, { props: { params: params() as never } })
    const api = wrapper.vm as unknown as { doesFilterPass: (p: unknown) => boolean; setModel: (m: unknown) => void }
    api.setModel({ from: '2026-03-01', to: '' })
    expect(api.doesFilterPass(node('2026-02-28'))).toBe(false)
    expect(api.doesFilterPass(node('2026-12-31'))).toBe(true)
  })

  it('选择日期触发 onFilterChanged，清除重置', async () => {
    const p = params()
    const wrapper = mount(DateRangeFilter, { props: { params: p as never } })
    await wrapper.get('[data-testid="date-filter-from"]').setValue('2026-05-01')
    await wrapper.get('[data-testid="date-filter-from"]').trigger('change')
    expect(p.onFilterChanged).toHaveBeenCalled()
    await wrapper.get('[data-testid="date-filter-reset"]').trigger('click')
    const api = wrapper.vm as unknown as { isFilterActive: () => boolean }
    expect(api.isFilterActive()).toBe(false)
  })
})

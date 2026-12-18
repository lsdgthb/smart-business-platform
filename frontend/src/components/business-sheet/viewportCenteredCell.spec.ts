import { describe, expect, it, vi } from 'vitest'

import { centerVisibleSpanningCellValues, visibleCenterOffset } from './viewportCenteredCell'

describe('visibleCenterOffset', () => {
  it('centres content in the currently visible portion of a tall merged cell', () => {
    expect(visibleCenterOffset({ top: 300, bottom: 2100 }, { top: 300, bottom: 900 }, 34)).toBe(283)
    expect(visibleCenterOffset({ top: -300, bottom: 1500 }, { top: 300, bottom: 900 }, 34)).toBe(883)
  })

  it('stays inside the merged cell when its lower edge enters the viewport', () => {
    expect(visibleCenterOffset({ top: -1500, bottom: 400 }, { top: 300, bottom: 900 }, 34)).toBe(1833)
    expect(visibleCenterOffset({ top: -1500, bottom: 250 }, { top: 300, bottom: 900 }, 34)).toBeNull()
  })
})

describe('centerVisibleSpanningCellValues', () => {
  it('writes the visible-centre offset to AG Grid spanning value wrappers', () => {
    const host = document.createElement('div')
    host.innerHTML = '<div class="ag-body-viewport"><div class="ag-spanned-cell"><span class="ag-cell-value">厂商</span></div></div>'
    const viewport = host.querySelector<HTMLElement>('.ag-body-viewport')!
    const cell = host.querySelector<HTMLElement>('.ag-spanned-cell')!
    const value = host.querySelector<HTMLElement>('.ag-cell-value')!
    vi.spyOn(viewport, 'getBoundingClientRect').mockReturnValue({ top: 300, bottom: 900 } as DOMRect)
    vi.spyOn(cell, 'getBoundingClientRect').mockReturnValue({ top: -300, bottom: 1500 } as DOMRect)
    Object.defineProperty(value, 'offsetHeight', { configurable: true, value: 34 })

    centerVisibleSpanningCellValues(host)

    expect(value.classList.contains('sheet-viewport-centered-content')).toBe(true)
    expect(value.style.getPropertyValue('--sheet-visible-center-offset')).toBe('883px')
  })

  it('moves a plain value with padding instead of translating the spanning cell border', () => {
    const host = document.createElement('div')
    host.innerHTML = '<div class="ag-body-viewport"><div class="ag-spanned-cell ag-cell-value">厂商</div></div>'
    const viewport = host.querySelector<HTMLElement>('.ag-body-viewport')!
    const cell = host.querySelector<HTMLElement>('.ag-spanned-cell')!
    vi.spyOn(viewport, 'getBoundingClientRect').mockReturnValue({ top: 300, bottom: 900 } as DOMRect)
    vi.spyOn(cell, 'getBoundingClientRect').mockReturnValue({ top: -300, bottom: 1500 } as DOMRect)

    centerVisibleSpanningCellValues(host)

    expect(cell.classList.contains('sheet-viewport-centered-cell')).toBe(true)
    expect(cell.classList.contains('sheet-viewport-centered-content')).toBe(false)
    expect(cell.style.getPropertyValue('--sheet-visible-center-offset')).toBe('883px')
  })
})

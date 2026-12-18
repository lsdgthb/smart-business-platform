export interface VerticalBounds {
  top: number
  bottom: number
}

/**
 * Returns an element's top offset inside a tall cell so it is centred in the portion of that cell
 * currently visible in the grid viewport. The offset remains constrained by the real cell bounds.
 */
export function visibleCenterOffset(
  cell: VerticalBounds,
  viewport: VerticalBounds,
  contentHeight: number,
): number | null {
  const visibleTop = Math.max(cell.top, viewport.top)
  const visibleBottom = Math.min(cell.bottom, viewport.bottom)
  if (visibleBottom <= visibleTop) return null
  const visibleHeight = visibleBottom - visibleTop
  const desiredOffset = visibleTop - cell.top + (visibleHeight - contentHeight) / 2
  return Math.min(Math.max(desiredOffset, 0), Math.max(cell.bottom - cell.top - contentHeight, 0))
}

/** Repositions every AG Grid row-spanning value without changing its horizontal alignment. */
export function centerVisibleSpanningCellValues(host: HTMLElement): void {
  const viewport = host.querySelector<HTMLElement>('.ag-body-viewport')
  if (!viewport) return
  const viewportBounds = viewport.getBoundingClientRect()
  for (const cell of host.querySelectorAll<HTMLElement>('.ag-spanned-cell')) {
    // AG Grid puts `ag-cell-value` on the cell itself for plain values and on a child span when
    // a wrapper is required. Moving the whole cell would also move its border/background, so the
    // plain-value variant uses padding while the wrapped variant translates only its value node.
    const value = cell.matches('.ag-cell-value') ? cell : cell.querySelector<HTMLElement>('.ag-cell-value')
    if (!value) continue
    const valueIsCell = value === cell
    value.classList.toggle('sheet-viewport-centered-cell', valueIsCell)
    value.classList.toggle('sheet-viewport-centered-content', !valueIsCell)
    const lineHeight = Number.parseFloat(window.getComputedStyle(value).lineHeight)
    const contentHeight = valueIsCell ? (Number.isFinite(lineHeight) ? lineHeight : 34) : value.offsetHeight
    const offset = visibleCenterOffset(cell.getBoundingClientRect(), viewportBounds, contentHeight)
    if (offset == null) {
      value.style.removeProperty('--sheet-visible-center-offset')
      continue
    }
    value.style.setProperty('--sheet-visible-center-offset', `${Math.round(offset)}px`)
  }
}

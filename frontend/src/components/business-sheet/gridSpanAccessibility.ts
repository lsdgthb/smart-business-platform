/**
 * AG Grid 34.2 renders spanning cells in separate row containers. Retain the grid's
 * row semantics while removing the empty visual rows and correcting span indexes.
 */
export function observeGridSpanAccessibility(host: HTMLElement): () => void {
  const emptyRows = new WeakMap<HTMLElement, string | null>()
  let frame: number | undefined

  function reconcile(): void {
    frame = undefined
    const selector = [
      '.ag-pinned-left-cols-container',
      '.ag-pinned-right-cols-container',
      '.ag-pinned-left-cols-spanned-cells-container',
      '.ag-pinned-right-cols-spanned-cells-container',
    ].map((name) => `${name}[role="presentation"][aria-hidden="false"]`).join(',')
    for (const wrapper of host.querySelectorAll(selector)) wrapper.removeAttribute('aria-hidden')

    for (const row of host.querySelectorAll<HTMLElement>('.ag-body-viewport [role="row"][row-index]')) {
      if (!row.querySelector('[role="gridcell"],[role="rowheader"]')) {
        if (!emptyRows.has(row)) emptyRows.set(row, row.getAttribute('tabindex'))
        if (row.getAttribute('aria-hidden') !== 'true') row.setAttribute('aria-hidden', 'true')
        if (row.tabIndex !== -1) row.tabIndex = -1
        continue
      }
      if (emptyRows.has(row)) {
        const originalTabIndex = emptyRows.get(row)
        emptyRows.delete(row)
        row.removeAttribute('aria-hidden')
        if (originalTabIndex == null) row.removeAttribute('tabindex')
        else row.setAttribute('tabindex', originalTabIndex)
      }
      const index = row.getAttribute('aria-rowindex')
      if (!index) continue
      for (const span of row.querySelectorAll('.ag-spanned-cell[aria-rowspan]')) {
        if (span.getAttribute('aria-rowindex') !== index) span.setAttribute('aria-rowindex', index)
      }
    }
  }

  const observer = new MutationObserver(() => {
    if (frame === undefined) frame = window.requestAnimationFrame(reconcile)
  })
  observer.observe(host, { subtree: true, childList: true, attributes: true, attributeFilter: ['aria-hidden', 'aria-rowindex'] })
  reconcile()
  return () => {
    observer.disconnect()
    if (frame !== undefined) window.cancelAnimationFrame(frame)
  }
}

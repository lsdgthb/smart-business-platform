<script setup lang="ts">
import { AllCommunityModule, ModuleRegistry, type CellClickedEvent, type CellDoubleClickedEvent, type CellKeyDownEvent, type ColDef, type ColGroupDef, type GridApi, type ModelUpdatedEvent, type PostSortRowsParams } from 'ag-grid-community'
import { AgGridVue } from 'ag-grid-vue3'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'

import 'ag-grid-community/styles/ag-grid.css'
import 'ag-grid-community/styles/ag-theme-quartz.css'
import ConflictResolutionDrawer from './ConflictResolutionDrawer.vue'
import PasteValidationDrawer from './PasteValidationDrawer.vue'
import SheetStatusBar from './SheetStatusBar.vue'
import { businessSheetLocaleText } from './businessSheetLocale'
import { observeGridSpanAccessibility } from './gridSpanAccessibility'
import { parseAndValidateTsv, type PasteValidationError, type SheetCellUpdate, type SheetClipboardColumn } from './useGridClipboard'
import { centerVisibleSpanningCellValues, visibleCenterOffset } from './viewportCenteredCell'
import type { SheetConflict, SheetRow } from '@/stores/sheetDraft'
import { formatCents } from '@/utils/money'

ModuleRegistry.registerModules([AllCommunityModule])

type GridRow = SheetRow & Record<string, unknown> & { sourceId?: string | null; rowEditable?: boolean }
type PublicClipboardColumn = Omit<SheetClipboardColumn<GridRow>, 'field' | 'isEditable' | 'getValue' | 'getOptions'> & {
  field: string
  isEditable?: (row: never, rowIndex: number) => boolean
  getValue?: (row: never) => unknown
  getOptions?: (row: never) => Record<string, string>
}

const props = withDefaults(defineProps<{
  rows: SheetRow[]
  columnDefs: Array<ColDef | ColGroupDef>
  clipboardColumns: PublicClipboardColumn[]
  title?: string
  searchPlaceholder?: string
  emptyMessage?: string
  compactPinned?: string[]
  refreshOnModelColumns?: string[]
  keepGroupsOnSort?: boolean
  rowHeight?: number
  /** Keep child/detail row ids in emitted updates instead of mapping every row to its aggregate root. */
  preserveRowIds?: boolean
  saveConfirmed?: boolean
  year: number
  dirty: boolean
  changedRows: number
  validationCount?: number
  version?: string
  saving?: boolean
  saveDisabled?: boolean
  editable?: boolean
  hasActiveGrant: () => boolean
  contractOptions?: { id: string; year: number; contractNumber: string; name: string; active: boolean; version: string }[]
  pasteErrors?: PasteValidationError[]
  conflict?: SheetConflict<SheetRow> | null
}>(), {
  title: '经营账簿整表',
  searchPlaceholder: '搜索当前整表',
  emptyMessage: '暂无记录。',
  compactPinned: () => [],
  refreshOnModelColumns: () => [],
  keepGroupsOnSort: false,
  rowHeight: 36,
  preserveRowIds: false,
  validationCount: 0,
  version: '',
  saving: false,
  saveDisabled: false,
  editable: false,
  contractOptions: () => [],
  pasteErrors: () => [],
  conflict: null,
})

const emit = defineEmits<{
  updates: [updates: SheetCellUpdate<GridRow>[]]
  pasteErrors: [errors: PasteValidationError[]]
  closeConflict: []
  activateCell: [row: SheetRow, column: string]
}>()

const filterText = ref('')
const isMobile = ref(false)
const displayCount = ref(0)
const gridApi = shallowRef<GridApi<GridRow>>()
const gridHost = ref<HTMLElement>()
let stopAccessibilityObserver: (() => void) | undefined
let viewportAlignmentFrame: number | undefined
const editorInput = ref<HTMLElement>()
const mergedEditor = shallowRef<{
  row: GridRow
  column: SheetClipboardColumn<GridRow>
  anchor: HTMLElement
  text: string
  top: number
  left: number
  width: number
}>()
const editorText = ref('')
const editorPaused = ref(false)
/** Options for a dropdown cell editor: year-scoped options first, then static dictionary values. */
const editorChoices = computed<Array<{ code: string; label: string }>>(() => {
  const editor = mergedEditor.value
  if (!editor) return []
  const options = editor.column.getOptions?.(editor.row)
  if (options) return Object.entries(options).map(([code, label]) => ({ code, label }))
  if (editor.column.enumOptions) return editor.column.enumOptions.map(({ value, label }) => ({ code: value, label }))
  return (editor.column.dictionaryValues ?? []).map((code) => ({ code, label: code }))
})
/** Keeps the stored code visible while its year-scoped options are still loading. */
const editorChoicesMissing = computed(() => !!mergedEditor.value && mergedEditor.value.column.kind === 'dictionary'
  && editorText.value !== '' && !editorChoices.value.some((option) => option.code === editorText.value))
/**
 * Control rendered by the overlay editor. Only columns that opt into `inPlaceControl` get the
 * kind-matched control; every other column keeps the plain single-line text box it always had
 * (the budget sheet still relies on that default).
 */
const editorControl = computed<'text' | 'select' | 'textarea' | 'date' | 'money' | 'count'>(() => {
  const column = mergedEditor.value?.column
  if (!column?.inPlaceControl) return 'text'
  if (column.enumOptions?.length || column.kind === 'dictionary') return 'select'
  if (column.multiline) return 'textarea'
  if (column.kind === 'date') return 'date'
  if (column.kind === 'money') return 'money'
  if (column.kind === 'count') return 'count'
  return 'text'
})
function focusEditor(): void {
  const input = editorInput.value
  if (!input) return
  input.focus({ preventScroll: true })
  if (input instanceof HTMLInputElement || input instanceof HTMLTextAreaElement) input.select()
}
function hasPendingEdit(): boolean {
  return !!mergedEditor.value && mergedEditor.value.text !== editorText.value
}
defineExpose({
  hasPendingEdit,
  discardPendingEdit: () => closeMergedEditor(false),
  async revealFirstRow() {
    clearFilters()
    await nextTick()
    if (gridApi.value?.getDisplayedRowCount()) gridApi.value.ensureIndexVisible(0, 'top')
  },
  async revealRow(id: string, column: string) {
    await nextTick()
    await new Promise<void>((resolve) => window.requestAnimationFrame(() => resolve()))
    const api = gridApi.value
    if (!api) return false
    const hidden = api.getRowNode(id)?.rowIndex == null
    const cleared = hidden && (filterText.value !== '' || Object.keys(api.getFilterModel()).length > 0)
    if (cleared) {
      clearFilters()
      await nextTick()
    }
    const index = api.getRowNode(id)?.rowIndex
    if (index != null) {
      api.ensureIndexVisible(index)
      api.ensureColumnVisible(column)
    }
    return cleared
  },
  /** Opens the in-place editor for one cell, used right after a row is inserted programmatically. */
  async beginEdit(rowId: string, column: string) {
    const api = gridApi.value
    const target = gridClipboardColumns.value.find((item) => item.field === column)
    const node = api?.getRowNode(rowId)
    const data = node?.data
    if (!api || !target || target.readOnly || !data || node?.rowIndex == null) return
    if (target.isEditable && !target.isEditable(data, node.rowIndex)) return
    api.ensureIndexVisible(node.rowIndex)
    api.ensureColumnVisible(column)
    // The freshly inserted row may still be mid-render, so retry the lookup for a few frames.
    for (let attempt = 0; attempt < 3; attempt++) {
      await new Promise<void>((resolve) => window.requestAnimationFrame(() => resolve()))
      const anchor = [...(gridHost.value?.querySelectorAll<HTMLElement>('.ag-cell[col-id]') ?? [])].find((cell) =>
        cell.getAttribute('col-id') === column && cell.closest('[row-id]')?.getAttribute('row-id') === rowId)
      if (!anchor) continue
      const rawValue = target.getValue ? target.getValue(data) : data[target.field]
      const text = rawValue == null ? '' : target.kind === 'money' ? formatCents(BigInt(String(rawValue)), 'yuan') : String(rawValue)
      editorText.value = text
      const position = mergedEditorPosition(anchor, target)
      if (!position) return
      mergedEditor.value = { row: data, column: target, text, ...position }
      await nextTick()
      focusEditor()
      return
    }
  },
})
const gridRows = computed(() => props.rows as GridRow[])
const gridClipboardColumns = computed(() => props.clipboardColumns as unknown as SheetClipboardColumn<GridRow>[])
const gridEditable = computed(() => props.editable && !isMobile.value)
function canAcceptEdit(): boolean {
  return gridEditable.value && props.hasActiveGrant()
}
const defaultColumn: ColDef = {
  width: 120,
  minWidth: 50,
  sortable: false,
  resizable: true,
  suppressMovable: true,
  // F2 is owned by the overlay editor below. Letting AG Grid start its native editor as well
  // races the overlay commit and can discard the value that the manager just confirmed.
  suppressKeyboardEvent: ({ event }) => event.key === 'F2',
}
function withEditableGate(column: ColDef | ColGroupDef): ColDef | ColGroupDef {
  if ('children' in column) return { ...column, children: column.children.map(withEditableGate) }
  const originalEditable = column.editable
  return {
    ...column,
    pinned: isMobile.value && !props.compactPinned.includes(column.colId ?? column.field ?? '') ? null : column.pinned,
    editable: column.spanRows || !originalEditable ? false : (params) => gridEditable.value && params.data?.rowEditable !== false && params.data?.sourceId !== null && (
      typeof originalEditable === 'function' ? originalEditable(params) : originalEditable === true
    ),
  }
}

const effectiveColumnDefs = computed(() => props.columnDefs.map(withEditableGate))

function updateViewport(): void {
  isMobile.value = window.matchMedia?.('(max-width: 720px)')?.matches ?? false
  requestViewportAlignment()
}

function refreshDisplay(event: ModelUpdatedEvent<GridRow>): void {
  displayCount.value = event.api.getDisplayedRowCount()
  event.api.refreshCells({ columns: ['displayRow', ...props.refreshOnModelColumns], force: true })
  requestViewportAlignment()
}

function keepGroupsTogether({ nodes }: PostSortRowsParams<GridRow>): void {
  if (!props.keepGroupsOnSort) return
  const order = new Map(props.rows.map(({ id }, index) => [id, index]))
  const groups = new Map<string | undefined, typeof nodes>()
  for (const node of nodes) {
    const groupId = node.data?.sourceId ?? node.id
    const group = groups.get(groupId) ?? []
    group.push(node)
    groups.set(groupId, group)
  }
  let position = 0
  const originalGroupIndex = (group: typeof nodes): number => Math.min(...group.map((node) =>
    order.get(node.id ?? '') ?? Number.MAX_SAFE_INTEGER))
  // V21 fixes the budget category directory order. AG Grid calls postSortRows even when the
  // user did not request a sort, so ordering groups by whether they have a version moved all
  // category placeholders ahead of real projects (and pushed 1.1 below 1.2). Keep the product
  // directory/group order stable while still restoring sibling rows inside each group.
  for (const group of [...groups.values()].sort((a, b) => originalGroupIndex(a) - originalGroupIndex(b))) {
    group.sort((a, b) => (order.get(a.id ?? '') ?? 0) - (order.get(b.id ?? '') ?? 0))
    for (const node of group) nodes[position++] = node
  }
}

function clearFilters(): void {
  filterText.value = ''
  gridApi.value?.setFilterModel(null)
}

onMounted(() => {
  updateViewport()
  window.addEventListener('resize', updateViewport)
  window.addEventListener('scroll', requestViewportAlignment, true)
  if (gridHost.value) stopAccessibilityObserver = observeGridSpanAccessibility(gridHost.value)
  requestViewportAlignment()
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', updateViewport)
  window.removeEventListener('scroll', requestViewportAlignment, true)
  if (viewportAlignmentFrame !== undefined) window.cancelAnimationFrame(viewportAlignmentFrame)
  stopAccessibilityObserver?.()
})
watch(gridEditable, (enabled) => {
  if (!enabled) {
    if (hasPendingEdit()) editorPaused.value = true
    else closeMergedEditor(false)
    gridApi.value?.stopEditing(true)
  } else if (editorPaused.value) {
    void restoreMergedEditor()
  }
  gridApi.value?.refreshCells({ force: true })
}, { flush: 'sync' })

function applyTsv(text: string, rows: GridRow[], columns: SheetClipboardColumn<GridRow>[], startColumnIndex: number): void {
  const result = parseAndValidateTsv({
    text, rows, columns, startRowIndex: 0, startColumnIndex,
    year: props.year, contractOptions: props.contractOptions,
  })
  if (result.errors.length > 0) {
    emit('pasteErrors', result.errors)
    return
  }
  const sourceByRow = new Map(rows.map((row) => [row.id, row.sourceId ?? row.id]))
  emit('updates', result.updates.map((update) => ({
    ...update,
    rowId: props.preserveRowIds ? update.rowId : sourceByRow.get(update.rowId) ?? update.rowId,
  })))
}

function onCellEditRequest(event: { data?: GridRow; colDef?: { colId?: string; field?: string }; newValue?: unknown }): void {
  if (!canAcceptEdit() || !event.data || event.data.sourceId === null || event.data.rowEditable === false) return
  const columnId = event.colDef?.colId ?? event.colDef?.field
  const column = gridClipboardColumns.value.find((item) => item.field === columnId)
  if (column) applyTsv(String(event.newValue ?? ''), [event.data], [column], 0)
}

function closeMergedEditor(commit: boolean, restoreFocus = false): void {
  const editor = mergedEditor.value
  if (!editor || (commit && editorPaused.value)) return
  if (commit && !canAcceptEdit() && hasPendingEdit()) {
    editorPaused.value = true
    return
  }
  mergedEditor.value = undefined
  editorPaused.value = false
  if (commit && editor.text !== editorText.value) {
    applyTsv(editorText.value, [editor.row], [editor.column], 0)
  }
  if (restoreFocus) editor.anchor.focus({ preventScroll: true })
}

function editorHeight(column: SheetClipboardColumn<GridRow>): number {
  return column.inPlaceControl && column.multiline ? 68 : 34
}

/** Position the editor in the centre of the part of a row-spanning cell currently on screen. */
function mergedEditorPosition(anchor: HTMLElement, column: SheetClipboardColumn<GridRow>) {
  if (!anchor.isConnected) return null
  const cell = anchor.getBoundingClientRect()
  const viewport = anchor.closest('.ag-root')?.querySelector<HTMLElement>('.ag-body-viewport')?.getBoundingClientRect()
  if (!viewport) return null
  const offset = visibleCenterOffset(cell, viewport, editorHeight(column))
  if (offset == null) return null
  return {
    anchor,
    left: cell.left,
    top: cell.top + offset,
    width: cell.width,
  }
}

function repositionMergedEditor(): void {
  const editor = mergedEditor.value
  if (!editor) return
  const position = mergedEditorPosition(editor.anchor, editor.column)
  if (!position) {
    closeMergedEditor(true)
    return
  }
  mergedEditor.value = { ...editor, ...position }
}

function requestViewportAlignment(): void {
  if (viewportAlignmentFrame !== undefined) return
  viewportAlignmentFrame = window.requestAnimationFrame(() => {
    viewportAlignmentFrame = undefined
    if (gridHost.value) centerVisibleSpanningCellValues(gridHost.value)
    repositionMergedEditor()
  })
}

async function restoreMergedEditor(): Promise<void> {
  const editor = mergedEditor.value
  const api = gridApi.value
  if (!editor || !api || !canAcceptEdit()) return
  await nextTick()
  const node = api.getRowNode(editor.row.id)
  if (node?.rowIndex == null || !node.data || node.data.rowEditable === false) return
  api.ensureIndexVisible(node.rowIndex)
  api.ensureColumnVisible(editor.column.field)
  await new Promise<void>((resolve) => window.requestAnimationFrame(() => resolve()))
  if (mergedEditor.value !== editor || !canAcceptEdit()) return
  const anchor = [...(gridHost.value?.querySelectorAll<HTMLElement>('.ag-cell[col-id]') ?? [])].find((cell) =>
    cell.getAttribute('col-id') === editor.column.field
    && cell.closest('[row-id]')?.getAttribute('row-id') === editor.row.id)
  if (!anchor) return
  const position = mergedEditorPosition(anchor, editor.column)
  if (!position) return
  mergedEditor.value = { ...editor, ...position }
  editorPaused.value = false
  await nextTick()
  focusEditor()
}

function resumeAfterClearingFilters(): void {
  clearFilters()
  void restoreMergedEditor()
}

function openMergedEditor(event: CellDoubleClickedEvent<GridRow> | CellKeyDownEvent<GridRow> | CellClickedEvent<GridRow>): void {
  if (!event.data || !canAcceptEdit() || editorPaused.value || event.data.rowEditable === false || event.data.sourceId === null) return
  if (event.type === 'cellKeyDown' && (!(event.event instanceof KeyboardEvent) || event.event.key !== 'F2')) return
  // Editability is driven by the shared clipboard column list so every writable cell opens the same
  // in-place control (text / money / date picker / dropdown / long text) as the paste path accepts.
  const column = gridClipboardColumns.value.find((item) => item.field === event.column.getColId())
  const target = event.event?.target
  const anchor = target instanceof HTMLElement ? target.closest<HTMLElement>('.ag-cell') : null
  if (!column || column.readOnly || !anchor) return
  // Commit an in-progress text edit before switching cells so a click elsewhere never drops it.
  if (mergedEditor.value && hasPendingEdit()) closeMergedEditor(true)
  if (column.isEditable && !column.isEditable(event.data, event.node?.rowIndex ?? 0)) return
  event.event?.preventDefault()
  const rawValue = column.getValue ? column.getValue(event.data) : event.data[column.field]
  const text = rawValue == null ? '' : column.kind === 'money' ? formatCents(BigInt(String(rawValue)), 'yuan') : String(rawValue)
  editorText.value = text
  const position = mergedEditorPosition(anchor, column)
  if (!position) return
  mergedEditor.value = { row: event.data, column, text, ...position }
  void nextTick(focusEditor)
}

function activateCell(event: CellDoubleClickedEvent<GridRow> | CellKeyDownEvent<GridRow>): void {
  openMergedEditor(event)
  if (!event.data || (event.type === 'cellKeyDown' && (!(event.event instanceof KeyboardEvent) || event.event.key !== 'F2'))) return
  emit('activateCell', event.data, event.column.getColId())
}

function onGridPaste(event: ClipboardEvent): void {
  const target = event.target
  if (!(target instanceof HTMLElement) || !target.closest('.ag-body-viewport .ag-cell')
    || target.closest('input, textarea, [contenteditable]:not([contenteditable="false"])')) return
  const api = gridApi.value
  const focused = api?.getFocusedCell()
  const clipboard = event.clipboardData
  if (!canAcceptEdit() || !api || !focused || !clipboard || api.getEditingCells().length) return
  event.preventDefault()
  const text = clipboard.getData('text/plain')
  const displayed = api.getAllDisplayedColumns()
  const start = displayed.indexOf(focused.column)
  if (start < 0) return
  const rows: GridRow[] = []
  const last = Math.min(api.getDisplayedRowCount(), focused.rowIndex + text.split(/\r\n|\r|\n/).length)
  const previous = api.getDisplayedRowAtIndex(focused.rowIndex - 1)?.data
  for (let index = focused.rowIndex; index < last; index++) {
    const row = api.getDisplayedRowAtIndex(index)?.data
    if (row) rows.push(row)
  }
  const columns: SheetClipboardColumn<GridRow>[] = displayed.map((gridColumn) => {
    const field = gridColumn.getColId()
    const column = gridClipboardColumns.value.find((item) => item.field === field)
    if (!column) return { field, label: gridColumn.getColDef().headerName ?? field, kind: 'text', readOnly: true }
    return {
      ...column,
      isEditable: (row, index) => row.rowEditable !== false && row.sourceId !== null
        && (!column.projectScoped || row.sourceId === undefined
          || row.sourceId !== (index === 0 ? previous : rows[index - 1])?.sourceId)
        && (column.isEditable?.(row, index) ?? true),
    }
  })
  applyTsv(text, rows, columns, start)
}
</script>

<template>
  <section data-testid="business-sheet" class="business-sheet" :aria-label="title">
    <div data-testid="sheet-toolbar" class="sheet-toolbar">
      <h2>{{ title }}</h2>
      <div class="sheet-search">
        <input v-model="filterText" type="search" aria-label="搜索当前整表" :placeholder="searchPlaceholder" />
        <button type="button" class="platform-button" @click="clearFilters">清除</button>
      </div>
    </div>
    <div ref="gridHost" class="grid-frame" @paste="onGridPaste">
      <AgGridVue
        class="ag-theme-quartz business-grid"
        theme="legacy"
        :column-defs="effectiveColumnDefs"
        :default-col-def="defaultColumn"
        :row-data="gridRows"
        :quick-filter-text="filterText"
        :get-row-id="(params) => params.data.id"
        :enable-cell-span="true"
        :row-height="rowHeight"
        :header-height="40"
        :group-header-height="34"
        :locale-text="businessSheetLocaleText"
        :overlay-no-rows-template="gridRows.length ? undefined : '<span class=&quot;ag-overlay-no-rows-center&quot;>' + emptyMessage + '</span>'"
        :animate-rows="false"
        :pagination="false"
        :read-only-edit="true"
        :post-sort-rows="keepGroupsOnSort ? keepGroupsTogether : undefined"
        :suppress-click-edit="!gridEditable"
        @grid-ready="gridApi = $event.api; requestViewportAlignment()"
        @model-updated="refreshDisplay"
        @cell-edit-request="onCellEditRequest"
        @cell-clicked="openMergedEditor"
        @cell-double-clicked="activateCell"
        @cell-key-down="activateCell"
        @body-scroll="requestViewportAlignment"
      />
    </div>
    <SheetStatusBar :dirty="dirty" :save-confirmed="saveConfirmed" :changed-rows="changedRows" :validation-count="validationCount" :version="version" :display-count="displayCount" />
    <div v-if="editorPaused" class="pending-editor">
      <span role="status">单元格输入已保留。</span>
      <button v-if="gridEditable" type="button" class="platform-button" @click="resumeAfterClearingFilters">清除筛选并继续编辑</button>
    </div>
    <PasteValidationDrawer :errors="pasteErrors" @close="$emit('pasteErrors', [])" />
    <ConflictResolutionDrawer :conflict="conflict" :fields="clipboardColumns.filter((column) => !column.readOnly)" @close="$emit('closeConflict')" />
    <Teleport to="body">
      <form v-if="mergedEditor && gridEditable && !editorPaused" class="ag-popup-editor merged-cell-editor"
        :style="{ top: mergedEditor.top + 'px', left: mergedEditor.left + 'px', width: mergedEditor.width + 'px' }"
        @submit.prevent="closeMergedEditor(true, true)" @keydown.esc.stop.prevent="closeMergedEditor(false, true)"
      >
        <select v-if="editorControl === 'select'" ref="editorInput" v-model="editorText"
          :aria-label="mergedEditor.column.label" @change="closeMergedEditor(true, true)" @blur="closeMergedEditor(true)">
          <option value=""></option>
          <option v-if="editorChoicesMissing" :value="editorText">{{ editorText }}</option>
          <option v-for="option in editorChoices" :key="option.code" :value="option.code">{{ option.label }}</option>
        </select>
        <textarea v-else-if="editorControl === 'textarea'" ref="editorInput" v-model="editorText"
          :aria-label="mergedEditor.column.label" rows="3" @blur="closeMergedEditor(true)" />
        <input v-else ref="editorInput" v-model="editorText" :aria-label="mergedEditor.column.label"
          :type="editorControl === 'date' ? 'date' : 'text'"
          :inputmode="editorControl === 'money' ? 'decimal' : editorControl === 'count' ? 'numeric' : undefined"
          @change="closeMergedEditor(true, true)"
          @blur="closeMergedEditor(true)"
        />
      </form>
    </Teleport>
  </section>
</template>

<style scoped>
.business-sheet { display: grid; min-width: 0; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); background: var(--platform-card); box-shadow: var(--platform-shadow); }
.sheet-toolbar { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; padding: 8px 12px; }
.sheet-toolbar h2 { margin: 0; font-size: 13px; }
.sheet-search { display: flex; gap: 6px; min-width: 0; }
.sheet-search input { width: min(190px, 48vw); min-width: 0; min-height: 30px; padding: 5px 8px; border: 1px solid var(--platform-line); border-radius: 5px; font-size: 12px; }
.grid-frame { min-width: 0; border-block: 1px solid var(--platform-line); }
.business-grid { width: 100%; height: max(420px, calc(100dvh - 320px)); --ag-font-family: inherit; --ag-font-size: 12px; --ag-background-color: #fff; --ag-foreground-color: var(--platform-ink); --ag-header-background-color: #f8fafc; --ag-header-foreground-color: var(--platform-muted); --ag-border-color: var(--platform-table-line); --ag-row-border-color: #f1f5f9; --ag-header-column-separator-color: var(--platform-table-line); --ag-wrapper-border-radius: 0; --ag-cell-horizontal-padding: 10px; --ag-row-hover-color: var(--platform-tint); --ag-header-column-separator-display: block; }
.business-grid :deep(.ag-root-wrapper) { border: 0; }
.business-grid :deep(.ag-cell) { border-right: 1px solid var(--platform-table-line); }
.business-grid :deep(.ag-header-cell), .business-grid :deep(.ag-header-group-cell) { border-right: 1px solid var(--platform-table-line); border-bottom: 1px solid var(--platform-table-line); }
.business-grid :deep(.ag-row) { border-bottom-color: var(--platform-table-line); }
.business-grid :deep(.ag-header-cell-label), .business-grid :deep(.ag-header-group-cell-label) { justify-content: center; }
.business-grid :deep(.ag-header-cell-text) { white-space: normal; text-align: center; }
.business-grid :deep(.ag-header-group-cell-with-group) { background: #e1ebf5; }
.business-grid :deep(.sheet-sequence) { text-align: center; background: #f7f9fc; }
.business-grid :deep(.sheet-group) { display: flex; align-items: center; justify-content: center; background: #fbfcfe; font-weight: 600; }
.business-grid :deep(.ag-cell.sheet-project) { display: block; align-content: center; overflow: hidden; text-overflow: ellipsis; text-align: center; }
.business-grid :deep(.sheet-expense) { color: #254c88; background: #eaf1ff; }
.business-grid :deep(.sheet-primary) { color: #31548b; background: #eff4ff; }
.business-grid :deep(.sheet-secondary) { color: #315c49; background: #eff7f2; }
.business-grid :deep(.sheet-amount) { text-align: right; font-variant-numeric: tabular-nums; }
.business-grid :deep(.sheet-formula) { color: #244f91; background: #f3f7ff; font-weight: 700; }
.business-grid :deep(.ag-spanned-cell.sheet-viewport-centered-cell) { padding-top: var(--sheet-visible-center-offset, 0); }
.business-grid :deep(.ag-spanned-cell.sheet-viewport-centered-cell.sheet-group) { align-items: flex-start; }
.business-grid :deep(.ag-spanned-cell .sheet-viewport-centered-content) { display: flex; align-items: center; min-height: 34px; transform: translateY(var(--sheet-visible-center-offset, 0)); }
.business-grid :deep(.ag-spanned-cell.sheet-amount .sheet-viewport-centered-content) { justify-content: flex-end; }
.business-grid :deep(.ag-spanned-cell.sheet-sequence .sheet-viewport-centered-content), .business-grid :deep(.ag-spanned-cell.sheet-group .sheet-viewport-centered-content) { justify-content: center; width: 100%; }
.merged-cell-editor { position: fixed; z-index: 15; padding: 1px; background: #fff; }
.merged-cell-editor input, .merged-cell-editor select, .merged-cell-editor textarea { width: 100%; height: 34px; padding: 4px 7px; border: 1px solid var(--platform-blue); border-radius: 3px; outline-offset: -2px; font: inherit; color: inherit; background: #fff; text-align: left; }
.merged-cell-editor textarea { height: 68px; resize: vertical; }
.pending-editor { display: flex; align-items: center; gap: 8px; padding: 0 12px 9px; color: var(--platform-muted); font-size: 12px; }
@media (max-width: 720px) { .business-grid { height: max(380px, calc(100dvh - 425px)); } }
</style>

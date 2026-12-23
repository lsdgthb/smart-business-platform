<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import SheetPageHeader from '@/components/business-sheet/SheetPageHeader.vue'
import type { PasteValidationError, SheetCellKind, SheetCellUpdate, SheetClipboardColumn } from '@/components/business-sheet/useGridClipboard'
import { registerUnsavedChangesGuard } from '@/app/router'
import { useEditGrant } from '@/app/useEditGrant'
import { useSheetDraft, type SheetRow } from '@/stores/sheetDraft'
import { useAuthStore } from '@/stores/auth'
import ContractEditDialog from './ContractEditDialog.vue'
import { buildContractColumnDefs, contractTextDropdownOptions, editFields, type ContractColumnKey } from './contractColumns'
import { blankContract, buildContractGridRows, compareContractClauses, dictionaries, editFieldValue, editTaxBasis, insertClauseAtTop, listContractLabels, ownershipChoices, type ContractEditField, type ContractGridRow } from './contractRows'
import {
  ContractApiProblemError,
  fetchContractDepartmentOptions,
  fetchContractDictionary,
  fetchContractServerRows,
  saveContractSheet,
  type ContractSheetItem,
} from './contractApi'

interface FiscalYear {
  year: number
  status: 'OPEN' | 'CLOSED'
  version: string
}

type ContractClipboardColumn = Omit<SheetClipboardColumn<ContractSheetItem>, 'field' | 'isEditable' | 'getValue' | 'getOptions'> & {
  field: string
  isEditable?: (row: never, rowIndex: number) => boolean
  getValue?: (row: never) => unknown
  getOptions?: (row: never) => Record<string, string>
}

const auth = useAuthStore()
const emit = defineEmits<{ requestEdit: [] }>()
const { state: grantState, hasActiveGrant } = useEditGrant()
const sheet = ref<InstanceType<typeof BusinessSheet>>()
const years = ref<FiscalYear[]>([])
const loading = ref(false)
const sheetReady = ref(false)
const saving = ref(false)
const error = ref('')
const saveMessage = ref('')
const sourceLocationMessage = ref('')
const sourceReturnTarget = ref(readIncidentReturnTarget())
const saveConfirmed = ref(false)
const pasteErrors = ref<PasteValidationError[]>([])
const draft = useSheetDraft<ContractSheetItem>()
const editor = ref<{ key: ContractColumnKey; row: ContractGridRow; allowed: boolean } | 'create' | null>(null)
const editorDirty = ref(false)
const editorChoices = ref<Record<string, string>>({})
const editorOptionsLoading = ref(false)
const editorOptionsError = ref('')
const editorClose = ref<HTMLElement | null>(null)
let editorRequest: AbortController | null = null
const dictionaryChoices = new Map<string, Record<string, string>>()
const pendingEdit = computed(() => editorDirty.value || (sheet.value?.hasPendingEdit() ?? false))
const dictionaryLabels = ref<Record<string, string>>({})
const departmentChoices = ref<Record<string, string>>({})
const openYears = computed(() => new Set(years.value.filter((year) => year.status === 'OPEN').map((year) => year.year)))
const openYearOptions = computed(() => [...openYears.value].sort((a, b) => b - a))
const gridRows = computed(() => buildContractGridRows(
  draft.rows.value, openYears.value, dictionaryLabels.value, departmentChoices.value,
))
const rowYears = computed(() => new Map(draft.rows.value.map((row) => [row.id, row.year])))
let activeLoad: AbortController | null = null
let loadSequence = 0
let unregisterUnsavedChangesGuard: (() => void) | null = null

const canView = computed(() => auth.currentUser?.permissions.includes('CONTRACT_VIEW') ?? false)
const canEdit = computed(() => auth.currentUser?.permissions.includes('CONTRACT_EDIT') ?? false)
const sheetEditable = computed(() => sheetReady.value && canEdit.value && grantState.value === 'active' && openYears.value.size > 0)
const interactiveEditable = computed(() => sheetEditable.value && !saving.value)
const createScopes = computed(() => ownershipChoices(auth.currentUser?.dataScope))
const needsCreateScope = computed(() => auth.currentUser?.dataScope.kind !== 'ALL')
const editorAllowed = computed(() => editor.value === 'create' || !!editor.value?.allowed)
const editorEditable = computed(() => editorAllowed.value && interactiveEditable.value
  && (editor.value === 'create' || openYears.value.has(editor.value?.row.year ?? 0)))
const visibleContracts = computed(() => draft.rows.value.filter((row) => row.active))
const saveDisabled = computed(() => saving.value || !sheetEditable.value || !draft.canSave.value || draft.validationErrors.value.length > 0)

/** Year-scoped dictionary options (code → label), keyed by `${year}:${type}`. */
const dictionaryOptionCache = ref<Record<string, Record<string, string>>>({})

function dictionaryTypeOf(field: string): string | undefined {
  return Object.hasOwn(dictionaries, field) ? dictionaries[field as keyof typeof dictionaries] : undefined
}

/** Options for a select cell: static business choices first, otherwise the caller's year dictionary. */
function cellOptions(key: ContractColumnKey, row: ContractGridRow): Record<string, string> | undefined {
  const input: ContractEditField = editFields[key]
  if (input.kind !== 'select') return undefined
  if (input.choices) return { ...input.choices }
  const type = dictionaryTypeOf(key)
  return type ? dictionaryOptionCache.value[`${row.year}:${type}`] : undefined
}

/** Year-scoped dictionary types behind the sheet's dropdown cells, pulled once per open year. */
const dictionaryTypes = [...new Set((Object.keys(editFields) as ContractColumnKey[])
  .map((key) => dictionaryTypeOf(key))
  .filter((type): type is string => type !== undefined))]

/** Pulls the year-scoped dictionaries the open years need so select cells open with their options. */
async function preloadContractDictionaries(rows: readonly ContractSheetItem[]): Promise<void> {
  const open = openYears.value
  const pending: Promise<void>[] = []
  for (const year of new Set(rows.filter((row) => open.has(row.year)).map((row) => row.year))) {
    for (const type of dictionaryTypes) {
      const cacheKey = `${year}:${type}`
      if (dictionaryOptionCache.value[cacheKey]) continue
      pending.push(fetchContractDictionary(type, year).then((options) => {
        dictionaryOptionCache.value = {
          ...dictionaryOptionCache.value,
          [cacheKey]: Object.fromEntries(options.map((item) => [item.code, item.labelRaw])),
        }
      }).catch(() => undefined))
    }
  }
  await Promise.all(pending)
}

function cellKind(key: ContractColumnKey): SheetCellKind {
  const kind: ContractEditField['kind'] = editFields[key].kind
  if (kind === 'select') return 'dictionary'
  // Department cells are filtered out of the clipboard list; treat any leftover as plain text.
  return kind === 'multiline' || kind === 'department' ? 'text' : kind
}

/** Every writable column edits in place; only the department picker still opens the dialog. */
const inPlaceFields = new Set<string>([
  'contractNumber', 'counterparty', 'totalAmountCents', 'expirationDate',
  ...(Object.keys(editFields) as ContractColumnKey[]).filter((key) => editFields[key].kind !== 'department'),
])

const clipboardColumns: ContractClipboardColumn[] = [
  // Saved contract numbers are immutable, so only an unsaved draft row can rename itself.
  { field: 'contractNumber', label: '合同编号', kind: 'text', inPlaceControl: true,
    isEditable: (row: ContractGridRow) => !row.version },
  { field: 'counterparty', label: '厂商', kind: 'text', nullable: true, inPlaceControl: true },
  { field: 'totalAmountCents', label: '合同总价款', kind: 'money', nullable: true, inPlaceControl: true },
  { field: 'expirationDate', label: '合同到期时间', kind: 'date', nullable: true, inPlaceControl: true },
  ...(Object.keys(editFields) as ContractColumnKey[])
    .filter((key) => editFields[key].kind !== 'department')
    .map((key) => {
      const input: ContractEditField = editFields[key]
      const column: ContractClipboardColumn = {
        field: key, label: input.label, kind: cellKind(key), nullable: true,
        inPlaceControl: true, multiline: input.kind === 'multiline',
        getValue: (row: ContractGridRow) => editFieldValue(row, input),
      }
      if (input.kind === 'select') {
        // Static business choices carry their own code list; year-scoped dictionaries are validated on save.
        if (input.choices) column.dictionaryValues = Object.keys(input.choices)
        column.getOptions = (row: ContractGridRow) => cellOptions(key, row) ?? {}
      }
      const dropdown = contractTextDropdownOptions[key]
      if (dropdown) column.enumOptions = dropdown.map((label) => ({ value: label, label }))
      return column
    }),
]

type ContractCellUpdate = { rowId: string; field: string; value: unknown }

/** Splits a grid row id back into its contract id and, for clause rows, the execution line id. */
function splitRowId(rowId: string): [string, string | null] {
  const separator = rowId.indexOf(':')
  return separator < 0 ? [rowId, null] : [rowId.slice(0, separator), rowId.slice(separator + 1)]
}

/**
 * Routes an in-place/paste cell update from a clause row back onto the aggregate that owns it:
 * root columns replace one contract field, department-detail columns merge into `details`,
 * tax-basis columns patch their execution line and clause columns patch that line's terms.
 */
function routeCellUpdates(updates: readonly ContractCellUpdate[]): SheetCellUpdate<ContractSheetItem>[] | null {
  const perContract = new Map<string, {
    root: Map<Extract<keyof ContractSheetItem, string>, unknown>
    details: Map<string, unknown>
    lines: Map<string, { taxIncludedAmountCents?: unknown; taxExcludedAmountCents?: unknown }>
    clauses: Map<string, Map<string, unknown>>
  }>()
  for (const update of updates) {
    if (!inPlaceFields.has(update.field)) return null
    const [contractId, lineId] = splitRowId(update.rowId)
    const year = rowYears.value.get(contractId)
    if (year == null || !openYears.value.has(year)) return null
    const bucket = perContract.get(contractId)
      ?? { root: new Map(), details: new Map(), lines: new Map(), clauses: new Map() }
    perContract.set(contractId, bucket)
    if (!Object.hasOwn(editFields, update.field)) {
      // Columns kept outside `editFields` (编号、厂商、总价款、到期时间) map straight onto the contract.
      bucket.root.set(update.field as Extract<keyof ContractSheetItem, string>, update.value)
      continue
    }
    const input = editFields[update.field as ContractColumnKey]
    if (input.area === 'root') bucket.root.set(input.field, update.value)
    else if (input.area === 'details') bucket.details.set(input.field, update.value)
    else {
      if (!lineId) return null
      if (input.area === 'line') {
        bucket.lines.set(lineId, { ...bucket.lines.get(lineId), [input.field]: update.value })
      } else {
        bucket.clauses.set(lineId, new Map(bucket.clauses.get(lineId)).set(input.field, update.value))
      }
    }
  }
  const routed: SheetCellUpdate<ContractSheetItem>[] = []
  for (const [contractId, bucket] of perContract) {
    const root = draft.rows.value.find((row) => row.id === contractId)
    if (!root) return null
    for (const [field, value] of bucket.root) routed.push({ rowId: contractId, field, value })
    if (bucket.details.size) {
      routed.push({ rowId: contractId, field: 'details', value: { ...root.details, ...Object.fromEntries(bucket.details) } })
    }
    if (bucket.lines.size || bucket.clauses.size) {
      const baseline = draft.baseline.value.find((row) => row.id === contractId)
      routed.push({ rowId: contractId, field: 'executionLines', value: root.executionLines.map((line) => {
        let next = line
        const linePatch = bucket.lines.get(line.id)
        if (linePatch) {
          const original = baseline?.executionLines.find((item) => item.id === line.id)
          for (const [field, value] of Object.entries(linePatch)) {
            next = editTaxBasis(next, original, field as 'taxIncludedAmountCents' | 'inputTaxAmountCents', value == null ? null : String(value))
          }
        }
        const clausePatch = bucket.clauses.get(line.id)
        return clausePatch ? { ...next, clause: { ...next.clause, ...Object.fromEntries(clausePatch) } } : next
      }) })
    }
  }
  return routed
}

/** Keeps the dropdown label of a freshly chosen dictionary code so the cell shows it right away. */
function rememberDictionaryLabels(updates: readonly ContractCellUpdate[]): void {
  const next = { ...dictionaryLabels.value }
  let changed = false
  for (const update of updates) {
    const type = dictionaryTypeOf(update.field)
    if (!type || typeof update.value !== 'string' || !update.value) continue
    const year = rowYears.value.get(splitRowId(update.rowId)[0])
    const label = year == null ? undefined : dictionaryOptionCache.value[`${year}:${type}`]?.[update.value]
    if (label && next[`${update.field}:${update.value}`] !== label) {
      next[`${update.field}:${update.value}`] = label
      changed = true
    }
  }
  if (changed) dictionaryLabels.value = next
}

async function loadYears(): Promise<void> {
  const response = await fetch('/api/v1/fiscal-years', { credentials: 'same-origin' })
  if (!response.ok) throw new Error('年度列表暂时无法读取。')
  years.value = await response.json() as FiscalYear[]
}

function clearSheetForLoad(): void {
  sheetReady.value = false
  draft.setBaseline([])
  pasteErrors.value = []
}

function readIncidentReturnTarget(): string | null {
  const params = new URLSearchParams(window.location.search)
  const target = params.get('returnTo')
  return params.get('from') === 'incidents' && target && (target === '/incidents' || target.startsWith('/incidents?')) ? target : null
}

function requestedContractId(): string | null {
  const params = new URLSearchParams(window.location.search)
  const id = params.get('contractId')
  return params.get('from') === 'incidents' && id && /^[0-9a-f-]{36}$/i.test(id) ? id : null
}

async function revealRequestedContract(): Promise<void> {
  const contractId = requestedContractId()
  if (!contractId) return
  await nextTick()
  const row = gridRows.value.find((item) => item.sourceId === contractId)
  if (!row) {
    sourceLocationMessage.value = '未在当前权限范围内找到该异常关联的合同。'
    return
  }
  sourceLocationMessage.value = `已定位合同：${row.contractNumber} · ${row.name}`
  await sheet.value?.revealRow(row.id, 'contractNumber')
}

function returnToIncidents(): void {
  if (!sourceReturnTarget.value) return
  window.history.pushState({}, '', sourceReturnTarget.value)
  window.dispatchEvent(new PopStateEvent('popstate'))
}

function isCurrentLoad(sequence: number, controller: AbortController): boolean {
  return loadSequence === sequence && activeLoad === controller && !controller.signal.aborted
}

async function loadSheet(): Promise<void> {
  if (!canView.value) return
  activeLoad?.abort()
  const controller = new AbortController()
  activeLoad = controller
  const sequence = ++loadSequence
  clearSheetForLoad()
  loading.value = true
  error.value = ''
  try {
    const rows = await fetchContractServerRows(undefined, controller.signal)
    if (!isCurrentLoad(sequence, controller)) return
    const labels = await listContractLabels(rows, controller.signal)
    if (!isCurrentLoad(sequence, controller)) return
    const departments = await fetchContractDepartmentOptions(controller.signal)
    if (!isCurrentLoad(sequence, controller)) return
    dictionaryLabels.value = labels
    departmentChoices.value = Object.fromEntries(departments.map((item) => [item.id, item.label]))
    draft.setBaseline(rows)
    sheetReady.value = true
    await preloadContractDictionaries(rows)
    await revealRequestedContract()
  } catch (reason) {
    if (!isCurrentLoad(sequence, controller)) return
    error.value = reason instanceof Error ? reason.message : '合同台账暂时无法读取。'
  } finally {
    if (isCurrentLoad(sequence, controller)) loading.value = false
  }
}

function closeEditor(): void {
  editorRequest?.abort()
  editorRequest = null
  editor.value = null
  editorDirty.value = false
  editorChoices.value = {}
  editorOptionsLoading.value = false
  editorOptionsError.value = ''
  const anchor = editorClose.value
  editorClose.value = null
  void nextTick(() => anchor?.focus({ preventScroll: true }))
}

function canWriteRow(id: string): boolean {
  return interactiveEditable.value && hasActiveGrant() && openYears.value.has(rowYears.value.get(id) ?? -1)
}

function ensureActionWritable(year?: number): boolean {
  clearSaveNotices()
  if (year !== undefined && !openYears.value.has(year)) {
    error.value = `${year} 年度已关闭，只能查看。`
    return false
  }
  if (!interactiveEditable.value || !hasActiveGrant()) {
    error.value = '请先开启编辑权限。'
    emit('requestEdit')
    return false
  }
  return true
}

function requestNewContract(): void {
  if (!openYears.value.size) {
    clearSaveNotices()
    error.value = '当前没有可编辑的开放年度。'
    return
  }
  if (!ensureActionWritable()) return
  newContract()
}

function newContract(): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  if (needsCreateScope.value && !createScopes.value.length) {
    error.value = '当前账号没有可用于新建合同的数据归属。'
    return
  }
  editorClose.value = document.activeElement instanceof HTMLElement ? document.activeElement : null
  editor.value = 'create'
}

function createContract(year: number, contractNumber: string, name: string, ownershipKey: string, firstClause: string): void {
  if (!editorEditable.value || !hasActiveGrant() || !openYears.value.has(year)) return
  const ownership = createScopes.value.find((item) => item.key === ownershipKey)
  if (needsCreateScope.value && !ownership) return
  const row = blankContract(year, contractNumber, name, firstClause)
  if (ownership) row[ownership.field] = ownership.id
  if (!draft.insertRow(row)) {
    error.value = draft.changedRowLimitError.value ?? '无法添加合同草稿。'
    closeEditor()
    return
  }
  clearSaveNotices()
  closeEditor()
  void sheet.value?.revealFirstRow()
}

function clearSaveNotices(): void {
  error.value = ''
  saveMessage.value = ''
  saveConfirmed.value = false
}

function updateRecord(updates: Array<{ rowId: string; field: keyof ContractSheetItem; value: unknown }>): boolean {
  clearSaveNotices()
  const result = draft.applyChanges(updates)
  if (result.limitExceeded) error.value = draft.changedRowLimitError.value ?? '一次最多保存 100 个合同。'
  if (result.retryInvalidated) error.value = '上一次保存结果未知。草稿已变更，请重新保存。'
  if (result.applied) pasteErrors.value = []
  return result.applied
}

async function addClause(id: string): Promise<void> {
  const root = draft.rows.value.find((row) => row.id === id)
  if (!root || !ensureActionWritable(root.year) || editor.value) return
  const lines = insertClauseAtTop(root.executionLines)
  if (!updateRecord([{ rowId: id, field: 'executionLines', value: lines }])) return
  const row = gridRows.value.find((item) => item.sourceId === id && item.execution?.id === lines[0]!.id)
  if (!row) return
  const clearedFilters = await sheet.value?.revealRow(row.id, 'paymentClause')
  if (clearedFilters) saveMessage.value = '已清除筛选并定位到新增支付条款。'
  // Open the new clause's text cell in place instead of a dialog so the row behaves like every other cell.
  await sheet.value?.beginEdit(row.id, 'paymentClause')
}

function removeClause(id: string, clauseId: string): void {
  const root = draft.rows.value.find((row) => row.id === id)
  const target = root?.executionLines.find((line) => line.id === clauseId && line.active)
  if (!root || !target || !ensureActionWritable(root.year)) return
  if (!root.executionLines.some((line) => line.active && line.id !== clauseId)) {
    error.value = '每份合同至少保留一条支付条款。'
    return
  }
  if (target.paymentStatus === 'PAID') {
    error.value = '已支付的条款无法删除。'
    return
  }
  const lines = root.executionLines.flatMap((line) => line.id !== clauseId ? [line]
    : line.version ? [{ ...line, active: false }] : [])
  updateRecord([{ rowId: id, field: 'executionLines', value: lines }])
}

function removeContract(id: string): void {
  const root = draft.rows.value.find((row) => row.id === id)
  if (!root || !ensureActionWritable(root.year)) return
  const references = [
    [root.referenceCounts.budgetProjects, '预算明细'], [root.referenceCounts.paymentAllocations, '支付分摊'],
    [root.referenceCounts.incidents, '异常事项'],
  ].filter(([count]) => Number(count) > 0).map(([count, label]) => `${label}（${count}）`)
  if (references.length) {
    error.value = `该合同已被${references.join('、')}引用，无法删除。`
    return
  }
  if (root.version) updateRecord([{ rowId: id, field: 'active', value: false }])
  else {
    clearSaveNotices()
    draft.removeInsertedRow(id)
  }
}

async function openField(row: ContractGridRow, key: ContractColumnKey): Promise<void> {
  if (editor.value) return
  const input = editFields[key]
  const allowed = canWriteRow(row.sourceId)
  if ((!allowed && input.kind !== 'department' && input.kind !== 'multiline') ||
      ((input.area === 'clause' || input.area === 'line') && !row.execution)) return
  editorClose.value = document.activeElement instanceof HTMLElement ? document.activeElement : null
  editor.value = { key, row, allowed }
  if (input.kind === 'department') {
    editorChoices.value = departmentChoices.value
    return
  }
  if (!(key in dictionaries)) return
  const type = dictionaries[key as keyof typeof dictionaries]
  const cacheKey = `${row.year}:${type}`
  const cached = dictionaryChoices.get(cacheKey)
  if (cached) {
    editorChoices.value = cached
    return
  }
  const controller = new AbortController()
  editorRequest = controller
  editorOptionsLoading.value = true
  try {
    const options = await fetchContractDictionary(type, row.year, controller.signal)
    const choices = Object.fromEntries(options.map((item) => [item.code, item.labelRaw]))
    if (!controller.signal.aborted) {
      dictionaryChoices.set(cacheKey, choices)
      editorChoices.value = choices
    }
  } catch {
    if (!controller.signal.aborted) editorOptionsError.value = '字典暂时无法读取，请关闭后重试。'
  } finally {
    if (!controller.signal.aborted) editorOptionsLoading.value = false
  }
}

function activateField(row: SheetRow, column: string): void {
  // Every writable column edits in place through the sheet overlay; only the department picker
  // still needs the dialog because it has no inline control.
  if (Object.hasOwn(editFields, column) && editFields[column as ContractColumnKey].kind === 'department') {
    void openField(row as ContractGridRow, column as ContractColumnKey)
  }
}


function applyField(value: string | number | null): void {
  const current = editor.value
  if (!current || current === 'create' || !hasActiveGrant() || !editorEditable.value) return
  const root = draft.rows.value.find((row) => row.id === current.row.sourceId)
  if (!root) return
  const input = editFields[current.key]
  if (typeof value === 'string' && current.key in dictionaries && editorChoices.value[value]) {
    dictionaryLabels.value = { ...dictionaryLabels.value, [`${current.key}:${value}`]: editorChoices.value[value] }
  }
  switch (input.area) {
    case 'root':
      updateRecord([{ rowId: root.id, field: input.field, value: input.field === 'name' ? String(value).trim() : value }])
      break
    case 'details':
      updateRecord([{ rowId: root.id, field: 'details', value: { ...root.details, [input.field]: value } }])
      break
    default: {
      const original = draft.baseline.value.find((row) => row.id === root.id)?.executionLines.find((line) => line.id === current.row.execution?.id)
      const lines = root.executionLines.map((line) => line.id !== current.row.execution?.id || !line.active ? line
        : input.area === 'clause'
          ? { ...line, clause: { ...line.clause, [input.field]: value } }
          : editTaxBasis(line, original, input.field, value == null ? null : String(value)))
      updateRecord([{ rowId: root.id, field: 'executionLines', value: lines }])
    }
  }
  closeEditor()
}

const columns = buildContractColumnDefs({
  add: addClause,
  removeContract,
  removeClause,
  edit: openField,
  canShowActions: () => canEdit.value,
})

function applyUpdates(updates: ContractCellUpdate[]): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  const required = updates.find((update) => (update.field === 'name' || update.field === 'contractNumber')
    && !String(update.value ?? '').trim())
  if (required) {
    error.value = `${required.field === 'name' ? '合同名称' : '合同编号'}不能为空。`
    return
  }
  const routed = routeCellUpdates(updates)
  if (!routed) {
    error.value = '该单元格当前不可编辑。'
    return
  }
  saveMessage.value = ''
  saveConfirmed.value = false
  rememberDictionaryLabels(updates)
  const result = draft.applyChanges(routed)
  if (result.limitExceeded) {
    error.value = draft.changedRowLimitError.value ?? '一次最多保存 100 个聚合根。'
    return
  }
  if (result.retryInvalidated) {
    error.value = '上一次保存结果未知；草稿已变更，旧的重试键已作废，请重新保存。'
  }
  if (result.applied) pasteErrors.value = []
}

async function showConflict(problem: ContractApiProblemError, year: number): Promise<void> {
  const localRows = draft.changedRows.value.filter((row) => row.year === year)
  if (localRows.length === 0) return
  try {
    const serverRows = await fetchContractServerRows(year)
    const serverById = new Map(serverRows.map((row) => [row.id, row]))
    draft.setConflict({
      code: problem.problem.code ?? 'VERSION_CONFLICT',
      message: '服务器未指出具体冲突记录；以下展示所有未保存行及其服务器当前值。草稿已保留，未自动覆盖。',
      comparisons: localRows.map((local) => {
        const server = serverById.get(local.id) ?? null
        return { local, server, detailDifferences: server ? compareContractClauses(local, server) : [] }
      }),
    })
  } catch (reason) {
    error.value = reason instanceof Error ? reason.message : '保存冲突后无法读取服务器当前值。'
  }
}

async function save(): Promise<void> {
  if (saving.value || !sheetEditable.value || !hasActiveGrant() || !draft.isDirty.value) return
  if (!draft.canSave.value) {
    error.value = draft.changedRowLimitError.value ?? '一次最多保存 100 个聚合根。请撤销部分修改、放弃草稿，或先保存当前 100 行后再继续。'
    return
  }
  const missingPaymentDate = draft.changedRows.value.some((row) => row.active && openYears.value.has(row.year)
    && row.executionLines.some((line) => line.active && line.clause?.paymentStatus === 'PAID' && !line.clause.paymentDate))
  if (missingPaymentDate) {
    error.value = '已支付条款须填写支付日期。'
    return
  }
  saving.value = true
  error.value = ''
  saveMessage.value = ''
  saveConfirmed.value = false
  const byYear = new Map<number, ContractSheetItem[]>()
  for (const item of draft.changedRows.value) {
    const group = byYear.get(item.year) ?? []
    group.push(item)
    byYear.set(item.year, group)
  }
  const key = draft.startSave()
  let savedYears = 0
  let savingYear = 0
  const closedYears: number[] = []
  try {
    for (const [year, items] of byYear) {
      if (!hasActiveGrant()) throw new Error('编辑授权已到期，剩余草稿已保留。')
      savingYear = year
      if (openYears.value.has(year)) {
        try {
          const response = await saveContractSheet(year, items, draft.baseline.value, `${key}-${year}`)
          const replacedIds = new Map<string, string>()
          for (const item of items) {
            if (item.version) continue
            const saved = response.items.find((row) => item.contractNumber === row.contractNumber)
            if (!saved) throw new Error('暂时无法确认新增合同的保存结果，草稿已保留。')
            replacedIds.set(item.id, saved.id)
          }
          draft.acceptSaved(response.items, replacedIds)
          savedYears++
          continue
        } catch (reason) {
          if (!(reason instanceof ContractApiProblemError) || reason.problem.code !== 'FISCAL_YEAR_NOT_WRITABLE') throw reason
          years.value = years.value.map((item) => item.year === year ? { ...item, status: 'CLOSED' } : item)
        }
      }
      closedYears.push(year)
    }
    draft.finishSave(closedYears.length ? 'rejected' : 'success')
    saveConfirmed.value = closedYears.length === 0
  } catch (reason) {
    if (reason instanceof ContractApiProblemError) {
      if (reason.status === 409 && reason.problem.code === 'OPTIMISTIC_LOCK_CONFLICT') {
        await showConflict(reason, savingYear)
        draft.finishSave('conflict')
      } else if (reason.status >= 500) {
        error.value = '暂时无法确认保存结果，剩余草稿已保留，可重试保存。'
        draft.finishSave('unknown')
      } else {
        error.value = reason.message
        draft.finishSave('rejected')
      }
    } else {
      error.value = reason instanceof Error ? reason.message : '保存连接中断，可重试保存。'
      draft.finishSave('unknown')
    }
  } finally {
    if (savedYears > 0 && savedYears < byYear.size) saveMessage.value = `已保存 ${savedYears} 个年度的变更，剩余草稿仍可处理。`
    if (closedYears.length) {
      const message = `${closedYears.join('、')} 年度已关闭，对应草稿已保留。`
      error.value = [error.value, message].filter(Boolean).join(' ')
    }
    saving.value = false
  }
}

function discardDraft(): void {
  closeEditor()
  sheet.value?.discardPendingEdit()
  draft.discard()
}

onMounted(() => {
  unregisterUnsavedChangesGuard = registerUnsavedChangesGuard(() => draft.isDirty.value || pendingEdit.value)
  if (!canView.value) return
  void loadYears().then(loadSheet).catch((reason: unknown) => {
    error.value = reason instanceof Error ? reason.message : '合同台账暂时无法读取。'
  })
})

onBeforeUnmount(() => {
  activeLoad?.abort()
  editorRequest?.abort()
  unregisterUnsavedChangesGuard?.()
})
</script>

<template>
  <section v-if="canView" data-testid="contract-sheet" class="sheet-page" aria-label="合同履约表">
    <SheetPageHeader
      title="合同履约表"
      description="查看全部年度合同。双击单元格或按 F2 编辑，支付与计提信息按条款维护。金额单位为元。"
      :grant-state="grantState"
      :can-request-edit="canEdit && openYears.size > 0"
      :editable="sheetEditable"
      :dirty="draft.isDirty.value"
      :pending-edit="pendingEdit"
      :saving="saving"
      :save-disabled="saveDisabled"
      @request-edit="emit('requestEdit')"
      @save="save"
      @discard="discardDraft"
    >
      <button v-if="sourceReturnTarget" type="button" class="platform-button" data-testid="source-return" @click="returnToIncidents">返回异常事项</button>
      <button v-if="canEdit" type="button" class="platform-button" :disabled="loading || saving" @click="requestNewContract">＋ 新增合同</button>
      <details v-if="years.length" class="export-menu">
        <summary class="platform-button">导出整表</summary>
        <div><section v-for="year in years" :key="year.year"><strong>{{ year.year }}年</strong>
          <a :href="`/api/v1/business-exports/contract-years/${year.year}`">业务整表</a>
          <a :href="`/api/v1/import-export/contract-years/${year.year}/export`">可回导工作簿</a>
        </section></div>
      </details>
    </SheetPageHeader>
    <dl v-if="sheetReady" class="sheet-stats">
      <div><dt>合同数</dt><dd>{{ visibleContracts.length }}</dd></div>
      <div><dt>支付条款</dt><dd>{{ gridRows.filter((row) => row.execution).length }}</dd></div>
      <div><dt>金额单位</dt><dd>元</dd></div>
    </dl>
    <p v-if="error" class="sheet-message is-error" role="alert">{{ error }}</p>
    <p v-if="saveMessage" class="sheet-message" role="status">{{ saveMessage }}</p>
    <p v-if="sourceLocationMessage" class="sheet-message is-warning" role="status" data-testid="contract-source-location">{{ sourceLocationMessage }}</p>
    <p v-if="loading" class="sheet-message" role="status">正在读取合同台账。</p>
    <p v-if="sheetReady && years.some((year) => year.status === 'CLOSED')" class="sheet-message is-warning" role="status">已关闭年度的合同只能查看。</p>

    <BusinessSheet
      v-if="sheetReady"
      ref="sheet"
      :rows="gridRows"
      title="合同履约整表（全部年度）"
      search-placeholder="搜索合同编号或名称"
      empty-message="暂无合同记录，开启编辑后点击“新增合同”录入。"
      :compact-pinned="['serial', 'contractNumber', 'name']"
      :refresh-on-model-columns="['actions']"
      :row-height="72"
      keep-groups-on-sort
      :column-defs="columns"
      :clipboard-columns="clipboardColumns"
      :preserve-row-ids="true"
      :year="0"
      :dirty="draft.isDirty.value"
      :changed-rows="draft.changedRows.value.length"
      :validation-count="draft.validationErrors.value.length"
      :version="draft.rows.value[0]?.version"
      :save-confirmed="saveConfirmed"
      :saving="saving"
      :save-disabled="saveDisabled"
      :editable="interactiveEditable"
      :has-active-grant="hasActiveGrant"
      :paste-errors="pasteErrors"
      :conflict="draft.conflict.value"
      @updates="applyUpdates"
      @activate-cell="activateField"
      @paste-errors="pasteErrors = $event"
      @close-conflict="draft.conflict.value = null"
    />
    <ContractEditDialog v-if="editor"
      :field="editor === 'create' ? undefined : editFields[editor.key]"
      :initial-value="editor === 'create' ? undefined : editFieldValue(editor.row, editFields[editor.key])"
      :years="openYearOptions"
      :editable="editorEditable"
      :renew="editorAllowed && grantState === 'expired'"
      :choices="editorChoices"
      :options-loading="editorOptionsLoading"
      :options-error="editorOptionsError"
      :ownership-options="createScopes"
      :ownership-required="needsCreateScope"
      @close="closeEditor" @dirty="editorDirty = $event" @request-edit="emit('requestEdit')"
      @create="createContract" @apply="applyField"
    />
  </section>
</template>

<style scoped>
:deep(.contract-cell-link) { display: block; max-width: 100%; padding: 1px 3px; border: 0; background: transparent; color: #254e89; font: inherit; cursor: pointer; white-space: nowrap; text-align: left; }
:deep(.contract-cell-link:hover) { text-decoration: underline; }
:deep(.contract-cell-link.is-add) { font-weight: 700; }
:deep(.contract-cell-link.is-danger) { color: #a12a27; }
:deep(.contract-cell-control) { display: block; max-width: 100%; overflow: hidden; }
:deep(.contract-row-actions) { display: flex; min-height: 70px; flex-direction: column; flex-wrap: nowrap; justify-content: center; align-items: flex-start; line-height: 18px; }
.export-menu { position: relative; }.export-menu summary { list-style: none; cursor: pointer; }.export-menu > div { position: absolute; z-index: 15; right: 0; top: calc(100% + 6px); min-width: 19rem; border: 1px solid var(--platform-line); padding: .75rem; background: #fff; box-shadow: 0 .5rem 1.5rem rgb(20 40 80 / 18%); }.export-menu section { display: grid; grid-template-columns: 5rem 1fr 1fr; gap: .6rem; align-items: center; padding: .35rem 0; }.export-menu a { color: #254e89; font-weight: 700; white-space: nowrap; }
</style>

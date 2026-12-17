<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import SheetPageHeader from '@/components/business-sheet/SheetPageHeader.vue'
import type { PasteValidationError, SheetCellUpdate, SheetClipboardColumn } from '@/components/business-sheet/useGridClipboard'
import { registerUnsavedChangesGuard } from '@/app/router'
import { useEditGrant } from '@/app/useEditGrant'
import { useSheetDraft, type SheetRow } from '@/stores/sheetDraft'
import { useAuthStore } from '@/stores/auth'
import ContractEditDialog from './ContractEditDialog.vue'
import PaymentAllocationDrawer from '@/features/payment-allocation/PaymentAllocationDrawer.vue'
import type { PaymentAllocationContext } from '@/features/payment-allocation/usePaymentAllocationDrawer'
import { buildContractColumnDefs, editFields, type ContractColumnKey } from './contractColumns'
import { blankContract, buildContractGridRows, compareContractClauses, dictionaries, editFieldValue, editTaxBasis, insertClauseAtTop, listContractLabels, ownershipChoices, type ContractGridRow } from './contractRows'
import {
  ContractApiProblemError,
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

type ContractClipboardColumn = Omit<SheetClipboardColumn<ContractSheetItem>, 'field' | 'isEditable'> & {
  field: string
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
const allocationContext = ref<PaymentAllocationContext | null>(null)
const editorDirty = ref(false)
const editorChoices = ref<Record<string, string>>({})
const editorOptionsLoading = ref(false)
const editorOptionsError = ref('')
const editorClose = ref<HTMLElement | null>(null)
let editorRequest: AbortController | null = null
const dictionaryChoices = new Map<string, Record<string, string>>()
const pendingEdit = computed(() => editorDirty.value || (sheet.value?.hasPendingEdit() ?? false))
const dictionaryLabels = ref<Record<string, string>>({})
const openYears = computed(() => new Set(years.value.filter((year) => year.status === 'OPEN').map((year) => year.year)))
const openYearOptions = computed(() => [...openYears.value].sort((a, b) => b - a))
const gridRows = computed(() => buildContractGridRows(draft.rows.value, openYears.value, dictionaryLabels.value))
const rowYears = computed(() => new Map(draft.rows.value.map((row) => [row.id, row.year])))
let activeLoad: AbortController | null = null
let loadSequence = 0
let unregisterUnsavedChangesGuard: (() => void) | null = null

const canView = computed(() => auth.currentUser?.permissions.includes('CONTRACT_VIEW') ?? false)
const canEdit = computed(() => auth.currentUser?.permissions.includes('CONTRACT_EDIT') ?? false)
const canViewAllocation = computed(() => (auth.currentUser?.permissions.includes('BUDGET_VIEW') ?? false) && canView.value)
const canEditAllocation = computed(() => auth.currentUser?.permissions.includes('BUDGET_EDIT') ?? false)
const sheetEditable = computed(() => sheetReady.value && canEdit.value && grantState.value === 'active' && openYears.value.size > 0)
const interactiveEditable = computed(() => sheetEditable.value && !saving.value)
const createScopes = computed(() => ownershipChoices(auth.currentUser?.dataScope))
const needsCreateScope = computed(() => auth.currentUser?.dataScope.kind !== 'ALL')
const editorAllowed = computed(() => editor.value === 'create' || !!editor.value?.allowed)
const editorEditable = computed(() => editorAllowed.value && interactiveEditable.value
  && (editor.value === 'create' || openYears.value.has(editor.value?.row.year ?? 0)))
const visibleContracts = computed(() => draft.rows.value.filter((row) => row.active))
const saveDisabled = computed(() => saving.value || !sheetEditable.value || !draft.canSave.value || draft.validationErrors.value.length > 0)

const clipboardColumns: ContractClipboardColumn[] = [
  { field: 'counterparty', label: '供应商/相对方', kind: 'text', nullable: true },
  { field: 'expirationDate', label: '到期日', kind: 'date', nullable: true },
  { field: 'totalAmountCents', label: '合同总价', kind: 'money', nullable: true },
]
const editableFields = new Set(clipboardColumns.map((column) => column.field))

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
    dictionaryLabels.value = labels
    draft.setBaseline(rows)
    sheetReady.value = true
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
  if (!root || !canWriteRow(id) || editor.value) return
  const lines = insertClauseAtTop(root.executionLines)
  if (!updateRecord([{ rowId: id, field: 'executionLines', value: lines }])) return
  const row = gridRows.value.find((item) => item.sourceId === id && item.execution?.id === lines[0]!.id)
  if (!row) return
  const opened = openField(row, 'paymentClause')
  const clearedFilters = await sheet.value?.revealRow(row.id, 'paymentClause')
  if (clearedFilters) saveMessage.value = '已清除筛选并定位到新增支付条款。'
  await opened
}

function removeClause(id: string, clauseId: string): void {
  const root = draft.rows.value.find((row) => row.id === id)
  const target = root?.executionLines.find((line) => line.id === clauseId && line.active)
  if (!root || !target || !canWriteRow(id)) return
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
  if (!root || !canWriteRow(id)) return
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
  if (Object.hasOwn(editFields, column)) void openField(row as ContractGridRow, column as ContractColumnKey)
}

function openAllocation(row: ContractGridRow): void {
  if (!canViewAllocation.value || row.execution?.paymentStatus !== 'PAID') return
  allocationContext.value = { side: 'source', contractYear: row.year, executionLineId: row.execution.id }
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
  canEdit: () => interactiveEditable.value,
  openAllocation,
  canViewAllocation: () => canViewAllocation.value,
})

function applyUpdates(updates: Array<{ rowId: string; field: string; value: unknown }>): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  if (updates.some((update) => !editableFields.has(update.field) || !openYears.value.has(rowYears.value.get(update.rowId) ?? -1))) return
  saveMessage.value = ''
  saveConfirmed.value = false
  const result = draft.applyChanges(updates as SheetCellUpdate<ContractSheetItem>[])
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
      <button v-if="canEdit" type="button" class="platform-button" :disabled="!interactiveEditable" @click="newContract">＋ 新增合同</button>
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
      keep-groups-on-sort
      :column-defs="columns"
      :clipboard-columns="clipboardColumns"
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
    <PaymentAllocationDrawer v-if="allocationContext" :context="allocationContext"
      :can-edit="canEditAllocation" :has-active-grant="hasActiveGrant"
      @close="allocationContext = null" @request-edit="emit('requestEdit')"
      @saved="saveMessage = '支付分摊已更新。'" />
  </section>
</template>

<style scoped>
:deep(.contract-cell-link) { display: inline-block; max-width: 100%; padding: 0 3px; border: 0; background: transparent; color: #254e89; font: inherit; cursor: pointer; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; text-align: left; }
:deep(.contract-cell-link:hover) { text-decoration: underline; }
:deep(.contract-cell-link.is-danger) { color: #a12a27; }
:deep(.contract-cell-control) { display: block; max-width: 100%; overflow: hidden; }
:deep(.contract-row-actions) { display: flex; flex-wrap: wrap; align-content: center; min-height: 34px; column-gap: 4px; line-height: 15px; }
.export-menu { position: relative; }.export-menu summary { list-style: none; cursor: pointer; }.export-menu > div { position: absolute; z-index: 15; right: 0; top: calc(100% + 6px); min-width: 19rem; border: 1px solid var(--platform-line); padding: .75rem; background: #fff; box-shadow: 0 .5rem 1.5rem rgb(20 40 80 / 18%); }.export-menu section { display: grid; grid-template-columns: 5rem 1fr 1fr; gap: .6rem; align-items: center; padding: .35rem 0; }.export-menu a { color: #254e89; font-weight: 700; white-space: nowrap; }
</style>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import type { ColDef } from 'ag-grid-community'
import type { BudgetProject, ContractOption } from '@/api/generated/types.gen'
import { ownershipChoices } from '@/app/dataScopeOwnership'
import { registerUnsavedChangesGuard } from '@/app/router'
import { useEditGrant } from '@/app/useEditGrant'
import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import SheetPageHeader from '@/components/business-sheet/SheetPageHeader.vue'
import type { PasteValidationError, SheetClipboardColumn } from '@/components/business-sheet/useGridClipboard'
import type { SheetConflictDetail } from '@/stores/sheetDraft'
import { useAuthStore } from '@/stores/auth'
import { formatYuanAmount } from '@/utils/money'
import BudgetContractPicker from './BudgetContractPicker.vue'
import BudgetProjectCreateDialog from './BudgetProjectCreateDialog.vue'
import PaymentAllocationDrawer from '@/features/payment-allocation/PaymentAllocationDrawer.vue'
import type { PaymentAllocationContext } from '@/features/payment-allocation/usePaymentAllocationDrawer'
import { budgetDetailColumnDefs } from './budgetColumns'
import { buildBudgetDetailGridRows, listBudgetCategoryBranches, normalizeBudgetProjectCategories, type BudgetCategoryBranch, type BudgetDetailGridRow } from './budgetRows'
import { ApiProblemError, fetchBudgetDetailServerRows, saveBudgetDetailProjects, type BudgetWarning } from './budgetApi'
import { budgetDetailEditableFields, budgetProjectEditableFields, useBudgetDetailDraft } from './useBudgetDetailDraft'

interface FiscalYear { year: number; status: 'OPEN' | 'CLOSED'; version: string }

const auth = useAuthStore()
const emit = defineEmits<{ requestEdit: []; manageYears: [] }>()
const { state: grantState, hasActiveGrant } = useEditGrant()
const sheet = ref<InstanceType<typeof BusinessSheet>>()
const years = ref<FiscalYear[]>([])
const selectedYear = ref(2026)
const loading = ref(false)
const sheetReady = ref(false)
const saving = ref(false)
const error = ref('')
const saveConfirmed = ref(false)
const warnings = ref<BudgetWarning[]>([])
const pasteErrors = ref<PasteValidationError[]>([])
const categories = ref<BudgetCategoryBranch[]>([])
const contractOptionCache = ref<ContractOption[]>([])
const createBranch = ref<BudgetCategoryBranch | null>(null)
const contractPickerProjectId = ref<string | null>(null)
const allocationContext = ref<PaymentAllocationContext | null>(null)
const sourceLocationMessage = ref('')
const sourceReturnTarget = ref(readIncidentReturnTarget())
const draft = useBudgetDetailDraft()
let activeLoad: AbortController | null = null
let loadSequence = 0
let unregisterUnsavedChangesGuard: (() => void) | null = null

const canView = computed(() => auth.currentUser?.permissions.includes('BUDGET_VIEW') ?? false)
const canEdit = computed(() => auth.currentUser?.permissions.includes('BUDGET_EDIT') ?? false)
const canManageYears = computed(() => auth.currentUser?.permissions.includes('YEAR_MANAGE') ?? false)
const canViewAllocation = computed(() => canView.value && (auth.currentUser?.permissions.includes('CONTRACT_VIEW') ?? false))
const canEditAllocation = computed(() => canEdit.value)
const selectedYearStatus = computed(() => years.value.find((item) => item.year === selectedYear.value)?.status)
const sheetEditable = computed(() => sheetReady.value && canEdit.value && grantState.value === 'active' && selectedYearStatus.value === 'OPEN')
const interactiveEditable = computed(() => sheetEditable.value && !saving.value)
const pendingEdit = computed(() => sheet.value?.hasPendingEdit() ?? false)
const saveDisabled = computed(() => saving.value || !sheetReady.value || !sheetEditable.value || !draft.canSave.value)
const gridRows = computed(() => buildBudgetDetailGridRows(categories.value, draft.projects.value))
const categoryCounts = computed(() => ({
  expenses: new Set(categories.value.map((branch) => branch.expense.code)).size,
  primary: new Set(categories.value.map((branch) => branch.primary.code)).size,
  secondary: new Set(categories.value.flatMap((branch) => branch.secondary ? [branch.secondary.code] : [])).size,
  projects: draft.projects.value.filter((project) => project.active).length,
  details: draft.projects.value.flatMap((project) => project.contractDetails).filter((detail) => detail.active).length,
}))
const createScopes = computed(() => ownershipChoices(auth.currentUser?.dataScope))
const needsCreateScope = computed(() => auth.currentUser?.dataScope.kind !== 'ALL')
const createIsCapital = computed(() => isCapitalCategory(createBranch.value))
const contractOptions = computed<ContractOption[]>(() => {
  const options = new Map(contractOptionCache.value.map((option) => [option.id, option]))
  for (const project of draft.projects.value) for (const detail of project.contractDetails) {
    if (!detail.active || !detail.contractNumber || !detail.contractName) continue
    options.set(detail.contractId, { id: detail.contractId, year: detail.contractFiscalYear,
      contractNumber: detail.contractNumber, name: detail.contractName, active: true, version: '' })
  }
  return [...options.values()]
})

function openProjectDialog(row: BudgetDetailGridRow): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  const branch = categories.value.find((item) => item.primary.code === row.primaryKey && (item.secondary?.code ?? '') === row.secondaryKey)
  if (!branch) return
  if (needsCreateScope.value && !createScopes.value.length) {
    error.value = '当前账号没有可用于新建预算项目的数据归属。'
    return
  }
  createBranch.value = branch
}
function openContractPicker(projectId: string): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  const project = draft.projects.value.find((item) => item.id === projectId)
  if (project?.modelVersion === 'DETAIL') contractPickerProjectId.value = projectId
}
function openAllocation(row: BudgetDetailGridRow): void {
  if (!canViewAllocation.value || !row.detailId) return
  allocationContext.value = { side: 'target', budgetYear: selectedYear.value, detailId: row.detailId }
}
const gridColumns = computed(() => budgetDetailColumnDefs.map((column) => {
  const field = column.field ?? column.colId
  if (field === 'primaryCategoryCode' || field === 'secondaryCategoryCode') return {
    ...column,
    cellRendererParams: { ...(column.cellRendererParams as object ?? {}), canAddProject: () => interactiveEditable.value,
      onAddProject: (row: BudgetDetailGridRow) => openProjectDialog(row) },
  }
  if (field === 'contractNumber') return { ...column, cellRendererParams: {
    canAddDetail: () => interactiveEditable.value, onAddDetail: (projectId: string) => openContractPicker(projectId),
  } }
  if (field === 'allocationActions') return { ...column, cellRendererParams: {
    canViewAllocation: () => canViewAllocation.value,
    onOpenAllocation: openAllocation,
  } }
  return column
}))

const clipboardColumns: SheetClipboardColumn<BudgetDetailGridRow>[] = [
  { field: 'primaryCategoryCode', label: '项目一级分类', kind: 'dictionary', readOnly: true },
  { field: 'secondaryCategoryCode', label: '项目二级分类', kind: 'dictionary', readOnly: true, nullable: true },
  { field: 'projectName', label: '项目/事项名称', kind: 'text', projectScoped: true },
  { field: 'itCategoryCode', label: 'IT 分类', kind: 'dictionary', nullable: true, projectScoped: true },
  { field: 'businessGroupName', label: '组别', kind: 'text', nullable: true, projectScoped: true },
  { field: 'ownerName', label: '负责人', kind: 'text', nullable: true, projectScoped: true },
  { field: 'stockStatusCode', label: '存量/新增', kind: 'text', nullable: true, projectScoped: true },
  { field: 'previousYearExecutedCents', label: '上一年度已执行金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'projectAmountCents', label: '项目金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'approvalAmountCents', label: '立项金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'annualExpectedExpenditureCents', label: '本年度预计支出', kind: 'money', readOnly: true, projectScoped: true },
  { field: 'quarterOneTotalCents', label: '一季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterTwoTotalCents', label: '二季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterThreeTotalCents', label: '三季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterFourTotalCents', label: '四季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'budgetAmountDescription', label: '预算金额说明', kind: 'text', nullable: true, projectScoped: true },
  { field: 'fixedAssetBudgetExcludingTaxCents', label: '固定资产预算金额（不含税）', kind: 'money', nullable: true, projectScoped: true },
  { field: 'fixedAssetBudgetDescription', label: '固定资产预算说明', kind: 'text', nullable: true, projectScoped: true },
  { field: 'fixedAssetExecutedCents', label: '固定资产执行金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'remarks', label: '备注', kind: 'text', nullable: true, projectScoped: true },
  { field: 'projectStartDate', label: '项目开始时间', kind: 'date', nullable: true, projectScoped: true },
  { field: 'expectedAcceptanceDate', label: '预计验收时间', kind: 'date', nullable: true, projectScoped: true },
  { field: 'contractNumber', label: '合同编号', kind: 'contract', readOnly: true },
  { field: 'contractName', label: '合同名称', kind: 'text', readOnly: true },
  { field: 'paymentStatusCode', label: '支付状态', kind: 'dictionary', dictionaryValues: ['PAID', 'ACCRUED'],
    dictionaryLabels: { 已支付: 'PAID', 已计提: 'ACCRUED' }, isEditable: (row) => !!row.detailId },
  { field: 'paymentDate', label: '支付日期', kind: 'date', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'paymentAmountCents', label: '支付金额', kind: 'money', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'includedInAnnualBudgetCents', label: '纳入当年预算金额', kind: 'money', readOnly: true },
  { field: 'writeOffAmountCents', label: '核销金额', kind: 'money', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'writeOffDate', label: '核销时间', kind: 'date', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'executionRemarks', label: '预算执行备注', kind: 'text', nullable: true, isEditable: (row) => !!row.detailId },
]
const warningText: Record<BudgetWarning['code'], string> = { QUARTER_TOTAL_MISMATCH: '四个季度金额之和与本年度预计支出不一致。' }
const businessErrors: Record<string, string> = {
  BUDGET_CONTRACT_UNAVAILABLE: '所选合同已停用、待完善或超出您的数据权限，请重新选择。',
  DATA_SCOPE_DENIED: '该预算项目或关联合同超出您的数据权限范围。',
  FISCAL_YEAR_NOT_WRITABLE: '该年度已关闭，未保存草稿已保留。',
  EDIT_GRANT_REQUIRED: '编辑授权已到期，草稿已保留，请重新授权后保存。',
  BUDGET_MODEL_VERSION_MISMATCH: '该历史预算尚未显式转换为新版明细模型，当前不能写入合同明细。',
  BUDGET_WRITE_OFF_RULE_PENDING: '核销金额超过本行支付金额的规则仍待业务确认，本次未保存。',
  BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS: '该预算明细已有有效支付分摊。请先打开“支付分摊”停用有效分摊，再改绑合同、停用明细或切换支付状态。',
  IDEMPOTENCY_KEY_REUSED: '请求键已绑定其他保存内容，请重新保存。',
}

function isCapitalCategory(branch: BudgetCategoryBranch | null): boolean {
  return !!branch && (/资本/.test(branch.expense.labelRaw) || /^\s*[4-7](?:[.、\s]|$)/.test(branch.primary.labelRaw)
    || /(?:^|_)[4-7](?:_|$)/.test(branch.primary.code))
}
function hasUnsavedChanges(): boolean { return draft.isDirty.value || pendingEdit.value || !!createBranch.value || !!contractPickerProjectId.value }
function discardDraft(): void {
  sheet.value?.discardPendingEdit(); createBranch.value = null; contractPickerProjectId.value = null
  draft.discard(); pasteErrors.value = []; error.value = ''
}
async function loadYears(): Promise<void> {
  const response = await fetch('/api/v1/fiscal-years', { credentials: 'same-origin' })
  if (!response.ok) throw new Error('年度列表暂时无法读取。')
  years.value = (await response.json() as FiscalYear[]).sort((left, right) => left.year - right.year)
  if (!years.value.some((item) => item.year === selectedYear.value) && years.value.length) selectedYear.value = years.value[0]!.year
}
function clearSheetForLoad(): void {
  sheetReady.value = false; draft.setBaseline([]); categories.value = []; contractOptionCache.value = []
  createBranch.value = null; contractPickerProjectId.value = null; saveConfirmed.value = false; warnings.value = []; pasteErrors.value = []
}
function isCurrentLoad(sequence: number, year: number, controller: AbortController): boolean {
  return loadSequence === sequence && selectedYear.value === year && activeLoad === controller && !controller.signal.aborted
}
function requestedProjectId(): string | null {
  const params = new URLSearchParams(window.location.search)
  const id = params.get('projectId')
  return params.get('from') === 'incidents' && id && /^[0-9a-f-]{36}$/i.test(id) ? id : null
}
function readIncidentReturnTarget(): string | null {
  const params = new URLSearchParams(window.location.search)
  const target = params.get('returnTo')
  return params.get('from') === 'incidents' && target && (target === '/incidents' || target.startsWith('/incidents?')) ? target : null
}
function returnToIncidents(): void {
  if (!sourceReturnTarget.value) return
  window.history.pushState({}, '', sourceReturnTarget.value)
  window.dispatchEvent(new PopStateEvent('popstate'))
}
async function revealRequestedProject(): Promise<void> {
  const projectId = requestedProjectId()
  if (!projectId) return
  await nextTick()
  const row = gridRows.value.find((item) => item.sourceId === projectId)
  if (!row) {
    sourceLocationMessage.value = '未在当前年度和权限范围内找到该预警对应的预算项目。'
    return
  }
  sourceLocationMessage.value = `已定位预算项目：${row.projectName}`
  await sheet.value?.revealRow(row.id, 'projectName')
}
async function loadSheet(): Promise<void> {
  if (!canView.value) return
  activeLoad?.abort(); const controller = new AbortController(); activeLoad = controller
  const sequence = ++loadSequence; const year = selectedYear.value
  clearSheetForLoad(); loading.value = true; error.value = ''
  try {
    if (!years.value.length) return
    const [projects, branches] = await Promise.all([fetchBudgetDetailServerRows(year, controller.signal), listBudgetCategoryBranches(year, controller.signal)])
    if (!isCurrentLoad(sequence, year, controller)) return
    categories.value = branches
    draft.setBaseline(normalizeBudgetProjectCategories(projects))
    sheetReady.value = true
    await revealRequestedProject()
  } catch (reason) {
    if (isCurrentLoad(sequence, year, controller)) error.value = reason instanceof Error ? reason.message : '预算整表暂时无法读取。'
  } finally { if (isCurrentLoad(sequence, year, controller)) loading.value = false }
}
function requestYearChange(requested: number): void {
  if (requested === selectedYear.value || (hasUnsavedChanges() && !window.confirm('切换年度会放弃当前未保存草稿，是否继续？'))) return
  clearSheetForLoad(); selectedYear.value = requested; void loadSheet()
}
function applyUpdates(updates: Array<{ rowId: string; field: string; value: unknown }>): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  if (updates.some((update) => !budgetProjectEditableFields.has(update.field as never) && !budgetDetailEditableFields.has(update.field as never))) return
  const result = draft.applyGridUpdates(updates)
  if (result.limitExceeded) error.value = draft.changedProjectLimitError.value ?? '一次最多保存 100 个预算项目。'
  else if (result.retryInvalidated) error.value = '上一次保存结果未知；草稿已变更，旧的重试键已作废，请重新保存。'
  if (result.applied) { pasteErrors.value = []; saveConfirmed.value = false }
}
function createProject(value: { projectName: string; businessGroupName: string | null; ownerName: string | null;
  ownershipKey: string; projectStartDate: string | null; expectedAcceptanceDate: string | null }): void {
  const branch = createBranch.value
  if (!branch || !interactiveEditable.value || !hasActiveGrant()) return
  const ownership = createScopes.value.find((item) => item.key === value.ownershipKey)
  if (needsCreateScope.value && !ownership) return
  const id = draft.insertProject({ year: selectedYear.value, projectName: value.projectName,
    primaryCategoryCode: branch.primary.code, secondaryCategoryCode: branch.secondary?.code ?? null,
    businessGroupName: value.businessGroupName, ownerName: value.ownerName,
    projectStartDate: value.projectStartDate, expectedAcceptanceDate: value.expectedAcceptanceDate,
    ...(ownership ? { [ownership.field]: ownership.id } : {}) })
  if (!id) { error.value = draft.changedProjectLimitError.value ?? '无法添加预算项目草稿。'; return }
  createBranch.value = null; saveConfirmed.value = false
  void nextTick(() => sheet.value?.revealRow(`project:${id}`, 'projectName'))
}
function selectContract(option: ContractOption): void {
  const projectId = contractPickerProjectId.value
  if (!projectId || !interactiveEditable.value || !hasActiveGrant()) return
  const detailId = draft.insertDetail(projectId, option)
  if (!detailId) { error.value = draft.changedProjectLimitError.value ?? '无法添加合同明细草稿。'; return }
  if (!contractOptionCache.value.some((item) => item.id === option.id)) contractOptionCache.value = [...contractOptionCache.value, option]
  contractPickerProjectId.value = null; saveConfirmed.value = false
  void nextTick(() => sheet.value?.revealRow(detailId, 'paymentStatusCode'))
}

const detailConflictFields = [['支付状态', 'paymentStatusCode', false], ['支付日期', 'paymentDate', false],
  ['支付金额', 'paymentAmountCents', true], ['核销金额', 'writeOffAmountCents', true],
  ['核销时间', 'writeOffDate', false], ['预算执行备注', 'executionRemarks', false]] as const
function conflictValue(value: unknown, money: boolean): string {
  if (value == null || value === '') return '—'
  if (money && typeof value === 'string') return `${formatYuanAmount(value)} 元`
  return value === 'PAID' ? '已支付' : value === 'ACCRUED' ? '已计提' : String(value)
}
function compareDetails(local: BudgetProject, server: BudgetProject): SheetConflictDetail[] {
  const leftMap = new Map(local.contractDetails.map((detail) => [detail.id, detail]))
  const rightMap = new Map(server.contractDetails.map((detail) => [detail.id, detail])); const out: SheetConflictDetail[] = []
  for (const id of new Set([...leftMap.keys(), ...rightMap.keys()])) {
    const left = leftMap.get(id); const right = rightMap.get(id); const identity = left ?? right
    const title = [identity?.contractNumber, identity?.contractName].filter(Boolean).join(' ') || '合同明细'
    if (!left || !right) { out.push({ id: `${id}:record`, label: `${title} · 明细记录`, local: left ? '本地新增' : '本地已无此行', server: right ? '服务器存在' : '服务器已删除' }); continue }
    if (left.active !== right.active) out.push({ id: `${id}:active`, label: `${title} · 明细状态`, local: left.active ? '有效' : '已移除', server: right.active ? '有效' : '已移除' })
    for (const [label, field, money] of detailConflictFields) if (left[field] !== right[field]) out.push({
      id: `${id}:${field}`, label: `${title} · ${label}`, local: conflictValue(left[field], money), server: conflictValue(right[field], money),
    })
  }
  return out
}
async function showConflict(problem: ApiProblemError): Promise<void> {
  const localRows = [...draft.changedProjects.value]
  if (!localRows.length) return
  try {
    const serverRows = await fetchBudgetDetailServerRows(selectedYear.value); const byId = new Map(serverRows.map((project) => [project.id, project]))
    draft.setConflict({ code: problem.problem.code ?? 'OPTIMISTIC_LOCK_CONFLICT',
      message: '服务器数据已变化。以下逐项展示服务器当前值与您的草稿；草稿未被覆盖。',
      comparisons: localRows.map((local) => { const server = byId.get(local.id) ?? null
        return { local, server, detailDifferences: server ? compareDetails(local, server) : [] } }) })
  } catch (reason) { error.value = reason instanceof Error ? reason.message : '保存冲突后无法读取服务器当前值。' }
}
async function save(): Promise<void> {
  if (saving.value || !sheetEditable.value || !hasActiveGrant() || !draft.isDirty.value) return
  if (!draft.canSave.value) { error.value = draft.changedProjectLimitError.value ?? '一次最多保存 100 个预算项目。'; return }
  saving.value = true; error.value = ''; warnings.value = []
  const items = structuredClone(draft.changedProjects.value); const key = draft.startSave()
  try {
    const response = await saveBudgetDetailProjects(selectedYear.value, items, draft.baseline.value, key)
    draft.acceptSaved(response.items, items); draft.finishSave('success'); saveConfirmed.value = true; warnings.value = response.warnings
  } catch (reason) {
    if (reason instanceof ApiProblemError) {
      if (reason.status === 409 && reason.problem.code === 'OPTIMISTIC_LOCK_CONFLICT') { await showConflict(reason); draft.finishSave('conflict') }
      else if (reason.status >= 500) { error.value = '暂时无法确认保存结果，草稿已保留，可使用相同内容重试。'; draft.finishSave('unknown') }
      else {
        if (reason.problem.code === 'FISCAL_YEAR_NOT_WRITABLE') years.value = years.value.map((year) => year.year === selectedYear.value ? { ...year, status: 'CLOSED' } : year)
        error.value = businessErrors[reason.problem.code ?? ''] ?? reason.message; draft.finishSave('rejected')
      }
    } else { error.value = reason instanceof Error ? reason.message : '保存连接中断，可重试保存。'; draft.finishSave('unknown') }
  } finally { saving.value = false }
}
onMounted(() => {
  unregisterUnsavedChangesGuard = registerUnsavedChangesGuard(hasUnsavedChanges)
  const requestedYear = Number(new URLSearchParams(window.location.search).get('year'))
  if (Number.isInteger(requestedYear) && requestedYear >= 1000 && requestedYear <= 9999) selectedYear.value = requestedYear
  if (canView.value) void loadYears().then(loadSheet).catch((reason: unknown) => { error.value = reason instanceof Error ? reason.message : '预算整表暂时无法读取。' })
})
onBeforeUnmount(() => { activeLoad?.abort(); unregisterUnsavedChangesGuard?.() })
</script>

<template>
  <section v-if="canView" data-testid="budget-sheet" class="sheet-page" aria-label="预算填报表">
    <SheetPageHeader title="预算填报表" description="按年度维护项目及逐合同预算明细。分类为固定目录，金额单位为元。"
      :grant-state="grantState" :can-request-edit="canEdit && selectedYearStatus !== 'CLOSED'" :editable="sheetEditable"
      :dirty="draft.isDirty.value" :pending-edit="pendingEdit" :saving="saving" :save-disabled="saveDisabled"
      @request-edit="emit('requestEdit')" @save="save" @discard="discardDraft">
      <button v-if="sourceReturnTarget" type="button" class="platform-button" data-testid="source-return" @click="returnToIncidents">返回异常事项</button>
      <button v-if="canManageYears" type="button" class="platform-button" @click="emit('manageYears')">＋ 年度</button>
      <a v-if="selectedYear" class="platform-button export-link" :href="`/api/v1/business-exports/budget-years/${selectedYear}`">导出业务整表</a>
      <a v-if="selectedYear" class="platform-button export-link" :href="`/api/v1/import-export/budget-years/${selectedYear}/export`">导出可回导工作簿</a>
    </SheetPageHeader>
    <nav v-if="years.length" class="year-tabs" aria-label="预算年度" data-testid="budget-year">
      <button v-for="year in years" :key="year.year" type="button" :aria-current="year.year === selectedYear ? 'true' : undefined"
        :disabled="saving" @click="requestYearChange(year.year)">{{ year.year }}年<span v-if="year.status === 'CLOSED'"> · 已关闭</span></button>
    </nav>
    <dl v-if="sheetReady" class="sheet-stats">
      <div><dt>年度</dt><dd>{{ selectedYear }}</dd></div><div><dt>费用大类</dt><dd>{{ categoryCounts.expenses }}</dd></div>
      <div><dt>一级分类</dt><dd>{{ categoryCounts.primary }}</dd></div><div><dt>二级分类</dt><dd>{{ categoryCounts.secondary }}</dd></div>
      <div><dt>项目</dt><dd>{{ categoryCounts.projects }}</dd></div><div><dt>合同明细</dt><dd>{{ categoryCounts.details }}</dd></div>
      <div><dt>金额单位</dt><dd>元</dd></div>
    </dl>
    <p v-if="loading" class="sheet-message" role="status">正在读取预算整表。</p>
    <p v-else-if="!years.length && !error" class="sheet-message" role="status">暂无预算年度，请联系年度管理员。</p>
    <p v-if="selectedYearStatus === 'CLOSED'" class="sheet-message is-warning" role="status">该年度已关闭，预算只能查看。</p>
    <p v-if="sourceLocationMessage" class="sheet-message is-warning" role="status" data-testid="budget-source-location">{{ sourceLocationMessage }}</p>
    <p v-if="sheetReady && !categories.length" class="sheet-message is-warning" role="status">该年度没有可用的分类目录。</p>
    <p v-if="draft.projects.value.some((project) => project.modelVersion === 'LEGACY')" class="sheet-message is-warning" role="status">历史月度预算保持只读；须通过显式转换流程进入新版合同明细模型。</p>
    <p v-if="error" class="sheet-message is-error" role="alert">{{ error }}</p>
    <section v-if="warnings.length" data-testid="budget-warnings" class="warnings" aria-live="polite" aria-label="保存提示">
      <h2>保存提示</h2><ul><li v-for="warning in warnings" :key="`${warning.code}-${warning.projectId}`">{{ warningText[warning.code] ?? '请复核本次保存的预算数据。' }}</li></ul>
    </section>
    <BusinessSheet v-if="sheetReady" ref="sheet" :key="selectedYear" :rows="gridRows" :title="`${selectedYear}年度预算整表`"
      search-placeholder="搜索项目、合同编号或合同名称" :compact-pinned="['displayRow', 'projectName']"
      :column-defs="gridColumns as ColDef[]" :clipboard-columns="clipboardColumns" :year="selectedYear"
      :dirty="draft.isDirty.value" :changed-rows="draft.changedProjects.value.length" :validation-count="0"
      :version="draft.projects.value[0]?.version" :save-confirmed="saveConfirmed" :saving="saving" :save-disabled="saveDisabled"
      :editable="interactiveEditable" :has-active-grant="hasActiveGrant" :contract-options="contractOptions"
      :paste-errors="pasteErrors" :conflict="draft.conflict.value" :preserve-row-ids="true" :keep-groups-on-sort="true"
      :refresh-on-model-columns="['displayRow']" @updates="applyUpdates" @paste-errors="pasteErrors = $event" @close-conflict="draft.conflict.value = null" />
    <section class="visually-hidden" aria-live="polite" data-testid="budget-formula-summary">
      <p v-for="project in draft.projects.value" :key="project.id">{{ project.projectName }}本年度预计支出 {{ formatYuanAmount(project.annualExpectedExpenditureCents) }} 元；
        <span v-for="detail in project.contractDetails.filter((item) => item.active)" :key="detail.id">{{ detail.contractNumber || '已关联合同' }}纳入当年预算金额 {{ formatYuanAmount(detail.includedInAnnualBudgetCents) }} 元。</span></p>
    </section>
    <BudgetProjectCreateDialog v-if="createBranch" :expense-label="createBranch.expense.labelRaw" :primary-label="createBranch.primary.labelRaw"
      :secondary-label="createBranch.secondary?.labelRaw ?? null" :capital="createIsCapital" :editable="interactiveEditable"
      :renew="grantState === 'expired'" :ownership-options="createScopes" :ownership-required="needsCreateScope"
      @close="createBranch = null" @request-edit="emit('requestEdit')" @create="createProject" />
    <BudgetContractPicker v-if="contractPickerProjectId" :editable="interactiveEditable" :budget-year="selectedYear"
      @close="contractPickerProjectId = null" @select="selectContract" />
    <PaymentAllocationDrawer v-if="allocationContext" :context="allocationContext"
      :can-edit="canEditAllocation" :has-active-grant="hasActiveGrant"
      @close="allocationContext = null" @request-edit="emit('requestEdit')"
      @saved="warnings = []" />
  </section>
</template>

<style scoped>
.year-tabs { display: flex; flex-wrap: wrap; gap: 4px; border-bottom: 1px solid var(--platform-line); }
.year-tabs button { border: 0; border-bottom: 2px solid transparent; padding: 8px 15px; background: transparent; color: var(--platform-muted); font-weight: 600; cursor: pointer; }
.year-tabs button[aria-current] { border-color: var(--platform-blue); color: var(--platform-blue); }
h2, ul { margin: 0; }.warnings { border: 1px solid #b7791f; padding: .75rem 1rem; background: #fff8e8; color: #5c3a08; }
.warnings ul { margin-top: .45rem; padding-left: 1.25rem; }.visually-hidden { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
.export-link { text-decoration: none; }
</style>

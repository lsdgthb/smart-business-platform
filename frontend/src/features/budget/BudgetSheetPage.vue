<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import type { ColDef } from 'ag-grid-community'
import type { BudgetProject, ContractOption } from '@/api/generated/types.gen'
import { ownershipChoices } from '@/app/dataScopeOwnership'
import { registerUnsavedChangesGuard } from '@/app/router'
import { useEditGrant } from '@/app/useEditGrant'
import { useToast } from '@/app/toast'
import { useConfirm } from '@/app/confirm'
import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import SheetPageHeader from '@/components/business-sheet/SheetPageHeader.vue'
import type { PasteValidationError, SheetClipboardColumn } from '@/components/business-sheet/useGridClipboard'
import type { SheetConflictDetail } from '@/stores/sheetDraft'
import { useAuthStore } from '@/stores/auth'
import { formatYuanAmount } from '@/utils/money'
import BudgetContractSelectDialog from './BudgetContractSelectDialog.vue'
import { budgetDetailColumnDefs, BUSINESS_GROUP_NAMES, enumOptions, IT_CATEGORY_LABELS, PAYMENT_STATUS_LABELS, STOCK_STATUS_LABELS, TECH_INVESTMENT_OPTIONS } from './budgetColumns'
import { buildBudgetDetailGridRows, listBudgetCategoryBranches, normalizeBudgetProjectCategories, type BudgetCategoryBranch, type BudgetDetailGridRow } from './budgetRows'
import { ApiProblemError, fetchBudgetDetailServerRows, saveBudgetDetailProjects, type BudgetWarning } from './budgetApi'
import { budgetDetailEditableFields, budgetProjectEditableFields, useBudgetDetailDraft } from './useBudgetDetailDraft'

interface FiscalYear { year: number; status: 'OPEN' | 'CLOSED'; version: string }

const auth = useAuthStore()
const emit = defineEmits<{ requestEdit: []; manageYears: [] }>()
const toast = useToast()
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
const contractDialog = ref<{ projectId: string; detailId: string | null; current: { contractNumber: string; name: string } | null } | null>(null)
const sourceLocationMessage = ref('')
const sourceReturnTarget = ref(readIncidentReturnTarget())
const draft = useBudgetDetailDraft()
let activeLoad: AbortController | null = null
let loadSequence = 0
let unregisterUnsavedChangesGuard: (() => void) | null = null

const canView = computed(() => auth.currentUser?.permissions.includes('BUDGET_VIEW') ?? false)
const canEdit = computed(() => auth.currentUser?.permissions.includes('BUDGET_EDIT') ?? false)
const canManageYears = computed(() => auth.currentUser?.permissions.includes('YEAR_MANAGE') ?? false)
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
const contractOptions = computed<ContractOption[]>(() => {
  const options = new Map(contractOptionCache.value.map((option) => [option.id, option]))
  for (const project of draft.projects.value) for (const detail of project.contractDetails) {
    if (!detail.active || !detail.contractNumber || !detail.contractName) continue
    options.set(detail.contractId, { id: detail.contractId, year: detail.contractFiscalYear,
      contractNumber: detail.contractNumber, name: detail.contractName, active: true, version: '' })
  }
  return [...options.values()]
})

function addProjectRow(row: BudgetDetailGridRow): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  const branch = categories.value.find((item) => item.primary.code === row.primaryKey && (item.secondary?.code ?? '') === row.secondaryKey)
  if (!branch) return
  const ownership = createScopes.value[0] ?? null
  if (needsCreateScope.value && !ownership) {
    error.value = '当前账号没有可用于新建预算项目的数据归属。'
    return
  }
  const id = draft.insertProject({ year: selectedYear.value, projectName: '',
    primaryCategoryCode: branch.primary.code, secondaryCategoryCode: branch.secondary?.code ?? null,
    ...(ownership ? { [ownership.field]: ownership.id } : {}) })
  if (!id) { error.value = draft.changedProjectLimitError.value ?? '无法添加预算项目草稿。'; return }
  saveConfirmed.value = false
  void nextTick(() => sheet.value?.revealRow(`project:${id}`, 'projectName'))
}
function openContractDialog(projectId: string, mode: 'add' | 'rebind', detailId: string | null, current: { contractNumber: string; name: string } | null): void {
  if (!interactiveEditable.value || !hasActiveGrant()) return
  const project = draft.projects.value.find((item) => item.id === projectId)
  if (project?.modelVersion !== 'DETAIL') return
  contractDialog.value = { projectId, detailId: mode === 'rebind' ? detailId : null, current: mode === 'rebind' ? current : null }
}
const gridColumns = computed(() => budgetDetailColumnDefs.map((column) => {
  const field = column.field ?? column.colId
  if (field === 'primaryCategoryCode' || field === 'secondaryCategoryCode') return {
    ...column,
    cellRendererParams: { ...(column.cellRendererParams as object ?? {}), canAddProject: () => interactiveEditable.value,
      onAddProject: (row: BudgetDetailGridRow) => addProjectRow(row) },
  }
  if (field === 'contractNumber') return { ...column, cellRendererParams: {
    canEdit: () => interactiveEditable.value,
    onOpen: (row: BudgetDetailGridRow, mode: 'add' | 'rebind') => openContractDialog(
      row.sourceId!, mode, row.detailId ?? null,
      mode === 'rebind' ? { contractNumber: row.contractNumber ?? '', name: row.contractName ?? '' } : null),
  } }
  if (field === 'actions') return { ...column, cellRendererParams: {
    canEdit: () => interactiveEditable.value,
    onAddDetail: (projectId: string) => openContractDialog(projectId, 'add', null, null),
    onDeleteDetail: deleteDetailRow,
    onDeleteProject: deleteProjectRow,
  } }
  return column
}))

function deleteDetailRow(row: BudgetDetailGridRow): void {
  if (!interactiveEditable.value || !hasActiveGrant() || !row.sourceId || !row.detailId) return
  const project = draft.projects.value.find((item) => item.id === row.sourceId)
  if (project?.modelVersion !== 'DETAIL') return
  draft.retireDetail(row.sourceId, row.detailId)
  saveConfirmed.value = false
}
function deleteProjectRow(row: BudgetDetailGridRow): void {
  if (!interactiveEditable.value || !hasActiveGrant() || !row.sourceId) return
  const project = draft.projects.value.find((item) => item.id === row.sourceId)
  if (project?.modelVersion !== 'DETAIL') return
  if (!draft.retireProject(row.sourceId)) return
  saveConfirmed.value = false
}

const clipboardColumns: SheetClipboardColumn<BudgetDetailGridRow>[] = [
  { field: 'primaryCategoryCode', label: '项目一级分类', kind: 'dictionary', readOnly: true },
  { field: 'secondaryCategoryCode', label: '项目二级分类', kind: 'dictionary', readOnly: true, nullable: true },
  { field: 'projectName', label: '项目/事项名称', kind: 'text', projectScoped: true },
  { field: 'projectContent', label: '项目内容', kind: 'text', nullable: true, projectScoped: true },
  { field: 'techInvestmentType', label: '信息科技投入', kind: 'text', nullable: true, projectScoped: true,
    inPlaceControl: true, enumOptions: TECH_INVESTMENT_OPTIONS.map((name) => ({ value: name, label: name })) },
  { field: 'businessGroupName', label: '组别', kind: 'text', nullable: true, projectScoped: true,
    inPlaceControl: true, enumOptions: BUSINESS_GROUP_NAMES.map((name) => ({ value: name, label: name })) },
  { field: 'ownerName', label: '负责人', kind: 'text', nullable: true, projectScoped: true },
  { field: 'stockStatusCode', label: '存量/新增', kind: 'dictionary', nullable: true, projectScoped: true,
    dictionaryValues: Object.keys(STOCK_STATUS_LABELS), enumOptions: enumOptions(STOCK_STATUS_LABELS), inPlaceControl: true },
  { field: 'previousYearExecutedCents', label: '上一年度已执行金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'projectAmountCents', label: '项目金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'approvalAmountCents', label: '立项金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'annualExpectedExpenditureCents', label: '本年度预计支出', kind: 'money', readOnly: true, projectScoped: true },
  { field: 'quarterOneTotalCents', label: '一季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterTwoTotalCents', label: '二季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterThreeTotalCents', label: '三季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'quarterFourTotalCents', label: '四季度', kind: 'money', nullable: true, projectScoped: true },
  { field: 'budgetAmountDescription', label: '预算金额说明', kind: 'text', nullable: true, projectScoped: true },
  { field: 'itCategoryCode', label: '领域分类', kind: 'dictionary', nullable: true, projectScoped: true,
    dictionaryValues: Object.keys(IT_CATEGORY_LABELS), enumOptions: enumOptions(IT_CATEGORY_LABELS), inPlaceControl: true },
  { field: 'fixedAssetBudgetExcludingTaxCents', label: '固定资产预算金额（不含税）', kind: 'money', nullable: true, projectScoped: true },
  { field: 'fixedAssetBudgetDescription', label: '固定资产预算说明', kind: 'text', nullable: true, projectScoped: true },
  { field: 'fixedAssetExecutedCents', label: '固定资产执行金额', kind: 'money', nullable: true, projectScoped: true },
  { field: 'remarks', label: '备注', kind: 'text', nullable: true, projectScoped: true },
  { field: 'contractNumber', label: '合同编号', kind: 'contract', readOnly: true },
  { field: 'contractName', label: '合同名称', kind: 'text', readOnly: true },
  { field: 'paymentStatusCode', label: '支付状态', kind: 'dictionary', dictionaryValues: ['PAID', 'ACCRUED'],
    dictionaryLabels: { 已支付: 'PAID', 已计提: 'ACCRUED' }, enumOptions: enumOptions(PAYMENT_STATUS_LABELS),
    inPlaceControl: true, isEditable: (row) => !!row.detailId },
  { field: 'paymentDate', label: '支付日期', kind: 'date', nullable: true, inPlaceControl: true, isEditable: (row) => !!row.detailId },
  { field: 'paymentAmountCents', label: '支付金额（含税）', kind: 'money', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'taxAmountCents', label: '税额', kind: 'money', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'paymentAmountExcludingTaxCents', label: '支付金额（不含税）', kind: 'money', readOnly: true },
  { field: 'includedInAnnualBudgetCents', label: '纳入当年预算金额', kind: 'money', readOnly: true },
  { field: 'writeOffAmountCents', label: '核销金额', kind: 'money', nullable: true, isEditable: (row) => !!row.detailId },
  { field: 'writeOffDate', label: '核销时间', kind: 'date', nullable: true, inPlaceControl: true, isEditable: (row) => !!row.detailId },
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
  BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS: '该预算明细存在受保护的历史支付关联。请联系平台管理员在“历史支付分摊”中撤回有效记录，再改绑合同、停用明细或切换支付状态。',
  IDEMPOTENCY_KEY_REUSED: '请求键已绑定其他保存内容，请重新保存。',
  BUDGET_PRIMARY_CATEGORY_INVALID: '预算一级分类无效或不可用，请刷新后重试。',
  BUDGET_CATEGORY_SECONDARY_REQUIRED: '该一级分类必须填写二级分类，请补全后保存。',
  BUDGET_DETAIL_PAYMENT_STATUS_INVALID: '支付状态只能选择“已支付”或“已计提”，请修正后保存。',
  BUDGET_TAX_EXCEEDS_PAYMENT: '税额不能大于支付金额（含税），也不能在未填含税金额时单独填写。',
  BUDGET_AMOUNT_OUT_OF_RANGE: '支付金额超出可保存范围，请检查金额后重试。',
  BUDGET_PROJECT_NOT_FOUND: '预算项目已不存在或已被他人修改，请刷新后重试。',
  DUPLICATE_BUDGET_PROJECT_IN_BATCH: '一次保存中出现了重复的预算项目，请刷新页面后重试。',
  DUPLICATE_BUDGET_CONTRACT_DETAIL: '一次保存中出现了重复的合同明细，请刷新页面后重试。',
  BATCH_MUTATION_LIMIT_EXCEEDED: '一次保存的数据量超出限制，请减少改动后分批保存。',
}

function hasUnsavedChanges(): boolean { return draft.isDirty.value || pendingEdit.value || !!contractDialog.value }
function discardDraft(): void {
  sheet.value?.discardPendingEdit(); contractDialog.value = null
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
  contractDialog.value = null; saveConfirmed.value = false; warnings.value = []; pasteErrors.value = []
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
async function requestYearChange(requested: number): Promise<void> {
  if (requested === selectedYear.value) return
  if (hasUnsavedChanges() && !await useConfirm().ask('切换年度会放弃当前未保存草稿，是否继续？', { title: '切换年度', confirmText: '放弃并切换', cancelText: '取消', tone: 'danger' })) return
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
function confirmContract(option: ContractOption): void {
  const target = contractDialog.value
  if (!target || !interactiveEditable.value || !hasActiveGrant()) return
  if (!contractOptionCache.value.some((item) => item.id === option.id)) contractOptionCache.value = [...contractOptionCache.value, option]
  if (target.detailId) {
    if (!draft.rebindDetail(target.projectId, target.detailId, option)) { error.value = '无法改绑该合同明细，请重试。'; return }
    contractDialog.value = null; saveConfirmed.value = false
    return
  }
  const detailId = draft.insertDetail(target.projectId, option)
  if (!detailId) { error.value = draft.changedProjectLimitError.value ?? '无法添加合同明细草稿。'; return }
  contractDialog.value = null; saveConfirmed.value = false
  void nextTick(() => sheet.value?.revealRow(`${target.projectId}:detail:${detailId}`, 'paymentStatusCode'))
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
    toast.success('预算变更已保存。')
  } catch (reason) {
    if (reason instanceof ApiProblemError) {
      if (reason.status === 409 && reason.problem.code === 'OPTIMISTIC_LOCK_CONFLICT') { await showConflict(reason); draft.finishSave('conflict') }
      else if (reason.status >= 500) { toast.error('暂时无法确认保存结果，草稿已保留，可使用相同内容重试。'); draft.finishSave('unknown') }
      else {
        if (reason.problem.code === 'FISCAL_YEAR_NOT_WRITABLE') years.value = years.value.map((year) => year.year === selectedYear.value ? { ...year, status: 'CLOSED' } : year)
        toast.error(businessErrors[reason.problem.code ?? '']
          ?? `保存被业务规则拒绝（${reason.problem.code ?? '未知原因'}），数据未写入。`)
        draft.finishSave('rejected')
      }
    } else { toast.error(reason instanceof Error ? reason.message : '保存连接中断，可重试保存。'); draft.finishSave('unknown') }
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
    <BudgetContractSelectDialog v-if="contractDialog" :mode="contractDialog.detailId ? 'rebind' : 'add'"
      :editable="interactiveEditable" :renew="grantState === 'expired'" :current="contractDialog.current"
      @close="contractDialog = null" @request-edit="emit('requestEdit')" @confirm="confirmContract" />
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

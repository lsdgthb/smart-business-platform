import { computed, ref, shallowRef } from 'vue'

import type { BudgetContractDetail, BudgetProject, ContractOption } from '@/api/generated/types.gen'
import type { SheetChangeResult, SheetConflict } from '@/stores/sheetDraft'

export const MAX_BUDGET_CHANGED_PROJECTS = 100
export const budgetChangedProjectLimitMessage =
  '一次最多保存 100 个预算项目。请撤销部分修改、放弃草稿，或先保存当前 100 个项目后再继续。'

export const budgetProjectEditableFields = new Set([
  'projectName', 'projectContent', 'techInvestmentType', 'itCategoryCode', 'businessGroupName', 'ownerName', 'stockStatusCode',
  'previousYearExecutedCents', 'projectAmountCents', 'approvalAmountCents', 'quarterOneTotalCents',
  'quarterTwoTotalCents', 'quarterThreeTotalCents', 'quarterFourTotalCents', 'budgetAmountDescription',
  'fixedAssetBudgetExcludingTaxCents', 'fixedAssetBudgetDescription', 'fixedAssetExecutedCents', 'remarks',
  'active', 'departmentId', 'businessGroupId', 'ownerId',
] as const)

export const budgetDetailEditableFields = new Set([
  'paymentStatusCode', 'paymentDate', 'paymentAmountCents', 'taxAmountCents', 'writeOffAmountCents', 'writeOffDate',
  'executionRemarks', 'active',
] as const)

export interface BudgetGridUpdate {
  rowId: string
  field: string
  value: unknown
}

export interface NewBudgetProjectInput {
  year: number
  projectName: string
  primaryCategoryCode: string
  secondaryCategoryCode: string | null
  departmentId?: string | null
  businessGroupId?: string | null
  businessGroupName?: string | null
  ownerId?: string | null
  ownerName?: string | null
}

function clone<T>(value: T): T {
  if (typeof structuredClone === 'function') return structuredClone(value)
  return JSON.parse(JSON.stringify(value)) as T
}

function equal(left: unknown, right: unknown): boolean {
  return JSON.stringify(left) === JSON.stringify(right)
}

function draftId(prefix: 'project' | 'detail'): string {
  const identity = globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`
  return `draft-${prefix}-${identity}`
}

function saveKey(): string {
  return globalThis.crypto?.randomUUID?.() ?? `budget-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

function createProject(input: NewBudgetProjectInput): BudgetProject {
  return {
    id: draftId('project'),
    year: input.year,
    modelVersion: 'DETAIL',
    projectName: input.projectName,
    projectContent: null,
    techInvestmentType: null,
    primaryCategoryCode: input.primaryCategoryCode,
    secondaryCategoryCode: input.secondaryCategoryCode,
    annualExpectedExpenditureCents: '0',
    quarterOneTotalCents: '0',
    quarterTwoTotalCents: '0',
    quarterThreeTotalCents: '0',
    quarterFourTotalCents: '0',
    active: true,
    version: '',
    departmentId: input.departmentId ?? null,
    businessGroupId: input.businessGroupId ?? null,
    businessGroupName: input.businessGroupName ?? null,
    ownerId: input.ownerId ?? null,
    ownerName: input.ownerName ?? null,
    contractDetails: [],
    monthlyDetails: [],
    legacyMonthlyDetails: [],
    actualPaymentSummary: { allocatedPaymentCents: '0' },
  }
}

function createDetail(option: ContractOption): BudgetContractDetail {
  return {
    id: draftId('detail'),
    version: '',
    contractFiscalYear: option.year,
    contractId: option.id,
    paymentStatusCode: 'ACCRUED',
    paymentDate: null,
    paymentAmountCents: null,
    taxAmountCents: null,
    paymentAmountExcludingTaxCents: null,
    writeOffAmountCents: null,
    writeOffDate: null,
    includedInAnnualBudgetCents: '0',
    executionRemarks: null,
    active: true,
    contractDisplayStatus: 'AVAILABLE',
    contractNumber: option.contractNumber,
    contractName: option.name,
  }
}

export function useBudgetDetailDraft() {
  const baseline = shallowRef<BudgetProject[]>([])
  const projects = shallowRef<BudgetProject[]>([])
  const revision = ref(0)
  const idempotencyKey = ref<string | null>(null)
  const idempotencyRevision = ref<number | null>(null)
  const changedProjectLimitError = ref<string | null>(null)
  const conflict = shallowRef<SheetConflict<BudgetProject> | null>(null)

  const baselineById = computed(() => new Map(baseline.value.map((project) => [project.id, project])))
  const changedProjects = computed(() => projects.value.filter((project) => {
    const previous = baselineById.value.get(project.id)
    return !previous || !equal(project, previous)
  }))
  const isDirty = computed(() => changedProjects.value.length > 0)
  const canSave = computed(() => changedProjects.value.length <= MAX_BUDGET_CHANGED_PROJECTS)

  function resetSaveIdentity(): void {
    idempotencyKey.value = null
    idempotencyRevision.value = null
  }

  function mutate(next: BudgetProject[]): SheetChangeResult {
    if (equal(next, projects.value)) return { applied: false, retryInvalidated: false, limitExceeded: false }
    const previousBaseline = new Map(baseline.value.map((project) => [project.id, project]))
    const changedCount = next.filter((project) => {
      const previous = previousBaseline.get(project.id)
      return !previous || !equal(project, previous)
    }).length
    if (changedCount > MAX_BUDGET_CHANGED_PROJECTS) {
      changedProjectLimitError.value = budgetChangedProjectLimitMessage
      return { applied: false, retryInvalidated: false, limitExceeded: true }
    }
    const retryInvalidated = idempotencyKey.value !== null
    if (retryInvalidated) resetSaveIdentity()
    projects.value = next
    revision.value += 1
    changedProjectLimitError.value = null
    conflict.value = null
    return { applied: true, retryInvalidated, limitExceeded: false }
  }

  function setBaseline(serverProjects: readonly BudgetProject[]): void {
    baseline.value = clone([...serverProjects])
    projects.value = clone([...serverProjects])
    revision.value = 0
    changedProjectLimitError.value = null
    conflict.value = null
    resetSaveIdentity()
  }

  function locateProject(rowId: string, candidates: readonly BudgetProject[]): BudgetProject | undefined {
    const direct = rowId.startsWith('project:') ? rowId.slice('project:'.length) : rowId
    return candidates.find((project) => project.id === direct || project.id === rowId
      || project.contractDetails.some((detail) => detail.id === rowId || rowId === `${project.id}:detail:${detail.id}`))
  }

  /** Detail grid rows use the composite id `${projectId}:detail:${detailId}`; extract the detail id. */
  function detailIdFromRow(rowId: string): string | null {
    const marker = ':detail:'
    const index = rowId.lastIndexOf(marker)
    return index < 0 ? null : rowId.slice(index + marker.length)
  }

  function applyGridUpdates(updates: readonly BudgetGridUpdate[]): SheetChangeResult {
    if (updates.length === 0) return { applied: false, retryInvalidated: false, limitExceeded: false }
    const next = clone(projects.value)
    for (const update of updates) {
      const project = locateProject(update.rowId, next)
      if (!project) continue
      if (budgetProjectEditableFields.has(update.field as never)) {
        ;(project as unknown as Record<string, unknown>)[update.field] = update.value
        continue
      }
      if (!budgetDetailEditableFields.has(update.field as never)) continue
      const targetDetailId = detailIdFromRow(update.rowId) ?? update.rowId
      const detail = project.contractDetails.find((item) => item.id === targetDetailId)
      if (detail) (detail as unknown as Record<string, unknown>)[update.field] = update.value
    }
    return mutate(next)
  }

  function insertProject(input: NewBudgetProjectInput): string | null {
    const project = createProject(input)
    const result = mutate([project, ...clone(projects.value)])
    return result.applied ? project.id : null
  }

  function insertDetail(projectId: string, option: ContractOption): string | null {
    const next = clone(projects.value)
    const project = next.find((item) => item.id === projectId)
    if (!project) return null
    const detail = createDetail(option)
    project.contractDetails = [detail, ...project.contractDetails]
    return mutate(next).applied ? detail.id : null
  }

  /** Switches an existing detail to another real contract; payment facts are kept untouched. */
  function rebindDetail(projectId: string, detailId: string, option: ContractOption): boolean {
    const next = clone(projects.value)
    const project = next.find((item) => item.id === projectId)
    const index = project?.contractDetails.findIndex((item) => item.id === detailId && item.active) ?? -1
    if (!project || index < 0) return false
    project.contractDetails[index] = {
      ...project.contractDetails[index],
      contractId: option.id,
      contractFiscalYear: option.year,
      contractNumber: option.contractNumber,
      contractName: option.name,
      contractDisplayStatus: 'AVAILABLE',
    }
    return mutate(next).applied
  }

  /** 删除整行：未保存的草稿直接移除；已存在的项目置为停用，保存时软删除。 */
  function retireProject(projectId: string): boolean {
    const next = clone(projects.value)
    const project = next.find((item) => item.id === projectId)
    if (!project) return false
    if (project.id.startsWith('draft-project-')) {
      return mutate(next.filter((item) => item.id !== projectId)).applied
    }
    project.active = false
    return mutate(next).applied
  }

  function retireDetail(projectId: string, detailId: string): void {
    const next = clone(projects.value)
    const project = next.find((item) => item.id === projectId)
    if (!project) return
    const detail = project.contractDetails.find((item) => item.id === detailId)
    if (!detail) return
    if (detail.id.startsWith('draft-detail-')) {
      project.contractDetails = project.contractDetails.filter((item) => item.id !== detailId)
    } else {
      detail.active = false
    }
    mutate(next)
  }

  function discard(): void {
    projects.value = clone(baseline.value)
    revision.value = 0
    changedProjectLimitError.value = null
    conflict.value = null
    resetSaveIdentity()
  }

  function startSave(): string {
    if (!idempotencyKey.value || idempotencyRevision.value !== revision.value) {
      idempotencyKey.value = saveKey()
      idempotencyRevision.value = revision.value
    }
    return idempotencyKey.value
  }

  function finishSave(outcome: 'success' | 'conflict' | 'rejected' | 'unknown'): void {
    if (outcome !== 'unknown') resetSaveIdentity()
  }

  /** The backend response preserves request order, so new roots need no client identity on the wire. */
  function acceptSaved(saved: readonly BudgetProject[], sent: readonly BudgetProject[]): void {
    if (saved.length !== sent.length) return
    const replacements = new Map<string, BudgetProject>()
    sent.forEach((project, index) => replacements.set(project.id, clone(saved[index])))
    projects.value = projects.value.map((project) => replacements.get(project.id) ?? project)
    baseline.value = baseline.value.map((project) => replacements.get(project.id) ?? project)
    for (const project of sent) {
      if (!baselineById.value.has(project.id)) {
        const replacement = replacements.get(project.id)
        if (replacement) baseline.value = [replacement, ...baseline.value]
      }
    }
    projects.value = clone(projects.value)
    baseline.value = clone(baseline.value)
    changedProjectLimitError.value = null
    conflict.value = null
  }

  function setConflict(next: SheetConflict<BudgetProject>): void {
    conflict.value = next
  }

  return {
    baseline,
    projects,
    changedProjects,
    isDirty,
    canSave,
    changedProjectLimitError,
    conflict,
    idempotencyKey,
    setBaseline,
    applyGridUpdates,
    insertProject,
    insertDetail,
    rebindDetail,
    retireDetail,
    retireProject,
    discard,
    startSave,
    finishSave,
    acceptSaved,
    setConflict,
  }
}

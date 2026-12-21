export interface BudgetMonthlyDetail {
  id: string
  version: string
  monthCode: string
  contractId: string
  plannedAmountCents: string | null
  active: boolean
}

export interface BudgetProject {
  id: string
  year: number
  projectName: string
  primaryCategoryCode: string
  secondaryCategoryCode: string | null
  projectStartDate: string | null
  expectedAcceptanceDate: string | null
  annualExpectedExpenditureCents: string
  quarterOneTotalCents: string
  quarterTwoTotalCents: string
  quarterThreeTotalCents: string
  quarterFourTotalCents: string
  totalCents: string | null
  lastYearAccrualCents: string | null
  currentYearAccrualCents: string | null
  currentYearBudgetCents: string | null
  writeOffAmountCents: string | null
  active: boolean
  version: string
  departmentId: string | null
  businessGroupId: string | null
  ownerId: string | null
  monthlyDetails: BudgetMonthlyDetail[]
  actualPaymentSummary: { allocatedPaymentCents: string }
}

export interface BudgetProjectPage {
  items: BudgetProject[]
  page: { limit: number; hasNext: boolean; nextCursor: string | null }
}

export interface ContractOption {
  id: string
  year: number
  contractNumber: string
  name: string
  active: boolean
  version: string
}

export interface BudgetWarning {
  code: 'QUARTER_TOTAL_MISMATCH'
  message: string
  projectId: string
}

export interface BudgetBatchSaveResponse {
  items: BudgetProject[]
  warnings: BudgetWarning[]
}

/** The write contract deliberately omits query-only year and allocation summary fields. */
export interface BudgetProjectUpsert {
  id: string | null
  version: string | null
  projectName: string
  primaryCategoryCode: string
  secondaryCategoryCode: string | null
  projectStartDate: string | null
  expectedAcceptanceDate: string | null
  annualExpectedExpenditureCents: string
  quarterOneTotalCents: string
  quarterTwoTotalCents: string
  quarterThreeTotalCents: string
  quarterFourTotalCents: string
  totalCents: string | null
  lastYearAccrualCents: string | null
  currentYearAccrualCents: string | null
  currentYearBudgetCents: string | null
  writeOffAmountCents: string | null
  active: boolean
  departmentId: string | null
  businessGroupId: string | null
  ownerId: string | null
  monthlyDetails: BudgetMonthlyDetail[]
}

interface CsrfToken { token: string; headerName: string }

export class ApiProblemError extends Error {
  constructor(readonly status: number, readonly problem: { code?: string; detail?: string; conflicts?: Array<{ field: string; code: string }> }) {
    super(problem.detail || problem.code || '请求未完成。')
  }
}

async function csrf(signal?: AbortSignal): Promise<CsrfToken> {
  const response = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin', ...(signal ? { signal } : {}) })
  if (!response.ok) throw new Error('无法建立安全请求。')
  return response.json() as Promise<CsrfToken>
}

async function jsonOrThrow<T>(response: Response, fallback: string): Promise<T> {
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { code?: string; detail?: string; conflicts?: Array<{ field: string; code: string }> } | null
    throw new ApiProblemError(response.status, problem ?? { detail: fallback })
  }
  return response.json() as Promise<T>
}

/** Feature gateway mirroring the published OpenAPI contract until generated SDKs are available. */
export async function queryBudgetProjects(year: number, cursor?: string | null, signal?: AbortSignal): Promise<BudgetProjectPage> {
  const token = await csrf(signal)
  try {
    const response = await fetch(`/api/v1/budget-years/${year}/projects/query`, {
      method: 'POST', credentials: 'same-origin', ...(signal ? { signal } : {}), headers: { 'Content-Type': 'application/json', [token.headerName]: token.token },
      body: JSON.stringify({ limit: 100, ...(cursor ? { cursor } : {}) }),
    })
    return jsonOrThrow<BudgetProjectPage>(response, '预算整表暂时无法读取。')
  } finally {
    token.token = ''
  }
}

export async function listBudgetContractOptions(year: number, signal?: AbortSignal): Promise<ContractOption[]> {
  const response = await fetch(`/api/v1/contract-years/${year}/options`, { credentials: 'same-origin', ...(signal ? { signal } : {}) })
  return jsonOrThrow<ContractOption[]>(response, '合同候选暂时无法读取。')
}

function toBudgetProjectUpsert(project: BudgetProject): BudgetProjectUpsert {
  return {
    id: project.id,
    version: project.version,
    projectName: project.projectName,
    primaryCategoryCode: project.primaryCategoryCode,
    secondaryCategoryCode: project.secondaryCategoryCode,
    projectStartDate: project.projectStartDate,
    expectedAcceptanceDate: project.expectedAcceptanceDate,
    annualExpectedExpenditureCents: project.annualExpectedExpenditureCents,
    quarterOneTotalCents: project.quarterOneTotalCents,
    quarterTwoTotalCents: project.quarterTwoTotalCents,
    quarterThreeTotalCents: project.quarterThreeTotalCents,
    quarterFourTotalCents: project.quarterFourTotalCents,
    totalCents: project.totalCents,
    lastYearAccrualCents: project.lastYearAccrualCents,
    currentYearAccrualCents: project.currentYearAccrualCents,
    currentYearBudgetCents: project.currentYearBudgetCents,
    writeOffAmountCents: project.writeOffAmountCents,
    active: project.active,
    departmentId: project.departmentId,
    businessGroupId: project.businessGroupId,
    ownerId: project.ownerId,
    monthlyDetails: project.monthlyDetails,
  }
}

/** Adapter for the published batch-save request; query-only allocation facts never cross this boundary. */
export async function saveBudgetProjects(year: number, items: readonly BudgetProject[], idempotencyKey: string): Promise<BudgetBatchSaveResponse> {
  const token = await csrf()
  try {
    const response = await fetch(`/api/v1/budget-years/${year}/projects/batch-save`, {
      method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey, [token.headerName]: token.token },
      body: JSON.stringify({ items: items.map(toBudgetProjectUpsert) }),
    })
    return jsonOrThrow<BudgetBatchSaveResponse>(response, '预算保存未完成。')
  } finally {
    token.token = ''
  }
}

/** Reads every server page. Cursors are opaque and a repeated/missing continuation is unsafe. */
export async function fetchBudgetServerRows(year: number, signal?: AbortSignal): Promise<BudgetProject[]> {
  const rows: BudgetProject[] = []
  const seenCursors = new Set<string>()
  let cursor: string | null | undefined

  while (true) {
    if (signal?.aborted) throw new Error('预算整表读取已取消。')
    const page = await queryBudgetProjects(year, cursor, signal)
    if (signal?.aborted) throw new Error('预算整表读取已取消。')
    rows.push(...page.items)
    if (!page.page.hasNext) return rows

    const nextCursor = page.page.nextCursor
    if (!nextCursor || seenCursors.has(nextCursor)) {
      throw new Error('预算整表分页响应无效，无法安全继续读取。')
    }
    seenCursors.add(nextCursor)
    cursor = nextCursor
  }
}
import type {
  BudgetContractDetail as GeneratedBudgetContractDetail,
  BudgetContractDetailUpsertRequest,
  BudgetDetailProjectUpsertRequest,
  BudgetProject as GeneratedBudgetProject,
  BudgetProjectBatchSaveResponse as GeneratedBudgetProjectBatchSaveResponse,
  ContractOption as GeneratedContractOption,
  ContractOptionPage,
  BudgetProjectPage as GeneratedBudgetProjectPage,
} from '@/api/generated/types.gen'


export type BudgetDetailProject = GeneratedBudgetProject
export type BudgetDetailContract = GeneratedBudgetContractDetail
export type BudgetContractLibraryOption = GeneratedContractOption

function toBudgetContractDetailUpsert(detail: GeneratedBudgetContractDetail): BudgetContractDetailUpsertRequest {
  return {
    ...(detail.id.startsWith('draft-detail-') ? {} : { id: detail.id, version: detail.version }),
    contractFiscalYear: detail.contractFiscalYear,
    contractId: detail.contractId,
    paymentStatusCode: detail.paymentStatusCode,
    paymentDate: detail.paymentDate ?? null,
    paymentAmountCents: detail.paymentAmountCents ?? null,
    taxAmountCents: detail.taxAmountCents ?? null,
    writeOffAmountCents: detail.writeOffAmountCents ?? null,
    writeOffDate: detail.writeOffDate ?? null,
    executionRemarks: detail.executionRemarks ?? null,
    active: detail.active,
  }
}

function equalWriteFact(
  left: GeneratedBudgetContractDetail,
  right: GeneratedBudgetContractDetail,
): boolean {
  return JSON.stringify(toBudgetContractDetailUpsert(left)) === JSON.stringify(toBudgetContractDetailUpsert(right))
}

/**
 * Builds the strict Goal 04 command. Root facts are a complete replacement while child commands
 * are differential: omitted children, including linked-but-unavailable ones, remain untouched.
 */
export function toBudgetDetailProjectUpsert(
  project: GeneratedBudgetProject,
  baseline?: GeneratedBudgetProject,
): BudgetDetailProjectUpsertRequest {
  const previousDetails = new Map(baseline?.contractDetails.map((detail) => [detail.id, detail]))
  const isDraft = project.id.startsWith('draft-project-')
  return {
    ...(isDraft ? {} : { id: project.id, version: project.version }),
    modelVersion: project.modelVersion,
    projectName: project.projectName,
    projectContent: project.projectContent ?? null,
    techInvestmentType: project.techInvestmentType ?? null,
    primaryCategoryCode: project.primaryCategoryCode,
    secondaryCategoryCode: project.secondaryCategoryCode ?? null,
    itCategoryCode: project.itCategoryCode ?? null,
    stockStatusCode: project.stockStatusCode ?? null,
    previousYearExecutedCents: project.previousYearExecutedCents ?? null,
    projectAmountCents: project.projectAmountCents ?? null,
    approvalAmountCents: project.approvalAmountCents ?? null,
    quarterOneTotalCents: project.quarterOneTotalCents,
    quarterTwoTotalCents: project.quarterTwoTotalCents,
    quarterThreeTotalCents: project.quarterThreeTotalCents,
    quarterFourTotalCents: project.quarterFourTotalCents,
    budgetAmountDescription: project.budgetAmountDescription ?? null,
    fixedAssetBudgetExcludingTaxCents: project.fixedAssetBudgetExcludingTaxCents ?? null,
    fixedAssetBudgetDescription: project.fixedAssetBudgetDescription ?? null,
    fixedAssetExecutedCents: project.fixedAssetExecutedCents ?? null,
    remarks: project.remarks ?? null,
    active: project.active,
    departmentId: project.departmentId ?? null,
    businessGroupId: project.businessGroupId ?? null,
    businessGroupName: project.businessGroupName ?? null,
    ownerId: project.ownerId ?? null,
    ownerName: project.ownerName ?? null,
    contractDetails: project.contractDetails.flatMap((detail) => {
      const previous = previousDetails.get(detail.id)
      return !previous || !equalWriteFact(detail, previous) ? [toBudgetContractDetailUpsert(detail)] : []
    }),
  }
}

export async function saveBudgetDetailProjects(
  year: number,
  projects: readonly GeneratedBudgetProject[],
  baseline: readonly GeneratedBudgetProject[],
  idempotencyKey: string,
): Promise<GeneratedBudgetProjectBatchSaveResponse> {
  const token = await csrf()
  const byId = new Map(baseline.map((project) => [project.id, project]))
  try {
    const response = await fetch(`/api/v1/budget-years/${year}/projects/detail-batch-save`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idempotencyKey,
        [token.headerName]: token.token,
      },
      body: JSON.stringify({
        items: projects.map((project) => toBudgetDetailProjectUpsert(project, byId.get(project.id))),
      }),
    })
    return jsonOrThrow<GeneratedBudgetProjectBatchSaveResponse>(response, '预算保存未完成。')
  } finally {
    token.token = ''
  }
}

export interface BudgetContractOptionSearch {
  year?: number
  search?: string
  cursor?: string
  limit?: number
  signal?: AbortSignal
}

/** Searches the authorized contract library. Omitting year is intentional for cross-year budgets. */
export async function searchBudgetContractOptions(
  query: BudgetContractOptionSearch,
): Promise<ContractOptionPage> {
  const parameters = new URLSearchParams()
  if (query.year !== undefined) parameters.set('year', String(query.year))
  if (query.search !== undefined && query.search !== '') parameters.set('search', query.search)
  parameters.set('limit', String(query.limit ?? 50))
  if (query.cursor) parameters.set('cursor', query.cursor)
  const response = await fetch(`/api/v1/contracts/options?${parameters}`, {
    credentials: 'same-origin',
    ...(query.signal ? { signal: query.signal } : {}),
  })
  return jsonOrThrow<ContractOptionPage>(response, '合同候选暂时无法读取。')
}

export async function queryBudgetDetailProjects(
  year: number,
  cursor?: string | null,
  signal?: AbortSignal,
): Promise<GeneratedBudgetProjectPage> {
  const token = await csrf(signal)
  try {
    const response = await fetch(`/api/v1/budget-years/${year}/projects/query`, {
      method: 'POST',
      credentials: 'same-origin',
      ...(signal ? { signal } : {}),
      headers: { 'Content-Type': 'application/json', [token.headerName]: token.token },
      body: JSON.stringify({ limit: 100, ...(cursor ? { cursor } : {}) }),
    })
    return jsonOrThrow<GeneratedBudgetProjectPage>(response, '预算整表暂时无法读取。')
  } finally {
    token.token = ''
  }
}

export async function fetchBudgetDetailServerRows(year: number, signal?: AbortSignal): Promise<GeneratedBudgetProject[]> {
  const rows: GeneratedBudgetProject[] = []
  const seen = new Set<string>()
  let cursor: string | null | undefined
  for (;;) {
    if (signal?.aborted) throw new Error('预算整表读取已取消。')
    const page = await queryBudgetDetailProjects(year, cursor, signal)
    if (signal?.aborted) throw new Error('预算整表读取已取消。')
    rows.push(...page.items)
    if (!page.page.hasNext) return rows
    const next = page.page.nextCursor
    if (!next || seen.has(next)) throw new Error('预算整表分页响应无效，无法安全继续读取。')
    seen.add(next)
    cursor = next
  }
}

export interface IncidentContractSummary { id: string; contractNumber: string; name: string }
export interface IncidentBudgetProjectSummary { id: string; projectName: string }

export interface BusinessIncident {
  id: string
  year: number
  title: string
  occurredOn: string
  typeCode: string
  severityCode: string
  statusCode: 'PENDING' | 'IN_PROGRESS' | 'RESOLVED' | 'CLOSED'
  description: string
  impactDescription: string | null
  estimatedImpactCents: string | null
  responsiblePerson: string | null
  responsibleDepartment: string | null
  measuresTaken: string | null
  followUp: string | null
  resolution: string | null
  resolvedAt: string | null
  active: boolean
  departmentId: string | null
  businessGroupId: string | null
  ownerId: string | null
  version: string
  contracts: IncidentContractSummary[]
  budgetProjects: IncidentBudgetProjectSummary[]
}

export interface DictionaryOption { code: string; labelRaw: string }
export interface FiscalYear { year: number; status: 'OPEN' | 'CLOSED'; version: string }
export interface BusinessIncidentPage {
  items: BusinessIncident[]
  page: number
  pageSize: number
  total: number
  hasNext: boolean
}

export interface IncidentWarning {
  code: 'QUARTER_TOTAL_MISMATCH'
  budgetProjectId: string
  projectName: string
  annualExpectedExpenditureCents: string
  quarterPlanTotalCents: string
  differenceCents: string
}

export interface IncidentWarningPage {
  items: IncidentWarning[]
  page: number
  pageSize: number
  total: number
  hasNext: boolean
  checkState: 'RESULTS' | 'NO_WARNINGS' | 'NO_RULE_RESULTS'
}
type IncidentWriteFields = Omit<BusinessIncident, 'id' | 'version' | 'contracts' | 'budgetProjects'> & {
  contractIds: string[]
  budgetProjectIds: string[]
}

export type IncidentCreateInput = IncidentWriteFields

export interface IncidentUpdateInput extends IncidentWriteFields {
  id: string
  version: string
}

export type IncidentInput = IncidentCreateInput | IncidentUpdateInput

interface CsrfToken { token: string; headerName: string }

export class IncidentApiProblemError extends Error {
  constructor(readonly status: number, readonly problem: { code?: string; detail?: string }) {
    super(problem.detail || problem.code || '请求未完成。')
  }
}

async function jsonOrThrow<T>(response: Response, fallback: string): Promise<T> {
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { code?: string; detail?: string } | null
    throw new IncidentApiProblemError(response.status, problem ?? { detail: fallback })
  }
  return response.json() as Promise<T>
}

async function csrf(): Promise<CsrfToken> {
  const response = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  return jsonOrThrow<CsrfToken>(response, '无法建立安全请求。')
}

export async function listIncidentYears(): Promise<FiscalYear[]> {
  return jsonOrThrow<FiscalYear[]>(await fetch('/api/v1/fiscal-years', { credentials: 'same-origin' }), '年度列表暂时无法读取。')
}

export async function queryIncidents(
  year: number,
  filters: { statusCode?: string; typeCode?: string; severityCode?: string } = {},
  page = 1,
  pageSize = 20,
): Promise<BusinessIncidentPage> {
  const params = new URLSearchParams({ year: String(year), page: String(page), pageSize: String(pageSize) })
  for (const [key, value] of Object.entries(filters)) if (value) params.set(key, value)
  return jsonOrThrow<BusinessIncidentPage>(
    await fetch(`/api/v1/incidents?${params.toString()}`, { credentials: 'same-origin' }), '异常事项暂时无法读取。')
}

export async function queryIncidentWarnings(year: number, page = 1, pageSize = 20): Promise<IncidentWarningPage> {
  const params = new URLSearchParams({ year: String(year), page: String(page), pageSize: String(pageSize) })
  return jsonOrThrow<IncidentWarningPage>(
    await fetch(`/api/v1/incident-warnings?${params.toString()}`, { credentials: 'same-origin' }), '自动预警暂时无法检查。')
}

export async function listIncidentDictionary(type: 'INCIDENT_STATUS' | 'INCIDENT_TYPE' | 'INCIDENT_SEVERITY', year: number): Promise<DictionaryOption[]> {
  const items = await jsonOrThrow<Array<{ code: string; labelRaw: string }>>(
    await fetch(`/api/v1/dictionaries/${type}/candidates?year=${year}`, { credentials: 'same-origin' }), '异常字典暂时无法读取。')
  return items.map((item) => ({ code: item.code, labelRaw: item.labelRaw }))
}

export async function listIncidentContractOptions(year: number): Promise<IncidentContractSummary[]> {
  return jsonOrThrow<IncidentContractSummary[]>(await fetch(`/api/v1/incident-years/${year}/contracts/options`, { credentials: 'same-origin' }), '合同候选暂时无法读取。')
}

export async function listIncidentBudgetProjectOptions(year: number): Promise<IncidentBudgetProjectSummary[]> {
  return jsonOrThrow<IncidentBudgetProjectSummary[]>(await fetch(`/api/v1/incident-years/${year}/budget-projects/options`, { credentials: 'same-origin' }), '预算项目候选暂时无法读取。')
}

function isUpdate(item: IncidentInput): item is IncidentUpdateInput {
  return 'id' in item
}

function requestBody(item: IncidentInput): IncidentWriteFields | Omit<IncidentUpdateInput, 'id'> {
  if (!isUpdate(item)) return item
  const { id: _id, ...body } = item
  return body
}

export async function saveIncident(item: IncidentInput, idempotencyKey: string): Promise<BusinessIncident> {
  const token = await csrf()
  try {
    const update = isUpdate(item) ? item : null
    const path = update ? `/api/v1/incidents/${update.id}` : '/api/v1/incidents'
    const response = await fetch(path, {
      method: update ? 'PUT' : 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey, [token.headerName]: token.token },
      body: JSON.stringify(requestBody(item)),
    })
    return jsonOrThrow<BusinessIncident>(response, '异常事项保存未完成。')
  } finally {
    token.token = ''
  }
}

export function toIncidentInput(item: BusinessIncident): IncidentUpdateInput {
  const { id, version, contracts, budgetProjects, ...fields } = item
  return {
    ...fields,
    id,
    version,
    contractIds: contracts.map((contract) => contract.id),
    budgetProjectIds: budgetProjects.map((project) => project.id),
  }
}

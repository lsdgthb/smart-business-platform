export interface ReportingScope {
  kind: 'ALL' | 'DEPARTMENT' | 'BUSINESS_GROUP' | 'OWNER' | 'NONE'
  departmentIds: string[]
  businessGroupIds: string[]
  ownerIds: string[]
}

export interface MetricRow { group: string | null; amountCents: string }
export type MetricDataState = 'READY' | 'ZERO' | 'NOT_ESTIMATED' | 'NO_RECORDS_IN_SCOPE' | 'EMPTY_DATABASE' | 'REQUEST_FAILED'
export interface MetricYearPoint { year: number; amountCents: string | null; dataState: MetricDataState }
export interface AppliedMetricFilter { field: string; operator: string; values: string[] }
export interface AppliedMetricQuery { year: number; groupBy: string; filters: AppliedMetricFilter[]; limit: number }
export type ReportingFilterField = 'PRIMARY_CATEGORY' | 'CONTRACT_STATUS' | 'PAYMENT_MONTH'
export interface ReportingFilter { field: ReportingFilterField; operator: 'EQ' | 'IN'; values: string[] }
export interface MetricDetailQuery { filters?: ReportingFilter[] }

export interface MetricResponse {
  metricId: string
  unit: 'CNY_CENTS'
  calculation: string
  sources: string[]
  definitionVersion: string
  asOf: string
  scope: ReportingScope
  appliedQuery: AppliedMetricQuery
  rows: MetricRow[]
  dataState: MetricDataState
  yearSeries: MetricYearPoint[]
}

export interface ReportingOverview {
  year: number
  comparisonYears: number[]
  asOf: string
  scope: ReportingScope
  metrics: MetricResponse[]
}

export interface MetricDetailRow {
  id: string
  subjectId: string
  subjectLabel: string
  period: string | null
  amountCents: string | null
  isEstimated: boolean
}

export interface MetricDetailResponse extends Omit<MetricResponse, 'rows' | 'dataState' | 'yearSeries'> {
  rows: MetricDetailRow[]
  selectedTotalCents: string | null
  dataState: MetricDataState
  hasNext: boolean
  nextCursor: string | null
}

interface CsrfToken { token: string; headerName: string }

export class ReportingApiProblemError extends Error {
  constructor(readonly status: number, readonly problem: { code?: string; detail?: string }) {
    super(problem.detail || problem.code || '经营概览暂时无法读取。')
  }
}

async function jsonOrThrow<T>(response: Response, fallback: string): Promise<T> {
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { code?: string; detail?: string } | null
    throw new ReportingApiProblemError(response.status, problem ?? { detail: fallback })
  }
  return response.json() as Promise<T>
}

async function csrf(): Promise<CsrfToken> {
  return jsonOrThrow<CsrfToken>(await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' }), '无法建立安全查询。')
}

export async function fetchOverview(year: number): Promise<ReportingOverview> {
  return jsonOrThrow<ReportingOverview>(
    await fetch(`/api/v1/reporting/overview?year=${encodeURIComponent(String(year))}`, { credentials: 'same-origin' }),
    '经营概览暂时无法读取。')
}

export async function fetchMetricDetailPage(metricId: string, year: number, asOf: string, query: MetricDetailQuery = {}, cursor?: string): Promise<MetricDetailResponse> {
  const token = await csrf()
  try {
    return jsonOrThrow<MetricDetailResponse>(await fetch('/api/v1/reporting/details/query', {
      method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', [token.headerName]: token.token },
      body: JSON.stringify({ metricId, year, limit: 50, asOf, ...query, ...(cursor ? { cursor } : {}) }),
    }), '指标明细暂时无法读取。')
  } finally {
    token.token = ''
  }
}

/** Retrieves all project-bound quarterly pages so their per-period rows reconcile to the overview aggregate. */
export async function fetchMetricDetails(metricId: string, year: number, asOf: string, query: MetricDetailQuery = {}): Promise<MetricDetailResponse> {
  let page = await fetchMetricDetailPage(metricId, year, asOf, query)
  if (metricId !== 'BUDGET_QUARTER_PLANNED') return page

  const rows = [...page.rows]
  const seenCursors = new Set<string>()
  while (page.hasNext) {
    const cursor = page.nextCursor
    if (!cursor || seenCursors.has(cursor)) throw new Error('季度预算明细分页响应无效，无法安全完成对账。')
    seenCursors.add(cursor)
    page = await fetchMetricDetailPage(metricId, year, page.asOf, query, cursor)
    rows.push(...page.rows)
  }
  return { ...page, rows, hasNext: false, nextCursor: null }
}

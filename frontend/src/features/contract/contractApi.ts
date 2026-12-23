import type {
  ContractClauseLedgerUpsert, ContractClauseUpsert, ContractExecutionLine, ContractLibraryQueryRequest,
  ContractDepartmentOption, ContractSheetBatchSaveResponse, ContractSheetItem, ContractSheetResponse, DictionaryItem,
} from '@/api/generated/types.gen'

export type { ContractClauseTerms, ContractExecutionLine, ContractMainDetails, ContractSheetItem } from '@/api/generated/types.gen'

const businessErrors: Record<string, string> = {
  CONTRACT_NUMBER_EXISTS: '该合同编号已存在。',
  CONTRACT_NUMBER_IMMUTABLE: '已保存的合同编号不可修改。',
  CONTRACT_REFERENCED: '该合同已被预算明细、支付分摊或异常事项引用，无法删除。',
  PAID_EXECUTION_LINE_RETIRE_FORBIDDEN: '已支付的条款无法删除。',
  CONTRACT_PAID_AMOUNT_REQUIRED: '已支付条款须填写支付日期和支付金额（含税）。',
  PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT: '实付金额不得低于已分摊金额。',
  PAYMENT_ALLOCATION_REQUIRES_PAID_SOURCE: '该条款已有支付分摊，须保持已支付。',
  EDIT_GRANT_REQUIRED: '编辑授权已到期，请重新授权后保存。',
  DATA_SCOPE_DENIED: '该合同超出您的数据权限范围。',
  IDEMPOTENCY_KEY_REUSED: '请求键已绑定其他请求，请重新保存。',
}

export class ContractApiProblemError extends Error {
  constructor(readonly status: number, readonly problem: { code?: string }) {
    super(businessErrors[problem.code ?? ''] ?? (status === 403 ? '您没有保存该合同的权限。' : '合同保存未完成，请检查输入后重试。'))
  }
}

async function post<T>(path: string, body: unknown, signal?: AbortSignal, idempotencyKey?: string): Promise<T> {
  const csrf = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin', signal })
  if (!csrf.ok) throw new Error('无法建立安全请求。')
  const token = await csrf.json() as { token: string; headerName: string }
  try {
    const response = await fetch(path, {
      method: 'POST', credentials: 'same-origin', signal,
      headers: { 'Content-Type': 'application/json', [token.headerName]: token.token,
        ...(idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {}) },
      body: JSON.stringify(body),
    })
    if (!response.ok) throw new ContractApiProblemError(response.status, await response.json().catch(() => ({})))
    return response.json() as Promise<T>
  } finally {
    token.token = ''
  }
}

function toClauseUpsert(line: ContractExecutionLine): ContractClauseUpsert {
  return {
    ...(line.version ? { id: line.id, version: line.version } : {}),
    sortOrder: line.sortOrder,
    active: line.active,
    taxIncludedAmountCents: line.taxIncludedAmountCents,
    taxExcludedAmountCents: line.taxExcludedAmountCents,
    clause: line.clause ?? {},
  }
}

export function toContractUpsert(item: ContractSheetItem, baseline?: ContractSheetItem): ContractClauseLedgerUpsert {
  const previousLines = new Map(baseline?.executionLines.map((line) => [line.id, line]))
  return {
    ...(item.version ? { id: item.id, version: item.version } : {}),
    contractNumber: item.contractNumber,
    name: item.name,
    active: item.active,
    counterparty: item.counterparty,
    signedDate: item.signedDate,
    effectiveStartDate: item.effectiveStartDate,
    expirationDate: item.expirationDate,
    totalAmountCents: item.totalAmountCents,
    archiveStatusCode: item.archiveStatusCode,
    contractStatusCode: item.contractStatusCode,
    autoRenewCode: item.autoRenewCode,
    exposureCode: item.exposureCode,
    procurementMajorCode: item.procurementMajorCode,
    procurementMinorCode: item.procurementMinorCode,
    procurementFiveCode: item.procurementFiveCode,
    tb1Code: item.tb1Code,
    tb2Code: item.tb2Code,
    tb3Code: item.tb3Code,
    departmentId: item.departmentId,
    businessGroupId: item.businessGroupId,
    ownerId: item.ownerId,
    details: item.details,
    executionLines: item.executionLines.flatMap((line) => {
      const previous = previousLines.get(line.id)
      const write = toClauseUpsert(line)
      return !previous || JSON.stringify(write) !== JSON.stringify(toClauseUpsert(previous)) ? [write] : []
    }),
  }
}

export function saveContractSheet(year: number, items: readonly ContractSheetItem[], baseline: readonly ContractSheetItem[], key: string) {
  const byId = new Map(baseline.map((row) => [row.id, row]))
  return post<ContractSheetBatchSaveResponse>(
    `/api/v1/contract-years/${year}/sheet/clause-batch-save`,
    { items: items.map((item) => toContractUpsert(item, byId.get(item.id))) }, undefined, key,
  )
}

export async function fetchContractServerRows(year?: number, signal?: AbortSignal): Promise<ContractSheetItem[]> {
  const rows: ContractSheetItem[] = []
  const seenCursors = new Set<string>()
  const request: ContractLibraryQueryRequest = { limit: 100, ...(year === undefined ? {} : { year }) }
  for (;;) {
    const page = await post<ContractSheetResponse>('/api/v1/contracts/sheet/query', request, signal)
    rows.push(...page.items)
    if (!page.page.hasNext) return rows
    const next = page.page.nextCursor
    if (!next || seenCursors.has(next)) throw new Error('合同分页响应异常，请重新加载。')
    seenCursors.add(next)
    request.cursor = next
  }
}

export async function fetchContractDictionary(type: string, year: number, signal?: AbortSignal): Promise<Pick<DictionaryItem, 'code' | 'labelRaw'>[]> {
  const response = await fetch(`/api/v1/dictionaries/${type}/candidates?year=${year}`, { credentials: 'same-origin', signal })
  if (!response.ok) throw new Error('选项暂时无法读取。')
  return response.json() as Promise<Pick<DictionaryItem, 'code' | 'labelRaw'>[]>
}

export async function fetchContractDepartmentOptions(signal?: AbortSignal): Promise<ContractDepartmentOption[]> {
  const response = await fetch('/api/v1/contracts/department-options', { credentials: 'same-origin', signal })
  if (!response.ok) throw new Error('部门选项暂时无法读取。')
  return response.json() as Promise<ContractDepartmentOption[]>
}

import type { ContractClauseTerms, ContractExecutionLine, ContractMainDetails, ContractSheetItem } from './contractApi'
import type { SheetConflictDetail } from '@/stores/sheetDraft'
import { formatYuanAmount } from '@/utils/money'
import { uuid } from '@/utils/identifier'
export { ownershipChoices, type OwnershipChoice } from '@/app/dataScopeOwnership'

export type ContractGridRow = ContractSheetItem & {
  sourceId: string
  rowEditable: boolean
  serial: string
  execution: ContractExecutionLine | null
  paymentClause: string
  paymentState: string
  labels: Record<string, string>
}

export const dictionaries = {
  archiveStatusCode: 'CONTRACT_ARCHIVE_STATUS', contractStatusCode: 'CONTRACT_STATUS',
  autoRenewCode: 'CONTRACT_AUTO_RENEW', exposureCode: 'CONTRACT_EXPOSURE', accrualStatusCode: 'CONTRACT_ACCRUAL_STATUS',
} as const

/** 信息科技投入 / 领域分类：文本下拉，与预算表使用同一份清单。 */
export const TECH_INVESTMENT_OPTIONS = [
  '1-基础设施建设投入', '2-电子设备采购投入', '3-软件采购投入', '4-系统开发项目投入',
  '5-系统运维投入', '6-信息科技咨询投入', '7-信息科技人力资源费用', '8-其他投入',
] as const
export const IT_DOMAIN_OPTIONS = [
  '信创替代建设', '基础设施运维', '（邮电、公杂）', '信息安全', '系统运维与工具', 'IT治理', '数据能力建设',
] as const

export const paymentStates = { NOT_REQUIRED: '无需支付', PAID: '已支付', ACCRUED: '已计提' } as const
export const accrualStates = { ACCRUED: '已计提', PAID: '已支付' } as const
const dictionaryFields = Object.keys(dictionaries) as (keyof typeof dictionaries)[]

export async function listContractLabels(contracts: readonly ContractSheetItem[], signal: AbortSignal): Promise<Record<string, string>> {
  const codes = new Map<string, [string, string]>()
  for (const contract of contracts) for (const field of dictionaryFields) {
    const code = contract[field]
    if (code) codes.set(`${field}:${code}`, [dictionaries[field], code])
  }
  const entries = await Promise.all([...codes].map(async ([key, [type, code]]) => {
    const response = await fetch(`/api/v1/dictionaries/${type}/items/${encodeURIComponent(code)}/history`, { credentials: 'same-origin', signal })
    return [key, response.ok ? ((await response.json()) as { labelRaw: string }).labelRaw : '待核对']
  }))
  return Object.fromEntries(entries)
}

export type ContractEditField = {
  label: string
  kind: 'text' | 'multiline' | 'money' | 'date' | 'select' | 'count' | 'department'
  choices?: Readonly<Record<string, string>>
} & (
  { area: 'root'; field: keyof ContractSheetItem } |
  { area: 'details'; field: keyof ContractMainDetails } |
  { area: 'line'; field: 'taxIncludedAmountCents' | 'inputTaxAmountCents' } |
  { area: 'clause'; field: keyof ContractClauseTerms }
)

/** 支付金额（不含税） = 支付金额（含税） − 税额，前端实时计算，保存后以服务端为准。 */
export function taxExcludedCents(line: ContractExecutionLine | null): string | null {
  if (!line?.taxIncludedAmountCents) return null
  const value = BigInt(line.taxIncludedAmountCents) - BigInt(line.inputTaxAmountCents ?? '0')
  return (value < 0n ? 0n : value).toString()
}

/** 计提金额（不含税） = 计提金额（含税） − 计提税额。 */
export function accrualExcludedCents(line: ContractExecutionLine | null): string | null {
  const accrual = line?.clause?.accrualAmountCents
  if (!accrual) return null
  const value = BigInt(accrual) - BigInt(line?.clause?.accrualTaxAmountCents ?? '0')
  return (value < 0n ? 0n : value).toString()
}

export function editFieldValue(row: ContractGridRow, input: ContractEditField): unknown {
  switch (input.area) {
    case 'root': return row[input.field]
    case 'details': return row.details?.[input.field]
    case 'line': return row.execution?.[input.field]
    case 'clause': return row.execution?.clause?.[input.field]
  }
}

export function calculateInputTax(line: ContractExecutionLine | null): string | null {
  if (line?.taxIncludedAmountCents != null && line.taxExcludedAmountCents != null) {
    return (BigInt(line.taxIncludedAmountCents) - BigInt(line.taxExcludedAmountCents)).toString()
  }
  return line?.inputTaxAmountCents ?? null
}

export function editTaxBasis(
  line: ContractExecutionLine, original: ContractExecutionLine | undefined,
  field: 'taxIncludedAmountCents' | 'inputTaxAmountCents', value: string | null,
): ContractExecutionLine {
  // 用户现在录入 支付金额（含税） 与 税额；不含税金额只作为展示公式，由服务端计算落库。
  const next: ContractExecutionLine = { ...line, [field]: value }
  if ((next.taxIncludedAmountCents ?? null) === (original?.taxIncludedAmountCents ?? null)
      && (next.inputTaxAmountCents ?? null) === (original?.inputTaxAmountCents ?? null)) {
    return { ...next, taxExcludedAmountCents: original?.taxExcludedAmountCents ?? next.taxExcludedAmountCents ?? null }
  }
  const included = next.taxIncludedAmountCents == null ? null : BigInt(next.taxIncludedAmountCents)
  const tax = next.inputTaxAmountCents == null ? null : BigInt(next.inputTaxAmountCents)
  const excluded = included == null || tax == null ? null : (included < tax ? 0n : included - tax).toString()
  return { ...next, taxExcludedAmountCents: excluded, calculatedInputTaxAmountCents: null }
}

export function blankContract(year: number, contractNumber: string, name: string, firstClause: string): ContractSheetItem {
  return { id: uuid(), version: '', year, contractNumber, name, active: true,
    executionLines: [{ ...insertClauseAtTop([])[0]!, clause: { text: firstClause || null } }],
    referenceCounts: { budgetProjects: 0, paymentAllocations: 0, incidents: 0 } }
}

export function insertClauseAtTop(lines: ContractExecutionLine[]): ContractExecutionLine[] {
  const ordered = [...lines].sort(lineOrder)
  const first = ordered[0]?.sortOrder ?? 1000
  const shifted = first > 0 ? ordered : ordered.map((line, index) => ({ ...line, sortOrder: 1000 + index }))
  return [{ id: uuid(), version: '', sortOrder: (first || 1000) - 1, active: true, paymentStatus: 'UNPAID', clause: {} }, ...shifted]
}

function lineOrder(a: ContractExecutionLine, b: ContractExecutionLine): number {
  return a.sortOrder - b.sortOrder || a.id.localeCompare(b.id)
}

type ClauseComparisonField = readonly [string, (line: ContractExecutionLine) => string | null | undefined, boolean?]
const clauseComparisonFields: readonly ClauseComparisonField[] = [
  ['支付条款', (line) => line.clause?.text],
  ['应付金额', (line) => line.clause?.payableAmountCents, true],
  ['已计提状态', (line) => line.clause?.accrualStatus ? accrualStates[line.clause.accrualStatus] : null],
  ['计提时间', (line) => line.clause?.accrualDate],
  ['计提金额', (line) => line.clause?.accrualAmountCents, true],
  ['支付状态', (line) => line.clause?.paymentStatus ? paymentStates[line.clause.paymentStatus] : null],
  ['支付日期', (line) => line.clause?.paymentDate],
  ['支付金额（含税）', (line) => line.taxIncludedAmountCents, true],
  ['不含税价', (line) => line.taxExcludedAmountCents, true],
]

export function compareContractClauses(local: ContractSheetItem, server: ContractSheetItem): SheetConflictDetail[] {
  const localById = new Map(local.executionLines.map((line) => [line.id, line]))
  const serverById = new Map(server.executionLines.map((line) => [line.id, line]))
  const allIds = new Set([...localById.keys(), ...serverById.keys()])
  const ordered = [...allIds].map((id) => localById.get(id) ?? serverById.get(id)!).sort(lineOrder)
  const out: SheetConflictDetail[] = []
  for (const [index, line] of ordered.entries()) {
    const localLine = localById.get(line.id)
    const serverLine = serverById.get(line.id)
    const localActive = !!localLine?.active
    const serverActive = !!serverLine?.active
    if (!localActive && !serverActive) continue
    const excerpt = line.clause?.text?.trim().split(/\r?\n/, 1)[0]?.slice(0, 32)
    const title = `第 ${index + 1} 条${excerpt ? `「${excerpt}」` : ''}`
    if (localActive !== serverActive) {
      out.push({ id: `${line.id}:active`, label: `${title} · 条款记录`,
        local: localActive ? '有效' : '已移除', server: serverActive ? '有效' : '无有效记录' })
    }
    for (const [label, read, money] of clauseComparisonFields) {
      const left = localLine ? read(localLine) || null : null
      const right = serverLine ? read(serverLine) || null : null
      if (left === right) continue
      out.push({ id: `${line.id}:${label}`, label: `${title} · ${label}`,
        local: left == null ? '—' : money ? `${formatYuanAmount(left)} 元` : left,
        server: right == null ? '—' : money ? `${formatYuanAmount(right)} 元` : right })
    }
  }
  return out
}

export function buildContractGridRows(
  contracts: readonly ContractSheetItem[], openYears: ReadonlySet<number>, dictionaryLabels: Record<string, string>,
  departmentLabels: Record<string, string> = {},
): ContractGridRow[] {
  const ordered = contracts.filter((contract) => contract.active).sort((a, b) => {
    if (!a.version || !b.version) return Number(!!a.version) - Number(!!b.version)
    const left = BigInt(a.groupSerial ?? '0')
    const right = BigInt(b.groupSerial ?? '0')
    return left === right ? a.id.localeCompare(b.id) : left > right ? -1 : 1
  })
  return ordered.flatMap((contract) => {
    const lines = contract.executionLines.filter((line) => line.active).sort(lineOrder)
    const labels = Object.fromEntries(dictionaryFields.map((field) => {
      const code = contract[field]
      return [field, code ? dictionaryLabels[`${field}:${code}`] ?? '待核对' : '']
    }))
    const requestDepartmentId = contract.details?.requestDepartmentId
    const costDepartmentId = contract.details?.costDepartmentId
    labels.requestDepartment = requestDepartmentId
      ? departmentLabels[requestDepartmentId] ?? '历史部门关联' : ''
    labels.costDepartment = costDepartmentId
      ? departmentLabels[costDepartmentId] ?? '历史部门关联' : ''
    return (lines.length ? lines : [null]).map((line) => ({
      ...contract,
      id: line ? `${contract.id}:${line.id}` : contract.id,
      sourceId: contract.id,
      rowEditable: openYears.has(contract.year),
      serial: contract.groupSerial ?? (contract.version ? '' : '待保存'),
      execution: line,
      paymentClause: line?.clause?.text ?? '',
      paymentState: line?.clause?.paymentStatus ? paymentStates[line.clause.paymentStatus] : '',
      labels,
    }))
  })
}

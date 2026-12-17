import { formatYuanAmount } from '@/utils/money'

export type MetricId =
  | 'BUDGET_ANNUAL_EXPECTED'
  | 'BUDGET_QUARTER_PLANNED'
  | 'CONTRACT_TOTAL'
  | 'CONTRACT_PAYABLE'
  | 'CONTRACT_ACCRUAL'
  | 'CONTRACT_PAID'
  | 'BUDGET_PROJECT_PAID'
  | 'CONTRACT_EXPOSURE'
  | 'INCIDENT_ESTIMATED_IMPACT'

export type MetricDataState =
  | 'READY'
  | 'ZERO'
  | 'NOT_ESTIMATED'
  | 'NO_RECORDS_IN_SCOPE'
  | 'EMPTY_DATABASE'
  | 'REQUEST_FAILED'

const METRIC_LABELS: Record<MetricId, string> = {
  BUDGET_ANNUAL_EXPECTED: '年度预计支出',
  BUDGET_QUARTER_PLANNED: '季度计划',
  CONTRACT_TOTAL: '合同总额',
  CONTRACT_PAYABLE: '合同应付',
  CONTRACT_ACCRUAL: '合同计提',
  CONTRACT_PAID: '实际支付',
  BUDGET_PROJECT_PAID: '项目已分摊',
  CONTRACT_EXPOSURE: '待付款金额',
  INCIDENT_ESTIMATED_IMPACT: '异常预计影响',
}

const STATE_LABELS: Record<MetricDataState, string> = {
  READY: '已统计',
  ZERO: '本年为零',
  NOT_ESTIMATED: '尚未估算',
  NO_RECORDS_IN_SCOPE: '暂无范围内记录',
  EMPTY_DATABASE: '暂无业务数据',
  REQUEST_FAILED: '暂时无法读取',
}

const CATEGORY_LABELS: Record<string, string> = {
  CAT_1_OPERATIONS: '1-运维费',
  CAT_2_COMMUNICATION: '2-通讯费',
  CAT_2_PROJECT: '2-项目支出',
  CAT_3_MISCELLANEOUS: '3-公杂费',
  CAT_4_SYSTEM_CONSTRUCTION: '4-系统建设',
  CAT_5_INFRASTRUCTURE_INTEGRATION: '5-基础设施集成建设',
  CAT_6_STANDARD_SOFTWARE: '6-标准化软件',
  CAT_7_OFFICE_EQUIPMENT: '7-办公设备',
}

export function metricLabel(metricId: string): string {
  return Object.hasOwn(METRIC_LABELS, metricId)
    ? METRIC_LABELS[metricId as MetricId]
    : '其他经营指标'
}

export function dataStateLabel(state: MetricDataState | undefined): string {
  return state ? STATE_LABELS[state] : '已统计'
}

export function categoryLabel(code: string | null): string {
  if (code === null) return '未分类'
  return CATEGORY_LABELS[code] ?? '其他分类'
}

export function displayAmount(amountCents: string | null, state?: MetricDataState): string {
  if (amountCents === null || state === 'NOT_ESTIMATED' || state === 'NO_RECORDS_IN_SCOPE'
    || state === 'EMPTY_DATABASE' || state === 'REQUEST_FAILED') return '—'
  return formatYuanAmount(amountCents)
}

export function yearChangeLabel(
  points: Array<{ year: number; amountCents: string | null; dataState: MetricDataState }>,
  selectedYear: number,
): string {
  const current = points.find((point) => point.year === selectedYear)
  const previous = points.find((point) => point.year === selectedYear - 1)
  if (!current || !previous || current.amountCents === null || previous.amountCents === null
    || !['READY', 'ZERO'].includes(current.dataState) || !['READY', 'ZERO'].includes(previous.dataState)) {
    return '暂无上年可比数据'
  }
  const currentAmount = BigInt(current.amountCents)
  const previousAmount = BigInt(previous.amountCents)
  if (previousAmount === 0n) return `较 ${selectedYear - 1} 年暂无可比比例`
  const changeTenths = ((currentAmount - previousAmount) * 1000n) / previousAmount
  const direction = changeTenths > 0n ? '增长' : changeTenths < 0n ? '下降' : '持平'
  if (changeTenths === 0n) return `较 ${selectedYear - 1} 年持平`
  const absolute = changeTenths < 0n ? -changeTenths : changeTenths
  return `较 ${selectedYear - 1} 年${direction} ${absolute / 10n}.${absolute % 10n}%`
}

export function quarterLabel(period: string | null): string {
  return ({ Q1: '第一季度', Q2: '第二季度', Q3: '第三季度', Q4: '第四季度' } as Record<string, string>)[period ?? '']
    ?? period
    ?? '未注明期间'
}

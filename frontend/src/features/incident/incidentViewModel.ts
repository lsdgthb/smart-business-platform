import type { DictionaryOption } from './incidentApi'

const statusFallback = {
  PENDING: '待处理',
  IN_PROGRESS: '处理中',
  RESOLVED: '已解决',
  CLOSED: '已关闭',
} as const

const typeFallback: Record<string, string> = {
  OPERATIONAL: '运营异常',
  FINANCIAL: '财务异常',
  COMPLIANCE: '合规异常',
}

const severityFallback: Record<string, string> = { LOW: '低', MEDIUM: '中', HIGH: '高' }

function dictionaryLabel(options: readonly DictionaryOption[], code: string, fallback: Readonly<Record<string, string>>): string {
  return options.find((option) => option.code === code)?.labelRaw ?? fallback[code] ?? '历史字典项'
}

export function incidentStatusLabel(options: readonly DictionaryOption[], code: string): string {
  return dictionaryLabel(options, code, statusFallback)
}

export function incidentTypeLabel(options: readonly DictionaryOption[], code: string): string {
  return dictionaryLabel(options, code, typeFallback)
}

export function incidentSeverityLabel(options: readonly DictionaryOption[], code: string): string {
  return dictionaryLabel(options, code, severityFallback)
}

export function fiscalYearStatusLabel(status: 'OPEN' | 'CLOSED'): string {
  return status === 'OPEN' ? '填报中' : '已关闭'
}

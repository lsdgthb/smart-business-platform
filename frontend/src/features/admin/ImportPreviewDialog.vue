<script setup lang="ts">
import { computed, onMounted, reactive } from 'vue'

import type { ImportPreview } from './importTypes'

const props = defineProps<{ preview: ImportPreview; year: number }>()
defineEmits<{ close: [] }>()

const hiddenColumns = new Set([
  'sourceId', 'sourceVersion', 'contractDetailSourceId', 'contractDetailSourceVersion',
  'monthlyDetailSourceId', 'monthlyDetailSourceVersion', 'executionLineSourceId', 'executionLineSourceVersion',
  'contractId', 'departmentId', 'businessGroupId', 'ownerId', 'requestDepartmentId', 'costDepartmentId',
])
const labels: Record<string, string> = {
  modelVersion: '预算模型', projectName: '项目/事项名称', primaryCategoryCode: '项目一级分类', secondaryCategoryCode: '项目二级分类',
  itCategoryCode: 'IT 分类', stockStatusCode: '存量/新增',
  projectStartDate: '项目开始时间', expectedAcceptanceDate: '预计验收时间', previousYearExecuted: '上一年度已执行金额（元）',
  projectAmount: '项目金额（元）', approvalAmount: '立项金额（元）', quarterOneTotal: '一季度（元）', quarterTwoTotal: '二季度（元）',
  quarterThreeTotal: '三季度（元）', quarterFourTotal: '四季度（元）', budgetAmountDescription: '年度预算金额说明',
  fixedAssetBudgetExcludingTax: '固定资产预算金额（不含税，元）', fixedAssetBudgetDescription: '固定资产预算说明',
  fixedAssetExecuted: '固定资产已执行金额（元）', contractFiscalYear: '合同年度', contractId: '关联合同', paymentStatusCode: '支付状态',
  paymentDate: '支付日期', paymentAmount: '支付金额（元）', writeOffAmount: '核销金额（元）', writeOffDate: '核销时间',
  annualExpectedExpenditure: '年度预计支出（万元，历史格式）', total: '人工合计（万元，历史格式）',
  lastYearAccrual: '上年计提（元）', currentYearAccrual: '本年计提（元）', currentYearBudget: '本年预算（元）',
  monthCode: '预算月份（历史格式）', plannedAmount: '月度计划（万元，历史格式）', monthlyDetailActive: '月度明细是否启用',
  executionRemarks: '预算执行备注', contractNumber: '合同编号', name: '合同名称', counterparty: '厂商', signedDate: '签署日期',
  effectiveStartDate: '合同开始日期', expirationDate: '合同到期日期', totalAmount: '合同总价款（元）', archiveStatusCode: '归档状态',
  contractStatusCode: '合同状态', autoRenewCode: '自动续签', exposureCode: '是否敞口', vendorGroupName: '最新厂商名称/集团名称/简称',
  payableAmount: '合同应付金额（元，历史根记录）', accrualStatusCode: '计提状态',
  procurementMajorCode: '采购大类', procurementMinorCode: '采购小类', procurementFiveCode: '“十四五”分类',
  tb1Code: 'T-B-1 一级分类', tb2Code: 'T-B-1 二级分类', tb3Code: 'T-B-1 三级分类',
  projectOwnerName: '项目负责人', handlerName: '经办人', signatoryName: '签署人', originalCopyCount: '原件份数',
  exposureAmount: '敞口金额（元）', executedExposureAmount: '已执行敞口金额（元）', remarks: '备注',
  executionLineSortOrder: '条款顺序', clauseText: '支付条款', clausePayableAmount: '条款应付金额（元）',
  clauseAccrualStatus: '计提状态', clauseAccrualDate: '计提日期', clauseAccrualAmount: '计提金额（元）',
  clausePaymentStatus: '支付状态', clausePaymentDate: '支付日期', taxIncludedAmount: '支付金额（含税，元）',
  taxExcludedAmount: '不含税价（元）', active: '是否启用', executionLineActive: '条款是否启用', contractDetailActive: '明细是否启用',
}

const dictionaryTypes: Record<string, string> = {
  primaryCategoryCode: 'BUDGET_CATEGORY', secondaryCategoryCode: 'BUDGET_CATEGORY', itCategoryCode: 'BUDGET_IT_CATEGORY',
  stockStatusCode: 'BUDGET_STOCK_STATUS', paymentStatusCode: 'BUDGET_PAYMENT_STATUS', monthCode: 'BUDGET_MONTH',
  archiveStatusCode: 'CONTRACT_ARCHIVE_STATUS', contractStatusCode: 'CONTRACT_STATUS', autoRenewCode: 'CONTRACT_AUTO_RENEW',
  exposureCode: 'CONTRACT_EXPOSURE', accrualStatusCode: 'CONTRACT_ACCRUAL_STATUS',
  procurementMajorCode: 'CONTRACT_PROCUREMENT_MAJOR', procurementMinorCode: 'CONTRACT_PROCUREMENT_MINOR',
  procurementFiveCode: 'CONTRACT_PROCUREMENT_FIVE', tb1Code: 'CONTRACT_TB1', tb2Code: 'CONTRACT_TB2', tb3Code: 'CONTRACT_TB3',
  clauseAccrualStatus: 'CONTRACT_ACCRUAL_STATUS', clausePaymentStatus: 'CONTRACT_PAYMENT_STATUS',
}
const booleanColumns = new Set(['active', 'executionLineActive', 'contractDetailActive', 'monthlyDetailActive'])
const modelLabels: Record<string, string> = { DETAIL: '新版合同明细', LEGACY: '历史月度预算' }
const directDictionaryLabels: Record<string, string> = {
  [dictionaryKey('BUDGET_PAYMENT_STATUS', 'PAID')]: '已支付',
  [dictionaryKey('BUDGET_PAYMENT_STATUS', 'ACCRUED')]: '已计提',
  [dictionaryKey('BUDGET_PAYMENT_STATUS', 'NOT_REQUIRED')]: '无需支付',
  [dictionaryKey('CONTRACT_PAYMENT_STATUS', 'PAID')]: '已支付',
  [dictionaryKey('CONTRACT_PAYMENT_STATUS', 'ACCRUED')]: '已计提',
  [dictionaryKey('CONTRACT_PAYMENT_STATUS', 'UNPAID')]: '未支付',
  [dictionaryKey('CONTRACT_PAYMENT_STATUS', 'NOT_REQUIRED')]: '无需支付',
  [dictionaryKey('CONTRACT_ACCRUAL_STATUS', 'ACCRUED')]: '已计提',
  [dictionaryKey('CONTRACT_ACCRUAL_STATUS', 'PAID')]: '已支付',
}
const moneyColumns = new Set([
  'previousYearExecuted', 'projectAmount', 'approvalAmount', 'quarterOneTotal', 'quarterTwoTotal', 'quarterThreeTotal',
  'quarterFourTotal', 'fixedAssetBudgetExcludingTax', 'fixedAssetExecuted', 'paymentAmount', 'writeOffAmount',
  'annualExpectedExpenditure', 'total', 'lastYearAccrual', 'currentYearAccrual', 'currentYearBudget', 'plannedAmount',
  'totalAmount', 'payableAmount', 'exposureAmount', 'executedExposureAmount', 'clausePayableAmount', 'clauseAccrualAmount',
  'taxIncludedAmount', 'taxExcludedAmount',
])
const legacyBudgetMoneyLabels: Record<string, string> = {
  quarterOneTotal: '一季度（万元，历史格式）', quarterTwoTotal: '二季度（万元，历史格式）',
  quarterThreeTotal: '三季度（万元，历史格式）', quarterFourTotal: '四季度（万元，历史格式）',
  lastYearAccrual: '上年计提（万元，历史格式）', currentYearAccrual: '本年计提（万元，历史格式）',
  currentYearBudget: '本年预算（万元，历史格式）', writeOffAmount: '核销金额（万元，历史格式）',
}
const dictionaryLabels = reactive(new Map<string, string>())
const isLegacyBudgetPreview = computed(() => props.preview.rows.some((row) => (
  Object.hasOwn(row, 'annualExpectedExpenditure') || Object.hasOwn(row, 'monthCode') || Object.hasOwn(row, 'plannedAmount')
)))

function dictionaryKey(type: string, code: string): string { return `${type}\u0000${code}` }

function formatMoney(value: string): string {
  const match = value.match(/^(-?)(\d+)(?:\.(\d{1,2}))?$/)
  if (!match) return value
  const [, sign, integer, fraction = ''] = match
  return `${sign}${integer!.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}.${fraction.padEnd(2, '0')}`
}

async function loadDictionaryLabels(): Promise<void> {
  const requested = new Map<string, { type: string; code: string }>()
  for (const row of props.preview.rows) {
    for (const [column, rawValue] of Object.entries(row)) {
      const type = dictionaryTypes[column]
      const code = rawValue?.trim()
      if (!type || !code) continue
      const key = dictionaryKey(type, code)
      if (!directDictionaryLabels[key]) requested.set(key, { type, code })
    }
  }
  await Promise.all([...requested.entries()].map(async ([key, item]) => {
    try {
      const response = await fetch(`/api/v1/dictionaries/${encodeURIComponent(item.type)}/items/${encodeURIComponent(item.code)}/history`, {
        credentials: 'same-origin',
      })
      if (!response.ok) throw new Error('dictionary label unavailable')
      const body = await response.json() as { labelRaw?: string }
      dictionaryLabels.set(key, body.labelRaw?.trim() || '业务名称暂不可用')
    } catch {
      dictionaryLabels.set(key, '业务名称暂不可用')
    }
  }))
}

function columns(row: Record<string, string>): string[] {
  return Object.keys(row).filter((column) => !hiddenColumns.has(column))
}
function label(column: string | null): string {
  if (!column) return ''
  if (isLegacyBudgetPreview.value && legacyBudgetMoneyLabels[column]) return legacyBudgetMoneyLabels[column]
  return labels[column] ?? '业务字段'
}

function displayValue(column: string, rawValue: string | undefined): string {
  const value = rawValue?.trim() ?? ''
  if (!value) return ''
  if (column === 'modelVersion') return modelLabels[value] ?? '业务模型暂不可用'
  if (booleanColumns.has(column)) {
    if (value.toLowerCase() === 'true') return '是'
    if (value.toLowerCase() === 'false') return '否'
    return '状态暂不可用'
  }
  const type = dictionaryTypes[column]
  if (type) {
    const key = dictionaryKey(type, value)
    return directDictionaryLabels[key] ?? dictionaryLabels.get(key) ?? '正在读取业务名称'
  }
  if (moneyColumns.has(column)) return formatMoney(value)
  return value
}

onMounted(() => { void loadDictionaryLabels() })
</script>

<template>
  <div class="backdrop" role="presentation" @click.self="$emit('close')">
    <section class="dialog" role="dialog" aria-modal="true" aria-labelledby="import-preview-title">
      <header>
        <div>
          <h2 id="import-preview-title">影响预览</h2>
          <p>{{ preview.rowCount }} 行已暂存，{{ preview.validRowCount }} 行可确认，{{ preview.errorCount }} 行需处理。</p>
        </div>
        <button type="button" aria-label="关闭影响预览" @click="$emit('close')">关闭</button>
      </header>
      <section v-if="preview.errors.length" class="errors" aria-live="polite">
        <h3>预检问题</h3>
        <ul>
          <li v-for="error in preview.errors" :key="`${error.rowNumber}-${error.code}`">
            第 {{ error.rowNumber }} 行{{ error.columnName ? `，${label(error.columnName)}` : '' }}：{{ error.message }}
          </li>
        </ul>
      </section>
      <section v-if="preview.rows.length" class="sample">
        <h3>前 50 行暂存数据</h3>
        <div class="scroll">
          <table>
            <thead><tr><th v-for="column in columns(preview.rows[0]!)" :key="column">{{ label(column) }}</th></tr></thead>
            <tbody><tr v-for="(row, index) in preview.rows" :key="index"><td v-for="column in columns(preview.rows[0]!)" :key="column">{{ displayValue(column, row[column]) }}</td></tr></tbody>
          </table>
        </div>
      </section>
    </section>
  </div>
</template>

<style scoped>
.backdrop { position: fixed; inset: 0; z-index: 20; display: grid; place-items: center; padding: 1rem; background: rgb(14 28 49 / 48%); }
.dialog { display: grid; gap: 1rem; width: min(68rem, 100%); max-height: min(44rem, 90vh); overflow: auto; border: 1px solid #b8c7dd; border-radius: .6rem; padding: 1.25rem; color: var(--platform-ink); background: #fff; box-shadow: 0 1.5rem 4rem rgb(18 37 63 / 26%); }
header { display: flex; align-items: start; justify-content: space-between; gap: 1rem; padding-bottom: .8rem; border-bottom: 3px solid var(--platform-blue); }
h2, h3, p { margin: 0; } header div { display: grid; gap: .35rem; } h2 { font-size: 1.25rem; } h3 { font-size: 1rem; }
button { border: 1px solid var(--platform-blue); border-radius: .35rem; padding: .5rem .7rem; color: var(--platform-blue); background: #fff; font: inherit; font-weight: 700; cursor: pointer; }
button:focus-visible { outline: 3px solid #f1bd3e; outline-offset: 2px; }
.errors { display: grid; gap: .5rem; border-left: 4px solid var(--platform-danger); padding: .7rem 1rem; background: #fff4f3; color: #7a271a; }.errors ul { margin: 0; padding-left: 1.15rem; }
.sample { display: grid; gap: .5rem; }.scroll { overflow: auto; border: 1px solid var(--platform-line); } table { width: 100%; border-collapse: collapse; font-size: .875rem; } th, td { min-width: 9rem; padding: .55rem; border: 1px solid var(--platform-line); text-align: left; white-space: nowrap; } th { color: #223b67; background: #edf3ff; }
@media (prefers-reduced-motion: reduce) { * { scroll-behavior: auto; } }
</style>

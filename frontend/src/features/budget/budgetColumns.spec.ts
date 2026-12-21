import { describe, expect, it } from 'vitest'

import DateRangeFilter from '@/components/business-sheet/DateRangeFilter.vue'
import { budgetDetailColumnDefs } from './budgetColumns'

describe('budgetDetailColumnDefs', () => {
  it('按 V21 顺序展示逐合同尾列，纳入公式排在核销时间之后，并保护公式、分类和合同引用', () => {
    const columns = budgetDetailColumnDefs
    const fields = columns.map((column) => column.field ?? column.colId)

    expect(fields.slice(-10)).toEqual([
      'paymentStatusCode', 'paymentDate', 'paymentAmountCents', 'taxAmountCents', 'paymentAmountExcludingTaxCents',
      'writeOffAmountCents', 'writeOffDate', 'includedInAnnualBudgetCents', 'executionRemarks', 'actions',
    ])
    expect(columns.at(-1)).toMatchObject({ colId: 'actions', headerName: '操作', editable: false })
    for (const field of [
      'expenseCategoryCode', 'primaryCategoryCode', 'secondaryCategoryCode',
      'annualExpectedExpenditureCents', 'contractNumber', 'contractName', 'includedInAnnualBudgetCents',
      'paymentAmountExcludingTaxCents',
    ]) {
      expect(columns.find((column) => (column.field ?? column.colId) === field)?.editable).toBe(false)
    }
    expect(columns.find((column) => column.field === 'paymentAmountCents')?.headerName).toBe('支付金额（含税）')
    expect(columns.find((column) => column.field === 'taxAmountCents')?.headerName).toBe('税额')
  })

  it('项目金额已接入独立字段，项目字段纵向合并而明细字段逐行编辑', () => {
    const columns = budgetDetailColumnDefs
    const projectAmount = columns.find((column) => column.field === 'projectAmountCents')
    const paymentAmount = columns.find((column) => column.field === 'paymentAmountCents')

    expect(projectAmount).toMatchObject({ editable: true })
    expect(projectAmount?.spanRows).toEqual(expect.any(Function))
    expect(paymentAmount).toMatchObject({ editable: expect.any(Function), sortable: true })
    expect(paymentAmount?.spanRows).toBeUndefined()
    expect(columns.find((column) => column.field === 'paymentDate')).toMatchObject({ filter: DateRangeFilter })
  })

  it('项目内容/信息科技投入紧随项目名称，组别负责人存量随后，领域分类位于预算金额说明之后', () => {
    const columns = budgetDetailColumnDefs
    const fields = columns.map((column) => column.field ?? column.colId)
    expect(fields.slice(4, 10)).toEqual([
      'projectName', 'projectContent', 'techInvestmentType',
      'businessGroupName', 'ownerName', 'stockStatusCode',
    ])
    // 领域分类在预算金额说明之后、固定资产预算金额之前
    expect(fields[fields.indexOf('budgetAmountDescription') + 1]).toBe('itCategoryCode')

    const itCategory = columns.find((column) => column.field === 'itCategoryCode')!
    expect(itCategory.headerName).toBe('领域分类')
    const stockStatus = columns.find((column) => column.field === 'stockStatusCode')!
    const format = (column: typeof itCategory, value: string) =>
      (column.valueFormatter as (params: { value: string }) => string)({ value })
    expect(format(itCategory, 'IT_DATA_CAPABILITY_BUILDING')).toBe('数据能力建设')
    expect(format(stockStatus, 'STOCK_NEW')).toBe('新增')
    expect(columns.find((column) => column.field === 'businessGroupName')).toMatchObject({ editable: true })
    expect(columns.find((column) => column.field === 'ownerName')).toMatchObject({ editable: true })
  })

  it('金额使用精确分值排序，日期列支持区间筛选，文本列可叠加筛选', () => {
    const columns = budgetDetailColumnDefs
    const paymentAmount = columns.find((column) => column.field === 'paymentAmountCents')!
    const paymentComparator = paymentAmount.comparator as (left: string, right: string) => number
    expect(paymentComparator('9007199254740993', '9007199254740992')).toBe(1)
    expect(paymentComparator('100', '100')).toBe(0)
    expect(paymentComparator('99', '100')).toBe(-1)

    const paymentDate = columns.find((column) => column.field === 'paymentDate')!
    const writeOffDate = columns.find((column) => column.field === 'writeOffDate')!
    expect(paymentDate.filter).toBe(DateRangeFilter)
    expect(writeOffDate.filter).toBe(DateRangeFilter)

    expect(columns.find((column) => column.field === 'contractNumber')?.filter).toBe('agTextColumnFilter')
    expect(columns.find((column) => column.field === 'contractName')?.filter).toBe('agTextColumnFilter')
    expect(columns.find((column) => column.field === 'executionRemarks')?.filter).toBe('agTextColumnFilter')
  })
})

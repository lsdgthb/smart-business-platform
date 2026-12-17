import { describe, expect, it } from 'vitest'

import { budgetDetailColumnDefs } from './budgetColumns'

describe('budgetDetailColumnDefs', () => {
  it('按 V21 顺序展示逐合同尾列，并保护公式、分类和合同引用', () => {
    const columns = budgetDetailColumnDefs
    const fields = columns.map((column) => column.field ?? column.colId)

    expect(fields.slice(-7)).toEqual([
      'paymentStatusCode', 'paymentDate', 'paymentAmountCents', 'includedInAnnualBudgetCents',
      'writeOffAmountCents', 'writeOffDate', 'executionRemarks',
    ])
    for (const field of [
      'expenseCategoryCode', 'primaryCategoryCode', 'secondaryCategoryCode',
      'annualExpectedExpenditureCents', 'contractNumber', 'contractName', 'includedInAnnualBudgetCents',
    ]) {
      expect(columns.find((column) => (column.field ?? column.colId) === field)?.editable).toBe(false)
    }
  })

  it('项目金额已接入独立字段，项目字段纵向合并而明细字段逐行编辑', () => {
    const columns = budgetDetailColumnDefs
    const projectAmount = columns.find((column) => column.field === 'projectAmountCents')
    const paymentAmount = columns.find((column) => column.field === 'paymentAmountCents')

    expect(projectAmount).toMatchObject({ editable: true })
    expect(projectAmount?.spanRows).toEqual(expect.any(Function))
    expect(paymentAmount).toMatchObject({ editable: expect.any(Function), sortable: true })
    expect(paymentAmount?.spanRows).toBeUndefined()
    expect(columns.find((column) => column.field === 'paymentDate')).toMatchObject({ filter: 'agDateColumnFilter' })
  })

  it('按 PRD 展示中文 IT 分类、组别、负责人和存量状态，不暴露技术代码', () => {
    const columns = budgetDetailColumnDefs
    const fields = columns.map((column) => column.field ?? column.colId)
    expect(fields.slice(5, 9)).toEqual([
      'itCategoryCode', 'businessGroupName', 'ownerName', 'stockStatusCode',
    ])

    const itCategory = columns.find((column) => column.field === 'itCategoryCode')!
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
    const dateComparator = (paymentDate.filterParams as { comparator: (filterDate: Date, value: string) => number }).comparator
    const filterDate = new Date(2026, 4, 15)
    expect(dateComparator(filterDate, '2026-05-14')).toBe(-1)
    expect(dateComparator(filterDate, '2026-05-15')).toBe(0)
    expect(dateComparator(filterDate, '2026-05-16')).toBe(1)

    expect(columns.find((column) => column.field === 'contractNumber')?.filter).toBe('agTextColumnFilter')
    expect(columns.find((column) => column.field === 'contractName')?.filter).toBe('agTextColumnFilter')
    expect(columns.find((column) => column.field === 'executionRemarks')?.filter).toBe('agTextColumnFilter')
  })
})

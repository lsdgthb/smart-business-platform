import { describe, expect, it } from 'vitest'

import type { BudgetProject } from '@/api/generated/types.gen'
import {
  buildBudgetDetailGridRows,
  fixedBudgetCategoryBranches,
  normalizeBudgetProjectCategories,
  type BudgetCategoryBranch,
} from './budgetRows'

const branches: BudgetCategoryBranch[] = [
  fixedBudgetCategoryBranches()[0]!,
  fixedBudgetCategoryBranches()[10]!,
]

function project(overrides: Partial<BudgetProject> = {}): BudgetProject {
  return {
    id: 'project-1',
    year: 2026,
    modelVersion: 'DETAIL',
    projectName: '预算项目甲',
    primaryCategoryCode: 'CAT_1_OPERATIONS',
    secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
    annualExpectedExpenditureCents: '43000000',
    quarterOneTotalCents: '0',
    quarterTwoTotalCents: '0',
    quarterThreeTotalCents: '0',
    quarterFourTotalCents: '0',
    active: true,
    version: '7',
    contractDetails: [
      {
        id: 'detail-1', version: '2', contractFiscalYear: 2025, contractId: 'contract-1',
        paymentStatusCode: 'PAID', paymentAmountCents: '25000000', writeOffAmountCents: '500000',
        includedInAnnualBudgetCents: '24500000', active: true, contractDisplayStatus: 'AVAILABLE',
        contractNumber: 'HT-2025-001', contractName: '跨年合同甲',
      },
      {
        id: 'detail-retired', version: '3', contractFiscalYear: 2024, contractId: 'contract-retired',
        paymentStatusCode: 'ACCRUED', paymentAmountCents: '1', includedInAnnualBudgetCents: '1',
        active: false, contractDisplayStatus: 'AVAILABLE', contractNumber: 'OLD', contractName: '已停用明细',
      },
      {
        id: 'detail-2', version: '1', contractFiscalYear: 2026, contractId: 'contract-2',
        paymentStatusCode: 'ACCRUED', paymentAmountCents: '18000000', writeOffAmountCents: null,
        includedInAnnualBudgetCents: '18000000', active: true, contractDisplayStatus: 'LINKED_BUT_UNAVAILABLE',
        contractNumber: null, contractName: null,
      },
    ],
    monthlyDetails: [],
    legacyMonthlyDetails: [],
    actualPaymentSummary: { allocatedPaymentCents: '0' },
    ...overrides,
  }
}

describe('buildBudgetDetailGridRows', () => {
  it('逐合同明细展平，保留不可见关联，并给无明细项目和空分类提供插入锚点', () => {
    const withoutDetails = project({
      id: 'project-2', projectName: '资本项目乙', primaryCategoryCode: 'CAT_5_INFRASTRUCTURE_INTEGRATION',
      secondaryCategoryCode: null, contractDetails: [], version: '1',
    })

    const rows = buildBudgetDetailGridRows(branches, [project(), withoutDetails])

    expect(rows.map((row) => row.id)).toEqual([
      'detail-1', 'detail-2', 'project:project-2',
    ])
    expect(rows[0]).toMatchObject({
      sourceId: 'project-1', detailId: 'detail-1', contractNumber: 'HT-2025-001',
      contractName: '跨年合同甲', paymentAmountCents: '25000000', includedInAnnualBudgetCents: '24500000',
    })
    expect(rows[1]).toMatchObject({
      sourceId: 'project-1', detailId: 'detail-2', contractDisplayStatus: 'LINKED_BUT_UNAVAILABLE',
      contractNumber: '已关联（信息暂不可用）', contractName: '已关联（信息暂不可用）',
    })
    expect(rows[2]).toMatchObject({
      sourceId: 'project-2', detailId: null, projectName: '资本项目乙', addDetail: true,
    })
  })

  it('空分类仍渲染新增项目占位行，但不伪造 0.00 元金额', () => {
    const rows = buildBudgetDetailGridRows(branches, [])

    expect(rows).toEqual([
      expect.objectContaining({ id: 'category:CAT_1_OPERATIONS:CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', sourceId: null, addProject: true }),
      expect.objectContaining({ id: 'category:CAT_5_INFRASTRUCTURE_INTEGRATION:', sourceId: null, addProject: true }),
    ])
    for (const row of rows) {
      expect(row.annualExpectedExpenditureCents).toBeUndefined()
      expect(row.quarterOneTotalCents).toBeUndefined()
      expect(row.quarterTwoTotalCents).toBeUndefined()
      expect(row.quarterThreeTotalCents).toBeUndefined()
      expect(row.quarterFourTotalCents).toBeUndefined()
      expect(row.actualPaymentSummary).toBeUndefined()
    }
  })

  it('本年度预计支出按四季度之和实时计算，并保留已录入的零值金额', () => {
    const rows = buildBudgetDetailGridRows(branches, [project({
      projectAmountCents: '0',
      annualExpectedExpenditureCents: '99999999',
      quarterOneTotalCents: '13000000',
      quarterTwoTotalCents: '12000000',
      quarterThreeTotalCents: '11000000',
      quarterFourTotalCents: '7000000',
    })])

    expect(rows[0]).toMatchObject({
      sourceId: 'project-1',
      projectAmountCents: '0',
      // 服务器旧值 99999999 被本地公式（四季度之和 43000000）覆盖展示
      annualExpectedExpenditureCents: '43000000',
      quarterOneTotalCents: '13000000',
    })
  })

  it('无论字典返回顺序如何，费用性 1–3 类始终排在资本性 4–7 类之前', () => {
    const rows = buildBudgetDetailGridRows([...branches].reverse(), [])

    expect(rows.map((row) => row.primaryKey)).toEqual([
      'CAT_1_OPERATIONS', 'CAT_5_INFRASTRUCTURE_INTEGRATION',
    ])
  })

  it('把误存到一级字段的 1.1 项目归回固定首行，并剔除历史和额外分类', () => {
    const legacy = project({
      id: 'legacy-project',
      projectName: '应归入 1.1 的项目',
      primaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
      secondaryCategoryCode: null,
      contractDetails: [],
    })
    const rogue = project({
      id: 'rogue-project',
      projectName: '额外分类项目',
      primaryCategoryCode: 'UNAPPROVED_PRIMARY',
      secondaryCategoryCode: null,
      contractDetails: [],
    })
    const fixedBranches = fixedBudgetCategoryBranches()
    const normalized = normalizeBudgetProjectCategories([legacy, rogue])
    const rows = buildBudgetDetailGridRows(fixedBranches, normalized)

    expect(normalized).toEqual([
      expect.objectContaining({
        id: 'legacy-project',
        primaryCategoryCode: 'CAT_1_OPERATIONS',
        secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
      }),
    ])
    expect(rows[0]).toMatchObject({
      sourceId: 'legacy-project',
      primaryLabel: '1-运维费',
      secondaryLabel: '1.1-信息系统运维',
    })
    expect(rows.some((row) => row.sourceId === 'rogue-project')).toBe(false)
    expect(rows.map((row) => `${row.expenseLabel}/${row.primaryLabel}/${row.secondaryLabel}`).join('|'))
      .not.toContain('历史')
  })
})

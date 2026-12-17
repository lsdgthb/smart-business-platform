import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { BudgetProject } from '@/api/generated/types.gen'
import {
  saveBudgetDetailProjects,
  searchBudgetContractOptions,
  toBudgetDetailProjectUpsert,
} from './budgetApi'

function detailProject(): BudgetProject {
  return {
    id: '00000000-0000-0000-0000-000000000001', year: 2026, modelVersion: 'DETAIL',
    projectName: '项目甲', primaryCategoryCode: 'CAT_1', secondaryCategoryCode: 'CAT_1_1',
    businessGroupName: '数据组', ownerName: '张三',
    projectStartDate: null, expectedAcceptanceDate: null, previousYearExecutedCents: '10',
    projectAmountCents: '20', approvalAmountCents: '30', annualExpectedExpenditureCents: '300',
    quarterOneTotalCents: '0', quarterTwoTotalCents: '0', quarterThreeTotalCents: '0', quarterFourTotalCents: '0',
    budgetAmountDescription: null, fixedAssetBudgetExcludingTaxCents: null,
    fixedAssetBudgetDescription: null, fixedAssetExecutedCents: null, remarks: '原备注', active: true,
    departmentId: '00000000-0000-0000-0000-000000000011', businessGroupId: null, ownerId: null,
    version: '7',
    contractDetails: [
      {
        id: '00000000-0000-0000-0000-000000000101', version: '2', contractFiscalYear: 2025,
        contractId: '00000000-0000-0000-0000-000000000201', paymentStatusCode: 'PAID',
        paymentDate: '2026-01-02', paymentAmountCents: '10000', writeOffAmountCents: '1000',
        writeOffDate: '2026-02-03', includedInAnnualBudgetCents: '9000', executionRemarks: '可见',
        active: true, contractDisplayStatus: 'AVAILABLE', contractNumber: 'HT-1', contractName: '合同一',
      },
      {
        id: '00000000-0000-0000-0000-000000000102', version: '4', contractFiscalYear: 2024,
        contractId: '00000000-0000-0000-0000-000000000202', paymentStatusCode: 'ACCRUED',
        paymentDate: null, paymentAmountCents: '20000', writeOffAmountCents: null,
        writeOffDate: null, includedInAnnualBudgetCents: '20000', executionRemarks: '不可见但必须保留',
        active: true, contractDisplayStatus: 'LINKED_BUT_UNAVAILABLE', contractNumber: null, contractName: null,
      },
    ],
    monthlyDetails: [], legacyMonthlyDetails: [], actualPaymentSummary: { allocatedPaymentCents: '0' },
  }
}

function response(body: unknown, status = 200): Response {
  return { ok: status >= 200 && status < 300, status, json: async () => body } as Response
}

beforeEach(() => vi.restoreAllMocks())

describe('预算 DETAIL API 适配', () => {
  it('完整发送根事实，但只发送变化的合同明细且永不发送公式和历史金额', () => {
    const baseline = detailProject()
    const changed = structuredClone(baseline)
    changed.remarks = '只改根备注'

    const rootOnly = toBudgetDetailProjectUpsert(changed, baseline)

    expect(rootOnly).toMatchObject({
      id: baseline.id, version: '7', modelVersion: 'DETAIL', projectName: '项目甲', remarks: '只改根备注',
      businessGroupName: '数据组', ownerName: '张三',
      contractDetails: [],
    })
    expect(rootOnly).not.toHaveProperty('annualExpectedExpenditureCents')
    expect(rootOnly).not.toHaveProperty('includedInAnnualBudgetCents')
    expect(rootOnly).not.toHaveProperty('legacyAnnualExpectedExpenditureCents')
    expect(rootOnly).not.toHaveProperty('monthlyDetails')

    changed.contractDetails[1].paymentAmountCents = '25000'
    const childChanged = toBudgetDetailProjectUpsert(changed, baseline)
    expect(childChanged.contractDetails).toEqual([expect.objectContaining({
      id: baseline.contractDetails[1].id, version: '4', contractId: baseline.contractDetails[1].contractId,
      paymentAmountCents: '25000', executionRemarks: '不可见但必须保留',
    })])
    expect(childChanged.contractDetails?.[0]).not.toHaveProperty('includedInAnnualBudgetCents')
    expect(childChanged.contractDetails).toHaveLength(1)
  })

  it('保存到 detail-batch-save，并按编号或名称跨年度搜索候选', async () => {
    const project = detailProject()
    const fetch = vi.fn()
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ items: [project], warnings: [] }))
      .mockResolvedValueOnce(response({ items: [{
        id: 'contract-2025', year: 2025, contractNumber: 'HT-2025-001', name: '历史合同', active: true, version: '1',
      }], page: { limit: 50, hasNext: false, nextCursor: null } }))
    vi.stubGlobal('fetch', fetch)

    await saveBudgetDetailProjects(2026, [project], [project], 'budget-detail-key')
    const options = await searchBudgetContractOptions({ search: 'HT 甲', limit: 50 })

    expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/budget-years/2026/projects/detail-batch-save', expect.objectContaining({
      method: 'POST', credentials: 'same-origin',
      headers: expect.objectContaining({ 'Idempotency-Key': 'budget-detail-key', 'X-XSRF-TOKEN': 'csrf' }),
    }))
    expect(fetch).toHaveBeenNthCalledWith(3, '/api/v1/contracts/options?search=HT+%E7%94%B2&limit=50', {
      credentials: 'same-origin',
    })
    expect(options.items[0]).toMatchObject({ year: 2025, contractNumber: 'HT-2025-001' })
  })
})

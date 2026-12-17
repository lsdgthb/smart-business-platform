import { describe, expect, it } from 'vitest'

import type { BudgetProject, ContractOption } from '@/api/generated/types.gen'
import { useBudgetDetailDraft } from './useBudgetDetailDraft'

function project(id = 'project-1'): BudgetProject {
  return {
    id, year: 2026, modelVersion: 'DETAIL', projectName: '项目甲',
    businessGroupName: '数据组', ownerName: '张三',
    primaryCategoryCode: 'CAT_1', secondaryCategoryCode: 'CAT_1_1',
    annualExpectedExpenditureCents: '30000', quarterOneTotalCents: '0', quarterTwoTotalCents: '0',
    quarterThreeTotalCents: '0', quarterFourTotalCents: '0', active: true, version: '7',
    contractDetails: [
      {
        id: `${id}-detail-1`, version: '1', contractFiscalYear: 2025, contractId: 'contract-1',
        paymentStatusCode: 'PAID', paymentAmountCents: '10000', writeOffAmountCents: null,
        includedInAnnualBudgetCents: '10000', executionRemarks: '第一条', active: true,
        contractDisplayStatus: 'AVAILABLE', contractNumber: 'HT-1', contractName: '合同一',
      },
      {
        id: `${id}-detail-2`, version: '3', contractFiscalYear: 2026, contractId: 'contract-2',
        paymentStatusCode: 'ACCRUED', paymentAmountCents: '20000', writeOffAmountCents: null,
        includedInAnnualBudgetCents: '20000', executionRemarks: '第二条', active: true,
        contractDisplayStatus: 'AVAILABLE', contractNumber: 'HT-2', contractName: '合同二',
      },
    ],
    monthlyDetails: [], legacyMonthlyDetails: [], actualPaymentSummary: { allocatedPaymentCents: '0' },
  }
}

const option: ContractOption = {
  id: 'contract-3', year: 2024, contractNumber: 'HT-3', name: '跨年合同三', active: true, version: '1',
}

describe('useBudgetDetailDraft', () => {
  it('通过明细行身份只修改第二条明细，并只把一个聚合根标为变化', () => {
    const draft = useBudgetDetailDraft()
    const baseline = project()
    draft.setBaseline([baseline])

    const result = draft.applyGridUpdates([
      { rowId: 'project-1-detail-2', field: 'paymentAmountCents', value: '24500025' },
    ])

    expect(result).toEqual({ applied: true, retryInvalidated: false, limitExceeded: false })
    expect(draft.changedProjects.value).toHaveLength(1)
    expect(draft.projects.value[0].contractDetails[0]).toEqual(baseline.contractDetails[0])
    expect(draft.projects.value[0].contractDetails[1]).toMatchObject({
      id: 'project-1-detail-2', paymentAmountCents: '24500025', executionRemarks: '第二条',
    })
    expect(draft.projects.value[0].annualExpectedExpenditureCents).toBe('30000')
    expect(draft.projects.value[0].version).toBe('7')
  })

  it('新增、停用、放弃和 100 根上限均保持原子性', () => {
    const draft = useBudgetDetailDraft()
    const projects = Array.from({ length: 101 }, (_, index) => project(`project-${index + 1}`))
    draft.setBaseline(projects)

    const detailId = draft.insertDetail('project-1', option)
    expect(detailId).toMatch(/^draft-detail-/)
    expect(draft.projects.value[0].contractDetails[0]).toMatchObject({
      id: detailId, contractId: 'contract-3', contractFiscalYear: 2024,
      paymentStatusCode: 'ACCRUED', contractNumber: 'HT-3', contractName: '跨年合同三',
    })

    draft.retireDetail('project-1', detailId!)
    expect(draft.projects.value[0].contractDetails.some((detail) => detail.id === detailId)).toBe(false)
    draft.retireDetail('project-1', 'project-1-detail-1')
    expect(draft.projects.value[0].contractDetails[0].active).toBe(false)

    draft.discard()
    expect(draft.isDirty.value).toBe(false)
    expect(draft.projects.value).toEqual(projects)

    const first99 = projects.slice(0, 99).map((item) => ({ rowId: item.contractDetails[0].id, field: 'executionRemarks', value: '已改' }))
    expect(draft.applyGridUpdates(first99).applied).toBe(true)
    const overflow = projects.slice(99).map((item) => ({ rowId: item.contractDetails[0].id, field: 'executionRemarks', value: '不得部分写入' }))
    expect(draft.applyGridUpdates(overflow)).toMatchObject({ applied: false, limitExceeded: true })
    expect(draft.changedProjects.value).toHaveLength(99)
    expect(draft.projects.value[99].contractDetails[0].executionRemarks).toBe('第一条')
  })

  it('未知结果可原键重试，后续修改会作废旧键，成功响应替换临时身份和版本', () => {
    const draft = useBudgetDetailDraft()
    draft.setBaseline([project()])
    const detailId = draft.insertDetail('project-1', option)!
    const firstKey = draft.startSave()
    draft.finishSave('unknown')
    expect(draft.startSave()).toBe(firstKey)

    draft.applyGridUpdates([{ rowId: detailId, field: 'executionRemarks', value: '新增说明' }])
    const secondKey = draft.startSave()
    expect(secondKey).not.toBe(firstKey)

    const sent = structuredClone(draft.changedProjects.value)
    const saved = project()
    saved.version = '8'
    saved.contractDetails = [{
      ...sent[0].contractDetails.find((detail) => detail.id === detailId)!,
      id: 'server-detail-3', version: '0', includedInAnnualBudgetCents: '0',
    }, ...saved.contractDetails]
    draft.acceptSaved([saved], sent)
    draft.finishSave('success')

    expect(draft.isDirty.value).toBe(false)
    expect(draft.projects.value[0].version).toBe('8')
    expect(draft.projects.value[0].contractDetails[0]).toMatchObject({ id: 'server-detail-3', version: '0' })
  })
})

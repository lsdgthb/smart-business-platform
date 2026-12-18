import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import PaymentAllocationHistoryPage from './PaymentAllocationHistoryPage.vue'
import { useAuthStore } from '@/stores/auth'

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

const contract = {
  id: 'contract-1', year: 2026, contractNumber: 'HT-2026-001', name: '历史网络合同', active: true, version: '3',
  referenceCounts: { budgetProjects: 1, paymentAllocations: 1, incidents: 0 },
  executionLines: [
    { id: 'paid-line', version: '2', sortOrder: 1, active: true, paymentStatus: 'PAID',
      actualPaymentDate: '2026-06-01', paymentAmountCents: '100000' },
    { id: 'unpaid-line', version: '0', sortOrder: 2, active: true, paymentStatus: 'UNPAID' },
  ],
}

const sourceView = {
  contractFiscalYear: 2026, contractId: 'contract-1', contractNumber: 'HT-2026-001', contractName: '历史网络合同',
  executionLineId: 'paid-line', actualPaymentDate: '2026-06-01', sourcePaymentAmountCents: '100000', sourceVersion: '2',
  allocatedAmountCents: '60000', remainingUnallocatedCents: '40000', hasHiddenAllocations: false,
  allocations: [{ id: 'allocation-1', version: '1', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
    budgetContractDetailId: 'detail-1', budgetFiscalYear: 2026, targetProjectId: 'project-1', targetProjectName: '信息系统运维',
    targetContractId: 'contract-1', targetContractNumber: 'HT-2026-001', targetContractName: '历史网络合同',
    active: true, allocationAmountCents: '60000' }],
}

function authorize(permissions: string[]): void {
  useAuthStore().currentUser = {
    userId: 'admin-1', displayName: '平台管理员', roles: ['PLATFORM_ADMIN'], permissions,
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: '2099-12-31T23:59:59Z',
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.restoreAllMocks()
})

describe('PaymentAllocationHistoryPage', () => {
  it('平台管理员可搜索已支付条款并从管理页打开仅撤回的历史分摊抽屉', async () => {
    authorize(['IAM_ADMIN', 'CONTRACT_VIEW', 'BUDGET_VIEW', 'BUDGET_EDIT'])
    const fetch = vi.fn(async (input: string | URL | Request) => {
      const path = String(input)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/contracts/sheet/query') return response({
        items: [contract], page: { limit: 100, hasNext: false, nextCursor: null },
      })
      if (path === '/api/v1/contract-years/2026/execution-lines/paid-line/payment-allocations') return response(sourceView)
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationHistoryPage)
    await flushPromises()

    expect(wrapper.get('[data-testid="payment-allocation-history"]').text()).toContain('HT-2026-001')
    expect(wrapper.text()).not.toContain('unpaid-line')
    await wrapper.get('[aria-label="搜索历史支付分摊"]').setValue('不存在')
    expect(wrapper.text()).toContain('没有匹配的已支付条款')
    await wrapper.get('[aria-label="搜索历史支付分摊"]').setValue('历史网络')
    await wrapper.get('[data-testid="history-allocation-open-paid-line"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('#payment-allocation-title').text()).toBe('历史支付分摊')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('信息系统运维')
    expect(wrapper.find('[data-testid="allocation-candidates"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="allocation-withdraw-allocation-1"]').text()).toBe('撤回')
  })

  it('缺少合同或预算查看权限时不读取历史数据并显示权限说明', async () => {
    authorize(['IAM_ADMIN'])
    const fetch = vi.fn()
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationHistoryPage)
    await flushPromises()

    expect(wrapper.get('[role="status"]').text()).toContain('还需要合同和预算查看权限')
    expect(fetch).not.toHaveBeenCalled()
  })
})

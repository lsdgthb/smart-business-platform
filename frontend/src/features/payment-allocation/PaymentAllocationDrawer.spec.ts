import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import PaymentAllocationDrawer from './PaymentAllocationDrawer.vue'

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

const sourceView = {
  contractFiscalYear: 2026,
  contractId: 'contract-1',
  contractNumber: 'HT-2026-001',
  contractName: '主干网络合同',
  executionLineId: 'line-1',
  actualPaymentDate: '2026-03-18',
  sourcePaymentAmountCents: '100000',
  sourceVersion: '3',
  allocatedAmountCents: '85000',
  remainingUnallocatedCents: '15000',
  hasHiddenAllocations: false,
  allocations: [
    {
      id: 'allocation-a', version: '1', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
      budgetContractDetailId: 'detail-a', budgetFiscalYear: 2026, targetProjectId: 'project-a',
      targetProjectName: '项目甲', targetContractId: 'contract-1', targetContractNumber: 'HT-2026-001',
      targetContractName: '主干网络合同', active: true, allocationAmountCents: '60000',
    },
    {
      id: 'allocation-b', version: '0', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
      budgetContractDetailId: 'detail-b', budgetFiscalYear: 2027, targetProjectId: 'project-b',
      targetProjectName: '项目乙', targetContractId: 'contract-1', targetContractNumber: 'HT-2026-001',
      targetContractName: '主干网络合同', active: true, allocationAmountCents: '25000',
    },
  ],
}

const targetPage = {
  items: [{
    budgetFiscalYear: 2027, budgetContractDetailId: 'detail-c', budgetProjectId: 'project-c', projectName: '项目丙',
    contractFiscalYear: 2026, contractId: 'contract-1', contractNumber: 'HT-2026-001', contractName: '主干网络合同',
    paymentStatusCode: 'PAID', paymentDate: '2027-01-15', paymentAmountCents: '180000', version: '2',
  }],
  page: { limit: 50, hasNext: false, nextCursor: null },
}

const targetView = {
  budgetFiscalYear: 2026,
  budgetContractDetailId: 'detail-a',
  budgetProjectId: 'project-a',
  projectName: '项目甲',
  contractFiscalYear: 2026,
  contractId: 'contract-1',
  contractNumber: 'HT-2026-001',
  contractName: '主干网络合同',
  paymentStatusCode: 'PAID',
  paymentDate: '2026-03-20',
  paymentAmountCents: '60000',
  receivedAllocatedAmountCents: '60000',
  hasHiddenSources: false,
  allocations: [{
    id: 'allocation-a', version: '1', executionLineId: 'line-1', sourceContractFiscalYear: 2026,
    sourceContractId: 'contract-1', sourceContractNumber: 'HT-2026-001', sourceContractName: '主干网络合同',
    actualPaymentDate: '2026-03-18', sourcePaymentAmountCents: '100000', sourceAllocatedAmountCents: '85000',
    sourceRemainingUnallocatedCents: '15000', active: true, allocationAmountCents: '60000',
  }],
}

const sourcePage = {
  items: [{
    contractFiscalYear: 2026, contractId: 'contract-1', contractNumber: 'HT-2026-001', contractName: '主干网络合同',
    executionLineId: 'line-2', actualPaymentDate: '2026-04-10', sourcePaymentAmountCents: '200000', sourceVersion: '0',
    allocatedAmountCents: '25000', remainingUnallocatedCents: '175000',
  }],
  page: { limit: 50, hasNext: false, nextCursor: null },
}

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn(async (input: string | URL | Request) => {
    const path = String(input)
    if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') return response(sourceView)
    if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
    if (path === '/api/v1/budget-years/2026/contract-details/detail-a/payment-allocations') return response(targetView)
    if (path === '/api/v1/budget-years/2026/contract-details/detail-a/allocation-sources?limit=50') return response(sourcePage)
    throw new Error(`Unexpected request: ${path}`)
  }))
})

afterEach(() => vi.unstubAllGlobals())

describe('PaymentAllocationDrawer', () => {
  it('历史管理模式只查询现有分摊并只允许撤回有效记录', async () => {
    const afterWithdrawal = { ...sourceView, allocatedAmountCents: '25000', remainingUnallocatedCents: '75000',
      allocations: sourceView.allocations.map((item) => ({ ...item, active: false })) }
    let withdrawn = false
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') {
        return response(withdrawn ? afterWithdrawal : { ...sourceView,
          allocations: [sourceView.allocations[0], { ...sourceView.allocations[1], active: false }] })
      }
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2026/payment-allocations' && init?.method === 'POST') {
        expect(JSON.parse(String(init.body))).toMatchObject({ id: 'allocation-a', version: '1', active: false })
        withdrawn = true
        return response({ id: 'allocation-a', version: '2' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, { props: {
      context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
      canEdit: true, hasActiveGrant: () => true, withdrawOnly: true,
    } })
    await flushPromises()

    expect(wrapper.find('[data-testid="allocation-candidates"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="allocation-save"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="allocation-correct-allocation-a"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="allocation-withdraw-allocation-a"]').text()).toBe('撤回')
    expect(wrapper.find('[data-testid="allocation-withdraw-allocation-b"]').exists()).toBe(false)

    await wrapper.get('[data-testid="allocation-withdraw-allocation-a"]').trigger('click')
    await flushPromises()
    expect(withdrawn).toBe(true)
  })

  it('从合同权威付款打开时展示完整余额、现有分摊和可选预算目标', async () => {
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
      attachTo: document.body,
    })
    await flushPromises()

    expect(wrapper.get('[role="dialog"]').attributes('aria-labelledby')).toBe('payment-allocation-title')
    expect(wrapper.get('[data-testid="allocation-source-summary"]').text()).toContain('HT-2026-001 主干网络合同')
    expect(wrapper.get('[data-testid="source-payment-amount"]').text()).toContain('1,000.00 元')
    expect(wrapper.get('[data-testid="source-allocated-amount"]').text()).toContain('850.00 元')
    expect(wrapper.get('[data-testid="source-remaining-amount"]').text()).toContain('150.00 元')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('项目甲')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('600.00 元')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('项目乙')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('250.00 元')
    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).toContain('项目丙')
    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).toContain('2027 年预算')

    wrapper.unmount()
  })

  it('从预算明细打开时展示收到的分摊和每个付款来源的完整余额', async () => {
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'target', budgetYear: 2026, detailId: 'detail-a' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="allocation-target-summary"]').text()).toContain('项目甲')
    expect(wrapper.get('[data-testid="allocation-target-summary"]').text()).toContain('HT-2026-001 主干网络合同')
    expect(wrapper.get('[data-testid="target-payment-amount"]').text()).toContain('600.00 元')
    expect(wrapper.get('[data-testid="target-received-amount"]').text()).toContain('600.00 元')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('支付 1,000.00 元')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('待分摊 150.00 元')
    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).toContain('2026-04-10')
    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).toContain('待分摊 1,750.00 元')
  })

  it('合同端和预算端候选都读取完整分页并展示第 51 笔', async () => {
    const fiftyTargets = Array.from({ length: 50 }, (_, index) => ({
      ...targetPage.items[0], budgetContractDetailId: `detail-${index + 1}`, projectName: `预算目标${index + 1}`,
    }))
    const fiftySources = Array.from({ length: 50 }, (_, index) => ({
      ...sourcePage.items[0], executionLineId: `source-${index + 1}`, actualPaymentDate: `2026-04-${String((index % 28) + 1).padStart(2, '0')}`,
    }))
    const fetch = vi.fn(async (input: string | URL | Request) => {
      const path = String(input)
      if (path.endsWith('/payment-allocations') && path.includes('/execution-lines/')) return response(sourceView)
      if (path.endsWith('/payment-allocations') && path.includes('/contract-details/')) return response(targetView)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') {
        return response({ items: fiftyTargets, page: { limit: 50, hasNext: true, nextCursor: 'target-page-2' } })
      }
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50&cursor=target-page-2') {
        return response({ items: [{ ...targetPage.items[0], budgetContractDetailId: 'detail-51', projectName: '第51笔预算目标' }], page: { limit: 50, hasNext: false, nextCursor: null } })
      }
      if (path === '/api/v1/budget-years/2026/contract-details/detail-a/allocation-sources?limit=50') {
        return response({ items: fiftySources, page: { limit: 50, hasNext: true, nextCursor: 'source-page-2' } })
      }
      if (path === '/api/v1/budget-years/2026/contract-details/detail-a/allocation-sources?limit=50&cursor=source-page-2') {
        return response({ items: [{ ...sourcePage.items[0], executionLineId: 'source-51', actualPaymentDate: '2026-12-31' }], page: { limit: 50, hasNext: false, nextCursor: null } })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)

    const sourceDrawer = mount(PaymentAllocationDrawer, { props: {
      context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' }, canEdit: true, hasActiveGrant: () => true,
    } })
    await flushPromises()
    expect(sourceDrawer.get('[data-testid="allocation-candidates"]').text()).toContain('第51笔预算目标')
    sourceDrawer.unmount()

    const targetDrawer = mount(PaymentAllocationDrawer, { props: {
      context: { side: 'target', budgetYear: 2026, detailId: 'detail-a' }, canEdit: true, hasActiveGrant: () => true,
    } })
    await flushPromises()
    expect(targetDrawer.get('[data-testid="allocation-candidates"]').text()).toContain('2026-12-31')
  })

  it('从合同端新增分摊时按分字符串提交并在成功后刷新余额', async () => {
    let saved = false
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') {
        return response(saved ? {
          ...sourceView,
          allocatedAmountCents: '100000',
          remainingUnallocatedCents: '0',
          allocations: [...sourceView.allocations, {
            ...sourceView.allocations[0], id: 'allocation-c', version: '0', budgetContractDetailId: 'detail-c',
            targetProjectId: 'project-c', targetProjectName: '项目丙', budgetFiscalYear: 2027, allocationAmountCents: '15000',
          }],
        } : sourceView)
      }
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2027/payment-allocations') {
        expect(init?.method).toBe('POST')
        expect(init?.credentials).toBe('same-origin')
        expect(init?.headers).toMatchObject({ 'X-XSRF-TOKEN': 'csrf-token', 'Content-Type': 'application/json' })
        expect((init?.headers as Record<string, string>)['Idempotency-Key']).toMatch(/^[A-Za-z0-9._-]+$/)
        expect(JSON.parse(String(init?.body))).toEqual({
          targetModel: 'CONTRACT_DETAIL',
          budgetContractDetailId: 'detail-c',
          executionLineId: 'line-1',
          allocationAmountCents: '15000',
          active: true,
        })
        saved = true
        return response({ id: 'allocation-c', version: '0', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
          budgetContractDetailId: 'detail-c', executionLineId: 'line-1', active: true, allocationAmountCents: '15000',
          sourcePaymentAmountCents: '100000', allocatedAmountCents: '100000', remainingUnallocatedCents: '0' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    await wrapper.get('input[value="detail-c"]').setValue()
    await wrapper.get('[data-testid="allocation-amount"]').setValue('150.00')
    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()

    expect(saved).toBe(true)
    expect(wrapper.get('[data-testid="source-remaining-amount"]').text()).toContain('0.00 元')
    expect(wrapper.emitted('saved')).toHaveLength(1)
  })

  it('从预算端选择权威付款并新增到当前预算明细', async () => {
    let saved = false
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/budget-years/2026/contract-details/detail-a/payment-allocations') {
        return response(saved ? {
          ...targetView,
          receivedAllocatedAmountCents: '70000',
          allocations: [...targetView.allocations, {
            ...targetView.allocations[0], id: 'allocation-new', version: '0', executionLineId: 'line-2',
            actualPaymentDate: '2026-04-10', sourcePaymentAmountCents: '200000', sourceAllocatedAmountCents: '35000',
            sourceRemainingUnallocatedCents: '165000', allocationAmountCents: '10000',
          }],
        } : targetView)
      }
      if (path === '/api/v1/budget-years/2026/contract-details/detail-a/allocation-sources?limit=50') return response(sourcePage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2026/payment-allocations') {
        expect(JSON.parse(String(init?.body))).toEqual({
          targetModel: 'CONTRACT_DETAIL',
          budgetContractDetailId: 'detail-a',
          executionLineId: 'line-2',
          allocationAmountCents: '10000',
          active: true,
        })
        saved = true
        return response({ id: 'allocation-new', version: '0', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
          budgetContractDetailId: 'detail-a', executionLineId: 'line-2', active: true, allocationAmountCents: '10000',
          sourcePaymentAmountCents: '200000', allocatedAmountCents: '35000', remainingUnallocatedCents: '165000' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'target', budgetYear: 2026, detailId: 'detail-a' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    await wrapper.get('input[value="line-2"]').setValue()
    await wrapper.get('[data-testid="allocation-amount"]').setValue('100.00')
    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()

    expect(saved).toBe(true)
    expect(wrapper.get('[data-testid="target-received-amount"]').text()).toContain('700.00 元')
  })

  it('更正现有分摊时提交原来源、原目标、ID 和字符串版本', async () => {
    let saved = false
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') {
        return response(saved ? {
          ...sourceView,
          allocatedAmountCents: '80000', remainingUnallocatedCents: '20000',
          allocations: sourceView.allocations.map((item) => item.id === 'allocation-a'
            ? { ...item, version: '2', allocationAmountCents: '55000' } : item),
        } : sourceView)
      }
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2026/payment-allocations') {
        expect(JSON.parse(String(init?.body))).toEqual({
          id: 'allocation-a',
          version: '1',
          targetModel: 'CONTRACT_DETAIL',
          budgetContractDetailId: 'detail-a',
          executionLineId: 'line-1',
          allocationAmountCents: '55000',
          active: true,
        })
        saved = true
        return response({ id: 'allocation-a', version: '2', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
          budgetContractDetailId: 'detail-a', executionLineId: 'line-1', active: true, allocationAmountCents: '55000',
          sourcePaymentAmountCents: '100000', allocatedAmountCents: '80000', remainingUnallocatedCents: '20000' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="allocation-correct-allocation-a"]').trigger('click')
    expect((wrapper.get('[data-testid="allocation-edit-amount"]').element as HTMLInputElement).value).toBe('600')
    await wrapper.get('[data-testid="allocation-edit-amount"]').setValue('550.00')
    await wrapper.get('[data-testid="allocation-edit-save"]').trigger('click')
    await flushPromises()

    expect(saved).toBe(true)
    expect(wrapper.get('[data-testid="source-remaining-amount"]').text()).toContain('200.00 元')
    expect(wrapper.get('[data-testid="allocation-list"]').text()).toContain('550.00 元')
  })

  it('停用和恢复分摊时保留金额及绑定并逐次使用新版本', async () => {
    let phase: 'active' | 'inactive' | 'restored' = 'active'
    const writes: unknown[] = []
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') {
        const first = sourceView.allocations[0]
        const changed = phase === 'active' ? first : { ...first, version: phase === 'inactive' ? '2' : '3', active: phase === 'restored' }
        return response({
          ...sourceView,
          allocatedAmountCents: phase === 'inactive' ? '25000' : '85000',
          remainingUnallocatedCents: phase === 'inactive' ? '75000' : '15000',
          allocations: [changed, sourceView.allocations[1]],
        })
      }
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2026/payment-allocations') {
        const body = JSON.parse(String(init?.body))
        writes.push(body)
        phase = body.active ? 'restored' : 'inactive'
        return response({ id: 'allocation-a', version: phase === 'inactive' ? '2' : '3', targetModel: 'CONTRACT_DETAIL',
          monthlyDetailId: null, budgetContractDetailId: 'detail-a', executionLineId: 'line-1', active: body.active,
          allocationAmountCents: '60000', sourcePaymentAmountCents: '100000',
          allocatedAmountCents: phase === 'inactive' ? '25000' : '85000', remainingUnallocatedCents: phase === 'inactive' ? '75000' : '15000' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="allocation-toggle-allocation-a"]').trigger('click')
    await flushPromises()
    expect(writes[0]).toEqual({ id: 'allocation-a', version: '1', targetModel: 'CONTRACT_DETAIL',
      budgetContractDetailId: 'detail-a', executionLineId: 'line-1', allocationAmountCents: '60000', active: false })
    expect(wrapper.get('[data-testid="allocation-toggle-allocation-a"]').text()).toBe('恢复')
    expect(wrapper.get('[data-testid="source-remaining-amount"]').text()).toContain('750.00 元')

    await wrapper.get('[data-testid="allocation-toggle-allocation-a"]').trigger('click')
    await flushPromises()
    expect(writes[1]).toEqual({ id: 'allocation-a', version: '2', targetModel: 'CONTRACT_DETAIL',
      budgetContractDetailId: 'detail-a', executionLineId: 'line-1', allocationAmountCents: '60000', active: true })
    expect(wrapper.get('[data-testid="allocation-toggle-allocation-a"]').text()).toBe('停用')
    expect(wrapper.get('[data-testid="source-remaining-amount"]').text()).toContain('150.00 元')
  })

  it('已计提预算明细只读回查且不请求现金付款来源候选', async () => {
    const fetch = vi.fn(async (input: string | URL | Request) => {
      const path = String(input)
      if (path === '/api/v1/budget-years/2026/contract-details/detail-accrued/payment-allocations') {
        return response({ ...targetView, budgetContractDetailId: 'detail-accrued', paymentStatusCode: 'ACCRUED',
          paymentDate: null, receivedAllocatedAmountCents: '0', allocations: [] })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'target', budgetYear: 2026, detailId: 'detail-accrued' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="allocation-target-summary"]').text()).toContain('已计提')
    expect(wrapper.get('[data-testid="allocation-accrued-note"]').text()).toContain('不能作为现金付款进行分摊')
    expect(wrapper.find('[data-testid="allocation-amount"]').exists()).toBe(false)
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it('服务器结果未知时保留输入并以同一幂等键原样重试', async () => {
    const keys: string[] = []
    let attempts = 0
    const fetch = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') return response(sourceView)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2027/payment-allocations') {
        attempts++
        keys.push((init?.headers as Record<string, string>)['Idempotency-Key'])
        if (attempts === 1) return response({ code: 'SERVER_ERROR' }, 500)
        return response({ id: 'allocation-c', version: '0', targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
          budgetContractDetailId: 'detail-c', executionLineId: 'line-1', active: true, allocationAmountCents: '15000',
          sourcePaymentAmountCents: '100000', allocatedAmountCents: '100000', remainingUnallocatedCents: '0' })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()
    await wrapper.get('input[value="detail-c"]').setValue()
    await wrapper.get('[data-testid="allocation-amount"]').setValue('150.00')

    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('暂时无法确认保存结果，输入和重试键已保留')
    expect((wrapper.get('[data-testid="allocation-amount"]').element as HTMLInputElement).value).toBe('150.00')
    expect((wrapper.get('input[value="detail-c"]').element as HTMLInputElement).checked).toBe(true)

    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
  })

  it('合同端按字面搜索受权预算目标并替换候选列表', async () => {
    const fetch = vi.fn(async (input: string | URL | Request) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') return response(sourceView)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50&query=%E9%A1%B9%E7%9B%AE%25_') {
        return response({ items: [{ ...targetPage.items[0], budgetContractDetailId: 'detail-search', projectName: '项目%_专项' }],
          page: { limit: 50, hasNext: false, nextCursor: null } })
      }
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="allocation-target-search"]').setValue('项目%_')
    await wrapper.get('[data-testid="allocation-target-search-submit"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).toContain('项目%_专项')
    expect(wrapper.get('[data-testid="allocation-candidates"]').text()).not.toContain('项目丙')
  })

  it('在抽屉内循环键盘焦点，并在 Esc 关闭后还给原入口', async () => {
    const opener = document.createElement('button')
    opener.textContent = '打开支付分摊'
    document.body.append(opener)
    opener.focus()
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
      attachTo: document.body,
    })
    await flushPromises()

    const buttons = wrapper.findAll('button:not([disabled])')
    expect(document.activeElement).toBe(buttons[0]!.element)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true }))
    expect(document.activeElement).toBe(buttons.at(-1)!.element)

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await flushPromises()
    expect(wrapper.emitted('close')).toHaveLength(1)
    expect(document.activeElement).toBe(opener)
    wrapper.unmount()
    opener.remove()
  })

  it('授权到期时不发写请求并保留已选择目标和输入金额', async () => {
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => false,
      },
    })
    await flushPromises()
    await wrapper.get('input[value="detail-c"]').setValue()
    await wrapper.get('[data-testid="allocation-amount"]').setValue('150.00')

    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.emitted('requestEdit')).toHaveLength(1)
    expect(wrapper.get('[role="alert"]').text()).toContain('编辑授权已到期')
    expect((wrapper.get('[data-testid="allocation-amount"]').element as HTMLInputElement).value).toBe('150.00')
    expect(vi.mocked(fetch).mock.calls.some(([path]) => String(path) === '/api/v1/auth/csrf')).toBe(false)
  })

  it('超额校验失败时显示中文原因并保留可调整草稿', async () => {
    const fetch = vi.fn(async (input: string | URL | Request) => {
      const path = String(input)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/payment-allocations') return response(sourceView)
      if (path === '/api/v1/contract-years/2026/execution-lines/line-1/allocation-targets?limit=50') return response(targetPage)
      if (path === '/api/v1/auth/csrf') return response({ token: 'csrf-token', headerName: 'X-XSRF-TOKEN' })
      if (path === '/api/v1/budget-years/2027/payment-allocations') return response({ code: 'PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT' }, 422)
      throw new Error(`Unexpected request: ${path}`)
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(PaymentAllocationDrawer, {
      props: {
        context: { side: 'source', contractYear: 2026, executionLineId: 'line-1' },
        canEdit: true,
        hasActiveGrant: () => true,
      },
    })
    await flushPromises()
    await wrapper.get('input[value="detail-c"]').setValue()
    await wrapper.get('[data-testid="allocation-amount"]').setValue('200.00')
    await wrapper.get('[data-testid="allocation-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('超过来源实付金额')
    expect((wrapper.get('[data-testid="allocation-amount"]').element as HTMLInputElement).value).toBe('200.00')
    expect((wrapper.get('input[value="detail-c"]').element as HTMLInputElement).checked).toBe(true)
  })
})

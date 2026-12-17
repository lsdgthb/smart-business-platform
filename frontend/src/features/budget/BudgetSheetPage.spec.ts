import { createPinia, setActivePinia, type Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { BudgetProject, ContractOption } from '@/api/generated/types.gen'
import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import { useAuthStore } from '@/stores/auth'
import BudgetContractPicker from './BudgetContractPicker.vue'
import BudgetProjectCreateDialog from './BudgetProjectCreateDialog.vue'
import BudgetSheetPage from './BudgetSheetPage.vue'
import type { BudgetDetailGridRow } from './budgetRows'

interface TestColumn {
  field?: string
  cellRendererParams?: {
    onAddProject?: (row: BudgetDetailGridRow) => void
    onAddDetail?: (projectId: string) => void
  }
}

let pinia: Pinia

function project(overrides: Partial<BudgetProject> = {}): BudgetProject {
  return {
    id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', year: 2026, modelVersion: 'DETAIL',
    projectName: '网络改造', primaryCategoryCode: 'CAT_1_OPERATIONS',
    secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
    projectStartDate: '2026-01-02', expectedAcceptanceDate: null, annualExpectedExpenditureCents: '43000000',
    quarterOneTotalCents: '0', quarterTwoTotalCents: '0', quarterThreeTotalCents: '0', quarterFourTotalCents: '0',
    active: true, version: '7', departmentId: null, businessGroupId: null, ownerId: null,
    contractDetails: [
      {
        id: 'detail-1', version: '0', contractFiscalYear: 2025, contractId: 'contract-1', paymentStatusCode: 'PAID',
        paymentDate: '2026-01-15', paymentAmountCents: '25000000', writeOffAmountCents: '500000', writeOffDate: '2026-02-01',
        includedInAnnualBudgetCents: '24500000', executionRemarks: '第一笔', active: true,
        contractDisplayStatus: 'AVAILABLE', contractNumber: 'HT-2025-001', contractName: '跨年合同甲',
      },
      {
        id: 'detail-2', version: '1', contractFiscalYear: 2026, contractId: 'contract-2', paymentStatusCode: 'ACCRUED',
        paymentDate: null, paymentAmountCents: '18000000', writeOffAmountCents: null, writeOffDate: null,
        includedInAnnualBudgetCents: '18000000', executionRemarks: '第二笔', active: true,
        contractDisplayStatus: 'AVAILABLE', contractNumber: 'HT-2026-002', contractName: '本年合同乙',
      },
    ],
    monthlyDetails: [], legacyMonthlyDetails: [], actualPaymentSummary: { allocatedPaymentCents: '0' },
    ...overrides,
  }
}

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function authorize(permissions = ['BUDGET_VIEW', 'BUDGET_EDIT']): void {
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: '预算编辑', roles: [], permissions,
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: new Date(Date.now() + 60_000).toISOString(),
  }
}

const gridStub = {
  name: 'AgGridVue',
  props: { columnDefs: { type: Array, required: true }, rowData: { type: Array, required: true } },
  template: '<div data-testid="grid-stub" />',
}

function initialResponses(items: BudgetProject[] = [project()], page = { limit: 100, hasNext: false, nextCursor: null }) {
  return [
    response([{ year: 2026, status: 'OPEN', version: '1' }, { year: 2027, status: 'OPEN', version: '1' }]),
    response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }),
    response({ items, page }),
  ]
}

function stubBudgetFetch(fetch: ReturnType<typeof vi.fn>): void {
  vi.stubGlobal('fetch', (path: string, init?: RequestInit) => {
    if (!path.startsWith('/api/v1/dictionaries/BUDGET_CATEGORY/candidates?')) return fetch(path, init)
    const parent = new URL(path, 'http://localhost').searchParams.get('parentCode')
    const children = parent === null ? [{ code: 'EXPENSE', labelRaw: '费用性支出' }]
      : parent === 'EXPENSE' ? [{ code: 'OPERATING', labelRaw: '1. 运维' }]
        : parent === 'OPERATING' ? [{ code: 'NETWORK', labelRaw: '网络' }] : []
    return Promise.resolve(response(children))
  })
}

async function mountPage(fetch: ReturnType<typeof vi.fn>, items: BudgetProject[] = [project()]) {
  for (const item of initialResponses(items)) fetch.mockResolvedValueOnce(item)
  stubBudgetFetch(fetch)
  authorize()
  const wrapper = mount(BudgetSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  vi.restoreAllMocks()
  window.history.replaceState({}, '', '/budget')
})

describe('BudgetSheetPage DETAIL 整表', () => {
  it('从异常回源时定位可见预算项目，并按原 URL 返回筛选与分页状态', async () => {
    const returnTo = '/incidents?year=2026&section=manual&status=PENDING&incidentPage=3&warningPage=2'
    window.history.replaceState({}, '', `/budget?year=2026&from=incidents&projectId=${project().id}&returnTo=${encodeURIComponent(returnTo)}`)
    const wrapper = await mountPage(vi.fn())

    expect(wrapper.get('[data-testid="budget-source-location"]').text()).toContain('已定位预算项目：网络改造')
    await wrapper.get('[data-testid="source-return"]').trigger('click')
    expect(`${window.location.pathname}${window.location.search}`).toBe(returnTo)
  })

  it('逐合同显示两行，并展示服务端公式金额和跨年合同', async () => {
    const wrapper = await mountPage(vi.fn())
    const rows = wrapper.findComponent(BusinessSheet).props('rows') as unknown as BudgetDetailGridRow[]

    expect(rows).toHaveLength(14)
    expect(rows[0]).toMatchObject({ id: 'detail-1', contractFiscalYear: 2025, contractNumber: 'HT-2025-001' })
    expect(rows[0]).toMatchObject({ primaryLabel: '1-运维费', secondaryLabel: '1.1-信息系统运维' })
    expect(rows.map((row) => row.secondaryLabel).filter(Boolean).slice(0, 3)).toEqual([
      '1.1-信息系统运维', '1.1-信息系统运维', '1.2-信息安全运维',
    ])
    expect(wrapper.text()).not.toContain('历史分类')
    expect(wrapper.get('[data-testid="budget-formula-summary"]').text()).toContain('430,000.00 元')
    expect(wrapper.get('[data-testid="budget-formula-summary"]').text()).toContain('245,000.00 元')
    expect(wrapper.get('[data-testid="budget-formula-summary"]').text()).toContain('180,000.00 元')
  })

  it('只改第二条支付金额时使用 DETAIL 差量保存，第一条和公式字段不进入写请求', async () => {
    const fetch = vi.fn()
    const wrapper = await mountPage(fetch)
    const saved = project({ version: '8', annualExpectedExpenditureCents: '49500025', contractDetails: [
      project().contractDetails[0],
      { ...project().contractDetails[1], version: '2', paymentAmountCents: '24500025', includedInAnnualBudgetCents: '24500025' },
    ] })
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ items: [saved], warnings: [] }))

    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [
      { rowId: 'detail-2', field: 'paymentAmountCents', value: '24500025' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const call = fetch.mock.calls.find(([path]) => path === '/api/v1/budget-years/2026/projects/detail-batch-save')
    const body = JSON.parse(call![1].body)
    expect(body.items[0].contractDetails).toEqual([expect.objectContaining({ id: 'detail-2', version: '1', paymentAmountCents: '24500025' })])
    expect(body.items[0].contractDetails[0]).not.toHaveProperty('includedInAnnualBudgetCents')
    expect(body.items[0]).not.toHaveProperty('annualExpectedExpenditureCents')
    expect(body.items[0]).not.toHaveProperty('monthlyDetails')
    expect(wrapper.get('[data-testid="budget-formula-summary"]').text()).toContain('495,000.25 元')
  })

  it('有效分摊阻止改绑或停用时，明确引导先在支付分摊中撤回', async () => {
    const fetch = vi.fn()
    const wrapper = await mountPage(fetch)
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({
      code: 'BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS',
      detail: 'The request violates a business rule.',
    }, 422))

    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [
      { rowId: 'detail-1', field: 'paymentStatusCode', value: 'ACCRUED' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('请先打开“支付分摊”停用有效分摊')
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
    expect(wrapper.text()).not.toContain('The request violates a business rule')
  })


  it('从空分类正常入口新增项目，分类保持只读并立即出现在内存整表', async () => {
    const wrapper = await mountPage(vi.fn(), [])
    const sheet = wrapper.findComponent(BusinessSheet)
    const row = (sheet.props('rows') as unknown as BudgetDetailGridRow[])[0]!
    const primary = (sheet.props('columnDefs') as unknown as TestColumn[]).find((column) => column.field === 'primaryCategoryCode')!

    primary.cellRendererParams!.onAddProject!(row)
    await flushPromises()
    const dialog = wrapper.findComponent(BudgetProjectCreateDialog)
    expect(dialog.exists()).toBe(true)
    await dialog.get('[data-testid="budget-project-name"]').setValue('新建网络项目')
    await dialog.get('form').trigger('submit')
    await flushPromises()

    expect((wrapper.findComponent(BusinessSheet).props('rows') as unknown as BudgetDetailGridRow[])).toContainEqual(
      expect.objectContaining({
        projectName: '新建网络项目', primaryCategoryCode: 'CAT_1_OPERATIONS',
        secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
      }),
    )
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
  })

  it('新增跨年合同明细插在项目现有明细上方且只新增一条', async () => {
    const base = project({ contractDetails: [] })
    const wrapper = await mountPage(vi.fn(), [base])
    const sheet = wrapper.findComponent(BusinessSheet)
    const contractColumn = (sheet.props('columnDefs') as unknown as TestColumn[]).find((column) => column.field === 'contractNumber')!
    contractColumn.cellRendererParams!.onAddDetail!(base.id)
    await flushPromises()
    const option: ContractOption = { id: 'contract-2025', year: 2025, contractNumber: 'HT-2025-X', name: '跨年候选', active: true, version: '1' }
    wrapper.findComponent(BudgetContractPicker).vm.$emit('select', option)
    await flushPromises()

    const rows = wrapper.findComponent(BusinessSheet).props('rows') as unknown as BudgetDetailGridRow[]
    expect(rows).toHaveLength(13)
    expect(rows.find((row) => row.contractId === 'contract-2025')).toMatchObject({
      contractFiscalYear: 2025, contractNumber: 'HT-2025-X', paymentStatusCode: 'ACCRUED',
    })
  })

  it('409 冲突具体展示第二条合同、服务器金额和本地草稿金额', async () => {
    const fetch = vi.fn()
    const wrapper = await mountPage(fetch)
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ code: 'OPTIMISTIC_LOCK_CONFLICT' }, 409))
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ items: [project({ version: '8', contractDetails: [
      project().contractDetails[0], { ...project().contractDetails[1], version: '2', paymentAmountCents: '33000003' },
    ] })], page: { limit: 100, hasNext: false, nextCursor: null } }))

    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [
      { rowId: 'detail-2', field: 'paymentAmountCents', value: '24500025' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const drawer = wrapper.get('[data-testid="conflict-drawer"]')
    expect(drawer.text()).toContain('HT-2026-002')
    expect(drawer.text()).toContain('330,000.03 元')
    expect(drawer.text()).toContain('245,000.25 元')
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
  })

  it('有限部门权限的新项目必须选择归属，并与业务分类字段分开保存', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses([])) fetch.mockResolvedValueOnce(item)
    stubBudgetFetch(fetch)
    authorize()
    useAuthStore().currentUser!.dataScope = { kind: 'DEPARTMENT', departmentIds: ['dept-a', 'dept-b'], businessGroupIds: [], ownerIds: [] }
    const wrapper = mount(BudgetSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    const sheet = wrapper.findComponent(BusinessSheet)
    const row = (sheet.props('rows') as unknown as BudgetDetailGridRow[])[0]!
    const primary = (sheet.props('columnDefs') as unknown as TestColumn[]).find((column) => column.field === 'primaryCategoryCode')!
    primary.cellRendererParams!.onAddProject!(row)
    await flushPromises()
    const dialog = wrapper.findComponent(BudgetProjectCreateDialog)
    await dialog.get('[data-testid="budget-project-name"]').setValue('部门 B 项目')
    await dialog.get('[data-testid="budget-project-ownership"]').setValue('departmentId:dept-b')
    await dialog.get('form').trigger('submit')

    const inserted = (wrapper.findComponent(BusinessSheet).props('rows') as unknown as BudgetDetailGridRow[])[0]
    expect(inserted).toMatchObject({
      departmentId: 'dept-b', primaryCategoryCode: 'CAT_1_OPERATIONS',
      secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
    })
  })

  it('服务器结果未知时保留草稿，并以同一幂等键安全重试', async () => {
    const fetch = vi.fn()
    const wrapper = await mountPage(fetch)
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ code: 'SERVER_ERROR', detail: 'temporary failure' }, 500))

    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [
      { rowId: 'detail-2', field: 'paymentAmountCents', value: '19000000' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('暂时无法确认保存结果，草稿已保留')
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
    const firstSave = fetch.mock.calls.find(([path]) => path === '/api/v1/budget-years/2026/projects/detail-batch-save')!
    const firstKey = (firstSave[1].headers as Record<string, string>)['Idempotency-Key']

    const saved = project({ version: '8', annualExpectedExpenditureCents: '44000000', contractDetails: [
      project().contractDetails[0],
      { ...project().contractDetails[1], version: '2', paymentAmountCents: '19000000', includedInAnnualBudgetCents: '19000000' },
    ] })
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ items: [saved], warnings: [] }))
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/budget-years/2026/projects/detail-batch-save')
    expect(saves).toHaveLength(2)
    expect((saves[1]![1].headers as Record<string, string>)['Idempotency-Key']).toBe(firstKey)
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('已保存')
    expect(wrapper.get('[data-testid="budget-formula-summary"]').text()).toContain('440,000.00 元')
  })

  it('确认切换年度后清空原年度草稿，不把项目带到新年度', async () => {
    const fetch = vi.fn()
    const wrapper = await mountPage(fetch)
    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [
      { rowId: 'detail-2', field: 'executionRemarks', value: '仅属于 2026 的草稿' },
    ])
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    fetch.mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
    fetch.mockResolvedValueOnce(response({ items: [], page: { limit: 100, hasNext: false, nextCursor: null } }))

    await wrapper.get('[data-testid="budget-year"]').findAll('button')[1]!.trigger('click')
    await flushPromises()

    const rows = wrapper.findComponent(BusinessSheet).props('rows') as unknown as BudgetDetailGridRow[]
    expect(rows).toHaveLength(13)
    expect(rows[0]).toMatchObject({ sourceId: null, projectName: '待新增项目' })
    expect(wrapper.text()).not.toContain('仅属于 2026 的草稿')
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('没有修改')
  })

  it('预算已支付明细打开分摊，已计提明细打开不可分摊说明，均不依赖编辑态', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    stubBudgetFetch(fetch)
    authorize(['BUDGET_VIEW', 'CONTRACT_VIEW'])
    const allocationStub = {
      name: 'PaymentAllocationDrawer',
      props: ['context'],
      template: '<div data-testid="payment-allocation-drawer">{{ context.side }}:{{ context.budgetYear }}:{{ context.detailId }}</div>',
    }
    const wrapper = mount(BudgetSheetPage, {
      global: { plugins: [pinia], stubs: { AgGridVue: gridStub, PaymentAllocationDrawer: allocationStub } },
    })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    const rows = sheet.props('rows') as unknown as BudgetDetailGridRow[]
    const actionColumn = (sheet.props('columnDefs') as Array<{ colId?: string; cellRenderer?: (params: unknown) => HTMLElement; cellRendererParams?: object }>)
      .find((column) => column.colId === 'allocationActions')!
    const paidCell = actionColumn.cellRenderer!({ ...actionColumn.cellRendererParams, data: rows.find((row) => row.detailId === 'detail-1') })
    const paidButton = paidCell.querySelector('button')!
    expect(paidButton.textContent).toBe('支付分摊')
    paidButton.click()
    await flushPromises()
    expect(wrapper.get('[data-testid="payment-allocation-drawer"]').text()).toBe('target:2026:detail-1')

    wrapper.findComponent({ name: 'PaymentAllocationDrawer' }).vm.$emit('close')
    await flushPromises()
    const accruedCell = actionColumn.cellRenderer!({ ...actionColumn.cellRendererParams, data: rows.find((row) => row.detailId === 'detail-2') })
    expect(accruedCell.querySelector('button')?.textContent).toBe('查看不可分摊说明')
  })
})

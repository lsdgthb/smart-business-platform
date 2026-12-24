import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import { useToast } from '@/app/toast'
import ContractEditDialog from './ContractEditDialog.vue'
import ContractSheetPage from './ContractSheetPage.vue'
import { contractColumnDefs, contractValueFilter } from './contractColumns'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

const contract = {
  id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', year: 2026, contractNumber: 'CN-2026-001', name: '网络服务', active: true, version: '7',
  counterparty: '原供应商', signedDate: '2026-01-01', effectiveStartDate: '2026-01-01', expirationDate: '2026-12-31',
  totalAmountCents: '12345', payableAmountCents: '12000', archiveStatusCode: null, contractStatusCode: null, autoRenewCode: null,
  exposureCode: null, accrualStatusCode: null, lastYearAccrualCents: null, currentYearAccrualCents: null, currentYearBudgetCents: null,
  writeOffAmountCents: null, itDomainCategory: '信创替代建设', techInvestmentType: '1-基础设施建设投入',
  departmentId: null, businessGroupId: null, ownerId: null,
  executionLines: [{ id: 'line-1', version: '3', sortOrder: 0, active: true, paymentStageCode: null, paymentStatus: 'PAID' as const, expectedPaymentDate: '2026-01-10', actualPaymentDate: '2026-01-10', paymentAmountCents: '10000', taxIncludedAmountCents: '10000', taxExcludedAmountCents: '9000', inputTaxAmountCents: '1000' }],
  referenceCounts: { budgetProjects: 0, paymentAllocations: 0, incidents: 0 },
}

const firstDepartmentId = 'd1800000-0000-4000-8000-000000000001'
const lastDepartmentId = 'd1800000-0000-4000-8000-000000000050'
const departmentOptions = [
  { id: firstDepartmentId, label: '国开行' },
  { id: lastDepartmentId, label: '集团公司' },
]

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((next) => { resolve = next })
  return { promise, resolve }
}

function authorize(permissions = ['CONTRACT_VIEW', 'CONTRACT_EDIT']): void {
  useAuthStore().currentUser = {
    userId: '88888888-8888-8888-8888-888888888888', displayName: '合同编辑', roles: [], permissions,
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: new Date(Date.now() + 60_000).toISOString(),
  }
}

const gridStub = {
  name: 'AgGridVue',
  props: {
    columnDefs: { type: Array, required: true },
    rowData: { type: Array, required: true },
  },
  setup(props: { columnDefs?: Array<{ field?: string; editable?: boolean | ((params: { data: typeof contract }) => boolean) }> }, { emit }: { emit: (event: string, field: string) => void }) {
    function tryOpenEditor(field: string): void {
      const column = props.columnDefs?.find((item) => item.field === field)
      const editable = typeof column?.editable === 'function' ? column.editable({ data: contract }) : column?.editable
      if (editable) emit('editor-opened', field)
    }
    return { tryOpenEditor }
  },
  template: '<div data-testid="grid-stub" tabindex="0" @dblclick="tryOpenEditor(\'counterparty\')" @keydown.f2="tryOpenEditor(\'counterparty\')" />',
}

// `editFields` 现在只保留 4 个年度字典选择器（归档/状态/自动续签/敞口）；
// 采购分类、十四五、非现场监管报表六列已下线。
const contractDictionaryRequestCount = 4

function initialResponses(items: unknown[] = [contract], historyResponses: Response[] = [], departments?: unknown[]) {
  return [
    response([{ year: 2026, status: 'OPEN', version: '0' }]),
    response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }),
    response({ items, page: { limit: 100, hasNext: false, nextCursor: null } }),
    ...historyResponses,
    response(departments ?? []),
    ...Array.from({ length: contractDictionaryRequestCount }, () => response([])),
  ]
}

function renderActionCell(wrapper: ReturnType<typeof mount>, rowIndex: number): HTMLElement {
  const sheet = wrapper.findComponent(BusinessSheet)
  const rows = sheet.props('rows') as unknown as Array<Record<string, unknown>>
  const actionColumn = (sheet.props('columnDefs') as Array<{
    colId?: string
    cellRenderer?: (params: unknown) => HTMLElement
  }>).find((column) => column.colId === 'actions')!
  return actionColumn.cellRenderer!({
    data: rows[rowIndex],
    node: { rowIndex },
    api: { getDisplayedRowAtIndex: (index: number) => index < 0 ? undefined : { data: rows[index] } },
  })
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  useToast().clear()
  vi.restoreAllMocks()
  window.history.replaceState({}, '', '/contract')
})

describe('ContractSheetPage', () => {
  it('请购部门和费用归口部门从同一固定候选集选择并保存稳定标识', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses([contract], [], departmentOptions)) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    await sheet.vm.$emit('activateCell', sheet.props('rows')[0], 'requestDepartment')
    await flushPromises()
    let dialog = wrapper.get('[data-testid="contract-edit-dialog"]')
    expect(dialog.text()).toContain('国开行')
    expect(dialog.text()).toContain('集团公司')
    await dialog.get('select').setValue(firstDepartmentId)
    await dialog.get('form').trigger('submit.prevent')
    await flushPromises()

    await sheet.vm.$emit('activateCell', sheet.props('rows')[0], 'costDepartment')
    await flushPromises()
    dialog = wrapper.get('[data-testid="contract-edit-dialog"]')
    await dialog.get('select').setValue(lastDepartmentId)
    await dialog.get('form').trigger('submit.prevent')
    await flushPromises()

    expect((sheet.props('rows')[0] as typeof contract & { details: Record<string, string> }).details).toEqual(
      expect.objectContaining({ requestDepartmentId: firstDepartmentId, costDepartmentId: lastDepartmentId }),
    )
  })

  it('合同编辑人员在只读状态仍看见四个操作入口，点击后提示并发起编辑授权', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()
    useAuthStore().currentUser!.editGrantExpiresAt = null

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const addContract = wrapper.findAll('button').find((item) => item.text().includes('新增合同'))!
    expect(addContract.exists()).toBe(true)
    expect(addContract.attributes('disabled')).toBeUndefined()

    const actionCell = renderActionCell(wrapper, 0)
    expect([...actionCell.querySelectorAll('button')].map((button) => button.textContent)).toEqual([
      '＋新增支付条款', '删除合同', '删除本条款',
    ])
    expect(actionCell.querySelector('button')?.classList).toContain('is-add')

    await addContract.trigger('click')
    expect(wrapper.get('[role="alert"]').text()).toContain('请先开启编辑权限')
    expect(wrapper.emitted('requestEdit')).toHaveLength(1)

    actionCell.querySelector('button')!.click()
    await flushPromises()
    expect(wrapper.emitted('requestEdit')).toHaveLength(2)
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
  })

  it('获得编辑授权后无需刷新即可从原操作入口新增支付条款', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()
    useAuthStore().currentUser!.editGrantExpiresAt = null

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    const actionCell = renderActionCell(wrapper, 0)
    const addClause = [...actionCell.querySelectorAll('button')].find((button) => button.textContent === '＋新增支付条款')!

    addClause.click()
    await flushPromises()
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)

    useAuthStore().currentUser!.editGrantExpiresAt = new Date(Date.now() + 60_000).toISOString()
    await flushPromises()
    addClause.click()
    await flushPromises()

    const rows = wrapper.findComponent(BusinessSheet).props('rows') as Array<{ execution?: { id?: string; paymentStatus?: string } }>
    expect(rows).toHaveLength(2)
    expect(rows[0]?.execution?.id).not.toBe('line-1')
    expect(rows[0]?.execution?.paymentStatus).toBe('UNPAID')
  })

  it('关账年度保留操作入口并给出只读原因，不产生删除草稿', async () => {
    const fetch = vi.fn()
    const responses = initialResponses()
    responses[0] = response([{ year: 2026, status: 'CLOSED', version: '1' }])
    for (const item of responses) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    const actionCell = renderActionCell(wrapper, 0)
    expect(actionCell.textContent).toContain('删除合同')

    ;[...actionCell.querySelectorAll('button')].find((button) => button.textContent === '删除合同')!.click()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('2026 年度已关闭')
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('没有修改')
  })

  it('超过五十条支付条款时操作列仍按首行三项、其余行一项展示并使用合同专用行高', async () => {
    const executionLines = Array.from({ length: 51 }, (_, index) => ({
      ...contract.executionLines[0], id: `line-${index + 1}`, sortOrder: index, paymentStatus: 'UNPAID' as const,
    }))
    const fetch = vi.fn()
    for (const item of initialResponses([{ ...contract, executionLines }])) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    const sheet = wrapper.findComponent(BusinessSheet)
    expect(sheet.props('rows')).toHaveLength(51)
    expect(sheet.props('rowHeight')).toBeGreaterThanOrEqual(64)
    expect([...renderActionCell(wrapper, 0).querySelectorAll('button')].map((button) => button.textContent)).toEqual([
      '＋新增支付条款', '删除合同', '删除本条款',
    ])
    expect([...renderActionCell(wrapper, 50).querySelectorAll('button')].map((button) => button.textContent)).toEqual([
      '删除本条款',
    ])
  })

  it('从顶部新增合同时插入整表首位并自动生成首条支付条款', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    await wrapper.findAll('button').find((item) => item.text().includes('新增合同'))!.trigger('click')
    wrapper.findComponent(ContractEditDialog).vm.$emit('create', 2026, 'CN-2026-NEW', '新增合同', '', '首期验收后支付')
    await flushPromises()

    const rows = wrapper.findComponent(BusinessSheet).props('rows') as unknown as Array<{
      contractNumber: string
      execution?: { clause?: { text?: string }; paymentStatus?: string }
    }>
    expect(rows[0]).toMatchObject({
      contractNumber: 'CN-2026-NEW',
      execution: { clause: { text: '首期验收后支付' }, paymentStatus: 'UNPAID' },
    })
    expect(rows.filter((row) => row.contractNumber === 'CN-2026-NEW')).toHaveLength(1)
  })

  it('删除第二条支付条款按稳定 ID 生效，并保留第一条金额', async () => {
    const executionLines = [
      { ...contract.executionLines[0], id: 'line-1', sortOrder: 1, paymentStatus: 'UNPAID' as const, paymentAmountCents: '10001' },
      { ...contract.executionLines[0], id: 'line-2', sortOrder: 2, paymentStatus: 'UNPAID' as const, paymentAmountCents: '2450025' },
    ]
    const fetch = vi.fn()
    for (const item of initialResponses([{ ...contract, executionLines }])) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    ;[...renderActionCell(wrapper, 1).querySelectorAll('button')].find((button) => button.textContent === '删除本条款')!.click()
    await flushPromises()

    const rows = wrapper.findComponent(BusinessSheet).props('rows') as Array<{ execution?: { id?: string; paymentAmountCents?: string } }>
    expect(rows).toHaveLength(1)
    expect(rows[0]?.execution).toMatchObject({ id: 'line-1', paymentAmountCents: '10001' })
  })

  it('最后一条支付条款和已支付条款均禁止删除', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses([{ ...contract, executionLines: [
      { ...contract.executionLines[0], id: 'paid-line', sortOrder: 1, paymentStatus: 'PAID' as const },
      { ...contract.executionLines[0], id: 'unpaid-line', sortOrder: 2, paymentStatus: 'UNPAID' as const },
    ] }])) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    ;[...renderActionCell(wrapper, 0).querySelectorAll('button')].find((button) => button.textContent === '删除本条款')!.click()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('已支付的条款无法删除')
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(2)

    ;[...renderActionCell(wrapper, 1).querySelectorAll('button')].find((button) => button.textContent === '删除本条款')!.click()
    await flushPromises()
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
    ;[...renderActionCell(wrapper, 0).querySelectorAll('button')].find((button) => button.textContent === '删除本条款')!.click()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('至少保留一条支付条款')
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
  })

  it('合同存在预算、历史分摊或异常引用时保持删除保护', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses([{ ...contract, referenceCounts: {
      budgetProjects: 1, paymentAllocations: 2, incidents: 1,
    } }])) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    ;[...renderActionCell(wrapper, 0).querySelectorAll('button')].find((button) => button.textContent === '删除合同')!.click()
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('预算明细（1）')
    expect(wrapper.get('[role="alert"]').text()).toContain('支付分摊（2）')
    expect(wrapper.get('[role="alert"]').text()).toContain('异常事项（1）')
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
  })

  it('授权到期时保留操作入口和条款草稿，重新授权后无需刷新即可继续', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    ;[...renderActionCell(wrapper, 0).querySelectorAll('button')].find((button) => button.textContent === '＋新增支付条款')!.click()
    await flushPromises()
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(2)

    useAuthStore().currentUser!.editGrantExpiresAt = new Date(Date.now() - 1_000).toISOString()
    await flushPromises()
    const newClauseActions = renderActionCell(wrapper, 0)
    const removeNewClause = [...newClauseActions.querySelectorAll('button')].find((button) => button.textContent === '删除本条款')!
    removeNewClause.click()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('请先开启编辑权限')
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(2)
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')

    useAuthStore().currentUser!.editGrantExpiresAt = new Date(Date.now() + 60_000).toISOString()
    await flushPromises()
    removeNewClause.click()
    await flushPromises()
    expect(wrapper.findComponent(BusinessSheet).props('rows')).toHaveLength(1)
  })

  it('从异常回源时定位可见合同，并按原 URL 返回筛选与分页状态', async () => {
    const returnTo = '/incidents?year=2026&section=manual&type=OPERATIONAL&incidentPage=4'
    window.history.replaceState({}, '', `/contract?from=incidents&contractId=${contract.id}&returnTo=${encodeURIComponent(returnTo)}`)
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['CONTRACT_VIEW'])

    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()
    expect(wrapper.get('[data-testid="contract-source-location"]').text()).toContain('已定位合同：CN-2026-001')
    await wrapper.get('[data-testid="source-return"]').trigger('click')
    expect(`${window.location.pathname}${window.location.search}`).toBe(returnTo)
  })

  it('锁定合同编号与名称列，下线采购/十四五/监管六列并新增领域分类与信息科技投入', () => {
    const contractNumber = contractColumnDefs.find((column) => 'field' in column && column.field === 'contractNumber')
    const name = contractColumnDefs.find((column) => 'field' in column && column.field === 'name')
    const headers = contractColumnDefs.map((column) => 'headerName' in column ? column.headerName : undefined)

    expect(contractNumber).toMatchObject({ pinned: 'left', editable: false })
    expect(name).toMatchObject({ pinned: 'left', editable: false })
    expect(headers).not.toContain('采购分类')
    expect(headers).not.toContain('非现场监管报表')
    expect(headers).not.toContain('“十四五”分类')
    expect(contractColumnDefs.some((column) => 'colId' in column && column.colId === 'itDomainCategory')).toBe(true)
    expect(contractColumnDefs.some((column) => 'colId' in column && column.colId === 'techInvestmentType')).toBe(true)
    expect(contractColumnDefs.some((column) => 'colId' in column && column.colId === 'taxAmount')).toBe(true)
    const taxExcluded = contractColumnDefs.find((column) => 'colId' in column && column.colId === 'taxExcludedComputed')
    expect(taxExcluded).toMatchObject({ headerName: '支付金额（不含税）' })
    expect(taxExcluded).not.toHaveProperty('editable')
    expect(contractColumnDefs.some((column) => 'colId' in column && column.colId === 'accrualTax')).toBe(true)
    const accrualExcluded = contractColumnDefs.find((column) => 'colId' in column && column.colId === 'accrualExcluded')
    expect(accrualExcluded).toMatchObject({ headerName: '计提金额（不含税）' })
    const clausePayable = contractColumnDefs.find((column) => column.headerName === '应付金额')
    expect(clausePayable).toMatchObject({ colId: 'clausePayableAmount', filter: contractValueFilter })
    expect(clausePayable).not.toHaveProperty('field')
    expect(clausePayable).not.toHaveProperty('spanRows')
  })

  it('按条款标识保存应付金额，保留条款版本并剔除历史根应付字段', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ items: [{ ...contract, counterparty: '新供应商', version: '8' }] }))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    // 条款行以“合同:条款”作为行标识，原地编辑提交的条款金额必须回写到该条款而不是合同根。
    await sheet.vm.$emit('updates', [
      { rowId: `${contract.id}:line-1`, field: 'clausePayableAmount', value: '24500025' },
      { rowId: `${contract.id}:line-1`, field: 'counterparty', value: '新供应商' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const saveCall = fetch.mock.calls.find(([path]) => path === '/api/v1/contract-years/2026/sheet/clause-batch-save')
    expect(saveCall![1].headers['Idempotency-Key']).toMatch(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/)
    const item = JSON.parse(saveCall![1].body).items[0]
    expect(item).toMatchObject({ id: contract.id, version: '7', counterparty: '新供应商',
      executionLines: [expect.objectContaining({ id: 'line-1', version: '3', clause: { payableAmountCents: '24500025' } })] })
    expect(item).not.toHaveProperty('payableAmountCents')
    expect(item).not.toHaveProperty('year')
    expect(item).not.toHaveProperty('referenceCounts')
    expect(wrapper.get('[data-testid="sheet-version"]').text()).toContain('8')
  })

  it('保留提交期间关闭的年度草稿，并保存其他年度', async () => {
    const nextYear = { ...contract, id: 'next-contract', year: 2027, contractNumber: 'CN-2027-001' }
    const fetch = vi.fn((path: string) => {
      const page = { limit: 100, hasNext: false, nextCursor: null }
      if (path.endsWith('/fiscal-years')) return response([{ year: 2026, status: 'OPEN' }, { year: 2027, status: 'OPEN' }])
      if (path.endsWith('/auth/csrf')) return response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' })
      if (path.endsWith('/contracts/sheet/query')) return response({ items: [contract, nextYear], page })
      if (path.endsWith('/contracts/department-options')) return response([])
      if (path.endsWith('/2026/sheet/clause-batch-save')) return response({ code: 'FISCAL_YEAR_NOT_WRITABLE' }, 409)
      return response({ items: [{ ...nextYear, counterparty: '2027 新厂商', version: '8' }] })
    })
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    expect(sheet.props('rows')).toEqual(expect.arrayContaining([
      expect.objectContaining({ year: 2026 }), expect.objectContaining({ year: 2027 }),
    ]))
    await sheet.vm.$emit('updates', [
      { rowId: contract.id, field: 'counterparty', value: '2026 新厂商' },
      { rowId: nextYear.id, field: 'counterparty', value: '2027 新厂商' },
    ])
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(fetch.mock.calls.map(([path]) => path).filter((path) => path.endsWith('/clause-batch-save'))).toEqual([
      '/api/v1/contract-years/2026/sheet/clause-batch-save', '/api/v1/contract-years/2027/sheet/clause-batch-save',
    ])
    expect(useToast().items.some((item) => item.text.includes('2026 年度已关闭'))).toBe(true)
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('1 条记录')
    expect(sheet.props('rows')).toEqual(expect.arrayContaining([
      expect.objectContaining({ year: 2026, rowEditable: false, counterparty: '2026 新厂商' }),
      expect.objectContaining({ year: 2027, version: '8', counterparty: '2027 新厂商' }),
    ]))
    wrapper.unmount()
  })

  it('在 409 时保留每个合同草稿并展示所有本地/服务器对照，关闭抽屉不覆盖草稿', async () => {
    const contractB = { ...contract, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', contractNumber: 'CN-2026-002', name: '线路服务' }
    const serverB = { ...contractB, counterparty: '服务器 B', version: '8' }
    const fetch = vi.fn()
    for (const item of initialResponses([contract, contractB])) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ code: 'OPTIMISTIC_LOCK_CONFLICT' }, 409))
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ items: [contract, serverB], page: { limit: 100, hasNext: false, nextCursor: null } }))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const grid = wrapper.findComponent({ name: 'AgGridVue' })
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '本地 A' })
    await grid.vm.$emit('cell-edit-request', { data: contractB, colDef: { field: 'counterparty' }, newValue: '本地 B' })
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
    const drawer = wrapper.get('[data-testid="conflict-drawer"]')
    expect(drawer.text()).toContain('本地 A')
    expect(drawer.text()).toContain('本地 B')
    expect(drawer.text()).toContain('服务器 B')
    expect(drawer.findAll('[data-testid="conflict-comparison"]')).toHaveLength(2)
    await drawer.get('button').trigger('click')
    expect(wrapper.find('[data-testid="conflict-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('未保存')
  })

  it('合同保存飞行期间阻止单元格和粘贴更新，避免成功响应覆盖后来草稿', async () => {
    const contractB = { ...contract, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', contractNumber: 'CN-2026-002', name: '线路服务', counterparty: '原供应商 B' }
    const pendingSave = deferred<Response>()
    const fetch = vi.fn()
    for (const item of initialResponses([contract, contractB])) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockImplementationOnce(() => pendingSave.promise)
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const grid = wrapper.findComponent({ name: 'AgGridVue' })
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '保存中的 A' })
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.findComponent(BusinessSheet).props('editable')).toBe(false)
    await grid.trigger('dblclick')
    await grid.trigger('keydown', { key: 'F2' })
    expect(grid.emitted('editor-opened')).toBeUndefined()
    await grid.vm.$emit('cell-edit-request', { data: contractB, colDef: { field: 'counterparty' }, newValue: '保存中的 B' })
    await wrapper.findComponent(BusinessSheet).vm.$emit('updates', [{ rowId: contractB.id, field: 'counterparty', value: '粘贴的 B' }])

    pendingSave.resolve(response({ items: [{ ...contract, counterparty: '保存中的 A', version: '8' }] }))
    await flushPromises()

    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('已保存')
    expect((grid.props('rowData') as Array<typeof contract & { sourceId: string }>).find((row) => row.sourceId === contractB.id)?.counterparty).toBe('原供应商 B')
  })

  it('合同 unknown 保存后草稿变更会作废旧 Idempotency-Key，并以新 payload 使用新键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockRejectedValueOnce(new Error('连接中断'))
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ items: [{ ...contract, counterparty: '第二次编辑', version: '8' }] }))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const grid = wrapper.findComponent({ name: 'AgGridVue' })
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '第一次编辑' })
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '第二次编辑' })
    expect(wrapper.get('[role="alert"]').text()).toContain('旧的重试键已作废')
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const saveCalls = fetch.mock.calls.filter(([path]) => path === '/api/v1/contract-years/2026/sheet/clause-batch-save')
    expect(saveCalls).toHaveLength(2)
    expect(saveCalls[0][1].headers['Idempotency-Key']).not.toBe(saveCalls[1][1].headers['Idempotency-Key'])
    expect(JSON.parse(saveCalls[1][1].body).items[0].counterparty).toBe('第二次编辑')
  })

  it('合同只有 OPTIMISTIC_LOCK_CONFLICT 才打开冲突抽屉，幂等键重用问题保持普通错误', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ code: 'IDEMPOTENCY_KEY_REUSED', detail: '请求键已绑定其他请求。' }, 409))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    await wrapper.findComponent({ name: 'AgGridVue' }).vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '本地供应商' })
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="conflict-drawer"]').exists()).toBe(false)
    expect(useToast().items.some((item) => item.text.includes('请求键已绑定其他请求'))).toBe(true)
  })

  it('跨越第 101 个合同根的同一次粘贴不会部分写入草稿，并保留已有 99 行草稿', async () => {
    const rows = Array.from({ length: 101 }, (_, index) => ({
      ...contract,
      id: `00000000-0000-0000-0000-${String(index + 1).padStart(12, '0')}`,
      contractNumber: `CN-2026-${String(index + 1).padStart(3, '0')}`,
      name: `合同 ${index + 1}`,
    }))
    const fetch = vi.fn()
    for (const item of initialResponses(rows)) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    await sheet.vm.$emit('updates', rows.slice(0, 99).map((row) => ({ rowId: row.id, field: 'counterparty', value: `${row.name}（已改）` })))
    await sheet.vm.$emit('updates', rows.slice(99).map((row) => ({ rowId: row.id, field: 'counterparty', value: `${row.name}（不应写入）` })))
    await flushPromises()

    expect(wrapper.get('[data-testid="sheet-dirty"]').text()).toContain('99 条记录有变更')
    expect(wrapper.get('[role="alert"]').text()).toContain('最多保存 100 个聚合根')
  })

  it('合同保存收到网关超时时复用同一个 Idempotency-Key', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ detail: 'Gateway Timeout' }, 504))
      .mockResolvedValueOnce(response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ items: [{ ...contract, counterparty: '重试成功', version: '8' }] }))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    await wrapper.findComponent({ name: 'AgGridVue' }).vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '重试成功' })
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="sheet-save"]').trigger('click')
    await flushPromises()

    const saveCalls = fetch.mock.calls.filter(([path]) => path === '/api/v1/contract-years/2026/sheet/clause-batch-save')
    expect(saveCalls).toHaveLength(2)
    expect(saveCalls[0][1].headers['Idempotency-Key']).toBe(saveCalls[1][1].headers['Idempotency-Key'])
  })

  it('在字典项停用后仍为合同显示历史业务标签', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses(
      [{ ...contract, contractStatusCode: 'E2E_HISTORICAL_STATUS' }],
      [response({ code: 'E2E_HISTORICAL_STATUS', labelRaw: '历史状态', active: false })],
    )) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['CONTRACT_VIEW'])
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    expect(wrapper.findComponent(BusinessSheet).props('rows')).toEqual([
      expect.objectContaining({ labels: expect.objectContaining({ contractStatusCode: '历史状态' }) }),
    ])
  })

  it('在明确只读的合同页中，双击和 F2 都不能打开编辑器', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['CONTRACT_VIEW'])
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    await flushPromises()

    const grid = wrapper.findComponent({ name: 'AgGridVue' })
    await grid.trigger('dblclick')
    await grid.trigger('keydown', { key: 'F2' })
    expect(grid.emitted('editor-opened')).toBeUndefined()
  })

  it('普通合同履约表的操作列不展示支付分摊入口', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['CONTRACT_VIEW', 'BUDGET_VIEW'])
    const wrapper = mount(ContractSheetPage, {
      global: { plugins: [pinia], stubs: { AgGridVue: gridStub } },
    })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    const row = sheet.props('rows')[0] as unknown as Record<string, unknown>
    const actionColumn = (sheet.props('columnDefs') as Array<{ colId?: string; cellRenderer?: (params: unknown) => HTMLElement }>)
      .find((column) => column.colId === 'actions')!
    const cell = actionColumn.cellRenderer!({ data: row, node: { rowIndex: 0 }, api: { getDisplayedRowAtIndex: () => ({ data: row }) } })
    expect(cell.textContent).not.toContain('支付分摊')
    expect(wrapper.text()).not.toContain('支付分摊')
  })

  it('does not mount the sheet for a user without CONTRACT_VIEW', () => {
    authorize([])
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    expect(wrapper.find('[data-testid="contract-sheet"]').exists()).toBe(false)
  })
})

import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import BusinessSheet from '@/components/business-sheet/BusinessSheet.vue'
import ContractSheetPage from './ContractSheetPage.vue'
import { contractColumnDefs, contractValueFilter } from './contractColumns'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

const contract = {
  id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', year: 2026, contractNumber: 'CN-2026-001', name: '网络服务', active: true, version: '7',
  counterparty: '原供应商', signedDate: '2026-01-01', effectiveStartDate: '2026-01-01', expirationDate: '2026-12-31',
  totalAmountCents: '12345', payableAmountCents: '12000', archiveStatusCode: null, contractStatusCode: null, autoRenewCode: null,
  exposureCode: null, accrualStatusCode: null, lastYearAccrualCents: null, currentYearAccrualCents: null, currentYearBudgetCents: null,
  writeOffAmountCents: null, procurementMajorCode: null, procurementMinorCode: null, procurementFiveCode: null, tb1Code: null, tb2Code: null,
  tb3Code: null, departmentId: null, businessGroupId: null, ownerId: null,
  executionLines: [{ id: 'line-1', version: '3', sortOrder: 0, active: true, paymentStageCode: null, paymentStatus: 'PAID' as const, expectedPaymentDate: '2026-01-10', actualPaymentDate: '2026-01-10', paymentAmountCents: '10000', taxIncludedAmountCents: '10000', taxExcludedAmountCents: '9000', inputTaxAmountCents: '1000' }],
  referenceCounts: { budgetProjects: 0, paymentAllocations: 0, incidents: 0 },
}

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

function initialResponses(items: unknown[] = [contract]) {
  return [
    response([{ year: 2026, status: 'OPEN', version: '0' }]),
    response({ token: 'csrf-value', headerName: 'X-XSRF-TOKEN' }),
    response({ items, page: { limit: 100, hasNext: false, nextCursor: null } }),
  ]
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  vi.restoreAllMocks()
  window.history.replaceState({}, '', '/contract')
})

describe('ContractSheetPage', () => {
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

  it('pins immutable contract number and name columns while exposing independent procurement and regulatory filters', () => {
    const contractNumber = contractColumnDefs.find((column) => 'field' in column && column.field === 'contractNumber')
    const name = contractColumnDefs.find((column) => 'field' in column && column.field === 'name')
    const procurement = contractColumnDefs.find((column) => 'headerName' in column && column.headerName === '采购分类')
    const regulatory = contractColumnDefs.find((column) => 'headerName' in column && column.headerName === '非现场监管报表')

    expect(contractNumber).toMatchObject({ pinned: 'left', editable: false })
    expect(name).toMatchObject({ pinned: 'left', editable: false })
    expect(procurement).toMatchObject({ children: expect.arrayContaining([expect.objectContaining({ field: 'procurementMajorCode', filter: contractValueFilter, sortable: true })]) })
    expect(regulatory).toMatchObject({ children: expect.arrayContaining([expect.objectContaining({ field: 'tb1Code', filter: contractValueFilter, sortable: true })]) })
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

    const grid = wrapper.findComponent({ name: 'AgGridVue' })
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'payableAmountCents' }, newValue: '999.99' })
    await grid.vm.$emit('cell-edit-request', { data: contract, colDef: { field: 'counterparty' }, newValue: '新供应商' })
    const sheet = wrapper.findComponent(BusinessSheet)
    await sheet.vm.$emit('activateCell', sheet.props('rows')[0], 'clausePayableAmount')
    const dialog = wrapper.get('[role="dialog"]')
    await dialog.get('input').setValue('245,000.25')
    await dialog.get('form').trigger('submit')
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
    expect(wrapper.get('[role="alert"]').text()).toContain('2026 年度已关闭')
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
    expect(wrapper.get('[role="alert"]').text()).toContain('请求键已绑定其他请求')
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
    for (const item of initialResponses([{ ...contract, contractStatusCode: 'E2E_HISTORICAL_STATUS' }])) fetch.mockResolvedValueOnce(item)
    fetch.mockResolvedValueOnce(response({ code: 'E2E_HISTORICAL_STATUS', labelRaw: '历史状态', active: false }))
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

  it('有合同和预算查看权限时可从已支付条款打开分摊抽屉，不依赖合同编辑态', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['CONTRACT_VIEW', 'BUDGET_VIEW'])
    const allocationStub = {
      name: 'PaymentAllocationDrawer',
      props: ['context'],
      template: '<div data-testid="payment-allocation-drawer">{{ context.side }}:{{ context.contractYear }}:{{ context.executionLineId }}</div>',
    }
    const wrapper = mount(ContractSheetPage, {
      global: { plugins: [pinia], stubs: { AgGridVue: gridStub, PaymentAllocationDrawer: allocationStub } },
    })
    await flushPromises()

    const sheet = wrapper.findComponent(BusinessSheet)
    const row = sheet.props('rows')[0] as unknown as Record<string, unknown>
    const actionColumn = (sheet.props('columnDefs') as Array<{ colId?: string; cellRenderer?: (params: unknown) => HTMLElement }>)
      .find((column) => column.colId === 'actions')!
    const cell = actionColumn.cellRenderer!({ data: row, node: { rowIndex: 0 }, api: { getDisplayedRowAtIndex: () => ({ data: row }) } })
    const open = [...cell.querySelectorAll('button')].find((button) => button.textContent === '支付分摊')
    expect(open).toBeTruthy()
    open!.click()
    await flushPromises()

    expect(wrapper.get('[data-testid="payment-allocation-drawer"]').text()).toBe('source:2026:line-1')
  })

  it('does not mount the sheet for a user without CONTRACT_VIEW', () => {
    authorize([])
    const wrapper = mount(ContractSheetPage, { global: { plugins: [pinia], stubs: { AgGridVue: gridStub } } })
    expect(wrapper.find('[data-testid="contract-sheet"]').exists()).toBe(false)
  })
})

import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import IncidentListPage from './IncidentListPage.vue'
import IncidentEditorDrawer from './IncidentEditorDrawer.vue'
import { useAuthStore, type DataScopeSummary } from '@/stores/auth'

let pinia: Pinia

const incident = {
  id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', year: 2026, title: '供应中断', occurredOn: '2026-06-10',
  typeCode: 'OPERATIONAL', severityCode: 'HIGH', statusCode: 'PENDING', description: '供应商未按时交付',
  impactDescription: '影响上线', estimatedImpactCents: '9007199254740993', responsiblePerson: '李四', responsibleDepartment: '技术部',
  measuresTaken: null, followUp: null, resolution: null, resolvedAt: null, active: true, departmentId: null,
  businessGroupId: null, ownerId: null, version: '3', contracts: [], budgetProjects: [],
}

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function authorize(
  permissions = ['INCIDENT_VIEW', 'INCIDENT_EDIT'],
  editGrantExpiresAt: string | null = '2999-12-31T23:59:59Z',
  dataScope: DataScopeSummary = { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
): void {
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: '异常编辑', roles: [], permissions,
    dataScope, editGrantExpiresAt,
  }
}

function initialResponses(items: unknown[] = [incident]) {
  return [
    response([{ year: 2026, status: 'OPEN', version: '1' }]),
    response({ items, page: 1, pageSize: 20, total: items.length, hasNext: false }),
    response({
      items: [{ code: 'QUARTER_TOTAL_MISMATCH', budgetProjectId: 'budget-warning', projectName: '经营保障项目',
        annualExpectedExpenditureCents: '10000000', quarterPlanTotalCents: '9000000', differenceCents: '-1000000' }],
      page: 1, pageSize: 20, total: 1, hasNext: false, checkState: 'RESULTS',
    }),
    response([{ code: 'PENDING', labelRaw: '待处理' }, { code: 'CLOSED', labelRaw: '已关闭' }]),
    response([{ code: 'OPERATIONAL', labelRaw: '运营异常' }]),
    response([{ code: 'HIGH', labelRaw: '高' }]),
  ]
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  vi.restoreAllMocks()
  window.history.replaceState({}, '', '/incidents')
})

describe('IncidentListPage', () => {
  it('领导可按字典筛选并只读查看，不出现新建或编辑入口', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['INCIDENT_VIEW'])

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(wrapper.get('[data-testid="incident-read-only"]').text()).toContain('只读')
    expect(wrapper.find('[data-testid="incident-create"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="incident-impact"]').text()).toContain('90,071,992,547,409.93')
    expect(wrapper.text()).toContain('待处理')
    expect(wrapper.text()).toContain('运营异常')
    expect(wrapper.text()).toContain('高')
    expect(wrapper.text()).not.toContain('PENDING')
    await wrapper.get('[data-testid="incident-view"]').trigger('click')
    expect(wrapper.get('[data-testid="incident-detail"]').text()).toContain('供应商未按时交付')
    expect(wrapper.get('[data-testid="incident-detail"]').text()).toContain('李四')
    expect(wrapper.get('[data-testid="incident-detail"]').text()).toContain('90,071,992,547,409.93 元')
    expect(wrapper.find('[data-testid="incident-save"]').exists()).toBe(false)
    await wrapper.get('[data-testid="incident-status-filter"]').setValue('CLOSED')
    await flushPromises()
    expect(fetch).toHaveBeenLastCalledWith('/api/v1/incidents?year=2026&page=1&pageSize=20&statusCode=CLOSED', expect.objectContaining({ credentials: 'same-origin' }))
  })

  it('人工异常与自动预警分区显示真实总数，预警只用中文并回源预算项目', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', fetch)
    authorize(['INCIDENT_VIEW'])

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(wrapper.get('[data-testid="incident-total"]').text()).toContain('1')
    await wrapper.get('[data-testid="incident-section-warnings"]').trigger('click')
    expect(wrapper.get('[data-testid="warning-total"]').text()).toContain('1')
    expect(wrapper.text()).toContain('季度计划与年度预计不一致')
    expect(wrapper.text()).not.toContain('QUARTER_TOTAL_MISMATCH')
    expect(wrapper.text()).toContain('100,000.00 元')
    await wrapper.get('[data-testid="warning-source"]').trigger('click')
    expect(window.location.pathname).toBe('/budget')
    expect(window.location.search).toContain('projectId=budget-warning')
  })

  it('人工异常只对服务端返回的可见关联提供回源，并携带筛选与分页返回地址', async () => {
    const visible = {
      ...incident,
      contracts: [{ id: '11111111-1111-1111-1111-111111111111', contractNumber: 'HT-2026-001', name: '可见合同' }],
      budgetProjects: [{ id: '22222222-2222-2222-2222-222222222222', projectName: '可见预算项目' }],
    }
    window.history.replaceState({}, '', '/incidents?year=2026&section=manual&status=PENDING&type=OPERATIONAL&severity=HIGH&incidentPage=3&warningPage=2')
    const fetch = vi.fn()
      .mockResolvedValueOnce(response([{ year: 2026, status: 'OPEN', version: '1' }]))
      .mockResolvedValueOnce(response({ items: [visible], page: 3, pageSize: 20, total: 61, hasNext: true }))
      .mockResolvedValueOnce(response({ items: [], page: 2, pageSize: 20, total: 21, hasNext: false, checkState: 'NO_WARNINGS' }))
      .mockResolvedValueOnce(response([{ code: 'PENDING', labelRaw: '待处理' }]))
      .mockResolvedValueOnce(response([{ code: 'OPERATIONAL', labelRaw: '运营异常' }]))
      .mockResolvedValueOnce(response([{ code: 'HIGH', labelRaw: '高' }]))
    vi.stubGlobal('fetch', fetch)
    authorize(['INCIDENT_VIEW'])

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-view"]').trigger('click')
    await wrapper.get('[data-testid="incident-contract-source"]').trigger('click')

    expect(window.location.pathname).toBe('/contract')
    let params = new URLSearchParams(window.location.search)
    expect(params.get('contractId')).toBe(visible.contracts[0].id)
    expect(params.get('from')).toBe('incidents')
    expect(params.get('returnTo')).toBe('/incidents?year=2026&section=manual&status=PENDING&type=OPERATIONAL&severity=HIGH&incidentPage=3&warningPage=2')

    window.history.replaceState({}, '', params.get('returnTo')!)
    await wrapper.get('[data-testid="incident-budget-source"]').trigger('click')
    expect(window.location.pathname).toBe('/budget')
    params = new URLSearchParams(window.location.search)
    expect(params.get('projectId')).toBe(visible.budgetProjects[0].id)
    expect(params.get('returnTo')).toContain('incidentPage=3')
    expect(params.get('returnTo')).toContain('warningPage=2')
  })

  it('加载、空结果和服务端错误都有明确状态', async () => {
    const pending = new Promise<Response>(() => undefined)
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response([{ year: 2026, status: 'OPEN', version: '1' }])).mockImplementationOnce(() => pending))
    authorize()
    const loading = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    expect(loading.get('[data-testid="incident-loading"]').text()).toContain('读取')
    loading.unmount()

    const emptyFetch = vi.fn()
    for (const item of initialResponses([])) emptyFetch.mockResolvedValueOnce(item)
    vi.stubGlobal('fetch', emptyFetch)
    const empty = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    expect(empty.get('[data-testid="incident-empty"]').text()).toContain('暂无')
    empty.unmount()

    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response([{ year: 2026, status: 'OPEN', version: '1' }]))
      .mockResolvedValueOnce(response({ detail: '服务不可用' }, 500))
      .mockResolvedValueOnce(response([])).mockResolvedValueOnce(response([])).mockResolvedValueOnce(response([])))
    const failed = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    expect(failed.get('[role="alert"]').text()).toContain('服务不可用')
  })

  it('编辑抽屉只呈现服务端可见关联候选，使用 CSRF 保存并将金额保持为字符串', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([{ id: 'contract-visible', contractNumber: 'C-1', name: '可见合同' }]))
      .mockResolvedValueOnce(response([{ id: 'budget-visible', projectName: '可见项目' }]))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, title: '已更新', estimatedImpactCents: '9007199254740993', version: '4' }))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-edit"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    expect(drawer.text()).toContain('可见合同')
    expect(drawer.text()).toContain('可见项目')
    expect(drawer.text()).not.toContain('越权合同')
    await drawer.get('[data-testid="incident-title"]').setValue('已更新')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const save = fetch.mock.calls.find(([path]) => path === `/api/v1/incidents/${incident.id}`)
    expect(save?.[1].headers['X-XSRF-TOKEN']).toBe('csrf')
    const body = JSON.parse(save?.[1].body)
    expect(body.estimatedImpactCents).toBe('9007199254740993')
    expect(typeof body.estimatedImpactCents).toBe('string')
    expect(body.version).toBe('3')
    expect(typeof body.version).toBe('string')
  })

  it('编辑授权失效时保留异常草稿并请求重新授权，不向服务端写入', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch.mockResolvedValueOnce(response([])).mockResolvedValueOnce(response([]))
    vi.stubGlobal('fetch', fetch)
    authorize(['INCIDENT_VIEW', 'INCIDENT_EDIT'], null)

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('授权失效仍保留的草稿')
    await drawer.findAll('textarea')[0].setValue('经理已经填写的异常描述')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.emitted('request-edit')).toHaveLength(1)
    expect(drawer.get('[role="alert"]').text()).toContain('编辑授权已失效')
    expect(drawer.get('[data-testid="incident-title"]').element).toHaveProperty('value', '授权失效仍保留的草稿')
    expect(fetch.mock.calls.some(([path]) => path === '/api/v1/auth/csrf')).toBe(false)
    expect(fetch.mock.calls.some(([path]) => path === '/api/v1/incidents')).toBe(false)
  })

  it('服务端在授权到期竞态返回英文详情时显示中文业务提示', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ code: 'EDIT_GRANT_REQUIRED', detail: 'The request violates a business rule.' }, 403))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('授权竞态')
    await drawer.findAll('textarea')[0].setValue('服务端先观察到授权到期')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    expect(drawer.get('[role="alert"]').text()).toContain('编辑授权已失效')
    expect(drawer.text()).not.toContain('The request violates a business rule')
  })

  it('新建异常省略 version，但编辑仍发送字符串 version', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '新建异常', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('新建异常')
    await drawer.findAll('textarea')[0].setValue('新建异常描述')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const save = fetch.mock.calls.find(([path]) => path === '/api/v1/incidents')
    const body = JSON.parse(save?.[1].body)
    expect(body).not.toHaveProperty('version')
  })

  it('有限权限经理从多个授权归属中选择部门后新建异常', async () => {
    const departmentA = '11111111-1111-1111-1111-111111111111'
    const departmentB = '22222222-2222-2222-2222-222222222222'
    const fetch = vi.fn()
    for (const item of initialResponses([])) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '部门 B 异常',
        departmentId: departmentB, version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize(['INCIDENT_VIEW', 'INCIDENT_EDIT'], '2999-12-31T23:59:59Z', {
      kind: 'DEPARTMENT', departmentIds: [departmentA, departmentB], businessGroupIds: [], ownerIds: [],
    })

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-ownership"]').setValue(`departmentId:${departmentB}`)
    await drawer.get('[data-testid="incident-title"]').setValue('部门 B 异常')
    await drawer.findAll('textarea')[0].setValue('选择合法归属后保存')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const save = fetch.mock.calls.find(([path]) => path === '/api/v1/incidents')
    const body = JSON.parse(save?.[1].body)
    expect(body.departmentId).toBe(departmentB)
    expect(body.businessGroupId).toBeNull()
    expect(body.ownerId).toBeNull()
  })

  it('单部门和单负责人范围自动带入合法归属，不需要经理重复选择', async () => {
    const cases: Array<{ scope: DataScopeSummary; field: 'departmentId' | 'ownerId'; id: string }> = [
      { scope: { kind: 'DEPARTMENT', departmentIds: ['11111111-1111-1111-1111-111111111111'], businessGroupIds: [], ownerIds: [] },
        field: 'departmentId', id: '11111111-1111-1111-1111-111111111111' },
      { scope: { kind: 'OWNER', departmentIds: [], businessGroupIds: [], ownerIds: ['33333333-3333-3333-3333-333333333333'] },
        field: 'ownerId', id: '33333333-3333-3333-3333-333333333333' },
    ]
    for (const [index, item] of cases.entries()) {
      const fetch = vi.fn()
      for (const responseItem of initialResponses([])) fetch.mockResolvedValueOnce(responseItem)
      fetch.mockResolvedValueOnce(response([])).mockResolvedValueOnce(response([]))
        .mockResolvedValueOnce(response({ token: `csrf-${index}`, headerName: 'X-XSRF-TOKEN' }))
        .mockResolvedValueOnce(response({ ...incident, id: `${index + 4}bbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb`,
          title: `自动归属 ${index}`, [item.field]: item.id, version: '0' }, 201))
      vi.stubGlobal('fetch', fetch)
      authorize(['INCIDENT_VIEW', 'INCIDENT_EDIT'], '2999-12-31T23:59:59Z', item.scope)

      const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
      await flushPromises()
      await wrapper.get('[data-testid="incident-create"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-testid="incident-ownership"]').exists()).toBe(false)
      const drawer = wrapper.getComponent(IncidentEditorDrawer)
      await drawer.get('[data-testid="incident-title"]').setValue(`自动归属 ${index}`)
      await drawer.findAll('textarea')[0].setValue('单一授权归属')
      await drawer.get('form').trigger('submit')
      await flushPromises()

      const save = fetch.mock.calls.find(([path]) => path === '/api/v1/incidents')
      const body = JSON.parse(save?.[1].body)
      expect(body[item.field]).toBe(item.id)
      expect([body.departmentId, body.businessGroupId, body.ownerId].filter(Boolean)).toHaveLength(1)
      wrapper.unmount()
    }
  })

  it('新建异常在未知传输结果且内容未变时复用同一幂等键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-first', headerName: 'X-XSRF-TOKEN' }))
      .mockRejectedValueOnce(new TypeError('network disconnected after request dispatch'))
      .mockResolvedValueOnce(response({ token: 'csrf-retry', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '未知结果重试', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('未知结果重试')
    await drawer.findAll('textarea')[0].setValue('第一次请求可能已经提交')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/incidents')
    expect(saves).toHaveLength(2)
    expect(saves[1]?.[1].headers['Idempotency-Key']).toBe(saves[0]?.[1].headers['Idempotency-Key'])
  })

  it('关闭未知结果的创建编辑器后，即使规范化内容相同也不会复用旧幂等键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-first', headerName: 'X-XSRF-TOKEN' }))
      .mockRejectedValueOnce(new TypeError('network disconnected after request dispatch'))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-second', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'cccccccc-cccc-cccc-cccc-cccccccccccc', title: '独立新事项', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    let drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('独立新事项')
    await drawer.findAll('textarea')[0].setValue('相同内容')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    await drawer.get('button[type="button"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('独立新事项')
    await drawer.findAll('textarea')[0].setValue('相同内容')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/incidents')
    expect(saves).toHaveLength(2)
    expect(saves[1]?.[1].headers['Idempotency-Key']).not.toBe(saves[0]?.[1].headers['Idempotency-Key'])
  })

  it('新建异常未知传输结果后内容变化时使用新幂等键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-first', headerName: 'X-XSRF-TOKEN' }))
      .mockRejectedValueOnce(new TypeError('network disconnected after request dispatch'))
      .mockResolvedValueOnce(response({ token: 'csrf-retry', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '已修改重试', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('首次内容')
    await drawer.findAll('textarea')[0].setValue('第一次请求可能已经提交')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    await drawer.get('[data-testid="incident-title"]').setValue('已修改重试')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/incidents')
    expect(saves).toHaveLength(2)
    expect(saves[1]?.[1].headers['Idempotency-Key']).not.toBe(saves[0]?.[1].headers['Idempotency-Key'])
  })

  it('新建异常收到 API 错误后不再复用幂等键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-first', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ code: 'INCIDENT_TITLE_DUPLICATE', detail: '标题已存在。' }, 409))
      .mockResolvedValueOnce(response({ token: 'csrf-retry', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: 'API 错误重试', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('API 错误重试')
    await drawer.findAll('textarea')[0].setValue('第一次请求')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/incidents')
    expect(saves).toHaveLength(2)
    expect(saves[1]?.[1].headers['Idempotency-Key']).not.toBe(saves[0]?.[1].headers['Idempotency-Key'])
  })

  it('新建异常成功后下一次新建使用新的幂等键', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-first', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '第一次成功', version: '0' }, 201))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf-second', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ ...incident, id: 'cccccccc-cccc-cccc-cccc-cccccccccccc', title: '第二次成功', version: '0' }, 201))
    vi.stubGlobal('fetch', fetch)
    authorize()

    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    let drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('第一次成功')
    await drawer.findAll('textarea')[0].setValue('第一次请求')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('[data-testid="incident-create"]').trigger('click')
    await flushPromises()
    drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-title"]').setValue('第二次成功')
    await drawer.findAll('textarea')[0].setValue('第二次请求')
    await drawer.get('form').trigger('submit')
    await flushPromises()

    const saves = fetch.mock.calls.filter(([path]) => path === '/api/v1/incidents')
    expect(saves).toHaveLength(2)
    expect(saves[1]?.[1].headers['Idempotency-Key']).not.toBe(saves[0]?.[1].headers['Idempotency-Key'])
  })

  it('显示 CLOSED 时要求解决日期，并将 RFC9457 错误显示在抽屉中', async () => {
    const fetch = vi.fn()
    for (const item of initialResponses()) fetch.mockResolvedValueOnce(item)
    fetch
      .mockResolvedValueOnce(response([{ id: 'contract-visible', contractNumber: 'C-1', name: '可见合同' }]))
      .mockResolvedValueOnce(response([]))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({ code: 'INCIDENT_RESOLVED_AT_REQUIRED', detail: '必须填写解决时间。' }, 422))
    vi.stubGlobal('fetch', fetch)
    authorize()
    const wrapper = mount(IncidentListPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="incident-edit"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.getComponent(IncidentEditorDrawer)
    await drawer.get('[data-testid="incident-status"]').setValue('CLOSED')
    await drawer.get('form').trigger('submit')
    await flushPromises()
    expect(drawer.get('[role="alert"]').text()).toContain('必须填写解决时间')
  })
})

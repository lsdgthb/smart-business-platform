import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import OverviewPage from './OverviewPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

const scope = { kind: 'DEPARTMENT' as const, departmentIds: ['11111111-1111-1111-1111-111111111111'], businessGroupIds: [], ownerIds: [] }
const asOf = '2026-12-08T10:00:00Z'

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((accept, decline) => { resolve = accept; reject = decline })
  return { promise, resolve, reject }
}

function metric(metricId: string, amountCents: string, rows: Array<{ group: string | null; amountCents: string }> = [{ group: null, amountCents }]) {
  return {
    metricId, unit: 'CNY_CENTS', calculation: `${metricId} 的已登记口径`, sources: ['authoritative_fact'], definitionVersion: 'v1',
    asOf, scope, appliedQuery: { year: 2026, groupBy: 'NONE', filters: [], limit: 50 }, rows,
    dataState: 'READY',
    yearSeries: [
      { year: 2024, amountCents: '70000', dataState: 'READY' },
      { year: 2025, amountCents: '80000', dataState: 'READY' },
      { year: 2026, amountCents, dataState: 'READY' },
      { year: 2027, amountCents: null, dataState: 'NO_RECORDS_IN_SCOPE' },
      { year: 2028, amountCents: null, dataState: 'NO_RECORDS_IN_SCOPE' },
    ],
  }
}

function overview() {
  return {
    year: 2026, comparisonYears: [2024, 2025, 2026, 2027, 2028], asOf, scope,
    metrics: [
      metric('BUDGET_ANNUAL_EXPECTED', '120000', [{ group: 'CAT_1_OPERATIONS', amountCents: '90000' }, { group: 'CAT_2_PROJECT', amountCents: '30000' }]),
      metric('BUDGET_QUARTER_PLANNED', '0', [{ group: 'Q1', amountCents: '10000' }, { group: 'Q2', amountCents: '20000' }]),
      metric('CONTRACT_TOTAL', '9007199254740993'),
      metric('CONTRACT_PAYABLE', '50000'),
      metric('CONTRACT_ACCRUAL', '20000'),
      metric('CONTRACT_PAID', '9007199254740993', [{ group: '2026-01', amountCents: '4000' }, { group: '2026-02', amountCents: '9007199254740993' }]),
      metric('BUDGET_PROJECT_PAID', '12000'),
      metric('CONTRACT_EXPOSURE', '30000'),
      metric('INCIDENT_ESTIMATED_IMPACT', '8000'),
    ],
  }
}

function authorize(): void {
  useAuthStore().currentUser = {
    userId: '11111111-1111-1111-1111-111111111111', displayName: '概览读者', roles: [],
    permissions: ['CONTRACT_VIEW', 'BUDGET_VIEW', 'INCIDENT_VIEW'], dataScope: scope, editGrantExpiresAt: null,
  }
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  vi.restoreAllMocks()
  authorize()
})

describe('OverviewPage', () => {
  it('以全中文展示经营指标和五年对比，不向领导暴露技术元数据', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(overview())))
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    const contractTotal = wrapper.get('[data-testid="metric-CONTRACT_TOTAL"]')
    expect(contractTotal.text()).toContain('合同总额')
    expect(contractTotal.text()).toContain('90,071,992,547,409.93')
    expect(wrapper.get('[data-testid="metric-BUDGET_ANNUAL_EXPECTED"]').text()).toContain('较 2025 年增长 50.0%')
    const comparison = wrapper.get('[data-testid="year-comparison"]')
    expect(comparison.text()).toContain('2024')
    expect(comparison.text()).toContain('2028')
    expect(comparison.text()).toContain('年度预计支出')
    expect(comparison.text()).toContain('待付款金额')
    expect(comparison.text()).toContain('暂无范围内记录')
    expect(wrapper.find('[data-testid="metric-BUDGET_PROJECT_PAID"]').exists()).toBe(false)
    expect(comparison.text()).not.toContain('项目已分摊')
    expect(wrapper.text()).not.toContain('分摊')

    const visibleText = wrapper.text()
    expect(visibleText).not.toContain('CONTRACT_TOTAL')
    expect(visibleText).not.toContain('CNY_CENTS')
    expect(visibleText).not.toContain('已登记口径')
    expect(visibleText).not.toContain('authoritative_fact')
    expect(visibleText).not.toContain('DEPARTMENT')
    expect(visibleText).not.toContain('实际权限范围')
    expect(visibleText).not.toContain('口径')
    expect(visibleText).not.toContain('来源')
    expect(visibleText).not.toContain('键盘可达摘要')
  })

  it('uses a fixed Chinese message when the overview request fails instead of exposing server details', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response({
      code: 'DATABASE_ACCESS_FAILED',
      detail: "Table 'contract_execution_line' doesn't exist",
    }, 500)))
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toBe('经营概览暂时无法读取，请稍后重试。')
    expect(wrapper.text()).not.toContain('DATABASE_ACCESS_FAILED')
    expect(wrapper.text()).not.toContain('contract_execution_line')
  })

  it('renders all six data states as distinct Chinese business messages', async () => {
    const data = overview()
    const states = ['READY', 'ZERO', 'NOT_ESTIMATED', 'NO_RECORDS_IN_SCOPE', 'EMPTY_DATABASE', 'REQUEST_FAILED'] as const
    data.metrics.slice(0, states.length).forEach((item, index) => {
      item.dataState = states[index]
      const selected = item.yearSeries.find((point) => point.year === 2026)!
      selected.dataState = states[index]
      selected.amountCents = states[index] === 'READY' ? '100' : states[index] === 'ZERO' ? '0' : null
    })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(data)))
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    for (const label of ['已统计', '本年为零', '尚未估算', '暂无范围内记录', '暂无业务数据', '暂时无法读取']) {
      expect(wrapper.text()).toContain(label)
    }
    expect(wrapper.get('[data-testid="metric-BUDGET_QUARTER_PLANNED"]').text()).toContain('0 元')
  })

  it('opens a scope-preserving detail drawer from a KPI and keeps decimal amounts as strings in the request and response', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(response(overview()))
      .mockResolvedValueOnce(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response({
        ...metric('CONTRACT_PAID', '9007199254740993'),
        rows: [{ id: 'line-1', subjectId: 'contract-1', subjectLabel: '可见合同', period: '2026-02-10', amountCents: '9007199254740993', isEstimated: true }],
        selectedTotalCents: '9007199254740993', dataState: 'READY',
      }))
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    await wrapper.get('[data-testid="metric-details-CONTRACT_PAID"]').trigger('click')
    await flushPromises()

    const request = fetch.mock.calls.find(([path]) => path === '/api/v1/reporting/details/query')
    expect(request?.[1]).toMatchObject({ method: 'POST', credentials: 'same-origin' })
    const body = JSON.parse(request?.[1].body)
    expect(body).toEqual({ metricId: 'CONTRACT_PAID', year: 2026, limit: 50, asOf })
    const drawerText = wrapper.get('[data-testid="metric-detail-drawer"]').text()
    expect(drawerText).toContain('实际支付明细')
    expect(drawerText).toContain('90,071,992,547,409.93')
    expect(drawerText).not.toContain('CONTRACT_PAID')
    expect(drawerText).not.toContain('DEPARTMENT')
    expect(drawerText).not.toContain('CNY_CENTS')
  })

  it('appends a non-quarter detail page and returns focus to the opening control', async () => {
    const detailPage = (rowId: string, nextCursor: string | null) => ({
      ...metric('CONTRACT_TOTAL', '30000'),
      rows: [{ id: rowId, subjectId: rowId, subjectLabel: `合同${rowId}`, period: null, amountCents: '15000', isEstimated: true }],
      selectedTotalCents: '30000', dataState: 'READY', hasNext: nextCursor !== null, nextCursor,
    })
    const fetch = vi.fn()
      .mockResolvedValueOnce(response(overview()))
      .mockResolvedValueOnce(response({ token: 'csrf-1', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detailPage('row-1', 'page-2')))
      .mockResolvedValueOnce(response({ token: 'csrf-2', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detailPage('row-2', null)))
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { attachTo: document.body, global: { plugins: [pinia] } })
    await flushPromises()

    const opener = wrapper.get('[data-testid="metric-details-CONTRACT_TOTAL"]')
    ;(opener.element as HTMLElement).focus()
    await opener.trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="load-more-details"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="metric-detail-drawer"]').findAll('tbody tr')).toHaveLength(2)
    const requests = fetch.mock.calls.filter(([path]) => path === '/api/v1/reporting/details/query')
    expect(JSON.parse(requests[1]?.[1].body)).toEqual({ metricId: 'CONTRACT_TOTAL', year: 2026, limit: 50, asOf, cursor: 'page-2' })
    await wrapper.get('[aria-label="关闭指标明细"]').trigger('click')
    await flushPromises()
    expect(document.activeElement).toBe(opener.element)
    wrapper.unmount()
  })

  it('follows every quarterly detail cursor so 26 projects remain fully reconcilable at the default limit', async () => {
    const detailPage = (startProject: number, projectCount: number, nextCursor: string | null) => ({
      ...metric('BUDGET_QUARTER_PLANNED', '0'),
      appliedQuery: { year: 2026, groupBy: 'QUARTER', filters: [], limit: 50 },
      rows: Array.from({ length: projectCount }, (_, projectOffset) => ['Q1', 'Q2', 'Q3', 'Q4'].map((period, quarterOffset) => ({
        id: `project-${startProject + projectOffset}`,
        subjectId: `project-${startProject + projectOffset}`,
        subjectLabel: `预算项目${startProject + projectOffset}`,
        period,
        amountCents: String(quarterOffset + 1),
        isEstimated: true,
      }))).flat(),
      selectedTotalCents: '260', dataState: 'READY',
      hasNext: nextCursor !== null,
      nextCursor,
    })
    const fetch = vi.fn()
      .mockResolvedValueOnce(response(overview()))
      .mockResolvedValueOnce(response({ token: 'csrf-1', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detailPage(1, 12, 'quarter-page-2')))
      .mockResolvedValueOnce(response({ token: 'csrf-2', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detailPage(13, 12, 'quarter-page-3')))
      .mockResolvedValueOnce(response({ token: 'csrf-3', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detailPage(25, 2, null)))
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    await wrapper.get('[data-testid="metric-details-BUDGET_QUARTER_PLANNED"]').trigger('click')
    await flushPromises()

    const requests = fetch.mock.calls.filter(([path]) => path === '/api/v1/reporting/details/query')
    expect(requests).toHaveLength(3)
    expect(JSON.parse(requests[0]?.[1].body)).toEqual({ metricId: 'BUDGET_QUARTER_PLANNED', year: 2026, limit: 50, asOf })
    expect(JSON.parse(requests[1]?.[1].body)).toEqual({ metricId: 'BUDGET_QUARTER_PLANNED', year: 2026, limit: 50, asOf, cursor: 'quarter-page-2' })
    expect(JSON.parse(requests[2]?.[1].body)).toEqual({ metricId: 'BUDGET_QUARTER_PLANNED', year: 2026, limit: 50, asOf, cursor: 'quarter-page-3' })
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').findAll('tbody tr')).toHaveLength(104)
  })

  it('provides hover and keyboard tooltips, a text summary, and equivalent tables for the line and bar charts', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(overview())))
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    const line = wrapper.get('[data-testid="monthly-paid-line-chart"]')
    const linePoint = line.get('[data-testid="line-point-2026-02"]')
    await linePoint.trigger('focus')
    expect(line.get('[role="tooltip"]').text()).toContain('90,071,992,547,409.93')
    expect(line.get('[data-testid="monthly-paid-summary"]').attributes('tabindex')).toBe('0')
    expect(line.get('table').text()).toContain('2026-01')

    const bars = wrapper.get('[data-testid="category-amount-bar-chart"]')
    const firstBar = bars.get('[data-testid="category-bar-CAT_1_OPERATIONS"]')
    await firstBar.trigger('mouseover')
    expect(bars.get('[role="tooltip"]').text()).toContain('1-运维费')
    expect(bars.get('[data-testid="category-amount-summary"]').attributes('tabindex')).toBe('0')
    expect(bars.get('table').text()).toContain('2-项目支出')
    expect(bars.text()).not.toContain('CAT_')

    const quarter = wrapper.get('[data-testid="quarter-plan-chart"]')
    expect(quarter.text()).toContain('第一季度')
    expect(quarter.text()).toContain('第二季度')
    expect(quarter.text()).not.toContain('Q1')
    expect(quarter.get('[data-testid="quarter-plan-summary"]').attributes('tabindex')).toBe('0')
  })

  it('opens filtered details from a budget category and a paid month without exposing filter codes', async () => {
    const detail = (metricId: string, filterField: string, filterValue: string) => ({
      ...metric(metricId, '90000'),
      appliedQuery: { year: 2026, groupBy: 'NONE', filters: [{ field: filterField, operator: 'EQ', values: [filterValue] }], limit: 50 },
      rows: [{ id: 'row-1', subjectId: 'subject-1', subjectLabel: '业务记录', period: '2026-02', amountCents: '90000', isEstimated: true }],
      selectedTotalCents: '90000', dataState: 'READY', hasNext: false, nextCursor: null,
    })
    const fetch = vi.fn()
      .mockResolvedValueOnce(response(overview()))
      .mockResolvedValueOnce(response({ token: 'csrf-1', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detail('BUDGET_ANNUAL_EXPECTED', 'PRIMARY_CATEGORY', 'CAT_1_OPERATIONS')))
      .mockResolvedValueOnce(response({ token: 'csrf-2', headerName: 'X-XSRF-TOKEN' }))
      .mockResolvedValueOnce(response(detail('CONTRACT_PAID', 'PAYMENT_MONTH', '2026-02')))
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()

    await wrapper.get('[data-testid="category-bar-CAT_1_OPERATIONS"]').trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="关闭指标明细"]').trigger('click')
    await wrapper.get('[data-testid="line-point-2026-02"]').trigger('click')
    await flushPromises()

    const requests = fetch.mock.calls.filter(([path]) => path === '/api/v1/reporting/details/query')
    expect(JSON.parse(requests[0]?.[1].body)).toEqual({
      metricId: 'BUDGET_ANNUAL_EXPECTED', year: 2026, limit: 50, asOf,
      filters: [{ field: 'PRIMARY_CATEGORY', operator: 'EQ', values: ['CAT_1_OPERATIONS'] }],
    })
    expect(JSON.parse(requests[1]?.[1].body)).toEqual({
      metricId: 'CONTRACT_PAID', year: 2026, limit: 50, asOf,
      filters: [{ field: 'PAYMENT_MONTH', operator: 'EQ', values: ['2026-02'] }],
    })
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).not.toContain('PAYMENT_MONTH')
  })

  it('连续切换年度且响应逆序返回时只呈现最后选择的年度', async () => {
    const requests = new Map<number, ReturnType<typeof deferred<Response>>>()
    const fetch = vi.fn((path: string) => {
      const year = Number(new URL(path, 'http://local').searchParams.get('year'))
      const pending = deferred<Response>()
      requests.set(year, pending)
      return pending.promise
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()
    const year = wrapper.get('[aria-label="概览年度"]')
    await year.setValue('2025')
    await year.setValue('2024')
    await flushPromises()

    const data2024 = overview(); data2024.year = 2024
    data2024.metrics.find((item) => item.metricId === 'CONTRACT_TOTAL')!.yearSeries
      .find((point) => point.year === 2024)!.amountCents = '2400'
    requests.get(2024)!.resolve(response(data2024)); await flushPromises()
    requests.get(2025)!.resolve(response(overview())); await flushPromises()
    requests.get(2026)!.resolve(response(overview())); await flushPromises()

    expect(wrapper.get('[data-testid="metric-CONTRACT_TOTAL"]').text()).toContain('24.00 元')
    expect(wrapper.get('[data-testid="metric-CONTRACT_TOTAL"]').text()).toContain('2024 年')
  })

  it('两个指标下钻逆序返回时只显示最后打开的指标', async () => {
    const contractTotal = deferred<Response>()
    const contractPaid = deferred<Response>()
    const fetch = vi.fn((path: string, init?: RequestInit) => {
      if (path === '/api/v1/reporting/overview?year=2026') return Promise.resolve(response(overview()))
      if (path === '/api/v1/auth/csrf') return Promise.resolve(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      const body = JSON.parse(String(init?.body))
      return body.metricId === 'CONTRACT_TOTAL' ? contractTotal.promise : contractPaid.promise
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="metric-details-CONTRACT_TOTAL"]').trigger('click')
    await wrapper.get('[data-testid="metric-details-CONTRACT_PAID"]').trigger('click')
    await flushPromises()

    contractPaid.resolve(response({ ...metric('CONTRACT_PAID', '200'), rows: [{ id: 'paid', subjectId: 'paid', subjectLabel: '最后打开的支付', period: null, amountCents: '200', isEstimated: true }], selectedTotalCents: '200', dataState: 'READY', hasNext: false, nextCursor: null }))
    await flushPromises()
    contractTotal.resolve(response({ ...metric('CONTRACT_TOTAL', '100'), rows: [{ id: 'total', subjectId: 'total', subjectLabel: '过期合同响应', period: null, amountCents: '100', isEstimated: true }], selectedTotalCents: '100', dataState: 'READY', hasNext: false, nextCursor: null }))
    await flushPromises()

    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).toContain('最后打开的支付')
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).not.toContain('过期合同响应')
  })

  it('关闭明细后重新打开时旧请求不能覆盖新抽屉', async () => {
    const first = deferred<Response>(); const second = deferred<Response>()
    let details = 0
    const fetch = vi.fn((path: string) => {
      if (path === '/api/v1/reporting/overview?year=2026') return Promise.resolve(response(overview()))
      if (path === '/api/v1/auth/csrf') return Promise.resolve(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      return ++details === 1 ? first.promise : second.promise
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="metric-details-CONTRACT_TOTAL"]').trigger('click'); await flushPromises()
    await wrapper.get('[aria-label="关闭指标明细"]').trigger('click'); await flushPromises()
    await wrapper.get('[data-testid="metric-details-CONTRACT_TOTAL"]').trigger('click'); await flushPromises()
    second.resolve(response({ ...metric('CONTRACT_TOTAL', '200'), rows: [{ id: 'new', subjectId: 'new', subjectLabel: '重新打开的新结果', period: null, amountCents: '200', isEstimated: true }], selectedTotalCents: '200', dataState: 'READY', hasNext: false, nextCursor: null })); await flushPromises()
    first.resolve(response({ ...metric('CONTRACT_TOTAL', '100'), rows: [{ id: 'old', subjectId: 'old', subjectLabel: '关闭前旧结果', period: null, amountCents: '100', isEstimated: true }], selectedTotalCents: '100', dataState: 'READY', hasNext: false, nextCursor: null })); await flushPromises()

    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).toContain('重新打开的新结果')
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).not.toContain('关闭前旧结果')
  })

  it('明细分页失败后可重试同一游标并恢复追加', async () => {
    let detailRequest = 0
    const detailPage = (id: string, cursor: string | null) => ({
      ...metric('CONTRACT_TOTAL', '300'), rows: [{ id, subjectId: id, subjectLabel: id, period: null, amountCents: '100', isEstimated: true }],
      selectedTotalCents: '300', dataState: 'READY', hasNext: cursor !== null, nextCursor: cursor,
    })
    const fetch = vi.fn((path: string) => {
      if (path === '/api/v1/reporting/overview?year=2026') return Promise.resolve(response(overview()))
      if (path === '/api/v1/auth/csrf') return Promise.resolve(response({ token: 'csrf', headerName: 'X-XSRF-TOKEN' }))
      detailRequest += 1
      if (detailRequest === 1) return Promise.resolve(response(detailPage('第一页', 'cursor-2')))
      if (detailRequest === 2) return Promise.reject(new TypeError('controlled page failure'))
      return Promise.resolve(response(detailPage('重试成功', null)))
    })
    vi.stubGlobal('fetch', fetch)
    const wrapper = mount(OverviewPage, { global: { plugins: [pinia] } })
    await flushPromises()
    await wrapper.get('[data-testid="metric-details-CONTRACT_TOTAL"]').trigger('click'); await flushPromises()
    await wrapper.get('[data-testid="load-more-details"]').trigger('click'); await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('暂时无法读取')
    await wrapper.get('[data-testid="load-more-details"]').trigger('click'); await flushPromises()

    expect(detailRequest).toBe(3)
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).toContain('第一页')
    expect(wrapper.get('[data-testid="metric-detail-drawer"]').text()).toContain('重试成功')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  })
})

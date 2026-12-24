<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'

import { formatYuanAmount } from '@/utils/money'
import { useAuthStore } from '@/stores/auth'
import CategoryAmountBarChart from './charts/CategoryAmountBarChart.vue'
import MonthlyPaidLineChart from './charts/MonthlyPaidLineChart.vue'
import QuarterPlanChart from './charts/QuarterPlanChart.vue'
import MetricDetailDrawer from './MetricDetailDrawer.vue'
import { fetchMetricDetailPage, fetchMetricDetails, fetchOverview, type MetricDetailQuery, type MetricDetailResponse, type MetricResponse, type MetricRow, type ReportingOverview } from './overviewApi'
import { dataStateLabel, displayAmount, metricLabel, yearChangeLabel } from './overviewViewModel'

const auth = useAuthStore()
const selectedYear = ref(new Date().getFullYear())
const overview = ref<ReportingOverview | null>(null)
const loading = ref(false)
const error = ref('')
const detail = ref<MetricDetailResponse | null>(null)
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailLoadingMore = ref(false)
const detailError = ref('')
const detailQuery = ref<MetricDetailQuery>({})
const detailReturnFocus = ref<HTMLElement | null>(null)
const seenDetailCursors = new Set<string>()
let overviewRequestGeneration = 0
let detailRequestGeneration = 0
let detailPageGeneration = 0
const canView = computed(() => ['CONTRACT_VIEW', 'BUDGET_VIEW', 'INCIDENT_VIEW'].some((permission) => auth.currentUser?.permissions.includes(permission)))
const metrics = computed(() => (overview.value?.metrics ?? []).filter((item) => item.metricId !== 'BUDGET_PROJECT_PAID'))
const monthlyPaid = computed(() => metric('CONTRACT_PAID'))
const categoryAmounts = computed(() => metric('BUDGET_ANNUAL_EXPECTED'))
const quarterPlan = computed(() => metric('BUDGET_QUARTER_PLANNED'))

function metric(metricId: string): MetricResponse | undefined { return metrics.value.find((item) => item.metricId === metricId) }
function total(metric: MetricResponse): bigint { return metric.rows.reduce((sum, row) => sum + BigInt(row.amountCents), 0n) }
function amount(metric: MetricResponse): string {
  const point = metric.yearSeries.find((item) => item.year === selectedYear.value)
  if (!point) return `${formatYuanAmount(total(metric).toString())} 元`
  const value = displayAmount(point.amountCents, point.dataState)
  return value === '—' ? value : `${value} 元`
}
function comparisonAmount(metric: MetricResponse, year: number): string {
  const point = metric.yearSeries.find((item) => item.year === year)
  return point ? displayAmount(point.amountCents, point.dataState) : '—'
}
function comparisonState(metric: MetricResponse, year: number): string {
  const point = metric.yearSeries.find((item) => item.year === year)
  return point && displayAmount(point.amountCents, point.dataState) === '—' ? dataStateLabel(point.dataState) : ''
}

async function load(): Promise<void> {
  if (!canView.value) return
  const generation = ++overviewRequestGeneration
  const year = selectedYear.value
  loading.value = true
  error.value = ''
  try {
    const result = await fetchOverview(year)
    if (generation !== overviewRequestGeneration) return
    overview.value = result
  } catch {
    if (generation !== overviewRequestGeneration) return
    overview.value = null
    error.value = '经营概览暂时无法读取，请稍后重试。'
  } finally {
    if (generation === overviewRequestGeneration) loading.value = false
  }
}

async function openDetails(item: MetricResponse, query: MetricDetailQuery = {}): Promise<void> {
  const generation = ++detailRequestGeneration
  detailPageGeneration += 1
  const year = selectedYear.value
  const asOf = overview.value?.asOf ?? new Date().toISOString()
  detailReturnFocus.value = document.activeElement instanceof HTMLElement ? document.activeElement : null
  detailQuery.value = query
  seenDetailCursors.clear()
  detailOpen.value = true
  detail.value = null
  detailError.value = ''
  detailLoading.value = true
  detailLoadingMore.value = false
  try {
    const result = await fetchMetricDetails(item.metricId, year, asOf, query)
    if (generation !== detailRequestGeneration || !detailOpen.value) return
    detail.value = result
  } catch {
    if (generation !== detailRequestGeneration || !detailOpen.value) return
    detailError.value = '指标明细暂时无法读取，请稍后重试。'
  } finally {
    if (generation === detailRequestGeneration) detailLoading.value = false
  }
}

async function loadMoreDetails(): Promise<void> {
  const current = detail.value
  const cursor = current?.nextCursor
  if (!current?.hasNext || !cursor || detailLoadingMore.value) return
  if (seenDetailCursors.has(cursor)) {
    detailError.value = '明细分页响应无效，请关闭后重新查看。'
    return
  }
  const detailGeneration = detailRequestGeneration
  const pageGeneration = ++detailPageGeneration
  const year = selectedYear.value
  detailLoadingMore.value = true
  detailError.value = ''
  try {
    const next = await fetchMetricDetailPage(current.metricId, year, current.asOf, detailQuery.value, cursor)
    if (detailGeneration !== detailRequestGeneration || pageGeneration !== detailPageGeneration
      || !detailOpen.value || detail.value !== current) return
    seenDetailCursors.add(cursor)
    detail.value = { ...next, rows: [...current.rows, ...next.rows] }
  } catch {
    if (detailGeneration !== detailRequestGeneration || pageGeneration !== detailPageGeneration || !detailOpen.value) return
    detailError.value = '指标明细暂时无法读取，请稍后重试。'
  } finally {
    if (detailGeneration === detailRequestGeneration && pageGeneration === detailPageGeneration) detailLoadingMore.value = false
  }
}

async function closeDetails(): Promise<void> {
  detailRequestGeneration += 1
  detailPageGeneration += 1
  detailOpen.value = false
  detailLoading.value = false
  detailLoadingMore.value = false
  await nextTick()
  detailReturnFocus.value?.focus()
}

function openCategoryDetails(row: MetricRow): void {
  if (!categoryAmounts.value?.metricId || !row.group) return
  void openDetails(categoryAmounts.value, { filters: [{ field: 'PRIMARY_CATEGORY', operator: 'EQ', values: [row.group] }] })
}

function openMonthDetails(row: MetricRow): void {
  if (!monthlyPaid.value?.metricId || !row.group) return
  void openDetails(monthlyPaid.value, { filters: [{ field: 'PAYMENT_MONTH', operator: 'EQ', values: [row.group] }] })
}

onMounted(() => { void load() })
</script>

<template>
  <main v-if="canView" class="overview-page" data-testid="overview-page" aria-labelledby="overview-title">
    <header class="page-header"><div><p class="eyebrow">经营概览</p><h1 id="overview-title">经营数据总览</h1><p>对比所选年度前后的经营变化，并查看当年指标构成。</p></div>
      <label>年度 <input v-model.number="selectedYear" aria-label="概览年度" inputmode="numeric" pattern="[0-9]{4}" @change="load"></label></header>
    <p v-if="loading" class="loading" aria-live="polite">正在读取经营概览。</p><p v-if="error" class="error" role="alert">{{ error }}</p>
    <section v-if="overview" class="kpi-grid" aria-label="经营关键指标">
      <article v-for="item in metrics" :key="item.metricId" :data-testid="`metric-${item.metricId}`" class="metric-card">
        <header><h2>{{ metricLabel(item.metricId) }}</h2><button :data-testid="`metric-details-${item.metricId}`" type="button" @click="openDetails(item)">查看构成</button></header>
        <p class="metric-amount">{{ amount(item) }}</p>
        <p class="metric-state">{{ selectedYear }} 年·{{ dataStateLabel(item.dataState) }}</p>
        <p class="metric-change">{{ yearChangeLabel(item.yearSeries, selectedYear) }}</p>
      </article>
    </section>
    <section v-if="overview" class="comparison-panel" data-testid="year-comparison" aria-labelledby="comparison-title">
      <header><div><p class="eyebrow">多年对比</p><h2 id="comparison-title">近五年指标对比</h2></div><p>金额单位：元</p></header>
      <div class="comparison-scroll"><table><thead><tr><th scope="col">经营指标</th><th v-for="year in overview.comparisonYears" :key="year" scope="col" :class="{ selected: year === selectedYear }">{{ year }} 年</th></tr></thead>
        <tbody><tr v-for="item in metrics" :key="item.metricId"><th scope="row">{{ metricLabel(item.metricId) }}</th><td v-for="year in overview.comparisonYears" :key="year" :class="{ selected: year === selectedYear }"><span>{{ comparisonAmount(item, year) }}</span><small v-if="comparisonState(item, year)">{{ comparisonState(item, year) }}</small></td></tr></tbody></table></div>
    </section>
    <section v-if="overview" class="chart-grid" aria-label="经营趋势与分类图表">
      <MonthlyPaidLineChart v-if="monthlyPaid" :points="monthlyPaid.rows" @select="openMonthDetails" />
      <CategoryAmountBarChart v-if="categoryAmounts" :rows="categoryAmounts.rows" @select="openCategoryDetails" />
      <QuarterPlanChart v-if="quarterPlan" :rows="quarterPlan.rows" />
    </section>
    <MetricDetailDrawer :open="detailOpen" :detail="detail" :loading="detailLoading" :loading-more="detailLoadingMore" :error="detailError" @load-more="loadMoreDetails" @close="closeDetails" />
  </main>
</template>

<style scoped>
.overview-page { display: grid; gap: 24px; width: 100%; padding: 24px 28px 40px; color: var(--platform-ink); } .page-header { display: flex; align-items: flex-end; justify-content: space-between; gap: 1rem; } .page-header h1, .page-header p { margin: 0; } .page-header h1 { font-size: 24px; font-weight: 700; } .page-header div { display: grid; gap: .35rem; max-width: 58rem; } .eyebrow { color: var(--platform-blue); font-size: 13px; font-weight: 700; } label { display: grid; gap: .35rem; font-weight: 700; } input { width: 7rem; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); padding: .5rem; font: inherit; } .kpi-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: 16px; } .metric-card { display: grid; gap: .55rem; padding: 18px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); background: var(--platform-card); box-shadow: var(--platform-shadow); } .metric-card header { display: flex; align-items: start; justify-content: space-between; gap: .5rem; } .metric-card h2 { margin: 0; font-size: 1rem; } .metric-amount { margin: 0; font-size: 1.6rem; font-weight: 700; font-variant-numeric: tabular-nums; } .metric-state, .metric-change { margin: 0; color: #5d6678; font-size: .85rem; } .metric-change { color: #344054; } button { border: 0; border-radius: var(--platform-radius-sm); padding: .55rem .75rem; background: var(--platform-blue); color: #fff; font: inherit; font-weight: 700; cursor: pointer; } .comparison-panel { display: grid; gap: 1rem; padding: 20px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); background: var(--platform-card); box-shadow: var(--platform-shadow); } .comparison-panel > header { display: flex; justify-content: space-between; gap: 1rem; } .comparison-panel h2, .comparison-panel p { margin: 0; } .comparison-scroll { overflow-x: auto; } .comparison-panel table { width: 100%; min-width: 48rem; border-collapse: collapse; font-variant-numeric: tabular-nums; } .comparison-panel th, .comparison-panel td { padding: .75rem; border: 1px solid var(--platform-table-line); text-align: right; white-space: nowrap; } .comparison-panel td small { display: block; margin-top: .15rem; color: #5d6678; font-size: .72rem; font-weight: 400; } .comparison-panel th:first-child { position: sticky; left: 0; z-index: 1; background: #fff; text-align: left; } .comparison-panel .selected { background: #eef3ff; font-weight: 700; } .chart-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 28rem), 1fr)); gap: 1rem; } .loading { color: #344054; } .error { border-left: 4px solid var(--platform-danger); padding-left: .65rem; color: #8f1d15; font-weight: 700; } @media (max-width: 640px) { .overview-page { padding: 1rem; } .page-header, .comparison-panel > header { flex-direction: column; } }
</style>

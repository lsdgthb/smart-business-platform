<script setup lang="ts">
import { computed } from 'vue'

import type { MetricDetailResponse } from './overviewApi'
import { dataStateLabel, displayAmount, metricLabel, quarterLabel } from './overviewViewModel'

const props = defineProps<{ open: boolean; detail: MetricDetailResponse | null; loading: boolean; loadingMore?: boolean; error: string }>()
defineEmits<{ close: []; loadMore: [] }>()
const title = computed(() => props.detail ? `${metricLabel(props.detail.metricId)}明细` : '经营指标明细')
</script>

<template>
  <aside v-if="open" class="drawer" data-testid="metric-detail-drawer" role="dialog" aria-modal="false" aria-labelledby="metric-detail-title">
    <header><div><p class="eyebrow">业务构成</p><h2 id="metric-detail-title">{{ title }}</h2></div><button type="button" aria-label="关闭指标明细" @click="$emit('close')">关闭</button></header>
    <p v-if="loading" aria-live="polite">正在读取明细。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <template v-if="detail">
      <div class="detail-summary" aria-live="polite"><span>当前选择合计</span><strong>{{ displayAmount(detail.selectedTotalCents, detail.dataState) }}<template v-if="detail.selectedTotalCents !== null"> 元</template></strong><span>{{ dataStateLabel(detail.dataState) }}</span></div>
      <table><caption>明细回查结果</caption><thead><tr><th>期间</th><th>对象</th><th>金额（元）</th></tr></thead>
        <tbody><tr v-for="row in detail.rows" :key="`${row.id}-${row.period ?? ''}`"><td>{{ quarterLabel(row.period) }}</td><td>{{ row.subjectLabel }}</td><td>{{ displayAmount(row.amountCents, row.isEstimated ? 'READY' : 'NOT_ESTIMATED') }}</td></tr></tbody></table>
      <button v-if="detail.hasNext" data-testid="load-more-details" type="button" :disabled="loadingMore" @click="$emit('loadMore')">{{ loadingMore ? '正在加载更多' : '加载更多明细' }}</button>
    </template>
  </aside>
</template>

<style scoped>
.drawer { position: fixed; z-index: 10; top: 0; right: 0; display: grid; align-content: start; gap: 1rem; width: min(36rem, 100vw); height: 100vh; overflow-y: auto; padding: 1.25rem; border-left: 1px solid var(--platform-line); background: #fff; box-shadow: -4px 0 20px rgb(0 0 0 / .16); color: var(--platform-ink); } header { display: flex; justify-content: space-between; gap: 1rem; } h2, p { margin: 0; } .eyebrow { color: var(--platform-blue); font-size: .875rem; font-weight: 700; } button { justify-self: start; border: 0; border-radius: .35rem; padding: .55rem .75rem; background: var(--platform-blue); color: #fff; font: inherit; font-weight: 700; cursor: pointer; } button:disabled { opacity: .65; cursor: wait; } .detail-summary { display: flex; flex-wrap: wrap; align-items: baseline; gap: .4rem .75rem; padding: .75rem; border-radius: .4rem; background: #eef3ff; } .detail-summary strong { font-size: 1.1rem; } .detail-summary span:last-child { color: #5d6678; } table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; } th, td { padding: .6rem; border: 1px solid var(--platform-line); text-align: left; } caption { padding-bottom: .4rem; text-align: left; font-weight: 700; } .error { color: #8f1d15; font-weight: 700; }
</style>

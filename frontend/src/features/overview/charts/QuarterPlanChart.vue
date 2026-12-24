<script setup lang="ts">
import { computed } from 'vue'

import { formatYuanAmount } from '@/utils/money'
import type { MetricRow } from '../overviewApi'
import { quarterLabel } from '../overviewViewModel'

const props = defineProps<{ rows: MetricRow[] }>()
const maximum = computed(() => props.rows.reduce((largest, row) => {
  const amount = BigInt(row.amountCents)
  return amount > largest ? amount : largest
}, 0n))

function width(amountCents: string): string {
  if (maximum.value === 0n) return '0%'
  return `${(BigInt(amountCents) * 100n) / maximum.value}%`
}
</script>

<template>
  <section class="chart-card" data-testid="quarter-plan-chart" aria-labelledby="quarter-plan-title">
    <header><h2 id="quarter-plan-title">季度计划对比</h2><p>展示所选年度四个季度的计划金额。</p></header>
    <p class="chart-summary" data-testid="quarter-plan-summary" tabindex="0">
      {{ rows.length ? `共 ${rows.length} 个季度，最高为 ${formatYuanAmount(maximum.toString())} 元。` : '当前范围内暂无季度计划。' }}
    </p>
    <div class="quarter-bars" role="img" aria-labelledby="quarter-plan-title quarter-plan-desc">
      <span id="quarter-plan-desc" class="sr-only">季度计划金额横向条形图；完整金额位于下方等价表格。</span>
      <div v-for="row in rows" :key="row.group ?? 'unknown'" class="quarter-row">
        <strong>{{ quarterLabel(row.group) }}</strong>
        <span class="track"><span class="fill" :style="{ width: width(row.amountCents) }"></span></span>
        <span>{{ formatYuanAmount(row.amountCents) }} 元</span>
      </div>
    </div>
    <table><caption>季度计划等价表格</caption><thead><tr><th>季度</th><th>计划金额（元）</th></tr></thead>
      <tbody><tr v-for="row in rows" :key="row.group ?? 'unknown'"><td>{{ quarterLabel(row.group) }}</td><td>{{ formatYuanAmount(row.amountCents) }}</td></tr></tbody></table>
  </section>
</template>

<style scoped>
.chart-card { display: grid; gap: .75rem; padding: 1rem; border: 1px solid var(--platform-line); border-radius: .5rem; background: #fff; }
h2, p { margin: 0; } header p, .chart-summary { color: #52514e; } .chart-summary:focus { outline: 3px solid var(--platform-blue); outline-offset: 2px; }
.quarter-bars { display: grid; gap: .8rem; padding-block: .5rem; } .quarter-row { display: grid; grid-template-columns: 5rem minmax(8rem, 1fr) auto; align-items: center; gap: .75rem; }
.track { height: .75rem; overflow: hidden; border-radius: 999px; background: #e7edf5; } .fill { display: block; height: 100%; min-width: 2px; border-radius: inherit; background: var(--platform-blue); }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; } th, td { padding: .45rem; border: 1px solid var(--platform-line); text-align: left; } caption { padding-bottom: .4rem; text-align: left; font-weight: 700; }
.sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; }
@media (max-width: 420px) { .quarter-row { grid-template-columns: 4.5rem minmax(4rem, 1fr); } .quarter-row > span:last-child { grid-column: 2; } }
</style>

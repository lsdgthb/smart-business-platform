<script setup lang="ts">
import { computed, ref } from 'vue'

import { formatYuanAmount } from '@/utils/money'
import type { MetricRow } from '../overviewApi'
import { categoryLabel } from '../overviewViewModel'

const props = defineProps<{ rows: MetricRow[] }>()
const emit = defineEmits<{ select: [row: MetricRow] }>()
const active = ref<MetricRow | null>(null)
const maximum = computed(() => props.rows.reduce((largest, row) => {
  const amount = BigInt(row.amountCents)
  return amount > largest ? amount : largest
}, 0n))
function height(amountCents: string): string {
  if (maximum.value === 0n) return '0%'
  return `${(BigInt(amountCents) * 100n) / maximum.value}%`
}
function label(row: MetricRow): string { return `${categoryLabel(row.group)}：${formatYuanAmount(row.amountCents)} 元` }
</script>

<template>
  <section class="viz-root chart-card" data-testid="category-amount-bar-chart" aria-labelledby="category-amount-title">
    <header><h2 id="category-amount-title">预算分类年度预计</h2><p>单一度量使用同一蓝色编码；完整数字可在等价表格读取。</p></header>
    <p class="chart-summary" data-testid="category-amount-summary" tabindex="0">{{ rows.length ? `共 ${rows.length} 个预算分类，最高为 ${formatYuanAmount(maximum.toString())} 元。` : '当前筛选范围内暂无预算分类。' }}</p>
    <div class="bar-plot" role="group" aria-labelledby="category-amount-title category-amount-desc"><span id="category-amount-desc" class="sr-only">分类年度预计柱状图；每个柱均可使用键盘聚焦并显示完整金额。</span>
      <button v-for="row in rows" :key="row.group ?? 'unclassified'" :data-testid="`category-bar-${row.group}`" type="button" class="bar-item" :aria-label="label(row)"
        @focus="active = row" @mouseover="active = row" @mouseleave="active = null" @click="emit('select', row)">
        <span class="bar" :style="{ height: height(row.amountCents) }"></span><span class="category">{{ categoryLabel(row.group) }}</span>
      </button>
      <p v-if="active" class="tooltip" role="tooltip">{{ label(active) }}</p>
    </div>
    <table><caption>预算分类年度预计等价表格</caption><thead><tr><th>分类</th><th>年度预计（元）</th></tr></thead>
      <tbody><tr v-for="row in rows" :key="row.group ?? 'unclassified'"><td>{{ categoryLabel(row.group) }}</td><td>{{ formatYuanAmount(row.amountCents) }}</td></tr></tbody></table>
  </section>
</template>

<style scoped>
.viz-root { --surface-1: #fcfcfb; --text-primary: #0b0b0b; --text-secondary: #52514e; --axis: #c3c2b7; --series-1: #2a78d6; color: var(--text-primary); background: var(--surface-1); }
.chart-card { display: grid; gap: .75rem; padding: 1rem; border: 1px solid var(--platform-line); border-radius: .5rem; } h2, p { margin: 0; } header p, .chart-summary { color: var(--text-secondary); } .chart-summary:focus { outline: 3px solid #2a78d6; outline-offset: 2px; }
.bar-plot { position: relative; display: flex; align-items: end; gap: .75rem; min-height: 13rem; padding: .75rem; border-bottom: 1px solid var(--axis); } .bar-item { display: grid; align-items: end; gap: .35rem; min-width: 4rem; height: 11rem; padding: 0; border: 0; background: transparent; color: var(--text-primary); cursor: pointer; } .bar-item:focus-visible { outline: 3px solid #0b0b0b; outline-offset: 3px; } .bar { display: block; max-height: 11rem; min-height: 2px; border-radius: var(--platform-radius-sm) 4px 0 0; background: var(--series-1); } .category { overflow-wrap: anywhere; font-size: .75rem; text-align: left; } .tooltip { position: absolute; top: .5rem; right: .5rem; max-width: 14rem; padding: .45rem .6rem; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); background: var(--surface-1); box-shadow: 0 2px 8px rgb(0 0 0 / .14); font-weight: 700; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; } th, td { padding: .45rem; border: 1px solid var(--platform-line); text-align: left; } caption { padding-bottom: .4rem; text-align: left; font-weight: 700; } .sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; }
@media (prefers-color-scheme: dark) { :global(:root:not([data-theme="light"])) .viz-root { --surface-1: #1a1a19; --text-primary: #fff; --text-secondary: #c3c2b7; --axis: #383835; --series-1: #3987e5; } }
:global(:root[data-theme="dark"]) .viz-root { --surface-1: #1a1a19; --text-primary: #fff; --text-secondary: #c3c2b7; --axis: #383835; --series-1: #3987e5; }
</style>

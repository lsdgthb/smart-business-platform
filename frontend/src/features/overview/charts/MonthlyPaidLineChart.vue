<script setup lang="ts">
import { computed, ref } from 'vue'

import { formatYuanAmount } from '@/utils/money'
import type { MetricRow } from '../overviewApi'

const props = defineProps<{ points: MetricRow[] }>()
const emit = defineEmits<{ select: [point: MetricRow] }>()
const active = ref<MetricRow | null>(null)
const maximum = computed(() => props.points.reduce((largest, point) => {
  const amount = BigInt(point.amountCents)
  return amount > largest ? amount : largest
}, 0n))

function x(index: number): string {
  if (props.points.length <= 1) return '150'
  return (24 + (252 * index) / (props.points.length - 1)).toString()
}

function y(amountCents: string): string {
  if (maximum.value === 0n) return '152'
  const scaled = (BigInt(amountCents) * 120n) / maximum.value
  return (152n - scaled).toString()
}

const path = computed(() => props.points.map((point, index) => `${index === 0 ? 'M' : 'L'} ${x(index)} ${y(point.amountCents)}`).join(' '))
function label(point: MetricRow): string { return `${point.group ?? '未分组'}：${formatYuanAmount(point.amountCents)} 元` }
</script>

<template>
  <section class="viz-root chart-card" data-testid="monthly-paid-line-chart" aria-labelledby="monthly-paid-title">
    <header><h2 id="monthly-paid-title">月度合同实际支付</h2><p>仅统计合同履约表中已支付条款的实际支付金额。</p></header>
    <p class="chart-summary" data-testid="monthly-paid-summary" tabindex="0">{{ points.length ? `共 ${points.length} 个支付月份，最高为 ${formatYuanAmount(maximum.toString())} 元。` : '当前筛选范围内暂无支付月份。' }}</p>
    <div class="plot-wrap">
      <svg viewBox="0 0 300 180" role="group" aria-labelledby="monthly-paid-title monthly-paid-desc">
        <desc id="monthly-paid-desc">月度合同实际支付趋势；完整数值位于图后的等价表格。</desc>
        <line x1="20" y1="152" x2="282" y2="152" class="axis" />
        <line x1="20" y1="32" x2="20" y2="152" class="axis" />
        <path v-if="points.length" :d="path" class="series-line" />
        <g v-for="(point, index) in points" :key="point.group ?? index">
          <circle class="point-ring" :cx="x(index)" :cy="y(point.amountCents)" r="6" />
          <circle :data-testid="`line-point-${point.group}`" class="point" :cx="x(index)" :cy="y(point.amountCents)" r="4" tabindex="0" role="button"
            :aria-label="`${label(point)}，查看明细`" @focus="active = point" @mouseenter="active = point" @mouseleave="active = null"
            @click="emit('select', point)" @keydown.enter="emit('select', point)" @keydown.space.prevent="emit('select', point)" />
          <text :x="x(index)" y="171" text-anchor="middle">{{ point.group }}</text>
        </g>
      </svg>
      <p v-if="active" class="tooltip" role="tooltip">{{ label(active) }}</p>
    </div>
    <table><caption>月度合同实际支付等价表格</caption><thead><tr><th>月份</th><th>实际支付（元）</th></tr></thead>
      <tbody><tr v-for="(point, index) in points" :key="point.group ?? index"><td>{{ point.group }}</td><td>{{ formatYuanAmount(point.amountCents) }}</td></tr></tbody></table>
  </section>
</template>

<style scoped>
.viz-root { --surface-1: #fcfcfb; --text-primary: #0b0b0b; --text-secondary: #52514e; --grid: #e1e0d9; --axis: #c3c2b7; --series-1: #2a78d6; color: var(--text-primary); background: var(--surface-1); }
.chart-card { position: relative; display: grid; gap: .75rem; padding: 1rem; border: 1px solid var(--platform-line); border-radius: .5rem; }
h2, p { margin: 0; } header p, .chart-summary { color: var(--text-secondary); } .chart-summary:focus { outline: 3px solid #2a78d6; outline-offset: 2px; }
.plot-wrap { position: relative; max-width: 32rem; } svg { display: block; width: 100%; min-height: 12rem; overflow: visible; } .axis { stroke: var(--axis); stroke-width: 1; } .series-line { fill: none; stroke: var(--series-1); stroke-linecap: round; stroke-linejoin: round; stroke-width: 2; } .point-ring { fill: var(--surface-1); stroke: var(--surface-1); stroke-width: 4; } .point { fill: var(--series-1); cursor: pointer; } .point:focus { outline: none; stroke: #0b0b0b; stroke-width: 2; } text { fill: var(--text-secondary); font-size: 8px; } .tooltip { position: absolute; top: .5rem; right: .5rem; max-width: 14rem; padding: .45rem .6rem; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); background: var(--surface-1); box-shadow: 0 2px 8px rgb(0 0 0 / .14); font-weight: 700; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; } th, td { padding: .45rem; border: 1px solid var(--platform-line); text-align: left; } caption { padding-bottom: .4rem; text-align: left; font-weight: 700; }
@media (prefers-color-scheme: dark) { :global(:root:not([data-theme="light"])) .viz-root { --surface-1: #1a1a19; --text-primary: #fff; --text-secondary: #c3c2b7; --grid: #2c2c2a; --axis: #383835; --series-1: #3987e5; } }
:global(:root[data-theme="dark"]) .viz-root { --surface-1: #1a1a19; --text-primary: #fff; --text-secondary: #c3c2b7; --grid: #2c2c2a; --axis: #383835; --series-1: #3987e5; }
</style>

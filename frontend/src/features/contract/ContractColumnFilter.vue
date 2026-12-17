<script setup lang="ts">
import type { DoesFilterPassParams, IFilterParams } from 'ag-grid-community'
import { computed, ref } from 'vue'
import type { ContractGridRow } from './contractRows'

interface Selection {
  values: string[] | null
  from: string
  to: string
}

const { params } = defineProps<{ params: IFilterParams<ContractGridRow> & { dateRange?: boolean } }>()
const available = ref<string[]>([])
const query = ref('')
const selected = ref<string[] | null>(null)
const from = ref('')
const to = ref('')
const yearFilter = params.colDef.field === 'year'
const valueLabel = (value: string) => value === '' ? '（空白）' : yearFilter ? `${value} 年` : value
const visible = computed(() => available.value.filter((value) => valueLabel(value).toLowerCase().includes(query.value.trim().toLowerCase())))
const choices = computed({ get: () => selected.value ?? available.value, set: (values: string[]) => {
  selected.value = values.length === available.value.length && available.value.every((value) => values.includes(value)) ? null : values
  params.filterChangedCallback()
} })

function readValues(): void {
  const values = new Set<string>()
  params.api.forEachNode((node) => { if (node.data) values.add(String(params.getValue(node) ?? '')) })
  available.value = [...values].sort((a, b) => yearFilter ? Number(b) - Number(a) : a.localeCompare(b, 'zh-CN', { numeric: true }))
}

function setSort(sort: 'asc' | 'desc' | null): void {
  params.api.applyColumnState({ state: [{ colId: params.column.getColId(), sort }], defaultState: { sort: null } })
}

function showMatches(): void {
  selected.value = [...visible.value]
  params.filterChangedCallback()
}

function clear(): void {
  query.value = ''
  selected.value = null
  from.value = ''
  to.value = ''
  params.filterChangedCallback()
}

function isActive(): boolean {
  return selected.value !== null || !!from.value || !!to.value
}

defineExpose({
  afterGuiAttached: readValues,
  onNewRowsLoaded: readValues,
  isFilterActive: isActive,
  getModel: () => isActive() ? { values: selected.value, from: from.value, to: to.value } : null,
  setModel: (model: Selection | null) => {
    selected.value = model?.values ?? null
    from.value = model?.from ?? ''
    to.value = model?.to ?? ''
    query.value = ''
  },
  doesFilterPass: ({ node }: DoesFilterPassParams<ContractGridRow>) => {
    const value = String(params.getValue(node) ?? '')
    return (selected.value === null || selected.value.includes(value))
      && (!from.value || value >= from.value)
      && (!to.value || (value !== '' && value <= to.value))
  },
})
</script>

<template>
  <div class="contract-column-filter" :aria-label="`${params.colDef.headerName}筛选`">
    <div class="filter-actions">
      <button type="button" class="platform-button" @click="setSort('asc')">升序</button>
      <button type="button" class="platform-button" @click="setSort('desc')">降序</button>
      <button type="button" class="platform-button" @click="setSort(null)">默认顺序</button>
    </div>
    <div v-if="params.dateRange" class="filter-dates">
      <label>起始日期<input v-model="from" type="date" :max="to || undefined" @change="params.filterChangedCallback()" /></label>
      <label>结束日期<input v-model="to" type="date" :min="from || undefined" @change="params.filterChangedCallback()" /></label>
    </div>
    <input v-model="query" aria-label="搜索候选值" placeholder="搜索候选值" type="search" />
    <div class="filter-values">
      <p v-if="!visible.length">暂无匹配值。</p>
      <label v-for="value in visible" :key="value">
        <input v-model="choices" :value="value" type="checkbox" /><span>{{ valueLabel(value) }}</span>
      </label>
    </div>
    <div class="filter-actions">
      <button v-if="query" type="button" class="platform-button" @click="showMatches">仅显示匹配项</button>
      <button v-if="isActive()" type="button" class="platform-button" @click="clear">清除筛选</button>
    </div>
  </div>
</template>

<style>
.contract-column-filter { display: grid; gap: 8px; width: min(270px, 88vw); padding: 10px; }
.contract-column-filter .filter-actions, .contract-column-filter .filter-dates { display: flex; flex-wrap: wrap; gap: 4px; }
.contract-column-filter .filter-values { display: grid; align-content: start; gap: 5px; max-height: 190px; overflow: auto; }
.contract-column-filter .filter-values label { display: flex; align-items: start; gap: 6px; overflow-wrap: anywhere; }
.contract-column-filter .filter-dates label { flex: 1; display: grid; gap: 4px; min-width: 110px; }
.contract-column-filter input { min-width: 0; }
.contract-column-filter p { margin: 0; }
</style>

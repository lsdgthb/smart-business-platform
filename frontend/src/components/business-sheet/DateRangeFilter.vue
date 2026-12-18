<script setup lang="ts">
import { reactive } from 'vue'
import type { IRowNode } from 'ag-grid-community'

interface FilterParamsLike { colDef: { field?: string }; column: { getColId(): string }; onFilterChanged(): void }

// Native date-range filter: two browser date pickers (start / end), inclusive.
const props = defineProps<{ params: FilterParamsLike }>()
const field = props.params.colDef.field ?? props.params.column.getColId()
const range = reactive<{ from: string; to: string }>({ from: '', to: '' })

function isFilterActive(): boolean { return range.from !== '' || range.to !== '' }
function doesFilterPass({ node }: { node: IRowNode }): boolean {
  const value = (node.data as Record<string, string | null | undefined> | undefined)?.[field]
  if (!value) return false
  if (range.from && value < range.from) return false
  if (range.to && value > range.to) return false
  return true
}
function getModel(): { from: string; to: string } | null {
  return isFilterActive() ? { from: range.from, to: range.to } : null
}
function setModel(model: { from?: string | null; to?: string | null } | null): void {
  range.from = model?.from ?? ''
  range.to = model?.to ?? ''
}
function apply(): void { props.params.onFilterChanged() }
function reset(): void { range.from = ''; range.to = ''; apply() }

defineExpose({ isFilterActive, doesFilterPass, getModel, setModel })
</script>

<template>
  <div class="date-range-filter" role="group" :aria-label="`${field} 日期区间筛选`">
    <label>开始日期<input v-model="range.from" type="date" data-testid="date-filter-from" @change="apply" /></label>
    <label>结束日期<input v-model="range.to" type="date" data-testid="date-filter-to" @change="apply" /></label>
    <button type="button" class="platform-button" data-testid="date-filter-reset" :disabled="!isFilterActive()" @click="reset">清除</button>
  </div>
</template>

<style scoped>
.date-range-filter { display: grid; gap: 8px; padding: 4px 2px; font-size: 12px; }
.date-range-filter label { display: grid; gap: 3px; color: var(--platform-muted); }
.date-range-filter input { min-height: 30px; padding: 4px 6px; border: 1px solid var(--platform-line); border-radius: 5px; font: inherit; }
.date-range-filter button { justify-self: start; }
</style>

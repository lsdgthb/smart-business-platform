<script setup lang="ts">
import type { ICellRendererParams } from 'ag-grid-community'
import type { BudgetDetailGridRow, BudgetGridRow } from './budgetRows'

type CategoryRow = BudgetGridRow | BudgetDetailGridRow
type CategoryParams = ICellRendererParams<CategoryRow, string> & {
  level: 'primary' | 'secondary'
  canAddProject?: () => boolean
  onAddProject?: (row: CategoryRow) => void
}

defineProps<{ params: CategoryParams }>()

function addAt(row: CategoryRow | undefined): 'primary' | 'secondary' | undefined {
  if (!row) return undefined
  if ('addProjectAt' in row) return row.addProjectAt
  if ('addAt' in row) return row.addAt
  return undefined
}
</script>

<template>
  <span class="budget-category-cell">
    <span>{{ params.value }}</span>
    <button v-if="addAt(params.data) === params.level"
      type="button" data-testid="budget-add-project" :disabled="!params.canAddProject?.()"
      @click.stop="params.data && params.onAddProject?.(params.data)">＋新增项目</button>
  </span>
</template>

<style>
.business-grid .budget-category-cell { display: grid; justify-items: center; gap: 1px; max-width: 100%; line-height: 1.25; text-align: center; white-space: normal; }
.business-grid .budget-category-cell button { min-height: 0; padding: 1px 4px; border: 0; border-radius: 3px; background: #fff; color: #315f91; font-size: 10px; line-height: 1.1; cursor: pointer; }
.business-grid .budget-category-cell button:disabled { color: #8b98a8; cursor: not-allowed; }
</style>

<script setup lang="ts">
import type { ICellRendererParams } from 'ag-grid-community'
import type { BudgetDetailGridRow } from './budgetRows'

type ActionParams = ICellRendererParams<BudgetDetailGridRow> & {
  canEdit?: () => boolean
  onAddDetail?: (projectId: string) => void
  onDeleteDetail?: (row: BudgetDetailGridRow) => void
  onDeleteProject?: (row: BudgetDetailGridRow) => void
}

const props = defineProps<{ params: ActionParams }>()

function onAction(event: Event): void {
  const select = event.target as HTMLSelectElement
  const row = props.params.data
  const value = select.value
  select.value = ''
  if (!row || !value || !props.params.canEdit?.()) return
  if (value === 'add' && row.addDetail && row.sourceId) props.params.onAddDetail?.(row.sourceId)
  else if (value === 'detail' && row.detailId && row.sourceId) props.params.onDeleteDetail?.(row)
  else if (value === 'project' && row.sourceId) props.params.onDeleteProject?.(row)
}
</script>

<template>
  <span class="budget-action-cell">
    <select aria-label="行操作" data-testid="budget-row-actions" :disabled="!params.canEdit?.()" @change="onAction">
      <option value="" disabled selected hidden>操作</option>
      <option v-if="params.data?.addDetail && params.data?.sourceId" value="add">新增合同</option>
      <option v-if="params.data?.detailId" value="detail">删除合同</option>
      <option v-if="params.data?.sourceId" value="project">删除整行</option>
    </select>
  </span>
</template>

<style>
.business-grid .budget-action-cell { display: grid; align-content: center; min-height: 100%; }
.business-grid .budget-action-cell select { width: 100%; min-height: 0; padding: 2px 4px; border: 1px solid var(--platform-table-line); border-radius: 4px; background: #fff; color: #315f91; font-size: 11px; cursor: pointer; }
.business-grid .budget-action-cell select:disabled { color: #8b98a8; cursor: not-allowed; }
</style>

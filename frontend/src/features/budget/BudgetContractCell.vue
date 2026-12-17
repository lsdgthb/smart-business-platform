<script setup lang="ts">
import type { ICellRendererParams } from 'ag-grid-community'
import type { BudgetDetailGridRow } from './budgetRows'

type ContractCellParams = ICellRendererParams<BudgetDetailGridRow, string | null> & {
  canAddDetail?: () => boolean
  onAddDetail?: (projectId: string) => void
}

defineProps<{ params: ContractCellParams }>()
</script>

<template>
  <span class="budget-contract-cell">
    <button v-if="params.data?.addDetail && params.data.sourceId" type="button" data-testid="budget-add-contract"
      :disabled="!params.canAddDetail?.()" @click.stop="params.onAddDetail?.(params.data.sourceId)">＋新增合同</button>
    <span :title="params.value || ''">{{ params.value || '—' }}</span>
  </span>
</template>

<style>
.business-grid .budget-contract-cell { display: grid; gap: 1px; align-content: center; min-height: 100%; line-height: 1.15; }
.business-grid .budget-contract-cell button { justify-self: start; min-height: 0; padding: 1px 4px; border: 0; border-radius: 3px; background: #edf4ff; color: #315f91; font-size: 10px; cursor: pointer; }
.business-grid .budget-contract-cell button:disabled { color: #8b98a8; cursor: not-allowed; }
</style>

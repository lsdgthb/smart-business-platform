<script setup lang="ts">
import type { ICellRendererParams } from 'ag-grid-community'
import type { BudgetDetailGridRow } from './budgetRows'

type ContractCellParams = ICellRendererParams<BudgetDetailGridRow, string | null> & {
  canEdit?: () => boolean
  onOpen?: (row: BudgetDetailGridRow, mode: 'add' | 'rebind') => void
}

const props = defineProps<{ params: ContractCellParams }>()

function mode(row: BudgetDetailGridRow | undefined): 'add' | 'rebind' | null {
  if (!row || !row.sourceId || !props.params.canEdit?.()) return null
  return row.detailId ? 'rebind' : 'add'
}
</script>

<template>
  <span class="budget-contract-cell">
    <button v-if="mode(params.data)" type="button" class="budget-contract-pick" data-testid="budget-contract-pick"
      :title="mode(params.data) === 'rebind' ? '点击改绑合同' : '点击选择并新增合同'"
      @click.stop="params.onOpen?.(params.data!, mode(params.data)!)">
      <span class="budget-contract-value">{{ params.value || (mode(params.data) === 'rebind' ? '未选择合同' : '＋选择合同') }}</span>
      <span class="budget-contract-caret" aria-hidden="true">▾</span>
    </button>
    <span v-else :title="params.value || ''">{{ params.value || '—' }}</span>
  </span>
</template>

<style>
.business-grid .budget-contract-cell { display: block; align-content: center; min-height: 100%; }
.business-grid .budget-contract-pick { display: flex; align-items: center; gap: 4px; width: 100%; min-height: 0; padding: 2px 4px; border: 1px solid transparent; border-radius: 4px; background: #edf4ff; color: #315f91; font: inherit; text-align: left; cursor: pointer; }
.business-grid .budget-contract-pick:hover, .business-grid .budget-contract-pick:focus-visible { border-color: var(--platform-blue); background: #e1ecff; outline: none; }
.business-grid .budget-contract-pick .budget-contract-value { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.business-grid .budget-contract-pick .budget-contract-caret { color: #7189a6; font-size: 10px; }
</style>

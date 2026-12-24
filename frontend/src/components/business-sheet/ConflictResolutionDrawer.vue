<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import type { SheetConflict, SheetRow } from '@/stores/sheetDraft'
import type { SheetClipboardColumn } from './useGridClipboard'
import { formatYuanAmount } from '@/utils/money'

type DisplayField = Pick<SheetClipboardColumn<Record<string, unknown> & SheetRow>, 'field' | 'label' | 'kind'>

const props = defineProps<{ conflict: SheetConflict<SheetRow> | null; fields: readonly DisplayField[] }>()
defineEmits<{ close: [] }>()
const drawer = ref<HTMLElement>()
const closeButton = ref<HTMLButtonElement>()

watch(() => props.conflict, async (conflict) => {
  if (!conflict) return
  await nextTick()
  drawer.value?.scrollIntoView?.({ block: 'nearest' })
  closeButton.value?.focus({ preventScroll: true })
})

function valueAt(row: SheetRow | null, field: string): unknown {
  return (row as (SheetRow & Record<string, unknown>) | null)?.[field]
}

function title(row: SheetRow): string {
  const name = valueAt(row, 'projectName') ?? valueAt(row, 'name')
  const number = valueAt(row, 'contractNumber')
  return [number, name].filter((part) => typeof part === 'string' && part).join(' ') || '未保存记录'
}

function differences(local: SheetRow, server: SheetRow | null): DisplayField[] {
  return props.fields.filter((item) => !server || valueAt(local, item.field) !== valueAt(server, item.field))
}

function format(row: SheetRow, field: DisplayField): string {
  const value = valueAt(row, field.field)
  if (typeof value !== 'string' || value === '') return '—'
  return field.kind === 'money' ? `${formatYuanAmount(value)} 元` : value
}
</script>

<template>
  <aside v-if="conflict" ref="drawer" data-testid="conflict-drawer" class="drawer" role="dialog" aria-modal="false" aria-labelledby="conflict-title">
    <header><h2 id="conflict-title">保存冲突：草稿未被覆盖</h2><button ref="closeButton" type="button" @click="$emit('close')">关闭</button></header>
    <p>{{ conflict.message }}</p>
    <article v-for="comparison in conflict.comparisons" :key="comparison.local.id" class="conflict-comparison" data-testid="conflict-comparison">
      <h3>{{ title(comparison.local) }}</h3>
      <table v-if="comparison.server && (differences(comparison.local, comparison.server).length || comparison.detailDifferences?.length)">
        <thead><tr><th scope="col">字段</th><th scope="col">服务器当前值</th><th scope="col">本地草稿</th></tr></thead>
        <tbody>
          <tr v-for="field in differences(comparison.local, comparison.server)" :key="field.field">
            <th scope="row">{{ field.label }}</th><td>{{ format(comparison.server, field) }}</td><td>{{ format(comparison.local, field) }}</td>
          </tr>
          <tr v-for="field in comparison.detailDifferences" :key="field.id">
            <th scope="row">{{ field.label }}</th><td>{{ field.server }}</td><td>{{ field.local }}</td>
          </tr>
        </tbody>
      </table>
      <p v-else-if="!comparison.server">服务器上的记录当前不可用。</p>
      <p v-else>可编辑字段的当前值与草稿相同。</p>
    </article>
  </aside>
</template>

<style scoped>
.drawer { border: 2px solid #be123c; padding: 1rem; background: #fff5f6; color: #500724; }
header { display: flex; align-items: center; justify-content: space-between; gap: 1rem; } h2, h3, p { margin: 0; } p { margin-top: .5rem; }
.conflict-comparison { margin-top: .75rem; }
table { width: 100%; margin-top: .4rem; border-collapse: collapse; table-layout: fixed; background: #fff; }
th, td { padding: .4rem; border: 1px solid var(--platform-table-line); text-align: left; overflow-wrap: anywhere; }
button { border: 1px solid #9f1239; border-radius: .2rem; padding: .35rem .6rem; background: #fff; color: #500724; font: inherit; cursor: pointer; }
button:focus-visible { outline: 3px solid var(--platform-ink); outline-offset: 2px; }
</style>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

import type { ContractOption } from '@/api/generated/types.gen'
import { searchBudgetContractOptions } from './budgetApi'

defineProps<{ editable: boolean; budgetYear: number }>()
const emit = defineEmits<{ close: []; select: [option: ContractOption] }>()

const card = ref<HTMLElement>()
const search = ref('')
const options = ref<ContractOption[]>([])
const loading = ref(false)
const error = ref('')
const hasSearched = ref(false)
const nextCursor = ref<string | null>(null)
let debounceTimer: ReturnType<typeof setTimeout> | undefined
let request: AbortController | undefined
let searchSequence = 0

onMounted(() => nextTick(() => card.value?.querySelector<HTMLInputElement>('input')?.focus()))
onBeforeUnmount(() => {
  if (debounceTimer) clearTimeout(debounceTimer)
  request?.abort()
})

watch(search, () => {
  if (debounceTimer) clearTimeout(debounceTimer)
  debounceTimer = setTimeout(() => void runSearch(false), 250)
})

async function runSearch(append: boolean): Promise<void> {
  request?.abort()
  const controller = new AbortController()
  request = controller
  const sequence = ++searchSequence
  loading.value = true
  error.value = ''
  if (!append) {
    options.value = []
    nextCursor.value = null
  }
  try {
    const page = await searchBudgetContractOptions({
      search: search.value.trim(), limit: 50,
      ...(append && nextCursor.value ? { cursor: nextCursor.value } : {}),
      signal: controller.signal,
    })
    if (controller.signal.aborted || sequence !== searchSequence) return
    options.value = append ? [...options.value, ...page.items] : page.items
    nextCursor.value = page.page.hasNext ? page.page.nextCursor : null
    hasSearched.value = true
  } catch {
    if (!controller.signal.aborted && sequence === searchSequence) {
      hasSearched.value = true
      error.value = '合同候选暂时无法读取，请稍后重试。'
    }
  } finally {
    if (!controller.signal.aborted && sequence === searchSequence) loading.value = false
  }
}

function keepFocus(event: KeyboardEvent): void {
  if (event.key !== 'Tab' || !card.value) return
  const elements = [...card.value.querySelectorAll<HTMLElement>('input:not(:disabled), button:not(:disabled)')]
  const edge = event.shiftKey ? elements[0] : elements.at(-1)
  if (document.activeElement !== edge) return
  event.preventDefault()
  ;(event.shiftKey ? elements.at(-1) : elements[0])?.focus()
}
</script>

<template>
  <section class="contract-picker" role="dialog" aria-modal="true" aria-labelledby="budget-contract-picker-title"
    @keydown.esc.stop.prevent="emit('close')" @keydown.tab="keepFocus">
    <div ref="card" class="contract-picker-card">
      <header>
        <div>
          <h2 id="budget-contract-picker-title">关联合同</h2>
          <p>可搜索并关联任意归属年度、且在您数据权限范围内的合同。</p>
        </div>
        <button type="button" class="platform-button" aria-label="关闭合同选择" @click="emit('close')">关闭</button>
      </header>
      <label class="contract-picker-search">按合同编号或名称搜索
        <input v-model="search" type="search" :disabled="!editable" placeholder="输入合同编号或名称" />
      </label>
      <p v-if="loading" role="status">正在查找合同。</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="hasSearched && !loading && !options.length" role="status">没有找到可关联的合同。</p>
      <ul v-if="options.length" class="contract-picker-results" aria-label="合同候选">
        <li v-for="option in options" :key="option.id">
          <button type="button" data-testid="budget-contract-option" :disabled="!editable" @click="emit('select', option)">
            <strong>{{ option.contractNumber }}</strong>
            <span>{{ option.name }}</span>
            <small>{{ option.year }} 年</small>
          </button>
        </li>
      </ul>
      <button v-if="nextCursor" type="button" class="platform-button contract-picker-more" :disabled="loading || !editable" @click="runSearch(true)">加载更多</button>
    </div>
  </section>
</template>

<style scoped>
.contract-picker { position: fixed; inset: 0; z-index: 20; display: grid; place-items: center; padding: 16px; background: rgb(23 32 51 / 42%); }
.contract-picker-card { display: grid; gap: 12px; width: min(100%, 620px); max-height: 88dvh; overflow: auto; padding: 20px; border: 1px solid var(--platform-line); border-radius: 8px; background: #fff; box-shadow: 0 14px 34px rgb(23 32 51 / 20%); }
header { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
h2, p, ul { margin: 0; }
h2 { font-size: 17px; }
header p { margin-top: 5px; color: var(--platform-muted); font-size: 12px; }
.contract-picker-search { display: grid; gap: 5px; font-size: 13px; }
.contract-picker-search input { min-height: 36px; padding: 6px 9px; border: 1px solid var(--platform-line); border-radius: 5px; font: inherit; }
.contract-picker-results { display: grid; gap: 6px; padding: 0; list-style: none; }
.contract-picker-results button { display: grid; grid-template-columns: minmax(120px, .7fr) minmax(180px, 1fr) auto; gap: 10px; align-items: center; width: 100%; padding: 9px 10px; border: 1px solid var(--platform-line); border-radius: 5px; background: #fff; color: var(--platform-ink); text-align: left; cursor: pointer; }
.contract-picker-results button:hover, .contract-picker-results button:focus-visible { border-color: var(--platform-blue); background: #f4f8ff; }
.contract-picker-results small { color: var(--platform-muted); }
.contract-picker-more { justify-self: center; }
[role="alert"] { color: #a12a27; }
@media (max-width: 560px) { .contract-picker-results button { grid-template-columns: 1fr; gap: 3px; } }
</style>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

import type { ContractOption } from '@/api/generated/types.gen'
import { searchBudgetContractOptions } from './budgetApi'

const props = defineProps<{ mode: 'add' | 'rebind'; editable: boolean; renew?: boolean; current?: { contractNumber: string; name: string } | null }>()
const emit = defineEmits<{ close: []; confirm: [option: ContractOption]; 'request-edit': [] }>()

const card = ref<HTMLElement>()
const list = ref<HTMLElement>()
const search = ref('')
const options = ref<ContractOption[]>([])
const selected = ref<ContractOption | null>(null)
const activeIndex = ref(0)
const loading = ref(false)
const searching = ref(false)
const error = ref('')
const loaded = ref(false)
const nextCursor = ref<string | null>(null)
let debounceTimer: ReturnType<typeof setTimeout> | undefined
let request: AbortController | undefined
let sequence = 0

const title = computed(() => props.mode === 'add' ? '新增合同' : '改绑合同')
const pickedNumber = computed(() => selected.value?.contractNumber ?? props.current?.contractNumber ?? '')
const pickedName = computed(() => selected.value ? (selected.value.name || '未填写合同名称') : (props.current?.name ?? ''))
const statusText = computed(() => {
  if (!loaded.value || loading.value || searching.value) return ''
  if (error.value || !options.value.length) return ''
  return `已加载 ${options.value.length} 条${nextCursor.value ? '，向下滚动加载更多' : '，已全部加载'}`
})

onMounted(() => { nextTick(() => card.value?.querySelector<HTMLInputElement>('input[type="search"]')?.focus()); void runSearch(false) })
onBeforeUnmount(() => { if (debounceTimer) clearTimeout(debounceTimer); request?.abort() })
watch(search, () => { if (debounceTimer) clearTimeout(debounceTimer); debounceTimer = setTimeout(() => void runSearch(false), 160) })

async function runSearch(append: boolean): Promise<void> {
  request?.abort()
  const controller = new AbortController()
  request = controller
  const current = ++sequence
  // append（滚动加载）时禁用列表交互；重新搜索时保留旧结果与高度，避免输入抖动
  if (append) loading.value = true
  else searching.value = true
  error.value = ''
  if (append) {
    if (!nextCursor.value) { searching.value = false; return }
  } else {
    selected.value = null
  }
  try {
    const page = await searchBudgetContractOptions({
      search: search.value.trim(), limit: 50,
      ...(append && nextCursor.value ? { cursor: nextCursor.value } : {}),
      signal: controller.signal,
    })
    if (controller.signal.aborted || current !== sequence) return
    options.value = append ? [...options.value, ...page.items] : page.items
    nextCursor.value = page.page.hasNext ? page.page.nextCursor : null
    if (!append) activeIndex.value = 0
    loaded.value = true
  } catch {
    if (!controller.signal.aborted && current === sequence) {
      if (append) loading.value = false
      else { options.value = []; nextCursor.value = null }
      loaded.value = true
      error.value = '合同候选暂时无法读取，请稍后重试。'
    }
  } finally {
    if (!controller.signal.aborted && current === sequence) { loading.value = false; searching.value = false }
  }
}

function highlight(text: string): Array<{ text: string; hit: boolean }> {
  const term = search.value.trim()
  if (!term) return [{ text, hit: false }]
  const safe = term.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  return text.split(new RegExp(`(${safe})`, 'gi')).filter((part) => part !== '').map((part) => ({ text: part, hit: part.toLowerCase() === term.toLowerCase() }))
}

function moveActive(delta: number): void {
  if (!options.value.length) return
  activeIndex.value = Math.min(options.value.length - 1, Math.max(0, activeIndex.value + delta))
  nextTick(() => list.value?.querySelectorAll<HTMLButtonElement>('[data-testid="contract-select-option"]')[activeIndex.value]?.scrollIntoView?.({ block: 'nearest' }))
}

function onSearchKeydown(event: KeyboardEvent): void {
  if (event.key === 'ArrowDown') { event.preventDefault(); moveActive(1) }
  else if (event.key === 'ArrowUp') { event.preventDefault(); moveActive(-1) }
  else if (event.key === 'Enter') {
    event.preventDefault()
    const option = options.value[activeIndex.value]
    if (option) pick(option)
  }
}

function onListScroll(): void {
  const el = list.value
  if (!el || loading.value || !nextCursor.value || !props.editable) return
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 48) void runSearch(true)
}

function pick(option: ContractOption): void {
  const index = options.value.indexOf(option)
  if (index >= 0) activeIndex.value = index
  selected.value = option
}
function confirm(): void { if (selected.value && props.editable) emit('confirm', selected.value) }
</script>

<template>
  <section class="contract-select-dialog" role="dialog" aria-modal="true" aria-labelledby="contract-select-title"
    @keydown.esc.stop.prevent="emit('close')">
    <div ref="card" class="contract-select-card">
      <header>
        <div>
          <h2 id="contract-select-title">{{ title }}</h2>
          <p>输入合同编号或名称搜索并选择；选择后合同名称自动带出。可用 ↑ / ↓ 浏览、回车选中。</p>
        </div>
        <button type="button" class="platform-button" aria-label="关闭" @click="emit('close')">关闭</button>
      </header>

      <div class="contract-select-fields">
        <label>合同编号<input :value="pickedNumber" readonly data-testid="contract-selected-number" placeholder="尚未选择" /></label>
        <label>合同名称<input :value="pickedName" readonly data-testid="contract-selected-name" placeholder="选择后自动带出" /></label>
      </div>

      <label class="contract-select-search">搜索合同
        <input v-model="search" type="search" :disabled="!editable" placeholder="输入合同编号或名称，留空浏览全部"
          role="combobox" aria-expanded="true" aria-controls="contract-select-list" @keydown="onSearchKeydown" />
      </label>
      <div class="contract-select-status" role="status" aria-live="polite">
        <span v-if="error" class="is-error" role="alert">{{ error }}</span>
        <span v-else-if="searching || loading">正在查找合同…</span>
        <span v-else>{{ statusText }}</span>
      </div>
      <p v-if="loaded && !searching && !loading && !options.length && !error" role="status">没有匹配的合同，请调整关键词或先在合同填报中新增。</p>
      <ul v-if="options.length" id="contract-select-list" ref="list" class="contract-select-results"
        role="listbox" aria-label="合同候选" :class="{ 'is-refreshing': searching }" @scroll.passive="onListScroll">
        <li v-for="(option, index) in options" :key="option.id">
          <button type="button" class="contract-select-option" data-testid="contract-select-option"
            :class="{ picked: selected?.id === option.id, active: index === activeIndex }" :disabled="!editable"
            :aria-selected="selected?.id === option.id" @click="pick(option)">
            <strong><span v-for="(part, i) in highlight(option.contractNumber)" :key="i" :class="{ hit: part.hit }">{{ part.text }}</span></strong>
            <span><span v-for="(part, i) in highlight(option.name || '未填写合同名称')" :key="i" :class="{ hit: part.hit }">{{ part.text }}</span></span>
            <small>{{ option.year }} 年</small>
          </button>
        </li>
      </ul>
      <button v-if="nextCursor && !loading" type="button" class="platform-button contract-select-more" :disabled="!editable"
        @click="runSearch(true)">加载更多</button>

      <p v-if="renew" role="status" class="contract-select-renew">编辑授权已到期，请先续期。</p>
      <div class="contract-select-actions">
        <button type="button" class="platform-button" @click="emit('close')">取消</button>
        <button v-if="renew" type="button" data-testid="contract-renew" class="platform-button" @click="emit('request-edit')">续期编辑</button>
        <button type="button" data-testid="contract-confirm" class="platform-button primary" :disabled="!selected || !editable" @click="confirm">
          {{ mode === 'add' ? '添加合同' : '确认改绑' }}
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.contract-select-dialog { position: fixed; inset: 0; z-index: 20; display: grid; place-items: center; padding: 16px; background: rgb(23 32 51 / 42%); }
.contract-select-card { display: grid; gap: 12px; width: min(100%, 640px); max-height: 88dvh; overflow: auto; padding: 20px; border: 1px solid var(--platform-line); border-radius: 8px; background: #fff; box-shadow: 0 14px 34px rgb(23 32 51 / 20%); }
header, h2, p, ul { margin: 0; }
header { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
h2 { font-size: 17px; }
header p { margin-top: 5px; color: var(--platform-muted); font-size: 12px; }
.contract-select-fields { display: grid; grid-template-columns: 1fr 1.6fr; gap: 10px; }
.contract-select-fields label, .contract-select-search { display: grid; gap: 5px; font-size: 13px; }
.contract-select-fields input { min-height: 34px; padding: 6px 9px; border: 1px solid var(--platform-line); border-radius: 5px; font: inherit; background: #f4f6fa; color: var(--platform-ink); }
.contract-select-search input { min-height: 36px; padding: 6px 9px; border: 1px solid var(--platform-line); border-radius: 5px; font: inherit; }
.contract-select-status { min-height: 18px; font-size: 12px; color: var(--platform-muted); }
.contract-select-status .is-error { color: #a12a27; }
.contract-select-results { display: grid; gap: 6px; padding: 0; list-style: none; min-height: 248px; max-height: 46dvh; overflow: auto; transition: opacity .12s ease; }
.contract-select-results.is-refreshing { opacity: .55; }
.contract-select-option { display: grid; grid-template-columns: minmax(120px, .7fr) minmax(160px, 1fr) auto; gap: 10px; align-items: center; width: 100%; padding: 9px 10px; border: 1px solid var(--platform-line); border-radius: 5px; background: #fff; color: var(--platform-ink); text-align: left; cursor: pointer; }
.contract-select-option:hover, .contract-select-option.active { border-color: var(--platform-blue); background: #f4f8ff; }
.contract-select-option.picked { box-shadow: inset 0 0 0 1px var(--platform-blue); background: #e8f1ff; }
.contract-select-option span { color: var(--platform-muted); }
.contract-select-option small { color: var(--platform-muted); }
.contract-select-option :deep(.hit) { background: #ffe9a8; color: inherit; border-radius: 2px; }
.contract-select-more { justify-self: center; }
.contract-select-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.contract-select-renew { color: #a12a27; font-size: 12px; }
[role="alert"] { color: #a12a27; }
@media (max-width: 620px) { .contract-select-fields { grid-template-columns: 1fr; } .contract-select-option { grid-template-columns: 1fr; gap: 3px; } }
</style>

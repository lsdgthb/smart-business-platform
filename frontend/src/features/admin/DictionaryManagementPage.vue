<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'

import { useToast } from '@/app/toast'
import { useAuthStore } from '@/stores/auth'

interface DictionaryItem {
  typeCode: string
  code: string
  labelRaw: string
  parentCode: string | null
  effectiveFromYear: number
  effectiveToYear: number | null
  active: boolean
  sortOrder: number
  version: string
}

const props = withDefaults(defineProps<{ type?: string }>(), { type: 'BUDGET_CATEGORY' })
const auth = useAuthStore()
const toast = useToast()
const items = ref<DictionaryItem[]>([])
const submitting = ref(false)
const pendingWriteRetry = ref<{ content: string; key: string } | null>(null)
const newLabel = ref('')
const newYear = ref('')
const canManage = computed(() => auth.currentUser?.permissions.includes('DICTIONARY_MANAGE') ?? false)
const fixedDirectory = computed(() => props.type === 'BUDGET_CATEGORY')
const typeTitle = computed(() => fixedDirectory.value ? '预算固定分类目录' : '业务选项管理')

async function loadItems() {
  const response = await fetch(`/api/v1/admin/dictionaries/${props.type}/items`, { credentials: 'same-origin' })
  if (!response.ok) {
    throw new Error('字典项暂时无法读取。')
  }
  items.value = (await response.json()) as DictionaryItem[]
}

async function write(path: string, method: 'POST' | 'PUT', body: object): Promise<Response> {
  const idempotencyKey = writeRetryKey(path, method, body)
  const csrfResponse = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  if (!csrfResponse.ok) {
    throw new Error('无法建立安全请求。')
  }
  const csrf = (await csrfResponse.json()) as { token: string; headerName: string }
  try {
    return await fetch(path, {
      method,
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey, [csrf.headerName]: csrf.token },
      body: JSON.stringify(body),
    })
  } finally {
    csrf.token = ''
  }
}

function writeRetryKey(path: string, method: 'POST' | 'PUT', body: object): string {
  const content = JSON.stringify({ path, method, body })
  if (pendingWriteRetry.value?.content !== content) {
    pendingWriteRetry.value = {
      content,
      key: globalThis.crypto?.randomUUID?.() ?? `dictionary-${Date.now()}-${Math.random().toString(36).slice(2)}`,
    }
  }
  return pendingWriteRetry.value.key
}

function clearWriteRetry() {
  pendingWriteRetry.value = null
}

function replace(updated: DictionaryItem) {
  const index = items.value.findIndex((item) => item.code === updated.code)
  if (index >= 0) {
    items.value.splice(index, 1, updated)
  } else {
    items.value = [...items.value, updated]
  }
}

async function deactivate(item: DictionaryItem) {
  if (submitting.value || !item.active) return
  submitting.value = true
  try {
    const response = await write(
      `/api/v1/admin/dictionaries/${props.type}/items/${item.code}/deactivate`, 'POST', { version: item.version },
    )
    clearWriteRetry()
    if (!response.ok) {
      toast.error('停用字典项未完成，请刷新后重试。')
      return
    }
    replace((await response.json()) as DictionaryItem)
    toast.success('已停用该字典项。')
  } catch (reason) {
    toast.error(reason instanceof Error ? reason.message : '停用字典项未完成。')
  } finally {
    submitting.value = false
  }
}

async function updateLabel(item: DictionaryItem) {
  if (submitting.value || !item.labelRaw.trim()) return
  submitting.value = true
  try {
    const response = await write(
      `/api/v1/admin/dictionaries/${props.type}/items/${item.code}/label`, 'PUT',
      { labelRaw: item.labelRaw, version: item.version },
    )
    clearWriteRetry()
    if (!response.ok) {
      toast.error('更新标签未完成，请刷新后重试。')
      return
    }
    replace((await response.json()) as DictionaryItem)
    toast.success('已更新名称。')
  } catch (reason) {
    toast.error(reason instanceof Error ? reason.message : '更新标签未完成。')
  } finally {
    submitting.value = false
  }
}

async function createItem() {
  if (submitting.value || fixedDirectory.value || !newLabel.value.trim() || !/^\d{4}$/.test(newYear.value)) {
    toast.error('请填写业务名称和四位生效年度。')
    return
  }
  submitting.value = true
  try {
    const response = await write(`/api/v1/admin/dictionaries/${props.type}/items`, 'POST', {
      code: `CUSTOM_${(globalThis.crypto?.randomUUID?.() ?? `${Date.now()}`).replaceAll('-', '').toUpperCase().slice(0, 48)}`,
      labelRaw: newLabel.value,
      effectiveFromYear: Number(newYear.value),
      sortOrder: items.value.length + 1,
    })
    clearWriteRetry()
    if (!response.ok) {
      toast.error('新增字典项未完成。')
      return
    }
    replace((await response.json()) as DictionaryItem)
    newLabel.value = ''
    newYear.value = ''
    toast.success('已新增字典项。')
  } catch (reason) {
    toast.error(reason instanceof Error ? reason.message : '新增字典项未完成。')
  } finally {
    submitting.value = false
  }
}

function parentLabel(item: DictionaryItem): string {
  if (!item.parentCode) return '—'
  return items.value.find((candidate) => candidate.code === item.parentCode)?.labelRaw ?? '上级分类'
}

function loadForType() {
  if (!canManage.value) return
  void loadItems().catch((reason: unknown) => {
    toast.error(reason instanceof Error ? reason.message : '字典项暂时无法读取。')
  })
}

onMounted(loadForType)
watch(() => props.type, loadForType)
</script>

<template>
  <main v-if="canManage" data-testid="dictionary-management" class="management-page" aria-labelledby="dictionary-management-title">
    <header>
      <p class="eyebrow">管理</p>
      <h1 id="dictionary-management-title">{{ typeTitle }}</h1>
      <p v-if="fixedDirectory">该目录由系统统一维护，所有用户只能查看和选择。</p>
      <p v-else>维护业务页面中可选择的名称；停用后不会影响历史记录显示。</p>
    </header>

    <p data-testid="history-note" class="history-note">{{ fixedDirectory ? '系统固定，不能修改。' : '停用项不能用于新建记录，但历史记录会继续显示其原始名称。' }}</p>

    <form v-if="!fixedDirectory" class="new-item" @submit.prevent="createItem">
      <label>业务名称<input v-model="newLabel" maxlength="255" /></label>
      <label>生效年度<input v-model="newYear" inputmode="numeric" maxlength="4" /></label>
      <button type="submit" :disabled="submitting">新增业务选项</button>
    </form>

    <div class="data-table-wrap">
      <table class="data-table">
        <thead><tr><th class="col-grow">业务名称</th><th>上级分类</th><th>有效年度</th><th>状态</th><th v-if="!fixedDirectory">操作</th></tr></thead>
        <tbody>
          <tr v-for="item in items" :key="item.code" :data-testid="`item-${item.code}`">
            <td class="col-grow"><span v-if="fixedDirectory">{{ item.labelRaw }}</span><input v-else v-model="item.labelRaw" :disabled="submitting" :aria-label="`${item.labelRaw} 名称`" /></td>
            <td>{{ parentLabel(item) }}</td>
            <td>{{ item.effectiveFromYear }}–{{ item.effectiveToYear ?? '长期' }}</td>
            <td><span class="status-chip" :class="item.active ? '' : 'status-off'">{{ item.active ? '启用' : '已停用' }}</span></td>
            <td v-if="!fixedDirectory" class="row-actions">
              <button type="button" class="link-button" :disabled="submitting" @click="updateLabel(item)">保存名称</button>
              <button
                v-if="item.active"
                type="button"
                class="link-button danger"
                :data-testid="`deactivate-${item.code}`"
                :disabled="submitting"
                @click="deactivate(item)"
              >停用</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </main>
</template>

<style scoped>
.management-page { display: grid; gap: 24px; width: 100%; padding: 24px 28px 40px; color: var(--platform-ink); }
header p, h1 { margin: 0; }
header { display: grid; gap: 0.5rem; }
header h1 { font-size: 24px; font-weight: 700; }
header p { color: var(--platform-muted); font-size: 14px; }
.eyebrow { color: var(--platform-blue); font-size: 13px; font-weight: 700; }
.history-note { margin: 0; border-left: 0.25rem solid var(--platform-blue); padding: 0.75rem 1rem; background: #eef3ff; border-radius: 0 var(--platform-radius-sm) var(--platform-radius-sm) 0; }
.new-item { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)) auto; align-items: end; gap: 12px; }
label { display: grid; gap: 6px; font-weight: 600; font-size: 13px; }
input { min-width: 0; min-height: 36px; padding: 6px 10px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); font: inherit; }
.new-item > button { border: 0; border-radius: var(--platform-radius-sm); padding: 0.55rem 0.9rem; background: var(--platform-blue); color: #fff; font: inherit; font-weight: 600; cursor: pointer; }
.new-item > button:disabled { cursor: wait; opacity: 0.7; }
.data-table td input { min-height: 32px; padding: 5px 8px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); font: inherit; width: 100%; }
.data-table td input:disabled { background: #f8fafc; color: var(--platform-muted); }
.status-chip.status-off { background: #f2f4f8; color: var(--platform-muted); }
.error { margin: 0; color: var(--platform-danger); }
@media (max-width: 760px) { .new-item { grid-template-columns: 1fr; } }
</style>

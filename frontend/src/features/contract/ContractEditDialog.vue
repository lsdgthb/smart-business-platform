<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { formatYuanAmount, parseToCents } from '@/utils/money'
import type { ContractEditField, OwnershipChoice } from './contractRows'

const props = defineProps<{
  field?: ContractEditField
  initialValue?: unknown
  years: readonly number[]
  editable: boolean
  renew: boolean
  choices?: Record<string, string>
  optionsLoading?: boolean
  optionsError?: string
  ownershipOptions?: readonly OwnershipChoice[]
  ownershipRequired?: boolean
}>()
const emit = defineEmits<{
  close: []
  create: [year: number, number: string, name: string, ownershipKey: string, firstClause: string]
  apply: [value: string | number | null]
  requestEdit: []
  dirty: [value: boolean]
}>()

const initial = props.initialValue == null ? '' : props.field?.kind === 'money'
  ? formatYuanAmount(String(props.initialValue)) : String(props.initialValue)
const value = ref(initial)
const year = ref(props.years[0] ?? 0)
const number = ref('')
const name = ref('')
const ownership = ref(props.ownershipOptions?.length === 1 ? props.ownershipOptions[0]!.key : '')
const firstClause = ref('')
const error = ref('')
const card = ref<HTMLElement>()
const title = computed(() => props.field?.label ?? '新增合同')
const department = computed(() => props.field?.kind === 'department')
const isLongText = computed(() => props.field?.kind === 'multiline')
const list = computed(() => props.field?.choices ?? props.choices ?? {})
const blocked = computed(() => !props.editable || props.optionsLoading || !!props.optionsError)
watch([number, name, firstClause, value], () => emit('dirty', !!number.value || !!name.value || !!firstClause.value || value.value !== initial))

onMounted(() => card.value?.querySelector<HTMLElement>('input:not(:disabled), select:not(:disabled), textarea:not(:disabled), button')?.focus())

function keepFocus(event: KeyboardEvent): void {
  if (event.key !== 'Tab' || !card.value) return
  const items = [...card.value.querySelectorAll<HTMLElement>('input:not(:disabled), select:not(:disabled), textarea:not(:disabled), button:not(:disabled)')]
  const edge = event.shiftKey ? items[0] : items.at(-1)
  if (document.activeElement !== edge) return
  event.preventDefault()
  const next = event.shiftKey ? items.at(-1) : items[0]
  next?.focus()
}

function submit(): void {
  if (blocked.value) return
  error.value = ''
  if (!props.field) {
    if (!number.value.trim() || !name.value.trim()) {
      error.value = '请填写合同编号和合同名称。'
      return
    }
    if (props.ownershipRequired && !props.ownershipOptions?.some((item) => item.key === ownership.value)) {
      error.value = '请选择合同的数据归属。'
      return
    }
    emit('create', year.value, number.value.trim(), name.value.trim(), ownership.value, firstClause.value)
    return
  }
  if (props.field.field === 'name' && !value.value.trim()) {
    error.value = '请填写合同名称。'
    return
  }
  if (!value.value.trim()) {
    emit('apply', null)
    return
  }
  if (props.field.kind === 'money') {
    try {
      const input = value.value.trim()
      const cents = parseToCents(/^\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?$/.test(input) ? input.replaceAll(',', '') : input, 'yuan')
      if (cents > 9_223_372_036_854_775_807n) throw new Error()
      emit('apply', cents.toString())
    } catch {
      error.value = '请输入有效的非负金额，最多保留两位小数。'
    }
    return
  }
  if (props.field.kind === 'count') {
    const count = Number(value.value)
    if (!Number.isInteger(count) || count < 0 || count > 2_147_483_647) {
      error.value = '请输入有效的非负整数。'
      return
    }
    emit('apply', count)
    return
  }
  emit('apply', value.value)
}
</script>

<template>
  <section data-testid="contract-edit-dialog" class="contract-dialog" role="dialog" aria-modal="true" aria-labelledby="contract-edit-title"
    @keydown.esc.stop.prevent="$emit('close')" @keydown.tab="keepFocus">
    <form ref="card" class="contract-dialog-card" @submit.prevent="submit">
      <h2 id="contract-edit-title">{{ title }}</h2>
      <template v-if="!field">
        <label>合同年度<select v-model.number="year" :disabled="blocked" required>
          <option v-for="option in years" :key="option" :value="option">{{ option }} 年</option>
        </select></label>
        <label>合同编号<input v-model="number" :disabled="blocked" maxlength="255" required /></label>
        <label>合同名称<input v-model="name" :disabled="blocked" maxlength="255" required /></label>
        <label v-if="ownershipRequired">数据归属
          <select v-model="ownership" :disabled="blocked" required>
            <option value="" disabled>请选择授权范围内的归属</option>
            <option v-for="option in ownershipOptions" :key="option.key" :value="option.key">{{ option.label }}</option>
          </select>
        </label>
        <label>首条支付条款<textarea v-model="firstClause" :disabled="blocked" rows="3" /></label>
      </template>
      <template v-else-if="department">
        <label>
          <span class="visually-hidden">{{ title }}</span>
          <select v-model="value" :disabled="blocked">
            <option value="">请选择</option>
            <option v-if="value && !list[value]" :value="value">保留历史部门关联</option>
            <option v-for="(label, id) in list" :key="id" :value="id">{{ label }}</option>
          </select>
        </label>
      </template>
      <p v-else-if="isLongText && !editable" class="contract-full-text">{{ value || '暂无内容。' }}</p>
      <label v-else-if="field.kind === 'select'">
        <span class="visually-hidden">{{ title }}</span>
        <select v-model="value" :disabled="blocked">
          <option value="">请选择</option>
          <option v-if="value && !list[value]" :value="value">保留当前选项</option>
          <option v-for="(label, code) in list" :key="code" :value="code">{{ label }}</option>
        </select>
      </label>
      <label v-else>
        <span class="visually-hidden">{{ title }}</span>
        <textarea v-if="isLongText" v-model="value" :disabled="blocked" rows="8" />
        <input v-else v-model="value" :disabled="blocked"
          :type="field.kind === 'date' ? 'date' : 'text'"
          :inputmode="field.kind === 'money' ? 'decimal' : field.kind === 'count' ? 'numeric' : undefined"
          :maxlength="field.kind === 'text' ? 255 : undefined" />
      </label>
      <p v-if="optionsLoading" role="status">正在读取选项。</p>
      <p v-if="optionsError || error" role="alert">{{ optionsError || error }}</p>
      <p v-if="renew" role="status">编辑授权已到期，当前输入已保留。</p>
      <div class="contract-dialog-actions">
        <button type="button" class="platform-button" @click="$emit('close')">{{ !editable && !renew ? '关闭' : '取消' }}</button>
        <button v-if="renew" type="button" class="platform-button primary" @click="$emit('requestEdit')">续期编辑</button>
        <button v-if="editable || renew" type="submit" class="platform-button primary" :disabled="blocked">{{ field ? '确定' : '添加到整表' }}</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.contract-dialog { position: fixed; inset: 0; z-index: 9; display: grid; place-items: center; background: rgb(23 32 51 / 42%); padding: 16px; }
.contract-dialog-card { display: grid; gap: 12px; width: min(100%, 540px); max-height: 90vh; overflow: auto; padding: 20px; border: 1px solid var(--platform-line); border-radius: 10px; background: #fff; box-shadow: 0 14px 34px rgb(23 32 51 / 20%); }
h2, p { margin: 0; }
h2 { font-size: 17px; }
label { display: grid; gap: 5px; }
input, select, textarea { width: 100%; min-height: 34px; padding: 6px; border: 1px solid var(--platform-line); border-radius: 5px; color: var(--platform-ink); font: inherit; }
textarea { resize: vertical; }
[role="alert"] { color: #a12a27; }
.contract-full-text { overflow-wrap: anywhere; white-space: pre-wrap; }
.contract-dialog-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.visually-hidden { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
</style>

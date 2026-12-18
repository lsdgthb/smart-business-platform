<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'

export interface BudgetOwnershipOption {
  key: string
  field: 'departmentId' | 'businessGroupId' | 'ownerId'
  id: string
  label: string
}

const props = withDefaults(defineProps<{
  expenseLabel: string
  primaryLabel: string
  secondaryLabel: string | null
  capital: boolean
  editable: boolean
  renew?: boolean
  ownershipOptions: readonly BudgetOwnershipOption[]
  ownershipRequired: boolean
}>(), { renew: false })

const emit = defineEmits<{
  close: []
  requestEdit: []
  create: [value: {
    projectName: string
    businessGroupName: string | null
    ownerName: string | null
    ownershipKey: string
    projectStartDate: string | null
    expectedAcceptanceDate: string | null
  }]
}>()

const card = ref<HTMLFormElement>()
const projectName = ref('')
const businessGroupName = ref('')
const ownerName = ref('')
const ownershipKey = ref(props.ownershipOptions.length === 1 ? props.ownershipOptions[0]!.key : '')
function toDateInputValue(date: Date): string {
  const year = date.getFullYear()
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

const defaultStartDate = new Date()
const defaultAcceptanceDate = new Date(defaultStartDate)
defaultAcceptanceDate.setDate(defaultAcceptanceDate.getDate() + 7)
const projectStartDate = ref(toDateInputValue(defaultStartDate))
const expectedAcceptanceDate = ref(toDateInputValue(defaultAcceptanceDate))
const error = ref('')
const categoryPath = computed(() => [props.expenseLabel, props.primaryLabel, props.secondaryLabel].filter(Boolean).join(' / '))

onMounted(() => nextTick(() => card.value?.querySelector<HTMLElement>('input:not(:disabled), select:not(:disabled), button')?.focus()))

function keepFocus(event: KeyboardEvent): void {
  if (event.key !== 'Tab' || !card.value) return
  const items = [...card.value.querySelectorAll<HTMLElement>('input:not(:disabled), select:not(:disabled), button:not(:disabled)')]
  const edge = event.shiftKey ? items[0] : items.at(-1)
  if (document.activeElement !== edge) return
  event.preventDefault()
  ;(event.shiftKey ? items.at(-1) : items[0])?.focus()
}

function submit(): void {
  if (!props.editable) return
  error.value = ''
  if (!projectName.value.trim()) {
    error.value = '请填写项目名称。'
    return
  }
  if (props.ownershipRequired && !props.ownershipOptions.some((item) => item.key === ownershipKey.value)) {
    error.value = '请选择项目的数据归属。'
    return
  }
  if (props.capital && (!projectStartDate.value || !expectedAcceptanceDate.value)) {
    error.value = '资本项目须填写项目开始时间和预计验收时间。'
    return
  }
  emit('create', {
    projectName: projectName.value.trim(),
    businessGroupName: businessGroupName.value || null,
    ownerName: ownerName.value.trim() || null,
    ownershipKey: ownershipKey.value,
    projectStartDate: projectStartDate.value || null,
    expectedAcceptanceDate: expectedAcceptanceDate.value || null,
  })
}
</script>

<template>
  <section class="budget-dialog" role="dialog" aria-modal="true" aria-labelledby="budget-project-create-title"
    @keydown.esc.stop.prevent="emit('close')" @keydown.tab="keepFocus">
    <form ref="card" class="budget-dialog-card" @submit.prevent="submit">
      <header>
        <h2 id="budget-project-create-title">新增预算项目</h2>
        <p>项目将归入固定分类：<strong>{{ categoryPath }}</strong></p>
      </header>
      <label>项目名称
        <input v-model="projectName" data-testid="budget-project-name" maxlength="255" :disabled="!editable" required />
      </label>
      <div class="budget-dialog-fields">
        <label>组别
          <select v-model="businessGroupName" data-testid="budget-project-group" :disabled="!editable">
            <option value="">请选择组别</option>
            <option v-for="group in ['数字租赁组', 'AI应用组', '数据组', '应用运维组', 'pmo组', '保障组']" :key="group" :value="group">{{ group }}</option>
          </select>
        </label>
        <label>负责人
          <input v-model="ownerName" data-testid="budget-project-owner" maxlength="160" :disabled="!editable" />
        </label>
      </div>
      <label v-if="ownershipRequired">数据归属
        <select v-model="ownershipKey" data-testid="budget-project-ownership" :disabled="!editable" required>
          <option value="" disabled>请选择授权范围内的归属</option>
          <option v-for="option in ownershipOptions" :key="option.key" :value="option.key">{{ option.label }}</option>
        </select>
      </label>
      <div class="budget-dialog-dates">
        <label>项目开始时间
          <input v-model="projectStartDate" data-testid="budget-project-start" type="date" :disabled="!editable" :required="capital" />
        </label>
        <label>预计验收时间
          <input v-model="expectedAcceptanceDate" data-testid="budget-project-acceptance" type="date" :disabled="!editable" :required="capital" />
        </label>
      </div>
      <p v-if="capital" class="budget-dialog-help">资本项目的两项日期为必填字段。</p>
      <p v-if="renew" role="status">编辑授权已到期，当前输入已保留。</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <div class="budget-dialog-actions">
        <button type="button" class="platform-button" @click="emit('close')">取消</button>
        <button v-if="renew" type="button" data-testid="budget-project-renew" class="platform-button primary" @click="emit('requestEdit')">续期编辑</button>
        <button type="submit" class="platform-button primary" :disabled="!editable">添加到整表</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.budget-dialog { position: fixed; inset: 0; z-index: 20; display: grid; place-items: center; padding: 16px; background: rgb(23 32 51 / 42%); }
.budget-dialog-card { display: grid; gap: 13px; width: min(100%, 560px); max-height: 90dvh; overflow: auto; padding: 20px; border: 1px solid var(--platform-line); border-radius: 8px; background: #fff; box-shadow: 0 14px 34px rgb(23 32 51 / 20%); }
header, h2, p { margin: 0; }
header { display: grid; gap: 6px; }
h2 { font-size: 17px; }
header p, .budget-dialog-help { color: var(--platform-muted); font-size: 12px; }
label { display: grid; gap: 5px; font-size: 13px; }
input, select { width: 100%; min-height: 34px; padding: 6px 8px; border: 1px solid var(--platform-line); border-radius: 5px; color: var(--platform-ink); font: inherit; }
.budget-dialog-dates { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.budget-dialog-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
[role="alert"] { color: #a12a27; }
.budget-dialog-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
@media (max-width: 560px) { .budget-dialog-dates, .budget-dialog-fields { grid-template-columns: 1fr; } }
</style>

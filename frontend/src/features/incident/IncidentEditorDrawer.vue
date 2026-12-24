<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { formatCents, parseToCents } from '@/utils/money'
import type { OwnershipChoice } from '@/app/dataScopeOwnership'
import type { DictionaryOption, IncidentBudgetProjectSummary, IncidentContractSummary, IncidentInput } from './incidentApi'

const props = defineProps<{
  open: boolean
  model: IncidentInput
  statusOptions: DictionaryOption[]
  typeOptions: DictionaryOption[]
  severityOptions: DictionaryOption[]
  contractOptions: IncidentContractSummary[]
  budgetProjectOptions: IncidentBudgetProjectSummary[]
  ownershipOptions: readonly OwnershipChoice[]
  ownershipRequired: boolean
  saving: boolean
  error: string
}>()

const emit = defineEmits<{
  close: []
  save: [value: IncidentInput]
}>()

const draft = ref<IncidentInput>(copy(props.model))
const moneyError = ref('')
const ownershipError = ref('')
const ownershipKey = ref(currentOwnershipKey(props.model))

watch(() => props.model, (model) => {
  draft.value = copy(model)
  moneyError.value = ''
  ownershipError.value = ''
  ownershipKey.value = currentOwnershipKey(model)
}, { deep: true })

const editingExisting = computed(() => 'id' in draft.value)

const estimatedImpactYuan = computed({
  get: () => draft.value.estimatedImpactCents == null ? '' : formatCents(BigInt(draft.value.estimatedImpactCents), 'yuan'),
  set: (value: string) => {
    if (value.trim() === '') {
      draft.value.estimatedImpactCents = null
      moneyError.value = ''
      return
    }
    try {
      draft.value.estimatedImpactCents = parseToCents(value.trim(), 'yuan').toString()
      moneyError.value = ''
    } catch (reason) {
      moneyError.value = reason instanceof Error ? reason.message : '预计影响金额无效。'
    }
  },
})

function copy(model: IncidentInput): IncidentInput {
  return {
    ...model,
    contractIds: [...model.contractIds],
    budgetProjectIds: [...model.budgetProjectIds],
  }
}

function toggle(ids: string[], id: string, selected: boolean): string[] {
  return selected ? [...new Set([...ids, id])] : ids.filter((value) => value !== id)
}

function currentOwnershipKey(model: IncidentInput): string {
  const selected = props.ownershipOptions.find((option) => model[option.field] === option.id)
  return selected?.key ?? (props.ownershipOptions.length === 1 ? props.ownershipOptions[0]!.key : '')
}

function applyOwnership(): boolean {
  if (editingExisting.value || !props.ownershipRequired) return true
  const selected = props.ownershipOptions.find((option) => option.key === ownershipKey.value)
  if (!selected) {
    ownershipError.value = '请选择异常事项的数据归属。'
    return false
  }
  draft.value.departmentId = null
  draft.value.businessGroupId = null
  draft.value.ownerId = null
  draft.value[selected.field] = selected.id
  ownershipError.value = ''
  return true
}

function submit(): void {
  if (props.saving || moneyError.value || !applyOwnership()) return
  emit('save', copy(draft.value))
}
</script>

<template>
  <aside v-if="open" class="drawer" aria-label="经营异常编辑抽屉" data-testid="incident-editor">
    <header class="drawer-header">
      <div><p class="eyebrow">经营异常</p><h2>{{ editingExisting ? '编辑异常事项' : '新建异常事项' }}</h2></div>
      <button type="button" :disabled="saving" @click="emit('close')">关闭</button>
    </header>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="moneyError" class="error" role="alert">{{ moneyError }}</p>
    <p v-if="ownershipError" class="error" role="alert">{{ ownershipError }}</p>
    <form @submit.prevent="submit">
      <label>标题<input v-model="draft.title" data-testid="incident-title" required maxlength="255"></label>
      <label>发生日期<input v-model="draft.occurredOn" type="date" required></label>
      <label>类型
        <select v-model="draft.typeCode" required><option v-for="option in typeOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select>
      </label>
      <label>严重度
        <select v-model="draft.severityCode" required><option v-for="option in severityOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select>
      </label>
      <label>状态
        <select v-model="draft.statusCode" data-testid="incident-status" required><option v-for="option in statusOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select>
      </label>
      <label>解决日期<input v-model="draft.resolvedAt" type="date"></label>
      <label>异常描述<textarea v-model="draft.description" required /></label>
      <label>影响说明<textarea v-model="draft.impactDescription" /></label>
      <label>预计影响金额（元）<input v-model="estimatedImpactYuan" inputmode="decimal"></label>
      <label>责任人<input v-model="draft.responsiblePerson" maxlength="255"></label>
      <label>责任部门<input v-model="draft.responsibleDepartment" maxlength="255"></label>
      <label>已采取措施<textarea v-model="draft.measuresTaken" /></label>
      <label>后续跟进<textarea v-model="draft.followUp" /></label>
      <label>处理结果<textarea v-model="draft.resolution" /></label>
      <label v-if="!editingExisting && ownershipRequired && ownershipOptions.length > 1">数据归属
        <select v-model="ownershipKey" data-testid="incident-ownership" required>
          <option value="" disabled>请选择授权范围内的归属</option>
          <option v-for="option in ownershipOptions" :key="option.key" :value="option.key">{{ option.label }}</option>
        </select>
      </label>
      <fieldset><legend>关联合同</legend>
        <label v-for="contract in contractOptions" :key="contract.id" class="choice"><input :checked="draft.contractIds.includes(contract.id)" type="checkbox" @change="draft.contractIds = toggle(draft.contractIds, contract.id, ($event.target as HTMLInputElement).checked)">{{ contract.contractNumber }} · {{ contract.name }}</label>
        <p v-if="!contractOptions.length">当前范围没有可关联合同。</p>
      </fieldset>
      <fieldset><legend>关联预算项目</legend>
        <label v-for="project in budgetProjectOptions" :key="project.id" class="choice"><input :checked="draft.budgetProjectIds.includes(project.id)" type="checkbox" @change="draft.budgetProjectIds = toggle(draft.budgetProjectIds, project.id, ($event.target as HTMLInputElement).checked)">{{ project.projectName }}</label>
        <p v-if="!budgetProjectOptions.length">当前范围没有可关联预算项目。</p>
      </fieldset>
      <button type="submit" data-testid="incident-save" :disabled="saving || Boolean(moneyError)">{{ saving ? '正在保存…' : '保存' }}</button>
    </form>
  </aside>
</template>

<style scoped>
.drawer { position: fixed; z-index: 10; top: 0; right: 0; width: min(42rem, 100vw); height: 100vh; overflow: auto; box-sizing: border-box; padding: 1.25rem; background: #fff; box-shadow: -8px 0 24px rgb(15 23 42 / 18%); color: var(--platform-ink); }
.drawer-header { display: flex; justify-content: space-between; gap: 1rem; align-items: start; }
.drawer-header h2, .drawer-header p { margin: 0; }
.eyebrow { color: var(--platform-blue); font-size: .875rem; font-weight: 700; }
form { display: grid; gap: .75rem; margin-top: 1rem; }
label, fieldset { display: grid; gap: .35rem; font-weight: 700; }
input, select, textarea { box-sizing: border-box; width: 100%; border: 1px solid var(--platform-muted); border-radius: var(--platform-radius-sm); padding: .5rem; background: #fff; color: var(--platform-ink); font: inherit; }
textarea { min-height: 4.5rem; resize: vertical; }
.choice { display: flex; align-items: center; font-weight: 400; }
.choice input { width: auto; }
.error { border-left: 4px solid var(--platform-danger); padding-left: .65rem; color: #8f1d15; font-weight: 700; }
button { border: 0; border-radius: .35rem; padding: .55rem .75rem; background: var(--platform-blue); color: #fff; font: inherit; font-weight: 700; cursor: pointer; }
button:disabled { cursor: not-allowed; opacity: .65; }
</style>

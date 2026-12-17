<script setup lang="ts">
import { formatYuanAmount } from '@/utils/money'
import type { BusinessIncident, DictionaryOption, IncidentBudgetProjectSummary, IncidentContractSummary } from './incidentApi'
import { incidentSeverityLabel, incidentStatusLabel, incidentTypeLabel } from './incidentViewModel'

defineProps<{
  incident: BusinessIncident
  statusOptions: DictionaryOption[]
  typeOptions: DictionaryOption[]
  severityOptions: DictionaryOption[]
}>()

defineEmits<{
  close: []
  openContract: [contract: IncidentContractSummary]
  openBudgetProject: [project: IncidentBudgetProjectSummary]
}>()

function money(cents: string | null): string {
  return cents == null ? '未填写' : `${formatYuanAmount(cents)} 元`
}

function text(value: string | null): string {
  return value?.trim() || '未填写'
}
</script>

<template>
  <aside class="drawer" aria-labelledby="incident-detail-title" data-testid="incident-detail">
    <header class="drawer-header">
      <div><p class="eyebrow">经营异常</p><h2 id="incident-detail-title">{{ incident.title }}</h2></div>
      <button type="button" class="platform-button" @click="$emit('close')">关闭</button>
    </header>
    <dl class="summary">
      <div><dt>发生日期</dt><dd>{{ incident.occurredOn }}</dd></div>
      <div><dt>状态</dt><dd>{{ incidentStatusLabel(statusOptions, incident.statusCode) }}</dd></div>
      <div><dt>类型</dt><dd>{{ incidentTypeLabel(typeOptions, incident.typeCode) }}</dd></div>
      <div><dt>严重度</dt><dd>{{ incidentSeverityLabel(severityOptions, incident.severityCode) }}</dd></div>
      <div><dt>预计影响</dt><dd>{{ money(incident.estimatedImpactCents) }}</dd></div>
      <div><dt>解决日期</dt><dd>{{ incident.resolvedAt ?? '未填写' }}</dd></div>
    </dl>
    <section><h3>异常描述</h3><p>{{ incident.description }}</p></section>
    <section><h3>影响说明</h3><p>{{ text(incident.impactDescription) }}</p></section>
    <section><h3>责任归属</h3><p>{{ text(incident.responsibleDepartment) }} · {{ text(incident.responsiblePerson) }}</p></section>
    <section><h3>已采取措施</h3><p>{{ text(incident.measuresTaken) }}</p></section>
    <section><h3>后续跟进</h3><p>{{ text(incident.followUp) }}</p></section>
    <section><h3>处理结果</h3><p>{{ text(incident.resolution) }}</p></section>
    <section><h3>关联合同</h3><p v-if="!incident.contracts.length">无</p><ul v-else><li v-for="item in incident.contracts" :key="item.id"><button type="button" class="source-link" data-testid="incident-contract-source" @click="$emit('openContract', item)">{{ item.contractNumber }} · {{ item.name }}</button></li></ul></section>
    <section><h3>关联预算项目</h3><p v-if="!incident.budgetProjects.length">无</p><ul v-else><li v-for="item in incident.budgetProjects" :key="item.id"><button type="button" class="source-link" data-testid="incident-budget-source" @click="$emit('openBudgetProject', item)">{{ item.projectName }}</button></li></ul></section>
  </aside>
</template>

<style scoped>
.drawer { position: fixed; z-index: 20; inset: 0 0 0 auto; width: min(42rem, 100vw); overflow: auto; padding: 20px; background: #fff; box-shadow: -8px 0 24px rgb(15 23 42 / 18%); }
.drawer-header { display: flex; justify-content: space-between; gap: 16px; align-items: start; }
.drawer-header h2, .drawer-header p { margin: 0; }
.eyebrow { color: var(--platform-blue); font-weight: 700; }
.summary { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 1px; margin: 16px 0; background: var(--platform-line); border: 1px solid var(--platform-line); }
.summary div { padding: 10px 12px; background: #fff; }
dt { color: var(--platform-muted); font-size: 12px; }
dd { margin: 4px 0 0; font-weight: 700; }
section { padding-block: 10px; border-top: 1px solid var(--platform-line); }
h3, p, ul { margin-block: 0; }
h3 { margin-bottom: 5px; font-size: 13px; }
ul { padding-left: 20px; }
.source-link { border: 0; padding: 0; background: transparent; color: var(--platform-blue); font: inherit; text-decoration: underline; cursor: pointer; }
@media (max-width: 520px) { .summary { grid-template-columns: 1fr; } }
</style>

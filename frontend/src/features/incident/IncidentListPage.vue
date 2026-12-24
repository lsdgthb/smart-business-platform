<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

import { useEditGrant } from '@/app/useEditGrant'
import { ownershipChoices } from '@/app/dataScopeOwnership'
import { useAuthStore } from '@/stores/auth'
import { formatYuanAmount } from '@/utils/money'
import IncidentDetailDrawer from './IncidentDetailDrawer.vue'
import IncidentEditorDrawer from './IncidentEditorDrawer.vue'
import {
  IncidentApiProblemError, listIncidentBudgetProjectOptions, listIncidentContractOptions,
  listIncidentDictionary, listIncidentYears, queryIncidents, queryIncidentWarnings,
  saveIncident, toIncidentInput, type BusinessIncident, type DictionaryOption, type FiscalYear,
  type IncidentBudgetProjectSummary, type IncidentContractSummary, type IncidentInput,
  type IncidentWarning, type IncidentWarningPage,
} from './incidentApi'
import { fiscalYearStatusLabel, incidentSeverityLabel, incidentStatusLabel, incidentTypeLabel } from './incidentViewModel'

const PAGE_SIZE = 20
const emit = defineEmits<{ (event: 'request-edit'): void }>()
const auth = useAuthStore()
const { hasActiveGrant } = useEditGrant()
const years = ref<FiscalYear[]>([])
const selectedYear = ref(2026)
const section = ref<'manual' | 'warnings'>('manual')
const incidents = ref<BusinessIncident[]>([])
const incidentPage = ref(1)
const incidentTotal = ref(0)
const incidentHasNext = ref(false)
const warnings = ref<IncidentWarning[]>([])
const warningPage = ref(1)
const warningTotal = ref(0)
const warningHasNext = ref(false)
const warningState = ref<IncidentWarningPage['checkState']>('NO_RULE_RESULTS')
const statusFilter = ref('')
const typeFilter = ref('')
const severityFilter = ref('')
const statusOptions = ref<DictionaryOption[]>([])
const typeOptions = ref<DictionaryOption[]>([])
const severityOptions = ref<DictionaryOption[]>([])
const contractOptions = ref<IncidentContractSummary[]>([])
const budgetProjectOptions = ref<IncidentBudgetProjectSummary[]>([])
const incidentLoading = ref(false)
const warningLoading = ref(false)
const candidateLoading = ref(false)
const saving = ref(false)
const incidentError = ref('')
const warningError = ref('')
const dictionaryError = ref('')
const drawerError = ref('')
const drawerOpen = ref(false)
const editing = ref<IncidentInput | null>(null)
const viewing = ref<BusinessIncident | null>(null)
const createEditor = ref<{ retry: { content: string; key: string } | null } | null>(null)

const canView = computed(() => auth.currentUser?.permissions.includes('INCIDENT_VIEW') ?? false)
const canEdit = computed(() => auth.currentUser?.permissions.includes('INCIDENT_EDIT') ?? false)
const selectedYearStatus = computed(() => years.value.find((year) => year.year === selectedYear.value)?.status)
const editable = computed(() => canEdit.value && selectedYearStatus.value === 'OPEN')
const createScopes = computed(() => ownershipChoices(auth.currentUser?.dataScope))
const needsCreateScope = computed(() => auth.currentUser?.dataScope.kind !== 'ALL')

function filters(): { statusCode?: string; typeCode?: string; severityCode?: string } {
  return {
    ...(statusFilter.value ? { statusCode: statusFilter.value } : {}),
    ...(typeFilter.value ? { typeCode: typeFilter.value } : {}),
    ...(severityFilter.value ? { severityCode: severityFilter.value } : {}),
  }
}

function positivePage(value: string | null): number {
  const parsed = Number(value)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : 1
}

function readUrlState(): void {
  const params = new URLSearchParams(window.location.search)
  const year = Number(params.get('year'))
  if (Number.isInteger(year) && year >= 1000 && year <= 9999) selectedYear.value = year
  section.value = params.get('section') === 'warnings' ? 'warnings' : 'manual'
  statusFilter.value = params.get('status') ?? ''
  typeFilter.value = params.get('type') ?? ''
  severityFilter.value = params.get('severity') ?? ''
  incidentPage.value = positivePage(params.get('incidentPage'))
  warningPage.value = positivePage(params.get('warningPage'))
}

function writeUrlState(): void {
  const params = new URLSearchParams({ year: String(selectedYear.value), section: section.value })
  if (statusFilter.value) params.set('status', statusFilter.value)
  if (typeFilter.value) params.set('type', typeFilter.value)
  if (severityFilter.value) params.set('severity', severityFilter.value)
  if (incidentPage.value > 1) params.set('incidentPage', String(incidentPage.value))
  if (warningPage.value > 1) params.set('warningPage', String(warningPage.value))
  window.history.replaceState({}, '', `/incidents?${params.toString()}`)
}

async function loadIncidents(): Promise<void> {
  if (!canView.value) return
  incidentLoading.value = true
  incidentError.value = ''
  try {
    const result = await queryIncidents(selectedYear.value, filters(), incidentPage.value, PAGE_SIZE)
    incidents.value = result.items
    incidentPage.value = result.page
    incidentTotal.value = result.total
    incidentHasNext.value = result.hasNext
  } catch (reason) {
    incidentError.value = reason instanceof Error ? reason.message : '异常事项暂时无法读取。'
    incidents.value = []
    incidentTotal.value = 0
    incidentHasNext.value = false
  } finally { incidentLoading.value = false }
}

async function loadWarnings(): Promise<void> {
  if (!canView.value) return
  warningLoading.value = true
  warningError.value = ''
  try {
    const result = await queryIncidentWarnings(selectedYear.value, warningPage.value, PAGE_SIZE)
    warnings.value = result.items
    warningPage.value = result.page
    warningTotal.value = result.total
    warningHasNext.value = result.hasNext
    warningState.value = result.checkState
  } catch {
    warningError.value = '预警检查暂时失败，请稍后重试。'
    warnings.value = []
    warningTotal.value = 0
    warningHasNext.value = false
  } finally { warningLoading.value = false }
}

async function loadDictionaries(): Promise<void> {
  dictionaryError.value = ''
  try {
    statusOptions.value = await listIncidentDictionary('INCIDENT_STATUS', selectedYear.value)
    typeOptions.value = await listIncidentDictionary('INCIDENT_TYPE', selectedYear.value)
    severityOptions.value = await listIncidentDictionary('INCIDENT_SEVERITY', selectedYear.value)
  } catch { dictionaryError.value = '异常类型、状态或严重度暂时无法读取，历史记录仍可查看。' }
}

async function loadInitial(): Promise<void> {
  if (!canView.value) return
  try {
    years.value = await listIncidentYears()
    if (!years.value.some((year) => year.year === selectedYear.value) && years.value.length) selectedYear.value = years.value[0]!.year
  } catch {
    incidentError.value = '年度列表暂时无法读取。'
    return
  }
  await loadIncidents()
  await loadWarnings()
  await loadDictionaries()
  writeUrlState()
}

async function changeYear(event: Event): Promise<void> {
  selectedYear.value = Number((event.target as HTMLSelectElement).value)
  statusFilter.value = ''; typeFilter.value = ''; severityFilter.value = ''
  incidentPage.value = 1; warningPage.value = 1
  writeUrlState()
  await loadIncidents(); await loadWarnings(); await loadDictionaries()
}

function selectSection(value: 'manual' | 'warnings'): void { section.value = value; writeUrlState() }
function applyFilters(): void { incidentPage.value = 1; writeUrlState(); void loadIncidents() }
async function changeIncidentPage(next: number): Promise<void> {
  if (next < 1 || incidentLoading.value) return
  incidentPage.value = next; writeUrlState(); await loadIncidents()
}
async function changeWarningPage(next: number): Promise<void> {
  if (next < 1 || warningLoading.value) return
  warningPage.value = next; writeUrlState(); await loadWarnings()
}

function openDetail(incident: BusinessIncident): void { viewing.value = incident }

async function openEditor(incident?: BusinessIncident): Promise<void> {
  if (!editable.value) return
  if (!incident && needsCreateScope.value && !createScopes.value.length) {
    incidentError.value = '当前账号没有可用于新建异常事项的数据归属。'
    return
  }
  viewing.value = null; drawerError.value = ''
  createEditor.value = incident ? null : { retry: null }
  editing.value = incident ? toIncidentInput(incident) : emptyIncident()
  drawerOpen.value = true; candidateLoading.value = true
  try {
    const [contracts, projects] = await Promise.all([
      listIncidentContractOptions(selectedYear.value), listIncidentBudgetProjectOptions(selectedYear.value),
    ])
    contractOptions.value = contracts; budgetProjectOptions.value = projects
  } catch (reason) {
    drawerError.value = reason instanceof Error ? reason.message : '关联候选暂时无法读取。'
  } finally { candidateLoading.value = false }
}

function emptyIncident(): IncidentInput {
  const item: IncidentInput = {
    year: selectedYear.value, title: '', occurredOn: new Date().toISOString().slice(0, 10),
    typeCode: typeOptions.value[0]?.code ?? 'OPERATIONAL', severityCode: severityOptions.value[0]?.code ?? 'LOW',
    statusCode: (statusOptions.value.find((option) => option.code === 'PENDING')?.code ?? 'PENDING') as IncidentInput['statusCode'],
    description: '', impactDescription: null, estimatedImpactCents: null, responsiblePerson: null,
    responsibleDepartment: null, measuresTaken: null, followUp: null, resolution: null, resolvedAt: null,
    active: true, departmentId: null, businessGroupId: null, ownerId: null, contractIds: [], budgetProjectIds: [],
  }
  const ownership = createScopes.value.length === 1 ? createScopes.value[0] : null
  if (ownership) item[ownership.field] = ownership.id
  return item
}

async function save(item: IncidentInput): Promise<void> {
  if (saving.value || !editable.value) return
  if (!hasActiveGrant()) {
    drawerError.value = '编辑授权已失效，请重新启用编辑后再次保存。已填写内容仍保留在当前页面。'
    emit('request-edit')
    return
  }
  const creating = !('id' in item)
  const request = creating ? normalizeCreate(item) : item
  const key = creating ? createRetryKey(request) : idempotencyKey()
  saving.value = true; drawerError.value = ''
  try {
    const saved = await saveIncident(request, key)
    const index = incidents.value.findIndex((incident) => incident.id === saved.id)
    if (index >= 0) incidents.value.splice(index, 1, saved)
    else { incidents.value.unshift(saved); incidentTotal.value += 1 }
    closeEditor()
  } catch (reason) {
    if (creating && reason instanceof IncidentApiProblemError && createEditor.value) createEditor.value.retry = null
    if (reason instanceof IncidentApiProblemError && reason.problem.code === 'EDIT_GRANT_REQUIRED') {
      drawerError.value = '编辑授权已失效，请重新启用编辑后再次保存。已填写内容仍保留在当前页面。'
      emit('request-edit')
    } else {
      drawerError.value = reason instanceof Error ? reason.message : '异常事项保存未完成。'
    }
  } finally { saving.value = false }
}

function closeEditor(): void { drawerOpen.value = false; editing.value = null; createEditor.value = null }
function normalizeCreate(item: IncidentInput): IncidentInput {
  if ('id' in item) return item
  const nullableText = (value: string | null): string | null => value?.trim() || null
  return { ...item, title: item.title.trim(), description: item.description.trim(),
    impactDescription: nullableText(item.impactDescription), responsiblePerson: nullableText(item.responsiblePerson),
    responsibleDepartment: nullableText(item.responsibleDepartment), measuresTaken: nullableText(item.measuresTaken),
    followUp: nullableText(item.followUp), resolution: nullableText(item.resolution),
    contractIds: [...item.contractIds].sort(), budgetProjectIds: [...item.budgetProjectIds].sort() }
}
function createRetryKey(item: IncidentInput): string {
  const editor = createEditor.value
  if (!editor) throw new Error('创建编辑器状态无效。')
  const content = JSON.stringify(item)
  if (editor.retry?.content !== content) editor.retry = { content, key: idempotencyKey() }
  return editor.retry.key
}
function idempotencyKey(): string { return globalThis.crypto?.randomUUID?.() ?? `incident-${Date.now()}-${Math.random().toString(36).slice(2)}` }
function displayImpact(cents: string | null): string { return cents == null ? '—' : `${formatYuanAmount(cents)} 元` }
function displayWarningMoney(cents: string): string { return `${formatYuanAmount(cents)} 元` }
function incidentReturnLocation(): string { return `${window.location.pathname}${window.location.search}` }
function navigateToSource(path: string, params: URLSearchParams): void {
  window.history.pushState({}, '', `${path}?${params.toString()}`)
  window.dispatchEvent(new PopStateEvent('popstate'))
}
function goBudget(warning: IncidentWarning): void {
  const params = new URLSearchParams({ year: String(selectedYear.value), projectId: warning.budgetProjectId,
    from: 'incidents', returnTo: incidentReturnLocation() })
  navigateToSource('/budget', params)
}
function goContract(contract: IncidentContractSummary): void {
  navigateToSource('/contract', new URLSearchParams({ contractId: contract.id, from: 'incidents', returnTo: incidentReturnLocation() }))
}
function goBudgetProject(project: IncidentBudgetProjectSummary): void {
  navigateToSource('/budget', new URLSearchParams({ year: String(selectedYear.value), projectId: project.id,
    from: 'incidents', returnTo: incidentReturnLocation() }))
}
function onPopState(): void {
  if (window.location.pathname !== '/incidents') return
  readUrlState(); void loadIncidents(); void loadWarnings()
}

onMounted(() => { readUrlState(); window.addEventListener('popstate', onPopState); void loadInitial() })
onBeforeUnmount(() => window.removeEventListener('popstate', onPopState))
</script>

<template>
  <main v-if="canView" class="incident-page" data-testid="incident-list" aria-labelledby="incident-list-title">
    <header class="page-header">
      <div><p class="eyebrow">经营风险</p><h1 id="incident-list-title">经营异常与预警</h1><p>人工登记异常持续跟进，自动预警从现有经营数据实时检查。</p></div>
      <button v-if="editable" type="button" class="platform-button primary" data-testid="incident-create" @click="openEditor()">新建异常</button>
    </header>
    <nav class="section-tabs" aria-label="异常事项分区">
      <button type="button" data-testid="incident-section-manual" :aria-current="section === 'manual' ? 'page' : undefined" @click="selectSection('manual')">人工异常 <span>{{ incidentTotal }}</span></button>
      <button type="button" data-testid="incident-section-warnings" :aria-current="section === 'warnings' ? 'page' : undefined" @click="selectSection('warnings')">自动预警 <span>{{ warningTotal }}</span></button>
    </nav>

    <section v-if="section === 'manual'" aria-labelledby="manual-incidents-title" class="ledger-section">
      <div class="section-heading"><div><h2 id="manual-incidents-title">人工登记异常</h2><p data-testid="incident-total">共 {{ incidentTotal }} 条</p></div></div>
      <div class="filters" aria-label="人工异常筛选">
        <label>年度<select :value="selectedYear" :disabled="incidentLoading || saving" @change="changeYear"><option v-for="year in years" :key="year.year" :value="year.year">{{ year.year }}年 · {{ fiscalYearStatusLabel(year.status) }}</option></select></label>
        <label>状态<select v-model="statusFilter" data-testid="incident-status-filter" @change="applyFilters"><option value="">全部</option><option v-for="option in statusOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select></label>
        <label>类型<select v-model="typeFilter" @change="applyFilters"><option value="">全部</option><option v-for="option in typeOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select></label>
        <label>严重度<select v-model="severityFilter" @change="applyFilters"><option value="">全部</option><option v-for="option in severityOptions" :key="option.code" :value="option.code">{{ option.labelRaw }}</option></select></label>
      </div>
      <p v-if="!editable" data-testid="incident-read-only" class="message" role="status">当前用户只能只读查看经营异常事项。</p>
      <p v-if="dictionaryError" class="message warning" role="status">{{ dictionaryError }}</p>
      <p v-if="incidentError" class="message error" role="alert">{{ incidentError }}</p>
      <p v-if="incidentLoading" data-testid="incident-loading" class="message" aria-live="polite">正在读取异常事项。</p>
      <p v-if="!incidentLoading && !incidentError && !incidents.length" data-testid="incident-empty" class="empty">当前筛选下暂无人工登记异常。</p>
      <div v-if="incidents.length" class="table-wrap">
        <table><thead><tr><th>发生日期</th><th>标题</th><th>状态</th><th>类型</th><th>严重度</th><th>预计影响</th><th>操作</th></tr></thead>
          <tbody><tr v-for="incident in incidents" :key="incident.id">
            <td>{{ incident.occurredOn }}</td><td>{{ incident.title }}</td><td><span class="status-chip">{{ incidentStatusLabel(statusOptions, incident.statusCode) }}</span></td>
            <td>{{ incidentTypeLabel(typeOptions, incident.typeCode) }}</td><td>{{ incidentSeverityLabel(severityOptions, incident.severityCode) }}</td>
            <td data-testid="incident-impact">{{ displayImpact(incident.estimatedImpactCents) }}</td>
            <td class="actions"><button type="button" class="link-button" data-testid="incident-view" @click="openDetail(incident)">查看详情</button><button v-if="editable" type="button" class="link-button" data-testid="incident-edit" @click="openEditor(incident)">编辑</button></td>
          </tr></tbody></table>
      </div>
      <nav v-if="incidentTotal > PAGE_SIZE" class="pagination" aria-label="人工异常分页"><button type="button" class="platform-button" :disabled="incidentPage <= 1" @click="changeIncidentPage(incidentPage - 1)">上一页</button><span>第 {{ incidentPage }} 页</span><button type="button" class="platform-button" :disabled="!incidentHasNext" @click="changeIncidentPage(incidentPage + 1)">下一页</button></nav>
    </section>

    <section v-else aria-labelledby="automatic-warnings-title" class="ledger-section">
      <div class="section-heading"><div><h2 id="automatic-warnings-title">自动规则预警</h2><p data-testid="warning-total">共 {{ warningTotal }} 条</p></div><label>年度<select :value="selectedYear" :disabled="warningLoading" @change="changeYear"><option v-for="year in years" :key="year.year" :value="year.year">{{ year.year }}年 · {{ fiscalYearStatusLabel(year.status) }}</option></select></label></div>
      <p class="rule-note">当前仅检查已有业务依据的“季度计划合计与年度预计不一致”。</p>
      <p v-if="warningError" class="message error" role="alert">{{ warningError }}</p>
      <p v-else-if="warningLoading" class="message" role="status">正在检查自动预警。</p>
      <div v-else-if="warningState === 'NO_RULE_RESULTS'" class="empty"><h3>没有可检查的预算数据</h3><p>当前年度和权限范围内没有有效预算项目。</p></div>
      <div v-else-if="warningState === 'NO_WARNINGS'" class="empty"><h3>未发现自动预警</h3><p>检查已完成，现有预算项目均未触发该规则。</p></div>
      <div v-else class="warning-list">
        <article v-for="warning in warnings" :key="warning.budgetProjectId" class="warning-card">
          <div><p class="warning-kind">预算计划</p><h3>{{ warning.projectName }}</h3><p>季度计划与年度预计不一致</p></div>
          <dl><div><dt>年度预计</dt><dd>{{ displayWarningMoney(warning.annualExpectedExpenditureCents) }}</dd></div><div><dt>季度合计</dt><dd>{{ displayWarningMoney(warning.quarterPlanTotalCents) }}</dd></div><div><dt>差额</dt><dd>{{ displayWarningMoney(warning.differenceCents) }}</dd></div></dl>
          <button type="button" class="platform-button" data-testid="warning-source" @click="goBudget(warning)">查看预算项目</button>
        </article>
      </div>
      <nav v-if="warningTotal > PAGE_SIZE" class="pagination" aria-label="自动预警分页"><button type="button" class="platform-button" :disabled="warningPage <= 1" @click="changeWarningPage(warningPage - 1)">上一页</button><span>第 {{ warningPage }} 页</span><button type="button" class="platform-button" :disabled="!warningHasNext" @click="changeWarningPage(warningPage + 1)">下一页</button></nav>
    </section>
    <p v-if="candidateLoading" class="message">正在读取可关联资源。</p>
    <IncidentDetailDrawer v-if="viewing" :incident="viewing" :status-options="statusOptions" :type-options="typeOptions" :severity-options="severityOptions" @close="viewing = null" @open-contract="goContract" @open-budget-project="goBudgetProject" />
    <IncidentEditorDrawer v-if="editing" :open="drawerOpen" :model="editing" :status-options="statusOptions" :type-options="typeOptions" :severity-options="severityOptions" :contract-options="contractOptions" :budget-project-options="budgetProjectOptions" :ownership-options="createScopes" :ownership-required="needsCreateScope" :saving="saving" :error="drawerError" @close="closeEditor" @save="save" />
  </main>
</template>

<style scoped>
.incident-page { display: grid; gap: 12px; min-width: 0; padding: 17px 19px; color: var(--platform-ink); }
.page-header, .section-heading { display: flex; justify-content: space-between; gap: 16px; align-items: start; }
.page-header h1, .page-header p, .section-heading h2, .section-heading p { margin: 0; }.page-header h1 { font-size: 20px; }
.page-header > div > p:last-child { margin-top: 4px; color: var(--platform-muted); }.eyebrow { color: var(--platform-blue); font-size: 12px; font-weight: 700; }
.section-tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--platform-line); }.section-tabs button { padding: 8px 12px; border: 0; border-bottom: 2px solid transparent; background: transparent; color: var(--platform-muted); cursor: pointer; }
.section-tabs button[aria-current='page'] { border-bottom-color: var(--platform-blue); color: var(--platform-blue); font-weight: 700; }.section-tabs span { display: inline-block; min-width: 20px; margin-left: 4px; padding: 1px 5px; border-radius: 10px; background: #e9eef7; color: #344054; font-size: 11px; }
.ledger-section { display: grid; gap: 10px; padding: 14px; border: 1px solid var(--platform-line); border-radius: 7px; background: #fff; }.section-heading h2 { font-size: 16px; }.section-heading p { margin-top: 2px; color: var(--platform-muted); font-size: 12px; }
.filters { display: flex; flex-wrap: wrap; gap: 8px; }.filters label, .section-heading label { display: grid; gap: 3px; color: var(--platform-muted); font-size: 12px; font-weight: 700; }
select { min-width: 128px; padding: 6px 8px; border: 1px solid #c8d1df; border-radius: 5px; background: #fff; color: var(--platform-ink); }.message, .rule-note { margin: 0; color: var(--platform-muted); font-size: 12px; }.message.warning { color: #755009; }.message.error { padding-left: 8px; border-left: 3px solid var(--platform-danger); color: #8f1d15; font-weight: 700; }
.empty { padding: 28px 16px; border: 1px dashed #c8d1df; text-align: center; color: var(--platform-muted); }.empty h3, .empty p { margin: 0; }.empty p { margin-top: 4px; }
.table-wrap { overflow-x: auto; border: 1px solid var(--platform-table-line); }table { width: 100%; border-collapse: collapse; }th, td { padding: 8px 10px; border: 1px solid var(--platform-table-line); text-align: left; white-space: nowrap; }th { background: #f7f9fc; color: #46556b; font-size: 12px; }
.status-chip { display: inline-block; padding: 2px 7px; border-radius: 10px; background: #e9f1ff; color: #2457ad; font-size: 12px; }.actions { display: flex; gap: 8px; }.link-button { padding: 0; border: 0; background: transparent; color: var(--platform-blue); cursor: pointer; }.pagination { display: flex; justify-content: flex-end; align-items: center; gap: 8px; color: var(--platform-muted); font-size: 12px; }
.warning-list { display: grid; gap: 8px; }.warning-card { display: grid; grid-template-columns: minmax(180px, 1fr) minmax(360px, 2fr) auto; gap: 16px; align-items: center; padding: 12px; border: 1px solid var(--platform-line); }.warning-card h3, .warning-card p { margin: 0; }.warning-card h3 { margin-block: 2px; font-size: 14px; }.warning-kind { color: #9a6700; font-size: 11px; font-weight: 700; }.warning-card dl { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin: 0; }.warning-card dl div { padding-left: 10px; border-left: 1px solid var(--platform-line); }.warning-card dt { color: var(--platform-muted); font-size: 11px; }.warning-card dd { margin: 3px 0 0; font-weight: 700; }
@media (max-width: 850px) { .incident-page { padding: 12px 8px; }.warning-card { grid-template-columns: 1fr; }.warning-card dl { grid-template-columns: repeat(3, 1fr); } }
@media (max-width: 520px) { .page-header, .section-heading { flex-direction: column; }.warning-card dl { grid-template-columns: 1fr; }.filters label, .filters select { width: 100%; } }
</style>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

import ImportPreviewDialog from './ImportPreviewDialog.vue'
import type { ImportPreview } from './importTypes'
import { useToast } from '@/app/toast'
import { useAuthStore } from '@/stores/auth'
import { uuid } from '@/utils/identifier'

type Module = 'BUDGET' | 'CONTRACT'
type JobStatus = 'UPLOADED' | 'INVALID' | 'VALIDATED' | 'CONFIRMED'
interface ImportJob { id: string; module: Module; year: number; status: JobStatus; rowCount: number; validRowCount: number; errorCount: number; errorSummary: string | null }

const auth = useAuthStore()
const toast = useToast()
const module = ref<Module>('BUDGET')
const year = ref(String(new Date().getFullYear()))
const file = ref<File | null>(null)
const job = ref<ImportJob | null>(null)
const jobFileName = ref('')
const preview = ref<ImportPreview | null>(null)
const working = ref(false)
const confirmationKey = ref<string | null>(null)
let poller: number | undefined

const canImportBudget = computed(() => auth.currentUser?.permissions.includes('BUDGET_EDIT') ?? false)
const canImportContracts = computed(() => auth.currentUser?.permissions.includes('CONTRACT_EDIT') ?? false)
const canUsePage = computed(() => canImportBudget.value || canImportContracts.value)
const canSubmit = computed(() => (module.value === 'BUDGET' ? canImportBudget.value : canImportContracts.value) && /^\d{4}$/.test(year.value) && file.value !== null)
// 已选中一个与当前任务不同的文件但尚未重新上传：此时预检/确认仍会作用于旧任务，必须停用以免误写。
const staleSelection = computed(() => job.value !== null && job.value.status !== 'CONFIRMED'
  && file.value !== null && file.value.name !== jobFileName.value)
const statusText: Record<JobStatus, string> = { UPLOADED: '已上传', INVALID: '预检未通过', VALIDATED: '预检通过', CONFIRMED: '已写入' }

function templateHref() { return `/api/v1/import-export/templates/${module.value}?year=${encodeURIComponent(String(year.value || ''))}` }
function exportHref() { return module.value === 'BUDGET' ? `/api/v1/import-export/budget-years/${year.value}/export` : `/api/v1/import-export/contract-years/${year.value}/export` }
function businessExportHref() { return module.value === 'BUDGET' ? `/api/v1/business-exports/budget-years/${year.value}` : `/api/v1/business-exports/contract-years/${year.value}` }
function legacyTemplateHref() { return `/api/v1/import-export/templates/${module.value}?version=2` }
function onFile(event: Event) { file.value = (event.target as HTMLInputElement).files?.[0] ?? null }

async function csrf(): Promise<{ token: string; headerName: string }> {
  const response = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  if (!response.ok) throw new Error('无法建立安全请求。')
  return response.json() as Promise<{ token: string; headerName: string }>
}

async function write(path: string, body?: BodyInit, headers: Record<string, string> = {}): Promise<Response> {
  const token = await csrf()
  try {
    return await fetch(path, { method: 'POST', credentials: 'same-origin', headers: { ...headers, [token.headerName]: token.token }, body })
  } finally { token.token = '' }
}

async function readJob(response: Response): Promise<ImportJob> {
  if (!response.ok) throw new Error('导入任务未完成。')
  return response.json() as Promise<ImportJob>
}

async function upload() {
  if (!canSubmit.value || !file.value || working.value) return
  working.value = true
  try {
    const form = new FormData(); form.append('file', file.value)
    confirmationKey.value = null
    job.value = await readJob(await write(`/api/v1/import-jobs?module=${module.value}&year=${year.value}`, form))
    jobFileName.value = file.value?.name ?? ''
    toast.success('文件已上传，请运行预检。')
  } catch (reason) { toast.error(reason instanceof Error ? reason.message : '文件上传未完成。') } finally { working.value = false }
}

async function validate() {
  if (!job.value || working.value || staleSelection.value) return
  working.value = true
  try {
    job.value = await readJob(await write(`/api/v1/import-jobs/${job.value.id}/validate`))
    if (job.value.status === 'VALIDATED') toast.success('预检通过，可确认写入。')
    else if (job.value.status === 'INVALID') toast.error('预检未通过，请查看错误报告。')
  } catch (reason) { toast.error(reason instanceof Error ? reason.message : '预检未完成。') } finally { working.value = false }
}

async function openPreview() {
  if (!job.value) return
  try {
    const response = await fetch(`/api/v1/import-jobs/${job.value.id}/preview`, { credentials: 'same-origin' })
    if (!response.ok) throw new Error('影响预览暂时无法读取。')
    preview.value = await response.json() as ImportPreview
  } catch (reason) { toast.error(reason instanceof Error ? reason.message : '影响预览暂时无法读取。') }
}

async function confirm() {
  if (!job.value || job.value.status !== 'VALIDATED' || working.value || staleSelection.value) return
  working.value = true
  try {
    const key = confirmationKey.value ?? uuid()
    confirmationKey.value = key
    job.value = await readJob(await write(`/api/v1/import-jobs/${job.value.id}/confirm`, undefined, { 'Idempotency-Key': key }))
    toast.success('数据已写入。')
  } catch (reason) { toast.error(reason instanceof Error ? reason.message : '确认导入未完成。') } finally { working.value = false }
}

async function refresh() {
  if (!job.value || !['UPLOADED', 'VALIDATED'].includes(job.value.status)) return
  try {
    const response = await fetch(`/api/v1/import-jobs/${job.value.id}`, { credentials: 'same-origin' })
    if (response.ok) job.value = await response.json() as ImportJob
  } catch { /* Background polling must not overwrite a visible user action error. */ }
}

onMounted(() => { poller = window.setInterval(() => { void refresh() }, 5000) })
onBeforeUnmount(() => { if (poller !== undefined) window.clearInterval(poller) })
</script>

<template>
  <main v-if="canUsePage" class="import-page" data-testid="import-jobs-page" aria-labelledby="import-title">
    <header class="page-heading"><div><h1 id="import-title">受控导入</h1><p>文件先进入暂存和预检；只有通过检查的任务才能一次性确认写入业务数据。</p></div><span class="status-rule">工作簿校验 · 影响预览 · 可追溯确认</span></header>
    <section class="workbench" aria-label="创建导入任务">
      <div class="step"><strong>1</strong><div><h2>选择格式</h2><p>下载当前模板，表头与页面一致，金额单位为元，下拉列已带选项。</p></div></div>
      <div class="form-fields">
        <label>业务模块<select v-model="module"><option value="BUDGET" :disabled="!canImportBudget">年度预算（元）</option><option value="CONTRACT" :disabled="!canImportContracts">合同履约（元）</option></select></label>
        <label>年度<input v-model="year" inputmode="numeric" maxlength="4" pattern="[0-9]{4}" /></label>
        <a :href="templateHref()" download>下载可回导模板</a><a :href="exportHref()">导出可回导工作簿</a><a :href="businessExportHref()">导出业务整表</a>
      </div>
      <details class="legacy-format"><summary>历史文件兼容</summary><p>仅在处理旧系统文件时使用；旧预算模板金额单位为万元。</p><a :href="legacyTemplateHref()" download>下载历史 V2 模板</a></details>
      <div class="step"><strong>2</strong><div><h2>上传到暂存区</h2><p>字典列请填页面显示的中文选项；计算列由系统重算，超精度金额与不安全压缩包会被拒绝。</p></div></div>
      <div class="upload-row">
        <label class="file-input">选择 XLSX 文件<input type="file" accept="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,.xlsx" @change="onFile" /></label>
        <button type="button" :disabled="!canSubmit || working" @click="upload">上传并创建任务</button>
      </div>
    </section>
    <section v-if="job" class="task" aria-live="polite"><header><div><p class="task-label">当前任务</p><h2>{{ job.module === 'BUDGET' ? '年度预算' : '合同履约' }} / {{ job.year }}</h2></div><span :class="['badge', `status-${job.status.toLowerCase()}`]">{{ statusText[job.status] }}</span></header>
      <dl><div><dt>来源文件</dt><dd data-testid="task-file-name">{{ jobFileName || '—' }}</dd></div><div><dt>暂存行</dt><dd>{{ job.rowCount }}</dd></div><div><dt>可确认行</dt><dd>{{ job.validRowCount }}</dd></div><div><dt>问题行</dt><dd>{{ job.errorCount }}</dd></div></dl>
      <p v-if="staleSelection" class="task-error" role="alert">已改选文件「{{ file?.name }}」但尚未上传，下方预检/确认仍针对旧任务「{{ jobFileName }}」，请点「上传并创建任务」后再操作。</p>
      <p v-if="job.errorCount" class="task-error">有 {{ job.errorCount }} 行未通过检查，请查看影响预览或下载错误报告。</p>
      <footer><button type="button" :disabled="working || job.status === 'CONFIRMED' || staleSelection" @click="validate">运行预检</button><button type="button" @click="openPreview">查看影响预览</button><a v-if="job.errorCount" :href="`/api/v1/import-jobs/${job.id}/errors`">下载错误报告</a><button v-if="job.status === 'VALIDATED'" type="button" class="confirm" :disabled="working || staleSelection" data-testid="confirm-button" @click="confirm">确认写入 {{ job.validRowCount }} 行</button></footer>
    </section>
    <ImportPreviewDialog v-if="preview" :preview="preview" :year="Number(year)" @close="preview = null" />
  </main>
</template>

<style scoped>
.import-page { display: grid; gap: 1.25rem; width: 100%; padding: 24px 28px 40px; color: var(--platform-ink); }
.page-heading { display: flex; align-items: end; justify-content: space-between; gap: 1rem; padding-bottom: 1rem; border-bottom: 3px solid var(--platform-blue); }
.page-heading h1, h2, p { margin: 0; }
.page-heading div { display: grid; gap: .45rem; }
.status-rule { color: #365277; font-size: .875rem; font-weight: 700; }
.workbench { display: grid; gap: 1.25rem; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); padding: 1.5rem 1.75rem; background: var(--platform-card); box-shadow: var(--platform-shadow); }
.step { display: flex; align-items: start; gap: .75rem; }
.step strong { display: grid; place-items: center; width: 1.75rem; height: 1.75rem; border-radius: 50%; color: var(--platform-blue); background: var(--platform-tint); font-size: 13px; font-weight: 700; }
.step div { display: grid; gap: .2rem; }
.step h2 { font-size: 1rem; font-weight: 650; }
.step p { color: var(--platform-muted); font-size: 13px; }
.form-fields { display: flex; align-items: end; gap: .75rem; flex-wrap: wrap; padding-left: 2.5rem; }
label { display: grid; gap: .35rem; font-weight: 600; font-size: 13px; }
input, select { min-height: 36px; padding: .4rem .7rem; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); color: var(--platform-ink); background: #fff; font: inherit; }
.upload-row { display: flex; align-items: center; gap: .75rem; padding-left: 2.5rem; flex-wrap: wrap; }
.file-input { display: inline-flex; align-items: center; gap: .5rem; padding: .5rem .75rem; border: 1.5px dashed #c4d3e8; border-radius: var(--platform-radius-sm); color: var(--platform-muted); font-size: 13px; cursor: pointer; max-width: 28rem; }
.file-input input { border: 0; padding: 0; min-height: auto; width: auto; }
.workbench > button { justify-self: start; margin-left: 2.5rem; }
button, a { border: 1px solid var(--platform-blue); border-radius: var(--platform-radius-sm); padding: .5rem .75rem; color: var(--platform-blue); background: #fff; font: inherit; font-weight: 600; font-size: 13px; text-decoration: none; cursor: pointer; transition: background .12s, color .12s; }
button:hover:not(:disabled), a:hover { color: var(--platform-blue); background: #eff4fc; }
.workbench > button, .confirm { color: #fff; background: var(--platform-blue); border-color: var(--platform-blue); }
.workbench > button:hover:not(:disabled), .confirm:hover:not(:disabled) { background: #1a4daa; color: #fff; }
button:disabled { cursor: wait; opacity: .6; }
.error, .task-error { margin: 0; color: var(--platform-danger); font-size: 13px; }
.task { display: grid; gap: 1rem; border-left: 4px solid var(--platform-blue); border-radius: 0 var(--platform-radius-sm) var(--platform-radius-sm) 0; padding: 1.25rem; background: var(--platform-card); box-shadow: 0 1px 3px rgba(23,45,84,.06); }
.task > header { display: flex; justify-content: space-between; align-items: start; gap: 1rem; }
.task-label { color: var(--platform-muted); font-size: 12px; margin: 0; }
.task h2 { margin: 0; font-size: 1.1rem; }
.task dl { display: flex; flex-wrap: wrap; gap: 6px 20px; margin: 0; padding: 10px 14px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); background: #f8fafc; font-size: 13px; color: var(--platform-muted); }
.task dl > div { display: flex; align-items: baseline; gap: 6px; }
.task dt { font-weight: 500; }
.task dd { margin: 0; font-weight: 650; color: var(--platform-ink); }
.task footer { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.badge { display: inline-block; padding: 3px 9px; border-radius: 5px; font-size: 12px; font-weight: 650; background: var(--platform-tint); color: var(--platform-blue); }
.badge.status-confirmed { background: #e6f7ee; color: #0c6e40; }
.badge.status-invalid { background: #fbe8e5; color: var(--platform-danger); }
@media (max-width: 640px) { .import-page { padding: 1rem; } .page-heading { align-items: start; flex-direction: column; } .form-fields, .upload-row { padding-left: 0; } .workbench > button { margin-left: 0; } }
.legacy-format { margin-left: 2.5rem; color: var(--platform-muted); }
.legacy-format p { margin: .45rem 0 .75rem; }
.legacy-format a { display: inline-block; }
</style>

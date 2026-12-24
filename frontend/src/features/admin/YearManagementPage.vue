<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { useToast } from '@/app/toast'
import { useAuthStore } from '@/stores/auth'

interface FiscalYear {
  year: number
  status: 'OPEN' | 'CLOSED'
  version: string
}

interface ClosingIssue {
  code: string
  message: string
  reference: string
}

interface ProblemResponse {
  code?: string
  closingIssues?: ClosingIssue[]
}

const auth = useAuthStore()
const toast = useToast()
const years = ref<FiscalYear[]>([])
const newYear = ref('')
const closingIssues = ref<ClosingIssue[]>([])
const closingIssueYear = ref<number | null>(null)
const submitting = ref(false)
const pendingWriteRetry = ref<{ content: string; key: string } | null>(null)
const canManage = computed(() => auth.currentUser?.permissions.includes('YEAR_MANAGE') ?? false)

async function loadYears() {
  const response = await fetch('/api/v1/fiscal-years', { credentials: 'same-origin' })
  if (!response.ok) {
    throw new Error('年度列表暂时无法读取。')
  }
  years.value = (await response.json()) as FiscalYear[]
}

async function write(path: string, body: object): Promise<Response> {
  const idempotencyKey = writeRetryKey(path, body)
  const csrfResponse = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  if (!csrfResponse.ok) {
    throw new Error('无法建立安全请求。')
  }
  const csrf = (await csrfResponse.json()) as { token: string; headerName: string }
  try {
    return await fetch(path, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey, [csrf.headerName]: csrf.token },
      body: JSON.stringify(body),
    })
  } finally {
    csrf.token = ''
  }
}

function writeRetryKey(path: string, body: object): string {
  const content = JSON.stringify({ path, body })
  if (pendingWriteRetry.value?.content !== content) {
    pendingWriteRetry.value = {
      content,
      key: globalThis.crypto?.randomUUID?.() ?? `fiscal-year-${Date.now()}-${Math.random().toString(36).slice(2)}`,
    }
  }
  return pendingWriteRetry.value.key
}

function clearWriteRetry() {
  pendingWriteRetry.value = null
}

async function runLifecycle(year: FiscalYear, action: 'close' | 'reopen') {
  if (submitting.value) return
  closingIssues.value = []
  closingIssueYear.value = null
  submitting.value = true
  try {
    const response = await write(`/api/v1/admin/fiscal-years/${year.year}/${action}`, { version: year.version })
    clearWriteRetry()
    if (response.ok) {
      const updated = (await response.json()) as FiscalYear
      years.value = years.value.map((item) => item.year === updated.year ? updated : item)
      toast.success(action === 'close' ? `${updated.year} 年度已关闭。` : `${updated.year} 年度已重新打开。`)
      return
    }
    const problem = (await response.json().catch(() => null)) as ProblemResponse | null
    if (problem?.code === 'FISCAL_YEAR_CLOSE_BLOCKED') {
      closingIssues.value = problem.closingIssues ?? []
      closingIssueYear.value = year.year
      return
    }
    toast.error('年度状态变更未完成。')
  } catch (reason) {
    toast.error(reason instanceof Error ? reason.message : '年度状态变更未完成。')
  } finally {
    submitting.value = false
  }
}

function statusLabel(status: FiscalYear['status']): string {
  return status === 'OPEN' ? '开放' : '已关闭'
}

function closingIssueText(issue: ClosingIssue): string {
  if (issue.code === 'QUARTER_TOTAL_MISMATCH') return '季度计划合计与本年度预计支出不一致'
  return '年度关闭条件尚未满足'
}

function issueHref(issue: ClosingIssue): string | null {
  if (issue.code !== 'QUARTER_TOTAL_MISMATCH' || !closingIssueYear.value || !issue.reference) return null
  return `/budget?year=${closingIssueYear.value}&projectId=${encodeURIComponent(issue.reference)}&from=year-close`
}

async function createYear() {
  if (submitting.value || !/^\d{4}$/.test(newYear.value)) {
    toast.error('请输入四位年度。')
    return
  }
  closingIssues.value = []
  submitting.value = true
  try {
    const response = await write('/api/v1/admin/fiscal-years', { year: Number(newYear.value) })
    clearWriteRetry()
    if (!response.ok) {
      toast.error('创建年度未完成。')
      return
    }
    const created = (await response.json()) as FiscalYear
    years.value = [created, ...years.value]
    newYear.value = ''
    toast.success(`${created.year} 年度已创建。`)
  } catch (reason) {
    toast.error(reason instanceof Error ? reason.message : '创建年度未完成。')
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  if (canManage.value) {
    void loadYears().catch((reason: unknown) => {
      toast.error(reason instanceof Error ? reason.message : '年度列表暂时无法读取。')
    })
  }
})
</script>

<template>
  <main v-if="canManage" data-testid="year-management" class="management-page" aria-labelledby="year-management-title">
    <header>
      <p class="eyebrow">管理</p>
      <h1 id="year-management-title">年度管理</h1>
      <p>关闭年度会阻断后续业务写入；关闭前的结构化检查问题必须先处理。</p>
    </header>

    <form class="create-year" @submit.prevent="createYear">
      <label>
        新年度
        <input v-model="newYear" inputmode="numeric" pattern="[0-9]{4}" maxlength="4" aria-label="新年度" />
      </label>
      <button type="submit" :disabled="submitting">创建开放年度</button>
    </form>

    <section v-if="closingIssues.length" data-testid="closing-issues" class="issues" aria-live="polite">
      <h2>年度暂不能关闭</h2>
      <ul>
        <li v-for="issue in closingIssues" :key="`${issue.code}-${issue.reference}`">
          <strong>{{ closingIssueText(issue) }}</strong>
          <a v-if="issueHref(issue)" :href="issueHref(issue)!">查看预算项目</a>
        </li>
      </ul>
    </section>

    <div class="data-table-wrap">
      <table class="data-table">
        <thead><tr><th>年度</th><th>状态</th><th class="col-grow">操作</th></tr></thead>
        <tbody>
          <tr v-for="year in years" :key="year.year">
            <td>{{ year.year }}</td><td><span class="status-chip">{{ statusLabel(year.status) }}</span></td>
            <td class="row-actions col-grow">
              <button
                v-if="year.status === 'OPEN'"
                type="button"
                class="link-button danger"
                :data-testid="`close-${year.year}`"
                :disabled="submitting"
                @click="runLifecycle(year, 'close')"
              >关闭年度</button>
              <button
                v-else
                type="button"
                class="link-button"
                :data-testid="`reopen-${year.year}`"
                :disabled="submitting"
                @click="runLifecycle(year, 'reopen')"
              >重新打开</button>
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
.create-year { display: flex; align-items: end; gap: 12px; }
label { display: grid; gap: 6px; font-weight: 600; font-size: 13px; }
input { min-width: 8rem; min-height: 36px; padding: 6px 10px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); font: inherit; }
.create-year > button { min-height: 36px; border: 1px solid var(--platform-blue); border-radius: var(--platform-radius-sm); padding: 6px 16px; background: var(--platform-blue); color: #fff; font: inherit; font-weight: 600; cursor: pointer; }
.create-year > button:disabled { cursor: wait; opacity: 0.7; }
.error { margin: 0; color: var(--platform-danger); }
.issues { border: 1px solid #f2d39a; border-radius: 0.5rem; padding: 1rem; background: #fff8eb; color: #6e4707; }
.issues h2, .issues ul { margin: 0; }
.issues ul { padding-left: 1.25rem; }
.issues li { margin-top: .4rem; }.issues a { margin-left: .75rem; color: #254e89; font-weight: 700; }
</style>

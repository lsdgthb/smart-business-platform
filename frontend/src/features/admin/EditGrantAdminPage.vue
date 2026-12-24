<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { useAuthStore } from '@/stores/auth'

interface UserPolicyView {
  userId: string
  username: string
  displayName: string
  status: string
  hasCode: boolean
  grantExpiresAt: string | null
  policyUpdatedAt: string | null
}

const auth = useAuthStore()
const canManage = computed(() => auth.currentUser?.permissions.includes('EDIT_GRANT_MANAGE') ?? false)

const users = ref<UserPolicyView[]>([])
const search = ref('')
const loading = ref(false)
const error = ref('')
const status = ref('')

// 生成授权码弹窗：点「生成授权码」后立即生成并展示，可在同一弹窗选择截止时间，一个「确定」按钮统一提交。
const dialogOpen = ref(false)
const dialogUser = ref<UserPolicyView | null>(null)
const dialogCode = ref('')
const dialogDeadline = ref('')
const dialogBusy = ref(false)
const copied = ref(false)

async function loadUsers(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const query = search.value.trim() ? `?search=${encodeURIComponent(search.value.trim())}` : ''
    const response = await fetch(`/api/v1/iam/edit-grant-policies${query}`, { credentials: 'same-origin' })
    if (!response.ok) { error.value = '无法读取用户列表，请稍后重试。'; return }
    users.value = (await response.json()) as UserPolicyView[]
  } catch {
    error.value = '网络连接异常，请检查网络后重试。'
  } finally {
    loading.value = false
  }
}

async function write(path: string, method: string, body?: object): Promise<Response | null> {
  const csrfResponse = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  if (!csrfResponse.ok) { error.value = '无法建立安全请求。'; return null }
  const csrf = (await csrfResponse.json()) as { token: string; headerName: string }
  try {
    return await fetch(path, {
      method, credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    })
  } catch {
    error.value = '网络连接异常，请检查网络后重试。'
    return null
  }
}

/** 把后端返回的 UTC ISO 时间转成 <input type="datetime-local"> 需要的本地 "YYYY-MM-DDTHH:mm"。 */
function toLocalInputValue(value: string | null): string {
  if (!value) return ''
  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())}T${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`
}

function formatDeadline(value: string | null): string {
  if (!value) return '未设置'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? '未设置' : parsed.toLocaleString()
}

async function generateCode(user: UserPolicyView): Promise<void> {
  error.value = ''; status.value = ''
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-code`, 'POST')
  if (!response?.ok) { error.value = '生成编辑授权码失败，请稍后重试。'; return }
  const payload = (await response.json()) as { code: string }
  dialogUser.value = user
  dialogCode.value = payload.code
  // 回填该用户现有截止时间，管理员可直接确认或调整，无需再单独保存。
  dialogDeadline.value = toLocalInputValue(user.grantExpiresAt)
  copied.value = false
  dialogOpen.value = true
  await loadUsers()
}

async function confirmDialog(): Promise<void> {
  const user = dialogUser.value
  if (!user) return
  error.value = ''; status.value = ''
  const raw = dialogDeadline.value.trim()
  let iso: string | null = null
  if (raw !== '') {
    const parsed = new Date(raw)
    if (Number.isNaN(parsed.getTime())) { error.value = '截止时间格式不正确，请重新选择。'; return }
    iso = parsed.toISOString()
  }
  dialogBusy.value = true
  try {
    const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-policy`, 'PUT',
      { grantExpiresAt: iso })
    if (!response?.ok) { error.value = '设置授权截止时间失败，请检查时间后重试。'; return }
    status.value = `已为 ${user.displayName} 生成授权码并更新授权截止时间。`
    closeDialog()
    await loadUsers()
  } finally {
    dialogBusy.value = false
  }
}

function closeDialog(): void {
  dialogOpen.value = false
  dialogUser.value = null
  dialogCode.value = ''
  dialogDeadline.value = ''
  copied.value = false
}

/** 非安全上下文（内网 http）下 navigator.clipboard 可能不可用，回退到临时文本域 + execCommand。 */
async function copyCode(): Promise<void> {
  const code = dialogCode.value
  if (!code) return
  if (navigator.clipboard?.writeText) {
    try { await navigator.clipboard.writeText(code); copied.value = true; return } catch { /* 继续回退 */ }
  }
  const field = document.createElement('textarea')
  field.value = code
  field.setAttribute('readonly', '')
  field.style.position = 'fixed'
  field.style.top = '-1000px'
  document.body.appendChild(field)
  field.select()
  let ok = false
  try { ok = document.execCommand('copy') } catch { ok = false }
  document.body.removeChild(field)
  if (ok) copied.value = true
  else error.value = '自动复制失败，请手动选中授权码复制。'
}

async function clearCode(user: UserPolicyView): Promise<void> {
  error.value = ''; status.value = ''
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-code`, 'DELETE')
  if (!response?.ok) { error.value = '清除编辑授权码失败，请稍后重试。'; return }
  status.value = `已清除 ${user.displayName} 的编辑授权码，该用户将改用登录密码开启编辑。`
  await loadUsers()
}

function codeExpired(user: UserPolicyView): boolean {
  return user.grantExpiresAt !== null && new Date(user.grantExpiresAt).getTime() < Date.now()
}

onMounted(() => { if (canManage.value) void loadUsers() })
</script>

<template>
  <main v-if="canManage" data-testid="edit-grant-admin-page" class="edit-grant-admin" aria-labelledby="edit-grant-admin-title">
    <p class="eyebrow">管理</p>
    <h1 id="edit-grant-admin-title">编辑授权</h1>
    <p class="intro">为用户生成验证码式的编辑授权码并设置授权截止时间。授权码明文只在生成时显示一次，请在弹窗中复制并转告用户；重新生成将使旧授权码作废。</p>

    <div class="toolbar">
      <input v-model="search" type="search" placeholder="按账号或姓名搜索" @keydown.enter="loadUsers" />
      <button type="button" @click="loadUsers">搜索</button>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="status" role="status">{{ status }}</p>
    <p v-if="loading" role="status">正在加载用户。</p>

    <div v-else-if="users.length" class="data-table-wrap">
      <table class="data-table">
        <thead>
          <tr><th class="col-grow">用户</th><th>状态</th><th>编辑授权码</th><th>授权截止时间</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="user in users" :key="user.userId">
            <td class="col-grow">
              <strong>{{ user.displayName }}</strong>
              <small>{{ user.username }}</small>
            </td>
            <td><span class="status-chip" :class="{ 'status-off': user.status !== 'ACTIVE' }">{{ user.status === 'ACTIVE' ? '正常' : user.status }}</span></td>
            <td>
              <span class="status-chip" :class="user.hasCode ? '' : 'status-off'">{{ user.hasCode ? '已设置' : '未设置' }}</span>
              <small v-if="!user.hasCode">将使用登录密码开启编辑</small>
            </td>
            <td>
              <span :class="{ expired: codeExpired(user) }">{{ codeExpired(user) ? `${formatDeadline(user.grantExpiresAt)}（已过期）` : formatDeadline(user.grantExpiresAt) }}</span>
            </td>
            <td class="actions">
              <button type="button" class="primary" @click="generateCode(user)">{{ user.hasCode ? '重新生成授权码' : '生成授权码' }}</button>
              <button v-if="user.hasCode" type="button" class="muted" @click="clearCode(user)">清除授权码</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else-if="!loading && !error" role="status">没有匹配的用户。</p>

    <section v-if="dialogOpen && dialogUser" class="dialog-mask" role="dialog" aria-modal="true" aria-labelledby="grant-dialog-title"
      @keydown.esc="closeDialog">
      <div class="dialog">
        <h2 id="grant-dialog-title">为 {{ dialogUser.displayName }}（{{ dialogUser.username }}）生成编辑授权码</h2>

        <p class="hint">请将以下授权码告知该用户。明文仅显示这一次，关闭后无法再次查看；重新生成将作废旧码。</p>
        <div class="code-row">
          <code data-testid="generated-edit-grant-code">{{ dialogCode }}</code>
          <button type="button" class="muted" data-testid="copy-code" @click="copyCode">{{ copied ? '已复制' : '复制' }}</button>
        </div>

        <label class="deadline-field">
          <span>授权截止时间</span>
          <input v-model="dialogDeadline" type="datetime-local" aria-label="授权截止时间" />
        </label>
        <p class="sub">留空表示不设置截止时间；确认后将立即生效。</p>

        <div class="dialog-actions">
          <button type="button" class="muted" @click="closeDialog">关闭</button>
          <button type="button" class="primary" :disabled="dialogBusy" data-testid="grant-dialog-confirm" @click="confirmDialog">确定</button>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.edit-grant-admin { display: grid; gap: 24px; width: 100%; padding: 24px 28px 40px; color: var(--platform-ink); }
.eyebrow, h1, h2, p { margin: 0; }
h1 { font-size: 24px; font-weight: 700; }
.eyebrow { color: var(--platform-blue); font-size: 13px; font-weight: 700; }
.intro { color: var(--platform-muted); font-size: 14px; }
.toolbar { display: flex; gap: 12px; }
.toolbar input { flex: 0 1 18rem; }
input, button { font: inherit; }
input { box-sizing: border-box; min-height: 36px; padding: 6px 10px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); }
.data-table td small { display: block; margin-top: 2px; color: #6d7f92; font-size: .78rem; font-weight: 400; }
.status-chip.status-off { background: #f2f4f8; color: var(--platform-muted); }
.actions { display: flex; flex-direction: column; align-items: flex-start; gap: .4rem; min-width: 12rem; }
button { min-height: 36px; border: 0; border-radius: var(--platform-radius-sm); padding: 6px 14px; color: #fff; background: var(--platform-blue); font-weight: 600; cursor: pointer; }
button.muted { color: var(--platform-ink); background: #e9edf3; }
button.danger { color: #fff; background: var(--platform-danger); }
button.primary { color: #fff; background: var(--platform-blue); }
button:disabled { opacity: .6; cursor: wait; }
button:focus-visible, input:focus-visible { outline: 3px solid #f1bd3e; outline-offset: 2px; }
.expired { color: var(--platform-danger); }
.dialog-mask { position: fixed; inset: 0; z-index: 100; display: grid; place-items: center; padding: 1.5rem; background: rgb(23 32 51 / 45%); }
.dialog { display: grid; gap: .8rem; max-width: 30rem; width: 100%; padding: 1.4rem; border-radius: .6rem; background: #fff; box-shadow: 0 12px 40px rgb(23 32 51 / 25%); }
.dialog h2 { font-size: 1.05rem; }
.hint { color: var(--platform-muted); font-size: .9rem; }
.code-row { display: flex; align-items: center; gap: .6rem; }
.code-row code { flex: 1; padding: .8rem 1rem; border: 2px dashed var(--platform-blue); border-radius: .5rem; background: #f2f6ff; font-size: 1.5rem; letter-spacing: .3rem; text-align: center; }
.deadline-field { display: grid; gap: .3rem; color: #43536b; font-weight: 600; }
.sub { color: #6d7f92; font-size: .82rem; }
.dialog-actions { display: flex; justify-content: flex-end; gap: .6rem; margin-top: .4rem; }
@media (max-width: 720px) { .actions { min-width: 0; } }
</style>

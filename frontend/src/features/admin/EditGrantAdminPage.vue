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
const generatedCode = ref('')
const generatedFor = ref('')
const deadlineDraft = ref<Record<string, string>>({})

async function loadUsers(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const query = search.value.trim() ? `?search=${encodeURIComponent(search.value.trim())}` : ''
    const response = await fetch(`/api/v1/iam/edit-grant-policies${query}`, { credentials: 'same-origin' })
    if (!response.ok) { error.value = '无法读取用户列表，请稍后重试。'; return }
    users.value = (await response.json()) as UserPolicyView[]
    // 回填现有截止时间到输入框，避免"已有时间但框内为空、点保存即被清空"的误操作。
    deadlineDraft.value = Object.fromEntries(
      users.value.map((user) => [user.userId, toLocalInputValue(user.grantExpiresAt)]))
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

async function generateCode(user: UserPolicyView): Promise<void> {
  error.value = ''; status.value = ''
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-code`, 'POST')
  if (!response?.ok) { error.value = '生成编辑授权码失败，请稍后重试。'; return }
  const payload = (await response.json()) as { code: string }
  generatedCode.value = payload.code
  generatedFor.value = `${user.displayName}（${user.username}）`
  await loadUsers()
}

async function clearCode(user: UserPolicyView): Promise<void> {
  error.value = ''; status.value = ''
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-code`, 'DELETE')
  if (!response?.ok) { error.value = '清除编辑授权码失败，请稍后重试。'; return }
  status.value = `已清除 ${user.displayName} 的编辑授权码，该用户将改用登录密码开启编辑。`
  await loadUsers()
}

function formatDeadline(value: string | null): string {
  if (!value) return '未设置'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? '未设置' : parsed.toLocaleString()
}

/** 把后端返回的 UTC ISO 时间转成 <input type="datetime-local"> 需要的本地 "YYYY-MM-DDTHH:mm"。 */
function toLocalInputValue(value: string | null): string {
  if (!value) return ''
  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())}T${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`
}

async function saveDeadline(user: UserPolicyView): Promise<void> {
  error.value = ''; status.value = ''
  const raw = deadlineDraft.value[user.userId]?.trim() ?? ''
  // 「保存」绝不静默清除：空值视为误操作，引导使用带二次确认的独立清除按钮。
  if (raw === '') {
    error.value = '请先填写截止时间；如需移除现有截止时间，请使用「清除截止时间」并确认。'
    return
  }
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-policy`, 'PUT',
    { grantExpiresAt: new Date(raw).toISOString() })
  if (!response?.ok) { error.value = '设置授权截止时间失败，请检查时间后重试。'; return }
  status.value = `已更新 ${user.displayName} 的授权截止时间。`
  await loadUsers()
}

async function clearDeadline(user: UserPolicyView): Promise<void> {
  if (!window.confirm(`确定清除 ${user.displayName} 的授权截止时间吗？清除后该用户的编辑授权将不再受截止时间约束。`)) return
  error.value = ''; status.value = ''
  const response = await write(`/api/v1/iam/users/${user.userId}/edit-grant-policy`, 'PUT',
    { grantExpiresAt: null })
  if (!response?.ok) { error.value = '清除授权截止时间失败，请稍后重试。'; return }
  status.value = `已清除 ${user.displayName} 的授权截止时间。`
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
    <p class="intro">为用户生成验证码式的编辑授权码并设置授权截止时间。授权码明文只在生成时显示一次，请转告用户；重新生成将使旧授权码作废。</p>

    <div class="toolbar">
      <input v-model="search" type="search" placeholder="按账号或姓名搜索" @keydown.enter="loadUsers" />
      <button type="button" @click="loadUsers">搜索</button>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="status" role="status">{{ status }}</p>
    <p v-if="loading" role="status">正在加载用户。</p>

    <table v-else-if="users.length">
      <thead>
        <tr><th>用户</th><th>状态</th><th>编辑授权码</th><th>授权截止时间</th><th>操作</th></tr>
      </thead>
      <tbody>
        <tr v-for="user in users" :key="user.userId">
          <td>
            <strong>{{ user.displayName }}</strong>
            <small>{{ user.username }}</small>
          </td>
          <td><span :class="{ disabled: user.status !== 'ACTIVE' }">{{ user.status === 'ACTIVE' ? '正常' : user.status }}</span></td>
          <td>
            <span :class="{ set: user.hasCode }">{{ user.hasCode ? '已设置' : '未设置' }}</span>
            <small v-if="!user.hasCode">将使用登录密码开启编辑</small>
          </td>
          <td>
            <span :class="{ expired: codeExpired(user) }">{{ codeExpired(user) ? `${formatDeadline(user.grantExpiresAt)}（已过期）` : formatDeadline(user.grantExpiresAt) }}</span>
          </td>
          <td class="actions">
            <button type="button" @click="generateCode(user)">{{ user.hasCode ? '重新生成授权码' : '生成授权码' }}</button>
            <button v-if="user.hasCode" type="button" class="muted" @click="clearCode(user)">清除授权码</button>
            <input v-model="deadlineDraft[user.userId]" type="datetime-local" aria-label="授权截止时间" />
            <button type="button" class="muted" @click="saveDeadline(user)">保存截止时间</button>
            <button v-if="user.grantExpiresAt" type="button" class="danger" @click="clearDeadline(user)">清除截止时间</button>
          </td>
        </tr>
      </tbody>
    </table>
    <p v-else-if="!loading && !error" role="status">没有匹配的用户。</p>

    <section v-if="generatedCode" class="generated-code" role="alertdialog" aria-labelledby="generated-code-title">
      <h2 id="generated-code-title">编辑授权码已生成</h2>
      <p>请将以下授权码告知 <strong>{{ generatedFor }}</strong>。明文仅显示这一次，关闭后无法再次查看；重新生成将作废旧码。</p>
      <code data-testid="generated-edit-grant-code">{{ generatedCode }}</code>
      <button type="button" @click="generatedCode = ''; generatedFor = ''">我已记录，关闭</button>
    </section>
  </main>
</template>

<style scoped>
.edit-grant-admin { display: grid; gap: 1rem; max-width: 78rem; margin: 0 auto; padding: 2rem; color: #172033; font-family: Arial, sans-serif; }
.eyebrow, h1, h2, p { margin: 0; }
.eyebrow { color: #4361ee; font-size: .875rem; font-weight: 700; }
.intro { color: #526070; }
.toolbar { display: flex; gap: .5rem; }
.toolbar input { flex: 0 1 18rem; }
input, button { font: inherit; }
input { box-sizing: border-box; padding: .45rem .6rem; border: 1px solid #aeb8c8; border-radius: .35rem; }
table { width: 100%; border-collapse: collapse; }
th, td { border-bottom: 1px solid #d9dee8; padding: .6rem .5rem; text-align: left; vertical-align: top; }
th { color: #43536b; background: #edf2f8; font-size: .85rem; }
td small { display: block; color: #6d7f92; font-size: .78rem; }
.actions { display: grid; gap: .35rem; min-width: 20rem; }
button { border: 0; border-radius: .35rem; padding: .4rem .7rem; color: #fff; background: #2749c9; cursor: pointer; }
button.muted { color: #172033; background: #e9edf3; }
button.danger { color: #fff; background: #b42318; }
button:disabled { opacity: .6; cursor: wait; }
button:focus-visible, input:focus-visible { outline: 3px solid #f1bd3e; outline-offset: 2px; }
.set { color: #116d3d; font-weight: 700; }
.expired { color: #b42318; }
.disabled { color: #8b98a8; }
.generated-code { position: fixed; inset: 0; z-index: 100; display: grid; place-items: center; padding: 1.5rem; background: rgb(23 32 51 / 45%); }
.generated-code > * { max-width: 26rem; }
.generated-code h2, .generated-code p { margin: 0; }
.generated-code p { margin-bottom: .8rem; color: #526070; }
.generated-code code { display: block; margin-bottom: 1rem; padding: .8rem 1rem; border: 2px dashed #2749c9; border-radius: .5rem; background: #f2f6ff; font-size: 1.6rem; letter-spacing: .3rem; text-align: center; }
@media (max-width: 720px) { .actions { min-width: 0; } }
</style>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'

import type { ManagedUser, ReportPermission } from '@/api/generated/types.gen'
import { useToast } from '@/app/toast'
import { useAuthStore } from '@/stores/auth'
import { createUser, deleteUser, listUsers, resetUserPassword, updateUser, UserManagementApiError } from './userManagementApi'

const emit = defineEmits<{ requestEdit: [] }>()
const auth = useAuthStore()
const toast = useToast()
const canManageUsers = computed(() => auth.currentUser?.permissions.includes('IAM_ADMIN') ?? false)
const users = ref<ManagedUser[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = 20
const total = ref(0)
const hasNext = ref(false)
const loading = ref(false)
const editorVisible = ref(false)
const resetVisible = ref(false)
const deleteVisible = ref(false)
const selected = ref<ManagedUser | null>(null)

const reports: Array<{ key: 'BUDGET' | 'CONTRACT' | 'INCIDENT' | 'OVERVIEW'; label: string; editable: boolean }> = [
  { key: 'BUDGET', label: '预算填报表', editable: true },
  { key: 'CONTRACT', label: '合同履约表', editable: true },
  { key: 'INCIDENT', label: '异常事项', editable: true },
  { key: 'OVERVIEW', label: '经营概览', editable: false },
]

const editor = reactive({
  username: '', displayName: '', password: '', confirmPassword: '', permissions: new Set<ReportPermission>(),
})
const reset = reactive({ password: '', confirmPassword: '' })
const editing = computed(() => selected.value !== null && editorVisible.value)
const allView = computed(() => reports.every((report) => editor.permissions.has(`${report.key}_VIEW` as ReportPermission)))
const allEdit = computed(() => reports.filter((report) => report.editable)
  .every((report) => editor.permissions.has(`${report.key}_EDIT` as ReportPermission)))

async function load(): Promise<void> {
  if (!canManageUsers.value || loading.value) return
  loading.value = true
  try {
    const result = await listUsers(keyword.value.trim(), page.value, pageSize)
    users.value = result.items
    total.value = result.total
    hasNext.value = result.hasNext
  } catch {
    toast.error('用户列表暂时无法读取。')
  } finally {
    loading.value = false
  }
}

function clearPasswords(): void {
  editor.password = ''
  editor.confirmPassword = ''
  reset.password = ''
  reset.confirmPassword = ''
}

function openCreate(): void {
  selected.value = null
  editor.username = ''
  editor.displayName = ''
  editor.permissions = new Set()
  clearPasswords()
  editorVisible.value = true
}

function openEdit(user: ManagedUser): void {
  selected.value = user
  editor.username = user.username
  editor.displayName = user.displayName
  editor.permissions = new Set(user.permissions)
  clearPasswords()
  editorVisible.value = true
}

function closeEditor(): void {
  editorVisible.value = false
  selected.value = null
  clearPasswords()
}

function setPermission(permission: ReportPermission, checked: boolean): void {
  const next = new Set(editor.permissions)
  const report = permission.replace(/_(VIEW|EDIT)$/, '')
  if (checked) next.add(permission)
  else next.delete(permission)
  if (permission.endsWith('_EDIT') && checked) next.add(`${report}_VIEW` as ReportPermission)
  if (permission.endsWith('_VIEW') && !checked && report !== 'OVERVIEW') next.delete(`${report}_EDIT` as ReportPermission)
  editor.permissions = next
}

function setAllView(checked: boolean): void {
  for (const report of reports) setPermission(`${report.key}_VIEW` as ReportPermission, checked)
}

function setAllEdit(checked: boolean): void {
  for (const report of reports.filter((item) => item.editable)) {
    setPermission(`${report.key}_EDIT` as ReportPermission, checked)
  }
}

function hasGrant(): boolean {
  const expiry = auth.currentUser?.editGrantExpiresAt
  return !!expiry && Date.parse(expiry) > Date.now()
}

function requireGrant(): boolean {
  if (hasGrant()) return true
  toast.error('请先启用编辑权限。')
  emit('requestEdit')
  return false
}

async function saveEditor(): Promise<void> {
  if (!editor.displayName.trim() || (!editing.value && !editor.username.trim())) {
    toast.error('请填写登录账号和用户姓名。')
    return
  }
  if (![...editor.permissions].some((permission) => permission.endsWith('_VIEW'))) {
    toast.error('请至少选择一项查看权限。')
    return
  }
  if (!requireGrant()) return
  loading.value = true
  try {
    if (selected.value) {
      await updateUser(selected.value.id, {
        displayName: editor.displayName.trim(), permissions: [...editor.permissions], version: selected.value.version,
      })
      toast.success('用户已更新。')
    } else {
      if (!editor.password || editor.password !== editor.confirmPassword) {
        toast.error('两次输入的密码不一致。')
        return
      }
      await createUser({
        username: editor.username.trim(), displayName: editor.displayName.trim(),
        password: editor.password, confirmPassword: editor.confirmPassword, permissions: [...editor.permissions],
      })
      toast.success('用户已创建。')
    }
    closeEditor()
    page.value = 1
    loading.value = false
    await load()
  } catch (reason) {
    toast.error(reason instanceof UserManagementApiError && reason.code === 'USERNAME_EXISTS'
      ? '登录账号已存在。' : '用户保存未完成。')
  } finally {
    loading.value = false
    clearPasswords()
  }
}

function openReset(user: ManagedUser): void {
  selected.value = user
  clearPasswords()
  resetVisible.value = true
}

async function submitReset(): Promise<void> {
  if (!selected.value || !requireGrant()) return
  if (!reset.password || reset.password !== reset.confirmPassword) {
    toast.error('两次输入的密码不一致。')
    return
  }
  loading.value = true
  try {
    await resetUserPassword(selected.value.id, {
      password: reset.password, confirmPassword: reset.confirmPassword, version: selected.value.version,
    })
    toast.success('密码已重置。')
    resetVisible.value = false
    selected.value = null
    loading.value = false
    await load()
  } catch {
    toast.error('密码重置未完成。')
  } finally {
    loading.value = false
    clearPasswords()
  }
}

function closeReset(): void {
  resetVisible.value = false
  selected.value = null
  clearPasswords()
}

function openDelete(user: ManagedUser): void {
  selected.value = user
  deleteVisible.value = true
}

async function confirmDelete(): Promise<void> {
  if (!selected.value || !requireGrant()) return
  loading.value = true
  try {
    await deleteUser(selected.value.id, selected.value.version)
    toast.success('用户已删除。')
    deleteVisible.value = false
    selected.value = null
    loading.value = false
    await load()
  } catch {
    toast.error('用户删除未完成。')
  } finally {
    loading.value = false
  }
}

async function search(): Promise<void> { page.value = 1; await load() }
async function resetSearch(): Promise<void> { keyword.value = ''; page.value = 1; await load() }
async function previousPage(): Promise<void> { if (page.value > 1) { page.value--; await load() } }
async function nextPage(): Promise<void> { if (hasNext.value) { page.value++; await load() } }

onMounted(() => { void load() })
</script>

<template>
  <main v-if="canManageUsers" data-testid="user-management-page" class="management-page" aria-labelledby="user-role-title">
    <header class="page-header">
      <div><p class="eyebrow">管理</p><h1 id="user-role-title">用户角色</h1></div>
      <button type="button" data-testid="create-user-open" class="primary" @click="openCreate">新增用户</button>
    </header>
    <form class="search-bar" @submit.prevent="search">
      <label>登录账号或姓名<input v-model="keyword" maxlength="160" /></label>
      <button type="submit">查询</button><button type="button" class="secondary" @click="resetSearch">重置</button>
    </form>
    <div class="data-table-wrap">
      <table class="data-table" data-testid="user-table">
        <thead><tr><th>序号</th><th>登录账号</th><th class="col-grow">用户姓名</th><th>用户角色</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="(user, index) in users" :key="user.id">
            <td>{{ (page - 1) * pageSize + index + 1 }}</td><td>{{ user.username }}</td><td class="col-grow">{{ user.displayName }}</td><td>{{ user.role }}</td>
            <td class="row-actions">
              <template v-if="user.manageable">
                <button type="button" class="link-button" :data-testid="`edit-user-${user.username}`" @click="openEdit(user)">编辑</button>
                <button type="button" class="link-button" :data-testid="`reset-user-${user.username}`" @click="openReset(user)">重置密码</button>
                <button type="button" class="link-button danger" :data-testid="`delete-user-${user.username}`" @click="openDelete(user)">删除</button>
              </template>
              <span v-else class="cell-muted">不可修改</span>
            </td>
          </tr>
          <tr v-if="!loading && users.length === 0"><td colspan="5" class="empty">暂无用户</td></tr>
        </tbody>
      </table>
    </div>
    <footer class="pager"><span>共 {{ total }} 条</span><button :disabled="page <= 1" @click="previousPage">上一页</button><span>第 {{ page }} 页</span><button :disabled="!hasNext" @click="nextPage">下一页</button></footer>

    <div v-if="editorVisible" data-testid="user-editor-dialog" class="dialog-backdrop" role="dialog" aria-modal="true" aria-labelledby="user-editor-title">
      <form class="dialog" @submit.prevent="saveEditor">
        <h2 id="user-editor-title">{{ editing ? '编辑用户' : '新增用户' }}</h2>
        <label>登录账号<input v-model="editor.username" :readonly="editing" required maxlength="128" /></label>
        <label>用户姓名<input v-model="editor.displayName" required maxlength="160" /></label>
        <label v-if="!editing">登录密码<input v-model="editor.password" type="password" required maxlength="1024" autocomplete="new-password" /></label>
        <label v-if="!editing">确认密码<input v-model="editor.confirmPassword" type="password" required maxlength="1024" autocomplete="new-password" /></label>
        <label>用户角色<span class="readonly-field">普通用户</span></label>
        <fieldset class="permission-matrix"><legend>报表权限配置</legend>
          <table><thead><tr><th>报表名称</th><th>查看</th><th>编辑</th></tr></thead><tbody>
            <tr><td>全选</td><td><input aria-label="查看权限全选" type="checkbox" :checked="allView" @change="setAllView(($event.target as HTMLInputElement).checked)" /></td><td><input aria-label="编辑权限全选" type="checkbox" :checked="allEdit" @change="setAllEdit(($event.target as HTMLInputElement).checked)" /></td></tr>
            <tr v-for="report in reports" :key="report.key"><td>{{ report.label }}</td><td><input :data-testid="`permission-${report.key}_VIEW`" type="checkbox" :checked="editor.permissions.has(`${report.key}_VIEW` as ReportPermission)" @change="setPermission(`${report.key}_VIEW` as ReportPermission, ($event.target as HTMLInputElement).checked)" /></td><td><input v-if="report.editable" :data-testid="`permission-${report.key}_EDIT`" type="checkbox" :checked="editor.permissions.has(`${report.key}_EDIT` as ReportPermission)" @change="setPermission(`${report.key}_EDIT` as ReportPermission, ($event.target as HTMLInputElement).checked)" /><span v-else>—</span></td></tr>
          </tbody></table>
        </fieldset>
        <div class="dialog-actions"><button type="button" class="secondary" @click="closeEditor">取消</button><button type="submit" class="primary" :disabled="loading">确定</button></div>
      </form>
    </div>

    <div v-if="resetVisible && selected" data-testid="reset-password-dialog" class="dialog-backdrop" role="dialog" aria-modal="true">
      <form class="dialog compact" @submit.prevent="submitReset"><h2>重置密码</h2><label>用户账号<span class="readonly-field">{{ selected.username }}</span></label><label>新密码<input v-model="reset.password" type="password" required maxlength="1024" autocomplete="new-password" /></label><label>确认新密码<input v-model="reset.confirmPassword" type="password" required maxlength="1024" autocomplete="new-password" /></label><div class="dialog-actions"><button type="button" data-testid="reset-password-cancel" class="secondary" @click="closeReset">取消</button><button type="submit" class="primary">确定</button></div></form>
    </div>

    <div v-if="deleteVisible && selected" data-testid="delete-user-dialog" class="dialog-backdrop" role="dialog" aria-modal="true">
      <section class="dialog compact"><h2>删除用户</h2><p>确定删除用户【{{ selected.displayName }}】吗？删除后该用户将无法登录系统，已填报的历史业务数据将继续保留。</p><div class="dialog-actions"><button type="button" class="secondary" @click="deleteVisible = false">取消</button><button type="button" class="danger-button" @click="confirmDelete">删除</button></div></section>
    </div>
  </main>
</template>

<style scoped>
.management-page { display: grid; gap: 24px; width: 100%; padding: 24px 28px 40px; color: var(--platform-ink); }
.page-header, .search-bar, .pager, .dialog-actions, .actions { display: flex; align-items: center; }
.page-header { justify-content: space-between; gap: 16px; }.page-header p, h1, h2, p { margin: 0; }.page-header h1 { font-size: 24px; font-weight: 700; }.eyebrow { color: var(--platform-blue); font-size: 13px; font-weight: 700; }
.search-bar { gap: 12px; padding: 20px 24px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); background: var(--platform-card); box-shadow: var(--platform-shadow); }.search-bar label { display: flex; align-items: center; gap: 8px; }
label { display: grid; gap: 6px; font-size: 13px; font-weight: 600; }input, .readonly-field { min-height: 36px; padding: 6px 10px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius-sm); font: inherit; }.readonly-field { box-sizing: border-box; background: #f8fafc; color: var(--platform-muted); font-weight: 400; }
button { min-height: 36px; padding: 6px 16px; border: 1px solid var(--platform-blue); border-radius: var(--platform-radius-sm); background: var(--platform-blue); color: #fff; cursor: pointer; font: inherit; font-weight: 600; }button:disabled { cursor: not-allowed; opacity: .5; }.secondary { border-color: var(--platform-line); background: #fff; color: #344d6e; }
.permission-matrix th, .permission-matrix td { padding: 9px 10px; border: 1px solid var(--platform-table-line); text-align: left; }.permission-matrix th { background: #f8fafc; font-weight: 700; }.link { min-height: auto; }
.pager { justify-content: flex-end; gap: 10px; }.error { color: var(--platform-danger); }
.dialog-backdrop { position: fixed; inset: 0; z-index: 100; display: grid; place-items: center; padding: 20px; background: rgb(14 24 42 / 42%); }.dialog { display: grid; gap: 13px; width: min(680px, 94vw); max-height: 90vh; overflow: auto; padding: 22px; border: 1px solid var(--platform-line); border-radius: 6px; background: #fff; box-shadow: 0 12px 36px rgb(0 0 0 / 20%); }.dialog.compact { width: min(460px, 94vw); }.dialog-actions { justify-content: flex-end; gap: 10px; }.permission-matrix { margin: 0; padding: 12px; border: 1px solid #c8cdd5; }.permission-matrix legend { padding: 0 6px; font-weight: 700; }.permission-matrix input { min-height: auto; }.permission-matrix th:not(:first-child), .permission-matrix td:not(:first-child) { width: 90px; text-align: center; }.danger-button { border-color: var(--platform-danger); background: var(--platform-danger); }
@media (max-width: 760px) { .management-page { padding: 14px; }.search-bar { align-items: stretch; flex-direction: column; }.search-bar label { align-items: stretch; flex-direction: column; }.actions { align-items: flex-start; flex-direction: column; } }
</style>

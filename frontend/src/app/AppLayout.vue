<script setup lang="ts">
import { computed, onErrorCaptured, ref, type Component } from 'vue'

import EditGrantDialog from '@/features/auth/EditGrantDialog.vue'
import DictionaryManagementPage from '@/features/admin/DictionaryManagementPage.vue'
import ImportJobsPage from '@/features/admin/ImportJobsPage.vue'
import YearManagementPage from '@/features/admin/YearManagementPage.vue'
import UserRoleManagementPage from '@/features/admin/UserRoleManagementPage.vue'
import AuditPage from '@/features/admin/AuditPage.vue'
import PaymentAllocationHistoryPage from '@/features/admin/PaymentAllocationHistoryPage.vue'
import EditGrantAdminPage from '@/features/admin/EditGrantAdminPage.vue'
import BudgetSheetPage from '@/features/budget/BudgetSheetPage.vue'
import ContractSheetPage from '@/features/contract/ContractSheetPage.vue'
import IncidentListPage from '@/features/incident/IncidentListPage.vue'
import OverviewPage from '@/features/overview/OverviewPage.vue'
import { useAuthStore } from '@/stores/auth'
import { canUseRoute, visibleNavigation, type ApplicationRouteId } from './permission'
import { applicationError, showApplicationError, type ApplicationRouter } from './router'
import { useEditGrant } from './useEditGrant'

const props = defineProps<{ router: ApplicationRouter }>()
const router = props.router
const auth = useAuthStore()
const permissions = computed(() => auth.currentUser?.permissions ?? [])
const navigation = computed(() => visibleNavigation(permissions.value, auth.currentUser?.roles ?? []))
const routeAllowed = computed(() => canUseRoute(props.router.currentRoute.value, permissions.value))
const editGrantDialogVisible = ref(false)
const loggingOut = ref(false)
const logoutError = ref('')
const { state: grantState } = useEditGrant()
const editGrantPermissions = new Set(['BUDGET_EDIT', 'CONTRACT_EDIT', 'INCIDENT_EDIT', 'YEAR_MANAGE', 'DICTIONARY_MANAGE', 'IAM_ADMIN'])
const canRequestEditGrant = computed(() => permissions.value.some((permission) => editGrantPermissions.has(permission)))
const route = computed(() => router.currentRoute.value)
const userInitial = computed(() => (auth.currentUser?.displayName ?? '').trim().charAt(0) || '·')
const isSheet = computed(() => route.value.id === 'budget' || route.value.id === 'contract')
const area = computed(() => isSheet.value || route.value.id === 'incidents' ? '业务数据填报'
  : navigation.value.management.some((item) => item.id === route.value.id) ? '管理' : '经营分析')
const icons: Partial<Record<ApplicationRouteId, string>> = { overview: '◫', budget: '▦', contract: '▤', incidents: '◇' }

const activePage = computed<Component | null>(() => {
  switch (props.router.currentRoute.value.id) {
    case 'overview': return OverviewPage
    case 'budget': return BudgetSheetPage
    case 'contract': return ContractSheetPage
    case 'incidents': return IncidentListPage
    case 'years': return YearManagementPage
    case 'dictionaries': return DictionaryManagementPage
    case 'users': return UserRoleManagementPage
    case 'audit': return AuditPage
    case 'imports': return ImportJobsPage
    case 'paymentAllocations': return PaymentAllocationHistoryPage
    case 'editGrants': return EditGrantAdminPage
    default: return null
  }
})

function navigate(id: ApplicationRouteId): void {
  props.router.navigate(id)
}

async function logout(): Promise<void> {
  if (loggingOut.value) return
  loggingOut.value = true
  logoutError.value = ''
  try {
    await auth.logout()
  } catch {
    logoutError.value = '退出登录未完成，请稍后重试。'
  } finally {
    loggingOut.value = false
  }
}

onErrorCaptured((error) => {
  showApplicationError(error)
  return false
})

</script>

<template>
  <div data-testid="app-shell" class="app-shell">
    <aside class="app-sidebar">
      <div class="app-brand"><span aria-hidden="true" class="app-logo">D</span><span>数智经营平台</span></div>
      <nav aria-label="主导航" class="app-navigation">
        <button v-if="route.id === 'home'" type="button" data-testid="welcome-navigation" aria-label="工作台" aria-current="page" @click="navigate('home')">
          <span aria-hidden="true">⌂</span><span>工作台</span>
        </button>
        <p v-if="navigation.primary.some((item) => item.id !== 'overview')" class="nav-title">业务数据填报</p>
        <button
          v-for="item in navigation.primary.filter((item) => item.id !== 'overview')"
          :key="item.id"
          type="button"
          :data-testid="`${item.id === 'contract' ? 'contract-sheet' : item.id === 'budget' ? 'budget-sheet' : item.id === 'incidents' ? 'incident' : 'reporting-overview'}-navigation`"
          :aria-label="item.label"
          :aria-current="route.id === item.id ? 'page' : undefined"
          @click="navigate(item.id)"
        ><span aria-hidden="true">{{ icons[item.id] }}</span><span>{{ item.label }}</span></button>
        <template v-if="navigation.primary.some((item) => item.id === 'overview')">
          <p class="nav-title">经营分析</p>
          <button type="button" data-testid="reporting-overview-navigation" aria-label="经营概览" :aria-current="route.id === 'overview' ? 'page' : undefined" @click="navigate('overview')">
            <span aria-hidden="true">{{ icons.overview }}</span><span>经营概览</span>
          </button>
        </template>
        <details v-if="navigation.management.length" data-testid="management-navigation" class="management-navigation">
          <summary><span aria-hidden="true">⚙</span><span>管理</span></summary>
          <div aria-label="管理导航" class="management-links">
            <button
              v-for="item in navigation.management"
              :key="item.id"
              type="button"
              :data-testid="`${item.id === 'years' ? 'year-management' : item.id === 'dictionaries' ? 'dictionary-management' : item.id === 'users' ? 'user-role-management' : item.id === 'audit' ? 'audit' : item.id === 'paymentAllocations' ? 'payment-allocation-history' : 'import-jobs'}-navigation`"
              :aria-label="item.label"
              :aria-current="route.id === item.id ? 'page' : undefined"
              @click="navigate(item.id)"
            >{{ item.label }}</button>
          </div>
        </details>
      </nav>
    </aside>
    <div class="app-main">
      <header class="app-header">
        <nav aria-label="面包屑" class="breadcrumb"><span>{{ area }}</span><span aria-hidden="true">/</span><strong aria-current="page">{{ route.label }}</strong></nav>
        <div class="session-actions">
          <span class="user-chip"><span class="user-avatar" aria-hidden="true">{{ userInitial }}</span><span class="user-name">{{ auth.currentUser?.displayName }}</span></span>
          <button v-if="canRequestEditGrant && !isSheet" type="button" data-testid="edit-grant-open" class="grant-pill" :class="{ 'grant-active': grantState === 'active' }" @click="editGrantDialogVisible = true"><span class="grant-dot" aria-hidden="true"></span>{{ grantState === 'active' ? '续期编辑' : '启用编辑' }}</button>
          <span class="session-divider" aria-hidden="true"></span>
          <button type="button" data-testid="session-logout" class="session-logout" :disabled="loggingOut" @click="logout"><svg viewBox="0 0 20 20" width="15" height="15" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M12 7V4.5a1 1 0 0 0-1-1H4.5a1 1 0 0 0-1 1v11a1 1 0 0 0 1 1H11a1 1 0 0 0 1-1V13" /><path d="M15 7l3 3-3 3" /><path d="M8.5 10H18" /></svg><span>{{ loggingOut ? '正在退出…' : '退出登录' }}</span></button>
        </div>
      </header>
      <p v-if="logoutError" class="session-error" role="alert">{{ logoutError }}</p>
      <main class="app-content">

    <section v-if="applicationError" data-testid="application-error-page" class="error-page" role="alert" aria-labelledby="application-error-title">
      <h2 id="application-error-title">操作未完成</h2>
      <p>{{ applicationError.message }}</p>
      <p>请求编号：{{ applicationError.requestId ?? '未提供' }}</p>
      <button type="button" class="platform-button" @click="router.replace('home')">返回工作台</button>
    </section>
    <section v-else-if="router.currentRoute.value.id === 'home'" data-testid="welcome-page" class="welcome-page" aria-labelledby="welcome-title">
      <h2 id="welcome-title">工作台</h2>
      <p>从侧栏选择可访问的业务或管理功能。</p>
    </section>
    <section v-else-if="!routeAllowed" data-testid="route-unavailable" class="error-page" role="status" aria-labelledby="route-unavailable-title">
      <h2 id="route-unavailable-title">当前页面不可用</h2>
      <p>当前账号没有访问此页面的权限。</p>
      <button type="button" class="platform-button" @click="router.replace('home')">返回工作台</button>
    </section>
    <component :is="activePage" v-else-if="activePage" @request-edit="editGrantDialogVisible = true" @manage-years="navigate('years')" />
      </main>
    </div>
    <EditGrantDialog v-if="editGrantDialogVisible" @close="editGrantDialogVisible = false" />
  </div>
</template>

<style scoped>
.app-shell { display: grid; grid-template-columns: 200px minmax(0, 1fr); min-height: 100vh; }
.app-sidebar { background: linear-gradient(180deg, #0f213e, #142e52); color: #b2c4d9; padding: 16px 12px; box-shadow: 2px 0 8px rgba(15,33,62,.06); }
.app-brand { display: flex; align-items: center; gap: 9px; padding: 6px 9px 20px; color: #fff; white-space: nowrap; font-size: 15px; font-weight: 700; letter-spacing: .03em; }
.app-logo { display: inline-grid; place-items: center; flex: 0 0 28px; height: 28px; border-radius: 7px; background: var(--platform-blue); }
.app-navigation, .management-links { display: grid; gap: 2px; }
.nav-title { color: #6d839f; font-size: 11px; font-weight: 550; text-transform: uppercase; letter-spacing: .5px; margin: 0; padding: 14px 10px 6px; }
.app-navigation button, .management-navigation summary { display: flex; align-items: center; gap: 10px; width: 100%; min-height: 38px; padding: 8px 10px; border: 0; border-radius: 7px; color: inherit; background: transparent; text-align: left; cursor: pointer; font-size: 13px; font-weight: 500; transition: background .12s; }
.app-navigation button:hover, .management-navigation summary:hover { background: #153054; }
.app-navigation button[aria-current="page"] { background: var(--platform-blue); color: #fff; font-weight: 650; }
.management-navigation summary { list-style: none; }
.management-links { margin: 2px 0 2px 12px; }
.app-header { min-height: 52px; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 0 20px; border-bottom: 1px solid var(--platform-line); color: var(--platform-muted); background: #fff; font-size: 12px; }
.breadcrumb { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.session-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.breadcrumb strong { color: var(--platform-ink); font-weight: 600; }
.user-chip { display: inline-flex; align-items: center; gap: 7px; padding: 3px 11px 3px 3px; border-radius: 999px; background: #eef2f8; color: var(--platform-ink); font-size: 13px; font-weight: 600; }
.user-avatar { display: inline-grid; place-items: center; width: 25px; height: 25px; border-radius: 50%; background: linear-gradient(135deg, #2f74e0, var(--platform-blue)); color: #fff; font-size: 12px; font-weight: 700; }
.session-divider { width: 1px; height: 20px; background: var(--platform-line); }
.grant-pill { display: inline-flex; align-items: center; gap: 6px; padding: 5px 12px; border: 1px solid var(--platform-line); border-radius: 999px; color: var(--platform-ink); background: #fff; font-size: 12px; font-weight: 600; cursor: pointer; transition: border-color .12s, background .12s, color .12s; }
.grant-pill:hover { border-color: var(--platform-blue); color: var(--platform-blue); background: var(--platform-tint); }
.grant-dot { width: 7px; height: 7px; border-radius: 50%; background: #b4c0d2; }
.grant-active { border-color: #bfe6d4; background: #e9f8f1; color: #0c6e40; }
.grant-active .grant-dot { background: #17a673; }
.grant-active:hover { border-color: #17a673; color: #0c6e40; background: #d9f2e6; }
.session-logout { display: inline-flex; align-items: center; gap: 5px; padding: 5px 10px; border: 0; border-radius: var(--platform-radius-sm); background: transparent; color: var(--platform-muted); font-size: 12px; font-weight: 500; cursor: pointer; transition: background .12s, color .12s; }
.session-logout:hover { background: #fbe8e5; color: var(--platform-danger); }
.session-logout:disabled { cursor: wait; opacity: .65; }
.session-error { margin: 0; padding: 6px 20px; border-bottom: 1px solid #f3c7c3; background: #fff4f2; color: var(--platform-danger); font-size: 12px; }
.app-content { min-width: 0; }
.welcome-page h2, .welcome-page p, .error-page h2, .error-page p { margin: 0; }
.welcome-page, .error-page { display: grid; gap: .5rem; max-width: 72rem; margin: 0 auto; padding: 2rem; }
.error-page { max-width: 52rem; border-left: 4px solid var(--platform-danger); color: #6f1d16; }
.error-page button { justify-self: start; }
@media (max-width: 850px) {
  .app-shell { grid-template-columns: 56px minmax(0, 1fr); }
  .app-sidebar { padding: 12px 5px; }
  .app-brand { padding: 6px 5px 14px; }
  .app-brand > span + span, .nav-title, .app-navigation button > span + span, .management-navigation summary > span + span { display: none; }
  .app-navigation button, .management-navigation summary { justify-content: center; padding-inline: 3px; }
  .management-links { margin-left: 0; font-size: 11px; }
  .app-header { padding: 8px 12px; }
}
</style>

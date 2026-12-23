export type ApplicationRouteId =
  | 'home'
  | 'overview'
  | 'budget'
  | 'contract'
  | 'incidents'
  | 'years'
  | 'dictionaries'
  | 'users'
  | 'audit'
  | 'imports'
  | 'paymentAllocations'
  | 'editGrants'

export interface ApplicationRoute {
  id: ApplicationRouteId
  path: string
  label: string
  requiredAnyPermission?: readonly string[]
}

export interface VisibleNavigation {
  primary: ApplicationRoute[]
  management: ApplicationRoute[]
}

export const applicationRoutes: readonly ApplicationRoute[] = [
  { id: 'home', path: '/', label: '工作台' },
  { id: 'overview', path: '/overview', label: '经营概览', requiredAnyPermission: ['OVERVIEW_VIEW'] },
  { id: 'budget', path: '/budget', label: '预算填报', requiredAnyPermission: ['BUDGET_VIEW'] },
  { id: 'contract', path: '/contract', label: '合同履约表', requiredAnyPermission: ['CONTRACT_VIEW'] },
  { id: 'incidents', path: '/incidents', label: '异常事项', requiredAnyPermission: ['INCIDENT_VIEW'] },
  { id: 'years', path: '/admin/years', label: '年度', requiredAnyPermission: ['YEAR_MANAGE'] },
  { id: 'dictionaries', path: '/admin/dictionaries', label: '字典', requiredAnyPermission: ['DICTIONARY_MANAGE'] },
  { id: 'users', path: '/admin/users', label: '用户角色', requiredAnyPermission: ['IAM_ADMIN'] },
  { id: 'audit', path: '/admin/audit', label: '审计', requiredAnyPermission: ['IAM_ADMIN'] },
  { id: 'imports', path: '/admin/imports', label: '导入任务', requiredAnyPermission: ['IAM_ADMIN'] },
  { id: 'paymentAllocations', path: '/admin/payment-allocations', label: '历史支付分摊', requiredAnyPermission: ['IAM_ADMIN'] },
  { id: 'editGrants', path: '/admin/edit-grants', label: '编辑授权', requiredAnyPermission: ['EDIT_GRANT_MANAGE'] },
]

const routeById = new Map(applicationRoutes.map((route) => [route.id, route]))

export function routeForId(id: ApplicationRouteId): ApplicationRoute {
  const route = routeById.get(id)
  if (!route) throw new Error(`Unknown application route: ${id}`)
  return route
}

export function canUseRoute(route: ApplicationRoute, permissions: readonly string[]): boolean {
  return !route.requiredAnyPermission || route.requiredAnyPermission.some((permission) => permissions.includes(permission))
}

export function landingRoute(permissions: readonly string[]): ApplicationRouteId {
  if (permissions.includes('BUDGET_EDIT') && permissions.includes('BUDGET_VIEW')) return 'budget'
  if (permissions.includes('CONTRACT_EDIT') && permissions.includes('CONTRACT_VIEW')) return 'contract'
  if (permissions.includes('INCIDENT_EDIT') && permissions.includes('INCIDENT_VIEW')) return 'incidents'
  return canUseRoute(routeForId('overview'), permissions) ? 'overview' : 'home'
}

/**
 * Navigation visibility is only a usability aid. API authorization, scope enforcement, and edit
 * grants remain enforced by the server for every request, including requests made outside this UI.
 */
export function visibleNavigation(
  permissions: readonly string[],
  roles: readonly string[] = [],
): VisibleNavigation {
  const byId = (id: ApplicationRouteId) => routeForId(id)
  const visible = (id: ApplicationRouteId) => canUseRoute(byId(id), permissions)
  const isPlatformAdministrator = roles.includes('PLATFORM_ADMIN')

  return {
    primary: (['overview', 'budget', 'contract', 'incidents'] as const).filter(visible).map(byId),
    management: isPlatformAdministrator
      ? (['years', 'dictionaries', 'users', 'audit', 'imports', 'paymentAllocations', 'editGrants'] as const).filter(visible).map(byId)
      : [],
  }
}

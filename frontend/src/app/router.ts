import { readonly, shallowRef, type ShallowRef } from 'vue'

import { useConfirm } from './confirm'
import { applicationRoutes, routeForId, type ApplicationRoute, type ApplicationRouteId } from './permission'

export interface ApplicationError {
  message: string
  requestId: string | null
}

const defaultRoute = routeForId('home')
const draftLeaveMessage = '当前页面有未保存草稿。请先保存，或确认放弃草稿后离开。'
let unsavedChanges: (() => boolean) | null = null

export const applicationError = shallowRef<ApplicationError | null>(null)

function routeForPath(path: string): ApplicationRoute {
  return applicationRoutes.find((route) => route.path === path) ?? defaultRoute
}

async function confirmDraftDiscard(): Promise<boolean> {
  if (!unsavedChanges?.()) return true
  return useConfirm().ask(draftLeaveMessage, { title: '有未保存的草稿', confirmText: '放弃草稿并离开', cancelText: '留在当前页', tone: 'danger' })
}

/**
 * Registers the active page's in-memory draft probe. It deliberately retains no draft content and
 * uses the browser's native reload confirmation rather than browser storage.
 */
export function registerUnsavedChangesGuard(hasUnsavedChanges: () => boolean): () => void {
  unsavedChanges = hasUnsavedChanges
  return () => {
    if (unsavedChanges === hasUnsavedChanges) unsavedChanges = null
  }
}

window.addEventListener('beforeunload', (event) => {
  if (!unsavedChanges?.()) return
  event.preventDefault()
  event.returnValue = ''
})

function safeRequestId(error: unknown): string | null {
  if (typeof error !== 'object' || error === null) return null
  const candidate = error as { requestId?: unknown; problem?: { requestId?: unknown } }
  const requestId = candidate.problem?.requestId ?? candidate.requestId
  return typeof requestId === 'string' && /^[A-Za-z0-9._-]{1,128}$/.test(requestId) ? requestId : null
}

/** Error details are intentionally generic; only a validated request ID is safe to share with support. */
export function showApplicationError(error: unknown = null): void {
  applicationError.value = {
    message: '当前操作暂时无法完成。请稍后重试；如需支持，请提供请求编号。',
    requestId: safeRequestId(error),
  }
}

export function clearApplicationError(): void {
  applicationError.value = null
}

export interface ApplicationRouter {
  currentRoute: Readonly<ShallowRef<ApplicationRoute>>
  navigate: (id: ApplicationRouteId) => Promise<boolean>
  replace: (id: ApplicationRouteId) => Promise<boolean>
  destroy: () => void
}

export function createApplicationRouter(): ApplicationRouter {
  const currentRoute = shallowRef(routeForPath(window.location.pathname))
  let currentPath = currentRoute.value.path

  async function change(id: ApplicationRouteId, replace: boolean): Promise<boolean> {
    const next = routeForId(id)
    if (next.path === currentPath) return true
    if (!await confirmDraftDiscard()) return false
    if (replace) window.history.replaceState({}, '', next.path)
    else window.history.pushState({}, '', next.path)
    currentPath = next.path
    currentRoute.value = next
    clearApplicationError()
    return true
  }

  async function onPopState(): Promise<void> {
    const next = routeForPath(window.location.pathname)
    if (next.path === currentPath) return
    if (!await confirmDraftDiscard()) {
      window.history.pushState({}, '', currentPath)
      return
    }
    currentPath = next.path
    currentRoute.value = next
    clearApplicationError()
  }

  window.addEventListener('popstate', onPopState)

  return {
    currentRoute: readonly(currentRoute),
    navigate: (id) => change(id, false),
    replace: (id) => change(id, true),
    destroy: () => window.removeEventListener('popstate', onPopState),
  }
}

import { afterEach, describe, expect, it, vi } from 'vitest'

import { useConfirm } from './confirm'
import { landingRoute, visibleNavigation } from './permission'
import { applicationError, clearApplicationError, createApplicationRouter, registerUnsavedChangesGuard, showApplicationError } from './router'

afterEach(() => {
  vi.restoreAllMocks()
  if (useConfirm().state.open) useConfirm().respond(false)
  window.history.replaceState({}, '', '/')
})

describe('application navigation', () => {
  it('lands incident-only editors on incidents and requires independent overview access for readers', () => {
    expect(landingRoute(['INCIDENT_VIEW', 'INCIDENT_EDIT'])).toBe('incidents')
    expect(landingRoute(['INCIDENT_VIEW'])).toBe('home')
    expect(landingRoute(['INCIDENT_VIEW', 'OVERVIEW_VIEW'])).toBe('overview')
  })

  it('hides write and dictionary destinations from a view-only leader', () => {
    const navigation = visibleNavigation(['BUDGET_VIEW', 'CONTRACT_VIEW', 'INCIDENT_VIEW', 'OVERVIEW_VIEW'])

    expect(navigation.primary.map((item) => item.id)).toEqual(['overview', 'budget', 'contract', 'incidents'])
    expect(navigation.management.map((item) => item.id)).toEqual([])
  })

  it('keeps management destinations limited to their matching permissions', () => {
    const navigation = visibleNavigation(['YEAR_MANAGE', 'CONTRACT_EDIT'], ['PLATFORM_ADMIN'])

    expect(navigation.management.map((item) => item.id)).toEqual(['years'])
    expect(navigation.management.map((item) => item.id)).not.toContain('dictionaries')
  })

  it('exposes historical payment allocation management only to platform administrators', () => {
    expect(visibleNavigation(['IAM_ADMIN'], ['PLATFORM_ADMIN']).management.map((item) => item.id))
      .toContain('paymentAllocations')
    expect(visibleNavigation(['BUDGET_VIEW', 'BUDGET_EDIT', 'CONTRACT_VIEW']).management.map((item) => item.id))
      .not.toContain('paymentAllocations')
  })

  it('hides every management destination from an ordinary user even when a legacy permission remains', () => {
    const navigation = visibleNavigation(['YEAR_MANAGE', 'DICTIONARY_MANAGE', 'IAM_ADMIN'], ['PLATFORM_USER'])

    expect(navigation.management).toEqual([])
  })

  it('cancels in-app navigation when the user declines to discard an unsaved draft', async () => {
    const router = createApplicationRouter()
    const unregister = registerUnsavedChangesGuard(() => true)
    const confirm = useConfirm()

    const moved = router.navigate('budget')
    expect(confirm.state.open).toBe(true)
    expect(confirm.state.message).toContain('未保存草稿')
    confirm.respond(false)

    expect(await moved).toBe(false)
    expect(router.currentRoute.value.id).toBe('home')
    unregister()
  })

  it('allows navigation after the user explicitly confirms draft discard', async () => {
    const router = createApplicationRouter()
    const unregister = registerUnsavedChangesGuard(() => true)
    const confirm = useConfirm()

    const moved = router.navigate('budget')
    confirm.respond(true)

    expect(await moved).toBe(true)
    expect(router.currentRoute.value.id).toBe('budget')
    expect(window.location.pathname).toBe('/budget')
    unregister()
  })

  it('shows a server request ID but not raw problem details on the global error page', () => {
    showApplicationError({ problem: { requestId: 'req-9cba' }, detail: 'sensitive detail' })

    expect(applicationError.value).toEqual({
      message: '当前操作暂时无法完成。请稍后重试；如需支持，请提供请求编号。',
      requestId: 'req-9cba',
    })
    clearApplicationError()
  })
})

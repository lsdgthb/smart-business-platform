import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import App from './App.vue'

let pinia: Pinia

beforeEach(() => {
  window.history.replaceState({}, '', '/')
  pinia = createPinia()
  setActivePinia(pinia)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{}', { status: 401 })))
})

it('renders the login shell when no session exists', async () => {
  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()
  expect(wrapper.get('[data-testid="login-title"]').text()).toContain('登录')
})

it('shows only permitted administration navigation and mounts the selected management page', async () => {
  const fetch = vi.fn((path: string) => {
    if (path === '/api/v1/auth/me') {
      return Promise.resolve(new Response(JSON.stringify({
        userId: '11111111-1111-1111-1111-111111111111', displayName: 'Manager', roles: ['PLATFORM_ADMIN'],
        permissions: ['YEAR_MANAGE'],
        dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
        editGrantExpiresAt: null,
      })))
    }
    if (path === '/api/v1/fiscal-years') {
      return Promise.resolve(new Response(JSON.stringify([])))
    }
    return Promise.resolve(new Response('{}', { status: 404 }))
  })
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()

  expect(wrapper.get('[data-testid="year-management-navigation"]').text()).toContain('年度')
  expect(wrapper.find('[data-testid="dictionary-management-navigation"]').exists()).toBe(false)
  await wrapper.get('[data-testid="year-management-navigation"]').trigger('click')
  await flushPromises()

  expect(wrapper.find('[data-testid="year-management"]').exists()).toBe(true)
  expect(wrapper.find('[data-testid="dictionary-management"]').exists()).toBe(false)
})

it('opens dictionary management from DICTIONARY_MANAGE navigation', async () => {
  const fetch = vi.fn((path: string) => {
    if (path === '/api/v1/auth/me') {
      return Promise.resolve(new Response(JSON.stringify({
        userId: '33333333-3333-3333-3333-333333333333', displayName: 'Dictionary manager', roles: ['PLATFORM_ADMIN'],
        permissions: ['DICTIONARY_MANAGE'],
        dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
        editGrantExpiresAt: null,
      })))
    }
    if (path === '/api/v1/admin/dictionaries/BUDGET_CATEGORY/items') {
      return Promise.resolve(new Response(JSON.stringify([])))
    }
    return Promise.resolve(new Response('{}', { status: 404 }))
  })
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()
  await wrapper.get('[data-testid="dictionary-management-navigation"]').trigger('click')
  await flushPromises()

  expect(wrapper.find('[data-testid="dictionary-management"]').exists()).toBe(true)
  expect(wrapper.find('[data-testid="year-management"]').exists()).toBe(false)
})

it('opens the incident list from INCIDENT_VIEW navigation', async () => {
  const fetch = vi.fn((path: string) => {
    if (path === '/api/v1/auth/me') {
      return Promise.resolve(new Response(JSON.stringify({
        userId: '44444444-4444-4444-4444-444444444444', displayName: 'Incident reader', roles: [],
        permissions: ['INCIDENT_VIEW'],
        dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
        editGrantExpiresAt: null,
      })))
    }
    if (path === '/api/v1/fiscal-years') return Promise.resolve(new Response(JSON.stringify([])))
    if (path.startsWith('/api/v1/incidents?')) return Promise.resolve(new Response(JSON.stringify({ items: [] })))
    if (path.includes('/api/v1/dictionaries/')) return Promise.resolve(new Response(JSON.stringify([])))
    return Promise.resolve(new Response('{}', { status: 404 }))
  })
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()
  await wrapper.get('[data-testid="incident-navigation"]').trigger('click')
  await flushPromises()

  expect(wrapper.find('[data-testid="incident-list"]').exists()).toBe(true)
})

it('opens the reporting overview when the independent overview permission is granted', async () => {
  const fetch = vi.fn((path: string) => {
    if (path === '/api/v1/auth/me') {
      return Promise.resolve(new Response(JSON.stringify({
        userId: '55555555-5555-5555-5555-555555555555', displayName: 'Reporting reader', roles: [],
        permissions: ['CONTRACT_VIEW', 'OVERVIEW_VIEW'],
        dataScope: { kind: 'DEPARTMENT', departmentIds: ['11111111-1111-1111-1111-111111111111'], businessGroupIds: [], ownerIds: [] },
        editGrantExpiresAt: null,
      })))
    }
    if (path.startsWith('/api/v1/reporting/overview?year=')) {
      return Promise.resolve(new Response(JSON.stringify({ year: 2026, asOf: '2026-12-08T10:00:00Z', scope: { kind: 'DEPARTMENT', departmentIds: [], businessGroupIds: [], ownerIds: [] }, metrics: [] })))
    }
    return Promise.resolve(new Response('{}', { status: 404 }))
  })
  vi.stubGlobal('fetch', fetch)

  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()
  expect(wrapper.get('[data-testid="reporting-overview-navigation"]').text()).toContain('经营概览')
  await wrapper.get('[data-testid="reporting-overview-navigation"]').trigger('click')
  await flushPromises()

  expect(wrapper.find('[data-testid="overview-page"]').exists()).toBe(true)
})

it('does not expose administration navigation to a user without management permissions', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
    userId: '22222222-2222-2222-2222-222222222222', displayName: 'Reader', roles: [], permissions: [],
    dataScope: { kind: 'NONE', departmentIds: [], businessGroupIds: [], ownerIds: [] }, editGrantExpiresAt: null,
  }))))

  const wrapper = mount(App, { global: { plugins: [pinia] } })
  await flushPromises()

  expect(wrapper.find('[data-testid="year-management-navigation"]').exists()).toBe(false)
  expect(wrapper.find('[data-testid="dictionary-management-navigation"]').exists()).toBe(false)
  expect(wrapper.find('[data-testid="welcome-page"]').exists()).toBe(true)
})

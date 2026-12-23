import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import UserRoleManagementPage from './UserRoleManagementPage.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

const administrator = {
  id: '11111111-1111-1111-1111-111111111111', username: 'admin', displayName: '平台管理员',
  role: '管理员', permissions: ['BUDGET_VIEW'], manageable: false, version: '2',
}
const ordinaryUser = {
  id: '22222222-2222-2222-2222-222222222222', username: 'zhangsan', displayName: '张三',
  role: '普通用户', permissions: ['CONTRACT_VIEW', 'CONTRACT_EDIT'], manageable: true, version: '4',
}

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().currentUser = {
    userId: administrator.id, displayName: administrator.displayName, roles: ['PLATFORM_ADMIN'], permissions: ['IAM_ADMIN'],
    dataScope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
    editGrantExpiresAt: '2099-12-19T12:00:00Z',
  }
})

it('renders the real paged user table and protects administrator rows', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
    items: [administrator, ordinaryUser], page: 1, pageSize: 20, total: 2, hasNext: false,
  }))))

  const wrapper = mount(UserRoleManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()

  expect(wrapper.get('[data-testid="user-management-page"]').text()).toContain('新增用户')
  expect(wrapper.get('[data-testid="user-table"]').text()).toContain('zhangsan')
  expect(wrapper.find('[data-testid="edit-user-admin"]').exists()).toBe(false)
  expect(wrapper.get('[data-testid="edit-user-zhangsan"]')).toBeTruthy()
  expect(wrapper.get('[data-testid="reset-user-zhangsan"]')).toBeTruthy()
  expect(wrapper.get('[data-testid="delete-user-zhangsan"]')).toBeTruthy()
})

it('shows only the fixed ordinary role and report permission matrix', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
    items: [], page: 1, pageSize: 20, total: 0, hasNext: false,
  }))))
  const wrapper = mount(UserRoleManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.get('[data-testid="create-user-open"]').trigger('click')

  const dialog = wrapper.get('[data-testid="user-editor-dialog"]')
  expect(dialog.text()).toContain('普通用户')
  expect(dialog.text()).toContain('经营概览')
  expect(dialog.text()).not.toContain('部门')
  expect(dialog.text()).not.toContain('数据范围')
  expect(dialog.find('[data-testid="permission-OVERVIEW_VIEW"]').exists()).toBe(true)
  expect(dialog.find('[data-testid="permission-OVERVIEW_EDIT"]').exists()).toBe(false)

  await dialog.get('[data-testid="permission-BUDGET_EDIT"]').setValue(true)
  expect((dialog.get('[data-testid="permission-BUDGET_VIEW"]').element as HTMLInputElement).checked).toBe(true)
  await dialog.get('[data-testid="permission-BUDGET_VIEW"]').setValue(false)
  expect((dialog.get('[data-testid="permission-BUDGET_EDIT"]').element as HTMLInputElement).checked).toBe(false)
})

it('opens password reset and exact delete confirmation without displaying a password', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
    items: [ordinaryUser], page: 1, pageSize: 20, total: 1, hasNext: false,
  }))))
  const wrapper = mount(UserRoleManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.get('[data-testid="reset-user-zhangsan"]').trigger('click')
  expect(wrapper.get('[data-testid="reset-password-dialog"]').text()).toContain('zhangsan')
  expect(wrapper.get('[data-testid="reset-password-dialog"]').text()).not.toContain('bcrypt')
  await wrapper.get('[data-testid="reset-password-cancel"]').trigger('click')

  await wrapper.get('[data-testid="delete-user-zhangsan"]').trigger('click')
  expect(wrapper.get('[data-testid="delete-user-dialog"]').text())
    .toContain('确定删除用户【张三】吗？删除后该用户将无法登录系统，已填报的历史业务数据将继续保留。')
})

it('refreshes the first page immediately after creating a user', async () => {
  const created = { ...ordinaryUser, username: 'newuser', displayName: '新用户', version: '0' }
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ items: [], page: 1, pageSize: 20, total: 0, hasNext: false })))
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'csrf', headerName: 'X-XSRF-TOKEN' })))
    .mockResolvedValueOnce(new Response(JSON.stringify(created), { status: 201 }))
    .mockResolvedValueOnce(new Response(JSON.stringify({ items: [created], page: 1, pageSize: 20, total: 1, hasNext: false })))
  vi.stubGlobal('fetch', fetch)
  const wrapper = mount(UserRoleManagementPage, { global: { plugins: [pinia] } })
  await flushPromises()

  await wrapper.get('[data-testid="create-user-open"]').trigger('click')
  const dialog = wrapper.get('[data-testid="user-editor-dialog"]')
  const textInputs = dialog.findAll('input').filter((input) => input.attributes('type') !== 'checkbox')
  await textInputs[0]!.setValue('newuser')
  await textInputs[1]!.setValue('新用户')
  await textInputs[2]!.setValue('123456')
  await textInputs[3]!.setValue('123456')
  expect(textInputs[2]!.attributes('minlength')).toBeUndefined()
  await dialog.get('[data-testid="permission-BUDGET_VIEW"]').setValue(true)
  await dialog.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(fetch).toHaveBeenCalledTimes(4)
  expect(wrapper.get('[data-testid="user-table"]').text()).toContain('newuser')
})

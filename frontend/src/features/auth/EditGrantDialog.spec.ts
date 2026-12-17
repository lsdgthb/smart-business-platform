import { createPinia, setActivePinia, type Pinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

import EditGrantDialog from './EditGrantDialog.vue'
import { useAuthStore } from '@/stores/auth'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
})

it('submits a temporary password then clears it and closes after a successful grant', async () => {
  const auth = useAuthStore()
  const grantEdit = vi.spyOn(auth, 'grantEdit').mockResolvedValue()
  const wrapper = mount(EditGrantDialog, { global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="edit-grant-password"]').setValue('test-password')
  await wrapper.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(wrapper.get('[data-testid="edit-grant-dialog"]').attributes()).toMatchObject({ role: 'dialog', 'aria-modal': 'true' })
  expect(wrapper.get('[data-testid="edit-grant-password"]').attributes()).toMatchObject({ type: 'password', autocomplete: 'current-password' })
  expect(grantEdit).toHaveBeenCalledWith('test-password')
  expect((wrapper.get('[data-testid="edit-grant-password"]').element as HTMLInputElement).value).toBe('')
  expect(wrapper.emitted('close')).toHaveLength(1)
})

it('keeps the dialog open while an edit-grant request is in flight', async () => {
  const auth = useAuthStore()
  let resolveGrant: (() => void) | undefined
  const grantPromise = new Promise<void>((resolve) => {
    resolveGrant = resolve
  })
  vi.spyOn(auth, 'grantEdit').mockReturnValue(grantPromise)
  const wrapper = mount(EditGrantDialog, { global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="edit-grant-password"]').setValue('test-password')
  await wrapper.get('form').trigger('submit.prevent')

  expect(wrapper.get('[data-testid="edit-grant-submit"]').attributes('disabled')).toBeDefined()
  expect(wrapper.get('[data-testid="edit-grant-status"]').text()).toContain('正在验证编辑授权')
  await wrapper.get('[data-testid="edit-grant-dialog"]').trigger('keydown.esc')
  await wrapper.get('button[type="button"]').trigger('click')
  expect(wrapper.emitted('close')).toBeUndefined()
  expect(wrapper.find('[data-testid="edit-grant-dialog"]').exists()).toBe(true)

  resolveGrant?.()
  await flushPromises()
  expect(wrapper.emitted('close')).toHaveLength(1)
})

it('renders a safe alert and clears the password after a failed grant', async () => {
  const auth = useAuthStore()
  vi.spyOn(auth, 'grantEdit').mockRejectedValue(new Error('操作过于频繁，请稍后再试。'))
  const wrapper = mount(EditGrantDialog, { global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="edit-grant-password"]').setValue('test-password')
  await wrapper.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(wrapper.get('[data-testid="edit-grant-status"]').attributes('role')).toBe('alert')
  expect(wrapper.get('[data-testid="edit-grant-status"]').text()).toContain('操作过于频繁')
  expect((wrapper.get('[data-testid="edit-grant-password"]').element as HTMLInputElement).value).toBe('')
  expect(wrapper.emitted('close')).toBeUndefined()
})

it('clears the password when cancelled or unmounted', async () => {
  const wrapper = mount(EditGrantDialog, { global: { plugins: [pinia] } })
  const password = wrapper.get('[data-testid="edit-grant-password"]')

  await password.setValue('test-password')
  await wrapper.get('button[type="button"]').trigger('click')
  expect((password.element as HTMLInputElement).value).toBe('')
  expect(wrapper.emitted('close')).toHaveLength(1)

  await password.setValue('test-password')
  wrapper.unmount()
  expect((password.element as HTMLInputElement).value).toBe('')
})

it('does not display an unsafe error value', async () => {
  const auth = useAuthStore()
  vi.spyOn(auth, 'grantEdit').mockRejectedValue(new Error('test-password should not be displayed'))
  const wrapper = mount(EditGrantDialog, { global: { plugins: [pinia] } })

  await wrapper.get('[data-testid="edit-grant-password"]').setValue('test-password')
  await wrapper.get('form').trigger('submit.prevent')
  await flushPromises()

  expect(wrapper.get('[data-testid="edit-grant-status"]').text()).not.toContain('test-password')
})

import { onScopeDispose, ref, watch } from 'vue'

import { useAuthStore } from '@/stores/auth'

export type EditGrantState = 'inactive' | 'active' | 'expired'

export function useEditGrant() {
  const auth = useAuthStore()
  const state = ref<EditGrantState>('inactive')
  let timer: number | undefined

  function hasActiveGrant(): boolean {
    return Date.parse(auth.currentUser?.editGrantExpiresAt ?? '') > Date.now()
  }

  function sync(): void {
    window.clearTimeout(timer)
    const deadline = Date.parse(auth.currentUser?.editGrantExpiresAt ?? '')
    const remaining = deadline - Date.now()
    state.value = !Number.isFinite(remaining) ? 'inactive' : remaining > 0 ? 'active' : 'expired'
    if (remaining > 0) timer = window.setTimeout(sync, Math.min(remaining, 2_147_483_647))
  }

  watch(() => auth.currentUser?.editGrantExpiresAt, sync, { immediate: true })
  window.addEventListener('focus', sync)
  onScopeDispose(() => {
    window.clearTimeout(timer)
    window.removeEventListener('focus', sync)
  })

  return { state, hasActiveGrant }
}

import { reactive } from 'vue'

export interface ConfirmState {
  open: boolean
  title: string
  message: string
  confirmText: string
  cancelText: string
  tone: 'danger' | 'default'
  resolve?: (value: boolean) => void
}

const state = reactive<ConfirmState>({
  open: false,
  title: '',
  message: '',
  confirmText: '确定',
  cancelText: '取消',
  tone: 'default',
  resolve: undefined,
})

export interface ConfirmOptions {
  title?: string
  confirmText?: string
  cancelText?: string
  tone?: 'danger' | 'default'
}

export interface ConfirmApi {
  state: ConfirmState
  ask: (message: string, options?: ConfirmOptions) => Promise<boolean>
  respond: (value: boolean) => void
}

/** Global promise-based confirm dialog singleton, rendered by <ConfirmDialog/>. */
export function useConfirm(): ConfirmApi {
  return {
    state,
    ask: (message, options) => new Promise<boolean>((resolve) => {
      if (state.resolve) state.resolve(false)
      state.title = options?.title ?? '确认操作'
      state.message = message
      state.confirmText = options?.confirmText ?? '确定'
      state.cancelText = options?.cancelText ?? '取消'
      state.tone = options?.tone ?? 'default'
      state.resolve = resolve
      state.open = true
    }),
    respond: (value) => {
      state.open = false
      const pending = state.resolve
      state.resolve = undefined
      pending?.(value)
    },
  }
}

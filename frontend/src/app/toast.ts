import { reactive } from 'vue'

export type ToastKind = 'success' | 'error' | 'info'

export interface ToastItem {
  id: number
  kind: ToastKind
  text: string
}

const state = reactive<{ items: ToastItem[] }>({ items: [] })
const timers = new Map<number, ReturnType<typeof setTimeout>>()
let sequence = 0

function dismiss(id: number): void {
  const index = state.items.findIndex((item) => item.id === id)
  if (index >= 0) state.items.splice(index, 1)
  const timer = timers.get(id)
  if (timer) {
    clearTimeout(timer)
    timers.delete(id)
  }
}

function push(kind: ToastKind, text: string, duration?: number): number {
  const id = ++sequence
  state.items.push({ id, kind, text })
  const ms = duration ?? (kind === 'error' ? 6000 : 3200)
  if (ms > 0) timers.set(id, setTimeout(() => dismiss(id), ms))
  return id
}

export interface ToastApi {
  items: ToastItem[]
  success: (text: string, duration?: number) => number
  error: (text: string, duration?: number) => number
  info: (text: string, duration?: number) => number
  dismiss: (id: number) => void
  clear: () => void
}

/** Global, framework-free toast singleton. Import anywhere; the <ToastHost/> renders it. */
export function useToast(): ToastApi {
  return {
    items: state.items,
    success: (text, duration) => push('success', text, duration),
    error: (text, duration) => push('error', text, duration),
    info: (text, duration) => push('info', text, duration),
    dismiss,
    clear: () => { for (const id of [...timers.keys()]) dismiss(id); state.items.splice(0) },
  }
}

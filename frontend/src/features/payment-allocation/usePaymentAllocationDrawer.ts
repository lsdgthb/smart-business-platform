import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import type {
  PaymentAllocationItem,
  PaymentAllocationRequest,
  PaymentAllocationSourceOption,
  PaymentAllocationSourceView,
  PaymentAllocationTargetOption,
  PaymentAllocationTargetAllocation,
  PaymentAllocationTargetView,
} from '@/api/generated/types.gen'
import { formatCents, formatYuanAmount, parseToCents } from '@/utils/money'
import {
  fetchPaymentAllocationSource,
  fetchPaymentAllocationTarget,
  listPaymentAllocationSources,
  listPaymentAllocationTargets,
  PaymentAllocationApiError,
  savePaymentAllocation,
} from './paymentAllocationApi'

export type PaymentAllocationContext =
  | { side: 'source'; contractYear: number; executionLineId: string }
  | { side: 'target'; budgetYear: number; detailId: string }

export interface PaymentAllocationDrawerProps {
  context: PaymentAllocationContext
  canEdit: boolean
  hasActiveGrant: () => boolean
  /** Historical management keeps read and active-to-inactive withdrawal only. */
  withdrawOnly?: boolean
}

type DrawerEmit = {
  (event: 'close'): void
  (event: 'requestEdit'): void
  (event: 'saved'): void
}

type AllocationEdit = {
  id: string
  version: string
  budgetYear: number
  executionLineId: string
  targetModel: 'LEGACY_MONTHLY' | 'CONTRACT_DETAIL'
  monthlyDetailId: string | null
  budgetContractDetailId: string | null
  active: boolean
  label: string
}

export function usePaymentAllocationDrawer(props: PaymentAllocationDrawerProps, emit: DrawerEmit) {
  const closeButton = ref<HTMLButtonElement>()
  const drawer = ref<HTMLElement>()
  const loading = ref(true)
  const error = ref('')
  const source = ref<PaymentAllocationSourceView | null>(null)
  const target = ref<PaymentAllocationTargetView | null>(null)
  const targets = ref<PaymentAllocationTargetOption[]>([])
  const sources = ref<PaymentAllocationSourceOption[]>([])
  const selectedTargetId = ref('')
  const selectedSourceId = ref('')
  const allocationAmount = ref('')
  const saving = ref(false)
  const mutationError = ref('')
  const editing = ref<AllocationEdit | null>(null)
  const editAmount = ref('')
  const retryWrite = ref<{ fingerprint: string; key: string } | null>(null)
  const targetQuery = ref('')
  const candidateLoading = ref(false)
  const candidateError = ref('')
  const abort = new AbortController()
  let returnFocus: HTMLElement | null = null

  function newIdempotencyKey(): string {
    return globalThis.crypto?.randomUUID?.() ?? `allocation-${Date.now()}-${Math.random().toString(36).slice(2)}`
  }

  function idempotencyKeyFor(year: number, request: PaymentAllocationRequest): string {
    const fingerprint = JSON.stringify([year, request])
    if (retryWrite.value?.fingerprint === fingerprint) return retryWrite.value.key
    const key = newIdempotencyKey()
    retryWrite.value = { fingerprint, key }
    return key
  }

  function writeFailed(reason: unknown): void {
    const resultUnknown = !(reason instanceof PaymentAllocationApiError) || reason.status >= 500
    if (resultUnknown) {
      mutationError.value = '暂时无法确认保存结果，输入和重试键已保留；请原样重试。'
      return
    }
    retryWrite.value = null
    mutationError.value = reason.message
  }

  function money(cents: string): string {
    return `${formatYuanAmount(cents)} 元`
  }

  function close(): void {
    emit('close')
    void nextTick(() => returnFocus?.focus({ preventScroll: true }))
  }

  function onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      event.preventDefault()
      close()
      return
    }
    if (event.key !== 'Tab' || !drawer.value) return
    const focusable = [...drawer.value.querySelectorAll<HTMLElement>(
      'button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), a[href], [tabindex]:not([tabindex="-1"])',
    )].filter((element) => !element.hasAttribute('hidden'))
    if (!focusable.length) return
    const first = focusable[0]!
    const last = focusable.at(-1)!
    if (event.shiftKey && document.activeElement === first) {
      event.preventDefault()
      last.focus()
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault()
      first.focus()
    }
  }

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      if (props.context.side === 'source') {
        source.value = await fetchPaymentAllocationSource(
          props.context.contractYear, props.context.executionLineId, abort.signal,
        )
        targets.value = props.withdrawOnly ? [] : (await listPaymentAllocationTargets(
          props.context.contractYear, props.context.executionLineId, '', abort.signal,
        )).items
      } else {
        const view = await fetchPaymentAllocationTarget(props.context.budgetYear, props.context.detailId, abort.signal)
        target.value = view
        sources.value = !props.withdrawOnly && view.paymentStatusCode === 'PAID'
          ? (await listPaymentAllocationSources(props.context.budgetYear, props.context.detailId, abort.signal)).items
          : []
      }
    } catch (reason) {
      if (!abort.signal.aborted) error.value = reason instanceof Error ? reason.message : '支付分摊暂时无法读取。'
    } finally {
      if (!abort.signal.aborted) loading.value = false
    }
  }

  function requireGrant(): boolean {
    if (props.hasActiveGrant()) return true
    mutationError.value = '编辑授权已到期，请重新授权后提交。'
    emit('requestEdit')
    return false
  }

  function positiveCents(value: string, message: string): bigint | null {
    try {
      const cents = parseToCents(value, 'yuan')
      if (cents <= 0n) throw new Error()
      return cents
    } catch {
      mutationError.value = message
      return null
    }
  }

  async function submit(year: number, request: PaymentAllocationRequest, afterSuccess: () => void): Promise<void> {
    saving.value = true
    mutationError.value = ''
    try {
      await savePaymentAllocation(year, request, idempotencyKeyFor(year, request), abort.signal)
      retryWrite.value = null
      afterSuccess()
      emit('saved')
      await load()
    } catch (reason) {
      if (!abort.signal.aborted) writeFailed(reason)
    } finally {
      if (!abort.signal.aborted) saving.value = false
    }
  }

  async function createFromSource(): Promise<void> {
    if (props.withdrawOnly || props.context.side !== 'source' || saving.value || !props.canEdit || !requireGrant()) return
    const selected = targets.value.find((item) => item.budgetContractDetailId === selectedTargetId.value)
    if (!selected) {
      mutationError.value = '请选择一个预算目标。'
      return
    }
    const cents = positiveCents(allocationAmount.value, '本次分摊须填写大于 0、最多两位小数的元金额。')
    if (cents == null) return
    const request: PaymentAllocationRequest = {
      targetModel: 'CONTRACT_DETAIL',
      budgetContractDetailId: selected.budgetContractDetailId,
      executionLineId: props.context.executionLineId,
      allocationAmountCents: cents.toString(),
      active: true,
    }
    await submit(selected.budgetFiscalYear, request, () => {
      allocationAmount.value = ''
      selectedTargetId.value = ''
    })
  }

  async function searchTargets(): Promise<void> {
    if (props.withdrawOnly || props.context.side !== 'source' || candidateLoading.value) return
    candidateLoading.value = true
    candidateError.value = ''
    try {
      const page = await listPaymentAllocationTargets(
        props.context.contractYear,
        props.context.executionLineId,
        targetQuery.value,
        abort.signal,
      )
      targets.value = page.items
      selectedTargetId.value = ''
    } catch (reason) {
      if (!abort.signal.aborted) candidateError.value = reason instanceof Error ? reason.message : '可分摊预算目标暂时无法读取。'
    } finally {
      if (!abort.signal.aborted) candidateLoading.value = false
    }
  }

  async function createFromTarget(): Promise<void> {
    if (props.withdrawOnly || props.context.side !== 'target' || !target.value || saving.value || !props.canEdit || !requireGrant()) return
    const selected = sources.value.find((item) => item.executionLineId === selectedSourceId.value)
    if (!selected) {
      mutationError.value = '请选择一笔已支付的合同付款。'
      return
    }
    const cents = positiveCents(allocationAmount.value, '本次分摊须填写大于 0、最多两位小数的元金额。')
    if (cents == null) return
    const request: PaymentAllocationRequest = {
      targetModel: 'CONTRACT_DETAIL',
      budgetContractDetailId: props.context.detailId,
      executionLineId: selected.executionLineId,
      allocationAmountCents: cents.toString(),
      active: true,
    }
    await submit(props.context.budgetYear, request, () => {
      allocationAmount.value = ''
      selectedSourceId.value = ''
    })
  }

  function sourceEdit(item: PaymentAllocationItem): AllocationEdit {
    return {
      id: item.id, version: item.version, budgetYear: item.budgetFiscalYear,
      executionLineId: source.value!.executionLineId, targetModel: item.targetModel,
      monthlyDetailId: item.monthlyDetailId, budgetContractDetailId: item.budgetContractDetailId,
      active: item.active, label: item.targetProjectName,
    }
  }

  function targetEdit(item: PaymentAllocationTargetAllocation): AllocationEdit {
    return {
      id: item.id, version: item.version, budgetYear: target.value!.budgetFiscalYear,
      executionLineId: item.executionLineId, targetModel: 'CONTRACT_DETAIL', monthlyDetailId: null,
      budgetContractDetailId: target.value!.budgetContractDetailId, active: item.active,
      label: `${item.sourceContractNumber} ${item.sourceContractName}`,
    }
  }

  function beginCorrection(item: AllocationEdit, amountCents: string): void {
    editing.value = item
    editAmount.value = formatCents(BigInt(amountCents), 'yuan')
    mutationError.value = ''
  }

  function beginSourceCorrection(item: PaymentAllocationItem): void {
    beginCorrection(sourceEdit(item), item.allocationAmountCents)
  }

  function beginTargetCorrection(item: PaymentAllocationTargetAllocation): void {
    beginCorrection(targetEdit(item), item.allocationAmountCents)
  }

  function editRequest(item: AllocationEdit, cents: string, active: boolean): PaymentAllocationRequest {
    const common = { id: item.id, version: item.version, executionLineId: item.executionLineId,
      allocationAmountCents: cents, active }
    return item.targetModel === 'CONTRACT_DETAIL'
      ? { ...common, targetModel: 'CONTRACT_DETAIL', budgetContractDetailId: item.budgetContractDetailId! }
      : { ...common, targetModel: 'LEGACY_MONTHLY', monthlyDetailId: item.monthlyDetailId! }
  }

  async function saveCorrection(): Promise<void> {
    const item = editing.value
    if (props.withdrawOnly || !item || saving.value || !props.canEdit || !requireGrant()) return
    const cents = positiveCents(editAmount.value, '更正金额须大于 0，且最多保留两位小数。')
    if (cents == null) return
    await submit(item.budgetYear, editRequest(item, cents.toString(), item.active), () => {
      editing.value = null
      editAmount.value = ''
    })
  }

  async function toggleAllocation(item: AllocationEdit, amountCents: string): Promise<void> {
    if (saving.value || !props.canEdit || (props.withdrawOnly && !item.active) || !requireGrant()) return
    await submit(item.budgetYear, editRequest(item, amountCents, !item.active), () => {
      editing.value = null
    })
  }

  onMounted(() => {
    returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
    window.addEventListener('keydown', onKeydown)
    void nextTick(() => closeButton.value?.focus({ preventScroll: true }))
    void load()
  })

  onBeforeUnmount(() => {
    abort.abort()
    window.removeEventListener('keydown', onKeydown)
  })

  return {
    closeButton, drawer, loading, error, source, target, targets, sources,
    selectedTargetId, selectedSourceId, allocationAmount, saving, mutationError,
    editing, editAmount, targetQuery, candidateLoading, candidateError,
    money, close, createFromSource, searchTargets, createFromTarget,
    beginSourceCorrection, beginTargetCorrection, sourceEdit, targetEdit,
    saveCorrection, toggleAllocation,
  }
}

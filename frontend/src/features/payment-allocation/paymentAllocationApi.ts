import type {
  PaymentAllocationRequest,
  PaymentAllocationResponse,
  PaymentAllocationSourcePage,
  PaymentAllocationSourceView,
  PaymentAllocationTargetPage,
  PaymentAllocationTargetView,
} from '@/api/generated/types.gen'

const businessMessages: Record<string, string> = {
  PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT: '本次分摊会超过来源实付金额，请刷新后核对待分摊金额。',
  PAYMENT_ALLOCATION_TARGET_NOT_PAID: '已计提预算明细不能承接现金支付分摊。',
  PAYMENT_ALLOCATION_CONTRACT_MISMATCH: '付款来源与预算明细不属于同一合同。',
  OPTIMISTIC_LOCK_CONFLICT: '这条分摊已被他人修改，请刷新后重新处理。',
  EDIT_GRANT_REQUIRED: '编辑授权已到期，请重新授权后提交。',
  FISCAL_YEAR_NOT_WRITABLE: '预算年度已关闭，不能修改支付分摊。',
  DATA_SCOPE_DENIED: '该付款或预算明细超出您的数据权限范围。',
  IDEMPOTENCY_KEY_REUSED: '重试请求与原请求内容不一致，请重新提交。',
}

export class PaymentAllocationApiError extends Error {
  constructor(readonly status: number, readonly code: string | undefined, detail: string) {
    super(detail)
  }
}

async function jsonOrThrow<T>(response: Response, fallback: string): Promise<T> {
  if (response.ok) return response.json() as Promise<T>
  const problem = await response.json().catch(() => null) as { code?: string; detail?: string } | null
  throw new PaymentAllocationApiError(
    response.status,
    problem?.code,
    businessMessages[problem?.code ?? ''] || problem?.detail || fallback,
  )
}

export async function fetchPaymentAllocationSource(
  contractYear: number,
  executionLineId: string,
  signal?: AbortSignal,
): Promise<PaymentAllocationSourceView> {
  const response = await fetch(
    `/api/v1/contract-years/${contractYear}/execution-lines/${encodeURIComponent(executionLineId)}/payment-allocations`,
    { credentials: 'same-origin', ...(signal ? { signal } : {}) },
  )
  return jsonOrThrow(response, '支付分摊暂时无法读取。')
}

export async function listPaymentAllocationTargets(
  contractYear: number,
  executionLineId: string,
  query = '',
  signal?: AbortSignal,
): Promise<PaymentAllocationTargetPage> {
  let cursor: string | null = null
  const seen = new Set<string>()
  const items: PaymentAllocationTargetPage['items'] = []
  let page: PaymentAllocationTargetPage
  for (;;) {
    const parameters = new URLSearchParams({ limit: '50' })
    if (query.trim()) parameters.set('query', query.trim())
    if (cursor) parameters.set('cursor', cursor)
    const response = await fetch(
      `/api/v1/contract-years/${contractYear}/execution-lines/${encodeURIComponent(executionLineId)}/allocation-targets?${parameters}`,
      { credentials: 'same-origin', ...(signal ? { signal } : {}) },
    )
    page = await jsonOrThrow(response, '可分摊预算目标暂时无法读取。')
    items.push(...page.items)
    if (!page.page.hasNext) return { ...page, items }
    const next = page.page.nextCursor
    if (!next || seen.has(next)) throw new Error('预算目标分页响应无效，请稍后重试。')
    seen.add(next)
    cursor = next
  }
}

export async function fetchPaymentAllocationTarget(
  budgetYear: number,
  detailId: string,
  signal?: AbortSignal,
): Promise<PaymentAllocationTargetView> {
  const response = await fetch(
    `/api/v1/budget-years/${budgetYear}/contract-details/${encodeURIComponent(detailId)}/payment-allocations`,
    { credentials: 'same-origin', ...(signal ? { signal } : {}) },
  )
  return jsonOrThrow(response, '预算明细的支付分摊暂时无法读取。')
}

export async function listPaymentAllocationSources(
  budgetYear: number,
  detailId: string,
  signal?: AbortSignal,
): Promise<PaymentAllocationSourcePage> {
  let cursor: string | null = null
  const seen = new Set<string>()
  const items: PaymentAllocationSourcePage['items'] = []
  let page: PaymentAllocationSourcePage
  for (;;) {
    const parameters = new URLSearchParams({ limit: '50' })
    if (cursor) parameters.set('cursor', cursor)
    const response = await fetch(
      `/api/v1/budget-years/${budgetYear}/contract-details/${encodeURIComponent(detailId)}/allocation-sources?${parameters}`,
      { credentials: 'same-origin', ...(signal ? { signal } : {}) },
    )
    page = await jsonOrThrow(response, '可分摊付款来源暂时无法读取。')
    items.push(...page.items)
    if (!page.page.hasNext) return { ...page, items }
    const next = page.page.nextCursor
    if (!next || seen.has(next)) throw new Error('付款来源分页响应无效，请稍后重试。')
    seen.add(next)
    cursor = next
  }
}

export async function savePaymentAllocation(
  budgetYear: number,
  request: PaymentAllocationRequest,
  idempotencyKey: string,
  signal?: AbortSignal,
): Promise<PaymentAllocationResponse> {
  const csrfResponse = await fetch('/api/v1/auth/csrf', {
    credentials: 'same-origin',
    ...(signal ? { signal } : {}),
  })
  const csrf = await jsonOrThrow<{ token: string; headerName: 'X-XSRF-TOKEN' }>(csrfResponse, '无法建立安全请求。')
  try {
    const response = await fetch(`/api/v1/budget-years/${budgetYear}/payment-allocations`, {
      method: 'POST',
      credentials: 'same-origin',
      ...(signal ? { signal } : {}),
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idempotencyKey,
        [csrf.headerName]: csrf.token,
      },
      body: JSON.stringify(request),
    })
    return jsonOrThrow(response, '支付分摊未保存，请核对后重试。')
  } finally {
    csrf.token = ''
  }
}
